-- Undoes portal-asset-v1.sql, for use together with rolling the backend back. Rerunnable.
BEGIN;

DROP TRIGGER IF EXISTS opening_guard ON public.tbldmtaisan;
CREATE TRIGGER opening_guard BEFORE INSERT OR UPDATE OR DELETE ON public.tbldmtaisan
    FOR EACH ROW EXECUTE FUNCTION portal_v2.opening_guard('nguyengia', 'haomon_luyke');

-- One row written by a catalog screen or import, called only outside the first year: the opening figures of an
-- existing row stay as they are, and a new account or detail starts at zero. A new asset is a normal purchase.
-- p_partial: a field that is not sent is left as it is (import, /dm/update); otherwise it is written as empty.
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
        v_fields := ARRAY['nguyengia', 'haomon_luyke', 'soluong_dauky'];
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
            IF v_value <> coalesce((v_old.row_data->>v_field)::numeric, 0) THEN
                PERFORM portal_v2.refuse_shared_opening(p_mst);
            END IF;
        END LOOP;
    END LOOP;

    IF v_found OR (v_named AND p_table = 'tbldmtaisan') THEN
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
            PERFORM portal_v2.refuse_shared_opening(p_mst);
        END IF;
    END LOOP;
END $$;

create or replace procedure portal_v2.asset_taken_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select exists(select from public.tbldmtaisan where mst=p->>'mst'
        and upper(btrim(ma_taisan))=upper(btrim(p->>'code')) and trang_thai=1) as taken;
end $$;

DROP PROCEDURE IF EXISTS portal_v2.asset_opening_state_v1(text,refcursor);
DROP FUNCTION IF EXISTS portal_v2.asset_opening_guard();
DROP FUNCTION IF EXISTS portal_v2.refuse_asset_figures(text);

DO $patch$
DECLARE
    v_proc text;
    v_def text;
    v_new constant text := 'ORDER BY mst desc, sohieutk, ma_kho, ma_nhom, ma_taisan';
BEGIN
    FOREACH v_proc IN ARRAY ARRAY['public.sp_cate_search(text,refcursor)', 'public.sp_cate_get_list_data(text,refcursor)'] LOOP
        v_def := pg_get_functiondef(v_proc::regprocedure);
        CONTINUE WHEN position(v_new IN v_def) = 0;
        EXECUTE replace(v_def, v_new, 'ORDER BY mst desc');
    END LOOP;
END $patch$;

COMMIT;
