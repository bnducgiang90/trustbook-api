-- FEAT-BA-1712 FIX-B: opening figures of asset cards are only for assets owned before the books started. They are
-- typed in the first year of the books while its openings are not locked; a later purchase has an empty card and
-- gets its value from the asset increase voucher. Run after portal-ba1712-fixb-v1.sql. Rerunnable.
BEGIN;

CREATE OR REPLACE FUNCTION portal_v2.refuse_asset_figures(p_mst text) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    v_first integer := portal_v2.unit_first_year(p_mst);
BEGIN
    IF v_first IS NULL THEN
        PERFORM portal_v2.refuse_shared_opening(p_mst);
    END IF;
    PERFORM portal_v2.fail('V0409', 'asset_new_card_figures', format(
        'Thẻ tài sản mới để trống nguyên giá, hao mòn, số lượng đầu kỳ và giá trị còn lại. '
        'Tài sản mua mới: lập chứng từ Tăng tài sản. Nếu đã ghi mua bằng chứng từ khác thì thay bằng chứng từ '
        'Tăng tài sản, kỳ đã khóa thì mở kỳ trước. Tài sản có từ trước khi ghi sổ: nhập ở năm %s khi số dư đầu kỳ chưa chốt.',
        v_first));
END $$;

-- The lock of the first year closes the figures of every card, on every write path. Locks of later years do not:
-- they cover their own stock only.
CREATE OR REPLACE FUNCTION portal_v2.asset_opening_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_mst text := coalesce(NEW.mst, OLD.mst);
    v_refused boolean;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM portal_v2.opening_lock l
                   WHERE l.mst = v_mst AND (l.year = 0 OR l.year = portal_v2.unit_first_year(v_mst))) THEN
        RETURN coalesce(NEW, OLD);
    END IF;
    IF TG_OP = 'INSERT' THEN
        -- An upsert of a stored card fires this before its update: the update is what gets judged.
        IF EXISTS (SELECT 1 FROM public.tbldmtaisan t
                   WHERE t.mst = NEW.mst AND t.sohieutk = NEW.sohieutk AND t.ma_kho = NEW.ma_kho
                     AND t.ma_nhom = NEW.ma_nhom AND t.ma_taisan = NEW.ma_taisan) THEN
            RETURN NEW;
        END IF;
        IF coalesce(NEW.nguyengia, 0) <> 0 OR coalesce(NEW.haomon_luyke, 0) <> 0
           OR coalesce(NEW.soluong_dauky, 0) <> 0 OR coalesce(NEW.giatri_conlai, 0) <> 0 THEN
            PERFORM portal_v2.refuse_asset_figures(v_mst);
        END IF;
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE' THEN
        v_refused := coalesce(NEW.nguyengia, 0) <> coalesce(OLD.nguyengia, 0)
            OR coalesce(NEW.haomon_luyke, 0) <> coalesce(OLD.haomon_luyke, 0)
            OR coalesce(NEW.giatri_conlai, 0) <> coalesce(OLD.giatri_conlai, 0)
            -- An old card may still get the quantity it never had.
            OR (coalesce(OLD.soluong_dauky, 0) <> 0 AND coalesce(NEW.soluong_dauky, 0) <> OLD.soluong_dauky);
    ELSE
        v_refused := coalesce(OLD.nguyengia, 0) <> 0 OR coalesce(OLD.haomon_luyke, 0) <> 0
            OR coalesce(OLD.giatri_conlai, 0) <> 0 OR coalesce(OLD.soluong_dauky, 0) <> 0;
    END IF;
    IF v_refused THEN
        PERFORM portal_v2.fail('V0409', 'opening_locked',
            'Số dư đầu kỳ đã chốt. Quản trị đơn vị cần mở lại số dư đầu kỳ trước khi sửa.');
    END IF;
    RETURN coalesce(NEW, OLD);
END $$;

DROP TRIGGER IF EXISTS opening_guard ON public.tbldmtaisan;
CREATE TRIGGER opening_guard BEFORE INSERT OR UPDATE OR DELETE ON public.tbldmtaisan
    FOR EACH ROW EXECUTE FUNCTION portal_v2.asset_opening_guard();

-- From portal-year-v1.sql. A new asset card of a later year carries no figure, the remaining value counts as one,
-- and an old card may still get its quantity.
CREATE OR REPLACE FUNCTION portal_v2.assert_shared_row(p_mst text, p_table text, p_row jsonb, p_partial boolean)
RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    v_id text := nullif(p_row->>'id', '');
    v_fields text[];
    v_field text;
    v_value numeric;
    v_old record;
    v_named boolean;
    v_found boolean := false;
    v_sent boolean;
BEGIN
    IF p_table = 'tbldmtaisan' THEN
        v_fields := ARRAY['nguyengia', 'haomon_luyke', 'soluong_dauky', 'giatri_conlai'];
        v_named := p_row->>'ma_taisan' IS NOT NULL;
    ELSIF p_table = 'tbldmtaikhoan_chitiet' THEN
        v_fields := ARRAY['du_no_dau_ky', 'du_co_dau_ky'];
        v_named := p_row->>'sohieutk' IS NOT NULL AND p_row->>'ma_chitiet' IS NOT NULL;
    ELSIF p_table = 'tbldmtaikhoan' THEN
        v_fields := ARRAY['du_no_dau_ky', 'du_co_dau_ky'];
        v_named := p_row->>'sohieutk' IS NOT NULL;
    ELSE
        RETURN;
    END IF;
    v_sent := EXISTS (SELECT 1 FROM unnest(v_fields) f WHERE p_row ? f);

    -- Every row the write could reach: the one the code names, and the one an id names when the table has ids.
    FOR v_old IN
        SELECT m.row_data, m.by_code FROM (
            SELECT to_jsonb(t) AS row_data, coalesce(t.sohieutk = p_row->>'sohieutk', false) AS by_code
            FROM public.tbldmtaikhoan t
            WHERE p_table = 'tbldmtaikhoan' AND t.mst = p_mst
              AND (t.sohieutk = p_row->>'sohieutk' OR to_jsonb(t)->>'id' = v_id)
            FOR UPDATE
        ) m
        UNION ALL
        SELECT m.row_data, m.by_code FROM (
            SELECT to_jsonb(t) AS row_data,
                   coalesce(t.sohieutk = p_row->>'sohieutk' AND t.ma_chitiet = p_row->>'ma_chitiet', false) AS by_code
            FROM public.tbldmtaikhoan_chitiet t
            WHERE p_table = 'tbldmtaikhoan_chitiet' AND t.mst = p_mst
              AND ((t.sohieutk = p_row->>'sohieutk' AND t.ma_chitiet = p_row->>'ma_chitiet') OR to_jsonb(t)->>'id' = v_id)
            FOR UPDATE
        ) m
        UNION ALL
        SELECT m.row_data, m.by_code FROM (
            SELECT to_jsonb(t) AS row_data, coalesce(t.ma_taisan = p_row->>'ma_taisan', false) AS by_code
            FROM public.tbldmtaisan t
            WHERE p_table = 'tbldmtaisan' AND t.mst = p_mst
              AND ((t.ma_taisan = p_row->>'ma_taisan'
                    AND (p_row->>'sohieutk' IS NULL OR t.sohieutk = p_row->>'sohieutk')
                    AND (p_row->>'ma_kho' IS NULL OR t.ma_kho = p_row->>'ma_kho')
                    AND (p_row->>'ma_nhom' IS NULL OR t.ma_nhom = p_row->>'ma_nhom'))
                   OR to_jsonb(t)->>'id' = v_id)
            FOR UPDATE
        ) m
    LOOP
        v_found := v_found OR v_old.by_code OR NOT v_named;
        FOREACH v_field IN ARRAY v_fields LOOP
            CONTINUE WHEN p_partial AND NOT p_row ? v_field;
            BEGIN
                v_value := coalesce(nullif(btrim(p_row->>v_field), '')::numeric, 0);
            EXCEPTION WHEN data_exception THEN
                PERFORM portal_v2.fail('V0400', 'validation_failed', 'Số dư đầu kỳ không hợp lệ.');
            END;
            CONTINUE WHEN v_field = 'soluong_dauky' AND coalesce((v_old.row_data->>v_field)::numeric, 0) = 0;
            IF v_value <> coalesce((v_old.row_data->>v_field)::numeric, 0) THEN
                PERFORM portal_v2.refuse_shared_opening(p_mst);
            END IF;
        END LOOP;
    END LOOP;

    IF v_found THEN
        RETURN;
    END IF;
    -- A row that cannot be identified may not carry any opening figure.
    IF NOT v_named THEN
        IF v_sent THEN PERFORM portal_v2.refuse_shared_opening(p_mst); END IF;
        RETURN;
    END IF;
    FOREACH v_field IN ARRAY v_fields LOOP
        BEGIN
            v_value := coalesce(nullif(btrim(p_row->>v_field), '')::numeric, 0);
        EXCEPTION WHEN data_exception THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed', 'Số dư đầu kỳ không hợp lệ.');
        END;
        IF v_value <> 0 THEN
            IF p_table = 'tbldmtaisan' THEN
                PERFORM portal_v2.refuse_asset_figures(p_mst);
            END IF;
            PERFORM portal_v2.refuse_shared_opening(p_mst);
        END IF;
    END LOOP;
END $$;

-- "taken": an asset in use holds the code. "retired": the exact key belongs to an asset no longer in use, which an
-- upsert would overwrite.
CREATE OR REPLACE PROCEDURE portal_v2.asset_taken_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
BEGIN
    OPEN p_result FOR SELECT
        EXISTS(SELECT FROM public.tbldmtaisan WHERE mst = p->>'mst'
               AND upper(btrim(ma_taisan)) = upper(btrim(p->>'code')) AND trang_thai = 1) AS taken,
        EXISTS(SELECT FROM public.tbldmtaisan WHERE mst = p->>'mst' AND sohieutk = p->>'sohieutk'
               AND ma_kho = p->>'ma_kho' AND ma_nhom = p->>'ma_nhom' AND ma_taisan = p->>'code'
               AND trang_thai IS DISTINCT FROM 1) AS retired;
END $$;

-- For the asset screens: whether the figures of a card are open in the working year, and the date the books
-- started, after which a card entered with figures deserves a warning.
CREATE OR REPLACE PROCEDURE portal_v2.asset_opening_state_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_first integer := portal_v2.unit_first_year(v_mst);
BEGIN
    OPEN p_result FOR SELECT
        portal_v2.shared_openings_editable(v_mst, (p->>'year')::integer) IS TRUE
            AND NOT EXISTS (SELECT 1 FROM portal_v2.opening_lock l
                            WHERE l.mst = v_mst AND (l.year = 0 OR l.year = v_first)) AS "editable",
        v_first AS "firstYear",
        (SELECT min(ngay_nhap_so_du)::date::text FROM public.tblthongtindoanhnghiep WHERE mst = v_mst) AS "startDate";
END $$;

-- The asset lists were ordered by the unit code alone, so later pages could repeat or miss rows. Both procedures
-- have no source in Git: only the sort clause of their asset branch is replaced.
DO $patch$
DECLARE
    v_proc text;
    v_def text;
    v_from integer;
    v_at integer;
    v_old constant text := 'ORDER BY mst desc';
    v_new constant text := 'ORDER BY mst desc, sohieutk, ma_kho, ma_nhom, ma_taisan';
BEGIN
    FOREACH v_proc IN ARRAY ARRAY['public.sp_cate_search(text,refcursor)', 'public.sp_cate_get_list_data(text,refcursor)'] LOOP
        v_def := pg_get_functiondef(v_proc::regprocedure);
        CONTINUE WHEN position(v_new IN v_def) > 0;
        v_from := position('v_table_code = ''tbldmtaisan''' IN v_def);
        v_at := position(v_old IN substr(v_def, greatest(v_from, 1)));
        -- The sort found must belong to the asset branch, before the next branch starts.
        IF v_from = 0 OR v_at = 0
           OR position('v_table_code = ''' IN substr(v_def, v_from + 1, v_at - 2)) > 0 THEN
            RAISE EXCEPTION '% has no known sort of assets; check its body before applying', v_proc;
        END IF;
        EXECUTE overlay(v_def PLACING v_new FROM v_from + v_at - 1 FOR length(v_old));
    END LOOP;
END $patch$;

REVOKE EXECUTE ON FUNCTION portal_v2.refuse_asset_figures(text), portal_v2.asset_opening_guard() FROM PUBLIC;
REVOKE EXECUTE ON PROCEDURE portal_v2.asset_opening_state_v1(text,refcursor) FROM PUBLIC;

COMMIT;
