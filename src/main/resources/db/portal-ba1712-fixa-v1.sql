-- FEAT-BA-1712 / TASK-BA-1712-FIX-A: costing and period-close corrections. Re-runnable.
-- Replaced routines are full copies of their latest released definition with only the fix applied.

-- A marker older than p_from means the run would leave earlier movements uncomputed (GV04).
CREATE OR REPLACE FUNCTION portal_v2.cost_pending_before(
    p_mst text, p_year integer, p_from date, p_to date,
    p_warehouses text[], p_items text[], p_scopes jsonb
) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    v_rows jsonb;
BEGIN
    IF p_from = make_date(p_year, 1, 1) OR NOT EXISTS (
        SELECT 1 FROM portal_v2.cost_dirty d
        JOIN jsonb_array_elements(p_scopes) s ON s->>'warehouse' = d.warehouse AND s->>'itemCode' = d.item_code
             AND (d.account = '' OR s->>'account' = d.account)
        WHERE d.mst = p_mst AND d.year = p_year AND d.dirty_from < p_from) THEN
        RETURN '[]'::jsonb;
    END IF;
    v_rows := portal_v2.compute_stock_cost(p_mst, p_year, make_date(p_year, 1, 1), p_to,
        p_warehouses, p_items, NULL, false)->'rows';
    RETURN coalesce((
        SELECT jsonb_agg(jsonb_build_object(
                   'code', 'cost_recalc_required', 'warehouse', x.warehouse, 'itemCode', x.item_code, 'account', x.account,
                   'date', to_char(x.first_day, 'YYYY-MM-DD'), 'message', format('Kho %s, mã %s còn phát sinh ngày %s chưa tính giá vốn. Hãy chọn Từ ngày không muộn hơn ngày đó.',
                       x.warehouse, x.item_code, to_char(x.first_day, 'DD/MM/YYYY')))
               ORDER BY x.warehouse, x.item_code, x.account)
        FROM (
            SELECT r->>'warehouse' AS warehouse, r->>'itemCode' AS item_code, r->>'account' AS account,
                   min((r->>'moveDate')::date) AS first_day
            FROM jsonb_array_elements(v_rows) r
            JOIN portal_v2.cost_dirty d ON d.mst = p_mst AND d.year = p_year AND d.warehouse = r->>'warehouse'
                 AND d.item_code = r->>'itemCode' AND (d.account = '' OR d.account = r->>'account')
            WHERE (r->>'moveDate')::date >= d.dirty_from AND (r->>'moveDate')::date < p_from
              AND r->>'direction' IN ('out', 'transfer_out', 'transfer_in')
              AND (coalesce((r->>'provisional')::boolean, false) OR nullif(r->>'computedAmount', '') IS NULL
                   OR coalesce(nullif(r->>'deltaAmount', '')::numeric, 0) <> 0)
            GROUP BY 1, 2, 3
        ) x), '[]'::jsonb);
END $$;

-- After a run is applied: a marker it reached moves to the first movement after p_to, or goes when there is none.
-- A marker inside the run's filters with no movement at all up to p_to is moved the same way: nothing before
-- p_to is left to compute, and an opening edit marks 1 January even when the item first moves later.
-- Scopes whose cost changed also mark their later movements, which now start from a different balance.
CREATE OR REPLACE FUNCTION portal_v2.settle_cost_dirty(
    p_mst text, p_year integer, p_to date, p_warehouses text[], p_items text[],
    p_scopes jsonb, p_changed jsonb, p_actor text, p_run_id uuid
) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    v_year_rows jsonb;
    v_later jsonb;
    v_mark record;
    v_scope jsonb;
    v_next date;
BEGIN
    -- Every movement of the year within the filters, computed or not.
    v_year_rows := portal_v2.compute_stock_cost(p_mst, p_year, make_date(p_year, 1, 1), make_date(p_year, 12, 31),
        p_warehouses, p_items, NULL, false)->'rows';
    SELECT coalesce(jsonb_agg(r), '[]'::jsonb) INTO v_later FROM jsonb_array_elements(v_year_rows) r
    WHERE (r->>'moveDate')::date > p_to;

    FOR v_mark IN
        SELECT d.warehouse, d.item_code, d.account FROM portal_v2.cost_dirty d
        WHERE d.mst = p_mst AND d.year = p_year AND d.dirty_from <= p_to
          AND (EXISTS (SELECT 1 FROM jsonb_array_elements(p_scopes) s
                       WHERE s->>'warehouse' = d.warehouse AND s->>'itemCode' = d.item_code
                         AND (d.account = '' OR s->>'account' = d.account))
               OR ((coalesce(cardinality(p_warehouses), 0) = 0 OR d.warehouse = ANY(p_warehouses))
                   AND (coalesce(cardinality(p_items), 0) = 0 OR d.item_code = ANY(p_items))
                   AND NOT EXISTS (SELECT 1 FROM jsonb_array_elements(v_year_rows) r
                                   WHERE r->>'warehouse' = d.warehouse AND r->>'itemCode' = d.item_code
                                     AND (d.account = '' OR r->>'account' = d.account)
                                     AND (r->>'moveDate')::date <= p_to)))
        ORDER BY d.warehouse, d.item_code, d.account
    LOOP
        SELECT min((r->>'moveDate')::date) INTO v_next FROM jsonb_array_elements(v_later) r
        WHERE r->>'warehouse' = v_mark.warehouse AND r->>'itemCode' = v_mark.item_code
          AND (v_mark.account = '' OR r->>'account' = v_mark.account);
        IF v_next IS NULL THEN
            DELETE FROM portal_v2.cost_dirty WHERE mst = p_mst AND year = p_year
              AND warehouse = v_mark.warehouse AND item_code = v_mark.item_code AND account = v_mark.account;
        ELSE
            UPDATE portal_v2.cost_dirty SET dirty_from = v_next, marked_at = now() WHERE mst = p_mst AND year = p_year
              AND warehouse = v_mark.warehouse AND item_code = v_mark.item_code AND account = v_mark.account;
        END IF;
    END LOOP;

    FOR v_scope IN SELECT DISTINCT value FROM jsonb_array_elements(p_changed) LOOP
        SELECT min((r->>'moveDate')::date) INTO v_next FROM jsonb_array_elements(v_later) r
        WHERE r->>'warehouse' = v_scope->>'warehouse' AND r->>'itemCode' = v_scope->>'itemCode'
          AND r->>'account' = v_scope->>'account';
        IF v_next IS NOT NULL THEN
            PERFORM portal_v2.mark_cost_dirty(p_mst, v_next, v_scope->>'warehouse', v_scope->>'itemCode',
                v_scope->>'account', 'cost_carry', p_run_id::text, p_actor);
        END IF;
    END LOOP;
END $$;

-- One transaction lock per (mst, year) orders every change of period figures against every period close.
-- Writers take it shared, closing and cost application take it exclusive (same key as cost_close_check).
-- Call it before reading the period state and before any row lock; years are always locked in ascending order.
CREATE OR REPLACE FUNCTION portal_v2.period_write_lock(p_mst text, VARIADIC p_days date[])
RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    v_year integer;
BEGIN
    FOR v_year IN SELECT DISTINCT extract(year FROM d)::integer FROM unnest(p_days) d WHERE d IS NOT NULL ORDER BY 1 LOOP
        PERFORM pg_advisory_xact_lock_shared(hashtextextended(concat_ws('|', 'cost', p_mst, v_year::text), 0));
    END LOOP;
END $$;

CREATE OR REPLACE FUNCTION portal_v2.period_close_lock(p_mst text, p_day date)
RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    IF p_day IS NOT NULL THEN
        PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'cost', p_mst, extract(year FROM p_day)::integer::text), 0));
    END IF;
END $$;

-- Warehouse read filter for stock reports and exports (GV10): a user with warehouse rules sees only the
-- warehouses marked readable. The Service refuses stock reports without a session user; a call without uid is
-- left unfiltered so that the previous backend keeps working between the migration and its own deployment.
CREATE OR REPLACE FUNCTION portal_v2.warehouse_readable(p_mst text, p_uid text, p_warehouse text)
RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT NOT EXISTS (SELECT 1 FROM portal_v2.warehouse_access a WHERE a.mst = p_mst AND a.user_id = p_uid)
        OR EXISTS (SELECT 1 FROM portal_v2.warehouse_access a
                   WHERE a.mst = p_mst AND a.user_id = p_uid AND a.warehouse = p_warehouse AND a.can_read)
$$;

-- Parents that hold an opening balance of their own: their detail accounts add up to nothing, the parent does not.
CREATE OR REPLACE FUNCTION portal_v2.opening_parent_totals(p_mst text)
RETURNS TABLE(code text, own_debit numeric, own_credit numeric, leaf_debit numeric, leaf_credit numeric)
LANGUAGE sql STABLE AS $$
    WITH RECURSIVE acc AS (
        SELECT sohieutk AS code, nullif(btrim(sohieutk_cha), '') AS parent,
               coalesce(du_no_dau_ky, 0) AS d, coalesce(du_co_dau_ky, 0) AS c
        FROM public.tbldmtaikhoan WHERE mst = p_mst
    ), leaf AS (
        SELECT * FROM acc a WHERE NOT EXISTS (SELECT 1 FROM acc b WHERE b.parent = a.code)
    ), up(code, anc, d, c, depth) AS (
        SELECT code, parent, d, c, 1 FROM leaf WHERE parent IS NOT NULL
        UNION ALL
        SELECT u.code, a.parent, u.d, u.c, u.depth + 1 FROM up u JOIN acc a ON a.code = u.anc
        WHERE a.parent IS NOT NULL AND u.depth < 20
    ), sums AS (
        SELECT anc, sum(d) AS d, sum(c) AS c FROM up GROUP BY anc
    )
    SELECT a.code::text, a.d, a.c, coalesce(s.d, 0), coalesce(s.c, 0)
    FROM acc a LEFT JOIN sums s ON s.anc = a.code
    WHERE EXISTS (SELECT 1 FROM acc b WHERE b.parent = a.code)
$$;

CREATE OR REPLACE FUNCTION portal_v2.opening_parent_holders(p_mst text) RETURNS text[]
LANGUAGE sql STABLE AS $$
    SELECT array_agg(t.code ORDER BY t.code) FROM portal_v2.opening_parent_totals(p_mst) t
    WHERE t.leaf_debit = 0 AND t.leaf_credit = 0 AND (t.own_debit <> 0 OR t.own_credit <> 0)
$$;

-- The rollup would overwrite such a balance, so the change is refused unless the detail accounts now add up to it.
CREATE OR REPLACE FUNCTION portal_v2.assert_opening_parents(p_mst text, p_held text[]) RETURNS void
LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_list text;
BEGIN
    SELECT string_agg(format('TK %s: %s', t.code, concat_ws(', ',
               -- Money reads as 1.000.000,5: dots for thousands, a comma before any decimals.
               CASE WHEN t.own_debit <> 0 THEN 'Nợ ' || translate(rtrim(
                   to_char(t.own_debit, 'FM999,999,999,999,999,999,990.99999999'), '.'), ',.', '.,') END,
               CASE WHEN t.own_credit <> 0 THEN 'Có ' || translate(rtrim(
                   to_char(t.own_credit, 'FM999,999,999,999,999,999,990.99999999'), '.'), ',.', '.,') END)),
               '; ' ORDER BY t.code)
    INTO v_list
    FROM portal_v2.opening_parent_totals(p_mst) t
    WHERE t.code = ANY(p_held) AND (t.own_debit <> t.leaf_debit OR t.own_credit <> t.leaf_credit);
    IF v_list IS NOT NULL THEN
        PERFORM portal_v2.fail('V0409', 'opening_parent_balance', format(
            'Tài khoản cha đang giữ số dư đầu kỳ riêng, cần phân bổ đúng số này vào các tài khoản chi tiết trong cùng lần lưu: %s.',
            v_list));
    END IF;
END $$;

-- portal_v2.cost_preview_v1: from portal-ba1712-c3-v1.sql
CREATE OR REPLACE PROCEDURE portal_v2.cost_preview_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_from date := portal_v2.voucher_day(p->>'from');
    v_to date := portal_v2.voucher_day(p->>'to');
    v_year integer;
    v_whs text[];
    v_items text[];
    v_calc jsonb;
    v_source_ver text;
    v_run_id uuid;
    v_expires timestamptz := now() + interval '15 minutes';
    v_row jsonb;
    v_page integer := greatest(1, coalesce((p->>'page')::integer, 1));
    v_size integer := greatest(1, least(100, coalesce((p->>'size')::integer, 30)));
    v_total_rows integer;
    v_paged_rows jsonb;
    v_carry jsonb;
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL OR v_from IS NULL OR v_to IS NULL OR v_from > v_to THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Chọn khoảng ngày tính giá vốn hợp lệ.');
    END IF;
    v_year := extract(year FROM v_from)::integer;
    IF extract(year FROM v_to)::integer <> v_year THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Khoảng ngày tính giá vốn phải nằm trong cùng một năm tài chính.');
    END IF;

    IF jsonb_typeof(p->'warehouseIds') = 'array' AND jsonb_array_length(p->'warehouseIds') > 0 THEN
        SELECT array_agg(value) INTO v_whs FROM jsonb_array_elements_text(p->'warehouseIds');
    END IF;
    IF jsonb_typeof(p->'itemIds') = 'array' AND jsonb_array_length(p->'itemIds') > 0 THEN
        SELECT array_agg(value) INTO v_items FROM jsonb_array_elements_text(p->'itemIds');
    END IF;

    v_source_ver := portal_v2.cost_source_version(v_mst, v_year, v_to);
    v_calc := portal_v2.compute_stock_cost(v_mst, v_year, v_from, v_to, v_whs, v_items, v_uid, false);
    v_carry := portal_v2.next_year_carry(v_mst, v_year, v_from, v_to, v_calc, v_uid);
    v_calc := jsonb_set(v_calc, '{blockers}', (v_calc->'blockers') || (v_carry->'blockers')
        || portal_v2.cost_pending_before(v_mst, v_year, v_from, v_to, v_whs, v_items, v_calc->'affectedScopes'));
    v_calc := jsonb_set(v_calc, '{summary}', (v_calc->'summary') || jsonb_build_object(
        'nextYearImpacts', v_carry->'impacts', 'blockerCount', jsonb_array_length(v_calc->'blockers')));

    INSERT INTO portal_v2.cost_run(
        mst, year, from_date, to_date, warehouse_ids, item_ids, state, version,
        source_version, expires_at, created_by, summary, affected_scopes, scope_rows, blockers, postings
    ) VALUES (
        v_mst, v_year, v_from, v_to, coalesce(v_whs, '{}'), coalesce(v_items, '{}'), 'preview', 1,
        v_source_ver, v_expires, v_uid, v_calc->'summary', v_calc->'affectedScopes',
        coalesce(v_calc->'scopeRows', '[]'::jsonb), v_calc->'blockers', v_calc->'postings'
    ) RETURNING id INTO v_run_id;

    FOR v_row IN SELECT value FROM jsonb_array_elements(v_calc->'rows') LOOP
        CONTINUE WHEN v_row->>'closingQty' IS NULL;
        INSERT INTO portal_v2.cost_result(
            run_id, mst, year, warehouse, item_code, account, voucher_id, line_id, move_date, direction,
            qty, unit_cost, computed_amount, posted_amount, delta_amount, closing_qty, closing_amount, provisional, status
        ) VALUES (
            v_run_id, v_mst, v_year, v_row->>'warehouse', v_row->>'itemCode', v_row->>'account',
            v_row->>'voucherId', v_row->>'lineId', (v_row->>'moveDate')::date, v_row->>'direction',
            (v_row->>'qty')::numeric, nullif(v_row->>'unitCost','')::numeric, nullif(v_row->>'computedAmount','')::numeric,
            (v_row->>'postedAmount')::numeric, coalesce(nullif(v_row->>'deltaAmount','')::numeric, 0),
            (v_row->>'closingQty')::numeric, (v_row->>'closingAmount')::numeric,
            coalesce((v_row->>'provisional')::boolean, false), v_row->>'status'
        );
    END LOOP;

    v_total_rows := jsonb_array_length(coalesce(v_calc->'scopeRows', '[]'::jsonb));
    SELECT coalesce(jsonb_agg(val ORDER BY ord), '[]'::jsonb) INTO v_paged_rows
    FROM (
        SELECT val, ord
        FROM jsonb_array_elements(coalesce(v_calc->'scopeRows', '[]'::jsonb)) WITH ORDINALITY AS t(val, ord)
        ORDER BY ord
        LIMIT v_size OFFSET (v_page - 1) * v_size
    ) s;

    OPEN p_result FOR SELECT v_run_id::text AS id, 'preview'::text AS state, 1 AS version,
        v_source_ver AS "sourceVersion", v_expires AS "expiresAt",
        v_page AS page, v_size AS size, v_total_rows AS "totalRows",
        v_calc->'summary' AS summary, v_calc->'affectedScopes' AS "affectedScopes",
        v_paged_rows AS rows, v_calc->'rows' AS movements,
        v_calc->'postings' AS postings, v_calc->'blockers' AS blockers, v_carry->'impacts' AS "nextYearImpacts";
END $$;

-- portal_v2.cost_apply_v1: from portal-ba1712-c3-v1.sql
CREATE OR REPLACE PROCEDURE portal_v2.cost_apply_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_run_id uuid := (p->>'id')::uuid;
    v_req_id uuid := (p->>'requestId')::uuid;
    v_expected_ver integer := (p->>'version')::integer;
    v_expected_src text := nullif(btrim(p->>'sourceVersion'), '');
    v_run portal_v2.cost_run%rowtype;
    v_live_src text;
    v_scope jsonb;
    v_res record;
    v_changed integer := 0;
    v_first_blocker text;
    v_carries boolean;
    v_changed_scopes jsonb := '[]'::jsonb;
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL OR v_run_id IS NULL OR v_req_id IS NULL THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Thiếu thông tin áp dụng tính giá vốn.');
    END IF;

    -- Acquire deterministic lock for unit + year, before the run row (writers may mark it stale)
    PERFORM portal_v2.period_close_lock(v_mst, (SELECT make_date(year, 1, 1) FROM portal_v2.cost_run
        WHERE mst = v_mst AND id = v_run_id));
    SELECT * INTO v_run FROM portal_v2.cost_run WHERE mst = v_mst AND id = v_run_id FOR UPDATE;
    IF NOT FOUND THEN
        PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy bản xem trước tính giá vốn.');
    END IF;
    v_carries := EXISTS (SELECT 1 FROM jsonb_array_elements(v_run.summary->'nextYearImpacts') x
                         WHERE x->>'state' = 'update');
    IF v_carries THEN
        -- Same locks as an opening edit and a cost run of that year.
        PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'opening', v_mst, (v_run.year + 1)::text), 0));
        PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'cost', v_mst, (v_run.year + 1)::text), 0));
    END IF;

    -- Re-check warehouse write permission on EVERY affected warehouse after lock (GV10)
    FOR v_scope IN SELECT value FROM jsonb_array_elements(v_run.affected_scopes) LOOP
        IF NOT portal_v2.user_can_access_warehouse(v_mst, v_uid, v_scope->>'warehouse', true) THEN
            PERFORM portal_v2.fail('V0403', 'not_allowed', 'Bạn không đủ quyền áp dụng giá vốn cho toàn bộ kho liên đới.');
        END IF;
    END LOOP;

    -- Idempotent replay on same requestId
    IF v_run.state = 'applied' AND v_run.apply_request_id = v_req_id THEN
        IF v_run.applied_by = v_uid THEN
            OPEN p_result FOR SELECT v_run.id::text AS id, 'applied'::text AS state, v_run.version AS version,
                coalesce((v_run.summary->>'changedCount')::integer, 0) AS "changedCount",
                v_run.id::text AS "historyId";
            RETURN;
        END IF;
        PERFORM portal_v2.fail('V0409', 'request_conflict', 'Mã yêu cầu áp dụng đã được người khác sử dụng.');
    END IF;

    IF v_run.state <> 'preview' OR v_run.expires_at <= now() THEN
        PERFORM portal_v2.fail('V0409', 'preview_stale', 'Bản xem trước tính giá vốn đã hết hạn hoặc không còn hiệu lực. Hãy xem trước lại.');
    END IF;
    IF v_run.version IS DISTINCT FROM v_expected_ver OR v_run.source_version IS DISTINCT FROM v_expected_src THEN
        PERFORM portal_v2.fail('V0409', 'preview_stale', 'Phiên bản dữ liệu đã thay đổi. Hãy xem trước lại.');
    END IF;

    -- Re-verify source fingerprint under lock (GV05, GV09)
    v_live_src := portal_v2.cost_source_version(v_mst, v_run.year, v_run.to_date);
    IF v_live_src IS DISTINCT FROM v_run.source_version THEN
        UPDATE portal_v2.cost_run SET state = 'stale', updated_at = now() WHERE id = v_run_id;
        PERFORM portal_v2.fail('V0409', 'preview_stale', 'Phát sinh mới làm thay đổi dữ liệu nguồn. Hãy xem trước lại trước khi áp dụng.');
    END IF;

    -- Check no period in range is locked
    IF EXISTS (SELECT 1 FROM portal_v2.period_lock
               WHERE mst = v_mst AND month >= date_trunc('month', v_run.from_date)::date
                 AND month <= date_trunc('month', v_run.to_date)::date)
       OR EXISTS (SELECT 1 FROM purchase.period
                  WHERE mst = v_mst AND month >= date_trunc('month', v_run.from_date)::date
                    AND month <= date_trunc('month', v_run.to_date)::date AND NOT is_open) THEN
        PERFORM portal_v2.fail('V0409', 'period_locked', 'Có kỳ kế toán đã khóa sổ trong phạm vi tính giá vốn.');
    END IF;

    -- Block if any blockers exist (opening_missing, account_mapping_required, provisional_cost, invalid_transfer, fee_without_stock)
    IF jsonb_array_length(v_run.blockers) > 0 THEN
        v_first_blocker := coalesce(v_run.blockers#>>'{0,code}', 'provisional_cost');
        PERFORM portal_v2.fail_issues('V0409', v_first_blocker,
            coalesce(v_run.blockers#>>'{0,message}', 'Không thể áp dụng tính giá vốn khi còn lỗi chặn.'),
            v_run.blockers);
    END IF;

    IF v_carries AND (portal_v2.year_has_closed_period(v_mst, v_run.year + 1)
           OR EXISTS (SELECT 1 FROM portal_v2.opening_lock WHERE mst = v_mst AND year IN (v_run.year + 1, 0))) THEN
        PERFORM portal_v2.fail('V0409', 'next_year_locked',
            format('Năm %s đã khóa kỳ hoặc chốt tồn đầu nên không cập nhật được số chuyển.', v_run.year + 1));
    END IF;

    -- Apply computed cost amounts cleanly (never touching sales price don_gia_ban/thanh_tien_ban or voucher numbers!)
    FOR v_res IN
        SELECT * FROM portal_v2.cost_result
        WHERE run_id = v_run_id AND direction IN ('out', 'transfer_out', 'transfer_in') AND computed_amount IS NOT NULL
        ORDER BY id
    LOOP
        IF v_res.delta_amount <> 0 THEN
            IF v_res.direction IN ('out', 'transfer_out') THEN
                UPDATE public.tblchungtu_dtl_xuatvattu
                SET don_gia = v_res.unit_cost, thanh_tien = v_res.computed_amount
                WHERE mst = v_mst AND id = v_res.line_id;
            ELSIF v_res.direction = 'transfer_in' THEN
                UPDATE public.tblchungtu_dtl_nhapvattu
                SET don_gia = v_res.unit_cost, thanh_tien = v_res.computed_amount
                WHERE mst = v_mst AND id = v_res.line_id;
            END IF;

            UPDATE public.tblgiaodich_vattu
            SET don_gia = v_res.unit_cost, thanh_tien = v_res.computed_amount
            WHERE mst = v_mst AND id = v_res.line_id;

            UPDATE portal_v2.stock_movement
            SET unit_cost = v_res.unit_cost, amount = v_res.computed_amount,
                posted_amount = v_res.computed_amount, provisional = false, version = version + 1
            WHERE mst = v_mst AND year = v_run.year AND voucher_id = v_res.voucher_id
              AND line_id = v_res.line_id AND direction = v_res.direction AND account = v_res.account;

            INSERT INTO portal_v2.cost_posting(
                id, run_id, mst, year, voucher_id, line_id, warehouse, item_code, account,
                debit_account, credit_account, delta_amount, posted_by
            ) VALUES (
                gen_random_uuid(), v_run_id, v_mst, v_run.year, v_res.voucher_id, v_res.line_id,
                v_res.warehouse, v_res.item_code, v_res.account,
                CASE WHEN v_res.direction = 'out' THEN '632' ELSE v_res.account END,
                v_res.account, v_res.delta_amount, v_uid
            );

            -- QA-09 (GV07): Write/sync balanced GL adjustment entries into public.tblgiaodich_taikhoan in the SAME transaction!
            IF v_res.direction = 'out' THEN
                INSERT INTO public.tblgiaodich_taikhoan(
                    mst, hdr_id, htoan_id, stt_gs, ngay_ct, noi_dung, sohieutk, so_tien_no, so_tien_co, sohieutk_doiung
                ) VALUES (
                    v_mst, v_res.voucher_id, 'COST-' || left(v_run_id::text, 8) || '-' || v_res.id || '-D',
                    (SELECT h.stt_gs FROM public.tblchungtu_hdr h WHERE h.mst = v_mst AND h.id = v_res.voucher_id LIMIT 1),
                    v_res.move_date,
                    format('Giá vốn %s kho %s', v_res.item_code, v_res.warehouse),
                    CASE WHEN v_res.delta_amount >= 0 THEN '632' ELSE v_res.account END,
                    abs(v_res.delta_amount), 0,
                    CASE WHEN v_res.delta_amount >= 0 THEN v_res.account ELSE '632' END
                ), (
                    v_mst, v_res.voucher_id, 'COST-' || left(v_run_id::text, 8) || '-' || v_res.id || '-C',
                    (SELECT h.stt_gs FROM public.tblchungtu_hdr h WHERE h.mst = v_mst AND h.id = v_res.voucher_id LIMIT 1),
                    v_res.move_date,
                    format('Giá vốn %s kho %s', v_res.item_code, v_res.warehouse),
                    CASE WHEN v_res.delta_amount >= 0 THEN v_res.account ELSE '632' END,
                    0, abs(v_res.delta_amount),
                    CASE WHEN v_res.delta_amount >= 0 THEN '632' ELSE v_res.account END
                );
            END IF;
            v_changed := v_changed + 1;
            v_changed_scopes := v_changed_scopes || jsonb_build_object(
                'warehouse', v_res.warehouse, 'itemCode', v_res.item_code, 'account', v_res.account);
        END IF;

        UPDATE portal_v2.cost_result
        SET posted_amount = computed_amount, delta_amount = 0, status = 'posted'
        WHERE id = v_res.id;
    END LOOP;

    -- Carry the new closing into the next year's opening, in this transaction (GV03)
    FOR v_scope IN SELECT value FROM jsonb_array_elements(v_run.summary->'nextYearImpacts') LOOP
        CONTINUE WHEN v_scope->>'state' <> 'update';
        UPDATE portal_v2.item_opening o
        SET qty = (v_scope->>'newQty')::numeric, amount = (v_scope->>'newAmount')::numeric,
            version = o.version + 1, updated_by = v_uid, updated_at = now()
        FROM portal_v2.item i
        WHERE i.mst = o.mst AND i.id = o.item_id AND o.mst = v_mst AND o.year = v_run.year + 1
          AND o.warehouse = v_scope->>'warehouse' AND i.code = v_scope->>'itemCode' AND o.account = v_scope->>'account';
        IF portal_v2.item_has_movements_in_year(v_mst, v_run.year + 1, v_scope->>'warehouse', v_scope->>'itemCode') THEN
            PERFORM portal_v2.mark_cost_dirty(v_mst, make_date(v_run.year + 1, 1, 1), v_scope->>'warehouse',
                v_scope->>'itemCode', v_scope->>'account', 'year_carry', v_run_id::text, v_uid);
        END IF;
    END LOOP;
    IF v_carries THEN
        PERFORM portal_v2.invalidate_cost_previews(v_mst, v_run.year + 1);
    END IF;

    -- A marker is only settled up to to_date: later movements have not been computed yet.
    PERFORM portal_v2.settle_cost_dirty(v_mst, v_run.year, v_run.to_date, v_run.warehouse_ids, v_run.item_ids,
        v_run.affected_scopes, v_changed_scopes, v_uid, v_run_id);

    UPDATE portal_v2.cost_run
    SET state = 'applied', version = version + 1, applied_by = v_uid, applied_at = now(),
        apply_request_id = v_req_id,
        summary = summary || jsonb_build_object('changedCount', v_changed),
        updated_at = now()
    WHERE id = v_run_id;

    OPEN p_result FOR SELECT v_run_id::text AS id, 'applied'::text AS state, (v_run.version + 1) AS version,
        v_changed AS "changedCount", v_run_id::text AS "historyId";
END $$;

-- portal_v2.cost_close_check: from portal-ba1712-c3-v1.sql
CREATE OR REPLACE FUNCTION portal_v2.cost_close_check(p_mst text, p_month date) RETURNS jsonb
LANGUAGE plpgsql AS $$
DECLARE
    v_year integer := extract(year FROM p_month)::integer;
    v_month_end date := (date_trunc('month', p_month) + interval '1 month - 1 day')::date;
    v_issues jsonb := '[]'::jsonb;
    v_cnt integer;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'cost', p_mst, v_year::text), 0));

    -- 1. Any dirty stock scope up to month end
    SELECT count(*) INTO v_cnt FROM portal_v2.cost_dirty
    WHERE mst = p_mst AND year = v_year AND dirty_from <= v_month_end;
    IF v_cnt > 0 THEN
        v_issues := v_issues || jsonb_build_object(
            'code', 'cost_recalc_required', 'count', v_cnt,
            'message', format('Còn %s phạm vi vật tư thay đổi chưa tính lại và áp dụng giá vốn trước khi khóa kỳ %s.',
                v_cnt, to_char(p_month, 'MM/YYYY')));
    END IF;

    -- 2. Any failed cost run in this year
    SELECT count(*) INTO v_cnt FROM portal_v2.cost_run
    WHERE mst = p_mst AND year = v_year AND state = 'failed' AND from_date <= v_month_end;
    IF v_cnt > 0 THEN
        v_issues := v_issues || jsonb_build_object(
            'code', 'cost_run_failed', 'count', v_cnt,
            'message', 'Có lần tính giá vốn bị lỗi chưa được xử lý.');
    END IF;

    -- 3. Any provisional or unposted delta in the latest applied run covering up to month end
    SELECT count(*) INTO v_cnt
    FROM portal_v2.cost_result r
    JOIN portal_v2.cost_run run ON run.id = r.run_id
    WHERE run.mst = p_mst AND run.year = v_year AND run.state = 'applied'
      AND r.move_date <= v_month_end AND (r.provisional OR r.delta_amount <> 0);
    IF v_cnt > 0 THEN
        v_issues := v_issues || jsonb_build_object(
            'code', 'provisional_cost', 'count', v_cnt,
            'message', format('Còn %s dòng xuất kho ở trạng thái Giá tạm hoặc còn chênh lệch chưa ghi sổ.', v_cnt));
    END IF;

    -- 4. Any stock_movement row marked provisional in this period
    SELECT count(*) INTO v_cnt
    FROM portal_v2.stock_movement
    WHERE mst = p_mst AND year = v_year AND move_date <= v_month_end AND provisional;
    IF v_cnt > 0 THEN
        v_issues := v_issues || jsonb_build_object(
            'code', 'provisional_cost', 'count', v_cnt,
            'message', format('Còn %s phát sinh kho đang ở trạng thái Giá tạm, không thể khóa kỳ.', v_cnt));
    END IF;

    -- 5. QA-09 (GV07): Reconcile applied cost_posting (debit 632) vs GL tblgiaodich_taikhoan = 0
    IF EXISTS (
        SELECT 1 FROM (
            SELECT coalesce(sum(cp.delta_amount) FILTER (WHERE cp.debit_account = '632'), 0) AS sub_net,
                   coalesce((SELECT sum(g.so_tien_no - g.so_tien_co) FROM public.tblgiaodich_taikhoan g
                             WHERE g.mst = p_mst AND g.htoan_id LIKE 'COST-%'
                               AND g.sohieutk = '632'
                               AND extract(year FROM g.ngay_ct)::integer = v_year
                               AND g.ngay_ct::date <= v_month_end), 0) AS gl_net
            FROM portal_v2.cost_posting cp
            WHERE cp.mst = p_mst AND cp.year = v_year
              AND (SELECT min(r.move_date) FROM portal_v2.cost_result r
                   WHERE r.run_id = cp.run_id AND r.voucher_id = cp.voucher_id AND r.line_id = cp.line_id
                     AND r.direction = 'out' AND r.warehouse = cp.warehouse AND r.account = cp.account) <= v_month_end
        ) rec
        WHERE rec.sub_net <> rec.gl_net
    ) THEN
        v_issues := v_issues || jsonb_build_object(
            'code', 'cost_recalc_required', 'count', 1,
            'message', 'Phát hiện chênh lệch giữa sổ chi tiết giá vốn và Sổ cái TK 632, cần tính và đối soát lại trước khi khóa kỳ.');
    END IF;

    RETURN jsonb_build_object('ok', jsonb_array_length(v_issues) = 0, 'issues', v_issues);
END $$;

-- portal_v2.review_decide_v1: from portal-ba1712-b4r3-v1.sql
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
    -- Only the working year is locked, once: taking the voucher's own year afterwards could go against the
    -- ascending order of year locks. A voucher that has left the working year is refused below.
    PERFORM portal_v2.period_write_lock(v_mst,
        CASE WHEN args->>'year' ~ '^[1-9][0-9]{3}$' THEN make_date((args->>'year')::integer, 1, 1) END);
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

-- portal_v2.review_submit_v1: from portal-ba1712-b4r3-v1.sql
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
    v_field text; v_raw text; v_link integer;
    setting portal_v2.voucher_setting;
    v_code text; v_number text; warnings jsonb; v_check jsonb;
BEGIN
    PERFORM portal_v2.period_write_lock(v_mst, v_day,
        (SELECT day FROM portal_v2.voucher_review WHERE mst=v_mst AND id=vid));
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

    FOREACH tab IN ARRAY ARRAY['stockIn','stockOut'] LOOP
        is_in := tab='stockIn';
        n := 0;
        FOR l IN SELECT jsonb_array_elements(CASE WHEN jsonb_typeof(doc->tab)='array' THEN doc->tab ELSE '[]'::jsonb END) LOOP
            n := n+1;
            item := nullif(btrim(l->>'maVatTu'),'');
            wh := nullif(btrim(CASE WHEN is_in THEN l->>'maKhoNhap' ELSE l->>'maKhoXuat' END),'');
            v_tk := nullif(btrim(CASE WHEN is_in THEN l->>'tkNhap' ELSE l->>'tkXuat' END),'');
            v_grp := nullif(btrim(l->>'maNhom'),'');
            SELECT count(DISTINCT m.group_code),min(m.group_code),bool_or(m.locked)
            INTO v_groups,v_resolved_grp,v_locked
            FROM portal_v2.stock_item_match(v_mst, extract(year FROM v_day)::int, wh, item, v_tk, v_grp) m;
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

-- portal_v2.review_reopen_v1: from portal-ba1712-b4r3-v1.sql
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
    -- The working year only; the year check below refuses a voucher that is in another one.
    PERFORM portal_v2.period_write_lock(v_mst,
        CASE WHEN args->>'year' ~ '^[1-9][0-9]{3}$' THEN make_date((args->>'year')::integer, 1, 1) END);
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

-- portal_v2.review_invoice_v1: from portal-review-v1.sql
create or replace procedure portal_v2.review_invoice_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    vid uuid := (args->>'id')::uuid;
    v portal_v2.voucher_review%rowtype;
    old public.tblchungtu_dtl_hoadon_banra%rowtype;
    v_line integer := (args->>'line')::integer;
    v_form text := coalesce(btrim(args->>'mauHoaDon'),'');
    v_series text := coalesce(btrim(args->>'kyHieu'),'');
    v_num text := coalesce(btrim(args->>'soHoaDon'),'');
    v_lookup text := coalesce(btrim(args->>'maTraCuu'),'');
    v_reason text := coalesce(btrim(args->>'reason'),'');
    v_date date := portal_v2.voucher_day(args->>'ngayHoaDon');
    reviewer boolean;
    taken integer;
begin
    perform portal_v2.period_write_lock(v_mst, v_date,
        (select day from portal_v2.voucher_review where mst=v_mst and id=vid),
        (select h.ngay_hoadon::date from portal_v2.voucher_review r join public.tblchungtu_dtl_hoadon_banra h
           on h.mst=r.mst and h.hdr_id=r.header_id and h.id=r.header_id||'B'||v_line where r.mst=v_mst and r.id=vid));
    select * into v from portal_v2.voucher_review where mst=v_mst and id=vid for update;
    if not found then perform portal_v2.fail('V0404','not_found','Không tìm thấy chứng từ.'); end if;
    select m.reviewer into reviewer from purchase.member m where m.uid=actor and m.mst=v_mst for share;
    if reviewer is null or (v.author<>actor and not reviewer) then
        perform portal_v2.fail('V0404','not_found','Không tìm thấy chứng từ.');
    end if;
    if extract(year from v.day)::text is distinct from args->>'year' then
        perform portal_v2.fail('V0400','validation_failed','Chọn đúng năm làm việc.');
    end if;
    if v.state<>'posted' or v.header_id is null then
        perform portal_v2.fail('V0400','validation_failed','Chứng từ chưa ghi sổ.');
    end if;
    select * into old from public.tblchungtu_dtl_hoadon_banra
        where mst=v_mst and hdr_id=v.header_id and id=v.header_id||'B'||v_line for update;
    if not found then perform portal_v2.fail('V0404','not_found','Không tìm thấy dòng hóa đơn.'); end if;
    if v_num='' or length(v_num)>15 then
        perform portal_v2.fail('V0400','validation_failed','Nhập số hóa đơn, tối đa 15 ký tự.','invoiceOut',v_line,'soHoaDon');
    end if;
    if v_date is null then
        perform portal_v2.fail('V0400','validation_failed','Ngày hóa đơn không hợp lệ.','invoiceOut',v_line,'ngayHoaDon');
    end if;
    if length(v_form)>20 or length(v_series)>20 or length(v_lookup)>50 or length(v_reason)>500 then
        perform portal_v2.fail('V0400','validation_failed','Mẫu số, ký hiệu tối đa 20 ký tự, mã tra cứu 50, lý do 500.','invoiceOut',v_line,'kyHieu');
    end if;
    if old.trang_thai_phat_hanh='issued' and (coalesce(old.mau_hoadon,''),coalesce(old.kyhieu_hoadon,''),old.so_hoadon,
            old.ngay_hoadon::date,coalesce(old.ma_tra_cuu,'')) is not distinct from (v_form,v_series,v_num,v_date,v_lookup) then
        open p_result for select v.state,v.version,portal_v2.invoice_status(v_mst,v.header_id) as invoice_status,
            portal_v2.invoice_lines(v_mst,v.header_id) as invoice_lines;
        return;
    end if;
    if old.trang_thai_phat_hanh='issued' and old.nguon_cap_nhat='manual' then
        if not reviewer or actor=v.author then
            perform portal_v2.fail('V0403','not_allowed','Hóa đơn đã điền chỉ người duyệt được sửa.');
        end if;
        if v_reason='' then
            perform portal_v2.fail('V0400','validation_failed','Nhập lý do sửa hóa đơn.','invoiceOut',v_line,'reason');
        end if;
    elsif old.trang_thai_phat_hanh is distinct from 'pending' then
        perform portal_v2.fail('V0409','invoice_already_issued','Dòng này đã có hóa đơn khi ghi sổ. Lập chứng từ điều chỉnh.');
    end if;
    if (args->>'version')::int is distinct from v.version then
        perform portal_v2.fail('V0409','version_conflict','Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.');
    end if;
    -- No way around a locked month: neither the voucher month nor any invoice month involved (SPEC G11).
    if exists(select from (values (v.day),(v_date),(old.ngay_hoadon::date)) d(day) where d.day is not null and (
            exists(select from portal_v2.period_lock l where l.mst=v_mst and l.month=date_trunc('month',d.day)::date)
            or exists(select from purchase.period p where p.mst=v_mst and p.month=date_trunc('month',d.day)::date and not p.is_open))) then
        perform portal_v2.fail('V0400','period_locked','Kỳ của chứng từ hoặc của ngày hóa đơn đã khóa. Mở khóa kỳ trước.');
    end if;
    perform pg_advisory_xact_lock(hashtextextended(concat_ws('|',v_mst,'tblchungtu_dtl_hoadon_banra',upper(v_series),v_num,extract(year from v_date)),0));
    select count(*) into taken from public.tblchungtu_dtl_hoadon_banra h
        where h.mst=v_mst and upper(coalesce(h.kyhieu_hoadon,''))=upper(v_series) and h.so_hoadon=v_num
          and extract(year from h.ngay_hoadon)=extract(year from v_date) and h.hdr_id<>v.header_id;
    if taken>0 then
        perform portal_v2.fail('V0409','invoice_duplicate',format('Hóa đơn ký hiệu %s số %s đã có trong sổ.',v_series,v_num),
            'invoiceOut',v_line,'soHoaDon');
    end if;
    update public.tblchungtu_dtl_hoadon_banra set mau_hoadon=v_form,kyhieu_hoadon=v_series,so_hoadon=v_num,ngay_hoadon=v_date,
        trang_thai_phat_hanh='issued',nguon_cap_nhat='manual',ma_tra_cuu=nullif(v_lookup,''),nguoi_cap_nhat=actor,thoi_gian_cap_nhat=now()
        where mst=v_mst and hdr_id=v.header_id and id=old.id;
    update portal_v2.voucher_review set version=version+1,history=history||jsonb_build_object(
        'action','invoice','actor',actor,'at',now(),'line',v_line,'reason',v_reason,
        'old',jsonb_build_object('mauHoaDon',old.mau_hoadon,'kyHieu',old.kyhieu_hoadon,'soHoaDon',old.so_hoadon,
            'ngayHoaDon',old.ngay_hoadon::date,'maTraCuu',old.ma_tra_cuu),
        'new',jsonb_build_object('mauHoaDon',v_form,'kyHieu',v_series,'soHoaDon',v_num,'ngayHoaDon',v_date,'maTraCuu',v_lookup))
        where mst=v_mst and id=vid;
    open p_result for select v.state,v.version+1 as version,portal_v2.invoice_status(v_mst,v.header_id) as invoice_status,
        portal_v2.invoice_lines(v_mst,v.header_id) as invoice_lines;
end $$;

-- portal_v2.core_direct_prepare_v1: from portal-ba1712-b4r3-v1.sql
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
    PERFORM portal_v2.period_write_lock(v_mst, v_day,
        (SELECT ngay_ct::date FROM public.tblchungtu_hdr WHERE mst = v_mst AND id = v_source_id));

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

-- purchase.change_receipt: from portal-ba1712-b4r3-v1.sql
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
    PERFORM portal_v2.period_write_lock(unit_id, period_start, portal_v2.voucher_day(payload->>'date'),
        (SELECT portal_v2.voucher_day(body->>'date') FROM purchase.receipt WHERE id = doc_id AND mst = unit_id));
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
              SELECT FROM portal_v2.stock_item_match(unit_id, extract(year FROM period_start)::int,
                  l->>'warehouse', l->>'sku', l->>'account', l->>'group', true)
              WHERE l->>'group' IS NOT NULL AND l->>'account' IS NOT NULL)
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

-- purchase.pay: from portal-voucher-numbering-v1.sql
CREATE OR REPLACE FUNCTION purchase.pay(actor_id text, unit_id text, source_month date, doc_id uuid,
    payment_id uuid, paid_day date, value_vnd bigint, bank text) RETURNS text LANGUAGE plpgsql AS $$
DECLARE doc purchase.receipt; old purchase.payment; balance numeric; header text; supplier text;
    v_num text; v_stt integer; v_year integer := extract(year FROM paid_day);
BEGIN
    PERFORM portal_v2.period_write_lock(unit_id, paid_day);
 IF NOT EXISTS (SELECT FROM purchase.member WHERE uid=actor_id AND mst=unit_id AND reviewer FOR SHARE)
       THEN RAISE EXCEPTION 'Cần người được phép ghi sổ.' USING ERRCODE='42501'; END IF;
    SELECT * INTO STRICT doc FROM purchase.receipt WHERE id=doc_id AND mst=unit_id AND month=source_month FOR UPDATE;
    SELECT * INTO old FROM purchase.payment WHERE id=payment_id;
    IF FOUND THEN
        IF old.receipt=doc_id AND old.amount=value_vnd AND old.day=paid_day AND old.bank_account=bank AND old.actor=actor_id
        THEN RETURN old.header_id; END IF;
        RAISE EXCEPTION 'Mã thanh toán đã dùng.';
    END IF;
    IF doc.status<>'POSTED' OR paid_day<(doc.body->>'date')::date OR value_vnd<=0
        OR EXISTS (SELECT FROM portal_v2.period_lock WHERE mst=unit_id AND month=date_trunc('month',paid_day)::date)
        OR NOT EXISTS (SELECT FROM purchase.period WHERE mst=unit_id AND month=date_trunc('month',paid_day)::date AND is_open FOR SHARE)
        THEN RAISE EXCEPTION 'Kiểm tra số tiền, chứng từ và kỳ thanh toán.'; END IF;
    IF bank !~ '^112[0-9]*$' OR NOT EXISTS (SELECT FROM public.tbldmtaikhoan WHERE mst=unit_id AND sohieutk=bank AND trang_thai=1)
        THEN RAISE EXCEPTION 'Chọn tài khoản ngân hàng đang sử dụng.'; END IF;
    SELECT coalesce(sum(so_tien),0) INTO balance FROM public.tblchungtu_dtl_hachtoan
        WHERE mst=unit_id AND hdr_id=doc.header_id AND tk_co='331';
    balance:=balance-coalesce((SELECT sum(amount) FROM purchase.payment WHERE receipt=doc.id),0);
    IF value_vnd>balance THEN RAISE EXCEPTION 'Số thanh toán vượt khoản phải trả.'; END IF;
    PERFORM portal_v2.partner_lock_shared(unit_id);
    header:='PC'||nextval('purchase.header_seq');
    supplier:=portal_v2.partner_resolve(unit_id,'customer',doc.body->>'supplier');
    PERFORM portal_v2.partner_add_role(unit_id,supplier,'supplier',actor_id,header);
    supplier:=coalesce(supplier,doc.body->>'supplier');
    v_num := portal_v2.next_voucher_number(unit_id,v_year,'UNC','purchase_payment',payment_id::text);
    v_stt := portal_v2.next_book_stt(unit_id,v_year);
    INSERT INTO public.tblchungtu_hdr(id,mst,kyhieu_ct,stt_gs,loai_chungtu,ngay_ct,noi_dung,ma_dv,hinhthuctt,nsd,ngay_thaydoi)
        VALUES(header,unit_id,v_num,v_stt,'UNC',paid_day,'Thanh toán NCC cho '||doc.header_id,supplier,'Ngân hàng',actor_id,now());
    INSERT INTO public.tblchungtu_dtl_hachtoan(id,mst,hdr_id,ngay_ct,dong_ct,tk_no,doituong_no,tk_co,so_tien)
        VALUES(header||'-1',unit_id,header,paid_day,1,'331',supplier,bank,value_vnd);
    PERFORM purchase.write_ledger(unit_id,header);
    INSERT INTO purchase.payment VALUES(payment_id,doc_id,value_vnd,paid_day,bank,header,actor_id,now());
    RETURN header;
END $$;

-- portal_v2.renumber_apply_v1: from portal-ba1712-c4-v1.sql
CREATE OR REPLACE PROCEDURE portal_v2.renumber_apply_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql SECURITY DEFINER SET search_path = portal_v2, public, purchase, pg_temp AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_run_id uuid := (p->>'id')::uuid;
    v_req_id uuid := (p->>'requestId')::uuid;
    v_expected_ver integer := (p->>'version')::integer;
    v_expected_src text := nullif(btrim(p->>'sourceVersion'), '');
    v_reason text := btrim(coalesce(p->>'reason', ''));
    v_run portal_v2.renumber_run%rowtype;
    v_live_src text;
    v_lines_json jsonb;
    v_live_hash text;
    v_m integer;
    v_code text;
    v_line record;
    v_changed integer := 0;
    v_yy text;
    v_prefix text;
    v_max_num integer;
    v_max_stt integer;
    v_history_id uuid := gen_random_uuid();
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL OR v_run_id IS NULL OR v_req_id IS NULL THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Thiếu thông tin áp dụng đánh số lại.');
    END IF;

    PERFORM portal_v2.period_write_lock(v_mst,
        (SELECT make_date(year, 1, 1) FROM portal_v2.renumber_run WHERE mst = v_mst AND id = v_run_id));
    SELECT * INTO v_run FROM portal_v2.renumber_run WHERE mst = v_mst AND id = v_run_id FOR UPDATE;
    IF NOT FOUND THEN PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy lần đánh số lại.'); END IF;

    -- Idempotent replay
    IF v_run.state = 'applied' AND v_run.apply_request_id = v_req_id THEN
        IF v_run.applied_by = v_uid THEN
            OPEN p_result FOR SELECT v_run.id::text AS id, 'applied'::text AS state, v_run.version,
                coalesce((v_run.summary->>'changedCount')::integer, 0) AS "changedCount", v_run.id::text AS "historyId";
            RETURN;
        END IF;
        PERFORM portal_v2.fail('V0409', 'request_conflict', 'Mã yêu cầu áp dụng đã dùng bởi người khác.');
    END IF;

    -- Only maker may apply, and BOTH maker & approver must STILL hold permissions (P05/DS07)!
    IF v_run.created_by <> v_uid THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Chỉ người lập bản đã duyệt mới được áp dụng đánh số lại.');
    END IF;
    IF NOT EXISTS (SELECT 1 FROM portal_v2.unit_permission
                   WHERE mst = v_mst AND user_id = v_uid AND permission = 'voucher.renumber') THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Quyền đánh số lại của người lập đã bị thu hồi.');
    END IF;
    IF v_run.decided_by IS NULL OR v_run.decided_by = v_uid
       OR NOT EXISTS (SELECT 1 FROM portal_v2.unit_permission
                      WHERE mst = v_mst AND user_id = v_run.decided_by AND permission = 'voucher.renumber.approve') THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Quyền phê duyệt của người duyệt không còn hiệu lực.');
    END IF;

    -- Acquire shared numbering locks in deterministic sorted order (DS05: zero race with normal numbering!)
    FOR v_code IN
        SELECT DISTINCT kind_code FROM portal_v2.renumber_line
        WHERE run_id = v_run_id AND action = 'change'
        ORDER BY kind_code
    LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'vnum', v_mst, v_run.year::text, 'KIND:' || v_code), 0));
    END LOOP;
    PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'vnum', v_mst, v_run.year::text, 'BOOK_STT'), 0));

    -- Re-verify state, 15-min expiry, version, reason, source_version, and immutable content_hash AFTER locks!
    IF v_run.state <> 'approved' OR v_run.expires_at <= now() THEN
        PERFORM portal_v2.fail('V0409', 'preview_stale', 'Bản duyệt đánh số lại đã hết hạn 15 phút hoặc chưa được duyệt.');
    END IF;
    IF v_run.version IS DISTINCT FROM v_expected_ver
       OR v_run.source_version IS DISTINCT FROM v_expected_src
       OR (v_reason <> '' AND v_run.reason IS DISTINCT FROM v_reason) THEN
        PERFORM portal_v2.fail('V0409', 'preview_stale', 'Phiên bản, nguồn hoặc lý do không khớp bản đã duyệt.');
    END IF;

    -- Re-verify months still open (DS03)
    FOR v_m IN v_run.from_month..v_run.to_month LOOP
        IF EXISTS (SELECT 1 FROM portal_v2.period_lock WHERE mst = v_mst AND month = make_date(v_run.year, v_m, 1))
           OR EXISTS (SELECT 1 FROM purchase.period WHERE mst = v_mst AND month = make_date(v_run.year, v_m, 1) AND NOT is_open) THEN
            PERFORM portal_v2.fail('V0409', 'period_locked', format('Tháng %s/%s đã khóa sổ.', v_m, v_run.year));
        END IF;
    END LOOP;

    -- Re-verify live source fingerprint against approved source_version (DS05: concurrent numbering makes preview stale!)
    v_live_src := portal_v2.renumber_source_version(v_mst, v_run.year);
    IF v_live_src IS DISTINCT FROM v_run.source_version THEN
        UPDATE portal_v2.renumber_run SET state = 'stale', updated_at = now() WHERE id = v_run_id;
        PERFORM portal_v2.fail('V0409', 'preview_stale', 'Dữ liệu chứng từ hoặc số đã cấp thay đổi sau khi xem trước. Hãy xem và duyệt lại.');
    END IF;

    -- Re-verify content_hash integrity against renumber_line rows (DS07)
    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'headerId', header_id, 'sourceType', source_type, 'sourceId', source_id,
        'kindCode', kind_code, 'voucherDate', voucher_date::text,
        'oldNumber', old_number, 'newNumber', new_number,
        'oldStt', old_stt, 'newStt', new_stt,
        'action', action, 'skipReason', skip_reason
    ) ORDER BY id), '[]'::jsonb)
    INTO v_lines_json FROM portal_v2.renumber_line WHERE run_id = v_run_id;

    v_live_hash := md5(concat_ws('|', v_run.mst, v_run.year::text, v_run.from_month::text, v_run.to_month::text,
        v_run.mode, array_to_string(coalesce(v_run.codes, '{}'), ','), v_run.reason, v_run.source_version, v_lines_json::text));
    IF v_live_hash IS DISTINCT FROM v_run.content_hash THEN
        PERFORM portal_v2.fail('V0409', 'version_conflict', 'Nội dung bảng đánh số đã bị thay đổi sau khi duyệt.');
    END IF;

    -- Register transaction-scoped authorization (NO SET LOCAL!) & defer ONLY voucher_number_registry PK (F-03)
    INSERT INTO portal_v2.renumber_active_tx(txid, run_id, mst, year, actor)
    VALUES (pg_current_xact_id(), v_run_id, v_mst, v_run.year, v_uid);

    SET CONSTRAINTS portal_v2.voucher_number_registry_pkey DEFERRED;

    -- Atomic 5-table sync + voucher_history (F-03, R3-05)
    FOR v_line IN
        SELECT * FROM portal_v2.renumber_line
        WHERE run_id = v_run_id AND action = 'change'
        ORDER BY id
    LOOP
        -- 1. public.tblchungtu_hdr (triggers period_guard, voucher_history, period_number_guard stay ENABLED!)
        UPDATE public.tblchungtu_hdr
        SET kyhieu_ct = coalesce(v_line.new_number, kyhieu_ct),
            stt_gs = coalesce(v_line.new_stt, stt_gs)
        WHERE mst = v_mst AND id = v_line.header_id;

        -- 2. public.tblgiaodich_taikhoan (ledger STT matches header STT!)
        IF v_line.new_stt IS NOT NULL AND v_line.new_stt IS DISTINCT FROM v_line.old_stt THEN
            UPDATE public.tblgiaodich_taikhoan
            SET stt_gs = v_line.new_stt
            WHERE mst = v_mst AND hdr_id = v_line.header_id;
        END IF;

        -- 3. portal_v2.voucher_review (trigger review_number_guard stays ENABLED!)
        IF v_line.source_type = 'voucher_review' AND v_line.source_id IS NOT NULL THEN
            UPDATE portal_v2.voucher_review
            SET voucher_number = coalesce(v_line.new_number, voucher_number),
                stt_gs = coalesce(v_line.new_stt, stt_gs)
            WHERE mst = v_mst AND id = v_line.source_id::uuid;
        END IF;

        -- 4. purchase.receipt (trigger receipt_number_guard stays ENABLED!)
        IF v_line.source_type = 'purchase_receipt' AND v_line.source_id IS NOT NULL THEN
            UPDATE purchase.receipt
            SET voucher_number = coalesce(v_line.new_number, voucher_number),
                stt_gs = coalesce(v_line.new_stt, stt_gs)
            WHERE mst = v_mst AND id = v_line.source_id::uuid;
        END IF;

        -- 5. portal_v2.voucher_number_registry (supports swap PC26-2 <-> PC26-3 with deferred PK!)
        IF v_line.new_number IS NOT NULL AND v_line.new_number IS DISTINCT FROM v_line.old_number
           AND v_line.source_type IN ('voucher_review', 'purchase_receipt', 'purchase_payment') THEN
            UPDATE portal_v2.voucher_number_registry
            SET voucher_number = v_line.new_number
            WHERE mst = v_mst AND year = v_run.year
              AND source_type = v_line.source_type AND source_id = v_line.source_id;
        END IF;

        -- Append explicit renumber trace to portal_v2.voucher_history
        INSERT INTO portal_v2.voucher_history(mst, hdr_id, op, actor, before)
        VALUES (v_mst, v_line.header_id, 'renumber', v_uid, jsonb_build_object(
            'runId', v_run_id,
            'reason', v_run.reason,
            'approvedBy', v_run.decided_by,
            'oldNumber', v_line.old_number,
            'newNumber', v_line.new_number,
            'oldStt', v_line.old_stt,
            'newStt', v_line.new_stt
        ));

        v_changed := v_changed + 1;
    END LOOP;

    -- Enforce immediate PK uniqueness check BEFORE commit (no temporary numbers, no duplicates ever commit!)
    SET CONSTRAINTS portal_v2.voucher_number_registry_pkey IMMEDIATE;

    -- Never lower voucher_counter below issued high-water mark (DS05)
    v_yy := lpad((v_run.year % 100)::text, 2, '0');
    FOR v_code IN
        SELECT DISTINCT kind_code FROM portal_v2.renumber_line
        WHERE run_id = v_run_id AND action = 'change' AND new_number IS NOT NULL
    LOOP
        v_prefix := v_code || v_yy || '-';
        SELECT coalesce(max(portal_v2.renumber_suffix(new_number, v_prefix)), 0) INTO v_max_num
        FROM portal_v2.renumber_line WHERE run_id = v_run_id AND action = 'change' AND kind_code = v_code;
        INSERT INTO portal_v2.voucher_counter(mst, year, scope_key, last_value)
        VALUES (v_mst, v_run.year, 'KIND:' || v_code, v_max_num)
        ON CONFLICT (mst, year, scope_key) DO UPDATE
        SET last_value = GREATEST(portal_v2.voucher_counter.last_value, EXCLUDED.last_value), updated_at = now();
    END LOOP;

    SELECT coalesce(max(new_stt), 0) INTO v_max_stt
    FROM portal_v2.renumber_line WHERE run_id = v_run_id AND action = 'change' AND new_stt IS NOT NULL;
    IF v_max_stt > 0 THEN
        INSERT INTO portal_v2.voucher_counter(mst, year, scope_key, last_value)
        VALUES (v_mst, v_run.year, 'BOOK_STT', v_max_stt)
        ON CONFLICT (mst, year, scope_key) DO UPDATE
        SET last_value = GREATEST(portal_v2.voucher_counter.last_value, EXCLUDED.last_value), updated_at = now();
    END IF;

    -- Clear internal tx authorization before returning
    DELETE FROM portal_v2.renumber_active_tx WHERE txid = pg_current_xact_id();

    UPDATE portal_v2.renumber_run
    SET state = 'applied', version = version + 1, applied_by = v_uid, applied_at = now(),
        apply_request_id = v_req_id,
        summary = summary || jsonb_build_object('changedCount', v_changed),
        history = history || jsonb_build_object('action', 'apply', 'actor', v_uid, 'at', now(), 'changedCount', v_changed),
        updated_at = now()
    WHERE id = v_run_id;

    OPEN p_result FOR SELECT v_run_id::text AS id, 'applied'::text AS state, (v_run.version + 1) AS version,
        v_changed AS "changedCount", v_history_id::text AS "historyId";
END $$;

-- portal_v2.item_opening_save_v1: from portal-ba1712-c2-v1.sql
CREATE OR REPLACE PROCEDURE portal_v2.item_opening_save_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_wh text := nullif(btrim(p->>'warehouse'), '');
    v_item_id uuid := (p->>'itemId')::uuid;
    v_year integer := (p->>'year')::integer;
    v_expected_ver integer := CASE WHEN p ? 'version' AND p->>'version' IS NOT NULL THEN (p->>'version')::integer ELSE NULL END;
    v_balances jsonb := coalesce(p->'balances', '[]'::jsonb);
    v_item portal_v2.item%rowtype;
    v_row jsonb;
    v_acc text;
    v_qty numeric;
    v_amt numeric;
    v_confirmed boolean;
    v_existing portal_v2.item_opening%rowtype;
    v_new_ver integer := 1;
    v_has_move boolean;
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL OR v_wh IS NULL OR v_year IS NULL THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Thiếu thông tin đơn vị, năm hoặc kho.');
    END IF;
    -- Opening balance permission is independent of item creation permission (SPEC §4)
    IF NOT EXISTS (SELECT 1 FROM portal_v2.unit_access WHERE mst = v_mst AND user_id = v_uid AND role = 'manager')
       AND NOT EXISTS (SELECT 1 FROM portal_v2.unit_permission WHERE mst = v_mst AND user_id = v_uid AND permission = 'item.opening.write') THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Không có quyền cập nhật tồn đầu kỳ vật tư.');
    END IF;
    -- Asked only of users who have warehouse rules; nothing changes for the others (GV10).
    IF EXISTS (SELECT 1 FROM portal_v2.warehouse_access WHERE mst = v_mst AND user_id = v_uid)
       AND NOT portal_v2.user_can_access_warehouse(v_mst, v_uid, v_wh, true) THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', format('Bạn không có quyền ghi kho %s.', v_wh));
    END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'opening', v_mst, v_year::text), 0));
    PERFORM portal_v2.period_write_lock(v_mst, make_date(v_year, 1, 1));

    -- Check year-scoped opening_lock (F-07, R3-14)
    IF EXISTS (SELECT 1 FROM portal_v2.opening_lock WHERE mst = v_mst AND year IN (v_year, 0)) THEN
        PERFORM portal_v2.fail('V0409', 'opening_locked', format('Số dư đầu kỳ năm %s đã chốt.', v_year));
    END IF;

    SELECT * INTO v_item FROM portal_v2.item WHERE mst = v_mst AND id = v_item_id FOR SHARE;
    IF NOT FOUND THEN
        PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy thẻ vật tư.');
    END IF;

    IF jsonb_typeof(v_balances) <> 'array' OR jsonb_array_length(v_balances) = 0 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Danh sách số dư tồn đầu không được rỗng.');
    END IF;

    -- Check if movements already exist for this item/warehouse in this year; if so, block if any period in year is closed
    v_has_move := portal_v2.item_has_movements_in_year(v_mst, v_year, v_wh, v_item.code);
    IF v_has_move AND portal_v2.year_has_closed_period(v_mst, v_year) THEN
        PERFORM portal_v2.fail('V0409', 'period_locked',
            format('Không được sửa tồn đầu kỳ năm %s khi đã có kỳ khóa sổ và phát sinh vật tư.', v_year));
    END IF;

    FOR v_row IN SELECT value FROM jsonb_array_elements(v_balances) LOOP
        v_acc := btrim(coalesce(v_row->>'account', ''));
        IF v_acc = '' OR NOT EXISTS (
            SELECT 1 FROM portal_v2.item_account WHERE mst = v_mst AND item_id = v_item_id AND account = v_acc
        ) THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed',
                format('Tài khoản %s chưa được khai báo trên thẻ vật tư %s.', v_acc, v_item.code));
        END IF;
        BEGIN
            v_qty := (v_row->>'qty')::numeric;
            v_amt := (v_row->>'amount')::numeric;
            v_confirmed := coalesce((v_row->>'confirmed')::boolean, true);
        EXCEPTION WHEN data_exception THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed', 'Số lượng hoặc giá trị tồn đầu không hợp lệ.');
        END;
        IF v_qty IS NULL OR v_qty < 0 OR v_amt IS NULL OR v_amt < 0 THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed', 'Số lượng và giá trị tồn đầu không được âm.');
        END IF;

        SELECT * INTO v_existing FROM portal_v2.item_opening
        WHERE mst = v_mst AND year = v_year AND warehouse = v_wh AND item_id = v_item_id AND account = v_acc
        FOR UPDATE;

        IF FOUND THEN
            IF v_expected_ver IS NOT NULL AND v_existing.version IS DISTINCT FROM v_expected_ver THEN
                PERFORM portal_v2.fail('V0409', 'version_conflict', 'Số dư tồn đầu đã được sửa bởi phiên khác.');
            END IF;
            UPDATE portal_v2.item_opening
            SET qty = v_qty, amount = v_amt, confirmed = v_confirmed, version = version + 1,
                updated_by = v_uid, updated_at = now()
            WHERE mst = v_mst AND year = v_year AND warehouse = v_wh AND item_id = v_item_id AND account = v_acc
            RETURNING version INTO v_new_ver;
        ELSE
            IF v_expected_ver IS NOT NULL AND v_expected_ver <> 0 THEN
                PERFORM portal_v2.fail('V0409', 'version_conflict', 'Phiên bản tồn đầu không khớp.');
            END IF;
            INSERT INTO portal_v2.item_opening(mst, year, warehouse, item_id, account, qty, amount, confirmed, version, updated_by)
            VALUES (v_mst, v_year, v_wh, v_item_id, v_acc, v_qty, v_amt, v_confirmed, 1, v_uid)
            RETURNING version INTO v_new_ver;
        END IF;

        -- R3-14: Valid opening edit after movements marks cost_dirty from Jan 1 & invalidates open cost previews
        IF v_has_move THEN
            PERFORM portal_v2.mark_cost_dirty(v_mst, make_date(v_year, 1, 1), v_wh, v_item.code, v_acc,
                'opening_balance_changed', v_item_id::text, v_uid);
        END IF;
    END LOOP;

    IF v_has_move THEN
        PERFORM portal_v2.invalidate_cost_previews(v_mst, v_year);
    END IF;

    OPEN p_result FOR
    SELECT v_wh AS warehouse, v_item_id::text AS "itemId", v_year AS year, v_new_ver AS version,
           v_has_move AS "costDirty",
           (SELECT jsonb_agg(jsonb_build_object(
                'account', o.account, 'qty', trim_scale(o.qty)::text, 'amount', trim_scale(o.amount)::text,
                'confirmed', o.confirmed, 'version', o.version) ORDER BY o.account)
            FROM portal_v2.item_opening o
            WHERE o.mst = v_mst AND o.year = v_year AND o.warehouse = v_wh AND o.item_id = v_item_id) AS balances;
END $$;

-- portal_v2.opening_save_v1: from portal-ba1712-c2-v1.sql
CREATE OR REPLACE PROCEDURE portal_v2.opening_save_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := (p->>'year')::integer;
    r jsonb; x numeric; y numeric;
    v_item_id uuid;
    v_acc text;
    v_wh text;
    v_code text;
    v_confirmed boolean;
    v_any_move boolean := false;
    v_held text[];
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'opening', book, fy::text), 0));
    PERFORM portal_v2.period_write_lock(book, make_date(fy, 1, 1));
    IF EXISTS(SELECT FROM portal_v2.opening_lock WHERE mst = book AND year IN (fy, 0)) THEN
        OPEN p_result FOR SELECT 'locked' AS error; RETURN;
    END IF;
    IF p->>'tab' = 'accounts' THEN
        v_held := portal_v2.opening_parent_holders(book);
    END IF;
    FOR r IN SELECT value FROM jsonb_array_elements(p->'rows') LOOP
        x := (r->>'x')::numeric;
        y := (r->>'y')::numeric;
        CASE p->>'tab'
        WHEN 'accounts' THEN
            UPDATE public.tbldmtaikhoan SET du_no_dau_ky = x, du_co_dau_ky = y WHERE mst = book AND sohieutk = r->>'account';
        WHEN 'details' THEN
            INSERT INTO public.tbldmtaikhoan_chitiet(mst,sohieutk,ma_chitiet,ten_chitiet,du_no_dau_ky,du_co_dau_ky,su_dung,trang_thai)
            VALUES(book,r->>'account',r->>'code',nullif(r->>'name',''),x,y,true,1)
            ON CONFLICT(mst,sohieutk,ma_chitiet) DO UPDATE SET du_no_dau_ky=excluded.du_no_dau_ky,du_co_dau_ky=excluded.du_co_dau_ky,
                ten_chitiet=coalesce(excluded.ten_chitiet,public.tbldmtaikhoan_chitiet.ten_chitiet);
        WHEN 'stock' THEN
            -- F-07: Write ONLY to portal_v2.item_opening (never legacy tbldmvattu_hanghoa)
            v_code := btrim(coalesce(r->>'code', ''));
            v_wh := btrim(coalesce(r->>'warehouse', ''));
            v_acc := nullif(btrim(coalesce(r->>'account', '')), '');
            v_confirmed := coalesce((r->>'confirmed')::boolean, true);

            -- The exception undoes the whole call, so one forbidden warehouse saves nothing (GV10).
            IF EXISTS (SELECT 1 FROM portal_v2.warehouse_access WHERE mst = book AND user_id = who)
               AND NOT portal_v2.user_can_access_warehouse(book, who, v_wh, true) THEN
                PERFORM portal_v2.fail('V0403', 'not_allowed', format('Bạn không có quyền ghi kho %s.', v_wh));
            END IF;

            SELECT i.id INTO v_item_id FROM portal_v2.item i WHERE i.mst = book AND i.code = v_code AND i.active;
            IF v_item_id IS NULL THEN
                PERFORM portal_v2.fail('V0400', 'validation_failed', format('Chưa có thẻ vật tư %s trong danh mục.', v_code));
            END IF;
            IF v_acc IS NULL THEN
                SELECT ia.account INTO v_acc FROM portal_v2.item_account ia
                WHERE ia.mst = book AND ia.item_id = v_item_id
                ORDER BY ia.account LIMIT 1;
            END IF;
            IF v_acc IS NULL OR NOT EXISTS (
                SELECT 1 FROM portal_v2.item_account WHERE mst = book AND item_id = v_item_id AND account = v_acc
            ) THEN
                PERFORM portal_v2.fail('V0400', 'validation_failed', format('Tài khoản tồn kho không hợp lệ cho vật tư %s.', v_code));
            END IF;

            IF portal_v2.item_has_movements_in_year(book, fy, v_wh, v_code) THEN
                IF portal_v2.year_has_closed_period(book, fy) THEN
                    PERFORM portal_v2.fail('V0409', 'period_locked',
                        format('Không được sửa tồn đầu năm %s vì đã có kỳ chốt và phát sinh vật tư.', fy));
                END IF;
                v_any_move := true;
                PERFORM portal_v2.mark_cost_dirty(book, make_date(fy, 1, 1), v_wh, v_code, v_acc,
                    'opening_balance_changed', v_item_id::text, who);
            END IF;

            INSERT INTO portal_v2.item_opening(mst, year, warehouse, item_id, account, qty, amount, confirmed, version, updated_by)
            VALUES (book, fy, v_wh, v_item_id, v_acc, x, y, v_confirmed, 1, who)
            ON CONFLICT (mst, year, warehouse, item_id, account) DO UPDATE
            SET qty = EXCLUDED.qty, amount = EXCLUDED.amount, confirmed = EXCLUDED.confirmed,
                version = portal_v2.item_opening.version + 1, updated_by = EXCLUDED.updated_by, updated_at = now();
        WHEN 'assets' THEN
            UPDATE public.tbldmtaisan SET nguyengia = x, haomon_luyke = y, giatri_conlai = x - y WHERE mst = book AND ma_taisan = r->>'code';
        ELSE RAISE EXCEPTION 'Unsupported opening tab';
        END CASE;
    END LOOP;
    PERFORM portal_v2.assert_opening_parents(book, v_held);
    IF v_any_move THEN
        PERFORM portal_v2.invalidate_cost_previews(book, fy);
    END IF;
    OPEN p_result FOR SELECT true AS ok, v_any_move AS "costDirty";
END $$;

-- commerce.book_lock_v1: from commerce-book-v1.sql
create or replace procedure commerce.book_lock_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    perform portal_v2.period_write_lock(p->>'mst', (p->>'month')::date);
    perform 1 from public.tbldmnamtaichinh where mst=p->>'mst' and namtc=(p->>'year')::int and trang_thai=1 for share;
    if not found then
        open p_result for select false as locked where false;
        return;
    end if;
    insert into commerce.cash_period(mst,month) values(p->>'mst',(p->>'month')::date) on conflict do nothing;
    open p_result for select locked from commerce.cash_period where mst=p->>'mst' and month=(p->>'month')::date for share;
end $$;

-- portal_v2.period_change_v1: from portal-ba1712-c3-v1.sql
CREATE OR REPLACE PROCEDURE portal_v2.period_change_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_uid text := p->>'uid';
    first_day date := date_trunc('month', (p->>'month')::date)::date;
    do_lock boolean := (p->>'locked')::boolean;
    v_check jsonb;
BEGIN
    PERFORM 1 FROM portal_v2.unit_access WHERE mst = v_mst AND user_id = v_uid AND role = 'manager' FOR SHARE;
    IF NOT FOUND THEN OPEN p_result FOR SELECT 'manager' AS error; RETURN; END IF;
    IF first_day IS NULL OR do_lock IS NULL THEN RAISE EXCEPTION 'Missing period or action'; END IF;
    PERFORM portal_v2.period_close_lock(v_mst, first_day);
    IF do_lock THEN
        v_check := portal_v2.cost_close_check(v_mst, first_day);
        IF NOT (v_check->>'ok')::boolean THEN
            PERFORM portal_v2.fail_issues('V0409', coalesce(v_check#>>'{issues,0,code}', 'provisional_cost'),
                coalesce(v_check#>>'{issues,0,message}', 'Không thể khóa kỳ khi giá vốn chưa đối soát xong.'),
                v_check->'issues');
        END IF;
        INSERT INTO portal_v2.period_lock(mst, month, locked_by) VALUES (v_mst, first_day, v_uid) ON CONFLICT DO NOTHING;
        IF FOUND THEN
            INSERT INTO portal_v2.period_log(mst, month, action, reason, actor) VALUES (v_mst, first_day, 'lock', p->>'reason', v_uid);
        END IF;
    ELSE
        DELETE FROM portal_v2.period_lock WHERE mst = v_mst AND month = first_day;
        IF NOT FOUND THEN OPEN p_result FOR SELECT 'open' AS error; RETURN; END IF;
        INSERT INTO portal_v2.period_log(mst, month, action, reason, actor) VALUES (v_mst, first_day, 'unlock', p->>'reason', v_uid);
    END IF;
    OPEN p_result FOR SELECT first_day::text AS month, do_lock AS locked;
END $$;

-- portal_v2.review_period_v1: from portal-ba1712-c3-v1.sql
CREATE OR REPLACE PROCEDURE portal_v2.review_period_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    m date := (args->>'month')::date;
    is_opened boolean := (args->>'open')::boolean;
    v_check jsonb;
BEGIN
    IF NOT EXISTS(SELECT FROM portal_v2.unit_access WHERE mst=v_mst AND user_id=actor AND role='manager' FOR SHARE)
    THEN RAISE SQLSTATE 'V0403' USING MESSAGE='Yêu cầu không hợp lệ.'; END IF;
    INSERT INTO purchase.unit(mst,name) SELECT tax_code,k_name FROM public.k_orgs WHERE tax_code=v_mst ON CONFLICT DO NOTHING;
    IF m IS NULL OR extract(day FROM m) <> 1 THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Chọn tháng kế toán.'; END IF;
    PERFORM portal_v2.period_close_lock(v_mst, m);
    IF NOT is_opened THEN
        v_check := portal_v2.cost_close_check(v_mst, m);
        IF NOT (v_check->>'ok')::boolean THEN
            PERFORM portal_v2.fail_issues('V0409', coalesce(v_check#>>'{issues,0,code}', 'provisional_cost'),
                coalesce(v_check#>>'{issues,0,message}', 'Không thể khóa kỳ khi giá vốn chưa đối soát xong.'),
                v_check->'issues');
        END IF;
    END IF;
    INSERT INTO purchase.period(mst,month,is_open) SELECT p.mst,m::date,is_opened FROM purchase.unit p
            JOIN public.tbldmnamtaichinh y ON y.mst=p.mst WHERE p.mst=v_mst AND y.namtc=extract(year FROM m)
            ON CONFLICT(mst,month) DO UPDATE SET is_open=excluded.is_open;
    IF NOT FOUND THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Chưa mở sổ hoặc năm tài chính.'; END IF;
    IF NOT is_opened THEN
        INSERT INTO portal_v2.period_lock(mst,month,locked_by) VALUES(v_mst,m,actor) ON CONFLICT DO NOTHING;
        IF FOUND THEN
            INSERT INTO portal_v2.period_log(mst,month,action,reason,actor) VALUES(v_mst,m,'lock','',actor);
        END IF;
    ELSIF EXISTS(SELECT FROM portal_v2.period_lock WHERE mst=v_mst AND month=m) THEN
        RAISE SQLSTATE 'V0409' USING MESSAGE='Kỳ này đã khóa sổ. Mở khóa ở màn Khóa sổ theo kỳ, kèm lý do.';
    END IF;
    OPEN p_result FOR SELECT true AS ok;
END $$;

-- commerce.book_period_v1: from portal-ba1712-c3-v1.sql
CREATE OR REPLACE PROCEDURE commerce.book_period_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_month date := (p->>'month')::date;
    v_locked boolean := (p->>'locked')::boolean;
    v_check jsonb;
BEGIN
    PERFORM portal_v2.period_close_lock(v_mst, v_month);
    IF p->>'mode' = 'household' THEN
        INSERT INTO commerce.cash_period(mst, month, locked) VALUES (v_mst, v_month, v_locked)
        ON CONFLICT(mst, month) DO UPDATE SET locked = excluded.locked;
    ELSE
        IF v_locked THEN
            v_check := portal_v2.cost_close_check(v_mst, v_month);
            IF NOT (v_check->>'ok')::boolean THEN
                PERFORM portal_v2.fail_issues('V0409', coalesce(v_check#>>'{issues,0,code}', 'provisional_cost'),
                    coalesce(v_check#>>'{issues,0,message}', 'Không thể khóa kỳ khi giá vốn chưa đối soát xong.'),
                    v_check->'issues');
            END IF;
        END IF;
        UPDATE purchase.period SET is_open = NOT v_locked WHERE mst = v_mst AND month = v_month;
    END IF;
    OPEN p_result FOR SELECT found AS changed;
END $$;

-- portal_v2.voucher_check: from portal-ba1712-b4r3-v1.sql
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

    -- 5. GV02: the purchase fee goes into the stock value only through allocations, which say which entry carries
    -- it. A chiPhi on a stock line without any allocation is refused.
    v_idx := 0;
    FOR v_row IN SELECT value FROM jsonb_array_elements(portal_v2.rows_of(p_payload, 'stockIn')) LOOP
        v_idx := v_idx + 1;
        IF btrim(coalesce(v_row->>'chiPhi', '')) ~ '^\d+(\.\d+)?$'
           AND (CASE WHEN jsonb_typeof(v_row->'allocations') = 'array' THEN jsonb_array_length(v_row->'allocations') ELSE 0 END) = 0
        THEN
            IF btrim(v_row->>'chiPhi')::numeric > 0 THEN
                v_issues := v_issues || jsonb_build_object(
                    'code', 'fee_allocation_required', 'severity', 'error', 'tab', 'stockIn', 'row', v_idx,
                    'field', 'chiPhi', 'entryId', NULL, 'currency', v_currency,
                    'expected', 'allocations', 'actual', btrim(v_row->>'chiPhi'), 'delta', NULL,
                    'message', format('TAB stockIn dòng %s · Phí thu mua chưa gắn với dòng hạch toán. Dùng "Phí phân bổ" để phân bổ phí vào dòng nhập kho.', v_idx));
            END IF;
        END IF;
    END LOOP;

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

-- portal_v2.post_voucher: from portal-voucher-numbering-v1.sql
CREATE OR REPLACE FUNCTION portal_v2.post_voucher(v portal_v2.voucher_review,actor text)
RETURNS text LANGUAGE plpgsql AS $$
DECLARE
 v_year integer := extract(year FROM v.day); v_num text; v_stt integer;
 header text; seq bigint; code text; l jsonb; n integer; value numeric; d date;
 tab text; line_id text; is_in boolean; item text; wh text; qty numeric; price numeric; amount numeric;
 card public.tbldmtaisan; linked jsonb; available numeric; accumulated numeric; cost numeric;
 invno text; series text; taxid text; counter integer; source_invoice jsonb:=v.payload->'invoice';
 cur text:=upper(coalesce(nullif(trim(v.payload->>'currency'),''),'VND')); is_foreign boolean; rate numeric:=1; places integer:=0;
    v_email text := nullif(btrim(v.payload#>>'{header,email}'),'');
    v_payment text := nullif(btrim(v.payload#>>'{header,hinhThucTT}'),'');
    v_side record; v_src text; v_detail text;
    v_tk text; v_grp text; v_resolved_grp text; v_groups integer; v_locked boolean;
    v_field text; v_raw text; v_link integer;
    is_v3_stock_out boolean;
    cogs_price numeric; cogs_amount numeric; sales_price numeric; sales_amount numeric;
    v_fee numeric; v_fee_apart numeric; v_fee_apart_vnd numeric;
    setting portal_v2.voucher_setting;
    deduct boolean; extra numeric; pending boolean; submitted_pending boolean; warnings jsonb; buyer text;
BEGIN
 IF v.state<>'approved' THEN RAISE EXCEPTION 'Chứng từ cần được duyệt'; END IF;
 -- Amounts in a foreign currency are entered in that currency (2 decimals) and booked in VND at the voucher's rate.
 is_foreign:=cur<>'VND';
 IF is_foreign THEN
   rate:=nullif(v.payload->>'rate','')::numeric; places:=2;
   IF cur !~ '^[A-Z]{3}$' OR rate IS NULL OR rate<=0 THEN RAISE EXCEPTION 'Nhập tỷ giá quy đổi % sang VND',cur USING ERRCODE='22023'; END IF;
   IF v.kind IN ('tangtaisan','giamtaisan','khauhaotaisan') THEN RAISE EXCEPTION 'Chứng từ tài sản ghi bằng VND' USING ERRCODE='22023'; END IF;
 END IF;
 code:=portal_v2.voucher_kind_code(v.kind);
 IF code IS NULL OR jsonb_array_length(v.payload->'entries')<1 THEN RAISE EXCEPTION 'Thiếu loại hoặc dòng hạch toán'; END IF;
 -- No merge or undo while codes are turned into partner codes.
 PERFORM portal_v2.partner_lock_shared(v.mst);
    IF v.kind IN ('phieuthutienmat','phieuchitienmat') AND v_payment IS NULL THEN
        v_payment := 'TM';
    END IF;
    IF length(v_email)>254 OR v_email !~ '^[^\s@]+@[^\s@]+\.[^\s@]+$' THEN
        RAISE EXCEPTION 'Email đối tác không hợp lệ.' USING ERRCODE='V0400';
    END IF;
    IF length(btrim(v.payload#>>'{header,soTaiKhoan}'))>50 OR length(btrim(v.payload#>>'{header,nganHang}'))>150 THEN
        RAISE EXCEPTION 'Số tài khoản tối đa 50 ký tự, tên ngân hàng tối đa 150 ký tự.' USING ERRCODE='V0400';
    END IF;
    IF coalesce(v.payload#>>'{header,luuTaiKhoan}','') <> 'false' THEN
        PERFORM portal_v2.upsert_partner_bank_account(v.mst,v.payload#>>'{header,maSoThue}',
            v.payload#>>'{header,soTaiKhoan}',v.payload#>>'{header,nganHang}',false);
    END IF;
 PERFORM portal_v2.check_account_details(v.mst, v.payload->'entries');
 PERFORM portal_v2.check_deduction(v.payload, places);
 deduct := portal_v2.has_non_deductible(v.payload);
 setting := portal_v2.unit_setting(v.mst);
 SELECT coalesce(bool_or(h.value->>'pendingInvoice' = 'true'), false) INTO submitted_pending
   FROM jsonb_array_elements(v.history) h WHERE h.value->>'action' IN ('submit','resubmit');
 seq:=nextval('purchase.header_seq');
 header:='TBV'||seq;
 v_num := coalesce(nullif(btrim(v.voucher_number),''),portal_v2.next_voucher_number(v.mst,v_year,code,'voucher_review',v.id::text));
 v_stt := portal_v2.next_book_stt(v.mst,v_year);
 IF v_num LIKE 'TS+%' THEN code := 'TS+'; ELSIF v_num LIKE 'TS-%' THEN code := 'TS-'; END IF;
 -- Stock is read after the yearly STT lock and before any stock row, so two postings cannot see the same balance.
 warnings := portal_v2.stock_warnings(v.mst, v.day, v.payload);
 IF jsonb_array_length(warnings) > 0 AND setting.overstock = 'block' THEN
    RAISE EXCEPTION USING ERRCODE='V0409',
        MESSAGE=(SELECT string_agg(w.value->>'message', ' ') FROM jsonb_array_elements(warnings) w),
        DETAIL=jsonb_build_object('code','stock_short','errors',(SELECT jsonb_agg(jsonb_build_object(
            'tab','stockOut','line',w.value->'line','field','soLuong')) FROM jsonb_array_elements(warnings) w))::text;
 END IF;
 PERFORM set_config('portal_v2.stock_warnings', warnings::text, true);
 INSERT INTO public.tblchungtu_hdr(id,mst,kyhieu_ct,stt_gs,loai_chungtu,ngay_ct,noi_dung,ma_dv,ten_nguoi_giao_dich,mst_donvi,ten_donvi,dia_chi,dien_thoai,so_tknh,ngan_hang,hinhthuctt,email,nsd,ngay_thaydoi,ngoai_te,ma_nguoi_giao_dich)
 VALUES(header,v.mst,v_num,v_stt,code,v.day,v.title,coalesce(
   portal_v2.partner_resolve(v.mst,'customer',nullif(v.payload#>>'{header,khachHang}','')),nullif(v.payload#>>'{header,khachHang}',''),
   portal_v2.partner_resolve(v.mst,'supplier',nullif(v.payload#>>'{header,nhaCungCap}','')),nullif(v.payload#>>'{header,nhaCungCap}','')),
 v.payload#>>'{header,tenNguoiGiaoDich}',v.payload#>>'{header,maSoThue}',coalesce(nullif(v.payload#>>'{header,tenDonVi}',''),v.payload->>'partner'),
 v.payload#>>'{header,diaChi}',v.payload#>>'{header,dienThoai}',btrim(v.payload#>>'{header,soTaiKhoan}'),btrim(v.payload#>>'{header,nganHang}'),v_payment,v_email,actor,now(),
 is_foreign,nullif(v.payload#>>'{header,maNguoiGiaoDich}',''));
 n:=0;
 FOR l IN SELECT jsonb_array_elements(v.payload->'entries') LOOP
   n:=n+1; value:=(l->>'amount')::numeric;
   IF value IS NULL OR value<=0 OR value<>round(value,places) OR round(value*rate)<=0 OR
      NOT EXISTS(SELECT FROM public.tbldmtaikhoan WHERE mst=v.mst AND sohieutk=l->>'debit' AND trang_thai=1) OR
      NOT EXISTS(SELECT FROM public.tbldmtaikhoan WHERE mst=v.mst AND sohieutk=l->>'credit' AND trang_thai=1)
   THEN RAISE EXCEPTION 'Kiểm tra tài khoản, số tiền hạch toán dòng %',n USING ERRCODE='22023'; END IF;
   extra := 0;
   IF deduct THEN
     extra := coalesce(nullif(btrim(l->>'thueKhongKhauTru'),''),'0')::numeric
       + coalesce((SELECT sum(nullif(btrim(s->>'thueKhongKhauTru'),'')::numeric)
                   FROM jsonb_array_elements(portal_v2.rows_of(v.payload,'stockIn')) s
                   WHERE btrim(s->>'dongHachToan') = n::text), 0);
     value := value + extra;
   END IF;
   INSERT INTO public.tblchungtu_dtl_hachtoan(id,mst,hdr_id,ngay_ct,dong_ct,tk_no,tk_co,so_tien,doituong_no,doituong_co,kyhieu_so_hoadon,
       thoihan_thanhtoan,thoihan_chietkhau,ma_ngoaite,ty_gia,nguyen_te)
   VALUES(header||'-'||n,v.mst,header,v.day,n,l->>'debit',l->>'credit',round(value*rate),
       portal_v2.partner_post_code(v.mst,l->>'debit',nullif(l->>'chiTietNo',''),actor,header),
       portal_v2.partner_post_code(v.mst,l->>'credit',nullif(l->>'chiTietCo',''),actor,header),
       nullif(l->>'kyHieuSoHoaDon',''),portal_v2.voucher_day(l->>'thoiHanThanhToan'),portal_v2.voucher_day(l->>'thoiHanChietKhau'),
       CASE WHEN is_foreign THEN cur END,CASE WHEN is_foreign THEN rate END,CASE WHEN is_foreign THEN value END);
 END LOOP;
 PERFORM purchase.write_ledger(v.mst,header);
 IF is_foreign THEN
   -- Foreign currency book per account, both sides of each line, as tblgiaodich_taikhoan does for VND.
   INSERT INTO public.tblgiaodich_ngoaite(mst,hdr_id,htoan_id,ngay_ct,noi_dung,sohieutk,ma_ngoaite,ngoaite_no,ngoaite_co,tygia,
       so_tien_no,so_tien_co,sohieutk_doiung,ma_chitiet)
   SELECT d.mst,d.hdr_id,d.id,d.ngay_ct,v.title,x.account,d.ma_ngoaite,x.fc_debit,x.fc_credit,d.ty_gia,x.debit,x.credit,x.opposite,x.detail
   FROM public.tblchungtu_dtl_hachtoan d CROSS JOIN LATERAL (VALUES
       (d.tk_no,d.nguyen_te,0::numeric,d.so_tien,0::numeric,d.tk_co,d.doituong_no),
       (d.tk_co,0::numeric,d.nguyen_te,0::numeric,d.so_tien,d.tk_no,d.doituong_co)
   ) x(account,fc_debit,fc_credit,debit,credit,opposite,detail)
   WHERE d.mst=v.mst AND d.hdr_id=header;
 END IF;
    FOREACH tab IN ARRAY ARRAY['stockIn','stockOut'] LOOP
        is_in := tab='stockIn';
        n := 0;
        FOR l IN SELECT jsonb_array_elements(CASE WHEN jsonb_typeof(v.payload->tab)='array' THEN v.payload->tab ELSE '[]'::jsonb END) LOOP
            n := n+1;
            item := nullif(btrim(l->>'maVatTu'),'');
            wh := nullif(btrim(CASE WHEN is_in THEN l->>'maKhoNhap' ELSE l->>'maKhoXuat' END),'');
            v_tk := nullif(btrim(CASE WHEN is_in THEN l->>'tkNhap' ELSE l->>'tkXuat' END),'');
            v_grp := nullif(btrim(l->>'maNhom'),'');
            SELECT count(distinct m.group_code),min(m.group_code),bool_or(m.locked)
            INTO v_groups,v_resolved_grp,v_locked
            FROM portal_v2.stock_item_match(v.mst, extract(year from v.day)::int, wh, item, v_tk, v_grp) m;
            IF v_groups>1 THEN
                RAISE EXCEPTION 'Dòng % · Chọn Nhóm vật tư cho mã %.',n,item USING ERRCODE='V0400';
            ELSIF v_groups=0 OR v_locked THEN
                RAISE EXCEPTION 'Dòng % · Kiểm tra kho, nhóm và mã vật tư.',n USING ERRCODE='V0400';
            END IF;
            BEGIN
                v_raw := nullif(btrim(l->>'dongHachToan'),'');
                v_link := v_raw::integer;
                IF v_raw !~ '^[0-9]+$' OR v_link NOT BETWEEN 1 AND jsonb_array_length(v.payload->'entries') THEN
                    RAISE EXCEPTION 'Dòng % · Dòng hạch toán không hợp lệ.',n USING ERRCODE='V0400';
                END IF;
                FOREACH v_field IN ARRAY ARRAY['soLuong','soLuongTheoChungTu','donGiaVon','donGiaBan','thanhTien','thanhTienBan'] LOOP
                    v_raw := nullif(btrim(l->>v_field),'');
                    IF (v_field='soLuong' AND (v_raw IS NULL OR v_raw::numeric<=0))
                       OR v_raw::numeric<0 OR v_raw::numeric>='Infinity'::numeric THEN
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
            line_id := header||CASE WHEN is_in THEN 'N' ELSE 'X' END||n;
            price := nullif(btrim(l->>'donGiaBan'),'')::numeric;
            amount := nullif(btrim(l->>'thanhTien'),'')::numeric;
            IF is_in THEN
                amount := coalesce(amount,round(qty*price,places));
                extra := CASE WHEN deduct THEN coalesce(nullif(btrim(l->>'thueKhongKhauTru'),''),'0')::numeric ELSE 0 END;
                -- Fee declared as allocations to an inventory account (GV02); chiPhi only counts on a line whose
                -- allocations name no fee, and voucher_check refuses it on a line without allocations. v_fee shares
                -- the goods entry and is converted with the goods; v_fee_apart is converted like its own entries.
                SELECT sum(f.amount) FILTER (WHERE f.idx = v_link), sum(f.amount) FILTER (WHERE f.idx IS DISTINCT FROM v_link),
                       sum(coalesce(f.base, round(f.amount*rate))) FILTER (WHERE f.idx IS DISTINCT FROM v_link)
                INTO v_fee, v_fee_apart, v_fee_apart_vnd
                FROM (
                    SELECT (a->>'amount')::numeric AS amount,
                           CASE WHEN is_foreign AND a->>'baseAmount' ~ '^-?\d+(\.\d+)?$' THEN (a->>'baseAmount')::numeric END AS base,
                           e.idx, e.debit
                    FROM jsonb_array_elements(CASE WHEN jsonb_typeof(l->'allocations') = 'array' THEN l->'allocations' ELSE '[]'::jsonb END) a
                    CROSS JOIN LATERAL (
                        SELECT x.idx::integer AS idx, x.value->>'debit' AS debit
                        FROM jsonb_array_elements(v.payload->'entries') WITH ORDINALITY x(value, idx)
                        WHERE x.value->>'lineId' = a->>'entryId' OR x.idx::text = a->>'entryId'
                        ORDER BY (x.value->>'lineId' = a->>'entryId') DESC NULLS LAST LIMIT 1
                    ) e
                    WHERE a->>'role' = 'fee' AND a->>'amount' ~ '^-?\d+(\.\d+)?$'
                ) f
                WHERE f.debit LIKE '15%';
                IF jsonb_path_exists(l, '$.allocations[*] ? (@.role == "fee")') THEN
                    v_fee := coalesce(v_fee, 0); v_fee_apart := coalesce(v_fee_apart, 0); v_fee_apart_vnd := coalesce(v_fee_apart_vnd, 0);
                ELSE
                    v_fee := CASE WHEN btrim(l->>'chiPhi') ~ '^\d+(\.\d+)?$' THEN btrim(l->>'chiPhi')::numeric ELSE 0 END;
                    v_fee_apart := 0; v_fee_apart_vnd := 0;
                END IF;
                IF extra > 0 OR v_fee + v_fee_apart > 0 THEN
                    -- Tax that cannot be deducted and the purchase fee are part of the cost of the goods (SPEC G4, GV02).
                    amount := amount + greatest(extra, 0) + v_fee;
                    price := round((amount + v_fee_apart)/qty, 8);
                END IF;
                amount := round(amount*rate) + v_fee_apart_vnd;
                price := price*rate;
                INSERT INTO public.tblchungtu_dtl_nhapvattu(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_no_ma_kho,tk_no_ma_nhom,
                    ma_vattu,ten_vattu,dvt,soluong,soluong_theochungtu,don_gia,thanh_tien,dong_hachtoan)
                VALUES(line_id,v.mst,header,v.day,l->>'tkNhap',l->>'tkXuat',wh,v_resolved_grp,
                    item,l->>'tenVatTu',l->>'dvt',qty,nullif(btrim(l->>'soLuongTheoChungTu'),'')::numeric,price,amount,v_link);
            ELSE
                BEGIN
                    is_v3_stock_out := coalesce(nullif(v.payload->>'schemaVersion','')::int,0)>=3
                        OR l ? 'donGiaVon' OR l ? 'thanhTienBan';
                EXCEPTION WHEN data_exception THEN
                    RAISE EXCEPTION 'Phiên bản chứng từ không hợp lệ.' USING ERRCODE='V0400';
                END;
                IF is_v3_stock_out THEN
                    cogs_price := nullif(btrim(l->>'donGiaVon'),'')::numeric;
                    cogs_amount := coalesce(amount,round(qty*cogs_price,places),0);
                    sales_price := price;
                    sales_amount := coalesce(nullif(btrim(l->>'thanhTienBan'),'')::numeric,round(qty*sales_price,places));
                ELSE
                    -- Legacy donGiaBan is cost, never a sale.
                    cogs_price := price;
                    cogs_amount := coalesce(amount,round(qty*price,places));
                    IF cogs_amount IS NULL THEN
                        RAISE EXCEPTION 'Dòng % · Thiếu giá trị xuất kho.',n USING ERRCODE='V0400';
                    END IF;
                    sales_price := NULL;
                    sales_amount := NULL;
                END IF;
                cogs_amount := round(cogs_amount*rate);
                cogs_price := cogs_price*rate;
                sales_amount := round(sales_amount*rate);
                sales_price := sales_price*rate;
                INSERT INTO public.tblchungtu_dtl_xuatvattu(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_co_ma_kho,tk_co_ma_nhom,
                    ma_vattu,ten_vattu,dvt,soluong,soluong_theochungtu,don_gia,thanh_tien,don_gia_ban,thanh_tien_ban,dong_hachtoan)
                VALUES(line_id,v.mst,header,v.day,l->>'tkNhap',l->>'tkXuat',wh,v_resolved_grp,
                    item,l->>'tenVatTu',l->>'dvt',qty,nullif(btrim(l->>'soLuongTheoChungTu'),'')::numeric,
                    cogs_price,cogs_amount,sales_price,sales_amount,v_link);
                price := cogs_price;
                amount := cogs_amount;
            END IF;
            INSERT INTO public.tblgiaodich_vattu(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_no_ma_kho,tk_co_ma_kho,
                tk_no_ma_nhom,tk_co_ma_nhom,ma_vattu,ten_vattu,dvt,soluong,don_gia,thanh_tien)
            VALUES(line_id,v.mst,header,v.day,l->>'tkNhap',l->>'tkXuat',CASE WHEN is_in THEN wh END,CASE WHEN NOT is_in THEN wh END,
                CASE WHEN is_in THEN v_resolved_grp END,CASE WHEN NOT is_in THEN v_resolved_grp END,item,l->>'tenVatTu',l->>'dvt',qty,price,amount);
        END LOOP;
    END LOOP;
 FOREACH tab IN ARRAY ARRAY['invoiceIn','invoiceOut'] LOOP
   n:=0; is_in:=tab='invoiceIn';
   item:=CASE WHEN is_in THEN 'tblchungtu_dtl_hoadon' ELSE 'tblchungtu_dtl_hoadon_banra' END;
   FOR l IN SELECT jsonb_array_elements(portal_v2.rows_of(v.payload,tab)) LOOP
     n:=n+1; invno:=l->>'soHoaDon'; taxid:=l->>'maSoThue';
     series:=coalesce(nullif(l->>'kyHieu',''),source_invoice->>'series','');
     d:=portal_v2.voucher_day(l->>'ngayHoaDon');
     pending := NOT is_in AND portal_v2.invoice_blank(l) AND (setting.pending_invoice OR submitted_pending);
     IF pending THEN
       invno:=''; d:=NULL;
     ELSIF d IS NULL OR nullif(invno,'') IS NULL OR nullif(taxid,'') IS NULL THEN
       RAISE EXCEPTION 'Kiểm tra ngày, số hóa đơn và MST dòng %',n USING ERRCODE='22023';
     ELSE
       -- A sales invoice is unique by series, number and year; its buyer may have no tax code (SPEC G13).
       buyer := CASE WHEN is_in THEN taxid END;
       PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|',v.mst,item,buyer,upper(series),invno,extract(year from d)),0));
       EXECUTE format('select count(*) from public.%I where mst=$1 and ($2::text is null or mst_nguoi_muaban=$2)
         and upper(coalesce(kyhieu_hoadon,%L))=upper($3)
         and so_hoadon=$4 and extract(year from ngay_hoadon)=extract(year from $5::date) and hdr_id<>$6',item,'')
         INTO counter USING v.mst,buyer,series,invno,d,header;
       IF counter>0 THEN
         PERFORM portal_v2.fail('V0409','invoice_duplicate',format('Hóa đơn đã có trong sổ: ký hiệu %s số %s.',series,invno),tab,n,'soHoaDon');
       END IF;
     END IF;
     line_id := header||CASE WHEN is_in THEN 'M' ELSE 'B' END||n;
     EXECUTE format('insert into public.%I(id,mst,hdr_id,ngay_ct,tk_no,tk_co,mau_hoadon,kyhieu_hoadon,so_hoadon,ngay_hoadon,nguoi_muaban,mst_nguoi_muaban,tien_hang,thuesuat,thue,tongtien,ma_loai_thuesuat)
       values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16,$17)',item)
       USING line_id,v.mst,header,v.day,
       CASE WHEN is_in AND l->>'khongKhauTru'='true' THEN NULL ELSE l->>'tkThueDauVao' END,
       l->>'tkThueDauRa',coalesce(l->>'mauHoaDon',source_invoice->>'form'),series,invno,d,
       l->>'nguoiMuaBan',nullif(taxid,''),round(nullif(l->>'tienHang','')::numeric*rate),nullif(l->>'thueSuat','')::numeric,
       round(nullif(l->>'tienThue','')::numeric*rate),round(nullif(l->>'tongTien','')::numeric*rate),
       portal_v2.tax_type_code(l->>'hangHoaChiuThue');
     IF is_in THEN
       UPDATE public.tblchungtu_dtl_hoadon SET khong_khau_tru = coalesce(l->>'khongKhauTru'='true', false)
       WHERE id=line_id AND mst=v.mst AND hdr_id=header;
     ELSE
       UPDATE public.tblchungtu_dtl_hoadon_banra SET trang_thai_phat_hanh = CASE WHEN pending THEN 'pending' ELSE 'issued' END
       WHERE id=line_id AND mst=v.mst AND hdr_id=header;
     END IF;
   END LOOP;
 END LOOP;
 IF v.kind IN ('tangtaisan','giamtaisan','khauhaotaisan') THEN
   IF coalesce(jsonb_array_length(v.payload->'assets'),0)=0 THEN RAISE EXCEPTION 'Chọn thẻ tài sản' USING ERRCODE='22023'; END IF;
   n:=0;
   FOR l IN SELECT jsonb_array_elements(v.payload->'assets') LOOP
     n:=n+1;
     SELECT * INTO STRICT card FROM public.tbldmtaisan WHERE mst=v.mst AND ma_taisan=l->>'code'
       AND sohieutk=l->>'account' AND ma_kho=l->>'warehouse' AND ma_nhom=l->>'group' AND trang_thai=1;
     PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|',v.mst,card.sohieutk,card.ma_kho,card.ma_nhom,card.ma_taisan),0));
     counter:=nullif(l->>'entry','')::int;
     IF counter IS NULL OR counter<1 OR counter>jsonb_array_length(v.payload->'entries') THEN
       RAISE EXCEPTION 'Chọn dòng hạch toán tài sản' USING ERRCODE='22023'; END IF;
     linked:=v.payload->'entries'->(counter-1); qty:=(l->>'quantity')::numeric; amount:=(l->>'value')::numeric;
     IF qty IS NULL OR qty<=0 OR amount IS NULL OR amount<=0 OR amount<>(linked->>'amount')::numeric
       OR (v.kind='tangtaisan' AND linked->>'debit'<>card.sohieutk)
       OR (v.kind='giamtaisan' AND linked->>'credit'<>card.sohieutk)
       OR (SELECT count(*) FROM jsonb_array_elements(v.payload->'assets') x WHERE x->>'entry'=l->>'entry')<>1 THEN
       RAISE EXCEPTION 'Kiểm tra số lượng, giá trị và định khoản tài sản' USING ERRCODE='22023'; END IF;
     SELECT coalesce(card.soluong_dauky,0)+coalesce(sum(q),0),coalesce(card.nguyengia,0)+coalesce(sum(a),0) INTO available,cost
       FROM (SELECT soluong q,thanh_tien a FROM public.tblchungtu_dtl_tangtaisan WHERE mst=v.mst AND ma_taisan=card.ma_taisan AND
          (tk_no,tk_no_ma_kho,tk_no_ma_nhom)=(card.sohieutk,card.ma_kho,card.ma_nhom) AND ngay_ct::date<=v.day
          UNION ALL SELECT -soluong,-thanh_tien FROM public.tblchungtu_dtl_giamtaisan WHERE mst=v.mst AND ma_taisan=card.ma_taisan
          AND (tk_co,tk_co_ma_kho,tk_co_ma_nhom)=(card.sohieutk,card.ma_kho,card.ma_nhom) AND ngay_ct::date<=v.day) changes;
     IF v.kind='khauhaotaisan' THEN
       IF EXISTS(SELECT FROM public.tblchungtu_dtl_khaohao WHERE mst=v.mst AND (ma_taisan,sohieutk,ma_kho,ma_nhom)=
         (card.ma_taisan,card.sohieutk,card.ma_kho,card.ma_nhom) AND date_trunc('month',ngay_ct)=date_trunc('month',v.day::timestamp)) THEN
         RAISE EXCEPTION 'Thẻ đã phân bổ trong tháng' USING ERRCODE='23505'; END IF;
       SELECT coalesce(card.haomon_luyke,0)+coalesce(sum(muctrich),0)+amount INTO accumulated FROM public.tblchungtu_dtl_khaohao
         WHERE mst=v.mst AND (ma_taisan,sohieutk,ma_kho,ma_nhom)=(card.ma_taisan,card.sohieutk,card.ma_kho,card.ma_nhom) AND ngay_ct::date<=v.day;
       IF qty>available OR accumulated>cost THEN RAISE EXCEPTION 'Vượt giá trị phân bổ còn lại' USING ERRCODE='22023'; END IF;
       INSERT INTO public.tblchungtu_dtl_khaohao(id,mst,hdr_id,ngay_ct,sohieutk,ma_kho,ma_nhom,ma_taisan,ten_taisan,soluong,
         sohieutk_khauhao,taikhoan_phanbo,nguyengia,haomon_luyke,giatri_conlai,muctrich)
         VALUES(header||'K'||n,v.mst,header,v.day,card.sohieutk,card.ma_kho,card.ma_nhom,card.ma_taisan,card.ten_taisan,qty,
         linked->>'credit',linked->>'debit',cost,accumulated,cost-accumulated,amount);
     ELSE
       is_in:=v.kind='tangtaisan';
       IF NOT is_in AND (qty>available OR amount>cost) THEN RAISE EXCEPTION 'Vượt tài sản hiện có' USING ERRCODE='22023'; END IF;
       EXECUTE format('insert into public.%I(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_no_ma_kho,tk_co_ma_kho,tk_no_ma_nhom,tk_co_ma_nhom,
         ma_taisan,ten_taisan,dvt,soluong,thanh_tien,dong_hachtoan) values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16)',
         CASE WHEN is_in THEN 'tblchungtu_dtl_tangtaisan' ELSE 'tblchungtu_dtl_giamtaisan' END)
         USING header||'T'||n,v.mst,header,v.day,linked->>'debit',linked->>'credit',CASE WHEN is_in THEN card.ma_kho END,
           CASE WHEN NOT is_in THEN card.ma_kho END,CASE WHEN is_in THEN card.ma_nhom END,CASE WHEN NOT is_in THEN card.ma_nhom END,
           card.ma_taisan,card.ten_taisan,card.dvt,qty,
           amount + CASE WHEN deduct AND is_in THEN coalesce(nullif(btrim(linked->>'thueKhongKhauTru'),''),'0')::numeric ELSE 0 END,
           counter;
     END IF;
   END LOOP;
 END IF;
 RETURN header;
END $$;

-- portal_v2.read_view_v1: from portal-read-v1.sql
create or replace procedure portal_v2.read_view_v1(in p_params text, inout p_result refcursor)
language plpgsql as $proc$
declare
    p jsonb := p_params::jsonb;
    source_sql text;
    sort_sql text;
begin
    case p->>'view'
    when 'DASHBOARD' then
        source_sql := $view$
            select (select count(*) from public.tblchungtu_hdr where mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1) as documents,
             (select count(*) from public.tbldmtaikhoan where mst=s.mst) as accounts,
             (select count(*) from public.tblkhachhang_nhacungcap where mst=s.mst and gop_vao is null and khach_hang) as customers,
             (select count(*) from public.tblkhachhang_nhacungcap where mst=s.mst and gop_vao is null and nha_cungcap) as suppliers,
             (select count(distinct hdr_id) from public.tblgiaodich_taikhoan where mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1) as linked_documents,
             (select sum(du_co_ncc)::text from public.tblkhachhang_nhacungcap where mst=s.mst and gop_vao is null) as supplier_credit,
             (select sum(amount)::text from (
                  select o.amount from portal_v2.item_opening o
                  where o.mst=s.mst and o.year=extract(year from s.start_date)::int and o.confirmed
                    and portal_v2.warehouse_readable(s.mst,s.uid,o.warehouse)
                  union all
                  select x.gia_tri_dau_ky from public.tbldmvattu_hanghoa x
                  where x.mst=s.mst and x.nam=extract(year from s.start_date)::int
                    and portal_v2.warehouse_readable(s.mst,s.uid,x.ma_kho)
                    and not exists (select from portal_v2.item_legacy_map m
                        where m.mst=x.mst and m.legacy_warehouse=x.ma_kho and m.legacy_code=x.ma_vattu
                          and m.legacy_group=coalesce(x.ma_nhom,'') and m.legacy_account=btrim(x.sohieutk)
                          and m.legacy_year=x.nam)) opening) as stock_opening
             from scope s
        $view$;
        sort_sql := 'documents';
    when 'UNITS' then
        source_sql := $view$
            select tax_code code, k_name name, address, phone, email from public.k_orgs, scope s where tax_code=s.mst
        $view$;
        sort_sql := 'code';
    when 'PARTNER_BANKS' then
        source_sql := $view$
            select partner,code,name,is_default::text as is_default,active::text as active from (
                select distinct on (partner, code) partner,code,name,is_default,active
                from scope s cross join lateral (
                    select b.partner_tax_code partner,b.account_number code,b.bank_name name,
                           b.is_default,b.updated_at,1 priority,b.active
                    from portal_v2.partner_bank_account b where b.mst=s.mst
                    union all
                    select btrim(c.mst_kh_ncc),btrim(c.tai_khoan),coalesce(btrim(c.ngan_hang),''),true,null,2,true
                    from public.tblkhachhang_nhacungcap c where c.mst=s.mst and coalesce(c.trang_thai,1)=1
                ) u
                where nullif(btrim(partner),'') is not null and nullif(btrim(code),'') is not null
                  and (s.ref='' or partner=btrim(s.ref))
                order by partner,code,priority asc,is_default desc,(nullif(name,'') is null) asc,updated_at desc nulls last
            ) chosen cross join scope f where chosen.active or f.status='all'
        $view$;
        sort_sql := 'partner, is_default desc, code';
    when 'PARTNERS' then
        source_sql := $view$
            with partner as (
              select p.* from public.tblkhachhang_nhacungcap p, scope s where p.mst=s.mst and p.gop_vao is null
            ), earlier as (
              -- Old codes of the two old catalogues and codes of merged partners, so a search still finds them.
              select k.partner, string_agg(distinct k.code, ', ' order by k.code) as codes from (
                select coalesce(m.gop_vao,m.id) as partner, a.old_id as code from scope s
                  join portal_v2.partner_alias a on a.mst=s.mst
                  join public.tblkhachhang_nhacungcap m on m.mst=a.mst and m.id=a.partner_id
                union all
                select m.gop_vao, m.id from public.tblkhachhang_nhacungcap m, scope s where m.mst=s.mst and m.gop_vao is not null
              ) k where k.code<>k.partner group by k.partner
            )
            select case when p.khach_hang and p.nha_cungcap then 'Khách hàng / Nhà cung cấp'
                when p.nha_cungcap then 'Nhà cung cấp' else 'Khách hàng' end kind,
              p.mst_kh_ncc code, p.ten_congty name,
              case when p.khach_hang then p.id::text end customer_id, case when p.nha_cungcap then p.id::text end supplier_id,
              case when p.nha_cungcap then p.ten_congty end supplier_name, p.dia_chi address, p.dien_thoai phone,
              case when p.khach_hang then p.du_no::text end customer_debit,
              case when p.khach_hang then p.du_co::text end customer_credit,
              case when p.nha_cungcap then p.du_no_ncc::text end supplier_debit,
              case when p.nha_cungcap then p.du_co_ncc::text end supplier_credit,
              coalesce(card.account,pb.account_number) bank_account,
              case when card.account is not null then coalesce(btrim(p.ngan_hang),'') else pb.bank_name end bank,
              nullif(btrim(p.email),'') email,
              p.id::text partner_code, coalesce(p.khach_hang,false) is_customer, coalesce(p.nha_cungcap,false) is_supplier,
              coalesce(p.trang_thai,1)=1 active, e.codes old_codes
            from partner p cross join scope s
            left join earlier e on e.partner=p.id
            cross join lateral (
                -- A deactivated account stays on the old card columns but is no longer suggested.
                select case when not exists(select from portal_v2.partner_bank_account x where x.mst=p.mst
                            and x.partner_tax_code=btrim(p.mst_kh_ncc) and x.account_number=btrim(p.tai_khoan) and not x.active)
                        then nullif(btrim(p.tai_khoan),'') end as account
            ) card
            left join lateral (
                select b.account_number,b.bank_name from portal_v2.partner_bank_account b
                where b.mst=p.mst and b.partner_tax_code=p.mst_kh_ncc and b.active
                order by b.is_default desc,b.updated_at desc,b.account_number limit 1
            ) pb on true
            where (s.role='' or (s.role='customer' and p.khach_hang) or (s.role='supplier' and p.nha_cungcap))
              and (s.status<>'active' or coalesce(p.trang_thai,1)=1)
        $view$;
        sort_sql := 'code,partner_code';
    when 'ASSETS' then
        source_sql := $view$
            select 'Tài sản cố định' kind, ma_taisan code, ten_taisan name, sohieutk account, ma_kho warehouse, nguyengia::text cost, haomon_luyke::text accumulated, giatri_conlai::text residual
             from public.tbldmtaisan a, scope s where a.mst=s.mst
             union all
             select 'Chi phí trả trước', ma_taisan, ten_taisan, sohieutk, ma_kho, nguyengia::text, haomon_luyke::text, giatri_conlai::text
             from public.tbldmchiphi_tratruoc a, scope s where a.mst=s.mst
        $view$;
        sort_sql := 'code';
    when 'WAREHOUSES' then
        source_sql := $view$
            select ma_kho code, ten_kho name, sohieutk account from public.tbldmkhohang w, scope s where w.mst=s.mst and portal_v2.warehouse_readable(s.mst,s.uid,w.ma_kho)
        $view$;
        sort_sql := 'code';
    when 'ITEMS' then
        source_sql := $view$
            select ma_vattu code, ten_vattu name, ma_kho warehouse, ma_nhom category, dvt unit, sohieutk account, nam as year, luong_dau_ky::text quantity, gia_tri_dau_ky::text amount
             from public.tbldmvattu_hanghoa i, scope s where i.mst=s.mst and portal_v2.warehouse_readable(s.mst,s.uid,i.ma_kho)
        $view$;
        sort_sql := 'code';
    when 'STOCK' then
        source_sql := $view$
            select ngay_ct::date::text date, hdr_id::text document_id, ma_vattu code, ten_vattu name, tk_no_ma_kho warehouse_debit, tk_co_ma_kho warehouse_credit, dvt unit, soluong::text quantity, thanh_tien::text amount
             from public.tblgiaodich_vattu v, scope s where v.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
             and (coalesce(v.tk_no_ma_kho,'')='' or portal_v2.warehouse_readable(s.mst,s.uid,v.tk_no_ma_kho))
             and (coalesce(v.tk_co_ma_kho,'')='' or portal_v2.warehouse_readable(s.mst,s.uid,v.tk_co_ma_kho))
        $view$;
        sort_sql := 'date desc, code';
    when 'DOCUMENTS' then
        source_sql := $view$
            select h.ngay_ct::date::text date, h.kyhieu_ct code, h.stt_gs::text book_number, h.loai_chungtu kind, h.noi_dung description, h.ten_donvi partner, h.id::text document_id
             from public.tblchungtu_hdr h, scope s where h.mst=s.mst and
               ((s.ref='' and h.ngay_ct >= s.start_date and h.ngay_ct < s.end_date + 1) or h.id::text=s.ref)
        $view$;
        sort_sql := 'date desc,book_number,document_id';
    when 'ENTRIES' then
        source_sql := $view$
            with header as (
              select portal_v2.purchase_headers(s.mst) as id from scope s
            ), entry as (
              select d.ngay_ct::date::text date, d.hdr_id::text document_id, h.kyhieu_ct code, h.stt_gs::text book_number, d.dong_ct line,
                d.tk_no debit_account, d.tk_co credit_account, d.doituong_no debit_object,
                d.doituong_co credit_object, d.so_tien::text amount, d.ma_ngoaite currency,
                coalesce(portal_v2.partner_source(d.tk_no,p.id is not null),'') debit_source,
                coalesce(portal_v2.partner_source(d.tk_co,p.id is not null),'') credit_source
               from public.tblchungtu_dtl_hachtoan d
               left join public.tblchungtu_hdr h on h.mst=d.mst and h.id=d.hdr_id
               left join header p on p.id=d.hdr_id
               cross join scope s where d.mst=s.mst and
                 ((s.ref='' and d.ngay_ct >= s.start_date and d.ngay_ct < s.end_date + 1) or d.hdr_id::text=s.ref)
            ), wanted as (
              select distinct x.account, x.source, x.object from entry e cross join lateral (values
                (e.debit_account::text,e.debit_source,e.debit_object::text),
                (e.credit_account::text,e.credit_source,e.credit_object::text)) x(account,source,object) where x.object<>''
            ), named as (
              select n.* from scope s cross join (select array_agg(account) a, array_agg(source) s, array_agg(object) c from wanted) w
              cross join lateral portal_v2.object_names(s.mst,w.a,w.s,w.c) n
            )
            select e.date, e.document_id, e.code, e.book_number, e.line, e.debit_account, e.credit_account, e.debit_object,
              e.credit_object, e.amount, e.currency, dn.name debit_object_name, cn.name credit_object_name
            from entry e
            left join named dn on dn.account=e.debit_account and dn.source=e.debit_source and dn.code=e.debit_object
            left join named cn on cn.account=e.credit_account and cn.source=e.credit_source and cn.code=e.credit_object
        $view$;
        sort_sql := 'date desc,code,book_number,line';
    when 'INVOICES' then
        source_sql := $view$
            select 'Mua vào' kind, ngay_hoadon::date::text date, so_hoadon code, kyhieu_hoadon series, nguoi_muaban partner, mst_nguoi_muaban tax_code, tien_hang::text net, thue::text tax, tongtien::text gross, hdr_id::text document_id, (not coalesce(khong_khau_tru,false))::text deductible
             from public.tblchungtu_dtl_hoadon i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
             union all
             select 'Bán ra', ngay_hoadon::date::text, so_hoadon, kyhieu_hoadon, nguoi_muaban, mst_nguoi_muaban, tien_hang::text, thue::text, tongtien::text, hdr_id::text, null::text
             from public.tblchungtu_dtl_hoadon_banra i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
        $view$;
        sort_sql := 'date desc,code';
    when 'LEDGER' then
        source_sql := $view$
            with header as (
              select portal_v2.purchase_headers(s.mst) as id from scope s
            ), line as (
              select ngay_ct::date::text date, stt_gs::text book_number, sohieutk account, sohieutk_doiung opposite, doituong object,
                noi_dung description, so_tien_no::text debit, so_tien_co::text credit, hdr_id::text document_id,
                coalesce(portal_v2.partner_source(t.sohieutk,h.id is not null),'') source
               from public.tblgiaodich_taikhoan t cross join scope s left join header h on h.id=t.hdr_id
               where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
                 and (s.ref='' or sohieutk=s.ref or (right(s.ref,1)='*' and starts_with(sohieutk,left(s.ref,-1))))
            ), wanted as (
              select distinct account::text account, source, object::text object from line where object<>''
            ), named as (
              select n.* from scope s cross join (select array_agg(account) a, array_agg(source) s, array_agg(object) c from wanted) w
              cross join lateral portal_v2.object_names(s.mst,w.a,w.s,w.c) n
            )
            select l.date, l.book_number, l.account, l.opposite, l.object, l.description, l.debit, l.credit, l.document_id,
              n.name object_name
            from line l left join named n on n.account=l.account and n.source=l.source and n.code=l.object
        $view$;
        sort_sql := 'date,book_number';
    when 'BALANCE' then
        source_sql := $view$
            select sohieutk account, sum(so_tien_no)::text debit, sum(so_tien_co)::text credit,
             (coalesce(sum(so_tien_no),0)-coalesce(sum(so_tien_co),0))::text difference
             from public.tblgiaodich_taikhoan t, scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 group by sohieutk
        $view$;
        sort_sql := 'account';
    when 'VAT' then
        source_sql := $view$
            select kind, count(*) invoices, sum(net)::text net, sum(tax)::text tax, sum(gross)::text gross,
              sum(deductible)::text deductible_tax from (
             select 'Mua vào' kind, tien_hang net, thue tax, tongtien gross,
              case when coalesce(khong_khau_tru,false) then 0 else thue end deductible from public.tblchungtu_dtl_hoadon i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
             union all
             select 'Bán ra', tien_hang, thue, tongtien, null from public.tblchungtu_dtl_hoadon_banra i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
             ) invoices group by kind
        $view$;
        sort_sql := 'kind';
    when 'RATES' then
        source_sql := $view$
            select ngay_ct::date::text date, ma_ngoaite currency, tygia::text rate, sohieutk account, noi_dung description, hdr_id::text document_id
             from public.tblgiaodich_ngoaite t, scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
        $view$;
        sort_sql := 'date desc,currency';
    when 'RECONCILIATION' then
        source_sql := $view$
            select coalesce(g.account,d.account) account, coalesce(g.debit,0)::text debit, coalesce(d.debit,0)::text entry_debit, coalesce(g.credit,0)::text credit, coalesce(d.credit,0)::text entry_credit,
             case when coalesce(g.debit,0)=coalesce(d.debit,0) and coalesce(g.credit,0)=coalesce(d.credit,0) then 'Khớp' else 'Chênh lệch' end status
             from (select sohieutk account, sum(so_tien_no) debit, sum(so_tien_co) credit from public.tblgiaodich_taikhoan t, scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 group by sohieutk) g
             full join (select account,sum(debit) debit,sum(credit) credit from public.tblchungtu_dtl_hachtoan d cross join scope s cross join lateral (values(d.tk_no,d.so_tien,0),(d.tk_co,0,d.so_tien)) l(account,debit,credit) where d.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 and nullif(account,'') is not null group by account) d on d.account=g.account
        $view$;
        sort_sql := 'account';
    when 'PERFORMANCE' then
        source_sql := $view$
            select to_char(date_trunc('month',ngay_ct),'YYYY-MM') as month,
              sum(case when left(sohieutk,3)='511' then coalesce(so_tien_co,0)-coalesce(so_tien_no,0) else 0 end)::text revenue,
              sum(case when left(sohieutk,3)='632' then coalesce(so_tien_no,0)-coalesce(so_tien_co,0) else 0 end)::text cost
            from public.tblgiaodich_taikhoan t,scope s where t.mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1
              and left(sohieutk,3) in ('511','632') and coalesce(left(sohieutk_doiung,3),'')<>'911'
            group by date_trunc('month',ngay_ct)
        $view$;
        sort_sql := 'month';
    when 'INCOME' then
        source_sql := $view$
            select left(sohieutk,3) account, sum(coalesce(so_tien_no,0))::text debit, sum(coalesce(so_tien_co,0))::text credit
            from public.tblgiaodich_taikhoan t,scope s
            where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
              and left(sohieutk,3) in ('511','515','521','632','635','641','642','711','811','821')
              and coalesce(left(sohieutk_doiung,3),'')<>'911'
            group by left(sohieutk,3)
        $view$;
        sort_sql := 'account';
    when 'CASHFLOW' then
        source_sql := $view$
            select left(sohieutk_doiung,3) opposite, sum(coalesce(so_tien_no,0))::text debit, sum(coalesce(so_tien_co,0))::text credit
            from public.tblgiaodich_taikhoan t,scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
              and left(sohieutk,3) in ('111','112') and coalesce(left(sohieutk_doiung,3),'') not in ('111','112')
            group by left(sohieutk_doiung,3)
        $view$;
        sort_sql := 'opposite';
    when 'OPENINGCHECK' then
        source_sql := $view$
            with accounts as (
              select sohieutk code,nullif(btrim(sohieutk_cha),'') parent,ten_tk name,
                coalesce(du_no_dau_ky,0)-coalesce(du_co_dau_ky,0) opening
              from public.tbldmtaikhoan t,scope s where t.mst=s.mst
            ), children as (select parent,sum(opening) amount from accounts where parent is not null group by parent),
            lines as (select a.code account,a.name,a.opening,c.amount as detail,a.opening-c.amount as difference
              from accounts a join children c on c.parent=a.code where a.opening<>c.amount
              union all select 'Σ','Tổng Nợ trừ Có các tài khoản chi tiết',sum(a.opening),0,sum(a.opening)
              from accounts a where not exists(select from children c where c.parent=a.code) having sum(a.opening)<>0
              union all select a.code,'Tài khoản thiếu tên',a.opening,null,null from accounts a where nullif(btrim(a.name),'') is null)
            select account,name,opening::text,detail::text,difference::text from lines
        $view$;
        sort_sql := 'account';
    when 'TRIAL' then
        source_sql := $view$
            with anchor as (
              select case when count(distinct ngay_nhap_so_du::date)=1 then min(ngay_nhap_so_du)::date end as opening_date
              from public.tblthongtindoanhnghiep o,scope s where o.mst=s.mst
            ), flows as (
              select sohieutk account,
                sum(coalesce(so_tien_no,0)-coalesce(so_tien_co,0)) filter (where ngay_ct>=a.opening_date and ngay_ct<s.start_date) prior,
                sum(so_tien_no) filter (where ngay_ct>=s.start_date) debit,
                sum(so_tien_co) filter (where ngay_ct>=s.start_date) credit
              from public.tblgiaodich_taikhoan t cross join scope s cross join anchor a
              where t.mst=s.mst and ngay_ct<s.end_date + 1 group by sohieutk
            ), catalogue as (
              select sohieutk account,sohieutk_cha parent,ten_tk name,du_no_dau_ky,du_co_dau_ky
              from public.tbldmtaikhoan t,scope s where t.mst=s.mst
            ), totals as (
              select coalesce(c.account,f.account) account,c.parent,c.name,
                case when a.opening_date<=s.start_date and c.account is not null and (c.du_no_dau_ky is not null or c.du_co_dau_ky is not null)
                  then coalesce(c.du_no_dau_ky,0)-coalesce(c.du_co_dau_ky,0)+coalesce(f.prior,0) end opening,
                coalesce(f.debit,0) debit,coalesce(f.credit,0) credit
              from catalogue c full join flows f using(account) cross join scope s cross join anchor a
            )
            select account,parent,name,opening::text,debit::text,credit::text,(opening+debit-credit)::text closing from totals,scope s
              where s.ref='' or account=s.ref
        $view$;
        sort_sql := 'account';
    when 'DEBTS' then
        source_sql := $view$
            select d.account, d.object, d.debit::text debit, d.credit::text credit,
              (coalesce(d.debit,0)-coalesce(d.credit,0))::text difference,
              d.partner_code, d.partner_name, d.partner_tax_code, d.resolved
            from scope s cross join lateral portal_v2.partner_debt_rows(s.mst,s.start_date,s.end_date) d
        $view$;
        sort_sql := 'account,object';
    when 'INBOX' then
        source_sql := $view$
            select case when i.seller=s.mst then 'Bán ra' else 'Mua vào' end kind, invoice_date::text date,number code,series,partner,
              seller,buyer,form,currency,net::text,tax::text,gross::text,imported_at::date::text imported,lines::text invoice_lines,
              case when net is null or tax is null then 'Thiếu tiền hàng hoặc tiền thuế'
                   when net+tax<>gross then 'Chênh lệch tiền hàng + thuế so với tổng'
                   when jsonb_array_length(lines)=0 then 'Thiếu chi tiết hàng hóa'
                   else 'Khớp tổng tiền' end check_result
            from portal_v2.invoice_inbox i,scope s where i.mst=s.mst and invoice_date >= s.start_date and invoice_date < s.end_date + 1
        $view$;
        sort_sql := 'date desc,series,code';
    when 'UNLISTED' then
        source_sql := $view$
            select case when i.seller=s.mst then 'Bán ra' else 'Mua vào' end kind, invoice_date::text date,number code,series,partner,
              seller,buyer,form,currency,net::text,tax::text,gross::text,imported_at::date::text imported,lines::text invoice_lines,
              case when net is null or tax is null then 'Thiếu tiền hàng hoặc tiền thuế'
                   when net+tax<>gross then 'Chênh lệch tiền hàng + thuế so với tổng'
                   when jsonb_array_length(lines)=0 then 'Thiếu chi tiết hàng hóa'
                   else 'Khớp tổng tiền' end check_result
            from portal_v2.invoice_inbox i,scope s where i.mst=s.mst and invoice_date >= s.start_date and invoice_date < s.end_date + 1
            and not exists (
              select 1 from public.tblchungtu_dtl_hoadon p
               where i.seller<>s.mst and p.mst=s.mst and p.mst_nguoi_muaban=i.seller
                 and p.mau_hoadon=i.form and p.kyhieu_hoadon=i.series and p.so_hoadon=i.number
              union all
              select 1 from public.tblchungtu_dtl_hoadon_banra p
               where i.seller=s.mst and p.mst=s.mst and coalesce(p.mst_nguoi_muaban,'')=i.buyer
                 and p.mau_hoadon=i.form and p.kyhieu_hoadon=i.series and p.so_hoadon=i.number
            )
        $view$;
        sort_sql := 'date desc,series,code';
    when 'INVENTORY' then
        source_sql := $view$
            select r.code,r.name,r.warehouse,r.opening_qty::text opening_qty,r.incoming::text incoming,
              r.outgoing::text outgoing,r.closing_qty::text closing_qty,r.on_hand::text on_hand,
              r.opening_amount::text opening_amount,r.incoming_amount::text incoming_amount,
              r.outgoing_amount::text outgoing_amount,r.closing_amount::text closing_amount,
              r.unit_cost::text unit_cost,r.cost_status,r.provisional
              from scope s cross join lateral portal_v2.inventory_rows_v2(s.mst,s.start_date,s.end_date) r
              where portal_v2.warehouse_readable(s.mst,s.uid,r.warehouse)
        $view$;
        sort_sql := 'code,warehouse';
    when 'ASSETMOVES' then
        source_sql := $view$
            select ngay_ct::date::text date,'Tăng tài sản' kind,ma_taisan code,ten_taisan name,soluong::text quantity,thanh_tien::text amount,hdr_id::text document_id
            from public.tblchungtu_dtl_tangtaisan t,scope s where t.mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1
            union all
            select ngay_ct::date::text,'Giảm tài sản',ma_taisan,ten_taisan,soluong::text,thanh_tien::text,hdr_id::text
            from public.tblchungtu_dtl_giamtaisan t,scope s where t.mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1
        $view$;
        sort_sql := 'date desc,code';
    when 'ALLOCATIONS' then
        source_sql := $view$
            select ngay_ct::date::text date,ma_taisan code,ten_taisan name,sohieutk account,taikhoan_phanbo opposite,
              nguyengia::text cost,haomon_luyke::text accumulated,giatri_conlai::text residual,muctrich::text amount,hdr_id::text document_id
            from public.tblchungtu_dtl_khaohao t,scope s where t.mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1
        $view$;
        sort_sql := 'date desc,code';
    when 'BANKS' then
        source_sql := $view$
            select ten_nh name, so_tk_nh code from public.tbldm_taikhoan_nganhang_donvi_sudung b, scope s where b.mst=s.mst
        $view$;
        sort_sql := 'code';
    when 'CONTACTS' then
        source_sql := $view$
            select ma_nguoi_gd code, ten_nguoi_gd name, mst_kh partner from public.tbldmnguoi_giaodich g, scope s where g.mst=s.mst
        $view$;
        sort_sql := 'name,code';
    when 'PAYMENT_METHODS' then
        source_sql := $view$
            select ma_httt code, trim(ten_httt) name, stt from public.tbldmhinhthuctt
        $view$;
        sort_sql := 'stt,code';
    when 'CURRENCIES' then
        source_sql := $view$
            select ma_ngoaite code, ten_ngoaite name from public.tbldmngoaite c, scope s where c.mst=s.mst
        $view$;
        sort_sql := 'code';
    else raise exception 'Unknown portal view' using errcode='P0002';
    end case;
    open p_result for execute format($page$
        with scope(mst,start_date,end_date,ref,status,role,uid) as (values ($1,$2,$3,$4,$8,$9,$10)),
        records as (%s),
        filtered as (select r.* from records r where strpos(lower(r::text),lower($5)) > 0),
        batch as (select * from filtered f order by %s, f::text limit $6 offset $7)
        select (select count(*) from filtered) as total, b.*
        from (values(1)) as single(n) left join batch b on true
        order by %s, b::text
    $page$, source_sql, sort_sql, sort_sql)
    using p->>'mst', (p->>'from')::date, (p->>'to')::date, p->>'ref', p->>'search',
          (p->>'size')::integer, (p->>'offset')::bigint, coalesce(p->>'status',''), coalesce(p->>'role',''), p->>'uid';
end $proc$;

-- portal_v2.catalog_export_v1: from portal-catalog-v1.sql
create or replace procedure portal_v2.catalog_export_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    
begin
    case p->>'catalog'
    when 'accounts' then open p_result for select sohieutk,ten_tk,ten_tk_ta,du_no_dau_ky,du_co_dau_ky
        from public.tbldmtaikhoan where mst=book order by sohieutk;
    when 'account-details' then open p_result for select sohieutk,ma_chitiet,ten_chitiet,du_no_dau_ky,du_co_dau_ky
        from public.tbldmtaikhoan_chitiet where mst=book order by sohieutk,ma_chitiet;
    -- The three partner files read the common catalogue (FEAT-PARTNER-MERGE-01).
    when 'customers' then open p_result for select id,mst_kh_ncc,ten_congty,dia_chi,tinh,dien_thoai,ten_giamdoc,tai_khoan,ngan_hang
        from public.tblkhachhang_nhacungcap where mst=book and gop_vao is null and khach_hang order by id;
    when 'suppliers' then open p_result for select id,mst_kh_ncc,ten_congty,dia_chi,tinh,dien_thoai,ten_giamdoc,tai_khoan,ngan_hang
        from public.tblkhachhang_nhacungcap where mst=book and gop_vao is null and nha_cungcap order by id;
    when 'partners' then open p_result for select id,mst_kh_ncc,ten_congty,dia_chi,tinh,dien_thoai,ten_giamdoc,tai_khoan,ngan_hang,
            case when khach_hang and nha_cungcap then 'Khách hàng / Nhà cung cấp'
                 when nha_cungcap then 'Nhà cung cấp' else 'Khách hàng' end as vai_tro
        from public.tblkhachhang_nhacungcap where mst=book and gop_vao is null order by id;
    when 'warehouses' then open p_result for select sohieutk,ma_kho,ten_kho
        from public.tbldmkhohang where mst=book and portal_v2.warehouse_readable(book,who,ma_kho) order by sohieutk,ma_kho;
    when 'materials' then open p_result for select sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky
        from public.tbldmvattu_hanghoa where mst=book and portal_v2.warehouse_readable(book,who,ma_kho) order by sohieutk,ma_kho,ma_nhom,ma_vattu;
    when 'assets' then open p_result for select sohieutk,ma_kho,ma_nhom,ma_taisan,ten_taisan,dvt,to_char(ngaylap_the,'YYYY-MM-DD') as ngaylap_the,nguyengia,haomon_luyke,so_nam_phanbo,taikhoan_phanbo
        from public.tbldmtaisan where mst=book order by sohieutk,ma_kho,ma_nhom,ma_taisan;
    else raise exception 'Unknown catalog';
    end case;
end $$;

-- portal_v2.opening_rows_v1: from portal-ba1712-c2-v1.sql
CREATE OR REPLACE PROCEDURE portal_v2.opening_rows_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := (p->>'year')::integer;
BEGIN
    CASE p->>'tab'
    WHEN 'chart' THEN OPEN p_result FOR
        SELECT a.sohieutk AS account, a.ten_tk AS name, nullif(btrim(a.sohieutk_cha),'') AS parent,
               coalesce(a.du_no_dau_ky,0) AS debit, coalesce(a.du_co_dau_ky,0) AS credit,
               NOT EXISTS(SELECT FROM public.tbldmtaikhoan c WHERE c.mst=a.mst AND nullif(btrim(c.sohieutk_cha),'')=a.sohieutk) AS leaf,
               coalesce(a.chitiet_doituong,0)=1 OR coalesce(a.co_chitiet,0)=1 AS detail, coalesce(a.tk_vattu_hanghoa,0)=1 AS stock
        FROM public.tbldmtaikhoan a WHERE a.mst = book ORDER BY a.sohieutk;
    WHEN 'accounts' THEN OPEN p_result FOR
        SELECT a.sohieutk AS account, a.ten_tk AS name, coalesce(a.du_no_dau_ky,0) AS debit, coalesce(a.du_co_dau_ky,0) AS credit
        FROM public.tbldmtaikhoan a WHERE a.mst = book
          AND NOT EXISTS(SELECT FROM public.tbldmtaikhoan c WHERE c.mst=a.mst AND nullif(btrim(c.sohieutk_cha),'')=a.sohieutk)
        ORDER BY a.sohieutk;
    WHEN 'details' THEN OPEN p_result FOR
        SELECT sohieutk AS account, ma_chitiet AS code, ten_chitiet AS name,
               coalesce(du_no_dau_ky,0) AS debit, coalesce(du_co_dau_ky,0) AS credit
        FROM public.tbldmtaikhoan_chitiet WHERE mst = book ORDER BY sohieutk, ma_chitiet LIMIT 5000;
    WHEN 'stock' THEN OPEN p_result FOR
        -- F-07 / QA-08: Unified stock opening source from portal_v2.item_opening + portal_v2.item (with itemId!)
        SELECT i.id::text AS "itemId", i.code AS code, i.name AS name, o.warehouse AS warehouse, o.account AS account,
               i.uom AS unit, o.qty AS quantity, o.amount AS amount, o.confirmed AS confirmed, o.version AS version
        FROM portal_v2.item_opening o
        JOIN portal_v2.item i ON i.mst = o.mst AND i.id = o.item_id
        WHERE o.mst = book AND o.year = fy AND portal_v2.warehouse_readable(book, who, o.warehouse)
        ORDER BY o.warehouse COLLATE "C", i.code COLLATE "C", o.account
        LIMIT 5000;
    WHEN 'assets' THEN OPEN p_result FOR
        SELECT ma_taisan AS code, ten_taisan AS name, sohieutk AS account,
               coalesce(nguyengia,0) AS cost, coalesce(haomon_luyke,0) AS depreciation
        FROM public.tbldmtaisan WHERE mst = book ORDER BY ma_taisan LIMIT 5000;
    WHEN 'totals' THEN OPEN p_result FOR
        SELECT coalesce(sum(coalesce(du_no_dau_ky,0)),0) AS d, coalesce(sum(coalesce(du_co_dau_ky,0)),0) AS c
        FROM public.tbldmtaikhoan a WHERE a.mst = book
          AND NOT EXISTS(SELECT FROM public.tbldmtaikhoan x WHERE x.mst=a.mst AND nullif(btrim(x.sohieutk_cha),'')=a.sohieutk);
    WHEN 'partners' THEN OPEN p_result FOR
        SELECT d.sohieutk AS account, sum(coalesce(d.du_no_dau_ky,0)) AS dd, sum(coalesce(d.du_co_dau_ky,0)) AS dc,
               coalesce(max(a.du_no_dau_ky),0) AS ad, coalesce(max(a.du_co_dau_ky),0) AS ac
        FROM public.tbldmtaikhoan_chitiet d LEFT JOIN public.tbldmtaikhoan a ON a.mst=d.mst AND a.sohieutk=d.sohieutk
        WHERE d.mst = book GROUP BY d.sohieutk
        HAVING sum(coalesce(d.du_no_dau_ky,0)) <> coalesce(max(a.du_no_dau_ky),0)
            OR sum(coalesce(d.du_co_dau_ky,0)) <> coalesce(max(a.du_co_dau_ky),0)
        ORDER BY 1;
    WHEN 'inventory' THEN OPEN p_result FOR
        -- F-07: Reconcile opening inventory totals per account directly from portal_v2.item_opening
        SELECT o.account AS account, sum(coalesce(o.amount, 0)) AS stock,
               coalesce(max(a.du_no_dau_ky),0) - coalesce(max(a.du_co_dau_ky),0) AS book
        FROM portal_v2.item_opening o
        LEFT JOIN public.tbldmtaikhoan a ON a.mst = o.mst AND a.sohieutk = o.account
        WHERE o.mst = book AND o.year = fy AND o.confirmed
        GROUP BY o.account
        HAVING sum(coalesce(o.amount, 0)) <> coalesce(max(a.du_no_dau_ky),0) - coalesce(max(a.du_co_dau_ky),0)
        ORDER BY 1;
    WHEN 'equipment' THEN OPEN p_result FOR
        SELECT t.sohieutk AS account, sum(coalesce(t.nguyengia,0)) AS cost, coalesce(max(a.du_no_dau_ky),0) AS book
        FROM public.tbldmtaisan t LEFT JOIN public.tbldmtaikhoan a ON a.mst=t.mst AND a.sohieutk=t.sohieutk
        WHERE t.mst = book GROUP BY t.sohieutk HAVING sum(coalesce(t.nguyengia,0)) <> coalesce(max(a.du_no_dau_ky),0) ORDER BY 1;
    WHEN 'wear' THEN OPEN p_result FOR
        SELECT (SELECT coalesce(sum(coalesce(haomon_luyke,0)),0) FROM public.tbldmtaisan WHERE mst = book) AS assets,
               (SELECT coalesce(sum(coalesce(du_co_dau_ky,0)-coalesce(du_no_dau_ky,0)),0) FROM public.tbldmtaikhoan a
                WHERE a.mst = book AND a.sohieutk LIKE '214%'
                  AND NOT EXISTS(SELECT FROM public.tbldmtaikhoan x WHERE x.mst=a.mst AND nullif(btrim(x.sohieutk_cha),'')=a.sohieutk)) AS book;
    WHEN 'log' THEN OPEN p_result FOR
        SELECT g.action, g.reason, g.at, g.year, coalesce(nullif(u.fullname,''), u.email, u.username, g.actor) AS actor
        FROM portal_v2.opening_log g LEFT JOIN public.k_users u ON u.u_id = g.actor
        WHERE g.mst = book AND (g.year IS NULL OR g.year = fy)
        ORDER BY g.at DESC LIMIT 20;
    ELSE RAISE EXCEPTION 'Unsupported opening tab';
    END CASE;
END $$;

-- portal_v2.item_search_v1: from portal-ba1712-c2-v1.sql
CREATE OR REPLACE PROCEDURE portal_v2.item_search_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_wh text := nullif(btrim(p->>'warehouse'), '');
    v_date date := coalesce(portal_v2.voucher_day(p->>'date'), current_date);
    v_year integer := coalesce(nullif(p->>'year', '')::integer, extract(year FROM v_date)::integer);
    v_q text := lower(btrim(coalesce(p->>'q', '')));
    v_page integer := greatest(1, coalesce((p->>'page')::integer, 1));
    v_size integer := greatest(1, least(100, coalesce((p->>'size')::integer, 30)));
    v_offset integer := (v_page - 1) * v_size;
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Thiếu ngữ cảnh đơn vị hoặc người dùng.');
    END IF;

    OPEN p_result FOR
    WITH filtered AS (
        SELECT i.id, i.code, i.name, i.group_id, i.uom, i.version, i.active,
               (SELECT g.code FROM portal_v2.item_group g WHERE g.id = i.group_id) AS group_code,
               coalesce((SELECT jsonb_agg(a.account ORDER BY a.account)
                         FROM portal_v2.item_account a WHERE a.mst = i.mst AND a.item_id = i.id), '[]'::jsonb) AS accounts,
               CASE WHEN v_wh IS NULL THEN
                   coalesce((SELECT sum(o.qty) FROM portal_v2.item_opening o
                             WHERE o.mst = i.mst AND o.year = v_year AND portal_v2.warehouse_readable(v_mst, v_uid, o.warehouse) AND o.item_id = i.id), 0)
               ELSE
                   coalesce((SELECT sum(o.qty) FROM portal_v2.item_opening o
                             WHERE o.mst = i.mst AND o.year = v_year AND portal_v2.warehouse_readable(v_mst, v_uid, o.warehouse) AND o.warehouse = v_wh AND o.item_id = i.id), 0)
               END AS opening_qty,
               CASE WHEN v_wh IS NULL THEN
                   EXISTS (SELECT 1 FROM portal_v2.item_opening o
                           WHERE o.mst = i.mst AND o.year = v_year AND portal_v2.warehouse_readable(v_mst, v_uid, o.warehouse) AND o.item_id = i.id AND o.confirmed)
               ELSE
                   EXISTS (SELECT 1 FROM portal_v2.item_opening o
                           WHERE o.mst = i.mst AND o.year = v_year AND portal_v2.warehouse_readable(v_mst, v_uid, o.warehouse) AND o.warehouse = v_wh AND o.item_id = i.id AND o.confirmed)
               END AS opening_known,
               coalesce((SELECT sum(n.soluong) FROM public.tblchungtu_dtl_nhapvattu n
                         WHERE n.mst = i.mst AND n.ma_vattu = i.code AND portal_v2.warehouse_readable(v_mst, v_uid, n.tk_no_ma_kho)
                           AND (v_wh IS NULL OR n.tk_no_ma_kho = v_wh)
                           AND n.ngay_ct >= make_date(v_year, 1, 1) AND n.ngay_ct <= v_date), 0)
               - coalesce((SELECT sum(x.soluong) FROM public.tblchungtu_dtl_xuatvattu x
                           WHERE x.mst = i.mst AND x.ma_vattu = i.code AND portal_v2.warehouse_readable(v_mst, v_uid, x.tk_co_ma_kho)
                             AND (v_wh IS NULL OR x.tk_co_ma_kho = v_wh)
                             AND x.ngay_ct >= make_date(v_year, 1, 1) AND x.ngay_ct <= v_date), 0) AS net_move
        FROM portal_v2.item i
        WHERE i.mst = v_mst AND i.active
          AND (v_q = '' OR strpos(lower(i.code), v_q) > 0 OR strpos(lower(i.name), v_q) > 0)
    ), paged AS (
        SELECT f.*, count(*) OVER() AS total_count
        FROM filtered f
        ORDER BY f.code COLLATE "C", f.id
        LIMIT v_size OFFSET v_offset
    )
    SELECT id::text AS id, code, name, group_id::text AS "groupId", group_code AS "groupCode",
           group_code AS category, uom, accounts,
           trim_scale(opening_qty + net_move)::text AS available,
           opening_known AS "openingKnown", version, total_count AS total
    FROM paged;
END $$;

-- purchase.workspace: from portal-voucher-numbering-v1.sql
CREATE OR REPLACE FUNCTION purchase.workspace(actor text, unit_id text, period_start date) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
DECLARE result jsonb;
BEGIN
    IF NOT EXISTS (SELECT FROM purchase.member JOIN purchase.period USING(mst)
                   WHERE uid=actor AND mst=unit_id AND month=period_start) THEN
        RAISE EXCEPTION 'Bạn chưa được giao đơn vị hoặc kỳ này.' USING ERRCODE='42501';
    END IF;
    WITH docs AS (
        SELECT r.id, coalesce(r.voucher_number,h.kyhieu_ct,'PN-'||r.number) AS code,
               r.number,r.status,r.version,r.owner_uid=actor AS mine,
               CASE WHEN r.body->>'supplier' IS NULL THEN r.body ELSE jsonb_set(r.body,'{supplier}',to_jsonb(coalesce(
                   portal_v2.partner_resolve(unit_id,'customer',r.body->>'supplier'),r.body->>'supplier'))) END AS body,
               r.history,r.header_id,
               coalesce(r.voucher_number,h.kyhieu_ct,CASE WHEN r.status='POSTED' THEN 'PN-'||r.number END) AS voucher_number,
               coalesce(r.stt_gs,h.stt_gs) AS stt_gs
        FROM purchase.receipt r LEFT JOIN public.tblchungtu_hdr h ON h.mst=r.mst AND h.id=r.header_id
        WHERE r.mst=unit_id AND r.month=period_start
    ), partners AS (
        SELECT id, ten_congty AS name FROM public.tblkhachhang_nhacungcap
          WHERE mst=unit_id AND gop_vao IS NULL AND nha_cungcap AND trang_thai=1 ORDER BY ten_congty
    ), items AS (
        SELECT sku, name, warehouse, item_group AS "group", account, unit
          FROM portal_v2.stock_item_list(unit_id, extract(year FROM period_start)::int)
          -- An item with no warehouse stays selectable; a row of a warehouse the user cannot read does not show.
          WHERE coalesce(warehouse, '') = '' OR portal_v2.warehouse_readable(unit_id, actor, warehouse)
          ORDER BY sku,warehouse
    ), entries AS (
        SELECT d.id, d.code, t.dong_ct AS line, t.tk_no AS debit, t.tk_co AS credit,
               coalesce(portal_v2.partner_resolve(unit_id,'customer',t.doituong_co),t.doituong_co) AS supplier,
               t.so_tien AS amount FROM docs d
          JOIN public.tblchungtu_dtl_hachtoan t ON t.hdr_id=d.header_id AND t.mst=unit_id
          ORDER BY d.number DESC,t.dong_ct
    ), stock AS (
        SELECT d.id, d.code, s.ma_vattu AS sku, s.ten_vattu AS name, s.tk_no_ma_kho AS warehouse,
               s.soluong AS qty,s.dvt AS unit,s.thanh_tien AS amount FROM docs d
          JOIN public.tblchungtu_dtl_nhapvattu s ON s.hdr_id=d.header_id AND s.mst=unit_id
            AND portal_v2.warehouse_readable(unit_id, actor, s.tk_no_ma_kho)
          ORDER BY d.number DESC,s.dong_hachtoan
    )
    SELECT jsonb_build_object('docs',coalesce((SELECT jsonb_agg(to_jsonb(d) ORDER BY number DESC) FROM docs d),'[]'),
        'partners',coalesce((SELECT jsonb_agg(to_jsonb(p)) FROM partners p),'[]'),
        'items',coalesce((SELECT jsonb_agg(to_jsonb(i)) FROM items i),'[]'),
        'entries',coalesce((SELECT jsonb_agg(to_jsonb(e)) FROM entries e),'[]'),
        'stock',coalesce((SELECT jsonb_agg(to_jsonb(s)) FROM stock s),'[]')) INTO result;
    RETURN result;
END $$;

-- portal_v2.opening_rollup_v1: from portal-opening-v1.sql
create or replace procedure portal_v2.opening_rollup_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := (p->>'year')::integer;
    
begin
    perform pg_advisory_xact_lock(hashtext('opening:'||book));
    -- After an accounts save the parents were already checked against their state before it (opening_save_v1).
    if coalesce(p->>'tab','') <> 'accounts' then
        perform portal_v2.assert_opening_parents(book, portal_v2.opening_parent_holders(book));
    end if;
    with recursive acc as (
              select sohieutk as code,nullif(btrim(sohieutk_cha),'') as parent,coalesce(du_no_dau_ky,0) as d,coalesce(du_co_dau_ky,0) as c
              from public.tbldmtaikhoan where mst=book
            ), leaf as (select * from acc a where not exists(select from acc b where b.parent=a.code)),
            up(code,anc,d,c,depth) as (
              select code,parent,d,c,1 from leaf where parent is not null
              union all select u.code,a.parent,u.d,u.c,u.depth+1 from up u join acc a on a.code=u.anc where a.parent is not null and u.depth<20
            ), sums as (select anc,sum(d) as d,sum(c) as c from up group by anc)
            update public.tbldmtaikhoan t set du_no_dau_ky=coalesce(s.d,0),du_co_dau_ky=coalesce(s.c,0)
            from acc a left join sums s on s.anc=a.code
            where t.mst=book and t.sohieutk=a.code and exists(select from acc b where b.parent=a.code)
              and (coalesce(t.du_no_dau_ky,0)<>coalesce(s.d,0) or coalesce(t.du_co_dau_ky,0)<>coalesce(s.c,0));
    open p_result for select true as ok;
end $$;

-- A new function is executable by PUBLIC until revoked. grants.sql does the same and grants the application role;
-- this keeps the file safe when it is run on its own.
REVOKE ALL ON FUNCTION portal_v2.cost_pending_before(text,integer,date,date,text[],text[],jsonb),
    portal_v2.settle_cost_dirty(text,integer,date,text[],text[],jsonb,jsonb,text,uuid),
    portal_v2.period_write_lock(text,date[]),
    portal_v2.period_close_lock(text,date),
    portal_v2.warehouse_readable(text,text,text),
    portal_v2.opening_parent_totals(text),
    portal_v2.opening_parent_holders(text),
    portal_v2.assert_opening_parents(text,text[]) FROM PUBLIC;
