-- FEAT-BA-1712 / TASK-C4-BE: Voucher Renumbering (#5, P05, DS01–DS07, F-03, R3-05/R3-06).
-- Idempotent migration; apply after portal-ba1712-c3-v1, then grants.sql.
BEGIN;

-- F-03: Convert PK (mst, year, voucher_number) of portal_v2.voucher_number_registry to DEFERRABLE INITIALLY IMMEDIATE.
-- Verify no incompatible FK references this PK before converting.
DO $$
DECLARE
    v_pk text;
    v_def boolean;
    v_fk_count integer;
BEGIN
    SELECT count(*) INTO v_fk_count
    FROM pg_constraint
    WHERE confrelid = 'portal_v2.voucher_number_registry'::regclass AND contype = 'f';
    IF v_fk_count > 0 THEN
        RAISE EXCEPTION 'Không thể chuyển PK voucher_number_registry sang DEFERRABLE khi còn % khóa ngoại tham chiếu.', v_fk_count;
    END IF;

    SELECT conname, condeferrable INTO v_pk, v_def
    FROM pg_constraint
    WHERE conrelid = 'portal_v2.voucher_number_registry'::regclass AND contype = 'p';
    IF v_pk IS NOT NULL AND NOT v_def THEN
        EXECUTE format('ALTER TABLE portal_v2.voucher_number_registry DROP CONSTRAINT %I', v_pk);
        ALTER TABLE portal_v2.voucher_number_registry
            ADD CONSTRAINT voucher_number_registry_pkey PRIMARY KEY (mst, year, voucher_number)
            DEFERRABLE INITIALLY IMMEDIATE;
    END IF;
END $$;

-- Allow op='renumber' in portal_v2.voucher_history so renumber runs are explicitly traceable alongside update/delete.
DO $$
DECLARE
    v_def text;
BEGIN
    SELECT pg_get_constraintdef(oid) INTO v_def
    FROM pg_constraint
    WHERE conrelid = 'portal_v2.voucher_history'::regclass AND conname = 'voucher_history_op_check';
    IF v_def IS NOT NULL AND position('renumber' IN v_def) = 0 THEN
        ALTER TABLE portal_v2.voucher_history DROP CONSTRAINT voucher_history_op_check;
        ALTER TABLE portal_v2.voucher_history
            ADD CONSTRAINT voucher_history_op_check CHECK (op IN ('update', 'delete', 'renumber'));
    END IF;
END $$;

CREATE TABLE IF NOT EXISTS portal_v2.renumber_run (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    mst text NOT NULL,
    year integer NOT NULL CHECK (year BETWEEN 1900 AND 2200),
    from_month integer NOT NULL CHECK (from_month BETWEEN 1 AND 12),
    to_month integer NOT NULL CHECK (to_month BETWEEN from_month AND 12),
    mode text NOT NULL CHECK (mode IN ('number', 'book', 'both')),
    codes text[] NOT NULL DEFAULT '{}',
    reason text NOT NULL CHECK (length(btrim(reason)) BETWEEN 1 AND 500),
    state text NOT NULL CHECK (state IN ('preview', 'pending', 'approved', 'rejected', 'applied', 'stale')),
    version integer NOT NULL DEFAULT 1 CHECK (version >= 1),
    source_version text NOT NULL,
    content_hash text NOT NULL,
    expires_at timestamptz NOT NULL,
    created_by text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    submitted_at timestamptz,
    submit_request_id uuid,
    decided_by text,
    decided_at timestamptz,
    decision text CHECK (decision IS NULL OR decision IN ('approve', 'reject')),
    decision_note text,
    decision_request_id uuid,
    applied_by text,
    applied_at timestamptz,
    apply_request_id uuid,
    restore_of_run_id uuid REFERENCES portal_v2.renumber_run (id),
    summary jsonb NOT NULL DEFAULT '{}'::jsonb,
    blockers jsonb NOT NULL DEFAULT '[]'::jsonb,
    history jsonb NOT NULL DEFAULT '[]'::jsonb,
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS renumber_run_unit_year ON portal_v2.renumber_run (mst, year, created_at DESC);
CREATE UNIQUE INDEX IF NOT EXISTS renumber_submit_req_uq ON portal_v2.renumber_run (mst, submit_request_id) WHERE submit_request_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS renumber_decide_req_uq ON portal_v2.renumber_run (mst, decision_request_id) WHERE decision_request_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS renumber_apply_req_uq ON portal_v2.renumber_run (mst, apply_request_id) WHERE apply_request_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS portal_v2.renumber_line (
    id bigserial PRIMARY KEY,
    run_id uuid NOT NULL REFERENCES portal_v2.renumber_run (id) ON DELETE CASCADE,
    mst text NOT NULL,
    year integer NOT NULL,
    header_id text,
    source_type text,
    source_id text,
    kind_code text NOT NULL,
    voucher_date date NOT NULL,
    orig_stt integer,
    old_number text,
    new_number text,
    old_stt integer,
    new_stt integer,
    action text NOT NULL CHECK (action IN ('change', 'skip', 'block')),
    skip_reason text
);
CREATE INDEX IF NOT EXISTS renumber_line_run ON portal_v2.renumber_line (run_id, id);

-- F-03: Internal transaction-bound authorization table for renumber_apply_v1.
-- Application role has NO INSERT/UPDATE/DELETE privilege on this table; client SET LOCAL is NEVER used!
CREATE TABLE IF NOT EXISTS portal_v2.renumber_active_tx (
    txid xid8 PRIMARY KEY,
    run_id uuid NOT NULL REFERENCES portal_v2.renumber_run (id),
    mst text NOT NULL,
    year integer NOT NULL,
    actor text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- Deterministic source fingerprint across all 5 tables + period locks for (mst, year).
CREATE OR REPLACE FUNCTION portal_v2.renumber_source_version(p_mst text, p_year integer) RETURNS text
LANGUAGE sql STABLE AS $$
    SELECT md5(concat_ws('|',
        coalesce((SELECT string_agg(concat_ws(':', id, kyhieu_ct, stt_gs, loai_chungtu, ngay_ct::date), ';' ORDER BY id)
                  FROM public.tblchungtu_hdr WHERE mst = p_mst AND extract(year FROM ngay_ct)::integer = p_year), ''),
        coalesce((SELECT string_agg(concat_ws(':', id, state, voucher_number, stt_gs, header_id, version, signing_required, signed_by), ';' ORDER BY id)
                  FROM portal_v2.voucher_review WHERE mst = p_mst AND extract(year FROM day)::integer = p_year), ''),
        coalesce((SELECT string_agg(concat_ws(':', id, status, voucher_number, stt_gs, header_id, version), ';' ORDER BY id)
                  FROM purchase.receipt WHERE mst = p_mst AND extract(year FROM month)::integer = p_year), ''),
        coalesce((SELECT string_agg(concat_ws(':', source_type, source_id, kind_code, voucher_number), ';' ORDER BY source_type, source_id)
                  FROM portal_v2.voucher_number_registry WHERE mst = p_mst AND year = p_year), ''),
        coalesce((SELECT string_agg(month::text, ';' ORDER BY month)
                  FROM portal_v2.period_lock WHERE mst = p_mst AND extract(year FROM month)::integer = p_year), ''),
        coalesce((SELECT string_agg(month::text || ':' || is_open::text, ';' ORDER BY month)
                  FROM purchase.period WHERE mst = p_mst AND extract(year FROM month)::integer = p_year), '')
    ));
$$;

-- Normalize voucher code family: TS+ -> TT, TS- -> GT; keep PN shared and UNC separate (DS02).
CREATE OR REPLACE FUNCTION portal_v2.renumber_norm_code(p_code text) RETURNS text
LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE upper(btrim(coalesce(p_code, '')))
        WHEN 'TS+' THEN 'TT'
        WHEN 'TS-' THEN 'GT'
        ELSE upper(btrim(coalesce(p_code, '')))
    END;
$$;

-- Helper: extract numeric suffix of a voucher number like PC26-12 -> 12.
CREATE OR REPLACE FUNCTION portal_v2.renumber_suffix(p_number text, p_prefix text) RETURNS integer
LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE
        WHEN p_number IS NOT NULL AND left(p_number, length(p_prefix)) = p_prefix
             AND substr(p_number, length(p_prefix) + 1) ~ '^[0-9]{1,9}$'
        THEN substr(p_number, length(p_prefix) + 1)::integer
        ELSE NULL
    END;
$$;

-- F-03: Keep all 3 guards active! Verify every changed row strictly against portal_v2.renumber_active_tx
-- + approved non-expired renumber_run + exact OLD/NEW mapping in renumber_line. Zero SET LOCAL!
CREATE OR REPLACE FUNCTION portal_v2.guard_header_number() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_ok boolean := false;
BEGIN
    -- Identity and tenant are ALWAYS immutable (F-03)
    IF NEW.id IS DISTINCT FROM OLD.id OR NEW.mst IS DISTINCT FROM OLD.mst THEN
        PERFORM portal_v2.fail('TBLCK', 'number_locked', 'Không được thay đổi mã đầu phiếu hoặc MST đã ghi sổ.');
    END IF;

    IF (nullif(btrim(OLD.kyhieu_ct), '') IS NOT NULL AND NEW.kyhieu_ct IS DISTINCT FROM OLD.kyhieu_ct)
       OR (OLD.stt_gs IS NOT NULL AND NEW.stt_gs IS DISTINCT FROM OLD.stt_gs) THEN
        SELECT EXISTS (
            SELECT 1
            FROM portal_v2.renumber_active_tx tx
            JOIN portal_v2.renumber_run r ON r.id = tx.run_id
            JOIN portal_v2.renumber_line l ON l.run_id = r.id
            WHERE tx.txid = pg_current_xact_id()
              AND r.state = 'approved'
              AND r.expires_at > now()
              AND r.mst = OLD.mst
              AND l.mst = OLD.mst
              AND l.header_id = OLD.id
              AND l.action = 'change'
              AND (NEW.kyhieu_ct IS NOT DISTINCT FROM OLD.kyhieu_ct
                   OR (OLD.kyhieu_ct IS NOT DISTINCT FROM l.old_number AND NEW.kyhieu_ct IS NOT DISTINCT FROM l.new_number))
              AND (NEW.stt_gs IS NOT DISTINCT FROM OLD.stt_gs
                   OR (OLD.stt_gs IS NOT DISTINCT FROM l.old_stt AND NEW.stt_gs IS NOT DISTINCT FROM l.new_stt))
        ) INTO v_ok;

        IF NOT v_ok THEN
            PERFORM portal_v2.fail('TBLCK', 'number_locked',
                'Không được đánh lại hoặc thay đổi số chứng từ, STT ghi sổ hoặc mã đầu phiếu đã ghi sổ.');
        END IF;
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION portal_v2.guard_document_number() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_ok boolean := false;
    v_source_type text := CASE WHEN TG_TABLE_NAME = 'voucher_review' THEN 'voucher_review' ELSE 'purchase_receipt' END;
BEGIN
    IF nullif(btrim(OLD.header_id), '') IS NOT NULL AND NEW.header_id IS DISTINCT FROM OLD.header_id THEN
        PERFORM portal_v2.fail('TBLCK', 'number_locked', 'Không được thay đổi mã đầu phiếu đã gắn.');
    END IF;

    IF (nullif(btrim(OLD.voucher_number), '') IS NOT NULL AND NEW.voucher_number IS DISTINCT FROM OLD.voucher_number)
       OR (OLD.stt_gs IS NOT NULL AND NEW.stt_gs IS DISTINCT FROM OLD.stt_gs) THEN
        SELECT EXISTS (
            SELECT 1
            FROM portal_v2.renumber_active_tx tx
            JOIN portal_v2.renumber_run r ON r.id = tx.run_id
            JOIN portal_v2.renumber_line l ON l.run_id = r.id
            WHERE tx.txid = pg_current_xact_id()
              AND r.state = 'approved'
              AND r.expires_at > now()
              AND r.mst = OLD.mst
              AND l.mst = OLD.mst
              AND l.source_type = v_source_type
              AND l.source_id = OLD.id::text
              AND l.action = 'change'
              AND (NEW.voucher_number IS NOT DISTINCT FROM OLD.voucher_number
                   OR (OLD.voucher_number IS NOT DISTINCT FROM l.old_number AND NEW.voucher_number IS NOT DISTINCT FROM l.new_number))
              AND (NEW.stt_gs IS NOT DISTINCT FROM OLD.stt_gs
                   OR (OLD.stt_gs IS NOT DISTINCT FROM l.old_stt AND NEW.stt_gs IS NOT DISTINCT FROM l.new_stt))
        ) INTO v_ok;

        IF NOT v_ok THEN
            PERFORM portal_v2.fail('TBLCK', 'number_locked',
                'Không được thay đổi số chứng từ, STT ghi sổ hoặc mã đầu phiếu đã cấp.');
        END IF;
    END IF;
    RETURN NEW;
END $$;

-- Re-verify triggers exist and remain enabled
DROP TRIGGER IF EXISTS period_number_guard ON public.tblchungtu_hdr;
CREATE TRIGGER period_number_guard BEFORE UPDATE ON public.tblchungtu_hdr
    FOR EACH ROW EXECUTE FUNCTION portal_v2.guard_header_number();

DROP TRIGGER IF EXISTS review_number_guard ON portal_v2.voucher_review;
CREATE TRIGGER review_number_guard BEFORE UPDATE ON portal_v2.voucher_review
    FOR EACH ROW EXECUTE FUNCTION portal_v2.guard_document_number();

DROP TRIGGER IF EXISTS receipt_number_guard ON purchase.receipt;
CREATE TRIGGER receipt_number_guard BEFORE UPDATE ON purchase.receipt
    FOR EACH ROW EXECUTE FUNCTION portal_v2.guard_document_number();

-- POST /api/portal/renumber/preview (15-minute expiry, DS01–DS07)
CREATE OR REPLACE PROCEDURE portal_v2.renumber_preview_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_year integer := (p->>'year')::integer;
    v_from integer := (p->>'fromMonth')::integer;
    v_to integer := (p->>'toMonth')::integer;
    v_mode text := lower(btrim(coalesce(p->>'mode', '')));
    v_reason text := btrim(coalesce(p->>'reason', ''));
    v_codes text[] := '{}';
    v_restore_id uuid := CASE WHEN nullif(btrim(coalesce(p->>'restoreOfRunId', '')), '') IS NOT NULL
                              THEN (p->>'restoreOfRunId')::uuid ELSE NULL END;
    v_source_ver text;
    v_blockers jsonb := '[]'::jsonb;
    v_m integer;
    v_month_date date;
    v_run_id uuid;
    v_expires timestamptz := now() + interval '15 minutes';
    v_code text;
    v_prefix text;
    v_start_num integer;
    v_ceiling_num integer;
    v_next_num integer;
    v_reserved integer[];
    v_start_stt integer;
    v_ceiling_stt integer;
    v_next_stt integer;
    v_reserved_stt integer[];
    v_rec record;
    v_lines_json jsonb;
    v_content_hash text;
    v_change_cnt integer := 0;
    v_skip_cnt integer := 0;
    v_yy text;
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Thiếu ngữ cảnh đơn vị hoặc người dùng.');
    END IF;
    -- Separate permission voucher.renumber required (default ungranted!)
    IF NOT EXISTS (SELECT 1 FROM portal_v2.unit_permission
                   WHERE mst = v_mst AND user_id = v_uid AND permission = 'voucher.renumber') THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Bạn không có quyền đánh số lại chứng từ.');
    END IF;
    IF v_year IS NULL OR v_year NOT BETWEEN 1900 AND 2200
       OR v_from IS NULL OR v_to IS NULL OR v_from < 1 OR v_to > 12 OR v_from > v_to THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Chọn năm và khoảng tháng mở liên tiếp hợp lệ.');
    END IF;
    IF v_mode NOT IN ('number', 'book', 'both') THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Chế độ đánh số phải là number, book hoặc both.');
    END IF;
    IF length(v_reason) NOT BETWEEN 1 AND 500 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Nhập lý do đánh số lại từ 1 đến 500 ký tự.');
    END IF;

    IF jsonb_typeof(p->'codes') = 'array' AND jsonb_array_length(p->'codes') > 0 THEN
        SELECT array_agg(DISTINCT portal_v2.renumber_norm_code(val) ORDER BY portal_v2.renumber_norm_code(val))
        INTO v_codes
        FROM jsonb_array_elements_text(p->'codes') val
        WHERE btrim(val) <> '';
    END IF;

    -- DS01: Book STT applies to ALL posted vouchers across all kinds, never one kind alone
    IF v_mode = 'book' AND array_length(v_codes, 1) > 0 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'STT ghi sổ áp dụng toàn dãy năm theo các tháng mở, không lọc riêng một loại chứng từ.');
    END IF;

    -- Check every month in [v_from, v_to] is open (DS03)
    FOR v_m IN v_from..v_to LOOP
        v_month_date := make_date(v_year, v_m, 1);
        IF EXISTS (SELECT 1 FROM portal_v2.period_lock WHERE mst = v_mst AND month = v_month_date)
           OR EXISTS (SELECT 1 FROM purchase.period WHERE mst = v_mst AND month = v_month_date AND NOT is_open) THEN
            PERFORM portal_v2.fail('V0409', 'period_locked', format('Tháng %s/%s đã khóa sổ, không thể đánh số lại.', v_m, v_year));
        END IF;
    END LOOP;

    v_yy := lpad((v_year % 100)::text, 2, '0');
    v_source_ver := portal_v2.renumber_source_version(v_mst, v_year);

    CREATE TEMP TABLE IF NOT EXISTS _c4_plan (
        seq serial,
        header_id text,
        source_type text,
        source_id text,
        kind_code text,
        voucher_date date,
        orig_stt integer,
        old_number text,
        new_number text,
        old_stt integer,
        new_stt integer,
        action text,
        skip_reason text
    ) ON COMMIT DROP;
    TRUNCATE _c4_plan;

    -- Load all posted headers in [v_from, v_to] of v_year, ordered strictly by (ngay_ct, stt_gs, id) (DS04)
    INSERT INTO _c4_plan(header_id, source_type, source_id, kind_code, voucher_date, orig_stt, old_number, new_number, old_stt, new_stt, action, skip_reason)
    SELECT h.id,
           CASE WHEN vr.id IS NOT NULL THEN 'voucher_review'
                WHEN pr.id IS NOT NULL THEN 'purchase_receipt'
                WHEN pp.id IS NOT NULL THEN 'purchase_payment'
                ELSE 'ledger' END,
           coalesce(vr.id::text, pr.id::text, pp.id::text, h.id),
           portal_v2.renumber_norm_code(h.loai_chungtu),
           h.ngay_ct::date,
           h.stt_gs,
           h.kyhieu_ct,
           h.kyhieu_ct,
           h.stt_gs,
           h.stt_gs,
           CASE
               WHEN vr.signing_required AND vr.signed_by IS NOT NULL
                    AND coalesce(vr.payload->>'signatureBindsNumber', 'true') <> 'false' THEN 'skip'
               WHEN coalesce(vr.payload->>'frozen', 'false') = 'true' THEN 'skip'
               ELSE 'change'
           END,
           CASE
               WHEN vr.signing_required AND vr.signed_by IS NOT NULL
                    AND coalesce(vr.payload->>'signatureBindsNumber', 'true') <> 'false' THEN 'signed_number_bound'
               WHEN coalesce(vr.payload->>'frozen', 'false') = 'true' THEN 'frozen'
               ELSE NULL
           END
    FROM public.tblchungtu_hdr h
    LEFT JOIN portal_v2.voucher_review vr ON vr.mst = h.mst AND vr.header_id = h.id
    LEFT JOIN purchase.receipt pr ON pr.mst = h.mst AND pr.header_id = h.id
    LEFT JOIN purchase.payment pp ON pp.header_id = h.id
    WHERE h.mst = v_mst
      AND extract(year FROM h.ngay_ct)::integer = v_year
      AND extract(month FROM h.ngay_ct)::integer BETWEEN v_from AND v_to
      AND (v_mode IN ('book', 'both')
           OR array_length(v_codes, 1) IS NULL
           OR portal_v2.renumber_norm_code(h.loai_chungtu) = ANY(v_codes))
    ORDER BY h.ngay_ct::date ASC, h.stt_gs ASC NULLS LAST, h.id COLLATE "C" ASC;

    -- Also record unposted reserved vouchers in range as 'skip' lines for full audit visibility (DS02)
    INSERT INTO _c4_plan(header_id, source_type, source_id, kind_code, voucher_date, orig_stt, old_number, new_number, old_stt, new_stt, action, skip_reason)
    SELECT NULL, n.source_type, n.source_id, portal_v2.renumber_norm_code(n.kind_code),
           coalesce(vr.day, pr.month, make_date(v_year, v_from, 1)),
           NULL, n.voucher_number, n.voucher_number, NULL, NULL, 'skip', 'unposted_reserved'
    FROM portal_v2.voucher_number_registry n
    LEFT JOIN portal_v2.voucher_review vr ON n.source_type = 'voucher_review' AND vr.mst = n.mst AND vr.id::text = n.source_id
    LEFT JOIN purchase.receipt pr ON n.source_type = 'purchase_receipt' AND pr.mst = n.mst AND pr.id::text = n.source_id
    WHERE n.mst = v_mst AND n.year = v_year
      AND ((n.source_type = 'voucher_review' AND (vr.id IS NULL OR vr.state <> 'posted'))
           OR (n.source_type = 'purchase_receipt' AND (pr.id IS NULL OR pr.status <> 'POSTED')))
      AND (array_length(v_codes, 1) IS NULL OR portal_v2.renumber_norm_code(n.kind_code) = ANY(v_codes));

    -- Assign new voucher numbers per kind_code (mode IN ('number','both'))
    IF v_mode IN ('number', 'both') THEN
        FOR v_code IN
            SELECT DISTINCT kind_code FROM _c4_plan
            WHERE action = 'change'
              AND (array_length(v_codes, 1) IS NULL OR kind_code = ANY(v_codes))
            ORDER BY kind_code
        LOOP
            v_prefix := v_code || v_yy || '-';

            -- Highest fixed number BEFORE fromMonth (DS01, DS02)
            SELECT coalesce(max(portal_v2.renumber_suffix(h.kyhieu_ct, v_prefix)), 0)
            INTO v_start_num
            FROM public.tblchungtu_hdr h
            WHERE h.mst = v_mst AND extract(year FROM h.ngay_ct)::integer = v_year
              AND extract(month FROM h.ngay_ct)::integer < v_from
              AND portal_v2.renumber_norm_code(h.loai_chungtu) = v_code;

            -- Lowest fixed number AFTER toMonth (ceiling check DS03)
            SELECT min(portal_v2.renumber_suffix(h.kyhieu_ct, v_prefix))
            INTO v_ceiling_num
            FROM public.tblchungtu_hdr h
            WHERE h.mst = v_mst AND extract(year FROM h.ngay_ct)::integer = v_year
              AND extract(month FROM h.ngay_ct)::integer > v_to
              AND portal_v2.renumber_norm_code(h.loai_chungtu) = v_code;

            -- All reserved numbers (unposted drafts/reviews/receipts + skipped posted vouchers in range)
            SELECT coalesce(array_agg(DISTINCT num), '{}') INTO v_reserved
            FROM (
                SELECT portal_v2.renumber_suffix(n.voucher_number, v_prefix) AS num
                FROM portal_v2.voucher_number_registry n
                LEFT JOIN portal_v2.voucher_review vr ON n.source_type = 'voucher_review' AND vr.mst = n.mst AND vr.id::text = n.source_id
                LEFT JOIN purchase.receipt pr ON n.source_type = 'purchase_receipt' AND pr.mst = n.mst AND pr.id::text = n.source_id
                WHERE n.mst = v_mst AND n.year = v_year
                  AND portal_v2.renumber_norm_code(n.kind_code) = v_code
                  AND ((n.source_type = 'voucher_review' AND (vr.id IS NULL OR vr.state <> 'posted'))
                       OR (n.source_type = 'purchase_receipt' AND (pr.id IS NULL OR pr.status <> 'POSTED')))
                UNION
                SELECT portal_v2.renumber_suffix(old_number, v_prefix) AS num
                FROM _c4_plan WHERE action = 'skip' AND kind_code = v_code AND old_number IS NOT NULL
            ) r WHERE num IS NOT NULL;

            v_next_num := v_start_num;
            FOR v_rec IN
                SELECT seq, header_id FROM _c4_plan
                WHERE action = 'change' AND kind_code = v_code
                ORDER BY voucher_date ASC, orig_stt ASC NULLS LAST, header_id COLLATE "C" ASC
            LOOP
                LOOP
                    v_next_num := v_next_num + 1;
                    EXIT WHEN NOT (v_next_num = ANY(v_reserved));
                END LOOP;

                IF v_ceiling_num IS NOT NULL AND v_next_num >= v_ceiling_num THEN
                    v_blockers := v_blockers || jsonb_build_object(
                        'code', 'number_conflict', 'kindCode', v_code, 'headerId', v_rec.header_id,
                        'candidate', v_prefix || v_next_num::text, 'ceiling', v_prefix || v_ceiling_num::text,
                        'message', format('Dãy %s thiếu chỗ trước số cố định %s ở tháng sau. Hãy mở rộng khoảng tháng mở.',
                            v_code, v_prefix || v_ceiling_num::text));
                ELSE
                    UPDATE _c4_plan SET new_number = v_prefix || v_next_num::text WHERE seq = v_rec.seq;
                END IF;
            END LOOP;
        END LOOP;
    END IF;

    -- Assign new Book STT (mode IN ('book','both')) across ALL posted vouchers in [v_from, v_to]
    IF v_mode IN ('book', 'both') THEN
        SELECT coalesce(max(h.stt_gs), 0) INTO v_start_stt
        FROM public.tblchungtu_hdr h
        WHERE h.mst = v_mst AND extract(year FROM h.ngay_ct)::integer = v_year
          AND extract(month FROM h.ngay_ct)::integer < v_from;

        SELECT min(h.stt_gs) INTO v_ceiling_stt
        FROM public.tblchungtu_hdr h
        WHERE h.mst = v_mst AND extract(year FROM h.ngay_ct)::integer = v_year
          AND extract(month FROM h.ngay_ct)::integer > v_to;

        SELECT coalesce(array_agg(DISTINCT old_stt), '{}') INTO v_reserved_stt
        FROM _c4_plan WHERE action = 'skip' AND old_stt IS NOT NULL;

        v_next_stt := v_start_stt;
        FOR v_rec IN
            SELECT seq, header_id FROM _c4_plan
            WHERE action = 'change'
            ORDER BY voucher_date ASC, orig_stt ASC NULLS LAST, header_id COLLATE "C" ASC
        LOOP
            LOOP
                v_next_stt := v_next_stt + 1;
                EXIT WHEN NOT (v_next_stt = ANY(v_reserved_stt));
            END LOOP;

            IF v_ceiling_stt IS NOT NULL AND v_next_stt >= v_ceiling_stt THEN
                v_blockers := v_blockers || jsonb_build_object(
                    'code', 'number_conflict', 'headerId', v_rec.header_id,
                    'candidateStt', v_next_stt, 'ceilingStt', v_ceiling_stt,
                    'message', format('STT ghi sổ %s tràn qua STT cố định %s ở tháng sau.', v_next_stt, v_ceiling_stt));
            ELSE
                UPDATE _c4_plan SET new_stt = v_next_stt WHERE seq = v_rec.seq;
            END IF;
        END LOOP;
    END IF;

    -- Keep unchanged 'change' rows marked as 'skip' (already_in_order) if both number and stt match
    UPDATE _c4_plan SET action = 'skip', skip_reason = 'unchanged'
    WHERE action = 'change'
      AND old_number IS NOT DISTINCT FROM new_number
      AND old_stt IS NOT DISTINCT FROM new_stt;

    SELECT count(*) FILTER (WHERE action = 'change'), count(*) FILTER (WHERE action = 'skip')
    INTO v_change_cnt, v_skip_cnt FROM _c4_plan;

    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'headerId', header_id, 'sourceType', source_type, 'sourceId', source_id,
        'kindCode', kind_code, 'voucherDate', voucher_date::text,
        'oldNumber', old_number, 'newNumber', new_number,
        'oldStt', old_stt, 'newStt', new_stt,
        'action', action, 'skipReason', skip_reason
    ) ORDER BY seq), '[]'::jsonb)
    INTO v_lines_json FROM _c4_plan;

    -- Immutable content hash binding scope, source, reason, and exact old->new map (P05/DS07)
    v_content_hash := md5(concat_ws('|', v_mst, v_year::text, v_from::text, v_to::text, v_mode,
        array_to_string(coalesce(v_codes, '{}'), ','), v_reason, v_source_ver, v_lines_json::text));

    INSERT INTO portal_v2.renumber_run(
        mst, year, from_month, to_month, mode, codes, reason, state, version,
        source_version, content_hash, expires_at, created_by, restore_of_run_id,
        summary, blockers, history
    ) VALUES (
        v_mst, v_year, v_from, v_to, v_mode, coalesce(v_codes, '{}'), v_reason, 'preview', 1,
        v_source_ver, v_content_hash, v_expires, v_uid, v_restore_id,
        jsonb_build_object(
            'totalCount', v_change_cnt + v_skip_cnt,
            'changedCount', v_change_cnt,
            'changeCount', v_change_cnt,
            'skippedCount', v_skip_cnt,
            'skipCount', v_skip_cnt,
            'reservedCount', coalesce(array_length(v_reserved, 1), 0),
            'blockerCount', jsonb_array_length(v_blockers)
        ),
        v_blockers,
        jsonb_build_array(jsonb_build_object('action', 'preview', 'actor', v_uid, 'at', now(), 'reason', v_reason))
    ) RETURNING id INTO v_run_id;

    INSERT INTO portal_v2.renumber_line(
        run_id, mst, year, header_id, source_type, source_id, kind_code, voucher_date,
        orig_stt, old_number, new_number, old_stt, new_stt, action, skip_reason
    )
    SELECT v_run_id, v_mst, v_year, header_id, source_type, source_id, kind_code, voucher_date,
           orig_stt, old_number, new_number, old_stt, new_stt, action, skip_reason
    FROM _c4_plan ORDER BY seq;

    DECLARE
        v_page integer := greatest(1, coalesce((p->>'page')::integer, 1));
        v_size integer := greatest(1, least(100, coalesce((p->>'size')::integer, 30)));
        v_total_rows integer := v_change_cnt + v_skip_cnt;
        v_out_rows jsonb;
        v_creator_name text;
        v_sum jsonb := jsonb_build_object(
            'totalCount', v_change_cnt + v_skip_cnt,
            'changedCount', v_change_cnt,
            'changeCount', v_change_cnt,
            'skippedCount', v_skip_cnt,
            'skipCount', v_skip_cnt,
            'reservedCount', coalesce(array_length(v_reserved, 1), 0),
            'blockerCount', jsonb_array_length(v_blockers)
        );
    BEGIN
        SELECT coalesce(nullif(btrim(u.fullname), ''), u.username, v_uid) INTO v_creator_name
        FROM public.k_users u WHERE u.u_id = v_uid LIMIT 1;
        v_creator_name := coalesce(v_creator_name, v_uid);

        SELECT coalesce(jsonb_agg(jsonb_build_object(
            'voucherId', coalesce(source_id, header_id),
            'headerId', header_id, 'sourceType', source_type, 'sourceId', source_id,
            'series', kind_code, 'kindCode', kind_code,
            'date', voucher_date::text, 'voucherDate', voucher_date::text,
            'oldNumber', old_number, 'newNumber', new_number,
            'oldBookNumber', old_stt, 'newBookNumber', new_stt,
            'oldStt', old_stt, 'newStt', new_stt,
            'action', CASE action WHEN 'change' THEN 'renumber' WHEN 'block' THEN 'blocked' ELSE action END,
            'reason', skip_reason, 'skipReason', skip_reason,
            'reserved', (action = 'skip' AND coalesce(skip_reason, '') IN ('signed_locked', 'unposted_reserved'))
        ) ORDER BY seq), '[]'::jsonb) INTO v_out_rows
        FROM (SELECT * FROM _c4_plan ORDER BY seq LIMIT v_size OFFSET (v_page - 1) * v_size) pg;

        OPEN p_result FOR SELECT v_run_id::text AS id, 'preview'::text AS state, 1 AS version,
            v_source_ver AS "sourceVersion", v_expires AS "expiresAt",
            v_year AS year, v_from AS "fromMonth", v_to AS "toMonth",
            v_mode AS mode, to_jsonb(coalesce(v_codes, '{}')) AS codes, v_reason AS reason,
            v_uid AS "createdBy", v_creator_name AS "createdByName",
            NULL::text AS "approvedBy", NULL::text AS "approvedByName",
            NULL::timestamptz AS "decidedAt", NULL::timestamptz AS "appliedAt",
            v_restore_id::text AS "restoreOfRunId",
            v_page AS page, v_size AS size, v_total_rows AS "totalRows",
            v_sum AS summary, v_out_rows AS rows, v_blockers AS blockers,
            '[]'::jsonb AS decisions;
    END;
END $$;

-- POST /api/portal/renumber/{id}/submit: maker submits preview -> pending
CREATE OR REPLACE PROCEDURE portal_v2.renumber_submit_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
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
BEGIN
    IF NOT EXISTS (SELECT 1 FROM portal_v2.unit_permission
                   WHERE mst = v_mst AND user_id = v_uid AND permission = 'voucher.renumber') THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Bạn không có quyền gửi duyệt đánh số lại.');
    END IF;
    SELECT * INTO v_run FROM portal_v2.renumber_run WHERE mst = v_mst AND id = v_run_id FOR UPDATE;
    IF NOT FOUND THEN PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy yêu cầu đánh số lại.'); END IF;
    IF v_run.created_by <> v_uid THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Chỉ người lập bản xem trước được gửi duyệt.');
    END IF;
    IF v_run.submit_request_id = v_req_id AND v_run.state = 'pending' THEN
        OPEN p_result FOR SELECT v_run.id::text AS id, v_run.state, v_run.version, v_run.expires_at AS "expiresAt";
        RETURN;
    END IF;
    IF v_run.state <> 'preview' OR v_run.expires_at <= now() THEN
        PERFORM portal_v2.fail('V0409', 'preview_stale', 'Bản xem trước đã hết hạn hoặc không ở trạng thái xem trước.');
    END IF;
    IF v_run.version IS DISTINCT FROM v_expected_ver OR v_run.source_version IS DISTINCT FROM v_expected_src
       OR v_run.reason IS DISTINCT FROM v_reason THEN
        PERFORM portal_v2.fail('V0409', 'version_conflict', 'Phiên bản, nguồn dữ liệu hoặc lý do không khớp bản xem trước.');
    END IF;
    IF jsonb_array_length(v_run.blockers) > 0 THEN
        PERFORM portal_v2.fail_issues('V0409', coalesce(v_run.blockers#>>'{0,code}', 'number_conflict'),
            coalesce(v_run.blockers#>>'{0,message}', 'Bản xem trước còn lỗi cản trở, không thể gửi duyệt.'), v_run.blockers);
    END IF;

    UPDATE portal_v2.renumber_run
    SET state = 'pending', version = version + 1, submitted_at = now(), submit_request_id = v_req_id,
        history = history || jsonb_build_object('action', 'submit', 'actor', v_uid, 'at', now()),
        updated_at = now()
    WHERE id = v_run_id;

    OPEN p_result FOR SELECT v_run_id::text AS id, 'pending'::text AS state, (v_run.version + 1) AS version,
        v_run.expires_at AS "expiresAt";
END $$;

-- POST /api/portal/renumber/{id}/decision: separate approver approves/rejects; does NOT extend 15-min expiry (DS07)!
CREATE OR REPLACE PROCEDURE portal_v2.renumber_decide_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_run_id uuid := (p->>'id')::uuid;
    v_req_id uuid := (p->>'requestId')::uuid;
    v_expected_ver integer := (p->>'version')::integer;
    v_expected_src text := nullif(btrim(p->>'sourceVersion'), '');
    v_decision text := lower(btrim(coalesce(p->>'decision', '')));
    v_note text := btrim(coalesce(p->>'decisionNote', ''));
    v_run portal_v2.renumber_run%rowtype;
    v_next text;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM portal_v2.unit_permission
                   WHERE mst = v_mst AND user_id = v_uid AND permission = 'voucher.renumber.approve') THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Bạn không có quyền duyệt đánh số lại chứng từ.');
    END IF;
    IF v_decision NOT IN ('approve', 'reject') THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Quyết định phải là approve hoặc reject.');
    END IF;
    IF v_decision = 'reject' AND length(v_note) NOT BETWEEN 1 AND 500 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Nhập ghi chú từ chối từ 1 đến 500 ký tự.');
    END IF;

    SELECT * INTO v_run FROM portal_v2.renumber_run WHERE mst = v_mst AND id = v_run_id FOR UPDATE;
    IF NOT FOUND THEN PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy yêu cầu đánh số lại.'); END IF;

    -- DS07: Maker CANNOT self-approve!
    IF v_run.created_by = v_uid THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Người lập không được tự duyệt yêu cầu đánh số lại của mình.');
    END IF;

    IF v_run.decision_request_id = v_req_id AND v_run.decided_by = v_uid AND v_run.decision = v_decision THEN
        OPEN p_result FOR SELECT v_run.id::text AS id, v_run.state, v_run.version, v_run.expires_at AS "expiresAt";
        RETURN;
    END IF;

    IF v_run.state <> 'pending' OR v_run.expires_at <= now() THEN
        PERFORM portal_v2.fail('V0409', 'preview_stale', 'Yêu cầu đánh số lại đã hết hạn hoặc không còn chờ duyệt.');
    END IF;
    IF v_run.version IS DISTINCT FROM v_expected_ver OR v_run.source_version IS DISTINCT FROM v_expected_src THEN
        PERFORM portal_v2.fail('V0409', 'version_conflict', 'Phiên bản hoặc dữ liệu nguồn đã thay đổi.');
    END IF;

    v_next := CASE WHEN v_decision = 'approve' THEN 'approved' ELSE 'rejected' END;

    -- Note: expires_at is NEVER extended on approval (P05/DS07)!
    UPDATE portal_v2.renumber_run
    SET state = v_next, version = version + 1, decided_by = v_uid, decided_at = now(),
        decision = v_decision, decision_note = v_note, decision_request_id = v_req_id,
        history = history || jsonb_build_object('action', v_decision, 'actor', v_uid, 'at', now(), 'note', v_note, 'decisionNote', v_note),
        updated_at = now()
    WHERE id = v_run_id;

    OPEN p_result FOR SELECT v_run_id::text AS id, v_next AS state, (v_run.version + 1) AS version,
        v_run.expires_at AS "expiresAt";
END $$;

-- POST /api/portal/renumber/{id}/apply: SECURITY DEFINER with minimal scope; atomic 5-table sync + deferrable PK + 3 guards active!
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

-- QA-02: GET /api/portal/renumber (list renumber runs by unit/year/state with pagination)
CREATE OR REPLACE PROCEDURE portal_v2.renumber_list_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_year integer := nullif(btrim(coalesce(p->>'year', '')), '')::integer;
    v_state text := nullif(lower(btrim(coalesce(p->>'state', ''))), '');
    v_page integer := greatest(1, coalesce((p->>'page')::integer, 1));
    v_size integer := greatest(1, least(100, coalesce((p->>'size')::integer, 30)));
    v_offset integer := (v_page - 1) * v_size;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM portal_v2.unit_permission
                   WHERE mst = v_mst AND user_id = v_uid AND permission IN ('voucher.renumber', 'voucher.renumber.approve'))
       AND NOT EXISTS (SELECT 1 FROM portal_v2.unit_access WHERE mst = v_mst AND user_id = v_uid AND role = 'manager') THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Bạn không có quyền xem danh sách đánh số lại.');
    END IF;

    OPEN p_result FOR
    WITH filtered AS (
        SELECT r.*,
               coalesce(nullif(btrim(uc.fullname), ''), uc.username, r.created_by) AS creator_name,
               CASE WHEN r.decided_by IS NOT NULL
                    THEN coalesce(nullif(btrim(ud.fullname), ''), ud.username, r.decided_by) END AS approver_name,
               count(*) OVER() AS total_count
        FROM portal_v2.renumber_run r
        LEFT JOIN public.k_users uc ON uc.u_id = r.created_by
        LEFT JOIN public.k_users ud ON ud.u_id = r.decided_by
        WHERE r.mst = v_mst
          AND (v_year IS NULL OR r.year = v_year)
          AND (v_state IS NULL OR r.state = v_state)
        ORDER BY r.created_at DESC, r.id DESC
        LIMIT v_size OFFSET v_offset
    )
    SELECT f.id::text AS id, f.year, f.from_month AS "fromMonth", f.to_month AS "toMonth",
           f.mode, to_jsonb(f.codes) AS codes, f.state, f.version,
           f.source_version AS "sourceVersion", f.expires_at AS "expiresAt",
           f.created_by AS "createdBy", f.creator_name AS "createdByName",
           f.reason, f.decided_by AS "approvedBy", f.approver_name AS "approvedByName",
           f.decided_at AS "decidedAt", f.applied_at AS "appliedAt",
           coalesce((f.summary->>'changedCount')::integer, (f.summary->>'changeCount')::integer, 0) AS "changedCount",
           coalesce((f.summary->>'skippedCount')::integer, (f.summary->>'skipCount')::integer, 0) AS "skippedCount",
           coalesce((f.summary->>'reservedCount')::integer, 0) AS "reservedCount",
           f.restore_of_run_id::text AS "restoreOfRunId",
           f.total_count AS total
    FROM filtered f;
END $$;

-- GET /api/portal/renumber/{id} (QA-10: full metadata, pagination, rows, decisions)
CREATE OR REPLACE PROCEDURE portal_v2.renumber_read_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_run_id uuid := (p->>'id')::uuid;
    v_page integer := greatest(1, coalesce((p->>'page')::integer, 1));
    v_size integer := greatest(1, least(100, coalesce((p->>'size')::integer, 30)));
    v_offset integer := (v_page - 1) * v_size;
    v_run portal_v2.renumber_run%rowtype;
    v_lines jsonb;
    v_total_rows integer;
    v_creator_name text;
    v_approver_name text;
    v_decisions jsonb;
    v_summary jsonb;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM portal_v2.unit_permission
                   WHERE mst = v_mst AND user_id = v_uid AND permission IN ('voucher.renumber', 'voucher.renumber.approve'))
       AND NOT EXISTS (SELECT 1 FROM portal_v2.unit_access WHERE mst = v_mst AND user_id = v_uid AND role = 'manager') THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Bạn không có quyền xem lần đánh số lại này.');
    END IF;
    SELECT * INTO v_run FROM portal_v2.renumber_run WHERE mst = v_mst AND id = v_run_id;
    IF NOT FOUND THEN PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy lần đánh số lại.'); END IF;

    SELECT coalesce(nullif(btrim(u.fullname), ''), u.username, v_run.created_by) INTO v_creator_name
    FROM public.k_users u WHERE u.u_id = v_run.created_by LIMIT 1;
    v_creator_name := coalesce(v_creator_name, v_run.created_by);

    IF v_run.decided_by IS NOT NULL THEN
        SELECT coalesce(nullif(btrim(u.fullname), ''), u.username, v_run.decided_by) INTO v_approver_name
        FROM public.k_users u WHERE u.u_id = v_run.decided_by LIMIT 1;
        v_approver_name := coalesce(v_approver_name, v_run.decided_by);
    END IF;

    SELECT count(*) INTO v_total_rows FROM portal_v2.renumber_line WHERE run_id = v_run_id;

    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'voucherId', coalesce(source_id, header_id),
        'headerId', header_id, 'sourceType', source_type, 'sourceId', source_id,
        'series', kind_code, 'kindCode', kind_code,
        'date', voucher_date::text, 'voucherDate', voucher_date::text,
        'oldNumber', old_number, 'newNumber', new_number,
        'oldBookNumber', old_stt, 'newBookNumber', new_stt,
        'oldStt', old_stt, 'newStt', new_stt,
        'action', CASE action WHEN 'change' THEN 'renumber' WHEN 'block' THEN 'blocked' ELSE action END,
        'reason', skip_reason, 'skipReason', skip_reason,
        'reserved', (action = 'skip' AND coalesce(skip_reason, '') IN ('signed_locked', 'unposted_reserved'))
    ) ORDER BY id), '[]'::jsonb)
    INTO v_lines
    FROM (SELECT * FROM portal_v2.renumber_line WHERE run_id = v_run_id ORDER BY id LIMIT v_size OFFSET v_offset) pg;

    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'id', v_run.id::text || '-' || ord::text,
        'actor', h->>'actor',
        'actorName', coalesce((SELECT coalesce(nullif(btrim(u.fullname), ''), u.username)
                               FROM public.k_users u WHERE u.u_id = h->>'actor' LIMIT 1), h->>'actor'),
        'decision', h->>'action',
        'decisionNote', coalesce(h->>'decisionNote', h->>'note', h->>'reason', ''),
        'at', h->>'at'
    ) ORDER BY ord), '[]'::jsonb)
    INTO v_decisions
    FROM jsonb_array_elements(coalesce(v_run.history, '[]'::jsonb)) WITH ORDINALITY AS t(h, ord)
    WHERE h->>'action' IN ('approve', 'reject');

    v_summary := coalesce(v_run.summary, '{}'::jsonb) || jsonb_build_object(
        'totalCount', coalesce((v_run.summary->>'totalCount')::integer, v_total_rows),
        'changedCount', coalesce((v_run.summary->>'changedCount')::integer, (v_run.summary->>'changeCount')::integer, 0),
        'skippedCount', coalesce((v_run.summary->>'skippedCount')::integer, (v_run.summary->>'skipCount')::integer, 0),
        'reservedCount', coalesce((v_run.summary->>'reservedCount')::integer, 0),
        'blockerCount', jsonb_array_length(coalesce(v_run.blockers, '[]'::jsonb))
    );

    OPEN p_result FOR SELECT v_run.id::text AS id, v_run.state, v_run.version,
        v_run.source_version AS "sourceVersion", v_run.expires_at AS "expiresAt",
        v_run.year, v_run.from_month AS "fromMonth", v_run.to_month AS "toMonth",
        v_run.mode, to_jsonb(v_run.codes) AS codes, v_run.reason,
        v_run.created_by AS "createdBy", v_creator_name AS "createdByName",
        v_run.decided_by AS "approvedBy", v_approver_name AS "approvedByName",
        v_run.decided_by AS "decidedBy", v_run.decision, v_run.decision_note AS "decisionNote",
        v_run.decided_at AS "decidedAt", v_run.applied_by AS "appliedBy", v_run.applied_at AS "appliedAt",
        v_run.restore_of_run_id::text AS "restoreOfRunId",
        v_page AS page, v_size AS size, v_total_rows AS "totalRows",
        v_summary AS summary, v_lines AS rows, v_run.blockers, v_decisions AS decisions, v_run.history;
END $$;

REVOKE ALL ON portal_v2.renumber_active_tx FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION portal_v2.renumber_source_version(text,integer),
    portal_v2.renumber_norm_code(text),
    portal_v2.renumber_suffix(text,text) FROM PUBLIC;
REVOKE EXECUTE ON PROCEDURE portal_v2.renumber_list_v1(text,refcursor),
    portal_v2.renumber_preview_v1(text,refcursor),
    portal_v2.renumber_submit_v1(text,refcursor),
    portal_v2.renumber_decide_v1(text,refcursor),
    portal_v2.renumber_apply_v1(text,refcursor),
    portal_v2.renumber_read_v1(text,refcursor) FROM PUBLIC;
COMMIT;
