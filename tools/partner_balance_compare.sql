-- FEAT-PARTNER-MERGE-01, SPEC 4.4 and PLAN 3.5. Read only. Run once before the migration and keep the output,
-- then run it again after the migration and compare the two files:
--   psql -X -v ON_ERROR_STOP=1 -h <host> -p <port> -U <owner> -d <database> -f tools/partner_balance_compare.sql > before.txt
-- Result 1 (per unit, month and account) and result 2 (per account and stored code, the way the report of today
-- adds them) must be identical before and after: no ledger line is changed.
-- After the migration three more results appear:
--   3. TK 131 and 331 per partner the report now shows, with the original partner of every code behind it;
--   4. difference between the report and the ledger per account, which must be empty;
--   5. codes whose money moves to a different line of the report, explained by the shared codes of partner_audit.sql.
\pset footer off
BEGIN TRANSACTION READ ONLY;

\echo '== 1. TK 131, 331 theo đơn vị, tháng, tài khoản'
SELECT mst, to_char(ngay_ct, 'YYYY-MM') AS month, sohieutk AS account,
    coalesce(sum(so_tien_no), 0) AS debit, coalesce(sum(so_tien_co), 0) AS credit, count(*) AS lines
FROM public.tblgiaodich_taikhoan WHERE left(sohieutk, 3) IN ('131', '331')
GROUP BY 1, 2, 3 ORDER BY 1, 2, 3;

\echo '== 2. TK 131, 331 theo mã lưu trong sổ'
SELECT mst, sohieutk AS account, coalesce(doituong, '') AS code,
    coalesce(sum(so_tien_no), 0) AS debit, coalesce(sum(so_tien_co), 0) AS credit, count(*) AS lines
FROM public.tblgiaodich_taikhoan WHERE left(sohieutk, 3) IN ('131', '331')
GROUP BY 1, 2, 3 ORDER BY 1, 2, 3;

SELECT to_regprocedure('portal_v2.partner_debt_rows(text,date,date)') IS NOT NULL AS migrated \gset
\if :migrated

\echo '== 3. TK 131, 331 theo đối tác'
WITH unit AS (SELECT DISTINCT mst::text AS mst FROM public.tblgiaodich_taikhoan WHERE left(sohieutk, 3) IN ('131', '331'))
SELECT u.mst, r.account, r.object AS partner, r.partner_name, r.resolved, r.debit, r.credit, r.lines
FROM unit u CROSS JOIN LATERAL portal_v2.partner_debt_rows(u.mst, DATE '1900-01-01', DATE '2200-12-31') r
ORDER BY u.mst, r.account, r.object;

\echo '== 4. Chênh lệch theo tài khoản giữa báo cáo và sổ (phải rỗng)'
WITH unit AS (SELECT DISTINCT mst::text AS mst FROM public.tblgiaodich_taikhoan WHERE left(sohieutk, 3) IN ('131', '331')),
report AS (
    SELECT u.mst, r.account, coalesce(sum(r.debit), 0) AS debit, coalesce(sum(r.credit), 0) AS credit, sum(r.lines) AS lines
    FROM unit u CROSS JOIN LATERAL portal_v2.partner_debt_rows(u.mst, DATE '1900-01-01', DATE '2200-12-31') r
    GROUP BY 1, 2
), ledger AS (
    SELECT mst::text AS mst, sohieutk::text AS account, coalesce(sum(so_tien_no), 0) AS debit,
        coalesce(sum(so_tien_co), 0) AS credit, count(*) AS lines
    FROM public.tblgiaodich_taikhoan WHERE left(sohieutk, 3) IN ('131', '331') GROUP BY 1, 2
)
SELECT coalesce(l.mst, r.mst) AS mst, coalesce(l.account, r.account) AS account,
    l.debit AS ledger_debit, r.debit AS report_debit, l.credit AS ledger_credit, r.credit AS report_credit,
    l.lines AS ledger_lines, r.lines AS report_lines
FROM ledger l FULL JOIN report r ON r.mst = l.mst AND r.account = l.account
WHERE (l.debit, l.credit, l.lines) IS DISTINCT FROM (r.debit, r.credit, r.lines)
ORDER BY 1, 2;

\echo '== 5. Mã mà số phát sinh chuyển sang dòng khác của báo cáo'
WITH header AS (
    SELECT u.mst, h.header_id
    FROM (SELECT DISTINCT mst::text AS mst FROM public.tblgiaodich_taikhoan) u
    CROSS JOIN LATERAL portal_v2.purchase_headers(u.mst) h(header_id)
), line AS (
    SELECT t.mst::text AS mst, t.sohieutk::text AS account, t.doituong::text AS code,
        portal_v2.partner_source(t.sohieutk, h.header_id IS NOT NULL) AS source,
        coalesce(t.so_tien_no, 0) AS debit, coalesce(t.so_tien_co, 0) AS credit
    FROM public.tblgiaodich_taikhoan t LEFT JOIN header h ON h.mst = t.mst AND h.header_id = t.hdr_id
    WHERE left(t.sohieutk, 3) IN ('131', '331') AND coalesce(t.doituong, '') <> ''
), grouped AS (
    SELECT mst, account, source, code, sum(debit) AS debit, sum(credit) AS credit, count(*) AS lines
    FROM line GROUP BY 1, 2, 3, 4
)
SELECT g.mst, g.account, g.code, g.source,
    a.partner_id AS original_partner, portal_v2.partner_resolve(g.mst, g.source, g.code) AS partner,
    g.debit, g.credit, g.lines
FROM grouped g
LEFT JOIN portal_v2.partner_alias a ON a.mst = g.mst AND a.source = g.source AND a.old_id = g.code
WHERE coalesce(portal_v2.partner_resolve(g.mst, g.source, g.code), g.code) <> g.code
ORDER BY 1, 2, 3, 4;

\endif
ROLLBACK;
