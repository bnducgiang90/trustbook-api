-- Gives a book number (STT ghi so) to posted vouchers that have none. Existing numbers never change.
-- Order per unit and year: voucher date, then last change, then header id. Locked months are listed and skipped.
-- Run as the database owner, after portal-voucher-numbering-v1. Without -v apply=1 it only shows the plan:
--   psql -X -v ON_ERROR_STOP=1 -f tools/voucher_stt_backfill.sql
--   psql -X -v ON_ERROR_STOP=1 -v apply=1 -f tools/voucher_stt_backfill.sql
\set ON_ERROR_STOP on
\if :{?apply}
\else
\set apply 0
\endif
BEGIN;

CREATE TEMP TABLE stt_backfill ON COMMIT DROP AS
SELECT h.mst, extract(year FROM h.ngay_ct)::integer AS year, h.id, h.kyhieu_ct, h.ngay_ct, h.ngay_thaydoi,
    EXISTS (SELECT FROM portal_v2.period_lock l WHERE l.mst = h.mst AND l.month = date_trunc('month', h.ngay_ct)::date)
    OR EXISTS (SELECT FROM purchase.period p WHERE p.mst = h.mst AND p.month = date_trunc('month', h.ngay_ct)::date
        AND NOT p.is_open) AS locked,
    NULL::integer AS stt_gs
FROM public.tblchungtu_hdr h
WHERE h.stt_gs IS NULL AND h.ngay_ct IS NOT NULL;

DO $$
DECLARE
    v_item record;
    v_number integer;
BEGIN
    FOR v_item IN SELECT * FROM stt_backfill WHERE NOT locked ORDER BY mst, year, ngay_ct, ngay_thaydoi, id LOOP
        v_number := portal_v2.next_book_stt(v_item.mst, v_item.year);
        UPDATE public.tblchungtu_hdr SET stt_gs = v_number WHERE mst = v_item.mst AND id = v_item.id AND stt_gs IS NULL;
        IF NOT FOUND THEN CONTINUE; END IF;
        UPDATE public.tblgiaodich_taikhoan SET stt_gs = v_number WHERE mst = v_item.mst AND hdr_id = v_item.id AND stt_gs IS NULL;
        UPDATE portal_v2.voucher_review SET stt_gs = v_number WHERE mst = v_item.mst AND header_id = v_item.id AND stt_gs IS NULL;
        UPDATE purchase.receipt SET stt_gs = v_number WHERE mst = v_item.mst AND header_id = v_item.id AND stt_gs IS NULL;
        UPDATE stt_backfill SET stt_gs = v_number WHERE mst = v_item.mst AND id = v_item.id;
    END LOOP;
END $$;

\echo '== Numbered'
SELECT mst, year, stt_gs, id, kyhieu_ct, ngay_ct::date AS day FROM stt_backfill WHERE stt_gs IS NOT NULL ORDER BY 1, 2, 3;
\echo '== Skipped: locked month'
SELECT mst, year, id, kyhieu_ct, ngay_ct::date AS day FROM stt_backfill WHERE locked ORDER BY 1, 2, 5, 3;
\echo '== Skipped: no voucher date'
SELECT mst, id, kyhieu_ct FROM public.tblchungtu_hdr WHERE stt_gs IS NULL AND ngay_ct IS NULL ORDER BY 1, 2;

\if :apply
COMMIT;
\echo 'Applied.'
\else
ROLLBACK;
\echo 'Dry run only, nothing changed. Add -v apply=1 to write.'
\endif
