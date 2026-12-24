-- Undoes portal-ba1712-item-legacy-v1.sql: item_search_v1 goes back to portal-ba1712-fixa-v1.sql and item_create_v1
-- to portal-ba1712-c2-v1.sql. No data is changed: cards made meanwhile stay. Re-runnable.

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

CREATE OR REPLACE PROCEDURE portal_v2.item_create_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_code text := btrim(coalesce(p->>'code', ''));
    v_name text := btrim(coalesce(p->>'name', ''));
    v_group_text text := nullif(btrim(coalesce(p->>'groupId', '')), '');
    v_uom text := btrim(coalesce(p->>'uom', ''));
    v_req_id uuid := nullif(btrim(coalesce(p->>'requestId', '')), '')::uuid;
    v_accounts jsonb := coalesce(p->'accounts', '[]'::jsonb);
    v_group_id uuid;
    v_item portal_v2.item%rowtype;
    v_acc text;
    v_existing_id uuid;
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Thiếu ngữ cảnh đơn vị.');
    END IF;
    IF NOT EXISTS (SELECT 1 FROM portal_v2.unit_access WHERE mst = v_mst AND user_id = v_uid AND role = 'manager')
       AND NOT EXISTS (SELECT 1 FROM portal_v2.unit_permission WHERE mst = v_mst AND user_id = v_uid AND permission = 'item.write') THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Không có quyền thêm mới danh mục vật tư.');
    END IF;
    IF v_code = '' OR length(v_code) > 50 OR v_name = '' OR length(v_name) > 200
       OR v_uom = '' OR length(v_uom) > 50 OR v_group_text IS NULL OR v_req_id IS NULL THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Nhập đủ mã, tên, nhóm, đơn vị tính và mã yêu cầu hợp lệ.');
    END IF;
    IF jsonb_typeof(v_accounts) <> 'array' OR jsonb_array_length(v_accounts) = 0 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Chọn ít nhất một tài khoản kho hợp lệ cho vật tư.');
    END IF;

    -- Resolve groupId either as UUID or as group code within the same MST
    IF v_group_text ~ '^[0-9a-fA-F-]{36}$' THEN
        SELECT id INTO v_group_id FROM portal_v2.item_group WHERE mst = v_mst AND id = v_group_text::uuid AND active;
    ELSE
        SELECT id INTO v_group_id FROM portal_v2.item_group WHERE mst = v_mst AND code = v_group_text AND active;
    END IF;
    IF v_group_id IS NULL THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Nhóm vật tư không tồn tại trong đơn vị.');
    END IF;

    -- Validate all accounts exist in unit chart of accounts
    FOR v_acc IN SELECT btrim(value) FROM jsonb_array_elements_text(v_accounts) LOOP
        IF v_acc = '' OR NOT EXISTS (SELECT 1 FROM public.tbldmtaikhoan WHERE mst = v_mst AND sohieutk = v_acc AND trang_thai = 1) THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed', format('Tài khoản %s chưa mở trong sổ đơn vị.', v_acc));
        END IF;
    END LOOP;

    -- Lock on (mst, code) so concurrent requests serialize cleanly (WH03)
    PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'item_create', v_mst, v_code), 0));

    -- Idempotency check by (mst, request_id)
    SELECT * INTO v_item FROM portal_v2.item WHERE mst = v_mst AND request_id = v_req_id;
    IF FOUND THEN
        IF v_item.created_by = v_uid AND v_item.code = v_code AND v_item.name = v_name
           AND v_item.group_id = v_group_id AND v_item.uom = v_uom THEN
            OPEN p_result FOR SELECT v_item.id::text AS id, v_item.code, v_item.name, v_item.group_id::text AS "groupId",
                (SELECT g.code FROM portal_v2.item_group g WHERE g.id = v_item.group_id) AS "groupCode",
                (SELECT g.code FROM portal_v2.item_group g WHERE g.id = v_item.group_id) AS category,
                v_item.uom,
                (SELECT jsonb_agg(a.account ORDER BY a.account) FROM portal_v2.item_account a
                 WHERE a.mst = v_mst AND a.item_id = v_item.id) AS accounts,
                '0'::text AS available, false AS "openingKnown", v_item.version;
            RETURN;
        END IF;
        PERFORM portal_v2.fail('V0409', 'request_conflict', 'Mã yêu cầu đã dùng cho vật tư khác.');
    END IF;

    -- Check duplicate code within MST (exact string, leading zeros preserved: '1' != '01')
    SELECT * INTO v_item FROM portal_v2.item WHERE mst = v_mst AND code = v_code;
    IF FOUND THEN
        RAISE EXCEPTION USING ERRCODE = 'V0409',
            MESSAGE = format('Mã vật tư %s đã tồn tại trong đơn vị.', v_code),
            DETAIL = jsonb_build_object(
                'code', 'item_exists',
                'existingId', v_item.id::text,
                'existing', jsonb_build_object(
                    'id', v_item.id::text,
                    'code', v_item.code,
                    'name', v_item.name,
                    'groupId', v_item.group_id::text,
                    'groupCode', (SELECT g.code FROM portal_v2.item_group g WHERE g.id = v_item.group_id),
                    'category', (SELECT g.code FROM portal_v2.item_group g WHERE g.id = v_item.group_id),
                    'uom', v_item.uom,
                    'accounts', coalesce((SELECT jsonb_agg(a.account ORDER BY a.account)
                                          FROM portal_v2.item_account a
                                          WHERE a.mst = v_mst AND a.item_id = v_item.id), '[]'::jsonb)
                )
            )::text;
    END IF;

    INSERT INTO portal_v2.item(mst, code, name, group_id, uom, active, version, request_id, created_by)
    VALUES (v_mst, v_code, v_name, v_group_id, v_uom, true, 1, v_req_id, v_uid)
    RETURNING * INTO v_item;

    FOR v_acc IN SELECT DISTINCT btrim(value) FROM jsonb_array_elements_text(v_accounts) LOOP
        INSERT INTO portal_v2.item_account(mst, item_id, account) VALUES (v_mst, v_item.id, v_acc) ON CONFLICT DO NOTHING;
    END LOOP;

    -- Note: Quick-add NEVER creates or overwrites item_opening (SPEC §4).
    OPEN p_result FOR SELECT v_item.id::text AS id, v_item.code, v_item.name, v_item.group_id::text AS "groupId",
        (SELECT g.code FROM portal_v2.item_group g WHERE g.id = v_item.group_id) AS "groupCode",
        (SELECT g.code FROM portal_v2.item_group g WHERE g.id = v_item.group_id) AS category,
        v_item.uom,
        (SELECT jsonb_agg(a.account ORDER BY a.account) FROM portal_v2.item_account a
         WHERE a.mst = v_mst AND a.item_id = v_item.id) AS accounts,
        '0'::text AS available, false AS "openingKnown", v_item.version;
END $$;
