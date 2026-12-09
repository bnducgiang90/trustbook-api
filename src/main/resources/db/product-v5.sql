-- Security fix SEC SP-1 (TrustBook_Plan_1_Kiem_thu_bao_mat.md). Safe to run more than once.
-- Run after product-v4.sql, then grants.sql.
-- The column public.k_users.password is a leftover of the first version. Sign-in reads hash_password only.
-- This clears values that were stored as plain text and drops the procedures that could write the column again.
-- The column itself stays for now because old code still names it. Dropping it belongs to the database review plan.
BEGIN;

UPDATE public.k_users SET password = '' WHERE coalesce(password, '') <> '';

DROP PROCEDURE IF EXISTS public.sp_users_insert(text);
DROP PROCEDURE IF EXISTS public.sp_user_create_item(text, text, text, text);
DROP PROCEDURE IF EXISTS public.update_item(integer, text);
DROP PROCEDURE IF EXISTS public.get_categories_by_id(integer, refcursor);

COMMIT;
