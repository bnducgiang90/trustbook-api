-- FINAL / TASK-FINAL-BE (REVIEW-ITEM38 C1): old catalogue openings are used for the stated year only,
-- and editing one after a preview makes the preview stale. TASK-REVIEW-NAMES: a row reports the opening the
-- calculation started from, and a row that could not be valued has no unit cost and no status. Both functions
-- copied from portal-ba1712-c3-v1.sql with those changes only. Signatures, and therefore grants, are unchanged.
BEGIN;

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
                  WHERE d.mst = p_mst AND d.year = p_year), ''),
        -- Old catalogue openings (codes without an item card), every year: compute_stock_cost reads them.
        coalesce((SELECT string_agg(concat_ws(':', t.ma_kho, t.ma_vattu, t.sohieutk, t.ma_nhom, coalesce(t.nam::text, '-'),
                  coalesce(t.luong_dau_ky::text, '-'), coalesce(t.gia_tri_dau_ky::text, '-')), ';'
                  ORDER BY t.ma_kho, t.ma_vattu, t.sohieutk, t.ma_nhom)
                  FROM public.tbldmvattu_hanghoa t
                  WHERE t.mst = p_mst AND NOT EXISTS (SELECT 1 FROM portal_v2.item i WHERE i.mst = t.mst AND i.code = t.ma_vattu)), '')
    ));
$$;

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
    v_old_card boolean;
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
        open_qty numeric(20,6),
        open_amt numeric(20,2),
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
        v_old_card := false;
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
                -- An old card is the opening of one year only: every row of this stock must state that year.
                -- A row without a year would otherwise be the opening of every year (REVIEW-ITEM38 C1).
                SELECT coalesce(sum(luong_dau_ky), 0), coalesce(sum(gia_tri_dau_ky), 0),
                       count(*) > 0 AND bool_and(nam IS NOT DISTINCT FROM p_year), count(*) > 0
                INTO v_opening_qty, v_opening_amt, v_has_opening, v_old_card
                FROM public.tbldmvattu_hanghoa
                WHERE mst = p_mst AND ma_kho = v_scope.warehouse AND ma_vattu = v_scope.item_code
                  AND sohieutk = v_scope.account;
            END IF;
        END IF;

        IF NOT v_has_opening THEN
            v_blockers := v_blockers || jsonb_build_object(
                'code', 'opening_missing', 'warehouse', v_scope.warehouse,
                'itemCode', v_scope.item_code, 'account', v_scope.account,
                'message', format('Chưa xác nhận tồn đầu kỳ năm %s cho vật tư %s kho %s TK %s.',
                    p_year, v_scope.item_code, v_scope.warehouse, v_scope.account)
                    -- Old cards are declared on the catalogue screen, not on the opening screen.
                    || CASE WHEN v_old_card THEN format(' Vào Quản lý vật tư, sửa thẻ của mã này ở kho %s: chọn Năm %s, nhập Lượng đầu kỳ và Giá trị đầu kỳ.', v_scope.warehouse, p_year) ELSE '' END);
            UPDATE _c3_moves SET resolved = true
            WHERE warehouse = v_scope.warehouse AND item_code = v_scope.item_code AND account = v_scope.account;
            CONTINUE;
        END IF;

        INSERT INTO _c3_scopes(warehouse, item_code, account, cur_qty, cur_amt, last_cost, open_qty, open_amt)
        VALUES (v_scope.warehouse, v_scope.item_code, v_scope.account, v_opening_qty, v_opening_amt,
                CASE WHEN v_opening_qty > 0 THEN round(v_opening_amt / v_opening_qty, 12) END,
                v_opening_qty, v_opening_amt);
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
               coalesce(o.open_qty, 0)
                   + coalesce((SELECT sum(CASE WHEN pm.direction IN ('in','transfer_in') THEN pm.qty ELSE -pm.qty END)
                               FROM _c3_moves pm
                               WHERE pm.warehouse = s.warehouse AND pm.item_code = s.item_code AND pm.account = s.account
                                 AND pm.move_date < p_from), 0) AS open_qty,
               coalesce(o.open_amt, 0)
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
                  AND cm.move_date <= p_to ORDER BY cm.move_date DESC, cm.seq DESC LIMIT 1) AS last_amt,
               -- A movement left without a balance: no opening, or a source that could not be valued.
               EXISTS (SELECT 1 FROM _c3_moves cm
                WHERE cm.warehouse = s.warehouse AND cm.item_code = s.item_code AND cm.account = s.account
                  AND cm.closing_qty IS NULL) AS unvalued
        FROM distinct_scopes s
        LEFT JOIN portal_v2.item i ON i.mst = p_mst AND i.code = s.item_code
        -- Portal cards and old catalogue cards alike; no row for a stock without an opening.
        LEFT JOIN _c3_scopes o ON o.warehouse = s.warehouse AND o.item_code = s.item_code AND o.account = s.account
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
        'unitCost', CASE WHEN NOT sc.unvalued AND coalesce(sc.last_qty, sc.open_qty + sc.in_qty - sc.out_qty) > 0
                         THEN trim_scale(round(coalesce(sc.last_amt, sc.open_amt + sc.in_amt - sc.out_amt)
                                               / coalesce(sc.last_qty, sc.open_qty + sc.in_qty - sc.out_qty), 12))::text END,
        'diffAmount', trim_scale(round(sc.diff_amt, 0))::text,
        'provisional', sc.is_prov,
        'costStatus', CASE WHEN sc.unvalued THEN NULL WHEN sc.is_prov THEN 'provisional' ELSE 'official' END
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
        'status', CASE WHEN m.closing_qty IS NULL THEN NULL WHEN m.provisional THEN 'provisional' ELSE 'official' END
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

COMMIT;
