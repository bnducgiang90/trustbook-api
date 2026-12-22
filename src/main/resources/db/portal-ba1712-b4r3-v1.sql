-- FEAT-BA-1712 / TASK-B4R3-BE: Multi-target voucher allocations, reconciliation under lock,
-- Largest Remainder allocation (F-06), C133 direct-post checks (F-08), and voucher reopen (P03/F-09).
-- Idempotent migration; apply after portal-partner-search-v1, then grants.sql.
BEGIN;

-- Dedicated per-unit permission table (new permissions default ungranted per PLAN §2).
CREATE TABLE IF NOT EXISTS portal_v2.unit_permission (
    mst text NOT NULL,
    user_id text NOT NULL,
    permission text NOT NULL,
    granted_by text,
    granted_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (mst, user_id, permission)
);

-- Shared cost_dirty table (created early so B4R3 C133 direct posting and C2/C3 share one table).
CREATE TABLE IF NOT EXISTS portal_v2.cost_dirty (
    mst text NOT NULL,
    year integer NOT NULL CHECK (year BETWEEN 1900 AND 2200),
    warehouse text NOT NULL,
    item_code text NOT NULL,
    account text NOT NULL DEFAULT '',
    dirty_from date NOT NULL,
    reason text NOT NULL DEFAULT '',
    source_id text,
    marked_by text,
    marked_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (mst, year, warehouse, item_code, account)
);

-- Immutable reopen snapshot table (append-only; UPDATE/DELETE revoked in grants.sql).
CREATE TABLE IF NOT EXISTS portal_v2.voucher_reopen_snapshot (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    mst text NOT NULL,
    source_type text NOT NULL CHECK (source_type IN ('voucher_review', 'purchase_receipt')),
    source_id uuid NOT NULL,
    request_id uuid NOT NULL,
    prior_version integer NOT NULL CHECK (prior_version >= 0),
    new_version integer NOT NULL CHECK (new_version > prior_version),
    prior_state text NOT NULL,
    voucher_number text,
    author text,
    prior_approved_by text,
    prior_signed_by text,
    prior_signing_required boolean NOT NULL DEFAULT false,
    prior_payload jsonb NOT NULL,
    prior_history jsonb NOT NULL,
    reopened_by text NOT NULL,
    reason text NOT NULL CHECK (length(btrim(reason)) BETWEEN 1 AND 500),
    reopened_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (mst, source_type, source_id, request_id)
);

-- Helper: raise structured error with both legacy errors[] and PLAN §2 issues[].
CREATE OR REPLACE FUNCTION portal_v2.fail_issues(
    p_state text, p_code text, p_message text, p_issues jsonb DEFAULT '[]'::jsonb
) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    v_issues jsonb := CASE WHEN jsonb_typeof(p_issues) = 'array' THEN p_issues ELSE '[]'::jsonb END;
BEGIN
    RAISE EXCEPTION USING ERRCODE = p_state, MESSAGE = p_message,
        DETAIL = jsonb_build_object(
            'code', p_code,
            'issues', v_issues,
            'errors', v_issues
        )::text;
END $$;

-- Helper: check if payload contains non-empty allocations on any detail tab.
CREATE OR REPLACE FUNCTION portal_v2.has_allocations(p_payload jsonb) RETURNS boolean
LANGUAGE sql IMMUTABLE AS $$
    SELECT EXISTS (
        SELECT 1
        FROM unnest(ARRAY['invoiceIn','invoiceOut','stockIn','stockOut','assets']) AS t(tab)
        CROSS JOIN LATERAL jsonb_array_elements(portal_v2.rows_of(p_payload, t.tab)) AS r(line)
        WHERE jsonb_typeof(r.line->'allocations') = 'array'
          AND jsonb_array_length(r.line->'allocations') > 0
    );
$$;

-- Helper: mark cost_dirty for stock movements from a voucher payload.
CREATE OR REPLACE FUNCTION portal_v2.mark_cost_dirty(
    p_mst text, p_day date, p_warehouse text, p_item_code text, p_account text,
    p_reason text, p_source_id text, p_actor text
) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    v_year integer := extract(year FROM p_day)::integer;
    v_wh text := nullif(btrim(coalesce(p_warehouse, '')), '');
    v_item text := nullif(btrim(coalesce(p_item_code, '')), '');
    v_acc text := coalesce(btrim(p_account), '');
BEGIN
    IF nullif(btrim(coalesce(p_mst, '')), '') IS NULL OR p_day IS NULL OR v_wh IS NULL OR v_item IS NULL THEN
        RETURN;
    END IF;
    INSERT INTO portal_v2.cost_dirty(mst, year, warehouse, item_code, account, dirty_from, reason, source_id, marked_by, marked_at)
    VALUES (p_mst, v_year, v_wh, v_item, v_acc, p_day, coalesce(p_reason, 'voucher_change'), p_source_id, p_actor, now())
    ON CONFLICT (mst, year, warehouse, item_code, account) DO UPDATE
    SET dirty_from = LEAST(portal_v2.cost_dirty.dirty_from, EXCLUDED.dirty_from),
        reason = EXCLUDED.reason,
        source_id = EXCLUDED.source_id,
        marked_by = EXCLUDED.marked_by,
        marked_at = now();
END $$;

-- F-06 (CT08, R3-11, R3-12): Exact Largest Remainder allocation in smallest currency unit.
-- Tie-break: remainder DESC -> base DESC -> target ID binary (C collation) DESC.
-- Input order of p_targets does NOT affect output amounts.
CREATE OR REPLACE FUNCTION portal_v2.allocate_largest_remainder(
    p_total numeric, p_scale integer, p_targets jsonb
) RETURNS jsonb LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    v_rounded numeric;
    v_sign integer;
    v_unit numeric;
    v_n numeric;
    v_max_scale integer := 0;
    v_base_factor numeric;
    v_base_sum numeric := 0;
    v_floor_sum numeric := 0;
    v_leftover numeric := 0;
    v_count integer;
    v_distinct integer;
    v_bad boolean;
    v_result jsonb;
BEGIN
    IF p_total IS NULL OR p_scale IS NULL OR p_scale < 0 OR p_scale > 6 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Tổng tiền hoặc độ chính xác phân bổ không hợp lệ.');
    END IF;
    IF p_targets IS NULL OR jsonb_typeof(p_targets) <> 'array' OR jsonb_array_length(p_targets) = 0 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Danh sách đích phân bổ không được rỗng.');
    END IF;

    -- Validate target IDs and non-negative bases
    SELECT count(*),
           count(DISTINCT nullif(btrim(elem->>'id'), '')),
           bool_or(nullif(btrim(elem->>'id'), '') IS NULL
                   OR coalesce(elem->>'base', '') !~ '^-?\d+(\.\d+)?$'
                   OR (elem->>'base')::numeric < 0)
    INTO v_count, v_distinct, v_bad
    FROM jsonb_array_elements(p_targets) elem;

    IF v_bad OR v_count <> v_distinct THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'ID đích phân bổ phải duy nhất và cơ sở phân bổ không âm.');
    END IF;

    -- HALF_UP round total first (PostgreSQL round(numeric, int) is HALF_UP away from zero)
    v_rounded := round(p_total, p_scale);
    v_sign := CASE WHEN v_rounded < 0 THEN -1 ELSE 1 END;
    v_unit := power(10::numeric, p_scale);
    v_n := trunc(abs(v_rounded) * v_unit);

    IF v_n = 0 THEN
        SELECT jsonb_agg(jsonb_build_object(
            'id', elem->>'id',
            'amount', round(0::numeric, p_scale)::text
        ) ORDER BY idx)
        INTO v_result
        FROM jsonb_array_elements(p_targets) WITH ORDINALITY t(elem, idx);
        RETURN v_result;
    END IF;

    SELECT coalesce(max(scale(trim_scale((elem->>'base')::numeric))), 0),
           coalesce(sum((elem->>'base')::numeric), 0)
    INTO v_max_scale, v_base_sum
    FROM jsonb_array_elements(p_targets) elem;

    IF v_base_sum <= 0 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Tổng cơ sở phân bổ phải lớn hơn 0 khi tổng tiền khác 0.');
    END IF;

    v_base_factor := power(10::numeric, greatest(v_max_scale, 0));

    WITH parsed AS (
        SELECT idx,
               elem->>'id' AS id,
               trunc(((elem->>'base')::numeric) * v_base_factor) AS base_int
        FROM jsonb_array_elements(p_targets) WITH ORDINALITY t(elem, idx)
    ), totals AS (
        SELECT sum(base_int) AS sum_int FROM parsed
    ), quot AS (
        SELECT p.idx,
               p.id,
               p.base_int,
               div(v_n * p.base_int, t.sum_int) AS floor_u,
               mod(v_n * p.base_int, t.sum_int) AS rem_u
        FROM parsed p CROSS JOIN totals t
    ), ranked AS (
        SELECT q.*,
               row_number() OVER (ORDER BY q.rem_u DESC, q.base_int DESC, q.id COLLATE "C" DESC) AS rk,
               (v_n - sum(q.floor_u) OVER ()) AS leftover
        FROM quot q
    )
    SELECT jsonb_agg(jsonb_build_object(
        'id', r.id,
        'amount', round(((v_sign * (r.floor_u + CASE WHEN r.rk <= r.leftover THEN 1 ELSE 0 END)) / v_unit), p_scale)::text
    ) ORDER BY r.idx)
    INTO v_result
    FROM ranked r;

    RETURN v_result;
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.allocate_largest_remainder_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
BEGIN
    OPEN p_result FOR
    SELECT portal_v2.allocate_largest_remainder(
        (p->>'total')::numeric,
        coalesce((p->>'scale')::integer, 0),
        p->'targets'
    ) AS allocations;
END $$;

-- P01–P02: Shared voucher check under lock for draft, submit, approve, post, purchase, and C133 direct post.
-- Returns {ok: boolean, issues: [...], warnings: [...]}. Never lets +delta and -delta cancel out.
CREATE OR REPLACE FUNCTION portal_v2.voucher_check(
    p_mst text, p_kind text, p_day date, p_payload jsonb,
    p_mode text DEFAULT 'submit', p_existing jsonb DEFAULT NULL
) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_issues jsonb := '[]'::jsonb;
    v_warnings jsonb := '[]'::jsonb;
    v_currency text := upper(coalesce(nullif(btrim(p_payload->>'currency'), ''), 'VND'));
    v_is_foreign boolean := v_currency <> 'VND';
    v_places integer := CASE WHEN v_is_foreign THEN coalesce(nullif(p_payload->>'currencyScale','')::integer, 2) ELSE 0 END;
    v_rate numeric := 1;
    v_entries jsonb := portal_v2.rows_of(p_payload, 'entries');
    v_entry_count integer := jsonb_array_length(v_entries);
    v_allowed_tabs text[];
    v_tab text;
    v_row jsonb;
    v_idx integer;
    v_alloc jsonb;
    v_eid text;
    v_entry_idx integer;
    v_entry jsonb;
    v_role text;
    v_side text;
    v_acc text;
    v_subj text;
    v_amt numeric;
    v_base_amt numeric;
    v_expected numeric;
    v_actual numeric;
    v_expected_base numeric;
    v_actual_base numeric;
    v_tien_hang numeric;
    v_giam_tru numeric;
    v_tien_thue numeric;
    v_tong_tien numeric;
    v_has_error boolean := false;
    v_entry_ids text[];
    v_dup_id text;
    v_prev_count integer;
    v_curr_count integer;
    v_group record;
    v_entry_map jsonb := '{}'::jsonb;
    v_ambiguous_count integer;
    v_target_acc text;
    v_target_subj text;
    v_non_deduct boolean;
    v_extra numeric;
    v_expected_entry numeric;
    v_expected_entry_base numeric;
    v_entry_row_num integer;
BEGIN
    IF p_payload IS NULL OR jsonb_typeof(p_payload) <> 'object' THEN
        v_issues := v_issues || jsonb_build_object(
            'code', 'invalid_payload', 'severity', 'error', 'tab', 'header', 'row', 1,
            'field', 'payload', 'entryId', NULL, 'currency', v_currency,
            'expected', NULL, 'actual', NULL, 'delta', NULL,
            'message', 'Nội dung chứng từ không hợp lệ.');
        RETURN jsonb_build_object('ok', false, 'issues', v_issues, 'warnings', v_warnings);
    END IF;

    -- Parse exchange rate if foreign currency
    IF v_is_foreign THEN
        IF coalesce(p_payload->>'rate', '') ~ '^\d+(\.\d+)?$' AND (p_payload->>'rate')::numeric > 0 THEN
            v_rate := (p_payload->>'rate')::numeric;
        ELSIF p_mode <> 'draft' THEN
            v_issues := v_issues || jsonb_build_object(
                'code', 'invalid_rate', 'severity', 'error', 'tab', 'header', 'row', 1,
                'field', 'rate', 'entryId', NULL, 'currency', v_currency,
                'expected', '>0', 'actual', p_payload->>'rate', 'delta', NULL,
                'message', 'Tỷ giá quy đổi sang VND không hợp lệ.');
        END IF;
    END IF;

    -- Allowed tabs matrix check (CT01): keep legacy tab data with warning, block adding new rows to disallowed tab on v4+
    -- QA-UAT-79-03: ignore blank placeholder rows (e.g. only key/lineId or empty values) while blocking any real business data.
    IF p_kind IS NOT NULL AND p_kind <> '' THEN
        SELECT k.tabs INTO v_allowed_tabs FROM portal_v2.voucher_kind k WHERE k.kind = p_kind;
        IF FOUND AND v_allowed_tabs IS NOT NULL THEN
            FOREACH v_tab IN ARRAY ARRAY['stockIn','stockOut','invoiceIn','invoiceOut','assets'] LOOP
                SELECT count(*)::integer INTO v_curr_count
                FROM jsonb_array_elements(portal_v2.rows_of(p_payload, v_tab)) AS r(line)
                WHERE jsonb_typeof(r.line) <> 'object'
                   OR EXISTS (
                       SELECT 1
                       FROM jsonb_each(r.line - 'key' - 'lineId') AS kv(k, v)
                       WHERE CASE jsonb_typeof(kv.v)
                           WHEN 'null' THEN false
                           WHEN 'string' THEN btrim(kv.v #>> '{}') <> ''
                           WHEN 'array' THEN jsonb_array_length(kv.v) > 0
                           WHEN 'object' THEN kv.v <> '{}'::jsonb
                           WHEN 'boolean' THEN kv.v::text = 'true'
                           ELSE true
                       END
                   );
                IF p_existing IS NOT NULL THEN
                    SELECT count(*)::integer INTO v_prev_count
                    FROM jsonb_array_elements(portal_v2.rows_of(p_existing, v_tab)) AS r(line)
                    WHERE jsonb_typeof(r.line) <> 'object'
                       OR EXISTS (
                           SELECT 1
                           FROM jsonb_each(r.line - 'key' - 'lineId') AS kv(k, v)
                           WHERE CASE jsonb_typeof(kv.v)
                               WHEN 'null' THEN false
                               WHEN 'string' THEN btrim(kv.v #>> '{}') <> ''
                               WHEN 'array' THEN jsonb_array_length(kv.v) > 0
                               WHEN 'object' THEN kv.v <> '{}'::jsonb
                               WHEN 'boolean' THEN kv.v::text = 'true'
                               ELSE true
                           END
                       );
                ELSE
                    v_prev_count := 0;
                END IF;
                IF v_curr_count > 0 AND NOT (v_tab = ANY(v_allowed_tabs)) THEN
                    IF (p_existing IS NOT NULL AND v_curr_count <= v_prev_count)
                       OR (coalesce(nullif(p_payload->>'schemaVersion','')::integer, 0) < 4
                           AND coalesce(p_payload->>'supportsAllocations','') <> 'true'
                           AND NOT portal_v2.has_allocations(p_payload)) THEN
                        v_warnings := v_warnings || jsonb_build_object(
                            'code', 'legacy_tab_data', 'severity', 'warning', 'tab', v_tab, 'row', 1,
                            'field', v_tab, 'entryId', NULL, 'currency', v_currency,
                            'expected', '0', 'actual', v_curr_count::text, 'delta', v_curr_count::text,
                            'message', format('TAB %s chứa dữ liệu cũ trái loại chứng từ, cần xử lý.', v_tab));
                    ELSE
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'tab_not_allowed', 'severity', 'error', 'tab', v_tab, 'row', 1,
                            'field', v_tab, 'entryId', NULL, 'currency', v_currency,
                            'expected', '0', 'actual', v_curr_count::text, 'delta', v_curr_count::text,
                            'message', format('Không được thêm dữ liệu vào TAB %s cho loại chứng từ %s.', v_tab, p_kind));
                    END IF;
                END IF;
            END LOOP;
        END IF;
    END IF;

    -- Build entry index map by lineId (and fallback 1-based row number)
    v_idx := 0;
    FOR v_row IN SELECT value FROM jsonb_array_elements(v_entries) LOOP
        v_idx := v_idx + 1;
        v_eid := nullif(btrim(coalesce(v_row->>'lineId', '')), '');
        IF v_eid IS NOT NULL THEN
            IF v_entry_map ? v_eid THEN
                v_issues := v_issues || jsonb_build_object(
                    'code', 'duplicate_line_id', 'severity', 'error', 'tab', 'entries', 'row', v_idx,
                    'field', 'lineId', 'entryId', v_eid, 'currency', v_currency,
                    'expected', 'unique', 'actual', v_eid, 'delta', NULL,
                    'message', format('Dòng %s · Trùng mã dòng hạch toán %s.', v_idx, v_eid));
            ELSE
                v_entry_map := v_entry_map || jsonb_build_object(v_eid, v_idx);
            END IF;
        END IF;
    END LOOP;

    -- 1. Check invoiceIn and invoiceOut line arithmetic: (tienHang - giamTru) + tienThue = tongTien
    FOREACH v_tab IN ARRAY ARRAY['invoiceIn', 'invoiceOut'] LOOP
        v_idx := 0;
        FOR v_row IN SELECT value FROM jsonb_array_elements(portal_v2.rows_of(p_payload, v_tab)) LOOP
            v_idx := v_idx + 1;
            IF nullif(btrim(coalesce(v_row->>'tienHang', '')), '') IS NOT NULL
               AND nullif(btrim(coalesce(v_row->>'tongTien', '')), '') IS NOT NULL THEN
                BEGIN
                    v_tien_hang := (btrim(v_row->>'tienHang'))::numeric;
                    v_giam_tru := coalesce(nullif(btrim(coalesce(v_row->>'giamTru', v_row->>'chietKhau', '')), '')::numeric, 0);
                    v_tien_thue := coalesce(nullif(btrim(coalesce(v_row->>'tienThue', '')), '')::numeric, 0);
                    v_tong_tien := (btrim(v_row->>'tongTien'))::numeric;
                    v_expected := round(v_tien_hang - v_giam_tru + v_tien_thue, v_places);
                    v_actual := round(v_tong_tien, v_places);
                    IF v_actual <> v_expected THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'invoice_total_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                            'field', 'tongTien', 'entryId', nullif(btrim(coalesce(v_row->>'lineId','')),''),
                            'currency', v_currency,
                            'expected', trim_scale(v_expected)::text,
                            'actual', trim_scale(v_actual)::text,
                            'delta', trim_scale(v_actual - v_expected)::text,
                            'message', format('TAB %s dòng %s · Tổng thanh toán (%s) khác tiền hàng sau giảm trừ + thuế (%s), lệch %s.',
                                v_tab, v_idx, trim_scale(v_actual), trim_scale(v_expected), trim_scale(v_actual - v_expected)));
                    END IF;
                EXCEPTION WHEN data_exception THEN
                    v_issues := v_issues || jsonb_build_object(
                        'code', 'invalid_number', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                        'field', 'tongTien', 'entryId', NULL, 'currency', v_currency,
                        'expected', 'numeric', 'actual', v_row->>'tongTien', 'delta', NULL,
                        'message', format('TAB %s dòng %s · Số tiền hóa đơn không hợp lệ.', v_tab, v_idx));
                END;
            END IF;
        END LOOP;
    END LOOP;

    -- 2. Check non-deductible tax allocation in draft mode too when both sides are present (P01, CT03, CT04)
    IF portal_v2.has_non_deductible(p_payload) THEN
        DECLARE
            v_marked numeric := 0;
            v_deductible numeric := 0;
            v_alloc_sum numeric := 0;
            v_debit_133 numeric := 0;
            v_has_any_alloc_field boolean := false;
            v_first_inv integer := 1;
        BEGIN
            SELECT coalesce(sum(CASE WHEN coalesce(r.l->>'tienThue','') ~ '^\d+(\.\d+)?$' AND r.l->>'khongKhauTru'='true'
                                     THEN (r.l->>'tienThue')::numeric ELSE 0 END), 0),
                   coalesce(sum(CASE WHEN coalesce(r.l->>'tienThue','') ~ '^\d+(\.\d+)?$' AND coalesce(r.l->>'khongKhauTru','')<>'true'
                                     THEN (r.l->>'tienThue')::numeric ELSE 0 END), 0),
                   coalesce(min(r.n) FILTER (WHERE r.l->>'khongKhauTru'='true'), 1)
            INTO v_marked, v_deductible, v_first_inv
            FROM jsonb_array_elements(portal_v2.rows_of(p_payload, 'invoiceIn')) WITH ORDINALITY r(l, n);

            SELECT coalesce(sum(CASE WHEN coalesce(r.l->>'thueKhongKhauTru','') ~ '^\d+(\.\d+)?$'
                                     THEN (r.l->>'thueKhongKhauTru')::numeric ELSE 0 END), 0),
                   coalesce(bool_or(r.l ? 'thueKhongKhauTru'), false)
            INTO v_alloc_sum, v_has_any_alloc_field
            FROM (
                SELECT l FROM jsonb_array_elements(v_entries) l
                UNION ALL
                SELECT l FROM jsonb_array_elements(portal_v2.rows_of(p_payload, 'stockIn')) l
            ) r;

            SELECT coalesce(sum(CASE WHEN left(e->>'debit', 3) = '133' AND coalesce(e->>'amount','') ~ '^\d+(\.\d+)?$'
                                     THEN (e->>'amount')::numeric ELSE 0 END), 0)
            INTO v_debit_133
            FROM jsonb_array_elements(v_entries) e;

            IF v_debit_133 > v_deductible THEN
                v_issues := v_issues || jsonb_build_object(
                    'code', 'nondeductible_tax_133', 'severity', 'error', 'tab', 'invoiceIn', 'row', v_first_inv,
                    'field', 'khongKhauTru', 'entryId', NULL, 'currency', v_currency,
                    'expected', trim_scale(v_deductible)::text, 'actual', trim_scale(v_debit_133)::text,
                    'delta', trim_scale(v_debit_133 - v_deductible)::text,
                    'message', format('Tổng Nợ TK 133 (%s) lớn hơn thuế được khấu trừ (%s).', trim_scale(v_debit_133), trim_scale(v_deductible)));
            END IF;

            IF (p_mode <> 'draft' OR v_has_any_alloc_field) AND NOT portal_v2.has_allocations(p_payload) AND v_alloc_sum <> v_marked THEN
                v_issues := v_issues || jsonb_build_object(
                    'code', 'nondeductible_tax_mismatch', 'severity', 'error', 'tab', 'invoiceIn', 'row', v_first_inv,
                    'field', 'thueKhongKhauTru', 'entryId', NULL, 'currency', v_currency,
                    'expected', trim_scale(v_marked)::text, 'actual', trim_scale(v_alloc_sum)::text,
                    'delta', trim_scale(v_alloc_sum - v_marked)::text,
                    'message', format('Thuế không khấu trừ đã phân bổ (%s) khác tiền thuế không khấu trừ (%s).', trim_scale(v_alloc_sum), trim_scale(v_marked)));
            END IF;
        END;
    END IF;

    -- 3. Multi-target allocations[] bidirectional reconciliation (P02, CT02, CT04, CT08)
    IF portal_v2.has_allocations(p_payload) THEN
        -- 3a. Per-allocation validity, duplicate check, entry reference check, account/side/subject/baseAmount check
        FOREACH v_tab IN ARRAY ARRAY['invoiceIn','invoiceOut','stockIn','stockOut','assets'] LOOP
            v_idx := 0;
            FOR v_row IN SELECT value FROM jsonb_array_elements(portal_v2.rows_of(p_payload, v_tab)) LOOP
                v_idx := v_idx + 1;
                IF jsonb_typeof(v_row->'allocations') <> 'array' OR jsonb_array_length(v_row->'allocations') = 0 THEN
                    CONTINUE;
                END IF;

                -- Check duplicate (role, entryId) within the same source row
                FOR v_group IN
                    SELECT coalesce(a->>'role','') AS role, coalesce(a->>'entryId','') AS eid, count(*) AS cnt
                    FROM jsonb_array_elements(v_row->'allocations') a
                    GROUP BY 1, 2 HAVING count(*) > 1
                LOOP
                    v_issues := v_issues || jsonb_build_object(
                        'code', 'duplicate_allocation', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                        'field', 'allocations', 'entryId', v_group.eid, 'currency', v_currency,
                        'expected', '1', 'actual', v_group.cnt::text, 'delta', (v_group.cnt - 1)::text,
                        'message', format('TAB %s dòng %s · Trùng phân bổ vai trò %s tới dòng hạch toán %s.', v_tab, v_idx, v_group.role, v_group.eid));
                END LOOP;

                FOR v_alloc IN SELECT value FROM jsonb_array_elements(v_row->'allocations') LOOP
                    v_eid := nullif(btrim(coalesce(v_alloc->>'entryId', '')), '');
                    v_role := nullif(btrim(coalesce(v_alloc->>'role', '')), '');
                    v_side := lower(nullif(btrim(coalesce(v_alloc->>'side', '')), ''));
                    v_acc := nullif(btrim(coalesce(v_alloc->>'account', '')), '');
                    v_subj := nullif(btrim(coalesce(v_alloc->>'subjectId', '')), '');

                    -- QA-06: Enforce the exact 11 canonical ALLOCATION_ROLES (never silently ignore unknown roles!)
                    IF v_role IS NULL OR v_role NOT IN (
                        'goods', 'tax_deductible', 'tax_non_deductible', 'tax_allocated', 'tax_output',
                        'fee', 'payment', 'cogs', 'asset_cost', 'asset_decrease', 'asset_depreciation'
                    ) THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'validation_failed', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                            'field', 'role', 'entryId', v_eid, 'currency', v_currency,
                            'expected', 'goods|tax_deductible|tax_non_deductible|tax_allocated|tax_output|fee|payment|cogs|asset_cost|asset_decrease|asset_depreciation',
                            'actual', coalesce(v_role, ''), 'delta', NULL,
                            'message', format('TAB %s dòng %s · Vai trò phân bổ "%s" không hợp lệ.', v_tab, v_idx, coalesce(v_role, '')));
                        CONTINUE;
                    END IF;

                    -- Resolve entryId -> entry index
                    v_entry_idx := NULL;
                    IF v_eid IS NOT NULL AND v_entry_map ? v_eid THEN
                        v_entry_idx := (v_entry_map->>v_eid)::integer;
                    ELSIF v_eid ~ '^[1-9][0-9]*$' AND v_eid::integer <= v_entry_count THEN
                        v_entry_idx := v_eid::integer;
                    END IF;

                    IF v_entry_idx IS NULL THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'orphan_allocation', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                            'field', 'entryId', 'entryId', v_eid, 'currency', v_currency,
                            'expected', 'existing_entry', 'actual', v_eid, 'delta', NULL,
                            'message', format('TAB %s dòng %s · Liên kết phân bổ trỏ tới dòng hạch toán không tồn tại (%s).', v_tab, v_idx, coalesce(v_eid,'')));
                        CONTINUE;
                    END IF;

                    v_entry := v_entries->(v_entry_idx - 1);

                    -- Default side by (tab, role) when omitted
                    IF v_side IS NULL THEN
                        v_side := CASE
                            WHEN v_role IN ('tax_output', 'asset_decrease') THEN 'credit'
                            WHEN v_role = 'goods' AND v_tab IN ('invoiceOut', 'stockOut') THEN 'credit'
                            WHEN v_role = 'payment' AND v_tab IN ('invoiceIn', 'stockIn') THEN 'credit'
                            ELSE 'debit'
                        END;
                    END IF;

                    v_target_acc := CASE WHEN v_side = 'credit' THEN v_entry->>'credit' ELSE v_entry->>'debit' END;
                    v_target_subj := CASE WHEN v_side = 'credit' THEN nullif(btrim(coalesce(v_entry->>'chiTietCo','')),'')
                                          ELSE nullif(btrim(coalesce(v_entry->>'chiTietNo','')),'') END;

                    IF v_acc IS NOT NULL AND v_target_acc IS NOT NULL AND v_acc <> v_target_acc THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'account_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                            'field', 'account', 'entryId', v_eid, 'currency', v_currency,
                            'expected', v_target_acc, 'actual', v_acc, 'delta', NULL,
                            'message', format('TAB %s dòng %s · Tài khoản phân bổ %s không khớp dòng hạch toán %s (%s).', v_tab, v_idx, v_acc, v_eid, v_target_acc));
                    END IF;

                    IF v_subj IS NOT NULL AND v_target_subj IS NOT NULL AND v_subj <> v_target_subj THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'subject_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                            'field', 'subjectId', 'entryId', v_eid, 'currency', v_currency,
                            'expected', v_target_subj, 'actual', v_subj, 'delta', NULL,
                            'message', format('TAB %s dòng %s · Đối tượng %s không khớp dòng hạch toán %s (%s).', v_tab, v_idx, v_subj, v_eid, v_target_subj));
                    END IF;

                    -- Check amount and foreign currency baseAmount independently (CT04, P02)
                    IF coalesce(v_alloc->>'amount', '') !~ '^-?\d+(\.\d+)?$' THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'invalid_amount', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                            'field', 'amount', 'entryId', v_eid, 'currency', v_currency,
                            'expected', 'numeric', 'actual', v_alloc->>'amount', 'delta', NULL,
                            'message', format('TAB %s dòng %s · Số tiền phân bổ không hợp lệ.', v_tab, v_idx));
                    ELSIF v_is_foreign AND nullif(btrim(coalesce(v_alloc->>'baseAmount', '')), '') IS NOT NULL THEN
                        IF coalesce(v_alloc->>'baseAmount', '') !~ '^-?\d+(\.\d+)?$' THEN
                            v_issues := v_issues || jsonb_build_object(
                                'code', 'invalid_base_amount', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                                'field', 'baseAmount', 'entryId', v_eid, 'currency', 'VND',
                                'expected', 'numeric', 'actual', v_alloc->>'baseAmount', 'delta', NULL,
                                'message', format('TAB %s dòng %s · Số tiền quy đổi phân bổ không hợp lệ.', v_tab, v_idx));
                        END IF;
                    END IF;
                END LOOP;

                -- 3b. Source -> Target sum check per role on this source row
                FOR v_group IN
                    SELECT coalesce(a->>'role', 'goods') AS role,
                           sum(CASE WHEN coalesce(a->>'amount','') ~ '^-?\d+(\.\d+)?$' THEN (a->>'amount')::numeric ELSE 0 END) AS sum_amt,
                           sum(CASE WHEN coalesce(a->>'baseAmount','') ~ '^-?\d+(\.\d+)?$' THEN (a->>'baseAmount')::numeric ELSE NULL END) AS sum_base
                    FROM jsonb_array_elements(v_row->'allocations') a
                    GROUP BY 1
                LOOP
                    v_expected := NULL;
                    IF v_tab = 'invoiceIn' THEN
                        IF v_group.role = 'goods' AND coalesce(v_row->>'tienHang','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'tienHang')::numeric
                                - coalesce(nullif(btrim(coalesce(v_row->>'giamTru', v_row->>'chietKhau', '')), '')::numeric, 0);
                        ELSIF v_group.role IN ('tax_deductible','tax_non_deductible','tax_allocated') AND coalesce(v_row->>'tienThue','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'tienThue')::numeric;
                        ELSIF v_group.role = 'fee' AND coalesce(v_row->>'chiPhi','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'chiPhi')::numeric;
                        ELSIF v_group.role = 'payment' AND coalesce(v_row->>'tongTien','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'tongTien')::numeric;
                        END IF;
                    ELSIF v_tab = 'invoiceOut' THEN
                        IF v_group.role = 'goods' AND coalesce(v_row->>'tienHang','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'tienHang')::numeric
                                - coalesce(nullif(btrim(coalesce(v_row->>'giamTru', v_row->>'chietKhau', '')), '')::numeric, 0);
                        ELSIF v_group.role = 'tax_output' AND coalesce(v_row->>'tienThue','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'tienThue')::numeric;
                        ELSIF v_group.role = 'fee' AND coalesce(v_row->>'chiPhi','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'chiPhi')::numeric;
                        ELSIF v_group.role = 'payment' AND coalesce(v_row->>'tongTien','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'tongTien')::numeric;
                        END IF;
                    ELSIF v_tab = 'stockIn' THEN
                        IF v_group.role = 'goods' AND coalesce(v_row->>'thanhTien','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'thanhTien')::numeric
                                + CASE WHEN EXISTS (SELECT 1 FROM jsonb_array_elements(v_row->'allocations') a WHERE a->>'role' = 'tax_non_deductible')
                                       THEN 0 ELSE coalesce(nullif(btrim(coalesce(v_row->>'thueKhongKhauTru','')), '')::numeric, 0) END
                                + CASE WHEN EXISTS (SELECT 1 FROM jsonb_array_elements(v_row->'allocations') a WHERE a->>'role' = 'fee')
                                       THEN 0 ELSE coalesce(nullif(btrim(coalesce(v_row->>'chiPhi','')), '')::numeric, 0) END;
                        ELSIF v_group.role = 'tax_non_deductible' AND coalesce(v_row->>'thueKhongKhauTru','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'thueKhongKhauTru')::numeric;
                        ELSIF v_group.role = 'fee' AND coalesce(v_row->>'chiPhi','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'chiPhi')::numeric;
                        ELSIF v_group.role = 'payment' AND coalesce(v_row->>'thanhTien','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'thanhTien')::numeric
                                + coalesce(nullif(btrim(coalesce(v_row->>'thueKhongKhauTru','')), '')::numeric, 0)
                                + coalesce(nullif(btrim(coalesce(v_row->>'chiPhi','')), '')::numeric, 0);
                        END IF;
                    ELSIF v_tab = 'stockOut' THEN
                        IF v_group.role IN ('goods','payment') AND coalesce(v_row->>'thanhTienBan','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'thanhTienBan')::numeric;
                        ELSIF v_group.role = 'cogs' THEN
                            IF coalesce(v_row->>'thanhTien','') ~ '^-?\d+(\.\d+)?$' THEN
                                v_expected := (v_row->>'thanhTien')::numeric;
                            ELSE
                                v_warnings := v_warnings || jsonb_build_object(
                                    'code', 'cogs_pending', 'severity', 'warning', 'tab', v_tab, 'row', v_idx,
                                    'field', 'thanhTien', 'entryId', NULL, 'currency', v_currency,
                                    'expected', NULL, 'actual', NULL, 'delta', NULL,
                                    'message', format('TAB %s dòng %s · Chưa có giá vốn chính thức, đánh dấu chờ tính.', v_tab, v_idx));
                            END IF;
                        END IF;
                    ELSIF v_tab = 'assets' THEN
                        IF v_group.role IN ('asset_cost','asset_decrease','asset_depreciation') AND coalesce(v_row->>'value','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'value')::numeric;
                        END IF;
                    END IF;

                    IF v_expected IS NOT NULL THEN
                        v_expected := round(v_expected, v_places);
                        v_actual := round(v_group.sum_amt, v_places);
                        IF v_actual <> v_expected THEN
                            v_issues := v_issues || jsonb_build_object(
                                'code', 'source_allocation_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                                'field', v_group.role, 'entryId', NULL, 'currency', v_currency,
                                'expected', trim_scale(v_expected)::text,
                                'actual', trim_scale(v_actual)::text,
                                'delta', trim_scale(v_actual - v_expected)::text,
                                'message', format('TAB %s dòng %s · Tổng phân bổ %s (%s) khác số nguồn (%s), lệch %s.',
                                    v_tab, v_idx, v_group.role, trim_scale(v_actual), trim_scale(v_expected), trim_scale(v_actual - v_expected)));
                        END IF;
                        IF v_is_foreign AND v_group.sum_base IS NOT NULL THEN
                            v_expected_base := round(v_expected * v_rate, 0);
                            v_actual_base := round(v_group.sum_base, 0);
                            IF v_actual_base <> v_expected_base THEN
                                v_issues := v_issues || jsonb_build_object(
                                    'code', 'source_base_allocation_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                                    'field', v_group.role, 'entryId', NULL, 'currency', 'VND',
                                    'expected', trim_scale(v_expected_base)::text,
                                    'actual', trim_scale(v_actual_base)::text,
                                    'delta', trim_scale(v_actual_base - v_expected_base)::text,
                                    'message', format('TAB %s dòng %s · Tổng quy đổi VND phân bổ %s (%s) khác nguồn (%s), lệch %s.',
                                        v_tab, v_idx, v_group.role, trim_scale(v_actual_base), trim_scale(v_expected_base), trim_scale(v_actual_base - v_expected_base)));
                            END IF;
                        END IF;
                    END IF;
                END LOOP;
            END LOOP;

            -- 3c. Target -> Source sum check independently per TAB, per (entryId, side) (CT02, CT08)
            FOR v_group IN
                WITH raw_alloc AS (
                    SELECT a->>'entryId' AS eid,
                           coalesce(nullif(lower(btrim(coalesce(a->>'side',''))), ''),
                               CASE WHEN coalesce(a->>'role','') IN ('payable','tax_output','asset_decrease','revenue')
                                    THEN 'credit' ELSE 'debit' END) AS side,
                           CASE WHEN coalesce(a->>'amount','') ~ '^-?\d+(\.\d+)?$' THEN (a->>'amount')::numeric ELSE 0 END AS amt,
                           CASE WHEN coalesce(a->>'baseAmount','') ~ '^-?\d+(\.\d+)?$' THEN (a->>'baseAmount')::numeric ELSE NULL END AS base_amt
                    FROM jsonb_array_elements(portal_v2.rows_of(p_payload, v_tab)) r
                    CROSS JOIN LATERAL jsonb_array_elements(
                        CASE WHEN jsonb_typeof(r->'allocations') = 'array' THEN r->'allocations' ELSE '[]'::jsonb END
                    ) a
                )
                SELECT eid, side, sum(amt) AS sum_amt,
                       CASE WHEN count(base_amt) > 0 THEN sum(base_amt) ELSE NULL END AS sum_base
                FROM raw_alloc
                WHERE nullif(btrim(coalesce(eid,'')),'') IS NOT NULL
                GROUP BY eid, side
                ORDER BY eid, side
            LOOP
                v_entry_idx := NULL;
                IF v_entry_map ? v_group.eid THEN
                    v_entry_idx := (v_entry_map->>v_group.eid)::integer;
                ELSIF v_group.eid ~ '^[1-9][0-9]*$' AND v_group.eid::integer <= v_entry_count THEN
                    v_entry_idx := v_group.eid::integer;
                END IF;
                IF v_entry_idx IS NULL THEN CONTINUE; END IF;

                v_entry := v_entries->(v_entry_idx - 1);
                IF coalesce(v_entry->>'amount', '') !~ '^-?\d+(\.\d+)?$' THEN CONTINUE; END IF;

                v_expected_entry := round((v_entry->>'amount')::numeric, v_places);
                v_actual := round(v_group.sum_amt, v_places);
                IF v_actual <> v_expected_entry THEN
                    v_issues := v_issues || jsonb_build_object(
                        'code', 'target_allocation_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_entry_idx,
                        'field', 'amount', 'entryId', v_group.eid, 'currency', v_currency,
                        'expected', trim_scale(v_expected_entry)::text,
                        'actual', trim_scale(v_actual)::text,
                        'delta', trim_scale(v_actual - v_expected_entry)::text,
                        'message', format('TAB %s ↔ Hạch toán dòng %s (%s, vế %s) · Tổng phân bổ (%s) khác số tiền hạch toán (%s), lệch %s.',
                            v_tab, v_entry_idx, v_group.eid, v_group.side, trim_scale(v_actual), trim_scale(v_expected_entry), trim_scale(v_actual - v_expected_entry)));
                END IF;

                IF v_is_foreign AND v_group.sum_base IS NOT NULL THEN
                    v_expected_entry_base := CASE WHEN coalesce(v_entry->>'baseAmount','') ~ '^-?\d+(\.\d+)?$'
                                                  THEN round((v_entry->>'baseAmount')::numeric, 0)
                                                  ELSE round(v_expected_entry * v_rate, 0) END;
                    v_actual_base := round(v_group.sum_base, 0);
                    IF v_actual_base <> v_expected_entry_base THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'target_base_allocation_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_entry_idx,
                            'field', 'baseAmount', 'entryId', v_group.eid, 'currency', 'VND',
                            'expected', trim_scale(v_expected_entry_base)::text,
                            'actual', trim_scale(v_actual_base)::text,
                            'delta', trim_scale(v_actual_base - v_expected_entry_base)::text,
                            'message', format('TAB %s ↔ Hạch toán dòng %s (%s) · Tổng quy đổi VND (%s) khác hạch toán (%s), lệch %s.',
                                v_tab, v_entry_idx, v_group.eid, trim_scale(v_actual_base), trim_scale(v_expected_entry_base), trim_scale(v_actual_base - v_expected_entry_base)));
                    END IF;
                END IF;
            END LOOP;
        END LOOP;
    END IF;

    -- 4. Legacy stockIn <-> entries reconciliation when both sides are completely populated without allocations[]
    IF NOT portal_v2.has_allocations(p_payload) AND jsonb_array_length(portal_v2.rows_of(p_payload, 'stockIn')) > 0 THEN
        FOR v_group IN
            SELECT btrim(s->>'dongHachToan') AS link_idx,
                   sum(CASE WHEN coalesce(s->>'thanhTien','') ~ '^-?\d+(\.\d+)?$' THEN (s->>'thanhTien')::numeric ELSE NULL END) AS sum_stock,
                   count(*) AS total_rows,
                   count(*) FILTER (WHERE coalesce(s->>'thanhTien','') ~ '^-?\d+(\.\d+)?$') AS filled_rows
            FROM jsonb_array_elements(portal_v2.rows_of(p_payload, 'stockIn')) s
            WHERE btrim(coalesce(s->>'dongHachToan','')) ~ '^[1-9][0-9]*$'
            GROUP BY 1
            ORDER BY 1
        LOOP
            v_entry_idx := v_group.link_idx::integer;
            IF v_entry_idx < 1 OR v_entry_idx > v_entry_count THEN
                v_issues := v_issues || jsonb_build_object(
                    'code', 'orphan_allocation', 'severity', 'error', 'tab', 'stockIn', 'row', 1,
                    'field', 'dongHachToan', 'entryId', v_group.link_idx, 'currency', v_currency,
                    'expected', '1..' || v_entry_count::text, 'actual', v_group.link_idx, 'delta', NULL,
                    'message', format('TAB stockIn · Dòng hạch toán liên kết %s không tồn tại.', v_group.link_idx));
                CONTINUE;
            END IF;
            v_entry := v_entries->(v_entry_idx - 1);
            IF v_group.filled_rows = v_group.total_rows AND coalesce(v_entry->>'amount','') ~ '^-?\d+(\.\d+)?$' THEN
                v_expected := round((v_entry->>'amount')::numeric, v_places);
                v_actual := round(v_group.sum_stock, v_places);
                IF v_actual <> v_expected THEN
                    v_issues := v_issues || jsonb_build_object(
                        'code', 'stock_entry_mismatch', 'severity', 'error', 'tab', 'stockIn', 'row', v_entry_idx,
                        'field', 'thanhTien', 'entryId', v_group.link_idx, 'currency', v_currency,
                        'expected', trim_scale(v_expected)::text,
                        'actual', trim_scale(v_actual)::text,
                        'delta', trim_scale(v_actual - v_expected)::text,
                        'message', format('TAB stockIn ↔ Hạch toán dòng %s · Tổng tiền nhập kho (%s) khác hạch toán (%s), lệch %s.',
                            v_entry_idx, trim_scale(v_actual), trim_scale(v_expected), trim_scale(v_actual - v_expected)));
                END IF;
            END IF;
        END LOOP;
    END IF;

    -- Preserve E2 warnings when mst is provided
    IF nullif(btrim(coalesce(p_mst,'')), '') IS NOT NULL THEN
        v_warnings := v_warnings || portal_v2.stock_detail_warnings(p_mst, p_payload);
        IF p_day IS NOT NULL AND jsonb_array_length(portal_v2.rows_of(p_payload, 'stockOut')) > 0 THEN
            BEGIN
                v_warnings := v_warnings || portal_v2.stock_warnings(p_mst, p_day, p_payload);
            EXCEPTION WHEN others THEN NULL;
            END;
        END IF;
    END IF;

    v_has_error := jsonb_array_length(v_issues) > 0;
    RETURN jsonb_build_object('ok', NOT v_has_error, 'issues', v_issues, 'warnings', v_warnings);
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.voucher_check_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_res jsonb;
BEGIN
    v_res := portal_v2.voucher_check(
        p->>'mst',
        p->>'kind',
        portal_v2.voucher_day(p->>'day'),
        p->'payload',
        coalesce(p->>'mode', 'submit'),
        p->'existing'
    );
    OPEN p_result FOR
    SELECT (v_res->>'ok')::boolean AS ok, v_res->'issues' AS issues, v_res->'warnings' AS warnings;
END $$;

-- Update work_save_v1 (C196): enforce P01 (block deterministic mismatch BEFORE numbering),
-- protect against old FE stripping allocations (409 client_upgrade_required), and run voucher_check.
CREATE OR REPLACE PROCEDURE portal_v2.work_save_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE p jsonb := p_params::jsonb;
    v_id text; v_title text; v_date text; v_payload text; v_version integer;
    v_number text; v_kind text; v_year integer;
    v_existing portal_v2.work_item%rowtype;
    v_has_existing boolean := false;
    v_check jsonb;
BEGIN
    IF p->>'category' = 'vouchers' THEN
        SELECT * INTO v_existing FROM portal_v2.work_item
        WHERE mst = p->>'mst' AND owner_id = p->>'owner' AND category = 'vouchers' AND item_id = (p->>'id')::uuid
        FOR UPDATE;
        v_has_existing := FOUND;

        -- Block legacy FE from silently stripping multi-target allocations (PLAN §3)
        IF v_has_existing AND portal_v2.has_allocations(v_existing.details)
           AND NOT portal_v2.has_allocations(p->'details')
           AND coalesce((p#>>'{details,schemaVersion}')::integer, 0) < 4
           AND coalesce(p#>>'{details,supportsAllocations}', '') <> 'true' THEN
            PERFORM portal_v2.fail('V0409', 'client_upgrade_required',
                'Phiên bản giao diện cũ không hỗ trợ phân bổ nhiều đích. Tải lại ứng dụng trước khi lưu.');
        END IF;

        v_kind := portal_v2.draft_kind(p->'details');
        v_year := extract(year FROM (p->>'date')::date)::integer;
        PERFORM portal_v2.assert_number_scope(p->>'mst','voucher_review',p->>'id',portal_v2.voucher_kind_code(v_kind),v_year);

        -- P01: Check reconciliation BEFORE writing or issuing a voucher number
        v_check := portal_v2.voucher_check(
            p->>'mst', v_kind, (p->>'date')::date, p->'details', 'draft',
            CASE WHEN v_has_existing THEN v_existing.details ELSE NULL END
        );
        IF NOT (v_check->>'ok')::boolean THEN
            PERFORM portal_v2.fail_issues('V0400', 'validation_failed',
                coalesce(v_check#>>'{issues,0,message}', 'Chứng từ có số liệu đối chiếu chưa khớp.'),
                v_check->'issues');
        END IF;
    END IF;

    WITH input(mst,owner_id,category,item_id,title,work_date,details,version) AS (
        VALUES (p->>'mst',p->>'owner',p->>'category',(p->>'id')::uuid,p->>'title',
                (p->>'date')::date,p->'details',(p->>'version')::integer)
    ), inserted AS (
        INSERT INTO portal_v2.work_item(mst,owner_id,category,item_id,title,work_date,details)
        SELECT mst,owner_id,category,item_id,title,work_date,details FROM input WHERE version=0
        ON CONFLICT DO NOTHING RETURNING *
    ), updated AS (
        UPDATE portal_v2.work_item w SET title=i.title,work_date=i.work_date,details=i.details,
            version=w.version+1,updated_at=now() FROM input i
        WHERE (w.mst,w.owner_id,w.category,w.item_id,w.version)=(i.mst,i.owner_id,i.category,i.item_id,i.version)
        RETURNING w.*
    )
    SELECT item_id::text, title, work_date::text, details::text, version
    INTO v_id, v_title, v_date, v_payload, v_version
    FROM (SELECT * FROM inserted UNION ALL SELECT * FROM updated) saved;

    IF FOUND THEN
        IF p->>'category' = 'vouchers' THEN
            SELECT n.voucher_number INTO v_number FROM portal_v2.voucher_number_registry n
                WHERE n.mst=p->>'mst' AND n.source_type='voucher_review' AND n.source_id=v_id;
            IF v_number IS NULL AND v_kind = p#>>'{details,kindKey}'
                    AND (portal_v2.unit_setting(p->>'mst')).numbering = 'on_create' THEN
                v_number := portal_v2.next_voucher_number(p->>'mst',v_year,portal_v2.voucher_kind_code(v_kind),'voucher_review',v_id);
            END IF;
        END IF;
        IF p->>'category' = 'vouchers' AND coalesce(p#>>'{details,header,luuTaiKhoan}','') <> 'false'
            AND length(coalesce(btrim(p#>>'{details,header,soTaiKhoan}'),'')) <= 50
            AND length(coalesce(btrim(p#>>'{details,header,nganHang}'),'')) <= 150 THEN
            PERFORM portal_v2.upsert_partner_bank_account(p->>'mst',p#>>'{details,header,maSoThue}',
                p#>>'{details,header,soTaiKhoan}',p#>>'{details,header,nganHang}',false);
        END IF;
        OPEN p_result FOR SELECT v_id AS id, v_title AS title, v_date AS date, v_payload AS payload,
            v_version AS version, v_number AS voucher_number;
    ELSE
        OPEN p_result FOR SELECT NULL::text AS id, NULL::text AS title, NULL::text AS date,
            NULL::text AS payload, NULL::integer AS version, NULL::text AS voucher_number WHERE false;
    END IF;
END $$;

-- Update review_assign_v1 to optionally grant/revoke voucher.reopen when 'reopen' field is present.
CREATE OR REPLACE PROCEDURE portal_v2.review_assign_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    login text := args->>'username';
    can_review boolean := (args->>'reviewer')::boolean;
    v_target_uid text;
BEGIN
    IF NOT EXISTS(SELECT FROM portal_v2.unit_access WHERE mst=v_mst AND user_id=actor AND role='manager' FOR SHARE)
    THEN RAISE SQLSTATE 'V0403' USING MESSAGE='Yêu cầu không hợp lệ.'; END IF;
    INSERT INTO purchase.unit(mst,name) SELECT tax_code,k_name FROM public.k_orgs WHERE tax_code=v_mst ON CONFLICT DO NOTHING;
    INSERT INTO purchase.member(uid,mst,reviewer)
            SELECT u.u_id,p.mst,can_review FROM purchase.unit p CROSS JOIN public.k_users u
            WHERE p.mst=v_mst AND u.username=login
              AND (EXISTS(SELECT FROM public.k_orgs k WHERE k.u_id=u.org_u_id AND k.tax_code=p.mst)
                   OR EXISTS(SELECT FROM portal_v2.unit_access g WHERE g.mst=p.mst AND g.user_id=u.u_id))
            ON CONFLICT(uid,mst) DO UPDATE SET reviewer=excluded.reviewer
            RETURNING uid INTO v_target_uid;
    IF NOT FOUND THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Chọn người đã được cấp quyền vào sổ doanh nghiệp.'; END IF;
    IF (args->>'signer')::boolean THEN
        IF NOT can_review THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Phân công người ký cho sổ Pro.'; END IF;
        INSERT INTO portal_v2.voucher_signer(mst,uid)
                  SELECT c.mst,u.u_id FROM commerce.unit c JOIN commerce.workspace w ON c.workspace=w.id
                  CROSS JOIN public.k_users u WHERE c.mst=v_mst AND w.plan='Pro' AND u.username=login ON CONFLICT DO NOTHING;
        IF NOT FOUND AND NOT EXISTS(SELECT FROM portal_v2.voucher_signer s JOIN public.k_users u ON s.uid=u.u_id
            WHERE s.mst=v_mst AND u.username=login)
        THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Phân công người ký cho sổ Pro.'; END IF;
    ELSE
        DELETE FROM portal_v2.voucher_signer s USING public.k_users u WHERE u.u_id=s.uid AND s.mst=v_mst AND u.username=login;
    END IF;
    IF args ? 'reopen' THEN
        IF (args->>'reopen')::boolean THEN
            INSERT INTO portal_v2.unit_permission(mst, user_id, permission, granted_by)
            VALUES (v_mst, v_target_uid, 'voucher.reopen', actor) ON CONFLICT DO NOTHING;
        ELSE
            DELETE FROM portal_v2.unit_permission
            WHERE mst = v_mst AND user_id = v_target_uid AND permission = 'voucher.reopen';
        END IF;
    END IF;
    OPEN p_result FOR SELECT true AS ok;
END $$;

-- Update review_submit_v1: enforce voucher_check under lock and guard legacy FE losing allocations.
CREATE OR REPLACE PROCEDURE portal_v2.review_submit_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    vid uuid := (args->>'id')::uuid;
    rights record;
    v portal_v2.voucher_review%rowtype;
    v_found boolean := false;
    v_day date := (args->>'day')::date;
    doc jsonb := args->'payload';
    tab text; line jsonb; num text; tax text; series text; issue_day text; queued text; posted boolean;
    v_kind text := args->>'kind';
    l jsonb; n integer := 0; is_in boolean; item text; wh text; qty numeric;
    v_email text := nullif(btrim(doc#>>'{header,email}'),'');
    v_tk text; v_grp text; v_resolved_grp text; v_groups integer; v_locked boolean;
    v_has_year_items boolean; v_field text; v_raw text; v_link integer;
    setting portal_v2.voucher_setting;
    v_code text; v_number text; warnings jsonb; v_check jsonb;
BEGIN
    SELECT * INTO v FROM portal_v2.voucher_review WHERE mst=v_mst AND id=vid FOR UPDATE;
    v_found := FOUND;
    IF v_found THEN
        IF v.author <> actor THEN RAISE SQLSTATE 'V0409' USING MESSAGE='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.'; END IF;
        IF v.state <> 'returned' THEN
            IF (v.payload,v.day,v.kind,v.title) IS DISTINCT FROM (doc,v_day,args->>'kind',args->>'title') THEN
                RAISE SQLSTATE 'V0409' USING MESSAGE='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.';
            END IF;
            OPEN p_result FOR SELECT v.id,v.state,v.version,v.header_id,v.voucher_number,v.stt_gs,
                CASE WHEN v.header_id IS NULL
                    THEN portal_v2.payload_invoice_status(v.payload,(portal_v2.unit_setting(v_mst)).pending_invoice)
                    ELSE portal_v2.invoice_status(v_mst,v.header_id) END AS invoice_status,
                coalesce((SELECT e.value->'warnings' FROM jsonb_array_elements(v.history) WITH ORDINALITY e(value,n)
                    WHERE e.value->>'action' IN ('submit','resubmit') ORDER BY e.n DESC LIMIT 1),'[]'::jsonb) AS warnings;
            RETURN;
        END IF;
        IF args ? 'version' AND (args->>'version')::int IS DISTINCT FROM v.version THEN
            RAISE SQLSTATE 'V0409' USING MESSAGE='Chứng từ đã bị trả lại sau yêu cầu này. Tải lại trước khi gửi.';
        END IF;
        IF portal_v2.has_allocations(v.payload) AND NOT portal_v2.has_allocations(doc)
           AND coalesce((doc->>'schemaVersion')::integer, 0) < 4
           AND coalesce(doc->>'supportsAllocations', '') <> 'true' THEN
            PERFORM portal_v2.fail('V0409', 'client_upgrade_required',
                'Phiên bản giao diện cũ không hỗ trợ phân bổ nhiều đích. Tải lại ứng dụng trước khi gửi.');
        END IF;
    END IF;
    SELECT m.reviewer,p.is_open,u.opened INTO rights FROM purchase.member m JOIN purchase.period p USING(mst)
    LEFT JOIN commerce.unit u USING(mst) WHERE m.uid=actor AND m.mst=v_mst AND p.month=date_trunc('month',v_day)::date FOR SHARE OF m,p;
    IF NOT FOUND THEN RAISE SQLSTATE 'V0403' USING MESSAGE='Cần phân công người làm việc và mở kỳ của đơn vị.'; END IF;
    IF rights.is_open IS NOT TRUE OR v_day < rights.opened THEN
        PERFORM portal_v2.fail('V0400','period_locked','Kỳ đã khóa hoặc ngày chứng từ trước ngày mở sổ.');
    END IF;
    IF EXISTS(SELECT FROM portal_v2.period_lock WHERE mst=v_mst AND month=date_trunc('month',v_day)::date) THEN
        PERFORM portal_v2.fail('V0400','period_locked','Kỳ đã khóa sổ. Nhờ quản trị đơn vị mở khóa kỳ.');
    END IF;
    IF EXISTS(SELECT FROM jsonb_array_elements(doc->'entries') entry_row CROSS JOIN LATERAL (VALUES (entry_row->>'debit'),(entry_row->>'credit')) k(code)
        WHERE NOT EXISTS(SELECT FROM public.tbldmtaikhoan a WHERE a.mst=v_mst AND a.sohieutk=k.code AND a.trang_thai=1))
    THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Có tài khoản chưa mở trong sổ của đơn vị.'; END IF;
    IF extract(year FROM v_day)::text <> args->>'year' THEN
        RAISE SQLSTATE 'V0400' USING MESSAGE='Ngày chứng từ thuộc năm khác năm làm việc.';
    END IF;
    IF length(v_email) > 254 OR v_email !~ '^[^\s@]+@[^\s@]+\.[^\s@]+$' THEN
        RAISE EXCEPTION 'Email đối tác không hợp lệ.' USING ERRCODE='V0400';
    END IF;
    IF length(btrim(doc#>>'{header,soTaiKhoan}')) > 50 OR length(btrim(doc#>>'{header,nganHang}')) > 150 THEN
        RAISE EXCEPTION 'Số tài khoản tối đa 50 ký tự, tên ngân hàng tối đa 150 ký tự.' USING ERRCODE='V0400';
    END IF;
    IF coalesce(btrim(doc#>>'{header,tenDonVi}'),'') = '' AND coalesce(btrim(doc#>>'{header,tenNguoiGiaoDich}'),'') = '' THEN
        PERFORM portal_v2.fail('V0400','validation_failed','Nhập Tên đơn vị hoặc Người giao dịch. Khách lẻ thì ghi "Khách lẻ".',
            'header', NULL, 'tenDonVi');
    END IF;
    PERFORM portal_v2.check_account_details(v_mst, doc->'entries', true);

    -- Shared reconciliation check under lock (P01–P02)
    v_check := portal_v2.voucher_check(v_mst, v_kind, v_day, doc, 'submit', CASE WHEN v_found THEN v.payload ELSE NULL END);
    IF NOT (v_check->>'ok')::boolean THEN
        PERFORM portal_v2.fail_issues('V0400', 'validation_failed',
            coalesce(v_check#>>'{issues,0,message}', 'Chứng từ có số liệu đối chiếu chưa khớp.'),
            v_check->'issues');
    END IF;

    v_has_year_items := EXISTS (SELECT FROM public.tbldmvattu_hanghoa x
        WHERE x.mst=v_mst AND x.trang_thai=1 AND (x.nam IS NULL OR x.nam=extract(year FROM v_day)::int));
    FOREACH tab IN ARRAY ARRAY['stockIn','stockOut'] LOOP
        is_in := tab='stockIn';
        n := 0;
        FOR l IN SELECT jsonb_array_elements(CASE WHEN jsonb_typeof(doc->tab)='array' THEN doc->tab ELSE '[]'::jsonb END) LOOP
            n := n+1;
            item := nullif(btrim(l->>'maVatTu'),'');
            wh := nullif(btrim(CASE WHEN is_in THEN l->>'maKhoNhap' ELSE l->>'maKhoXuat' END),'');
            v_tk := nullif(btrim(CASE WHEN is_in THEN l->>'tkNhap' ELSE l->>'tkXuat' END),'');
            v_grp := nullif(btrim(l->>'maNhom'),'');
            WITH matched AS (
                SELECT i.ma_nhom,i.sohieutk FROM public.tbldmvattu_hanghoa i
                WHERE i.mst=v_mst AND i.ma_kho=wh AND i.ma_vattu=item AND i.trang_thai=1
                  AND (v_tk IS NULL OR i.sohieutk = v_tk)
                  AND (NOT v_has_year_items OR i.nam IS NULL OR i.nam=extract(year FROM v_day)::int)
                  AND (v_grp IS NULL OR i.ma_nhom=v_grp)
            )
            SELECT count(DISTINCT matched.ma_nhom),min(matched.ma_nhom),bool_or(EXISTS (
                SELECT FROM public.tbldmkhohang w WHERE w.mst=v_mst AND w.sohieutk = matched.sohieutk
                  AND w.ma_kho=wh AND coalesce(w.trang_thai,1)=0))
            INTO v_groups,v_resolved_grp,v_locked FROM matched;
            IF v_groups > 1 THEN
                RAISE EXCEPTION 'Dòng % · Chọn Nhóm vật tư cho mã %.',n,item USING ERRCODE='V0400';
            ELSIF v_groups = 0 OR v_locked THEN
                RAISE EXCEPTION 'Dòng % · Kiểm tra kho, nhóm và mã vật tư.',n USING ERRCODE='V0400';
            END IF;
            BEGIN
                v_raw := nullif(btrim(l->>'dongHachToan'),'');
                v_link := v_raw::integer;
                IF v_raw !~ '^[0-9]+$' OR v_link NOT BETWEEN 1 AND jsonb_array_length(doc->'entries') THEN
                    RAISE EXCEPTION 'Dòng % · Dòng hạch toán không hợp lệ.',n USING ERRCODE='V0400';
                END IF;
                FOREACH v_field IN ARRAY ARRAY['soLuong','soLuongTheoChungTu','donGiaVon','donGiaBan','thanhTien','thanhTienBan'] LOOP
                    v_raw := nullif(btrim(l->>v_field),'');
                    IF (v_field='soLuong' AND (v_raw IS NULL OR v_raw::numeric <= 0))
                       OR v_raw::numeric < 0 OR v_raw::numeric >= 'Infinity'::numeric THEN
                        RAISE EXCEPTION 'Dòng % · % không hợp lệ.',n,v_field USING ERRCODE='V0400';
                    END IF;
                END LOOP;
                qty := btrim(l->>'soLuong')::numeric;
                IF is_in AND nullif(btrim(l->>'thanhTien'),'') IS NULL AND nullif(btrim(l->>'donGiaBan'),'') IS NULL THEN
                    RAISE EXCEPTION 'Dòng % · Thiếu giá trị nhập kho.',n USING ERRCODE='V0400';
                END IF;
            EXCEPTION WHEN data_exception THEN
                RAISE EXCEPTION 'Dòng % · Kiểm tra số lượng, đơn giá, thành tiền và dòng hạch toán.',n USING ERRCODE='V0400';
            END;
        END LOOP;
    END LOOP;
    PERFORM portal_v2.check_deduction(doc, CASE WHEN upper(coalesce(nullif(btrim(doc->>'currency'),''),'VND'))='VND' THEN 0 ELSE 2 END);
    setting := portal_v2.unit_setting(v_mst);
    IF setting.pending_invoice THEN
        n := 0;
        FOR l IN SELECT jsonb_array_elements(portal_v2.rows_of(doc,'invoiceOut')) LOOP
            n := n+1;
            IF (coalesce(btrim(l->>'soHoaDon'),'')='') <> (coalesce(btrim(l->>'ngayHoaDon'),'')='') THEN
                PERFORM portal_v2.fail('V0400','validation_failed',format(
                    'Dòng %s · Nhập cả số và ngày hóa đơn, hoặc để trống cả hai nếu chờ phát hành.',n),
                    'invoiceOut', n, CASE WHEN coalesce(btrim(l->>'soHoaDon'),'')='' THEN 'soHoaDon' ELSE 'ngayHoaDon' END);
            END IF;
        END LOOP;
    END IF;
    FOREACH tab IN ARRAY ARRAY['invoiceIn','invoiceOut'] LOOP
        FOR line IN SELECT value FROM jsonb_array_elements(CASE WHEN jsonb_typeof(doc->tab)='array' THEN doc->tab ELSE '[]'::jsonb END) LOOP
            num := btrim(coalesce(line->>'soHoaDon',''));
            tax := btrim(coalesce(line->>'maSoThue',''));
            IF num='' OR (tax='' AND tab='invoiceIn') THEN CONTINUE; END IF;
            series := coalesce(nullif(btrim(line->>'kyHieu'),''),doc#>>'{invoice,series}','');
            issue_day := coalesce(line->>'ngayHoaDon','');
            SELECT EXISTS(SELECT FROM (
                SELECT mst,mst_nguoi_muaban,kyhieu_hoadon,so_hoadon,ngay_hoadon FROM public.tblchungtu_dtl_hoadon WHERE tab='invoiceIn'
                UNION ALL
                SELECT mst,mst_nguoi_muaban,kyhieu_hoadon,so_hoadon,ngay_hoadon FROM public.tblchungtu_dtl_hoadon_banra WHERE tab='invoiceOut'
            ) AS h WHERE h.mst=v_mst AND (tab='invoiceOut' OR h.mst_nguoi_muaban=tax) AND upper(coalesce(h.kyhieu_hoadon,''))=upper(series)
                AND h.so_hoadon=num AND (portal_v2.voucher_day(issue_day) IS NULL
                OR extract(year FROM h.ngay_hoadon)=extract(year FROM portal_v2.voucher_day(issue_day)))) INTO posted;
            IF posted THEN
                PERFORM portal_v2.fail('V0409','invoice_duplicate','Hóa đơn ký hiệu '||series||' số '||num
                    ||CASE WHEN tab='invoiceIn' THEN ' của MST '||tax ELSE '' END||' đã có trong sổ.', tab, NULL, 'soHoaDon');
            END IF;
            SELECT q.title INTO queued FROM portal_v2.voucher_review q
                CROSS JOIN LATERAL jsonb_array_elements(coalesce(q.payload->tab,'[]'::jsonb)) x
            WHERE q.mst=v_mst AND q.id<>vid AND q.state IN ('pending','approved','returned')
                AND x->>'soHoaDon'=num AND (tab='invoiceOut' OR x->>'maSoThue'=tax)
                AND (tab='invoiceIn' OR portal_v2.voucher_day(issue_day) IS NULL OR portal_v2.voucher_day(x->>'ngayHoaDon') IS NULL
                    OR extract(year FROM portal_v2.voucher_day(x->>'ngayHoaDon'))=extract(year FROM portal_v2.voucher_day(issue_day)))
                AND upper(coalesce(nullif(x->>'kyHieu',''),q.payload#>>'{invoice,series}',''))=upper(series) LIMIT 1;
            IF FOUND THEN
                PERFORM portal_v2.fail('V0409','invoice_duplicate','Hóa đơn ký hiệu '||series||' số '||num
                    ||' đang nằm trong chứng từ chờ duyệt "'||coalesce(queued,'')||'".', tab, NULL, 'soHoaDon');
            END IF;
        END LOOP;
    END LOOP;
    v_code := portal_v2.voucher_kind_code(v_kind);
    PERFORM portal_v2.assert_number_scope(v_mst,'voucher_review',vid::text,v_code,extract(year FROM v_day)::int);
    warnings := portal_v2.stock_warnings(v_mst,v_day,doc) || portal_v2.stock_detail_warnings(v_mst,doc);
    INSERT INTO portal_v2.voucher_review(mst,id,author,day,kind,title,payload,state,version,history,signing_required)
            VALUES(v_mst,vid,actor,v_day,args->>'kind',args->>'title',doc::jsonb,'pending',1,jsonb_build_array(jsonb_build_object('action','submit','actor',actor::text,'at',now(),
                'pendingInvoice',setting.pending_invoice,'warnings',warnings)),EXISTS(SELECT FROM portal_v2.voucher_signer s JOIN purchase.member p USING(mst,uid)
                JOIN public.k_users u ON u.u_id=s.uid WHERE s.mst=v_mst AND p.reviewer
                AND (EXISTS(SELECT FROM portal_v2.unit_access g WHERE g.mst=s.mst AND g.user_id=s.uid)
                  OR EXISTS(SELECT FROM public.k_orgs k WHERE k.u_id=u.org_u_id AND k.tax_code=s.mst))))
            ON CONFLICT(mst,id) DO NOTHING;
    SELECT * INTO STRICT v FROM portal_v2.voucher_review WHERE mst=v_mst AND id=vid FOR UPDATE;
    IF v.author <> actor THEN RAISE SQLSTATE 'V0409' USING MESSAGE='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.'; END IF;
    IF v.state = 'returned' THEN
        -- Resubmitting never restores prior approval or signature (P03/F-09)
        UPDATE portal_v2.voucher_review SET day=v_day,kind=args->>'kind',title=args->>'title',payload=doc,
            state='pending',version=version+1,approved_by=NULL,signed_by=NULL,
            history=history||jsonb_build_object('action','resubmit','actor',actor,'at',now(),
                'pendingInvoice',setting.pending_invoice,'warnings',warnings)
        WHERE mst=v_mst AND id=vid;
    ELSIF (v.payload,v.day,v.kind,v.title) IS DISTINCT FROM (doc,v_day,args->>'kind',args->>'title') THEN
        RAISE SQLSTATE 'V0409' USING MESSAGE='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.';
    END IF;
    IF (SELECT r.voucher_number IS NULL FROM portal_v2.voucher_review r WHERE r.mst=v_mst AND r.id=vid) THEN
        SELECT n.voucher_number INTO v_number FROM portal_v2.voucher_number_registry n
            WHERE n.mst=v_mst AND n.source_type='voucher_review' AND n.source_id=vid::text;
        IF v_number IS NULL AND setting.numbering='on_create' THEN
            v_number := portal_v2.next_voucher_number(v_mst,extract(year FROM v_day)::int,v_code,'voucher_review',vid::text);
        END IF;
        IF v_number IS NOT NULL THEN
            UPDATE portal_v2.voucher_review SET voucher_number=v_number WHERE mst=v_mst AND id=vid;
        END IF;
    END IF;
    IF coalesce(doc#>>'{header,luuTaiKhoan}','') <> 'false' THEN
        PERFORM portal_v2.upsert_partner_bank_account(v_mst,doc#>>'{header,maSoThue}',
            doc#>>'{header,soTaiKhoan}',doc#>>'{header,nganHang}',false);
    END IF;
    OPEN p_result FOR SELECT id,state,version,header_id,voucher_number,stt_gs,
        portal_v2.payload_invoice_status(doc,setting.pending_invoice) AS invoice_status, warnings AS warnings
        FROM portal_v2.voucher_review WHERE mst=v_mst AND id=vid;
END $$;

-- Update review_decide_v1: re-run voucher_check under lock on approve/sign/post,
-- mark cost_dirty when posting stock movements.
CREATE OR REPLACE PROCEDURE portal_v2.review_decide_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    vid uuid := (args->>'id')::uuid;
    rights record;
    v portal_v2.voucher_review%rowtype;
    v_day date;
    op text := args->>'action';
    next_state text;
    hdr text;
    v_num text;
    v_stt integer;
    warnings jsonb := '[]';
    v_check jsonb;
    v_row jsonb;
BEGIN
    SELECT * INTO v FROM portal_v2.voucher_review WHERE mst=v_mst AND id=vid FOR UPDATE;
    IF NOT FOUND THEN RAISE SQLSTATE 'V0404' USING MESSAGE='Yêu cầu không hợp lệ.'; END IF;
    hdr := v.header_id;
    v_num := v.voucher_number;
    v_stt := v.stt_gs;
    v_day := v.day;
    IF extract(year FROM v_day)::text IS DISTINCT FROM args->>'year' THEN
        RAISE SQLSTATE 'V0400' USING MESSAGE='Chọn đúng năm làm việc.';
    END IF;
    SELECT m.reviewer,p.is_open,u.opened INTO rights FROM purchase.member m JOIN purchase.period p USING(mst)
    LEFT JOIN commerce.unit u USING(mst) WHERE m.uid=actor AND m.mst=v_mst AND p.month=date_trunc('month',v_day)::date FOR SHARE OF m,p;
    IF NOT FOUND THEN RAISE SQLSTATE 'V0403' USING MESSAGE='Cần phân công người làm việc và mở kỳ của đơn vị.'; END IF;
    IF rights.is_open IS NOT TRUE OR v_day < rights.opened THEN
        PERFORM portal_v2.fail('V0400','period_locked','Kỳ đã khóa hoặc ngày chứng từ trước ngày mở sổ.');
    END IF;
    IF EXISTS(SELECT FROM portal_v2.period_lock WHERE mst=v_mst AND month=date_trunc('month',v_day)::date) THEN
        PERFORM portal_v2.fail('V0400','period_locked','Kỳ đã khóa sổ. Nhờ quản trị đơn vị mở khóa kỳ.');
    END IF;
    IF rights.reviewer IS NOT TRUE OR actor = v.author THEN RAISE SQLSTATE 'V0403' USING MESSAGE='Yêu cầu không hợp lệ.'; END IF;
    IF op = 'post' AND v.state = 'posted' THEN
        OPEN p_result FOR SELECT v.state,v.version,hdr AS header_id,
            coalesce(v.voucher_number,h.kyhieu_ct) AS voucher_number,coalesce(v.stt_gs,h.stt_gs) AS stt_gs,
            coalesce((SELECT e.value->'warnings' FROM jsonb_array_elements(v.history) e WHERE e.value->>'action'='post' LIMIT 1),'[]'::jsonb) AS warnings
            FROM (VALUES (hdr)) AS ref(id) LEFT JOIN public.tblchungtu_hdr h ON h.mst=v_mst AND h.id=ref.id;
        RETURN;
    END IF;
    IF v.state = 'approved' AND (args->>'version')::int = v.version-1 AND v.history->-1->>'action' = op
        AND ((op='approve' AND v.approved_by=actor) OR (op='sign' AND v.signing_required AND v.signed_by=actor)) THEN
        OPEN p_result FOR SELECT v.state,v.version,hdr AS header_id,v_num AS voucher_number,v_stt AS stt_gs,
            coalesce(v.history->-1->'warnings','[]'::jsonb) AS warnings;
        RETURN;
    END IF;
    IF op = 'return' AND v.state = 'returned' AND (args->>'version')::int = v.version-1
        AND v.history->-1->>'action' = 'return' AND v.history->-1->>'actor' = actor THEN
        OPEN p_result FOR SELECT v.state,v.version,hdr AS header_id,v_num AS voucher_number,v_stt AS stt_gs,'[]'::jsonb AS warnings;
        RETURN;
    END IF;
    IF (args->>'version')::int IS DISTINCT FROM v.version THEN
        RAISE SQLSTATE 'V0409' USING MESSAGE='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.';
    END IF;

    -- Re-verify under lock before approve / sign / post (P01–P02)
    IF op IN ('approve','sign','post') THEN
        v_check := portal_v2.voucher_check(v_mst, v.kind, v_day, v.payload, 'transition', v.payload);
        IF NOT (v_check->>'ok')::boolean THEN
            PERFORM portal_v2.fail_issues('V0400', 'validation_failed',
                coalesce(v_check#>>'{issues,0,message}', 'Chứng từ có số liệu đối chiếu chưa khớp.'),
                v_check->'issues');
        END IF;
    END IF;

    IF op='approve' AND v.state='pending' THEN next_state := 'approved';
    ELSIF op='sign' AND v.state='approved' AND v.signing_required AND v.signed_by IS NULL THEN
        IF actor = v.approved_by OR NOT EXISTS(SELECT FROM portal_v2.voucher_signer WHERE mst=v_mst AND uid=actor) THEN
            RAISE SQLSTATE 'V0403' USING MESSAGE='Cần người ký độc lập.';
        END IF;
        next_state := 'approved';
    ELSIF op='return' AND v.state='pending' AND (args->>'validReason')::boolean THEN next_state := 'returned';
    ELSIF op='post' AND v.state='approved' THEN
        IF v.signing_required AND v.signed_by IS NULL THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Chứng từ cần chữ ký cấp hai.'; END IF;
        BEGIN
            hdr := portal_v2.post_voucher(v,actor);
            SELECT kyhieu_ct,stt_gs INTO STRICT v_num,v_stt FROM public.tblchungtu_hdr WHERE mst=v_mst AND id=hdr;
        EXCEPTION
            WHEN unique_violation THEN PERFORM portal_v2.fail('V0409','invoice_duplicate','Hóa đơn hoặc mã chứng từ đã có trong sổ.');
            WHEN no_data_found OR too_many_rows THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Kiểm tra mã, tài khoản, kho và nhóm trên thẻ tài sản.';
            WHEN data_exception THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Kiểm tra tài khoản, ngày, kho, số tiền và thông tin hóa đơn.';
        END;
        -- Mark cost_dirty in the same transaction for stock movements
        FOR v_row IN SELECT value FROM jsonb_array_elements(portal_v2.rows_of(v.payload, 'stockIn')) LOOP
            PERFORM portal_v2.mark_cost_dirty(v_mst, v_day, v_row->>'maKhoNhap', v_row->>'maVatTu', v_row->>'tkNhap', 'voucher_post', hdr, actor);
        END LOOP;
        FOR v_row IN SELECT value FROM jsonb_array_elements(portal_v2.rows_of(v.payload, 'stockOut')) LOOP
            PERFORM portal_v2.mark_cost_dirty(v_mst, v_day, v_row->>'maKhoXuat', v_row->>'maVatTu', v_row->>'tkXuat', 'voucher_post', hdr, actor);
        END LOOP;
        next_state := 'posted';
    ELSE RAISE SQLSTATE 'V0400' USING MESSAGE='Kiểm tra trạng thái, thao tác và lý do trả lại.';
    END IF;
    IF op='post' THEN
        warnings := coalesce(nullif(current_setting('portal_v2.stock_warnings', true),'')::jsonb,'[]')
            || portal_v2.stock_detail_warnings(v_mst,v.payload);
    ELSIF op IN ('approve','sign') THEN
        warnings := portal_v2.stock_warnings(v_mst,v_day,v.payload) || portal_v2.stock_detail_warnings(v_mst,v.payload);
    END IF;
    IF op='sign' OR (op='approve' AND NOT v.signing_required) THEN
        v_num := coalesce(nullif(btrim(v.voucher_number),''),portal_v2.next_voucher_number(
            v_mst,extract(year FROM v_day)::int,portal_v2.voucher_kind_code(v.kind),'voucher_review',v.id::text));
    END IF;
    UPDATE portal_v2.voucher_review SET state=next_state,version=version+1,header_id=hdr,
        voucher_number=coalesce(v_num,voucher_number),stt_gs=coalesce(v_stt,stt_gs),
        approved_by=CASE WHEN op='approve' THEN actor ELSE approved_by END,
        signed_by=CASE WHEN op='sign' THEN actor ELSE signed_by END,
        history=history||jsonb_build_object('action',op,'actor',actor,'reason',args->>'reason','at',now(),'warnings',warnings)
    WHERE mst=v_mst AND id=vid;
    OPEN p_result FOR SELECT next_state AS state,v.version+1 AS version,hdr AS header_id,v_num AS voucher_number,v_stt AS stt_gs,
        warnings AS warnings;
END $$;

-- P03 & F-09 (CT05–CT07, R3-20): Reopen approved (including signed) unposted portal voucher.
CREATE OR REPLACE PROCEDURE portal_v2.review_reopen_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    vid uuid := (args->>'id')::uuid;
    v_req_id uuid := (args->>'requestId')::uuid;
    v_expected integer := (args->>'version')::integer;
    v_reason text := btrim(coalesce(args->>'reason', ''));
    v portal_v2.voucher_review%rowtype;
    v_snap portal_v2.voucher_reopen_snapshot%rowtype;
    v_snap_id uuid;
    rights record;
BEGIN
    IF length(v_reason) NOT BETWEEN 1 AND 500 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Lý do mở lại phải từ 1 đến 500 ký tự.');
    END IF;

    -- Permission check: separate voucher.reopen right required (default ungranted)
    IF NOT EXISTS (
        SELECT 1 FROM portal_v2.unit_permission
        WHERE mst = v_mst AND user_id = actor AND permission = 'voucher.reopen'
    ) THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Bạn không có quyền mở lại chứng từ đã duyệt.');
    END IF;

    -- Lock voucher first in deterministic order
    SELECT * INTO v FROM portal_v2.voucher_review WHERE mst = v_mst AND id = vid FOR UPDATE;
    IF NOT FOUND THEN
        PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy chứng từ.');
    END IF;

    -- Scope year check
    IF extract(year FROM v.day)::text IS DISTINCT FROM args->>'year' THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Chọn đúng năm làm việc.');
    END IF;

    -- Author cannot reopen their own voucher (P03, CT05)
    IF actor = v.author THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Người lập không được tự mở lại chứng từ của mình.');
    END IF;

    -- Idempotency check by requestId
    SELECT * INTO v_snap FROM portal_v2.voucher_reopen_snapshot
    WHERE mst = v_mst AND source_type = 'voucher_review' AND source_id = vid AND request_id = v_req_id;
    IF FOUND THEN
        IF v_snap.reopened_by = actor AND v_snap.prior_version = v_expected AND v_snap.reason = v_reason THEN
            OPEN p_result FOR SELECT vid::text AS id, 'returned'::text AS state, v_snap.new_version AS version,
                v_snap.voucher_number AS voucher_number, v_snap.prior_signing_required AS "requiresSignature";
            RETURN;
        END IF;
        PERFORM portal_v2.fail('V0409', 'request_conflict', 'Mã yêu cầu mở lại đã được dùng với nội dung khác.');
    END IF;

    -- Lock period and verify open
    SELECT m.reviewer, p.is_open, u.opened INTO rights
    FROM purchase.member m JOIN purchase.period p USING(mst)
    LEFT JOIN commerce.unit u USING(mst)
    WHERE m.uid = actor AND m.mst = v_mst AND p.month = date_trunc('month', v.day)::date
    FOR SHARE OF m, p;
    IF NOT FOUND THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Chưa được phân công đơn vị hoặc chưa mở kỳ.');
    END IF;
    IF rights.is_open IS NOT TRUE OR v.day < rights.opened
       OR EXISTS (SELECT 1 FROM portal_v2.period_lock WHERE mst = v_mst AND month = date_trunc('month', v.day)::date) THEN
        PERFORM portal_v2.fail('V0409', 'period_locked', 'Kỳ kế toán đã khóa sổ, không thể mở lại chứng từ.');
    END IF;

    -- State checks
    IF v.state = 'posted' THEN
        PERFORM portal_v2.fail('V0409', 'already_posted', 'Chứng từ đã ghi sổ, chỉ lập chứng từ điều chỉnh.');
    END IF;
    IF v.state <> 'approved' THEN
        PERFORM portal_v2.fail('V0409', 'version_conflict', 'Chỉ được mở lại chứng từ ở trạng thái đã duyệt chưa ghi sổ.');
    END IF;
    IF v.version IS DISTINCT FROM v_expected THEN
        PERFORM portal_v2.fail('V0409', 'version_conflict', 'Chứng từ đã thay đổi. Tải lại trước khi mở lại.');
    END IF;

    -- 1) Record immutable snapshot BEFORE clearing approval/signature (F-09, R3-20)
    INSERT INTO portal_v2.voucher_reopen_snapshot(
        mst, source_type, source_id, request_id, prior_version, new_version, prior_state,
        voucher_number, author, prior_approved_by, prior_signed_by, prior_signing_required,
        prior_payload, prior_history, reopened_by, reason
    ) VALUES (
        v_mst, 'voucher_review', vid, v_req_id, v.version, v.version + 1, v.state,
        v.voucher_number, v.author, v.approved_by, v.signed_by, v.signing_required,
        v.payload, v.history, actor, v_reason
    ) RETURNING id INTO v_snap_id;

    -- 2) Clear effective approval and signature, keep id and voucher_number, bump version, set returned
    UPDATE portal_v2.voucher_review
    SET state = 'returned',
        version = version + 1,
        approved_by = NULL,
        signed_by = NULL,
        history = history || jsonb_build_object(
            'action', 'reopen',
            'actor', actor,
            'reopenedBy', actor,
            'reason', v_reason,
            'at', now(),
            'reopenedAt', now(),
            'snapshotId', v_snap_id,
            'priorVersion', v.version,
            'priorApprovedBy', v.approved_by,
            'priorSignedBy', v.signed_by,
            'requiresSignature', v.signing_required
        )
    WHERE mst = v_mst AND id = vid AND version = v_expected;

    OPEN p_result FOR SELECT vid::text AS id, 'returned'::text AS state, (v.version + 1) AS version,
        v.voucher_number AS voucher_number, v.signing_required AS "requiresSignature";
END $$;

-- F-08 (R3-15): Direct-post preparation and finalization for C133 POST /core/upsert-tax-doc when approval is disabled.
CREATE OR REPLACE PROCEDURE portal_v2.core_direct_prepare_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_year integer := (p->>'year')::integer;
    v_day date := portal_v2.voucher_day(p->>'day');
    v_kind text := p->>'kind';
    v_code text := portal_v2.voucher_kind_code(v_kind);
    v_doc jsonb := p->'payload';
    v_source_id text := nullif(btrim(p->>'sourceId'), '');
    v_check jsonb;
    v_num text;
    v_stt integer;
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL OR v_day IS NULL THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Thiếu thông tin đơn vị, người dùng hoặc ngày chứng từ.');
    END IF;
    -- Verify unit access (either org home user or granted unit_access)
    IF NOT EXISTS (SELECT 1 FROM portal_v2.unit_access WHERE mst = v_mst AND user_id = v_uid)
       AND NOT EXISTS (SELECT 1 FROM public.k_users u JOIN public.k_orgs o ON o.u_id = u.org_u_id
                       WHERE u.u_id = v_uid AND o.tax_code = v_mst) THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Không có quyền ghi chứng từ cho đơn vị này.');
    END IF;
    IF extract(year FROM v_day)::integer IS DISTINCT FROM v_year THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Ngày chứng từ không thuộc năm tài chính đang chọn.');
    END IF;
    -- Check period open
    IF EXISTS (SELECT 1 FROM portal_v2.period_lock WHERE mst = v_mst AND month = date_trunc('month', v_day)::date)
       OR EXISTS (SELECT 1 FROM purchase.period WHERE mst = v_mst AND month = date_trunc('month', v_day)::date AND NOT is_open) THEN
        PERFORM portal_v2.fail('V0409', 'period_locked', 'Kỳ kế toán đã khóa sổ.');
    END IF;

    -- Shared voucher check under lock
    v_check := portal_v2.voucher_check(v_mst, v_kind, v_day, v_doc, 'submit', NULL);
    IF NOT (v_check->>'ok')::boolean THEN
        PERFORM portal_v2.fail_issues('V0400', 'validation_failed',
            coalesce(v_check#>>'{issues,0,message}', 'Chứng từ có số liệu đối chiếu chưa khớp.'),
            v_check->'issues');
    END IF;

    -- Acquire shared numbering locks and allocate number + book STT atomically inside this transaction
    IF v_code IS NOT NULL AND v_source_id IS NOT NULL THEN
        v_num := portal_v2.next_voucher_number(v_mst, v_year, v_code, 'voucher_review', v_source_id);
        v_stt := portal_v2.next_book_stt(v_mst, v_year);
    END IF;

    OPEN p_result FOR SELECT true AS ok, v_num AS voucher_number, v_stt AS stt_gs;
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.core_direct_finalize_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_day date := portal_v2.voucher_day(p->>'day');
    v_hdr text := nullif(btrim(p->>'hdrId'), '');
    v_num text := nullif(btrim(p->>'voucherNumber'), '');
    v_stt integer := nullif(btrim(p->>'sttGs'), '')::integer;
    v_doc jsonb := p->'payload';
    v_row jsonb;
BEGIN
    -- QA-14 (F-08 R3-15): Ensure allocated voucher_number and stt_gs are synced onto tblchungtu_hdr & tblgiaodich_taikhoan
    IF v_mst IS NOT NULL AND v_hdr IS NOT NULL THEN
        IF v_num IS NOT NULL OR v_stt IS NOT NULL THEN
            UPDATE public.tblchungtu_hdr
            SET kyhieu_ct = CASE WHEN nullif(btrim(kyhieu_ct), '') IS NULL THEN coalesce(v_num, kyhieu_ct) ELSE kyhieu_ct END,
                stt_gs = CASE WHEN stt_gs IS NULL THEN coalesce(v_stt, stt_gs) ELSE stt_gs END
            WHERE mst = v_mst AND id = v_hdr;
        END IF;
        IF v_stt IS NOT NULL THEN
            UPDATE public.tblgiaodich_taikhoan
            SET stt_gs = v_stt
            WHERE mst = v_mst AND hdr_id = v_hdr AND stt_gs IS DISTINCT FROM v_stt;
        END IF;
    END IF;
    IF v_mst IS NOT NULL AND v_day IS NOT NULL THEN
        FOR v_row IN SELECT value FROM jsonb_array_elements(portal_v2.rows_of(v_doc, 'stockIn')) LOOP
            PERFORM portal_v2.mark_cost_dirty(v_mst, v_day,
                coalesce(v_row->>'maKhoNhap', v_row->>'tk_no_ma_kho'),
                coalesce(v_row->>'maVatTu', v_row->>'ma_vattu'),
                coalesce(v_row->>'tkNhap', v_row->>'tk_no'),
                'core_direct_post', v_hdr, v_uid);
        END LOOP;
        FOR v_row IN SELECT value FROM jsonb_array_elements(portal_v2.rows_of(v_doc, 'stockOut')) LOOP
            PERFORM portal_v2.mark_cost_dirty(v_mst, v_day,
                coalesce(v_row->>'maKhoXuat', v_row->>'tk_co_ma_kho'),
                coalesce(v_row->>'maVatTu', v_row->>'ma_vattu'),
                coalesce(v_row->>'tkXuat', v_row->>'tk_co'),
                'core_direct_post', v_hdr, v_uid);
        END LOOP;
    END IF;
    OPEN p_result FOR SELECT true AS ok, v_num AS voucher_number, v_stt AS stt_gs;
END $$;

-- QA-05: Expose may_reopen & approved_by_name in portal_v2.review_queue_v1 and purchase.workspace_v1
CREATE OR REPLACE PROCEDURE portal_v2.review_queue_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
BEGIN
    OPEN p_result FOR
    SELECT v.id, v.day, v.kind, v.title, v.state, v.version, v.header_id,
           coalesce(v.voucher_number, h.kyhieu_ct) AS voucher_number,
           coalesce(v.stt_gs, h.stt_gs) AS stt_gs,
           v.payload::text AS body, v.history::text AS history,
           v.signing_required, v.signed_by, v.approved_by,
           (SELECT coalesce(nullif(btrim(u.fullname), ''), u.username)
            FROM public.k_users u WHERE u.u_id = v.approved_by LIMIT 1) AS approved_by_name,
           EXISTS (SELECT 1 FROM portal_v2.voucher_signer s WHERE s.mst = v.mst AND s.uid = m.uid)
               AND v.approved_by <> m.uid AND v.author <> m.uid AS may_sign,
           v.author = m.uid AS mine,
           m.reviewer AND v.author <> m.uid AS may_review,
           EXISTS (SELECT 1 FROM portal_v2.unit_permission up
                   WHERE up.mst = v.mst AND up.user_id = m.uid AND up.permission = 'voucher.reopen')
               AND v.author <> m.uid AS may_reopen,
           portal_v2.invoice_status(v.mst, v.header_id) AS invoice_status,
           CASE WHEN v.header_id IS NULL THEN '[]'::jsonb ELSE portal_v2.invoice_lines(v.mst, v.header_id) END AS invoice_lines
    FROM portal_v2.voucher_review v
    JOIN purchase.member m USING(mst)
    LEFT JOIN public.tblchungtu_hdr h ON h.mst = v.mst AND h.id = v.header_id
    WHERE m.mst = v_mst AND m.uid = actor AND (m.reviewer OR v.author = m.uid)
      AND extract(year FROM v.day) = (args->>'year')::int
    ORDER BY v.day DESC, v.id;
END $$;

CREATE OR REPLACE PROCEDURE purchase.workspace_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_actor text := p->>'uid';
    unit_id text := p->>'mst';
    first_day date := (p->>'month')::date;
    workspace_data jsonb;
    v_has_reopen boolean;
    v_docs jsonb;
BEGIN
    workspace_data := purchase.workspace(v_actor, unit_id, first_day);
    v_has_reopen := EXISTS (
        SELECT 1 FROM portal_v2.unit_permission up
        WHERE up.mst = unit_id AND up.user_id = v_actor AND up.permission = 'voucher.reopen'
    );
    SELECT coalesce(jsonb_agg(
        d || jsonb_build_object(
            'may_reopen', (v_has_reopen AND NOT coalesce((d->>'mine')::boolean, false)),
            'approved_by_name', (
                SELECT h->>'actor' FROM jsonb_array_elements(coalesce(d->'history', '[]'::jsonb)) h
                WHERE h->>'action' = 'APPROVE' ORDER BY h->>'at' DESC LIMIT 1
            )
        )
    ), '[]'::jsonb) INTO v_docs
    FROM jsonb_array_elements(coalesce(workspace_data->'docs', '[]'::jsonb)) d;

    OPEN p_result FOR
    SELECT (workspace_data || jsonb_build_object(
        'docs', v_docs,
        'may_reopen', v_has_reopen,
        'payments', coalesce((
            SELECT jsonb_agg(jsonb_build_object('id', pay.id, 'receipt', pay.receipt, 'amount', pay.amount,
                        'day', pay.day::text, 'header_id', pay.header_id,
                        'voucher_number', h.kyhieu_ct, 'stt_gs', h.stt_gs) ORDER BY pay.created_at)
            FROM purchase.payment pay JOIN purchase.receipt r ON r.id = pay.receipt
            LEFT JOIN public.tblchungtu_hdr h ON h.mst = r.mst AND h.id = pay.header_id
            JOIN purchase.member m ON m.mst = r.mst
            WHERE m.uid = v_actor AND r.mst = unit_id AND r.month = first_day
        ), '[]'::jsonb)
    )) AS data;
END $$;

-- Update purchase.change_receipt (C003): add REOPEN action (P03/F-09), enforce assert_number_scope on SUBMIT/APPROVE,
-- and mark cost_dirty when POST completes.
CREATE OR REPLACE FUNCTION purchase.change_receipt(actor text, actor_name text, unit_id text, period_start date,
    doc_id uuid, expected integer, action text, payload jsonb, reason text) RETURNS integer
LANGUAGE plpgsql AS $$
DECLARE
    doc purchase.receipt;
    can_review boolean;
    open_period boolean;
    next_status text;
    h text; v_num text; v_stt integer;
    on_create boolean := (portal_v2.unit_setting(unit_id)).numbering = 'on_create';
    v_year integer := extract(year FROM coalesce(portal_v2.voucher_day(payload->>'date'), period_start));
    v_doc_year integer;
    v_req_id uuid;
    v_snap portal_v2.voucher_reopen_snapshot%rowtype;
    v_snap_id uuid;
    v_trimmed_reason text := btrim(coalesce(reason, ''));
    v_line jsonb;
BEGIN
    SELECT reviewer INTO can_review FROM purchase.member WHERE uid=actor AND mst=unit_id FOR SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Bạn chưa được giao đơn vị này.' USING ERRCODE='42501'; END IF;
    SELECT is_open INTO open_period FROM purchase.period WHERE mst=unit_id AND month=period_start FOR SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Kỳ kế toán chưa được thiết lập.' USING ERRCODE='P0001'; END IF;
    IF EXISTS (SELECT FROM portal_v2.period_lock WHERE mst=unit_id AND month=period_start) THEN
        open_period := false;
    END IF;
    IF action='SAVE' AND expected=0 THEN
        IF NOT open_period THEN RAISE EXCEPTION 'Kỳ kế toán đã khóa.'; END IF;
        INSERT INTO purchase.receipt(id,mst,month,status,owner_uid,body,history)
          VALUES(doc_id,unit_id,period_start,'DRAFT',actor,payload,
           jsonb_build_array(jsonb_build_object('action','SAVE','actor',actor_name,'at',now())))
          ON CONFLICT(id) DO NOTHING;
        IF FOUND THEN
            IF on_create THEN
                UPDATE purchase.receipt SET voucher_number=portal_v2.next_voucher_number(
                    unit_id,v_year,'PN','purchase_receipt',doc_id::text) WHERE id=doc_id;
            END IF;
            RETURN 1;
        END IF;
    END IF;
    SELECT * INTO doc FROM purchase.receipt WHERE id=doc_id AND mst=unit_id AND month=period_start FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Không tìm thấy chứng từ trong kỳ này.' USING ERRCODE='P0002'; END IF;

    -- P03/F-09 REOPEN branch for purchase.receipt
    IF action = 'REOPEN' THEN
        IF length(v_trimmed_reason) NOT BETWEEN 1 AND 500 THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed', 'Lý do mở lại phải từ 1 đến 500 ký tự.');
        END IF;
        IF NOT EXISTS (SELECT 1 FROM portal_v2.unit_permission
                       WHERE mst = unit_id AND user_id = actor AND permission = 'voucher.reopen') THEN
            PERFORM portal_v2.fail('V0403', 'not_allowed', 'Bạn không có quyền mở lại phiếu mua hàng đã duyệt.');
        END IF;
        IF actor = doc.owner_uid THEN
            PERFORM portal_v2.fail('V0403', 'not_allowed', 'Người lập không được tự mở lại phiếu của mình.');
        END IF;
        v_req_id := nullif(btrim(coalesce(payload->>'requestId', '')), '')::uuid;
        IF v_req_id IS NOT NULL THEN
            SELECT * INTO v_snap FROM portal_v2.voucher_reopen_snapshot
            WHERE mst = unit_id AND source_type = 'purchase_receipt' AND source_id = doc_id AND request_id = v_req_id;
            IF FOUND THEN
                IF v_snap.reopened_by = actor AND v_snap.prior_version = expected AND v_snap.reason = v_trimmed_reason THEN
                    RETURN v_snap.new_version;
                END IF;
                PERFORM portal_v2.fail('V0409', 'request_conflict', 'Mã yêu cầu mở lại đã dùng với nội dung khác.');
            END IF;
        END IF;
        IF doc.status = 'POSTED' THEN
            PERFORM portal_v2.fail('V0409', 'already_posted', 'Phiếu mua hàng đã ghi sổ, không thể mở lại.');
        END IF;
        IF EXISTS (SELECT 1 FROM purchase.payment WHERE receipt = doc_id) THEN
            PERFORM portal_v2.fail('V0409', 'dependent_payment', 'Phiếu mua hàng đã có thanh toán liên quan.');
        END IF;
        IF doc.status <> 'APPROVED' THEN
            PERFORM portal_v2.fail('V0409', 'version_conflict', 'Chỉ mở lại phiếu ở trạng thái đã duyệt.');
        END IF;
        IF doc.version <> expected THEN
            PERFORM portal_v2.fail('V0409', 'version_conflict', 'Chứng từ đã thay đổi. Hãy tải lại.');
        END IF;
        IF NOT open_period THEN
            PERFORM portal_v2.fail('V0409', 'period_locked', 'Kỳ kế toán đã khóa.');
        END IF;
        INSERT INTO portal_v2.voucher_reopen_snapshot(
            mst, source_type, source_id, request_id, prior_version, new_version, prior_state,
            voucher_number, author, prior_approved_by, prior_signed_by, prior_signing_required,
            prior_payload, prior_history, reopened_by, reason
        ) VALUES (
            unit_id, 'purchase_receipt', doc_id, coalesce(v_req_id, gen_random_uuid()),
            doc.version, doc.version + 1, doc.status, doc.voucher_number, doc.owner_uid,
            (SELECT h.value->>'actor' FROM jsonb_array_elements(doc.history) WITH ORDINALITY h(value, n)
             WHERE h.value->>'action' = 'APPROVE' ORDER BY h.n DESC LIMIT 1),
            NULL, false, doc.body, doc.history, actor, v_trimmed_reason
        ) RETURNING id INTO v_snap_id;
        UPDATE purchase.receipt SET version = version + 1, status = 'DRAFT',
            history = history || jsonb_build_object('action','REOPEN','actor',actor_name,'at',now(),'reason',v_trimmed_reason,'snapshotId',v_snap_id)
        WHERE id = doc_id AND version = expected;
        RETURN doc.version + 1;
    END IF;

    IF action IN ('APPROVE','RETURN','POST') AND (NOT can_review OR actor=doc.owner_uid) THEN
        RAISE EXCEPTION 'Cần người duyệt được phân công, khác người lập.' USING ERRCODE='42501';
    END IF;
    IF action IN ('SUBMIT','SAVE') AND actor<>doc.owner_uid THEN
        RAISE EXCEPTION 'Chỉ người lập được sửa hoặc gửi duyệt.' USING ERRCODE='42501';
    END IF;
    IF action='APPROVE' AND doc.status='APPROVED' AND expected=doc.version-1
        AND doc.history->-1->>'action'='APPROVE' AND doc.history->-1->>'actor'=actor_name THEN
        RETURN doc.version;
    END IF;
    IF action='POST' AND doc.status='POSTED' THEN RETURN doc.version; END IF;
    IF action='SAVE' AND expected=0 AND doc.body=payload AND doc.version=1 THEN RETURN 1; END IF;
    IF doc.version<>expected THEN RAISE EXCEPTION 'Chứng từ đã thay đổi. Hãy tải lại.'; END IF;
    IF NOT open_period THEN RAISE EXCEPTION 'Kỳ kế toán đã khóa.'; END IF;

    v_doc_year := extract(year FROM coalesce(portal_v2.voucher_day(doc.body->>'date'), period_start));

    IF action='SAVE' AND doc.status='DRAFT' THEN
        next_status:='DRAFT';
        PERFORM portal_v2.assert_number_scope(unit_id,'purchase_receipt',doc_id::text,'PN',v_year);
        IF on_create AND doc.voucher_number IS NULL THEN
            v_num := portal_v2.next_voucher_number(unit_id,v_year,'PN','purchase_receipt',doc_id::text);
        END IF;
    ELSIF action='SUBMIT' AND doc.status='DRAFT' THEN
        PERFORM portal_v2.assert_number_scope(unit_id,'purchase_receipt',doc_id::text,'PN',v_doc_year);
        IF NOT EXISTS (SELECT 1 FROM public.tblkhachhang_nhacungcap WHERE mst=unit_id
                       AND id=portal_v2.partner_resolve(unit_id,'customer',doc.body->>'supplier') AND trang_thai=1)
        THEN RAISE EXCEPTION 'Nhà cung cấp đã ngừng sử dụng.'; END IF;
        IF EXISTS (
            SELECT FROM jsonb_array_elements(doc.body->'lines') l WHERE NOT EXISTS (
              SELECT FROM public.tbldmvattu_hanghoa i WHERE i.mst=unit_id AND i.ma_vattu=l->>'sku'
                AND i.ma_kho=l->>'warehouse' AND i.ma_nhom=l->>'group' AND i.sohieutk=l->>'account'
                AND i.trang_thai=1 AND (i.nam IS NULL OR i.nam=extract(year FROM period_start)))
        ) THEN RAISE EXCEPTION 'Có vật tư không còn hiệu lực trong kỳ.'; END IF;
        next_status:='PENDING';
    ELSIF action='RETURN' AND doc.status='PENDING' AND length(btrim(reason)) BETWEEN 1 AND 500 THEN next_status:='DRAFT';
    ELSIF action='APPROVE' AND doc.status='PENDING' THEN
        PERFORM portal_v2.assert_number_scope(unit_id,'purchase_receipt',doc_id::text,'PN',v_doc_year);
        next_status:='APPROVED';
        v_num := coalesce(nullif(btrim(doc.voucher_number),''),portal_v2.next_voucher_number(
            unit_id,extract(year FROM (doc.body->>'date')::date)::int,'PN','purchase_receipt',doc_id::text));
    ELSIF action='POST' AND doc.status='APPROVED' THEN
        PERFORM portal_v2.assert_number_scope(unit_id,'purchase_receipt',doc_id::text,'PN',v_doc_year);
        next_status:='POSTED';
        h:=purchase.post_receipt(doc,actor_name);
        SELECT kyhieu_ct,stt_gs INTO STRICT v_num,v_stt FROM public.tblchungtu_hdr WHERE mst=unit_id AND id=h;
        FOR v_line IN SELECT value FROM jsonb_array_elements(doc.body->'lines') LOOP
            PERFORM portal_v2.mark_cost_dirty(unit_id, (doc.body->>'date')::date, v_line->>'warehouse',
                v_line->>'sku', v_line->>'account', 'purchase_post', h, actor);
        END LOOP;
    ELSE RAISE EXCEPTION 'Thao tác không phù hợp với trạng thái chứng từ.';
    END IF;
    UPDATE purchase.receipt SET version=version+1, status=next_status,
      body=CASE WHEN action='SAVE' THEN payload ELSE body END, header_id=coalesce(h,header_id),
      voucher_number=coalesce(v_num,voucher_number), stt_gs=coalesce(v_stt,stt_gs),
      history=history||jsonb_build_object('action',action,'actor',actor_name,'at',now(),'reason',reason)
      WHERE id=doc_id;
    RETURN doc.version+1;
END $$;

-- Update purchase.change_v1 so requestId is forwarded cleanly in payload for REOPEN.
CREATE OR REPLACE PROCEDURE purchase.change_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_payload jsonb := coalesce(p->'draft', '{}'::jsonb);
BEGIN
    IF p->>'action' = 'REOPEN' AND p ? 'requestId' THEN
        v_payload := jsonb_build_object('requestId', p->>'requestId');
    END IF;
    OPEN p_result FOR SELECT purchase.change_receipt(p->>'uid',p->>'username',p->>'mst',
        (p->>'month')::date,(p->>'id')::uuid,(p->>'version')::integer,p->>'action',
        v_payload,p->>'reason') AS version;
END $$;

REVOKE EXECUTE ON FUNCTION portal_v2.fail_issues(text,text,text,jsonb),
    portal_v2.has_allocations(jsonb),
    portal_v2.mark_cost_dirty(text,date,text,text,text,text,text,text),
    portal_v2.allocate_largest_remainder(numeric,integer,jsonb),
    portal_v2.voucher_check(text,text,date,jsonb,text,jsonb) FROM PUBLIC;
REVOKE EXECUTE ON PROCEDURE portal_v2.allocate_largest_remainder_v1(text,refcursor),
    portal_v2.voucher_check_v1(text,refcursor),
    portal_v2.review_reopen_v1(text,refcursor),
    portal_v2.core_direct_prepare_v1(text,refcursor),
    portal_v2.core_direct_finalize_v1(text,refcursor) FROM PUBLIC;
COMMIT;
