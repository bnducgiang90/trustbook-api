-- Rollback of portal-partner-v1.sql (FEAT-PARTNER-MERGE-01, SPEC 4.6). Run as the database owner, with the
-- application role named once on the command line (it is used by the last statements):
--   psql -X -v ON_ERROR_STOP=1 -v app_role=<application role> -f portal-partner-v1-rollback.sql
-- The base commit depends on how far back the database must go:
--   * only the partner merge is removed (the voucher entry release stays): base f1a23c7;
--   * everything of this release is removed, back to the release that runs on UAT: base fe1b13d (same content as 8ff2e27).
-- Steps:
--   1. stop the new application, or do not deploy it;
--   2. this file;
--   3. only for base fe1b13d: portal-voucher-numbering-v1-rollback.sql, then portal-voucher-entry-v1-rollback.sql,
--      both with the same -v app_role;
--   4. from a checkout of the base commit: python deploy/render/apply-migrations.py <env file>
--      which puts every routine back and gives the application its write right on the two old catalogues again;
--   5. deploy the backend of the base commit.
-- This file copies back what was created or edited after the migration, and removes what only this release has:
-- the routines (their grants go with them), the trigger and the application role's rights on the new catalogue.
-- The new tables are kept, and no voucher or ledger line is touched: codes given to new partners never collide
-- with old ones. Not rehearsed on UAT.
BEGIN;
-- The base release knows nothing of this column.
ALTER TABLE public.tblkhachhang_nhacungcap ALTER COLUMN updated_by DROP NOT NULL;
-- Added for this release; step 3 restores the two-argument check with its earlier body.
DROP FUNCTION IF EXISTS portal_v2.check_account_details(text,jsonb,boolean);

DO $$
DECLARE
    p public.tblkhachhang_nhacungcap;
    side text;
    target text;
    has_role boolean;
    in_merge boolean;
    old_codes text[];
    v_code text;
    debit numeric;
    credit numeric;
BEGIN
    FOR p IN SELECT * FROM public.tblkhachhang_nhacungcap
             WHERE updated_by IS DISTINCT FROM 'migration' ORDER BY mst, id LOOP
        -- Openings of a merged partner are the sum of several old cards; those cards still hold their own.
        in_merge := EXISTS (SELECT FROM portal_v2.partner_merge m WHERE m.mst = p.mst AND m.undone_at IS NULL
                            AND (m.kept_id = p.id OR p.id = ANY(m.merged_ids)));
        FOREACH side IN ARRAY ARRAY['customer', 'supplier'] LOOP
            target := CASE side WHEN 'customer' THEN 'public.tbldmkhachhang' ELSE 'public.tbldmnhacungcap' END;
            has_role := coalesce(CASE side WHEN 'customer' THEN p.khach_hang ELSE p.nha_cungcap END, false);
            debit := CASE side WHEN 'customer' THEN p.du_no ELSE p.du_no_ncc END;
            credit := CASE side WHEN 'customer' THEN p.du_co ELSE p.du_co_ncc END;
            SELECT coalesce(array_agg(a.old_id), '{}') INTO old_codes FROM portal_v2.partner_alias a
                WHERE a.mst = p.mst AND a.source = side AND a.partner_id = p.id;
            IF cardinality(old_codes) = 0 THEN
                -- A partner made after the migration, or a role it gained since: add the card under the partner code.
                CONTINUE WHEN NOT has_role;
                EXECUTE format('INSERT INTO %s(id, mst, du_no, du_co) VALUES ($1, $2, $3, $4) ON CONFLICT (id, mst) DO NOTHING', target)
                    USING p.id, p.mst, debit, credit;
                -- Without this row the migration, run again, would take the copy for an old card and make a second
                -- partner of it. The partner code is its own old code.
                INSERT INTO portal_v2.partner_alias(mst, source, old_id, partner_id) VALUES (p.mst, side, p.id, p.id)
                    ON CONFLICT DO NOTHING;
                old_codes := ARRAY[p.id::text];
            END IF;
            FOREACH v_code IN ARRAY old_codes LOOP
                EXECUTE format('UPDATE %s SET mst_kh_ncc = ($1).mst_kh_ncc, ten_congty = ($1).ten_congty,
                    dia_chi = ($1).dia_chi, huyen = ($1).huyen, tinh = ($1).tinh, dien_thoai = ($1).dien_thoai,
                    ten_giamdoc = ($1).ten_giamdoc, ten_ketoan = ($1).ten_ketoan, linh_vuc_kd = ($1).linh_vuc_kd,
                    khach_hang = ($1).khach_hang, nha_cungcap = ($1).nha_cungcap, tai_khoan = ($1).tai_khoan,
                    ngan_hang = ($1).ngan_hang, cap = ($1).cap, email = ($1).email,
                    trang_thai = CASE WHEN $2 THEN ($1).trang_thai ELSE 0 END,
                    du_no = CASE WHEN $3 THEN du_no ELSE $4 END, du_co = CASE WHEN $3 THEN du_co ELSE $5 END
                    WHERE mst = ($1).mst AND id = $6', target)
                    USING p, has_role, in_merge, debit, credit, v_code;
            END LOOP;
        END LOOP;
    END LOOP;
END $$;

-- Only this release has these. The trigger goes first: it sits on the kept table and calls partner_target_check.
DROP TRIGGER IF EXISTS partner_target ON public.tblkhachhang_nhacungcap;
DROP PROCEDURE IF EXISTS portal_v2.partner_merge_list_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.partner_merge_preview_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.partner_merge_undo_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.partner_merge_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.partner_options_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.partner_roles_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.partner_save_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.partner_status_v1(text,refcursor);
DROP FUNCTION IF EXISTS portal_v2.object_names(text,text[],text[],text[]);
DROP FUNCTION IF EXISTS portal_v2.partner_add(numeric,numeric);
DROP FUNCTION IF EXISTS portal_v2.partner_add_role(text,text,text,text,text);
DROP FUNCTION IF EXISTS portal_v2.partner_card(public.tblkhachhang_nhacungcap);
DROP FUNCTION IF EXISTS portal_v2.partner_code(bigint);
DROP FUNCTION IF EXISTS portal_v2.partner_code_taken(text,text);
DROP FUNCTION IF EXISTS portal_v2.partner_combine(public.tblkhachhang_nhacungcap,public.tblkhachhang_nhacungcap);
DROP FUNCTION IF EXISTS portal_v2.partner_copy(text,text,text);
DROP FUNCTION IF EXISTS portal_v2.partner_debt_rows(text,date,date);
DROP FUNCTION IF EXISTS portal_v2.partner_import_code(text,text,text);
DROP FUNCTION IF EXISTS portal_v2.partner_last_number(text);
DROP FUNCTION IF EXISTS portal_v2.partner_lock(text);
DROP FUNCTION IF EXISTS portal_v2.partner_lock_shared(text);
DROP FUNCTION IF EXISTS portal_v2.partner_manager(text,text);
DROP FUNCTION IF EXISTS portal_v2.partner_matches(text,text,int,text,text,text);
DROP FUNCTION IF EXISTS portal_v2.partner_merge_apply(text,text,text[],jsonb,text,uuid,jsonb,jsonb);
DROP FUNCTION IF EXISTS portal_v2.partner_migrate_v1(text);
DROP FUNCTION IF EXISTS portal_v2.partner_name_key(text);
DROP FUNCTION IF EXISTS portal_v2.partner_post_code(text,text,text,text,text);
DROP FUNCTION IF EXISTS portal_v2.partner_resolve(text,text,text);
DROP FUNCTION IF EXISTS portal_v2.partner_resolve_set(text,text[],text[]);
DROP FUNCTION IF EXISTS portal_v2.partner_role_lines(text,text);
DROP FUNCTION IF EXISTS portal_v2.partner_selection(text,jsonb);
DROP FUNCTION IF EXISTS portal_v2.partner_source(text,boolean);
DROP FUNCTION IF EXISTS portal_v2.purchase_headers(text);
DROP FUNCTION IF EXISTS portal_v2.partner_target_check();

-- The application no longer writes the new catalogue. Step 4 gives back INSERT and UPDATE on the two old ones.
REVOKE INSERT, UPDATE ON public.tblkhachhang_nhacungcap FROM :"app_role";

COMMIT;
