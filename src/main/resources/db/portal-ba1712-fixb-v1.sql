-- FEAT-BA-1712 / TASK-BA-1712-FIX-B
-- public.sp_cate_search has no source in Git, so only its one sort clause is replaced and the rest of the
-- procedure stays as installed. The list of account details sorted its codes as integers and failed as soon as
-- one code held a letter. Numeric codes keep their order; the others follow, by text. Rerunnable.
BEGIN;

DO $patch$
DECLARE
    v_def text := pg_get_functiondef('public.sp_cate_search(text,refcursor)'::regprocedure);
    v_old constant text := 'ORDER BY ma_chitiet::int8 asc';
    v_new constant text := 'ORDER BY CASE WHEN ma_chitiet ~ ''^\s*[+-]?[0-9]+\s*$'' THEN ma_chitiet::numeric END ASC NULLS LAST, ma_chitiet, sohieutk';
BEGIN
    IF position(v_new IN v_def) > 0 THEN
        RETURN;
    END IF;
    IF position(v_old IN v_def) = 0 THEN
        RAISE EXCEPTION 'public.sp_cate_search has no known sort of account details; check its body before applying';
    END IF;
    EXECUTE replace(v_def, v_old, v_new);
END $patch$;

COMMIT;
