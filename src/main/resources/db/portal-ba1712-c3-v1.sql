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
    scope_rows jsonb NOT NULL DEFAULT '[]'::jsonb,
    blockers jsonb NOT NULL DEFAULT '[]'::jsonb,
    postings jsonb NOT NULL DEFAULT '[]'::jsonb,
    updated_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE portal_v2.cost_run ADD COLUMN IF NOT EXISTS scope_rows jsonb NOT NULL DEFAULT '[]'::jsonb;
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
        coalesce((SELECT string_agg(concat_ws(':', o.year, o.warehouse, i.code, o.account, o.qty, o.amount, o.confirmed, o.version), ';'
                  ORDER BY o.year, o.warehouse, i.code, o.account)
                  FROM portal_v2.item_opening o JOIN portal_v2.item i ON i.mst = o.mst AND i.id = o.item_id
                  WHERE o.mst = p_mst AND o.year IN (p_year, p_year + 1)), ''),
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
    v_scope_rows jsonb := '[]'::jsonb;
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
    v_day date;
    v_done integer := 0;
    v_progress boolean;
    v_cycle boolean := false;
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
        resolved boolean,
        done integer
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

    -- Transitive dependency expansion for warehouse/item filter: transfer destinations and sources (their cost is needed).
    IF (p_warehouses IS NOT NULL AND array_length(p_warehouses, 1) > 0)
       OR (p_items IS NOT NULL AND array_length(p_items, 1) > 0) THEN
        WITH RECURSIVE scope_wh(wh) AS (
            SELECT DISTINCT warehouse FROM _c3_moves
            WHERE (p_warehouses IS NULL OR array_length(p_warehouses, 1) IS NULL OR warehouse = ANY(p_warehouses))
              AND (p_items IS NULL OR array_length(p_items, 1) IS NULL OR item_code = ANY(p_items))
            UNION
            SELECT other.warehouse
            FROM scope_wh sw
            JOIN _c3_moves leg ON leg.warehouse = sw.wh AND leg.direction IN ('transfer_out', 'transfer_in')
                AND leg.transfer_pair IS NOT NULL
            JOIN _c3_moves other ON other.transfer_pair = leg.transfer_pair AND other.direction IN ('transfer_out', 'transfer_in')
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

    -- Walk the movements in posting order (P04). A transfer is valued at its source before the destination receives it,
    -- so no warehouse has to be complete before another one can start (UAT-9 BUG-01).
    CREATE TEMP TABLE IF NOT EXISTS _c3_scopes (
        warehouse text,
        item_code text,
        account text,
        cur_qty numeric(20,6),
        cur_amt numeric(28,12),
        last_cost numeric(28,12),
        PRIMARY KEY (warehouse, item_code, account)
    ) ON COMMIT DROP;
    TRUNCATE _c3_scopes;

    FOR v_scope IN
        SELECT warehouse, item_code, account
        FROM (SELECT DISTINCT warehouse, item_code, account
              FROM _c3_moves
              WHERE warehouse <> '' AND item_code <> '' AND account <> '') sc
        ORDER BY warehouse COLLATE "C", item_code COLLATE "C", account COLLATE "C"
    LOOP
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

        INSERT INTO _c3_scopes(warehouse, item_code, account, cur_qty, cur_amt, last_cost)
        VALUES (v_scope.warehouse, v_scope.item_code, v_scope.account, v_opening_qty, v_opening_amt,
                CASE WHEN v_opening_qty > 0 THEN round(v_opening_amt / v_opening_qty, 12) END);
    END LOOP;

    -- Lines without warehouse, item or account already carry a blocker and are not valued.
    UPDATE _c3_moves SET resolved = true WHERE warehouse = '' OR item_code = '' OR account = '';

    FOR v_day IN SELECT DISTINCT move_date FROM _c3_moves WHERE NOT resolved ORDER BY move_date LOOP
        LOOP
            v_progress := false;
            FOR v_mv IN SELECT * FROM _c3_moves WHERE move_date = v_day AND NOT resolved ORDER BY seq LOOP
                SELECT cur_qty, cur_amt, last_cost INTO v_cur_qty, v_cur_amt, v_last_cost FROM _c3_scopes
                WHERE warehouse = v_mv.warehouse AND item_code = v_mv.item_code AND account = v_mv.account;

                IF v_mv.direction = 'transfer_in' AND v_mv.transfer_pair IS NOT NULL THEN
                    CONTINUE WHEN NOT (v_transfer_costs ? v_mv.transfer_pair);
                ELSIF v_mv.direction IN ('out', 'transfer_out') THEN
                    -- Issues of one stock keep their order.
                    CONTINUE WHEN EXISTS (SELECT 1 FROM _c3_moves e
                        WHERE e.warehouse = v_mv.warehouse AND e.item_code = v_mv.item_code AND e.account = v_mv.account AND e.move_date = v_day AND NOT e.resolved
                          AND e.direction IN ('out', 'transfer_out') AND e.seq < v_mv.seq);
                    -- A transfer that needs stock arriving by transfer on the same day waits for it.
                    CONTINUE WHEN v_mv.direction = 'transfer_out' AND v_cur_qty < v_mv.qty AND EXISTS (SELECT 1 FROM _c3_moves r
                        WHERE r.warehouse = v_mv.warehouse AND r.item_code = v_mv.item_code AND r.account = v_mv.account AND r.move_date = v_day AND NOT r.resolved
                          AND r.direction = 'transfer_in');
                END IF;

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
                            WHERE warehouse = v_mv.warehouse AND item_code = v_mv.item_code
                              AND account = v_mv.account AND rem_short > 0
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
                                      WHERE warehouse = v_mv.warehouse AND item_code = v_mv.item_code AND account = v_mv.account), 0),
                        closing_amount = round(v_cur_amt, 0),
                        provisional = v_prov,
                        resolved = true
                    WHERE seq = v_mv.seq;

                ELSIF v_mv.direction = 'fee' THEN
                    -- Fee increases value only when stock exists (GV02, GV06)
                    IF v_cur_qty <= 0 THEN
                        v_blockers := v_blockers || jsonb_build_object(
                            'code', 'fee_without_stock', 'voucherId', v_mv.voucher_id, 'lineId', v_mv.line_id,
                            'warehouse', v_mv.warehouse, 'itemCode', v_mv.item_code, 'account', v_mv.account,
                            'message', format('Chi phí mua hàng %s không còn tồn kho để phân bổ cho %s/%s.',
                                v_mv.voucher_id, v_mv.warehouse, v_mv.item_code));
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
                        VALUES (v_mv.seq, v_mv.warehouse, v_mv.item_code, v_mv.account, v_short_qty, v_pos_amt, v_mv.qty);
                    END IF;

                    UPDATE _c3_moves
                    SET computed_unit = v_unit_cost,
                        computed_amount = v_out_amt,
                        closing_qty = v_cur_qty - coalesce((SELECT sum(rem_short) FROM _c3_shortages
                                      WHERE warehouse = v_mv.warehouse AND item_code = v_mv.item_code AND account = v_mv.account), 0),
                        closing_amount = round(v_cur_amt, 0),
                        provisional = v_prov,
                        resolved = true
                    WHERE seq = v_mv.seq;

                    IF v_mv.direction = 'transfer_out' AND v_mv.transfer_pair IS NOT NULL THEN
                        v_transfer_costs := v_transfer_costs || jsonb_build_object(v_mv.transfer_pair, coalesce(v_out_amt, 0));
                        v_transfer_prov := v_transfer_prov || jsonb_build_object(v_mv.transfer_pair, v_prov);
                    END IF;
                END IF;

                v_done := v_done + 1;
                UPDATE _c3_moves SET done = v_done WHERE seq = v_mv.seq;
                UPDATE _c3_scopes SET cur_qty = v_cur_qty, cur_amt = v_cur_amt, last_cost = v_last_cost
                WHERE warehouse = v_mv.warehouse AND item_code = v_mv.item_code AND account = v_mv.account;
                v_progress := true;
            END LOOP;

            EXIT WHEN NOT EXISTS (SELECT 1 FROM _c3_moves WHERE move_date = v_day AND NOT resolved);
            CONTINUE WHEN v_progress;

            -- Stuck. A receipt whose source was not valued (missing opening, broken pair) already has its own blocker.
            SELECT m.warehouse, m.item_code, m.account INTO v_scope
            FROM _c3_moves m
            WHERE m.move_date = v_day AND NOT m.resolved AND m.direction = 'transfer_in'
              AND NOT EXISTS (SELECT 1 FROM _c3_moves o WHERE o.transfer_pair = m.transfer_pair
                              AND o.direction = 'transfer_out' AND NOT o.resolved)
            ORDER BY m.seq LIMIT 1;
            IF FOUND THEN
                UPDATE _c3_moves SET resolved = true
                WHERE warehouse = v_scope.warehouse AND item_code = v_scope.item_code AND account = v_scope.account AND NOT resolved;
            ELSE
                -- The legs wait on each other: there is no order in which their cost is known.
                IF NOT v_cycle THEN
                    v_cycle := true;
                    v_blockers := v_blockers || jsonb_build_object(
                        'code', 'transfer_cycle',
                        'message', format('Phiếu điều chuyển ngày %s giữa các kho phụ thuộc lẫn nhau nên chưa xác định được giá vốn.',
                            to_char(v_day, 'DD/MM/YYYY')));
                END IF;
                UPDATE _c3_moves u SET resolved = true
                WHERE NOT u.resolved AND EXISTS (SELECT 1 FROM _c3_moves b
                    WHERE b.warehouse = u.warehouse AND b.item_code = u.item_code AND b.account = u.account AND b.move_date = v_day AND NOT b.resolved);
            END IF;
        END LOOP;
    END LOOP;

    -- Listings and running balances follow the order the movements were valued in.
    UPDATE _c3_moves SET seq = done WHERE done IS NOT NULL;

    -- Build affectedScopes, scope summary rows, movements, postings, and summary for [p_from, p_to] (QA-09)
    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'warehouse', s.warehouse, 'itemCode', s.item_code, 'account', s.account
    ) ORDER BY s.warehouse COLLATE "C", s.item_code COLLATE "C", s.account COLLATE "C"), '[]'::jsonb)
    INTO v_affected
    FROM (SELECT DISTINCT warehouse, item_code, account FROM _c3_moves WHERE warehouse <> '' AND item_code <> '' AND account <> '') s;

    -- Aggregated scope summary rows per (warehouse, itemId, itemCode, itemName, account)
    WITH distinct_scopes AS (
        SELECT DISTINCT warehouse, item_code, account
        FROM _c3_moves
        WHERE warehouse <> '' AND item_code <> '' AND account <> ''
    ), scope_calc AS (
        SELECT s.warehouse,
               coalesce(i.id::text, '') AS item_id,
               s.item_code,
               coalesce(i.name, s.item_code) AS item_name,
               s.account,
               coalesce(o.qty, 0)
                   + coalesce((SELECT sum(CASE WHEN pm.direction IN ('in','transfer_in') THEN pm.qty ELSE -pm.qty END)
                               FROM _c3_moves pm
                               WHERE pm.warehouse = s.warehouse AND pm.item_code = s.item_code AND pm.account = s.account
                                 AND pm.move_date < p_from), 0) AS open_qty,
               coalesce(o.amount, 0)
                   + coalesce((SELECT sum(CASE WHEN pm.direction IN ('in','transfer_in') THEN coalesce(pm.computed_amount, pm.amount, 0)
                                               ELSE -coalesce(pm.computed_amount, 0) END)
                               FROM _c3_moves pm
                               WHERE pm.warehouse = s.warehouse AND pm.item_code = s.item_code AND pm.account = s.account
                                 AND pm.move_date < p_from), 0) AS open_amt,
               coalesce((SELECT sum(cm.qty) FROM _c3_moves cm
                         WHERE cm.warehouse = s.warehouse AND cm.item_code = s.item_code AND cm.account = s.account
                           AND cm.move_date >= p_from AND cm.move_date <= p_to AND cm.direction IN ('in','transfer_in')), 0) AS in_qty,
               coalesce((SELECT sum(coalesce(cm.computed_amount, cm.amount, 0)) FROM _c3_moves cm
                         WHERE cm.warehouse = s.warehouse AND cm.item_code = s.item_code AND cm.account = s.account
                           AND cm.move_date >= p_from AND cm.move_date <= p_to AND cm.direction IN ('in','transfer_in')), 0) AS in_amt,
               coalesce((SELECT sum(cm.qty) FROM _c3_moves cm
                         WHERE cm.warehouse = s.warehouse AND cm.item_code = s.item_code AND cm.account = s.account
                           AND cm.move_date >= p_from AND cm.move_date <= p_to AND cm.direction IN ('out','transfer_out')), 0) AS out_qty,
               coalesce((SELECT sum(coalesce(cm.computed_amount, 0)) FROM _c3_moves cm
                         WHERE cm.warehouse = s.warehouse AND cm.item_code = s.item_code AND cm.account = s.account
                           AND cm.move_date >= p_from AND cm.move_date <= p_to AND cm.direction IN ('out','transfer_out')), 0) AS out_amt,
               coalesce((SELECT sum(coalesce(cm.computed_amount - cm.posted_amount, 0)) FROM _c3_moves cm
                         WHERE cm.warehouse = s.warehouse AND cm.item_code = s.item_code AND cm.account = s.account
                           AND cm.move_date >= p_from AND cm.move_date <= p_to
                           AND cm.direction IN ('out','transfer_out','transfer_in') AND cm.computed_amount IS NOT NULL), 0) AS diff_amt,
               coalesce((SELECT bool_or(cm.provisional) FROM _c3_moves cm
                         WHERE cm.warehouse = s.warehouse AND cm.item_code = s.item_code AND cm.account = s.account
                           AND cm.move_date >= p_from AND cm.move_date <= p_to), false) AS is_prov,
               (SELECT cm.closing_qty FROM _c3_moves cm
                WHERE cm.warehouse = s.warehouse AND cm.item_code = s.item_code AND cm.account = s.account
                  AND cm.move_date <= p_to ORDER BY cm.move_date DESC, cm.seq DESC LIMIT 1) AS last_qty,
               (SELECT cm.closing_amount FROM _c3_moves cm
                WHERE cm.warehouse = s.warehouse AND cm.item_code = s.item_code AND cm.account = s.account
                  AND cm.move_date <= p_to ORDER BY cm.move_date DESC, cm.seq DESC LIMIT 1) AS last_amt
        FROM distinct_scopes s
        LEFT JOIN portal_v2.item i ON i.mst = p_mst AND i.code = s.item_code
        LEFT JOIN portal_v2.item_opening o ON o.mst = p_mst AND o.year = p_year AND o.warehouse = s.warehouse
            AND o.item_id = i.id AND o.account = s.account AND o.confirmed
    )
    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'warehouse', sc.warehouse,
        'itemId', sc.item_id,
        'itemCode', sc.item_code,
        'itemName', sc.item_name,
        'account', sc.account,
        'openingQty', trim_scale(sc.open_qty)::text,
        'openingAmount', trim_scale(round(sc.open_amt, 0))::text,
        'inQty', trim_scale(sc.in_qty)::text,
        'inAmount', trim_scale(round(sc.in_amt, 0))::text,
        'outQty', trim_scale(sc.out_qty)::text,
        'outAmount', trim_scale(round(sc.out_amt, 0))::text,
        'closingQty', trim_scale(coalesce(sc.last_qty, sc.open_qty + sc.in_qty - sc.out_qty))::text,
        'closingAmount', trim_scale(round(coalesce(sc.last_amt, sc.open_amt + sc.in_amt - sc.out_amt), 0))::text,
        'unitCost', CASE WHEN coalesce(sc.last_qty, sc.open_qty + sc.in_qty - sc.out_qty) > 0
                         THEN trim_scale(round(coalesce(sc.last_amt, sc.open_amt + sc.in_amt - sc.out_amt)
                                               / coalesce(sc.last_qty, sc.open_qty + sc.in_qty - sc.out_qty), 12))::text END,
        'diffAmount', trim_scale(round(sc.diff_amt, 0))::text,
        'provisional', sc.is_prov,
        'costStatus', CASE WHEN sc.is_prov THEN 'provisional' ELSE 'official' END
    ) ORDER BY sc.warehouse COLLATE "C", sc.item_code COLLATE "C", sc.account COLLATE "C"), '[]'::jsonb)
    INTO v_scope_rows
    FROM scope_calc sc;

    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'movementId', m.line_id,
        'voucherId', m.voucher_id,
        'voucherNumber', coalesce(h.kyhieu_ct, m.voucher_id),
        'lineId', m.line_id,
        'date', m.move_date::text,
        'moveDate', m.move_date::text,
        'direction', m.direction,
        'warehouse', m.warehouse,
        'itemId', coalesce(i.id::text, ''),
        'itemCode', m.item_code,
        'account', m.account,
        'qty', trim_scale(m.qty)::text,
        'unitCost', CASE WHEN m.computed_unit IS NOT NULL THEN trim_scale(m.computed_unit)::text END,
        'amount', CASE WHEN m.computed_amount IS NOT NULL THEN trim_scale(m.computed_amount)::text ELSE trim_scale(coalesce(m.amount, 0))::text END,
        'computedAmount', CASE WHEN m.computed_amount IS NOT NULL THEN trim_scale(m.computed_amount)::text END,
        'postedAmount', trim_scale(m.posted_amount)::text,
        'deltaAmount', CASE WHEN m.computed_amount IS NOT NULL THEN trim_scale(m.computed_amount - m.posted_amount)::text END,
        'closingQty', trim_scale(m.closing_qty)::text,
        'closingAmount', trim_scale(m.closing_amount)::text,
        'provisional', m.provisional,
        'status', CASE WHEN m.provisional THEN 'provisional' ELSE 'official' END
    ) ORDER BY m.move_date, m.seq), '[]'::jsonb),
    coalesce(sum(m.qty) FILTER (WHERE m.direction IN ('in','transfer_in')), 0),
    coalesce(sum(m.qty) FILTER (WHERE m.direction IN ('out','transfer_out')), 0),
    coalesce(sum(m.computed_amount) FILTER (WHERE m.direction IN ('out','transfer_out')), 0),
    coalesce(sum(m.computed_amount - m.posted_amount) FILTER (WHERE m.direction IN ('out','transfer_out','transfer_in') AND m.computed_amount IS NOT NULL), 0),
    count(*) FILTER (WHERE m.provisional)
    INTO v_rows, v_total_in_qty, v_total_out_qty, v_total_out_amt, v_total_delta, v_prov_count
    FROM _c3_moves m
    LEFT JOIN public.tblchungtu_hdr h ON h.mst = p_mst AND h.id = m.voucher_id
    LEFT JOIN portal_v2.item i ON i.mst = p_mst AND i.code = m.item_code
    WHERE m.move_date >= p_from AND m.move_date <= p_to;

    -- Collect delta postings for outgoing/transfer lines (QA-09 contract)
    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'date', m.move_date::text,
        'voucherId', m.voucher_id,
        'voucherNumber', coalesce(h.kyhieu_ct, m.voucher_id),
        'lineId', m.line_id,
        'warehouse', m.warehouse,
        'itemCode', m.item_code,
        'account', m.account,
        'debit', CASE WHEN m.direction = 'out' THEN '632' ELSE m.account END,
        'credit', m.account,
        'debitAccount', CASE WHEN m.direction = 'out' THEN '632' ELSE m.account END,
        'creditAccount', m.account,
        'amount', trim_scale(m.computed_amount)::text,
        'postedAmount', trim_scale(m.posted_amount)::text,
        'deltaAmount', trim_scale(m.computed_amount - m.posted_amount)::text,
        'description', format('Cập nhật giá vốn %s kho %s (%s)', m.item_code, m.warehouse, coalesce(h.kyhieu_ct, m.voucher_id))
    ) ORDER BY m.move_date, m.seq), '[]'::jsonb)
    INTO v_postings
    FROM _c3_moves m
    LEFT JOIN public.tblchungtu_hdr h ON h.mst = p_mst AND h.id = m.voucher_id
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
            'scopeCount', jsonb_array_length(v_scope_rows),
            'movementCount', jsonb_array_length(v_rows),
            'postingCount', jsonb_array_length(v_postings),
            'totalDiffAmount', trim_scale(v_total_delta)::text,
            'totalDelta', trim_scale(v_total_delta)::text,
            'totalInQty', trim_scale(v_total_in_qty)::text,
            'totalOutQty', trim_scale(v_total_out_qty)::text,
            'totalOutAmount', trim_scale(v_total_out_amt)::text,
            'provisionalCount', v_prov_count,
            'blockerCount', jsonb_array_length(v_blockers),
            'rowCount', jsonb_array_length(v_rows)
        ),
        'affectedScopes', v_affected,
        'scopeRows', v_scope_rows,
        'rows', v_rows,
        'postings', v_postings,
        'blockers', v_blockers
    );
END $$;

-- SPEC §5 / GV03: a change in year p_year reaches the opening number of the next year, or blocks the run (UAT-9 BUG-02).
-- A next-year opening equal to the closing this year had before the recalculation (the last applied run, or the books as
-- they stand) is the carried number and follows the new closing. Any other value was entered by hand and is never
-- overwritten. A closed or locked next year rejects the change.
CREATE OR REPLACE FUNCTION portal_v2.next_year_carry(
    p_mst text, p_year integer, p_from date, p_to date, p_calc jsonb, p_uid text
) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    v_next integer := p_year + 1;
    v_items text[];
    v_whs text[];
    v_full jsonb;
    v_impacts jsonb := '[]'::jsonb;
    v_blockers jsonb := '[]'::jsonb;
    v_locked boolean;
    v_partial boolean;
    s record;
    v_row jsonb;
    v_next_row record;
    v_prior record;
    v_books record;
    v_new_qty numeric;
    v_new_amt numeric;
    v_changed boolean;
    v_dirty boolean;
    v_carried boolean;
    v_state text;
    v_code text;
    v_message text;
BEGIN
    SELECT array_agg(DISTINCT a->>'itemCode'), array_agg(DISTINCT a->>'warehouse')
    INTO v_items, v_whs FROM jsonb_array_elements(p_calc->'affectedScopes') a;

    IF v_items IS NULL OR NOT (
        EXISTS (SELECT 1 FROM portal_v2.item_opening o JOIN portal_v2.item i ON i.mst = o.mst AND i.id = o.item_id
                WHERE o.mst = p_mst AND o.year = v_next AND i.code = ANY(v_items))
        OR EXISTS (SELECT 1 FROM public.tbldmvattu_hanghoa t
                   WHERE t.mst = p_mst AND t.nam = v_next AND t.ma_vattu = ANY(v_items))) THEN
        RETURN jsonb_build_object('impacts', v_impacts, 'blockers', v_blockers);
    END IF;

    -- The number to carry is the closing at 31/12, over every warehouse the movements reach.
    v_full := portal_v2.compute_stock_cost(p_mst, p_year, make_date(p_year, 1, 1), make_date(p_year, 12, 31),
        v_whs, v_items, p_uid, false);
    v_locked := portal_v2.year_has_closed_period(p_mst, v_next)
        OR EXISTS (SELECT 1 FROM portal_v2.opening_lock WHERE mst = p_mst AND year IN (v_next, 0));
    -- Amounts outside the chosen range would be carried without being posted.
    v_partial := EXISTS (SELECT 1 FROM jsonb_array_elements(v_full->'rows') r
        WHERE ((r->>'moveDate')::date > p_to OR (r->>'moveDate')::date < p_from)
          AND coalesce((r->>'deltaAmount')::numeric, 0) <> 0);

    FOR s IN
        SELECT a->>'warehouse' AS warehouse, a->>'itemCode' AS item_code, a->>'account' AS account
        FROM jsonb_array_elements(v_full->'affectedScopes') a
        ORDER BY (a->>'warehouse') COLLATE "C", (a->>'itemCode') COLLATE "C", (a->>'account') COLLATE "C"
    LOOP
        SELECT o.qty, o.amount, true AS card INTO v_next_row
        FROM portal_v2.item_opening o JOIN portal_v2.item i ON i.mst = o.mst AND i.id = o.item_id
        WHERE o.mst = p_mst AND o.year = v_next AND o.warehouse = s.warehouse AND i.code = s.item_code
          AND o.account = s.account;
        IF NOT FOUND THEN
            -- Old catalogue opening of an item without a card: compared, never written (F-07).
            SELECT sum(coalesce(t.luong_dau_ky, 0))::numeric AS qty, sum(coalesce(t.gia_tri_dau_ky, 0))::numeric AS amount,
                   false AS card INTO v_next_row
            FROM public.tbldmvattu_hanghoa t
            WHERE t.mst = p_mst AND t.nam = v_next AND t.ma_kho = s.warehouse AND t.ma_vattu = s.item_code
              AND t.sohieutk = s.account
              AND NOT EXISTS (SELECT 1 FROM portal_v2.item c WHERE c.mst = p_mst AND c.code = s.item_code)
            HAVING count(*) > 0;
            CONTINUE WHEN NOT FOUND;
        END IF;

        SELECT x INTO v_row FROM jsonb_array_elements(v_full->'scopeRows') x
        WHERE x->>'warehouse' = s.warehouse AND x->>'itemCode' = s.item_code AND x->>'account' = s.account;
        CONTINUE WHEN v_row IS NULL;

        -- The books as they stand: opening plus what is posted today.
        SELECT (v_row->>'openingQty')::numeric + coalesce(sum(CASE
                       WHEN r->>'direction' IN ('in', 'transfer_in') THEN (r->>'qty')::numeric
                       WHEN r->>'direction' IN ('out', 'transfer_out') THEN -(r->>'qty')::numeric ELSE 0 END), 0) AS qty,
               (v_row->>'openingAmount')::numeric + coalesce(sum(CASE
                       WHEN r->>'direction' IN ('out', 'transfer_out') THEN -(r->>'postedAmount')::numeric
                       ELSE (r->>'postedAmount')::numeric END), 0) AS amount,
               bool_or(coalesce((r->>'provisional')::boolean, false) OR r->>'closingQty' IS NULL) AS unknown
        INTO v_books
        FROM jsonb_array_elements(v_full->'rows') r
        WHERE r->>'warehouse' = s.warehouse AND r->>'itemCode' = s.item_code AND r->>'account' = s.account;

        v_new_qty := (v_row->>'closingQty')::numeric;
        v_new_amt := (v_row->>'closingAmount')::numeric;
        IF coalesce(v_books.unknown, false) THEN
            -- A provisional or unvalued line already blocks this run.
            CONTINUE WHEN jsonb_array_length(p_calc->'blockers') > 0;
        ELSIF v_next_row.qty = v_new_qty AND round(v_next_row.amount) = round(v_new_amt) THEN
            CONTINUE;
        END IF;

        SELECT (x->>'closingQty')::numeric AS qty, (x->>'closingAmount')::numeric AS amount INTO v_prior
        FROM portal_v2.cost_run c CROSS JOIN LATERAL jsonb_array_elements(c.scope_rows) x
        WHERE c.mst = p_mst AND c.year = p_year AND c.state = 'applied'
          AND x->>'warehouse' = s.warehouse AND x->>'itemCode' = s.item_code AND x->>'account' = s.account
        ORDER BY c.applied_at DESC LIMIT 1;

        v_dirty := EXISTS (SELECT 1 FROM portal_v2.cost_dirty d WHERE d.mst = p_mst AND d.year = p_year
            AND d.warehouse = s.warehouse AND d.item_code = s.item_code AND d.account IN ('', s.account));
        v_changed := v_new_qty <> v_books.qty OR round(v_new_amt) <> round(v_books.amount)
            OR (v_dirty AND (v_prior.qty IS NULL OR v_new_qty <> v_prior.qty OR round(v_new_amt) <> round(v_prior.amount)));
        CONTINUE WHEN NOT coalesce(v_changed, true);

        v_carried := (v_next_row.qty = v_books.qty AND round(v_next_row.amount) = round(v_books.amount))
            OR (v_next_row.qty = v_prior.qty AND round(v_next_row.amount) = round(v_prior.amount));
        IF v_locked THEN
            v_state := 'locked';
            v_code := 'next_year_locked';
            v_message := format('Năm %s đã khóa kỳ hoặc chốt tồn đầu nên không cập nhật được số chuyển của vật tư %s kho %s.',
                v_next, s.item_code, s.warehouse);
        ELSIF NOT coalesce(v_books.unknown, false) AND v_next_row.card AND coalesce(v_carried, false) THEN
            v_state := 'update';
            v_code := CASE WHEN v_partial THEN 'next_year_needs_full_year' END;
            v_message := format('Chọn tính đến ngày 31/12/%s để cập nhật tồn đầu năm %s của vật tư %s kho %s.',
                p_year, v_next, s.item_code, s.warehouse);
        ELSE
            v_state := 'conflict';
            v_code := 'next_year_opening_conflict';
            v_message := format('Tồn đầu năm %s của vật tư %s kho %s TK %s khác số chuyển từ năm %s. Sửa tồn đầu năm %s rồi xem trước lại.',
                v_next, s.item_code, s.warehouse, s.account, p_year, v_next);
        END IF;

        v_impacts := v_impacts || jsonb_build_object(
            'warehouse', s.warehouse, 'itemCode', s.item_code, 'account', s.account, 'year', v_next,
            'oldQty', trim_scale(v_next_row.qty)::text, 'oldAmount', trim_scale(v_next_row.amount)::text,
            'newQty', trim_scale(v_new_qty)::text, 'newAmount', trim_scale(v_new_amt)::text, 'state', v_state);
        IF v_code IS NOT NULL THEN
            v_blockers := v_blockers || jsonb_build_object('code', v_code, 'warehouse', s.warehouse,
                'itemCode', s.item_code, 'account', s.account, 'message', v_message);
        END IF;
    END LOOP;

    RETURN jsonb_build_object('impacts', v_impacts, 'blockers', v_blockers);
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
    v_calc := jsonb_set(v_calc, '{blockers}', (v_calc->'blockers') || (v_carry->'blockers'));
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
    v_carries boolean;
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
        v_changed AS "changedCount", v_run_id::text AS "historyId";
END $$;

-- GET /api/portal/stock/cost-runs/{id}
CREATE OR REPLACE PROCEDURE portal_v2.cost_read_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_run_id uuid := (p->>'id')::uuid;
    v_page integer := greatest(1, coalesce((p->>'page')::integer, 1));
    v_size integer := greatest(1, least(100, coalesce((p->>'size')::integer, 30)));
    v_run portal_v2.cost_run%rowtype;
    v_scope jsonb;
    v_movements jsonb;
    v_paged_rows jsonb;
    v_total_rows integer;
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
        'movementId', r.line_id, 'voucherId', r.voucher_id,
        'voucherNumber', coalesce(h.kyhieu_ct, r.voucher_id),
        'lineId', r.line_id, 'date', r.move_date::text, 'moveDate', r.move_date::text,
        'direction', r.direction, 'warehouse', r.warehouse,
        'itemId', coalesce(i.id::text, ''), 'itemCode', r.item_code, 'account', r.account,
        'qty', trim_scale(r.qty)::text,
        'unitCost', CASE WHEN r.unit_cost IS NOT NULL THEN trim_scale(r.unit_cost)::text END,
        'amount', CASE WHEN r.computed_amount IS NOT NULL THEN trim_scale(r.computed_amount)::text ELSE trim_scale(r.posted_amount)::text END,
        'computedAmount', CASE WHEN r.computed_amount IS NOT NULL THEN trim_scale(r.computed_amount)::text END,
        'postedAmount', trim_scale(r.posted_amount)::text,
        'deltaAmount', trim_scale(r.delta_amount)::text,
        'closingQty', trim_scale(r.closing_qty)::text,
        'closingAmount', trim_scale(r.closing_amount)::text,
        'provisional', r.provisional, 'status', r.status
    ) ORDER BY r.id), '[]'::jsonb)
    INTO v_movements
    FROM portal_v2.cost_result r
    LEFT JOIN public.tblchungtu_hdr h ON h.mst = r.mst AND h.id = r.voucher_id
    LEFT JOIN portal_v2.item i ON i.mst = r.mst AND i.code = r.item_code
    WHERE r.run_id = v_run_id;

    v_total_rows := jsonb_array_length(coalesce(v_run.scope_rows, '[]'::jsonb));
    SELECT coalesce(jsonb_agg(val ORDER BY ord), '[]'::jsonb) INTO v_paged_rows
    FROM (
        SELECT val, ord
        FROM jsonb_array_elements(coalesce(v_run.scope_rows, '[]'::jsonb)) WITH ORDINALITY AS t(val, ord)
        ORDER BY ord
        LIMIT v_size OFFSET (v_page - 1) * v_size
    ) s;

    OPEN p_result FOR SELECT v_run.id::text AS id, v_run.state, v_run.version,
        v_run.source_version AS "sourceVersion", v_run.expires_at AS "expiresAt",
        v_page AS page, v_size AS size, v_total_rows AS "totalRows",
        v_run.summary, v_run.affected_scopes AS "affectedScopes",
        v_paged_rows AS rows, v_movements AS movements, v_run.postings, v_run.blockers,
        coalesce(v_run.summary->'nextYearImpacts', '[]'::jsonb) AS "nextYearImpacts";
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
            JOIN portal_v2.cost_run cr ON cr.id = cp.run_id
            WHERE cp.mst = p_mst AND cp.year = v_year AND cr.to_date <= v_month_end
        ) rec
        WHERE rec.sub_net <> rec.gl_net
    ) THEN
        v_issues := v_issues || jsonb_build_object(
            'code', 'cost_recalc_required', 'count', 1,
            'message', 'Phát hiện chênh lệch giữa sổ chi tiết giá vốn và Sổ cái TK 632, cần tính và đối soát lại trước khi khóa kỳ.');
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

-- QA-09 (GV02): Inventory NXT report with quantities, values, unit cost, and provisional status
CREATE OR REPLACE FUNCTION portal_v2.inventory_rows_v2(p_mst text, p_from date, p_to date)
RETURNS TABLE(
    code text, name text, warehouse text,
    opening_qty numeric, incoming numeric, outgoing numeric, closing_qty numeric, on_hand numeric,
    opening_amount numeric, incoming_amount numeric, outgoing_amount numeric, closing_amount numeric,
    unit_cost numeric, cost_status text, provisional boolean
) LANGUAGE sql STABLE AS $$
    WITH year_start AS (
        SELECT make_date(extract(year FROM p_from)::integer, 1, 1) AS ys,
               extract(year FROM p_from)::integer AS yr
    ), moves AS (
        SELECT ma_vattu AS code, ten_vattu AS name, tk_no_ma_kho AS warehouse,
               ngay_ct::date AS d, coalesce(soluong, 0) AS qty, coalesce(thanh_tien, 0) AS amt, false AS is_out
        FROM public.tblchungtu_dtl_nhapvattu n, year_start y
        WHERE n.mst = p_mst AND n.ngay_ct::date >= y.ys AND n.ngay_ct::date <= p_to
        UNION ALL
        SELECT ma_vattu AS code, ten_vattu AS name, tk_co_ma_kho AS warehouse,
               ngay_ct::date AS d, coalesce(soluong, 0) AS qty, coalesce(thanh_tien, 0) AS amt, true AS is_out
        FROM public.tblchungtu_dtl_xuatvattu x, year_start y
        WHERE x.mst = p_mst AND x.ngay_ct::date >= y.ys AND x.ngay_ct::date <= p_to
    ), flows AS (
        SELECT m.code, max(m.name) AS name, m.warehouse,
               coalesce(sum(CASE WHEN NOT m.is_out THEN m.qty ELSE -m.qty END) FILTER (WHERE m.d < p_from), 0) AS prior_qty,
               coalesce(sum(CASE WHEN NOT m.is_out THEN m.amt ELSE -m.amt END) FILTER (WHERE m.d < p_from), 0) AS prior_amt,
               coalesce(sum(m.qty) FILTER (WHERE m.d >= p_from AND NOT m.is_out), 0) AS in_qty,
               coalesce(sum(m.amt) FILTER (WHERE m.d >= p_from AND NOT m.is_out), 0) AS in_amt,
               coalesce(sum(m.qty) FILTER (WHERE m.d >= p_from AND m.is_out), 0) AS out_qty,
               coalesce(sum(m.amt) FILTER (WHERE m.d >= p_from AND m.is_out), 0) AS out_amt
        FROM moves m
        GROUP BY m.code, m.warehouse
    ), new_opening AS (
        SELECT i.code, o.warehouse, max(i.name) AS name, sum(o.qty) AS qty, sum(o.amount) AS amt
        FROM portal_v2.item_opening o
        JOIN portal_v2.item i ON i.mst = o.mst AND i.id = o.item_id
        CROSS JOIN year_start y
        WHERE o.mst = p_mst AND o.year = y.yr AND o.confirmed
        GROUP BY i.code, o.warehouse
    ), legacy_opening AS (
        SELECT t.ma_vattu AS code, t.ma_kho AS warehouse, max(t.ten_vattu) AS name,
               sum(coalesce(t.luong_dau_ky, 0)) AS qty, sum(coalesce(t.gia_tri_dau_ky, 0)) AS amt
        FROM public.tbldmvattu_hanghoa t CROSS JOIN year_start y
        WHERE t.mst = p_mst AND t.nam::text = y.yr::text
          AND NOT EXISTS (SELECT 1 FROM new_opening n WHERE n.code = t.ma_vattu AND n.warehouse = t.ma_kho)
        GROUP BY t.ma_vattu, t.ma_kho
    ), opening AS (
        SELECT * FROM new_opening UNION ALL SELECT * FROM legacy_opening
    ), combined AS (
        SELECT coalesce(o.code, f.code)::text AS code,
               coalesce(o.name, f.name)::text AS name,
               coalesce(o.warehouse, f.warehouse)::text AS warehouse,
               o.qty + coalesce(f.prior_qty, 0) AS open_qty,
               coalesce(f.in_qty, 0) AS in_qty,
               coalesce(f.out_qty, 0) AS out_qty,
               o.qty + coalesce(f.prior_qty, 0) + coalesce(f.in_qty, 0) - coalesce(f.out_qty, 0) AS close_qty,
               coalesce(o.qty, 0) + coalesce(f.prior_qty, 0) + coalesce(f.in_qty, 0) - coalesce(f.out_qty, 0) AS on_hand_qty,
               o.amt + coalesce(f.prior_amt, 0) AS open_amt,
               coalesce(f.in_amt, 0) AS in_amt,
               coalesce(f.out_amt, 0) AS out_amt,
               o.amt + coalesce(f.prior_amt, 0) + coalesce(f.in_amt, 0) - coalesce(f.out_amt, 0) AS close_amt,
               (o.qty IS NULL
                OR EXISTS (SELECT 1 FROM portal_v2.cost_dirty d CROSS JOIN year_start y
                        WHERE d.mst = p_mst AND d.year = y.yr
                          AND d.warehouse = coalesce(o.warehouse, f.warehouse)
                          AND d.item_code = coalesce(o.code, f.code) AND d.dirty_from <= p_to)
                OR EXISTS (SELECT 1 FROM portal_v2.stock_movement sm CROSS JOIN year_start y
                           WHERE sm.mst = p_mst AND sm.year = y.yr
                             AND sm.warehouse = coalesce(o.warehouse, f.warehouse)
                             AND sm.item_code = coalesce(o.code, f.code)
                             AND sm.move_date <= p_to AND sm.provisional)
                OR (coalesce(f.out_qty, 0) > 0 AND coalesce(f.out_amt, 0) = 0)) AS is_prov
        FROM opening o FULL JOIN flows f ON o.code = f.code AND o.warehouse = f.warehouse
    )
    SELECT c.code, c.name, c.warehouse,
           c.open_qty, c.in_qty, c.out_qty, c.close_qty, c.on_hand_qty AS on_hand,
           round(c.open_amt, 0), round(c.in_amt, 0), round(c.out_amt, 0), round(c.close_amt, 0),
           CASE WHEN c.close_qty > 0 THEN round(c.close_amt / c.close_qty, 6) ELSE NULL END AS unit_cost,
           CASE WHEN c.is_prov THEN 'provisional' ELSE 'official' END AS cost_status,
           c.is_prov AS provisional
    FROM combined c;
$$;

REVOKE EXECUTE ON FUNCTION portal_v2.user_can_access_warehouse(text,text,text,boolean),
    portal_v2.cost_source_version(text,integer,date),
    portal_v2.compute_stock_cost(text,integer,date,date,text[],text[],text,boolean),
    portal_v2.cost_close_check(text,date),
    portal_v2.next_year_carry(text,integer,date,date,jsonb,text),
    portal_v2.inventory_rows_v2(text,date,date) FROM PUBLIC;
REVOKE EXECUTE ON PROCEDURE portal_v2.cost_reference_v1(text,refcursor),
    portal_v2.cost_preview_v1(text,refcursor),
    portal_v2.cost_apply_v1(text,refcursor),
    portal_v2.cost_read_v1(text,refcursor),
    portal_v2.cost_close_check_v1(text,refcursor) FROM PUBLIC;
COMMIT;
