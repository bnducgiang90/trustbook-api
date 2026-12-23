-- Rollback of portal-ba1712-fixb-v1.sql: puts the old sort of account details back. Codes with letters fail
-- to list again afterwards.
BEGIN;

DO $patch$
DECLARE
    v_def text := pg_get_functiondef('public.sp_cate_search(text,refcursor)'::regprocedure);
    v_old constant text := 'ORDER BY ma_chitiet::int8 asc';
    v_new constant text := 'ORDER BY CASE WHEN ma_chitiet ~ ''^\s*[+-]?[0-9]+\s*$'' THEN ma_chitiet::numeric END ASC NULLS LAST, ma_chitiet, sohieutk';
BEGIN
    IF position(v_new IN v_def) > 0 THEN
        EXECUTE replace(v_def, v_new, v_old);
    END IF;
END $patch$;

COMMIT;
