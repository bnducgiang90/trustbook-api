-- FEAT-PARTNER-MERGE-01, SPEC 4.4. Read only: run before the migration, per unit, on the database to be converted.
--   psql -X -v ON_ERROR_STOP=1 -h <host> -p <port> -U <owner> -d <database> -f tools/partner_audit.sql
-- Three result sets:
--   1. one row per unit: how many cards, automatic pairs, pairs a person must look at, codes used by both
--      catalogues, TK 331 lines that may be added to the wrong company (SPEC H3), lines no partner can be found for;
--   2. the codes behind that TK 331 risk, so the accountant can explain any change of the debt report;
--   3. the pairs that the migration will merge by itself (SPEC 4.2).
-- The rules below repeat portal-partner-v1.sql on purpose: this file must run when its functions do not exist yet.
BEGIN TRANSACTION READ ONLY;

WITH card AS (
    SELECT k.mst, k.source, k.id, nullif(nullif(btrim(k.mst_kh_ncc), ''), '-') AS tax,
        nullif(btrim(regexp_replace(replace(regexp_replace(normalize(lower(coalesce(k.ten_congty, '')), NFD),
            '[̀-ͯ]', '', 'g'), 'đ', 'd'), '\s+', ' ', 'g')), '') AS name_key,
        nullif(btrim(regexp_replace(replace(regexp_replace(normalize(lower(coalesce(k.dia_chi, '')), NFD),
            '[̀-ͯ]', '', 'g'), 'đ', 'd'), '\s+', ' ', 'g')), '') AS address_key,
        nullif(regexp_replace(coalesce(k.dien_thoai, ''), '\D', '', 'g'), '') AS phone_key,
        nullif(lower(btrim(k.email)), '') AS email_key,
        k.ten_congty AS name
    FROM (SELECT mst, 'customer' AS source, id, mst_kh_ncc, ten_congty, dia_chi, dien_thoai, email FROM public.tbldmkhachhang
          UNION ALL
          SELECT mst, 'supplier', id, mst_kh_ncc, ten_congty, dia_chi, dien_thoai, email FROM public.tbldmnhacungcap) k
), pair AS (
    SELECT c.mst, c.tax, c.id AS customer_id, s.id AS supplier_id, c.name AS customer_name, s.name AS supplier_name,
        coalesce(c.name_key = s.name_key, false)
          AND NOT coalesce(c.address_key <> s.address_key, false)
          AND NOT coalesce(c.phone_key <> s.phone_key, false)
          AND NOT coalesce(c.email_key <> s.email_key, false) AS automatic
    FROM card c JOIN card s ON s.mst = c.mst AND s.tax = c.tax AND c.source = 'customer' AND s.source = 'supplier'
    WHERE (SELECT count(*) FROM card x WHERE x.mst = c.mst AND x.tax = c.tax AND x.source = 'customer') = 1
      AND (SELECT count(*) FROM card x WHERE x.mst = c.mst AND x.tax = c.tax AND x.source = 'supplier') = 1
), tax_group AS (
    SELECT c.mst, c.tax, count(*) AS cards,
        count(*) - (SELECT count(*) FROM pair p WHERE p.mst = c.mst AND p.tax = c.tax AND p.automatic) AS partners
    FROM card c WHERE c.tax IS NOT NULL GROUP BY c.mst, c.tax
), review_group AS (
    SELECT mst, 'tax:' || tax AS key FROM tax_group WHERE partners > 1
    UNION ALL
    SELECT mst, 'name:' || name_key FROM card WHERE name_key IS NOT NULL
    GROUP BY mst, name_key HAVING count(*) > 1 AND count(*) FILTER (WHERE tax IS NULL) > 0
), shared_code AS (
    SELECT c.mst, c.id AS code, c.name AS customer_name, s.name AS supplier_name,
        coalesce(c.name_key <> s.name_key, true) OR coalesce(c.tax <> s.tax, false) AS different_companies
    FROM card c JOIN card s ON s.mst = c.mst AND s.id = c.id AND c.source = 'customer' AND s.source = 'supplier'
), purchase_header AS (
    SELECT mst::text AS mst, header_id FROM purchase.receipt WHERE header_id IS NOT NULL
    UNION
    SELECT r.mst::text, p.header_id FROM purchase.payment p JOIN purchase.receipt r ON r.id = p.receipt
), line AS (
    SELECT t.mst, t.sohieutk AS account, nullif(t.doituong, '') AS code, t.so_tien_no AS debit, t.so_tien_co AS credit,
        CASE WHEN t.sohieutk LIKE '131%' THEN 'customer'
             WHEN h.header_id IS NOT NULL THEN 'customer' ELSE 'supplier' END AS source,
        h.header_id IS NOT NULL AS purchase
    FROM public.tblgiaodich_taikhoan t
    LEFT JOIN purchase_header h ON h.mst = t.mst AND h.header_id = t.hdr_id
    WHERE left(t.sohieutk, 3) IN ('131', '331')
), payable_code AS (
    SELECT l.mst, l.code, count(*) FILTER (WHERE l.purchase) AS purchase_lines,
        count(*) FILTER (WHERE NOT l.purchase) AS other_lines,
        sum(l.debit) AS debit, sum(l.credit) AS credit
    FROM line l WHERE l.account LIKE '331%' AND l.code IS NOT NULL GROUP BY l.mst, l.code
), resolved AS (
    SELECT l.mst, l.code, l.source,
        EXISTS (SELECT 1 FROM card c WHERE c.mst = l.mst AND c.source = l.source AND c.id = l.code)
        -- A code kept by the only catalogue that uses it stays a partner code.
        OR EXISTS (SELECT 1 FROM card c WHERE c.mst = l.mst AND c.id = l.code AND length(c.id) <= 15
                   AND NOT EXISTS (SELECT 1 FROM shared_code s WHERE s.mst = c.mst AND s.code = c.id))
        OR EXISTS (SELECT 1 FROM tax_group g WHERE g.mst = l.mst AND g.tax = l.code AND g.partners = 1) AS found
    FROM line l
)
SELECT u.mst,
    (SELECT count(*) FROM card c WHERE c.mst = u.mst AND c.source = 'customer') AS customers,
    (SELECT count(*) FROM card c WHERE c.mst = u.mst AND c.source = 'supplier') AS suppliers,
    (SELECT count(*) FROM pair p WHERE p.mst = u.mst AND p.automatic) AS auto_pairs,
    (SELECT count(*) FROM review_group g WHERE g.mst = u.mst) AS review_groups,
    (SELECT count(*) FROM shared_code s WHERE s.mst = u.mst) AS shared_codes,
    (SELECT coalesce(sum(p.purchase_lines + p.other_lines), 0) FROM payable_code p
      JOIN shared_code s ON s.mst = p.mst AND s.code = p.code AND s.different_companies
      WHERE p.mst = u.mst AND p.purchase_lines > 0 AND p.other_lines > 0) AS payable_lines_mixed,
    (SELECT count(*) FROM resolved r WHERE r.mst = u.mst AND r.code IS NOT NULL AND NOT r.found) AS unresolved_lines,
    (SELECT count(*) FROM resolved r WHERE r.mst = u.mst AND r.code IS NULL) AS lines_without_code,
    -- The table does not exist before the migration, so it is read by name only when it is there.
    coalesce((SELECT (xpath('/row/c/text()', query_to_xml(format(
            'SELECT count(*) AS c FROM public.tblkhachhang_nhacungcap WHERE mst = %L', u.mst), false, true, '')))[1]::text::integer
        WHERE to_regclass('public.tblkhachhang_nhacungcap') IS NOT NULL), 0) AS rows_already_in_target
FROM (SELECT mst FROM card UNION SELECT mst FROM line) u
ORDER BY u.mst;

-- 2. TK 331 codes whose line in today's debt report mixes, or may mix, two companies (SPEC H3).
WITH card AS (
    SELECT 'customer' AS source, mst, id, mst_kh_ncc, ten_congty FROM public.tbldmkhachhang
    UNION ALL
    SELECT 'supplier', mst, id, mst_kh_ncc, ten_congty FROM public.tbldmnhacungcap
), purchase_header AS (
    SELECT mst::text AS mst, header_id FROM purchase.receipt WHERE header_id IS NOT NULL
    UNION
    SELECT r.mst::text, p.header_id FROM purchase.payment p JOIN purchase.receipt r ON r.id = p.receipt
), payable AS (
    SELECT t.mst, t.doituong AS code, count(*) FILTER (WHERE h.header_id IS NOT NULL) AS purchase_lines,
        count(*) FILTER (WHERE h.header_id IS NULL) AS other_lines,
        coalesce(sum(t.so_tien_no), 0) AS debit, coalesce(sum(t.so_tien_co), 0) AS credit
    FROM public.tblgiaodich_taikhoan t LEFT JOIN purchase_header h ON h.mst = t.mst AND h.header_id = t.hdr_id
    WHERE t.sohieutk LIKE '331%' AND coalesce(t.doituong, '') <> '' GROUP BY t.mst, t.doituong
)
SELECT p.mst, p.code, c.ten_congty AS customer_name, c.mst_kh_ncc AS customer_tax_code,
    s.ten_congty AS supplier_name, s.mst_kh_ncc AS supplier_tax_code,
    p.purchase_lines, p.other_lines, p.debit, p.credit
FROM payable p
JOIN card c ON c.mst = p.mst AND c.id = p.code AND c.source = 'customer'
JOIN card s ON s.mst = p.mst AND s.id = p.code AND s.source = 'supplier'
ORDER BY p.mst, p.code;

-- 3. Pairs the migration merges by itself.
WITH card AS (
    SELECT k.mst, k.source, k.id, nullif(nullif(btrim(k.mst_kh_ncc), ''), '-') AS tax, k.ten_congty AS name,
        nullif(btrim(regexp_replace(replace(regexp_replace(normalize(lower(coalesce(k.ten_congty, '')), NFD),
            '[̀-ͯ]', '', 'g'), 'đ', 'd'), '\s+', ' ', 'g')), '') AS name_key,
        nullif(btrim(regexp_replace(replace(regexp_replace(normalize(lower(coalesce(k.dia_chi, '')), NFD),
            '[̀-ͯ]', '', 'g'), 'đ', 'd'), '\s+', ' ', 'g')), '') AS address_key,
        nullif(regexp_replace(coalesce(k.dien_thoai, ''), '\D', '', 'g'), '') AS phone_key,
        nullif(lower(btrim(k.email)), '') AS email_key
    FROM (SELECT mst, 'customer' AS source, id, mst_kh_ncc, ten_congty, dia_chi, dien_thoai, email FROM public.tbldmkhachhang
          UNION ALL
          SELECT mst, 'supplier', id, mst_kh_ncc, ten_congty, dia_chi, dien_thoai, email FROM public.tbldmnhacungcap) k
)
SELECT c.mst, c.tax AS tax_code, c.id AS customer_id, c.name AS customer_name, s.id AS supplier_id, s.name AS supplier_name
FROM card c JOIN card s ON s.mst = c.mst AND s.tax = c.tax AND c.source = 'customer' AND s.source = 'supplier'
WHERE (SELECT count(*) FROM card x WHERE x.mst = c.mst AND x.tax = c.tax AND x.source = 'customer') = 1
  AND (SELECT count(*) FROM card x WHERE x.mst = c.mst AND x.tax = c.tax AND x.source = 'supplier') = 1
  AND c.name_key = s.name_key
  AND NOT coalesce(c.address_key <> s.address_key, false)
  AND NOT coalesce(c.phone_key <> s.phone_key, false)
  AND NOT coalesce(c.email_key <> s.email_key, false)
ORDER BY c.mst, c.tax;

ROLLBACK;
