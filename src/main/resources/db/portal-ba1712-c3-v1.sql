-- FEAT-BA-1712 / TASK-C3-BE: Stock Costing (#20/#21b, P04, GV01–GV10) & Period Close Check (F-08, R3-16).
-- Idempotent migration; apply after portal-ba1712-c2-v1, then grants.sql.
BEGIN;

CREATE TABLE IF NOT EXISTS portal_v2.stock_method (
    mst text NOT NULL,
    year integer NOT NULL CHECK (year BETWEEN 1900 AND 2200),
    method text NOT NULL DEFAULT 'moving_weighted_average' CHECK (method IN ('moving_weighted_average')),
    locked boolean NOT NULL DEFAULT false,
    configured_by text,
    configured_at timestamptz NOT NULL DEFAULT now(),
    history jsonb NOT NULL DEFAULT '[]'::jsonb,
    PRIMARY KEY (mst, year)
);

CREATE TABLE IF NOT EXISTS portal_v2.warehouse_access (
    mst text NOT NULL,
    user_id text NOT NULL,
    warehouse text NOT NULL,
    can_read boolean NOT NULL DEFAULT true,
    can_write boolean NOT NULL DEFAULT true,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (mst, user_id, warehouse)
);

CREATE TABLE IF NOT EXISTS portal_v2.stock_movement (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    mst text NOT NULL,
    year integer NOT NULL CHECK (year BETWEEN 1900 AND 2200),
    voucher_id text NOT NULL,
    line_id text NOT NULL,
    move_date date NOT NULL,
    direction text NOT NULL CHECK (direction IN ('in', 'out', 'transfer_out', 'transfer_in', 'fee')),
    warehouse text NOT NULL,
    item_code text NOT NULL,
    account text NOT NULL,
    transfer_pair_id text,
    qty numeric(20,6) NOT NULL DEFAULT 0 CHECK (qty >= 0),
    unit_cost numeric(28,12),
    amount numeric(20,2) NOT NULL DEFAULT 0,
    posted_amount numeric(20,2) NOT NULL DEFAULT 0,
    provisional boolean NOT NULL DEFAULT false,
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (mst, year, voucher_id, line_id, direction, account)
);
CREATE INDEX IF NOT EXISTS stock_movement_scope ON portal_v2.stock_movement (mst, year, move_date, warehouse, item_code, account);

CREATE TABLE IF NOT EXISTS portal_v2.cost_run (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    mst text NOT NULL,
    year integer NOT NULL CHECK (year BETWEEN 1900 AND 2200),
    from_date date NOT NULL,
    to_date date NOT NULL,
    warehouse_ids text[] NOT NULL DEFAULT '{}',
    item_ids text[] NOT NULL DEFAULT '{}',
    state text NOT NULL CHECK (state IN ('preview', 'applied', 'stale', 'failed')),
    version integer NOT NULL DEFAULT 1 CHECK (version >= 1),
    source_version text NOT NULL,
    expires_at timestamptz NOT NULL,
    created_by text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    applied_by text,
    applied_at timestamptz,
    apply_request_id uuid,
    summary jsonb NOT NULL DEFAULT '{}'::jsonb,
    affected_scopes jsonb NOT NULL DEFAULT '[]'::jsonb,
    blockers jsonb NOT NULL DEFAULT '[]'::jsonb,
    postings jsonb NOT NULL DEFAULT '[]'::jsonb,
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS cost_run_apply_req_uq ON portal_v2.cost_run (mst, apply_request_id) WHERE apply_request_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS cost_run_unit_year ON portal_v2.cost_run (mst, year, created_at DESC);

CREATE TABLE IF NOT EXISTS portal_v2.cost_result (
    id bigserial PRIMARY KEY,
    run_id uuid NOT NULL REFERENCES portal_v2.cost_run (id) ON DELETE CASCADE,
    mst text NOT NULL,
    year integer NOT NULL,
    warehouse text NOT NULL,
    item_code text NOT NULL,
    account text NOT NULL,
    voucher_id text NOT NULL,
    line_id text NOT NULL,
    move_date date NOT NULL,
    direction text NOT NULL,
    qty numeric(20,6) NOT NULL,
    unit_cost numeric(28,12),
    computed_amount numeric(20,2),
    posted_amount numeric(20,2) NOT NULL DEFAULT 0,
    delta_amount numeric(20,2) NOT NULL DEFAULT 0,
    closing_qty numeric(20,6) NOT NULL DEFAULT 0,
    closing_amount numeric(20,2) NOT NULL DEFAULT 0,
    provisional boolean NOT NULL DEFAULT false,
    status text NOT NULL DEFAULT 'official'
);
CREATE INDEX IF NOT EXISTS cost_result_run ON portal_v2.cost_result (run_id, move_date, voucher_id, line_id);

CREATE TABLE IF NOT EXISTS portal_v2.cost_posting (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id uuid NOT NULL REFERENCES portal_v2.cost_run (id),
    mst text NOT NULL,
    year integer NOT NULL,
    voucher_id text NOT NULL,
    line_id text NOT NULL,
    warehouse text NOT NULL,
    item_code text NOT NULL,
    account text NOT NULL,
    debit_account text NOT NULL,
    credit_account text NOT NULL,
    delta_amount numeric(20,2) NOT NULL,
    posted_at timestamptz NOT NULL DEFAULT now(),
    posted_by text NOT NULL
);

-- Warehouse scope permission helper (GV10: deny entire scope without revealing hidden warehouses).
CREATE OR REPLACE FUNCTION portal_v2.user_can_access_warehouse(
    p_mst text, p_uid text, p_warehouse text, p_write boolean DEFAULT false
) RETURNS boolean LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_has_acl boolean;
    v_allowed boolean;
    v_is_unit_member boolean;
BEGIN
    SELECT EXISTS (SELECT 1 FROM portal_v2.unit_access WHERE mst = p_mst AND user_id = p_uid)
        OR EXISTS (SELECT 1 FROM purchase.member WHERE mst = p_mst AND uid = p_uid)
    INTO v_is_unit_member;
    IF NOT v_is_unit_member THEN RETURN false; END IF;

    SELECT EXISTS (SELECT 1 FROM portal_v2.warehouse_access WHERE mst = p_mst AND user_id = p_uid)
    INTO v_has_acl;

    IF v_has_acl THEN
        SELECT CASE WHEN p_write THEN can_read AND can_write ELSE can_read END
        INTO v_allowed
        FROM portal_v2.warehouse_access
        WHERE mst = p_mst AND user_id = p_uid AND warehouse = p_warehouse;
        RETURN coalesce(v_allowed, false);
    END IF;
    RETURN true;
END $$;

-- Compute deterministic source version fingerprint over openings, ledger movements, and dirty markers.
CREATE OR REPLACE FUNCTION portal_v2.cost_source_version(
    p_mst text, p_year integer, p_to date
) RETURNS text LANGUAGE sql STABLE AS $$
    SELECT md5(concat_ws('|',
        coalesce((SELECT string_agg(concat_ws(':', o.warehouse, i.code, o.account, o.qty, o.amount, o.confirmed, o.version), ';'
                  ORDER BY o.warehouse, i.code, o.account)
                  FROM portal_v2.item_opening o JOIN portal_v2.item i ON i.mst = o.mst AND i.id = o.item_id
                  WHERE o.mst = p_mst AND o.year = p_year), ''),
        coalesce((SELECT string_agg(concat_ws(':', n.id, n.hdr_id, n.ngay_ct::date, n.tk_no, n.tk_no_ma_kho, n.ma_vattu, n.soluong, n.thanh_tien), ';'
                  ORDER BY n.ngay_ct::date, n.hdr_id, n.id)
                  FROM public.tblchungtu_dtl_nhapvattu n
                  WHERE n.mst = p_mst AND extract(year FROM n.ngay_ct)::integer = p_year AND n.ngay_ct::date <= p_to), ''),
        coalesce((SELECT string_agg(concat_ws(':', x.id, x.hdr_id, x.ngay_ct::date, x.tk_co, x.tk_co_ma_kho, x.ma_vattu, x.soluong, x.thanh_tien), ';'
                  ORDER BY x.ngay_ct::date, x.hdr_id, x.id)
                  FROM public.tblchungtu_dtl_xuatvattu x
                  WHERE x.mst = p_mst AND extract(year FROM x.ngay_ct)::integer = p_year AND x.ngay_ct::date <= p_to), ''),
        coalesce((SELECT string_agg(concat_ws(':', m.id, m.voucher_id, m.line_id, m.move_date, m.direction, m.warehouse, m.item_code, m.account, m.qty, m.amount, m.version), ';'
                  ORDER BY m.move_date, m.voucher_id, m.line_id)
                  FROM portal_v2.stock_movement m
                  WHERE m.mst = p_mst AND m.year = p_year AND m.move_date <= p_to), ''),
        coalesce((SELECT string_agg(concat_ws(':', d.warehouse, d.item_code, d.account, d.dirty_from), ';'
                  ORDER BY d.warehouse, d.item_code, d.account)
                  FROM portal_v2.cost_dirty d
                  WHERE d.mst = p_mst AND d.year = p_year), '')
    ));
$$;

-- Core moving-weighted-average valuation engine (SPEC §5, P04, GV01–GV10).
-- Evaluates all movements from Jan 1 of p_year through p_to across the transitively closed warehouse/item/account scope.
CREATE OR REPLACE FUNCTION portal_v2.compute_stock_cost(
    p_mst text, p_year integer, p_from date, p_to date,
    p_warehouses text[] DEFAULT NULL, p_items text[] DEFAULT NULL,
    p_uid text DEFAULT NULL, p_require_write boolean DEFAULT false
) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    v_start date := make_date(p_year, 1, 1);
    v_blockers jsonb := '[]'::jsonb;
    v_affected jsonb := '[]'::jsonb;
    v_rows jsonb := '[]'::jsonb;
    v_postings jsonb := '[]'::jsonb;
    v_scopes text[] := '{}';
    v_all_wh text[];
    v_wh text;
    v_scope record;
    v_mv record;
    v_cur_qty numeric(20,6);
    v_cur_amt numeric(28,12);
    v_last_cost numeric(28,12);
    v_unit_cost numeric(28,12);
    v_out_amt numeric(20,2);
    v_pos_qty numeric(20,6);
    v_pos_amt numeric(28,12);
    v_short_qty numeric(20,6);
    v_prov boolean;
    v_in_qty numeric(20,6);
    v_in_amt numeric(28,12);
    v_in_rate numeric(28,12);
    v_fill_qty numeric(20,6);
    v_fill_amt numeric(28,12);
    v_idx integer;
    v_sh record;
    v_opening_qty numeric(20,6);
    v_opening_amt numeric(20,2);
    v_opening_confirmed boolean;
    v_has_opening boolean;
    v_transfer_costs jsonb := '{}'::jsonb;
    v_transfer_prov jsonb := '{}'::jsonb;
    v_tkey text;
    v_pass integer;
    v_unresolved_transfers integer;
    v_total_in_qty numeric := 0;
    v_total_out_qty numeric := 0;
    v_total_out_amt numeric := 0;
    v_total_delta numeric := 0;
    v_prov_count integer := 0;
BEGIN
    CREATE TEMP TABLE IF NOT EXISTS _c3_moves (
        seq integer,
        voucher_id text,
        line_id text,
        move_date date,
        direction text,
        priority integer,
        warehouse text,
        item_code text,
        account text,
        transfer_pair text,
        qty numeric(20,6),
        amount numeric(20,2),
        posted_amount numeric(20,2),
        computed_unit numeric(28,12),
        computed_amount numeric(20,2),
        closing_qty numeric(20,6),
        closing_amount numeric(20,2),
        provisional boolean,
        resolved boolean
    ) ON COMMIT DROP;
    TRUNCATE _c3_moves;

    CREATE TEMP TABLE IF NOT EXISTS _c3_shortages (
        seq integer,
        warehouse text,
        item_code text,
        account text,
        rem_short numeric(20,6),
        covered_amt numeric(28,12),
        orig_qty numeric(20,6)
    ) ON COMMIT DROP;
    TRUNCATE _c3_shortages;

    -- Gather unified movements from tblchungtu_dtl_nhapvattu, tblchungtu_dtl_xuatvattu, and portal_v2.stock_movement
    WITH raw_moves AS (
        -- Incoming from ledger
        SELECT n.hdr_id AS voucher_id, n.id AS line_id, n.ngay_ct::date AS move_date,
               CASE WHEN h.loai_chungtu = 'LC' THEN 'transfer_in'
                    WHEN coalesce(n.soluong, 0) = 0 AND coalesce(n.thanh_tien, 0) > 0 THEN 'fee'
                    ELSE 'in' END AS direction,
               btrim(coalesce(n.tk_no_ma_kho, '')) AS warehouse,
               btrim(coalesce(n.ma_vattu, '')) AS item_code,
               btrim(coalesce(n.tk_no, '')) AS account,
               CASE WHEN h.loai_chungtu = 'LC' THEN n.hdr_id || '|' || btrim(coalesce(n.ma_vattu,'')) || '|' || btrim(coalesce(n.tk_no,'')) ELSE NULL END AS transfer_pair,
               coalesce(n.soluong, 0)::numeric(20,6) AS qty,
               coalesce(n.thanh_tien, 0)::numeric(20,2) AS amount,
               coalesce(n.thanh_tien, 0)::numeric(20,2) AS posted_amount
        FROM public.tblchungtu_dtl_nhapvattu n
        LEFT JOIN public.tblchungtu_hdr h ON h.mst = n.mst AND h.id = n.hdr_id
        WHERE n.mst = p_mst AND n.ngay_ct::date >= v_start AND n.ngay_ct::date <= p_to
        UNION ALL
        -- Outgoing from ledger
        SELECT x.hdr_id, x.id, x.ngay_ct::date,
               CASE WHEN h.loai_chungtu = 'LC' THEN 'transfer_out' ELSE 'out' END,
               btrim(coalesce(x.tk_co_ma_kho, '')),
               btrim(coalesce(x.ma_vattu, '')),
               btrim(coalesce(x.tk_co, '')),
               CASE WHEN h.loai_chungtu = 'LC' THEN x.hdr_id || '|' || btrim(coalesce(x.ma_vattu,'')) || '|' || btrim(coalesce(x.tk_co,'')) ELSE NULL END,
               coalesce(x.soluong, 0)::numeric(20,6),
               coalesce(x.thanh_tien, 0)::numeric(20,2),
               coalesce(x.thanh_tien, 0)::numeric(20,2)
        FROM public.tblchungtu_dtl_xuatvattu x
        LEFT JOIN public.tblchungtu_hdr h ON h.mst = x.mst AND h.id = x.hdr_id
        WHERE x.mst = p_mst AND x.ngay_ct::date >= v_start AND x.ngay_ct::date <= p_to
        UNION ALL
        -- Explicit stock_movement rows (if not already present by voucher_id+line_id)
        SELECT m.voucher_id, m.line_id, m.move_date, m.direction,
               btrim(m.warehouse), btrim(m.item_code), btrim(m.account), m.transfer_pair_id,
               m.qty, m.amount, m.posted_amount
        FROM portal_v2.stock_movement m
        WHERE m.mst = p_mst AND m.year = p_year AND m.move_date >= v_start AND m.move_date <= p_to
          AND NOT EXISTS (SELECT 1 FROM public.tblchungtu_dtl_nhapvattu n WHERE n.mst = m.mst AND n.id = m.line_id)
          AND NOT EXISTS (SELECT 1 FROM public.tblchungtu_dtl_xuatvattu x WHERE x.mst = m.mst AND x.id = m.line_id)
    ), ordered AS (
        SELECT row_number() OVER (
                   ORDER BY move_date ASC,
                            CASE direction WHEN 'in' THEN 1 WHEN 'fee' THEN 1 WHEN 'transfer_out' THEN 2 WHEN 'out' THEN 2 ELSE 3 END ASC,
                            voucher_id COLLATE "C" ASC,
                            line_id COLLATE "C" ASC
               )::integer AS seq,
               *,
               CASE direction WHEN 'in' THEN 1 WHEN 'fee' THEN 1 WHEN 'transfer_out' THEN 2 WHEN 'out' THEN 2 ELSE 3 END AS priority
        FROM raw_moves
    )
    INSERT INTO _c3_moves(seq, voucher_id, line_id, move_date, direction, priority, warehouse, item_code, account,
                          transfer_pair, qty, amount, posted_amount, provisional, resolved)
    SELECT seq, voucher_id, line_id, move_date, direction, priority, warehouse, item_code, account,
           transfer_pair, qty, amount, posted_amount, false, false
    FROM ordered;

    -- Transitive dependency expansion for warehouse/item filter (includes transfer destination warehouses!)
    IF (p_warehouses IS NOT NULL AND array_length(p_warehouses, 1) > 0)
       OR (p_items IS NOT NULL AND array_length(p_items, 1) > 0) THEN
        WITH RECURSIVE scope_wh(wh) AS (
            SELECT DISTINCT warehouse FROM _c3_moves
            WHERE (p_warehouses IS NULL OR array_length(p_warehouses, 1) IS NULL OR warehouse = ANY(p_warehouses))
              AND (p_items IS NULL OR array_length(p_items, 1) IS NULL OR item_code = ANY(p_items))
            UNION
            SELECT m_in.warehouse
            FROM scope_wh sw
            JOIN _c3_moves m_out ON m_out.warehouse = sw.wh AND m_out.direction = 'transfer_out' AND m_out.transfer_pair IS NOT NULL
            JOIN _c3_moves m_in ON m_in.transfer_pair = m_out.transfer_pair AND m_in.direction = 'transfer_in'
        )
        DELETE FROM _c3_moves m
        WHERE NOT (m.warehouse IN (SELECT wh FROM scope_wh))
           OR (p_items IS NOT NULL AND array_length(p_items, 1) > 0 AND NOT (m.item_code = ANY(p_items)));
    END IF;

    -- GV10: Check user permission across ALL affected warehouses BEFORE returning ANY data or names!
    SELECT array_agg(DISTINCT w ORDER BY w) INTO v_all_wh
    FROM (
        SELECT warehouse AS w FROM _c3_moves WHERE warehouse <> ''
        UNION
        SELECT unnest(coalesce(p_warehouses, '{}'::text[])) AS w
    ) all_w WHERE w <> '';

    IF p_uid IS NOT NULL AND v_all_wh IS NOT NULL THEN
        FOREACH v_wh IN ARRAY v_all_wh LOOP
            IF NOT portal_v2.user_can_access_warehouse(p_mst, p_uid, v_wh, p_require_write) THEN
                -- Strictly DO NOT leak the hidden warehouse name or numbers (GV10)!
                PERFORM portal_v2.fail('V0403', 'not_allowed', 'Bạn không đủ quyền truy cập toàn bộ phạm vi kho liên đới.');
            END IF;
        END LOOP;
    END IF;

    -- Check missing inventory account mapping (GV06)
    FOR v_mv IN SELECT * FROM _c3_moves WHERE account = '' OR warehouse = '' OR item_code = '' LOOP
        v_blockers := v_blockers || jsonb_build_object(
            'code', 'account_mapping_required', 'voucherId', v_mv.voucher_id, 'lineId', v_mv.line_id,
            'message', format('Chứng từ %s dòng %s thiếu tài khoản tồn kho, kho hoặc mã vật tư.', v_mv.voucher_id, v_mv.line_id));
    END LOOP;

    -- Validate transfer pairs (GV03: missing pair or same warehouse -> blocker)
    FOR v_mv IN
        SELECT transfer_pair,
               count(*) FILTER (WHERE direction = 'transfer_out') AS outs,
               count(*) FILTER (WHERE direction = 'transfer_in') AS ins,
               min(warehouse) FILTER (WHERE direction = 'transfer_out') AS src_wh,
               min(warehouse) FILTER (WHERE direction = 'transfer_in') AS dst_wh
        FROM _c3_moves
        WHERE transfer_pair IS NOT NULL
        GROUP BY transfer_pair
    LOOP
        IF v_mv.outs <> 1 OR v_mv.ins <> 1 OR v_mv.src_wh = v_mv.dst_wh THEN
            v_blockers := v_blockers || jsonb_build_object(
                'code', 'invalid_transfer', 'transferPair', v_mv.transfer_pair,
                'message', format('Cặp điều chuyển %s thiếu vế hoặc trùng kho nguồn/đích.', v_mv.transfer_pair));
        END IF;
    END LOOP;

    -- Process scopes iteratively (supports transfer chains across warehouses; max 10 passes detects cycles!)
    FOR v_pass IN 1..10 LOOP
        v_unresolved_transfers := 0;

        FOR v_scope IN
            SELECT warehouse, item_code, account
            FROM (SELECT DISTINCT warehouse, item_code, account
                  FROM _c3_moves
                  WHERE warehouse <> '' AND item_code <> '' AND account <> '') sc
            ORDER BY warehouse COLLATE "C", item_code COLLATE "C", account COLLATE "C"
        LOOP
            -- Skip if all rows in this scope are already resolved
            IF NOT EXISTS (SELECT 1 FROM _c3_moves WHERE warehouse = v_scope.warehouse AND item_code = v_scope.item_code
                           AND account = v_scope.account AND NOT resolved) THEN
                CONTINUE;
            END IF;

            -- Check if any transfer_in in this scope is still waiting for its transfer_out cost
            IF EXISTS (SELECT 1 FROM _c3_moves m
                       WHERE m.warehouse = v_scope.warehouse AND m.item_code = v_scope.item_code
                         AND m.account = v_scope.account AND m.direction = 'transfer_in'
                         AND m.transfer_pair IS NOT NULL AND NOT (v_transfer_costs ? m.transfer_pair)) THEN
                v_unresolved_transfers := v_unresolved_transfers + 1;
                CONTINUE;
            END IF;

            -- Load opening balance for (mst, year, warehouse, item_code, account)
            v_has_opening := false;
            v_opening_qty := 0;
            v_opening_amt := 0;
            v_opening_confirmed := false;

            SELECT o.qty, o.amount, o.confirmed
            INTO v_opening_qty, v_opening_amt, v_opening_confirmed
            FROM portal_v2.item_opening o
            JOIN portal_v2.item i ON i.mst = o.mst AND i.id = o.item_id
            WHERE o.mst = p_mst AND o.year = p_year AND o.warehouse = v_scope.warehouse
              AND i.code = v_scope.item_code AND o.account = v_scope.account;

            IF FOUND THEN
                v_has_opening := v_opening_confirmed;
            ELSE
                -- Check legacy tbldmvattu_hanghoa opening ONLY if no item card exists in portal_v2.item
                IF NOT EXISTS (SELECT 1 FROM portal_v2.item WHERE mst = p_mst AND code = v_scope.item_code) THEN
                    SELECT coalesce(sum(luong_dau_ky), 0), coalesce(sum(gia_tri_dau_ky), 0), count(*) > 0
                    INTO v_opening_qty, v_opening_amt, v_has_opening
                    FROM public.tbldmvattu_hanghoa
                    WHERE mst = p_mst AND ma_kho = v_scope.warehouse AND ma_vattu = v_scope.item_code
                      AND sohieutk = v_scope.account AND (nam = p_year OR nam IS NULL);
                END IF;
            END IF;

            IF NOT v_has_opening THEN
                v_blockers := v_blockers || jsonb_build_object(
                    'code', 'opening_missing', 'warehouse', v_scope.warehouse,
                    'itemCode', v_scope.item_code, 'account', v_scope.account,
                    'message', format('Chưa xác nhận tồn đầu kỳ năm %s cho vật tư %s kho %s TK %s.',
                        p_year, v_scope.item_code, v_scope.warehouse, v_scope.account));
                UPDATE _c3_moves SET resolved = true
                WHERE warehouse = v_scope.warehouse AND item_code = v_scope.item_code AND account = v_scope.account;
                CONTINUE;
            END IF;

            v_cur_qty := v_opening_qty;
            v_cur_amt := v_opening_amt;
            v_last_cost := CASE WHEN v_cur_qty > 0 THEN round(v_cur_amt / v_cur_qty, 12) ELSE NULL END;

            DELETE FROM _c3_shortages WHERE warehouse = v_scope.warehouse AND item_code = v_scope.item_code AND account = v_scope.account;

            FOR v_mv IN
                SELECT * FROM _c3_moves
                WHERE warehouse = v_scope.warehouse AND item_code = v_scope.item_code AND account = v_scope.account
                ORDER BY seq ASC
            LOOP
                IF v_mv.direction IN ('in', 'transfer_in') THEN
                    v_in_qty := v_mv.qty;
                    v_in_amt := CASE WHEN v_mv.direction = 'transfer_in' AND v_mv.transfer_pair IS NOT NULL
                                     THEN (v_transfer_costs->>v_mv.transfer_pair)::numeric
                                     ELSE v_mv.amount END;
                    v_prov := CASE WHEN v_mv.direction = 'transfer_in' AND v_mv.transfer_pair IS NOT NULL
                                   THEN coalesce((v_transfer_prov->>v_mv.transfer_pair)::boolean, false)
                                   ELSE false END;

                    IF v_in_qty > 0 THEN
                        v_in_rate := round(v_in_amt / v_in_qty, 12);
                        v_last_cost := v_in_rate;

                        -- Backfill unresolved negative stock shortages in chronological order (GV04)
                        FOR v_sh IN
                            SELECT * FROM _c3_shortages
                            WHERE warehouse = v_scope.warehouse AND item_code = v_scope.item_code
                              AND account = v_scope.account AND rem_short > 0
                            ORDER BY seq ASC
                        LOOP
                            EXIT WHEN v_in_qty <= 0;
                            v_fill_qty := least(v_sh.rem_short, v_in_qty);
                            IF v_fill_qty = v_in_qty THEN
                                v_fill_amt := v_in_amt;
                            ELSE
                                v_fill_amt := round(v_fill_qty * v_in_rate, 12);
                            END IF;
                            v_in_qty := v_in_qty - v_fill_qty;
                            v_in_amt := v_in_amt - v_fill_amt;

                            UPDATE _c3_shortages
                            SET rem_short = rem_short - v_fill_qty,
                                covered_amt = covered_amt + v_fill_amt
                            WHERE seq = v_sh.seq;

                            -- Update the earlier outgoing line's recomputed cost & provisional flag
                            IF v_sh.rem_short - v_fill_qty <= 0 THEN
                                UPDATE _c3_moves
                                SET computed_amount = round(v_sh.covered_amt + v_fill_amt, 0),
                                    computed_unit = round((v_sh.covered_amt + v_fill_amt) / v_sh.orig_qty, 12),
                                    provisional = v_prov
                                WHERE seq = v_sh.seq;
                            ELSE
                                -- Partially covered: still provisional!
                                UPDATE _c3_moves
                                SET computed_amount = CASE WHEN v_last_cost IS NOT NULL
                                                           THEN round(v_sh.covered_amt + v_fill_amt + (v_sh.rem_short - v_fill_qty) * v_last_cost, 0)
                                                           ELSE NULL END,
                                    provisional = true
                                WHERE seq = v_sh.seq;
                            END IF;
                        END LOOP;
                    END IF;

                    -- Add remaining positive receipt to on-hand balance
                    v_cur_qty := v_cur_qty + v_in_qty;
                    v_cur_amt := v_cur_amt + v_in_amt;
                    IF v_cur_qty > 0 THEN
                        v_last_cost := round(v_cur_amt / v_cur_qty, 12);
                    END IF;

                    UPDATE _c3_moves
                    SET computed_unit = CASE WHEN v_mv.qty > 0 THEN round(
                            (CASE WHEN v_mv.direction = 'transfer_in' AND v_mv.transfer_pair IS NOT NULL
                                  THEN (v_transfer_costs->>v_mv.transfer_pair)::numeric ELSE v_mv.amount END) / v_mv.qty, 12) ELSE NULL END,
                        computed_amount = round(CASE WHEN v_mv.direction = 'transfer_in' AND v_mv.transfer_pair IS NOT NULL
                                                     THEN (v_transfer_costs->>v_mv.transfer_pair)::numeric ELSE v_mv.amount END, 0),
                        closing_qty = v_cur_qty - coalesce((SELECT sum(rem_short) FROM _c3_shortages
                                      WHERE warehouse = v_scope.warehouse AND item_code = v_scope.item_code AND account = v_scope.account), 0),
                        closing_amount = round(v_cur_amt, 0),
                        provisional = v_prov,
                        resolved = true
                    WHERE seq = v_mv.seq;

                ELSIF v_mv.direction = 'fee' THEN
                    -- Fee increases value only when stock exists (GV02, GV06)
                    IF v_cur_qty <= 0 THEN
                        v_blockers := v_blockers || jsonb_build_object(
                            'code', 'fee_without_stock', 'voucherId', v_mv.voucher_id, 'lineId', v_mv.line_id,
                            'warehouse', v_scope.warehouse, 'itemCode', v_scope.item_code, 'account', v_scope.account,
                            'message', format('Chi phí mua hàng %s không còn tồn kho để phân bổ cho %s/%s.',
                                v_mv.voucher_id, v_scope.warehouse, v_scope.item_code));
                    ELSE
                        v_cur_amt := v_cur_amt + v_mv.amount;
                        v_last_cost := round(v_cur_amt / v_cur_qty, 12);
                    END IF;
                    UPDATE _c3_moves
                    SET computed_unit = v_last_cost, computed_amount = v_mv.amount,
                        closing_qty = v_cur_qty, closing_amount = round(v_cur_amt, 0),
                        provisional = false, resolved = true
                    WHERE seq = v_mv.seq;

                ELSIF v_mv.direction IN ('out', 'transfer_out') THEN
                    IF v_cur_qty >= v_mv.qty AND v_mv.qty > 0 THEN
                        -- Normal positive stock issue (GV01, GV02, GV08)
                        IF v_cur_qty = v_mv.qty THEN
                            -- Exact full issue takes remaining amount so closing qty=0 & closing amt=0 (GV02)
                            v_out_amt := round(v_cur_amt, 0);
                            v_unit_cost := round(v_cur_amt / v_mv.qty, 12);
                            v_cur_qty := 0;
                            v_cur_amt := 0;
                        ELSE
                            v_unit_cost := round(v_cur_amt / v_cur_qty, 12);
                            v_out_amt := round(v_mv.qty * v_unit_cost, 0);
                            v_cur_qty := v_cur_qty - v_mv.qty;
                            v_cur_amt := v_cur_amt - v_out_amt;
                        END IF;
                        v_last_cost := v_unit_cost;
                        v_prov := false;
                    ELSE
                        -- Negative stock issue: consume positive stock + record FIFO shortage with provisional cost (GV04)
                        v_pos_qty := greatest(v_cur_qty, 0);
                        IF v_pos_qty > 0 THEN
                            v_pos_amt := round(v_cur_amt, 0);
                            v_last_cost := round(v_cur_amt / v_pos_qty, 12);
                            v_cur_qty := 0;
                            v_cur_amt := 0;
                        ELSE
                            v_pos_amt := 0;
                        END IF;
                        v_short_qty := v_mv.qty - v_pos_qty;
                        v_prov := true;
                        IF v_last_cost IS NOT NULL THEN
                            v_out_amt := round(v_pos_amt + v_short_qty * v_last_cost, 0);
                            v_unit_cost := round(v_out_amt / v_mv.qty, 12);
                        ELSE
                            -- Unknown cost: NEVER default to 0 (GV04)!
                            v_out_amt := NULL;
                            v_unit_cost := NULL;
                        END IF;
                        INSERT INTO _c3_shortages(seq, warehouse, item_code, account, rem_short, covered_amt, orig_qty)
                        VALUES (v_mv.seq, v_scope.warehouse, v_scope.item_code, v_scope.account, v_short_qty, v_pos_amt, v_mv.qty);
                    END IF;

                    UPDATE _c3_moves
                    SET computed_unit = v_unit_cost,
                        computed_amount = v_out_amt,
                        closing_qty = v_cur_qty - coalesce((SELECT sum(rem_short) FROM _c3_shortages
                                      WHERE warehouse = v_scope.warehouse AND item_code = v_scope.item_code AND account = v_scope.account), 0),
                        closing_amount = round(v_cur_amt, 0),
                        provisional = v_prov,
                        resolved = true
                    WHERE seq = v_mv.seq;

                    IF v_mv.direction = 'transfer_out' AND v_mv.transfer_pair IS NOT NULL THEN
                        v_transfer_costs := v_transfer_costs || jsonb_build_object(v_mv.transfer_pair, coalesce(v_out_amt, 0));
                        v_transfer_prov := v_transfer_prov || jsonb_build_object(v_mv.transfer_pair, v_prov);
                    END IF;
                END IF;
            END LOOP;
        END LOOP;

        EXIT WHEN v_unresolved_transfers = 0;
    END LOOP;

    IF v_unresolved_transfers > 0 THEN
        v_blockers := v_blockers || jsonb_build_object(
            'code', 'transfer_cycle',
            'message', 'Phát hiện vòng lặp điều chuyển kho không xác định được giá vốn.');
    END IF;

    -- Build affectedScopes, rows, postings, and summary for [p_from, p_to]
    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'warehouse', s.warehouse, 'itemCode', s.item_code, 'account', s.account
    ) ORDER BY s.warehouse COLLATE "C", s.item_code COLLATE "C", s.account COLLATE "C"), '[]'::jsonb)
    INTO v_affected
    FROM (SELECT DISTINCT warehouse, item_code, account FROM _c3_moves WHERE warehouse <> '' AND item_code <> '' AND account <> '') s;

    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'voucherId', m.voucher_id, 'lineId', m.line_id, 'moveDate', m.move_date::text,
        'direction', m.direction, 'warehouse', m.warehouse, 'itemCode', m.item_code, 'account', m.account,
        'qty', trim_scale(m.qty)::text,
        'unitCost', CASE WHEN m.computed_unit IS NOT NULL THEN trim_scale(m.computed_unit)::text END,
        'computedAmount', CASE WHEN m.computed_amount IS NOT NULL THEN trim_scale(m.computed_amount)::text END,
        'postedAmount', trim_scale(m.posted_amount)::text,
        'deltaAmount', CASE WHEN m.computed_amount IS NOT NULL THEN trim_scale(m.computed_amount - m.posted_amount)::text END,
        'closingQty', trim_scale(m.closing_qty)::text,
        'closingAmount', trim_scale(m.closing_amount)::text,
        'provisional', m.provisional,
        'status', CASE WHEN m.provisional THEN 'provisional' ELSE 'official' END
    ) ORDER BY m.seq), '[]'::jsonb),
    coalesce(sum(m.qty) FILTER (WHERE m.direction IN ('in','transfer_in')), 0),
    coalesce(sum(m.qty) FILTER (WHERE m.direction IN ('out','transfer_out')), 0),
    coalesce(sum(m.computed_amount) FILTER (WHERE m.direction IN ('out','transfer_out')), 0),
    coalesce(sum(m.computed_amount - m.posted_amount) FILTER (WHERE m.direction IN ('out','transfer_out','transfer_in') AND m.computed_amount IS NOT NULL), 0),
    count(*) FILTER (WHERE m.provisional)
    INTO v_rows, v_total_in_qty, v_total_out_qty, v_total_out_amt, v_total_delta, v_prov_count
    FROM _c3_moves m
    WHERE m.move_date >= p_from AND m.move_date <= p_to;

    -- Collect delta postings for outgoing/transfer lines
    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'voucherId', m.voucher_id, 'lineId', m.line_id, 'warehouse', m.warehouse,
        'itemCode', m.item_code, 'account', m.account,
        'debitAccount', CASE WHEN m.direction = 'out' THEN '632' ELSE m.account END,
        'creditAccount', m.account,
        'deltaAmount', trim_scale(m.computed_amount - m.posted_amount)::text
    ) ORDER BY m.seq), '[]'::jsonb)
    INTO v_postings
    FROM _c3_moves m
    WHERE m.move_date >= p_from AND m.move_date <= p_to
      AND m.direction IN ('out', 'transfer_out', 'transfer_in')
      AND m.computed_amount IS NOT NULL
      AND (m.computed_amount - m.posted_amount) <> 0;

    IF v_prov_count > 0 THEN
        v_blockers := v_blockers || jsonb_build_object(
            'code', 'provisional_cost',
            'count', v_prov_count,
            'message', format('Còn %s dòng xuất kho đang ở trạng thái Giá tạm hoặc chưa xác định.', v_prov_count));
    END IF;

    RETURN jsonb_build_object(
        'summary', jsonb_build_object(
            'totalInQty', trim_scale(v_total_in_qty)::text,
            'totalOutQty', trim_scale(v_total_out_qty)::text,
            'totalOutAmount', trim_scale(v_total_out_amt)::text,
            'totalDelta', trim_scale(v_total_delta)::text,
            'provisionalCount', v_prov_count,
            'rowCount', jsonb_array_length(v_rows)
        ),
        'affectedScopes', v_affected,
        'rows', v_rows,
        'postings', v_postings,
        'blockers', v_blockers
    );
END $$;

-- GET /api/portal/stock/cost-reference?warehouse=...&itemId=...&account=...&date=...
CREATE OR REPLACE PROCEDURE portal_v2.cost_reference_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_wh text := nullif(btrim(p->>'warehouse'), '');
    v_item_ref text := nullif(btrim(p->>'itemId'), '');
    v_acc text := nullif(btrim(p->>'account'), '');
    v_date date := coalesce(portal_v2.voucher_day(p->>'date'), current_date);
    v_year integer := extract(year FROM v_date)::integer;
    v_item_code text;
    v_acc_count integer;
    v_calc jsonb;
    v_last_row jsonb;
    v_qty numeric := 0;
    v_unit_cost text := NULL;
    v_prov boolean := false;
    v_source_ver text;
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL OR v_wh IS NULL OR v_item_ref IS NULL THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Thiếu kho, vật tư hoặc ngày tra giá vốn tham khảo.');
    END IF;
    -- GV10: Check warehouse access before returning any balance or cost
    IF NOT portal_v2.user_can_access_warehouse(v_mst, v_uid, v_wh, false) THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Không có quyền xem giá vốn tham khảo của kho này.');
    END IF;

    -- Resolve itemId (UUID or item code)
    IF v_item_ref ~ '^[0-9a-fA-F-]{36}$' THEN
        SELECT code INTO v_item_code FROM portal_v2.item WHERE mst = v_mst AND id = v_item_ref::uuid;
        SELECT count(*) INTO v_acc_count FROM portal_v2.item_account WHERE mst = v_mst AND item_id = v_item_ref::uuid;
    ELSE
        v_item_code := v_item_ref;
        SELECT count(*) INTO v_acc_count FROM portal_v2.item_account ia JOIN portal_v2.item i ON i.mst = ia.mst AND i.id = ia.item_id
        WHERE i.mst = v_mst AND i.code = v_item_code;
    END IF;
    IF v_item_code IS NULL THEN
        PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy vật tư.');
    END IF;
    -- SPEC §5 P04: When item has multiple inventory accounts, account MUST be explicitly selected
    IF v_acc IS NULL THEN
        IF v_acc_count > 1 THEN
            PERFORM portal_v2.fail('V0400', 'account_mapping_required', 'Vật tư có nhiều tài khoản tồn kho, phải chọn rõ tài khoản để tra giá tham khảo.');
        ELSIF v_acc_count = 1 THEN
            SELECT ia.account INTO v_acc FROM portal_v2.item_account ia JOIN portal_v2.item i ON i.mst = ia.mst AND i.id = ia.item_id
            WHERE i.mst = v_mst AND i.code = v_item_code LIMIT 1;
        ELSE
            PERFORM portal_v2.fail('V0400', 'account_mapping_required', 'Chọn tài khoản tồn kho để tra giá tham khảo.');
        END IF;
    END IF;

    v_source_ver := portal_v2.cost_source_version(v_mst, v_year, v_date);
    v_calc := portal_v2.compute_stock_cost(v_mst, v_year, make_date(v_year, 1, 1), v_date, ARRAY[v_wh], ARRAY[v_item_code], v_uid, false);

    -- Pick the latest movement for this (warehouse, item, account), or opening balance if no movements yet
    SELECT r INTO v_last_row
    FROM jsonb_array_elements(v_calc->'rows') WITH ORDINALITY t(r, idx)
    WHERE r->>'warehouse' = v_wh AND r->>'itemCode' = v_item_code AND r->>'account' = v_acc
    ORDER BY idx DESC LIMIT 1;

    IF v_last_row IS NOT NULL THEN
        v_qty := (v_last_row->>'closingQty')::numeric;
        v_prov := coalesce((v_last_row->>'provisional')::boolean, false);
        IF v_qty > 0 AND (v_last_row->>'closingAmount')::numeric >= 0 THEN
            v_unit_cost := trim_scale(round((v_last_row->>'closingAmount')::numeric / v_qty, 12))::text;
        ELSE
            v_unit_cost := v_last_row->>'unitCost';
        END IF;
    ELSE
        SELECT o.qty, CASE WHEN o.qty > 0 THEN trim_scale(round(o.amount / o.qty, 12))::text ELSE NULL END
        INTO v_qty, v_unit_cost
        FROM portal_v2.item_opening o JOIN portal_v2.item i ON i.mst = o.mst AND i.id = o.item_id
        WHERE o.mst = v_mst AND o.year = v_year AND o.warehouse = v_wh AND i.code = v_item_code
          AND o.account = v_acc AND o.confirmed;
        IF NOT FOUND THEN
            v_qty := 0;
            v_unit_cost := NULL;
            v_prov := true;
        END IF;
    END IF;

    OPEN p_result FOR SELECT trim_scale(coalesce(v_qty, 0))::text AS qty, v_unit_cost AS "unitCost",
        v_prov AS provisional, v_source_ver AS "sourceVersion", v_date::text AS "asOf";
END $$;

-- POST /api/portal/stock/cost-runs/preview (15-minute expiry per PLAN §5)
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

    INSERT INTO portal_v2.cost_run(
        mst, year, from_date, to_date, warehouse_ids, item_ids, state, version,
        source_version, expires_at, created_by, summary, affected_scopes, blockers, postings
    ) VALUES (
        v_mst, v_year, v_from, v_to, coalesce(v_whs, '{}'), coalesce(v_items, '{}'), 'preview', 1,
        v_source_ver, v_expires, v_uid, v_calc->'summary', v_calc->'affectedScopes', v_calc->'blockers', v_calc->'postings'
    ) RETURNING id INTO v_run_id;

    FOR v_row IN SELECT value FROM jsonb_array_elements(v_calc->'rows') LOOP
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

    OPEN p_result FOR SELECT v_run_id::text AS id, 'preview'::text AS state, 1 AS version,
        v_source_ver AS "sourceVersion", v_expires AS "expiresAt",
        v_calc->'summary' AS summary, v_calc->'affectedScopes' AS "affectedScopes",
        v_calc->'rows' AS movements, v_calc->'rows' AS rows,
        v_calc->'postings' AS postings, v_calc->'blockers' AS blockers;
END $$;

-- POST /api/portal/stock/cost-runs/{id}/apply: lock, re-verify permissions/expiry/sourceVersion/blockers, apply atomically.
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
    v_history_id uuid := gen_random_uuid();
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL OR v_run_id IS NULL OR v_req_id IS NULL THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Thiếu thông tin áp dụng tính giá vốn.');
    END IF;

    -- Acquire deterministic lock for unit + year
    SELECT * INTO v_run FROM portal_v2.cost_run WHERE mst = v_mst AND id = v_run_id FOR UPDATE;
    IF NOT FOUND THEN
        PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy bản xem trước tính giá vốn.');
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'cost', v_mst, v_run.year::text), 0));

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
            v_changed := v_changed + 1;
        END IF;

        UPDATE portal_v2.cost_result
        SET posted_amount = computed_amount, delta_amount = 0, status = 'posted'
        WHERE id = v_res.id;
    END LOOP;

    -- Clear resolved cost_dirty markers for the applied scopes
    FOR v_scope IN SELECT value FROM jsonb_array_elements(v_run.affected_scopes) LOOP
        DELETE FROM portal_v2.cost_dirty
        WHERE mst = v_mst AND year = v_run.year
          AND warehouse = v_scope->>'warehouse'
          AND item_code = v_scope->>'itemCode'
          AND (account = '' OR account = v_scope->>'account')
          AND dirty_from <= v_run.to_date;
    END LOOP;

    UPDATE portal_v2.cost_run
    SET state = 'applied', version = version + 1, applied_by = v_uid, applied_at = now(),
        apply_request_id = v_req_id,
        summary = summary || jsonb_build_object('changedCount', v_changed),
        updated_at = now()
    WHERE id = v_run_id;

    OPEN p_result FOR SELECT v_run_id::text AS id, 'applied'::text AS state, (v_run.version + 1) AS version,
        v_changed AS "changedCount", v_history_id::text AS "historyId";
END $$;

-- GET /api/portal/stock/cost-runs/{id}
CREATE OR REPLACE PROCEDURE portal_v2.cost_read_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_run_id uuid := (p->>'id')::uuid;
    v_run portal_v2.cost_run%rowtype;
    v_scope jsonb;
    v_rows jsonb;
BEGIN
    SELECT * INTO v_run FROM portal_v2.cost_run WHERE mst = v_mst AND id = v_run_id;
    IF NOT FOUND THEN
        PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy lần tính giá vốn.');
    END IF;
    -- GV10: Verify read permission on EVERY affected warehouse before returning anything
    FOR v_scope IN SELECT value FROM jsonb_array_elements(v_run.affected_scopes) LOOP
        IF NOT portal_v2.user_can_access_warehouse(v_mst, v_uid, v_scope->>'warehouse', false) THEN
            PERFORM portal_v2.fail('V0403', 'not_allowed', 'Bạn không có quyền xem lần tính giá vốn này.');
        END IF;
    END LOOP;

    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'voucherId', r.voucher_id, 'lineId', r.line_id, 'moveDate', r.move_date::text,
        'direction', r.direction, 'warehouse', r.warehouse, 'itemCode', r.item_code, 'account', r.account,
        'qty', trim_scale(r.qty)::text,
        'unitCost', CASE WHEN r.unit_cost IS NOT NULL THEN trim_scale(r.unit_cost)::text END,
        'computedAmount', CASE WHEN r.computed_amount IS NOT NULL THEN trim_scale(r.computed_amount)::text END,
        'postedAmount', trim_scale(r.posted_amount)::text,
        'deltaAmount', trim_scale(r.delta_amount)::text,
        'closingQty', trim_scale(r.closing_qty)::text,
        'closingAmount', trim_scale(r.closing_amount)::text,
        'provisional', r.provisional, 'status', r.status
    ) ORDER BY r.id), '[]'::jsonb)
    INTO v_rows
    FROM portal_v2.cost_result r WHERE r.run_id = v_run_id;

    OPEN p_result FOR SELECT v_run.id::text AS id, v_run.state, v_run.version,
        v_run.source_version AS "sourceVersion", v_run.expires_at AS "expiresAt",
        v_run.summary, v_run.affected_scopes AS "affectedScopes",
        v_rows AS movements, v_rows AS rows, v_run.postings, v_run.blockers;
END $$;

-- Shared period close check (F-08, GV06, GV09, R3-16)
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

    RETURN jsonb_build_object('ok', jsonb_array_length(v_issues) = 0, 'issues', v_issues);
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.cost_close_check_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_res jsonb;
BEGIN
    v_res := portal_v2.cost_close_check(p->>'mst', date_trunc('month', (p->>'month')::date)::date);
    OPEN p_result FOR SELECT (v_res->>'ok')::boolean AS ok, v_res->'issues' AS issues;
END $$;

-- Wire cost_close_check into Path 1: BookPeriods -> portal_v2.period_change_v1 (GV09, R3-16)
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

-- Wire cost_close_check into Path 2: C191 -> portal_v2.review_period_v1 (GV09, R3-16)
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

-- Wire cost_close_check into Path 3: F-08 (R3-16) C131 PUT /commerce/workspaces/{wid}/units/{mst}/period -> commerce.book_period_v1
CREATE OR REPLACE PROCEDURE commerce.book_period_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_month date := (p->>'month')::date;
    v_locked boolean := (p->>'locked')::boolean;
    v_check jsonb;
BEGIN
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

REVOKE EXECUTE ON FUNCTION portal_v2.user_can_access_warehouse(text,text,text,boolean),
    portal_v2.cost_source_version(text,integer,date),
    portal_v2.compute_stock_cost(text,integer,date,date,text[],text[],text,boolean),
    portal_v2.cost_close_check(text,date) FROM PUBLIC;
REVOKE EXECUTE ON PROCEDURE portal_v2.cost_reference_v1(text,refcursor),
    portal_v2.cost_preview_v1(text,refcursor),
    portal_v2.cost_apply_v1(text,refcursor),
    portal_v2.cost_read_v1(text,refcursor),
    portal_v2.cost_close_check_v1(text,refcursor) FROM PUBLIC;
COMMIT;
