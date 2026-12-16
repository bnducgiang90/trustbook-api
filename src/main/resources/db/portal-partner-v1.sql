-- FEAT-PARTNER-MERGE-01: one partner catalogue per unit in public.tblkhachhang_nhacungcap (SPEC 4).
-- Can run again: cards already converted are skipped. No ledger line and no voucher row is changed.
-- tbldmkhachhang and tbldmnhacungcap are kept as they are; grants.sql takes the write right away from the application.
BEGIN;

CREATE OR REPLACE FUNCTION portal_v2.partner_name_key(p_text text)
RETURNS text LANGUAGE sql IMMUTABLE AS $$
SELECT nullif(btrim(regexp_replace(replace(regexp_replace(normalize(lower(coalesce(p_text, '')), NFD),
    '[̀-ͯ]', '', 'g'), 'đ', 'd'), '\s+', ' ', 'g')), '')
$$;

ALTER TABLE public.tblkhachhang_nhacungcap
    ADD COLUMN IF NOT EXISTS du_no_ncc numeric,
    ADD COLUMN IF NOT EXISTS du_co_ncc numeric,
    ADD COLUMN IF NOT EXISTS email varchar(254),
    ADD COLUMN IF NOT EXISTS trang_thai smallint DEFAULT 1,
    ADD COLUMN IF NOT EXISTS gop_vao varchar(20),
    ADD COLUMN IF NOT EXISTS version integer NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS created_at timestamptz,
    ADD COLUMN IF NOT EXISTS updated_at timestamptz,
    ADD COLUMN IF NOT EXISTS updated_by text,
    -- Roles the software added by itself when posting (SPEC B3), so an undo can tell them apart.
    ADD COLUMN IF NOT EXISTS lich_su jsonb NOT NULL DEFAULT '[]'::jsonb;
ALTER TABLE public.tblkhachhang_nhacungcap ALTER COLUMN created_at SET DEFAULT now();

-- Old code of each catalogue -> partner. Rows are only ever added.
CREATE TABLE IF NOT EXISTS portal_v2.partner_alias (
    mst text NOT NULL,
    source text NOT NULL CHECK (source IN ('customer', 'supplier')),
    old_id text NOT NULL,
    partner_id text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (mst, source, old_id)
);
CREATE INDEX IF NOT EXISTS partner_alias_partner_idx ON portal_v2.partner_alias (mst, partner_id);
CREATE INDEX IF NOT EXISTS partner_alias_old_idx ON portal_v2.partner_alias (mst, old_id);

CREATE TABLE IF NOT EXISTS portal_v2.partner_merge (
    id uuid PRIMARY KEY,
    mst text NOT NULL,
    kept_id text NOT NULL,
    merged_ids text[] NOT NULL,
    kept_values jsonb,
    before jsonb NOT NULL,
    request jsonb,
    actor text NOT NULL,
    at timestamptz NOT NULL DEFAULT clock_timestamp(),
    undone_by text,
    undone_at timestamptz,
    undo_reason text
);
CREATE INDEX IF NOT EXISTS partner_merge_unit_idx ON portal_v2.partner_merge (mst, at DESC);

-- Rows that neither this migration nor the application wrote are somebody else's data: stop and look (SPEC 4.2).
DO $$
BEGIN
    IF EXISTS (SELECT FROM public.tblkhachhang_nhacungcap k WHERE k.updated_by IS NULL
               AND NOT EXISTS (SELECT FROM portal_v2.partner_alias a WHERE a.mst = k.mst AND a.partner_id = k.id)) THEN
        RAISE EXCEPTION 'tblkhachhang_nhacungcap đã có dữ liệu không do phần mềm ghi. Dừng chuyển đổi để kiểm tra.';
    END IF;
END $$;

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_constraint WHERE conname = 'partner_has_role') THEN
        ALTER TABLE public.tblkhachhang_nhacungcap
            ADD CONSTRAINT partner_has_role CHECK (khach_hang IS TRUE OR nha_cungcap IS TRUE),
            ADD CONSTRAINT partner_not_into_itself CHECK (gop_vao IS DISTINCT FROM id);
    END IF;
END $$;
CREATE INDEX IF NOT EXISTS partner_tax_idx ON public.tblkhachhang_nhacungcap (mst, mst_kh_ncc);
CREATE INDEX IF NOT EXISTS partner_target_idx ON public.tblkhachhang_nhacungcap (mst, gop_vao);

-- A merged partner points at a partner that is not merged itself, so a chain or a cycle cannot exist.
CREATE OR REPLACE FUNCTION portal_v2.partner_target_check()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE v_target text;
BEGIN
    -- Deferred: judge the row as it is at commit, not as it was at the statement.
    SELECT gop_vao INTO v_target FROM public.tblkhachhang_nhacungcap WHERE mst = NEW.mst AND id = NEW.id;
    IF v_target IS NOT NULL AND (
            NOT EXISTS (SELECT FROM public.tblkhachhang_nhacungcap WHERE mst = NEW.mst AND id = v_target AND gop_vao IS NULL)
            OR EXISTS (SELECT FROM public.tblkhachhang_nhacungcap WHERE mst = NEW.mst AND gop_vao = NEW.id)) THEN
        RAISE EXCEPTION 'Đối tác % không được gộp vào một đối tác đã gộp.', NEW.id USING ERRCODE = 'V0409';
    END IF;
    RETURN NULL;
END $$;
DROP TRIGGER IF EXISTS partner_target ON public.tblkhachhang_nhacungcap;
CREATE CONSTRAINT TRIGGER partner_target AFTER INSERT OR UPDATE OF gop_vao ON public.tblkhachhang_nhacungcap
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION portal_v2.partner_target_check();

-- Merge, undo, code numbering and catalogue writes of one unit run one after another (SPEC 4.5).
CREATE OR REPLACE FUNCTION portal_v2.partner_lock(p_mst text)
RETURNS void LANGUAGE sql AS $$
SELECT pg_advisory_xact_lock(hashtextextended('partner|' || p_mst, 0))
$$;

-- Posting only reads the catalogue: many postings together, but never during a merge.
CREATE OR REPLACE FUNCTION portal_v2.partner_lock_shared(p_mst text)
RETURNS void LANGUAGE sql AS $$
SELECT pg_advisory_xact_lock_shared(hashtextextended('partner|' || p_mst, 0))
$$;

CREATE OR REPLACE FUNCTION portal_v2.partner_code(p_number bigint)
RETURNS text LANGUAGE sql IMMUTABLE AS $$
SELECT 'DT' || lpad(p_number::text, greatest(5, length(p_number::text)), '0')
$$;

-- Highest DT number in use, counting the codes of the two old catalogues.
CREATE OR REPLACE FUNCTION portal_v2.partner_last_number(p_mst text)
RETURNS bigint LANGUAGE sql STABLE AS $$
SELECT coalesce(max(substring(code FROM '^DT([0-9]{1,12})$')::bigint), 0) FROM (
    SELECT id::text AS code FROM public.tblkhachhang_nhacungcap WHERE mst = p_mst
    UNION ALL SELECT old_id FROM portal_v2.partner_alias WHERE mst = p_mst
    UNION ALL SELECT id::text FROM public.tbldmkhachhang WHERE mst = p_mst
    UNION ALL SELECT id::text FROM public.tbldmnhacungcap WHERE mst = p_mst) used
$$;

-- A code that already names a partner, or did before the migration, is never given to a new partner (SPEC 4.3).
CREATE OR REPLACE FUNCTION portal_v2.partner_code_taken(p_mst text, p_code text)
RETURNS boolean LANGUAGE sql STABLE AS $$
SELECT EXISTS (SELECT FROM public.tblkhachhang_nhacungcap WHERE mst = p_mst AND id = p_code)
    OR EXISTS (SELECT FROM portal_v2.partner_alias WHERE mst = p_mst AND old_id = p_code)
$$;

-- What a stored code means today (SPEC 4.3): old code of the catalogue the line came from, then a partner code,
-- then a tax code that only one partner carries. Null means "Chưa xác định": nothing is guessed.
-- When no unmerged partner carries the tax code and all merged ones that do ended in the same partner, it is that one.
CREATE OR REPLACE FUNCTION portal_v2.partner_resolve(p_mst text, p_source text, p_code text)
RETURNS text LANGUAGE sql STABLE AS $$
SELECT coalesce(p.gop_vao, p.id)::text FROM (SELECT coalesce(
    (SELECT partner_id FROM portal_v2.partner_alias WHERE mst = p_mst AND source = p_source AND old_id = p_code),
    (SELECT id::text FROM public.tblkhachhang_nhacungcap WHERE mst = p_mst AND id = p_code),
    (SELECT CASE
        WHEN count(*) FILTER (WHERE gop_vao IS NULL) = 1 THEN min(id::text) FILTER (WHERE gop_vao IS NULL)
        WHEN count(*) FILTER (WHERE gop_vao IS NULL) = 0 AND count(DISTINCT coalesce(gop_vao, id)) = 1
            THEN min(coalesce(gop_vao, id)::text) END
     FROM public.tblkhachhang_nhacungcap WHERE mst = p_mst AND mst_kh_ncc = p_code AND p_code NOT IN ('', '-'))
) AS id) hit
JOIN public.tblkhachhang_nhacungcap p ON p.mst = p_mst AND p.id = hit.id
$$;

-- The same rule for many codes at once, for reports. p_sources and p_codes run side by side.
CREATE OR REPLACE FUNCTION portal_v2.partner_resolve_set(p_mst text, p_sources text[], p_codes text[])
RETURNS TABLE(source text, code text, partner_id text) LANGUAGE sql STABLE AS $$
WITH wanted AS (
    SELECT DISTINCT u.s, u.c FROM unnest(p_sources, p_codes) u(s, c) WHERE u.c <> ''
), partner AS (
    SELECT id::text AS id, nullif(nullif(mst_kh_ncc, ''), '-') AS tax, gop_vao::text AS gop_vao
    FROM public.tblkhachhang_nhacungcap WHERE mst = p_mst
), tax AS (
    SELECT p.tax, count(*) FILTER (WHERE p.gop_vao IS NULL) AS unmerged, min(p.id) FILTER (WHERE p.gop_vao IS NULL) AS unmerged_id,
        count(DISTINCT coalesce(p.gop_vao, p.id)) AS roots, min(coalesce(p.gop_vao, p.id)) AS root
    FROM partner p WHERE p.tax IS NOT NULL GROUP BY p.tax
)
SELECT w.s, w.c, coalesce(q.gop_vao, q.id)
FROM wanted w
LEFT JOIN portal_v2.partner_alias a ON a.mst = p_mst AND a.source = w.s AND a.old_id = w.c
LEFT JOIN partner d ON d.id = w.c
LEFT JOIN tax t ON t.tax = w.c
LEFT JOIN partner q ON q.id = coalesce(a.partner_id, d.id,
    CASE WHEN t.unmerged = 1 THEN t.unmerged_id WHEN t.unmerged = 0 AND t.roots = 1 THEN t.root END)
$$;

-- Which old catalogue a ledger line read its code from: the purchase screen offers customers on TK 331 (SPEC H3).
CREATE OR REPLACE FUNCTION portal_v2.partner_source(p_account text, p_purchase boolean)
RETURNS text LANGUAGE sql IMMUTABLE AS $$
SELECT CASE WHEN p_account LIKE '131%' THEN 'customer'
            WHEN p_account LIKE '331%' THEN CASE WHEN p_purchase THEN 'customer' ELSE 'supplier' END END
$$;

-- A code chosen or stored on a voucher being posted: as above, and among the partners of one tax code the only one
-- that already has the role of this account.
CREATE OR REPLACE FUNCTION portal_v2.partner_match(p_mst text, p_source text, p_code text)
RETURNS text LANGUAGE sql STABLE AS $$
SELECT coalesce(portal_v2.partner_resolve(p_mst, p_source, p_code),
    (SELECT CASE WHEN count(*) = 1 THEN min(id::text) END FROM public.tblkhachhang_nhacungcap
     WHERE mst = p_mst AND mst_kh_ncc = p_code AND p_code NOT IN ('', '-') AND gop_vao IS NULL
       AND CASE p_source WHEN 'customer' THEN khach_hang WHEN 'supplier' THEN nha_cungcap END))
$$;

-- Vouchers written by the purchase screen: its goods receipts and their payments.
CREATE OR REPLACE FUNCTION portal_v2.purchase_headers(p_mst text)
RETURNS SETOF text LANGUAGE sql STABLE AS $$
SELECT header_id::text FROM purchase.receipt WHERE mst = p_mst AND header_id IS NOT NULL
UNION
SELECT p.header_id::text FROM purchase.payment p JOIN purchase.receipt r ON r.id = p.receipt WHERE r.mst = p_mst
$$;

-- TK 131 and 331 of a period by common partner (SPEC D1, D2). Accounts stay apart and nothing is offset; a code
-- that names no partner keeps its own line, so the account totals always equal the ledger.
CREATE OR REPLACE FUNCTION portal_v2.partner_debt_rows(p_mst text, p_from date, p_to date)
RETURNS TABLE(account text, object text, resolved boolean, partner_code text, partner_name text, partner_tax_code text,
    lines bigint, debit numeric, credit numeric) LANGUAGE sql STABLE AS $$
WITH header AS (
    SELECT portal_v2.purchase_headers(p_mst) AS id
), line AS (
    SELECT t.sohieutk::text AS account, nullif(t.doituong, '')::text AS code, t.so_tien_no, t.so_tien_co,
        portal_v2.partner_source(t.sohieutk, h.id IS NOT NULL) AS source
    FROM public.tblgiaodich_taikhoan t LEFT JOIN header h ON h.id = t.hdr_id
    WHERE t.mst = p_mst AND t.ngay_ct >= p_from AND t.ngay_ct < p_to + 1 AND left(t.sohieutk, 3) IN ('131', '331')
), grouped AS (
    SELECT l.account, l.source, l.code, count(*) AS lines, sum(l.so_tien_no) AS debit, sum(l.so_tien_co) AS credit
    FROM line l GROUP BY l.account, l.source, l.code
), found AS (
    SELECT r.* FROM (SELECT array_agg(g.source) AS sources, array_agg(g.code) AS codes FROM grouped g
                     WHERE g.code IS NOT NULL) w
    CROSS JOIN LATERAL portal_v2.partner_resolve_set(p_mst, w.sources, w.codes) r
)
SELECT g.account, coalesce(f.partner_id, g.code), f.partner_id IS NOT NULL, f.partner_id,
    k.ten_congty::text, k.mst_kh_ncc::text, sum(g.lines)::bigint, sum(g.debit), sum(g.credit)
FROM grouped g
LEFT JOIN found f ON f.source = g.source AND f.code = g.code
LEFT JOIN public.tblkhachhang_nhacungcap k ON k.mst = p_mst AND k.id = f.partner_id
GROUP BY g.account, coalesce(f.partner_id, g.code), f.partner_id, k.ten_congty, k.mst_kh_ncc
$$;

-- Names for the object codes of ledger and entry lines (SPEC D3). The three arrays run side by side;
-- p_sources is '' for an account that has no partner side.
CREATE OR REPLACE FUNCTION portal_v2.object_names(p_mst text, p_accounts text[], p_sources text[], p_codes text[])
RETURNS TABLE(account text, source text, code text, name text) LANGUAGE sql STABLE AS $$
WITH wanted AS (
    SELECT DISTINCT u.a, u.s, u.c FROM unnest(p_accounts, p_sources, p_codes) u(a, s, c) WHERE u.c <> ''
), kind AS (
    SELECT x.a, portal_v2.account_detail_source(p_mst, x.a) AS detail_source FROM (SELECT DISTINCT a FROM wanted) x
), partner AS (
    SELECT r.source, r.code, k.ten_congty::text AS name
    FROM (SELECT array_agg(s) AS sources, array_agg(c) AS codes FROM wanted WHERE s <> '') w
    CROSS JOIN LATERAL portal_v2.partner_resolve_set(p_mst, w.sources, w.codes) r
    JOIN public.tblkhachhang_nhacungcap k ON k.mst = p_mst AND k.id = r.partner_id
), detail AS (
    SELECT d.sohieutk::text AS a, d.ma_chitiet::text AS c, min(d.ten_chitiet) AS name
    FROM public.tbldmtaikhoan_chitiet d WHERE d.mst = p_mst GROUP BY 1, 2
), employee AS (
    SELECT e.ma_vattu::text AS c, min(e.ten_vattu) AS name FROM public.tbldmcanbo_141 e WHERE e.mst = p_mst GROUP BY 1
)
SELECT w.a, w.s, w.c, CASE
    WHEN w.a LIKE '141%' THEN coalesce(e.name, d.name)
    WHEN w.s <> '' AND k.detail_source = 'account_detail' THEN coalesce(d.name, p.name)
    WHEN w.s <> '' THEN p.name
    ELSE d.name END::text
FROM wanted w
JOIN kind k ON k.a = w.a
LEFT JOIN partner p ON p.source = w.s AND p.code = w.c
LEFT JOIN detail d ON d.a = w.a AND d.c = w.c
LEFT JOIN employee e ON e.c = w.c
$$;

-- SPEC B3: a partner used on the other side gets that role, and the history says which voucher did it.
CREATE OR REPLACE FUNCTION portal_v2.partner_add_role(p_mst text, p_id text, p_role text, p_actor text, p_ref text)
RETURNS void LANGUAGE sql AS $$
UPDATE public.tblkhachhang_nhacungcap SET
    khach_hang = coalesce(khach_hang, false) OR p_role = 'customer',
    nha_cungcap = coalesce(nha_cungcap, false) OR p_role = 'supplier',
    lich_su = lich_su || jsonb_build_object('action', 'add_role', 'role', p_role, 'actor', p_actor, 'at', now(), 'ref', p_ref),
    version = version + 1, updated_by = p_actor, updated_at = now()
WHERE mst = p_mst AND id = p_id
  AND NOT coalesce(CASE p_role WHEN 'customer' THEN khach_hang ELSE nha_cungcap END, false)
$$;

-- The code to write into a voucher line being posted. TK 131 and 331 get the common partner code; every other
-- object, and a code that names no partner, is written as sent. The submitted voucher itself is not changed.
CREATE OR REPLACE FUNCTION portal_v2.partner_post_code(p_mst text, p_account text, p_code text, p_actor text, p_ref text)
RETURNS text LANGUAGE plpgsql AS $$
DECLARE
    v_role text := CASE left(p_account, 3) WHEN '131' THEN 'customer' WHEN '331' THEN 'supplier' END;
    v_partner text;
BEGIN
    IF v_role IS NULL OR nullif(p_code, '') IS NULL
       OR portal_v2.account_detail_source(p_mst, p_account) IS NOT DISTINCT FROM 'account_detail' THEN
        RETURN p_code;
    END IF;
    v_partner := portal_v2.partner_match(p_mst, v_role, p_code);
    IF v_partner IS NULL THEN RETURN p_code; END IF;
    PERFORM portal_v2.partner_add_role(p_mst, v_partner, v_role, p_actor, p_ref);
    RETURN v_partner;
END $$;

CREATE OR REPLACE FUNCTION portal_v2.partner_add(p_one numeric, p_two numeric)
RETURNS numeric LANGUAGE sql IMMUTABLE AS $$
SELECT CASE WHEN p_one IS NOT NULL OR p_two IS NOT NULL THEN coalesce(p_one, 0) + coalesce(p_two, 0) END
$$;

-- What the kept card looks like after one more card is merged into it: openings and roles add up, and what the kept
-- card leaves blank is taken from the other one. The preview and the merge both use this.
CREATE OR REPLACE FUNCTION portal_v2.partner_combine(kept public.tblkhachhang_nhacungcap, other public.tblkhachhang_nhacungcap)
RETURNS public.tblkhachhang_nhacungcap LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
    kept.du_no := portal_v2.partner_add(kept.du_no, other.du_no);
    kept.du_co := portal_v2.partner_add(kept.du_co, other.du_co);
    kept.du_no_ncc := portal_v2.partner_add(kept.du_no_ncc, other.du_no_ncc);
    kept.du_co_ncc := portal_v2.partner_add(kept.du_co_ncc, other.du_co_ncc);
    kept.khach_hang := coalesce(kept.khach_hang, false) OR coalesce(other.khach_hang, false);
    kept.nha_cungcap := coalesce(kept.nha_cungcap, false) OR coalesce(other.nha_cungcap, false);
    kept.mst_kh_ncc := coalesce(nullif(nullif(kept.mst_kh_ncc, ''), '-'), nullif(nullif(other.mst_kh_ncc, ''), '-'), kept.mst_kh_ncc);
    kept.ten_congty := coalesce(nullif(kept.ten_congty, ''), other.ten_congty);
    kept.dia_chi := coalesce(nullif(kept.dia_chi, ''), other.dia_chi);
    kept.huyen := coalesce(nullif(kept.huyen, ''), other.huyen);
    kept.tinh := coalesce(nullif(kept.tinh, ''), other.tinh);
    kept.dien_thoai := coalesce(nullif(kept.dien_thoai, ''), other.dien_thoai);
    kept.ten_giamdoc := coalesce(nullif(kept.ten_giamdoc, ''), other.ten_giamdoc);
    kept.ten_ketoan := coalesce(nullif(kept.ten_ketoan, ''), other.ten_ketoan);
    kept.linh_vuc_kd := coalesce(nullif(kept.linh_vuc_kd, ''), other.linh_vuc_kd);
    kept.email := coalesce(nullif(kept.email, ''), other.email);
    kept.tai_khoan := coalesce(nullif(kept.tai_khoan, ''), other.tai_khoan);
    kept.ngan_hang := coalesce(nullif(kept.ngan_hang, ''), other.ngan_hang);
    RETURN kept;
END $$;

-- Ledger lines on TK 131 and 331 written with this very code; an undo compares it with the number at the merge.
CREATE OR REPLACE FUNCTION portal_v2.partner_role_lines(p_mst text, p_id text)
RETURNS jsonb LANGUAGE sql STABLE AS $$
SELECT jsonb_build_object('131', count(*) FILTER (WHERE left(sohieutk, 3) = '131'),
                          '331', count(*) FILTER (WHERE left(sohieutk, 3) = '331'))
FROM public.tblgiaodich_taikhoan WHERE mst = p_mst AND doituong = p_id
$$;

-- Merge partners already validated by the caller, who holds partner_lock. Old codes follow gop_vao (SPEC C4).
-- p_values are the fields the user chose, under the names of the API.
CREATE OR REPLACE FUNCTION portal_v2.partner_merge_apply(p_mst text, p_kept text, p_merged text[], p_values jsonb,
    p_actor text, p_id uuid, p_request jsonb, p_lines jsonb DEFAULT NULL)
RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    kept public.tblkhachhang_nhacungcap;
    other public.tblkhachhang_nhacungcap;
    v_before jsonb;
    v_code text;
    v jsonb := coalesce(p_values, '{}'::jsonb);
BEGIN
    SELECT * INTO STRICT kept FROM public.tblkhachhang_nhacungcap WHERE mst = p_mst AND id = p_kept FOR UPDATE;
    v_before := jsonb_build_object('kept', to_jsonb(kept),
        'lines', coalesce(p_lines, portal_v2.partner_role_lines(p_mst, p_kept)),
        'merged', (SELECT jsonb_agg(to_jsonb(k) ORDER BY array_position(p_merged, k.id::text))
                   FROM public.tblkhachhang_nhacungcap k WHERE k.mst = p_mst AND k.id = ANY(p_merged)),
        'repointed', (SELECT coalesce(jsonb_agg(jsonb_build_object('id', k.id, 'gop_vao', k.gop_vao)), '[]'::jsonb)
                      FROM public.tblkhachhang_nhacungcap k WHERE k.mst = p_mst AND k.gop_vao = ANY(p_merged)));
    FOREACH v_code IN ARRAY p_merged LOOP
        SELECT * INTO STRICT other FROM public.tblkhachhang_nhacungcap WHERE mst = p_mst AND id = v_code FOR UPDATE;
        kept := portal_v2.partner_combine(kept, other);
    END LOOP;
    IF v ? 'name' THEN kept.ten_congty := nullif(btrim(v->>'name'), ''); END IF;
    IF v ? 'tax_code' THEN kept.mst_kh_ncc := nullif(btrim(v->>'tax_code'), ''); END IF;
    IF v ? 'address' THEN kept.dia_chi := nullif(btrim(v->>'address'), ''); END IF;
    IF v ? 'district' THEN kept.huyen := nullif(btrim(v->>'district'), ''); END IF;
    IF v ? 'province' THEN kept.tinh := nullif(btrim(v->>'province'), ''); END IF;
    IF v ? 'phone' THEN kept.dien_thoai := nullif(btrim(v->>'phone'), ''); END IF;
    IF v ? 'email' THEN kept.email := nullif(btrim(v->>'email'), ''); END IF;
    IF v ? 'director' THEN kept.ten_giamdoc := nullif(btrim(v->>'director'), ''); END IF;
    IF v ? 'accountant' THEN kept.ten_ketoan := nullif(btrim(v->>'accountant'), ''); END IF;
    IF v ? 'business' THEN kept.linh_vuc_kd := nullif(btrim(v->>'business'), ''); END IF;

    UPDATE public.tblkhachhang_nhacungcap SET du_no = kept.du_no, du_co = kept.du_co, du_no_ncc = kept.du_no_ncc,
        du_co_ncc = kept.du_co_ncc, khach_hang = kept.khach_hang, nha_cungcap = kept.nha_cungcap,
        mst_kh_ncc = kept.mst_kh_ncc, ten_congty = kept.ten_congty, dia_chi = kept.dia_chi, huyen = kept.huyen,
        tinh = kept.tinh, dien_thoai = kept.dien_thoai, ten_giamdoc = kept.ten_giamdoc, ten_ketoan = kept.ten_ketoan,
        linh_vuc_kd = kept.linh_vuc_kd, email = kept.email, tai_khoan = kept.tai_khoan, ngan_hang = kept.ngan_hang,
        version = version + 1, updated_by = p_actor, updated_at = now()
    WHERE mst = p_mst AND id = p_kept;
    UPDATE public.tblkhachhang_nhacungcap SET gop_vao = p_kept WHERE mst = p_mst AND gop_vao = ANY(p_merged);
    UPDATE public.tblkhachhang_nhacungcap SET gop_vao = p_kept, version = version + 1, updated_by = p_actor,
        updated_at = now() WHERE mst = p_mst AND id = ANY(p_merged);
    SELECT v_before || jsonb_build_object('after', to_jsonb(k)) INTO v_before
        FROM public.tblkhachhang_nhacungcap k WHERE k.mst = p_mst AND k.id = p_kept;
    INSERT INTO portal_v2.partner_merge(id, mst, kept_id, merged_ids, kept_values, before, request, actor)
    VALUES (p_id, p_mst, p_kept, p_merged, p_values, v_before, p_request, p_actor);
END $$;

-- SPEC 4.2. Every card of the two old catalogues becomes a partner once; p_mst null converts every unit.
CREATE OR REPLACE FUNCTION portal_v2.partner_migrate_v1(p_mst text)
RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    v_mst text;
    r record;
    v_code text;
    v_last bigint;
    v_new_customers text[];
    v_new_suppliers text[];
    v_cards integer := 0;
    v_pairs integer := 0;
    v_one text;
    v_two text;
    v_counts jsonb;
BEGIN
    FOR v_mst IN
        SELECT u.mst FROM (SELECT mst FROM public.tbldmkhachhang UNION SELECT mst FROM public.tbldmnhacungcap) u
        WHERE p_mst IS NULL OR u.mst = p_mst ORDER BY u.mst
    LOOP
        PERFORM portal_v2.partner_lock(v_mst);
        v_last := portal_v2.partner_last_number(v_mst);
        v_new_customers := '{}';
        v_new_suppliers := '{}';
        v_counts := NULL;
        FOR r IN
            SELECT c.* FROM (
                SELECT 'customer' AS source, k.id, k.mst_kh_ncc, k.ten_congty, k.du_no, k.du_co, k.dia_chi, k.huyen, k.tinh,
                    k.dien_thoai, k.ten_giamdoc, k.ten_ketoan, k.linh_vuc_kd, k.khach_hang, k.nha_cungcap, k.tai_khoan,
                    k.ngan_hang, k.cap, k.email, k.trang_thai,
                    EXISTS (SELECT FROM public.tbldmnhacungcap o WHERE o.mst = k.mst AND o.id = k.id) AS shared
                FROM public.tbldmkhachhang k WHERE k.mst = v_mst
                UNION ALL
                SELECT 'supplier', k.id, k.mst_kh_ncc, k.ten_congty, k.du_no, k.du_co, k.dia_chi, k.huyen, k.tinh,
                    k.dien_thoai, k.ten_giamdoc, k.ten_ketoan, k.linh_vuc_kd, k.khach_hang, k.nha_cungcap, k.tai_khoan,
                    k.ngan_hang, k.cap, k.email, k.trang_thai,
                    EXISTS (SELECT FROM public.tbldmkhachhang o WHERE o.mst = k.mst AND o.id = k.id)
                FROM public.tbldmnhacungcap k WHERE k.mst = v_mst) c
            WHERE NOT EXISTS (SELECT FROM portal_v2.partner_alias a
                              WHERE a.mst = v_mst AND a.source = c.source AND a.old_id = c.id)
            ORDER BY c.source, c.id
        LOOP
            -- A code used by both catalogues names two cards, maybe two companies: both get a new one.
            IF r.id <> '' AND length(r.id) <= 15 AND NOT r.shared AND NOT portal_v2.partner_code_taken(v_mst, r.id) THEN
                v_code := r.id;
            ELSE
                v_last := v_last + 1;
                v_code := portal_v2.partner_code(v_last);
            END IF;
            INSERT INTO public.tblkhachhang_nhacungcap(id, mst, mst_kh_ncc, ten_congty, du_no, du_co, du_no_ncc, du_co_ncc,
                dia_chi, huyen, tinh, dien_thoai, ten_giamdoc, ten_ketoan, linh_vuc_kd, khach_hang, nha_cungcap,
                tai_khoan, ngan_hang, cap, email, trang_thai, updated_by, updated_at)
            VALUES (v_code, v_mst, nullif(btrim(r.mst_kh_ncc), ''), r.ten_congty,
                CASE WHEN r.source = 'customer' THEN r.du_no END, CASE WHEN r.source = 'customer' THEN r.du_co END,
                CASE WHEN r.source = 'supplier' THEN r.du_no END, CASE WHEN r.source = 'supplier' THEN r.du_co END,
                r.dia_chi, r.huyen, r.tinh, r.dien_thoai, r.ten_giamdoc, r.ten_ketoan, r.linh_vuc_kd,
                r.source = 'customer' OR coalesce(r.khach_hang, false),
                r.source = 'supplier' OR coalesce(r.nha_cungcap, false),
                r.tai_khoan, r.ngan_hang, r.cap, r.email, coalesce(r.trang_thai, 1), 'migration', now());
            INSERT INTO portal_v2.partner_alias(mst, source, old_id, partner_id) VALUES (v_mst, r.source, r.id, v_code);
            v_cards := v_cards + 1;
            IF r.source = 'customer' THEN
                v_new_customers := v_new_customers || r.id::text;
            ELSE
                v_new_suppliers := v_new_suppliers || r.id::text;
            END IF;
        END LOOP;

        -- Merge by itself only when nothing is in doubt: one card on each side with that tax code, the same name,
        -- and no other detail that says otherwise. tools/partner_audit.sql applies the same rule.
        FOR r IN
            WITH card AS (
                SELECT s.source, s.id::text AS id, nullif(nullif(btrim(s.mst_kh_ncc), ''), '-') AS tax,
                    portal_v2.partner_name_key(s.ten_congty) AS name_key, portal_v2.partner_name_key(s.dia_chi) AS address_key,
                    nullif(regexp_replace(coalesce(s.dien_thoai, ''), '\D', '', 'g'), '') AS phone_key,
                    nullif(lower(btrim(s.email)), '') AS email_key
                FROM (SELECT 'customer' AS source, id, mst_kh_ncc, ten_congty, dia_chi, dien_thoai, email
                      FROM public.tbldmkhachhang WHERE mst = v_mst
                      UNION ALL
                      SELECT 'supplier', id, mst_kh_ncc, ten_congty, dia_chi, dien_thoai, email
                      FROM public.tbldmnhacungcap WHERE mst = v_mst) s
            ), single AS (
                SELECT c.*, count(*) OVER (PARTITION BY c.source, c.tax) AS same_tax FROM card c WHERE c.tax IS NOT NULL
            )
            SELECT c.id AS customer_id, s.id AS supplier_id
            FROM single c JOIN single s ON s.tax = c.tax AND c.source = 'customer' AND s.source = 'supplier'
            WHERE c.same_tax = 1 AND s.same_tax = 1 AND c.name_key = s.name_key
              AND NOT coalesce(c.address_key <> s.address_key, false)
              AND NOT coalesce(c.phone_key <> s.phone_key, false)
              AND NOT coalesce(c.email_key <> s.email_key, false)
              AND (c.id = ANY(v_new_customers) OR s.id = ANY(v_new_suppliers))
            ORDER BY c.tax
        LOOP
            SELECT partner_id INTO v_one FROM portal_v2.partner_alias
                WHERE mst = v_mst AND source = 'customer' AND old_id = r.customer_id;
            SELECT partner_id INTO v_two FROM portal_v2.partner_alias
                WHERE mst = v_mst AND source = 'supplier' AND old_id = r.supplier_id;
            -- A pair a person already merged or separated again is left alone.
            CONTINUE WHEN v_one = v_two
                OR (SELECT count(*) FROM public.tblkhachhang_nhacungcap
                    WHERE mst = v_mst AND id IN (v_one, v_two) AND gop_vao IS NULL) <> 2
                OR EXISTS (SELECT FROM portal_v2.partner_merge m WHERE m.mst = v_mst
                           AND (m.kept_id IN (v_one, v_two) OR m.merged_ids && ARRAY[v_one, v_two]));
            -- The ledger has no index on the object code, so it is read once for all pairs of the unit.
            IF v_counts IS NULL THEN
                SELECT coalesce(jsonb_object_agg(l.doituong, l.lines), '{}'::jsonb) INTO v_counts FROM (
                    SELECT doituong, jsonb_build_object('131', count(*) FILTER (WHERE left(sohieutk, 3) = '131'),
                        '331', count(*) FILTER (WHERE left(sohieutk, 3) = '331')) AS lines
                    FROM public.tblgiaodich_taikhoan WHERE mst = v_mst AND doituong <> '' GROUP BY doituong) l;
            END IF;
            PERFORM portal_v2.partner_merge_apply(v_mst, v_one, ARRAY[v_two], NULL, 'migration', gen_random_uuid(), NULL,
                coalesce(v_counts->v_one, '{"131":0,"331":0}'::jsonb));
            v_pairs := v_pairs + 1;
        END LOOP;
    END LOOP;
    RETURN jsonb_build_object('cards', v_cards, 'merged_pairs', v_pairs);
END $$;

-- ---- catalogue screens (SPEC 5.1) ----
-- The three table codes of POST /dm/*: the two old ones keep working and only force their role.

-- The partner choices of the entry screens, in the columns the old catalogue procedure returned.
CREATE OR REPLACE PROCEDURE portal_v2.partner_options_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_table text := lower(coalesce(p->>'table_code', ''));
    v_role text;
    v_page integer := coalesce((p->>'page')::smallint - 1, 0);
    v_size integer := coalesce((p->>'size')::smallint, 50);
BEGIN
    IF v_table NOT IN ('tbldmkhachhang', 'tbldmnhacungcap', 'tblkhachhang_nhacungcap') THEN
        RAISE EXCEPTION 'Danh mục không hợp lệ.' USING ERRCODE = 'V0400';
    END IF;
    v_role := CASE v_table WHEN 'tbldmkhachhang' THEN 'customer' WHEN 'tbldmnhacungcap' THEN 'supplier'
                           ELSE nullif(p->>'role', '') END;
    OPEN p_result FOR
    SELECT k.id, k.mst, k.mst_kh_ncc, k.ten_congty,
        CASE WHEN v_table = 'tbldmnhacungcap' THEN k.du_no_ncc ELSE k.du_no END AS du_no,
        CASE WHEN v_table = 'tbldmnhacungcap' THEN k.du_co_ncc ELSE k.du_co END AS du_co,
        k.dia_chi, k.huyen, k.tinh, k.dien_thoai, k.ten_giamdoc, k.ten_ketoan, k.linh_vuc_kd, k.khach_hang,
        k.nha_cungcap, k.tai_khoan, k.ngan_hang, k.cap
    FROM public.tblkhachhang_nhacungcap k
    WHERE k.mst = p #>> '{user,tax_code}' AND k.gop_vao IS NULL AND coalesce(k.trang_thai, 1) = 1
      AND (v_role IS NULL OR (v_role = 'customer' AND k.khach_hang) OR (v_role = 'supplier' AND k.nha_cungcap))
    ORDER BY k.id DESC LIMIT v_size OFFSET v_page * v_size;
END $$;

-- Add or edit a partner. Old table codes overwrite the card as before; the new table code writes only the fields it
-- sends. Returns one row: outcome ok | exists | merged | version_conflict | taken | invalid.
CREATE OR REPLACE PROCEDURE portal_v2.partner_save_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(p #>> '{user,tax_code}', '');
    v_actor text := coalesce(nullif(p #>> '{user,uid}', ''), 'user');
    v_table text := lower(coalesce(p->>'table_code', ''));
    v_full boolean;
    v_role text;
    v_id text := nullif(btrim(p->>'id'), '');
    v_tax text;
    v_message text;
    v_partners jsonb;
    v_number bigint;
    cur public.tblkhachhang_nhacungcap;
    v_exists boolean := false;
BEGIN
    IF v_mst IS NULL OR v_table NOT IN ('tbldmkhachhang', 'tbldmnhacungcap', 'tblkhachhang_nhacungcap') THEN
        RAISE EXCEPTION 'Đơn vị hoặc danh mục không hợp lệ.' USING ERRCODE = 'V0400';
    END IF;
    v_full := v_table <> 'tblkhachhang_nhacungcap';
    v_role := CASE v_table WHEN 'tbldmkhachhang' THEN 'customer' WHEN 'tbldmnhacungcap' THEN 'supplier'
                           ELSE nullif(p->>'role', '') END;
    PERFORM portal_v2.partner_lock(v_mst);
    IF v_id IS NOT NULL THEN
        SELECT * INTO cur FROM public.tblkhachhang_nhacungcap WHERE mst = v_mst AND id = v_id FOR UPDATE;
        v_exists := FOUND;
    END IF;

    IF v_exists AND cur.gop_vao IS NOT NULL THEN
        OPEN p_result FOR SELECT 'merged' AS outcome, v_id AS id, cur.gop_vao::text AS kept;
        RETURN;
    ELSIF v_exists AND coalesce((p->>'is_new')::boolean, false) THEN
        OPEN p_result FOR SELECT 'taken' AS outcome, v_id AS id;
        RETURN;
    ELSIF v_exists AND p->>'version' IS NOT NULL AND p->>'version' <> cur.version::text THEN
        OPEN p_result FOR SELECT 'version_conflict' AS outcome, v_id AS id;
        RETURN;
    ELSIF NOT v_exists AND v_id IS NOT NULL AND portal_v2.partner_code_taken(v_mst, v_id) THEN
        OPEN p_result FOR SELECT 'taken' AS outcome, v_id AS id;
        RETURN;
    ELSIF NOT v_exists AND length(v_id) > 15 THEN
        OPEN p_result FOR SELECT 'invalid' AS outcome, v_id AS id, 'Mã đối tác tối đa 15 ký tự.' AS message;
        RETURN;
    END IF;

    IF v_full OR p ? 'mst_kh_ncc' THEN cur.mst_kh_ncc := nullif(btrim(p->>'mst_kh_ncc'), ''); END IF;
    IF v_full OR p ? 'ten_congty' THEN cur.ten_congty := p->>'ten_congty'; END IF;
    IF v_full OR p ? 'dia_chi' THEN cur.dia_chi := p->>'dia_chi'; END IF;
    IF v_full OR p ? 'huyen' THEN cur.huyen := p->>'huyen'; END IF;
    IF v_full OR p ? 'tinh' THEN cur.tinh := p->>'tinh'; END IF;
    IF v_full OR p ? 'dien_thoai' THEN cur.dien_thoai := p->>'dien_thoai'; END IF;
    IF v_full OR p ? 'ten_giamdoc' THEN cur.ten_giamdoc := p->>'ten_giamdoc'; END IF;
    IF v_full OR p ? 'ten_ketoan' THEN cur.ten_ketoan := p->>'ten_ketoan'; END IF;
    IF v_full OR p ? 'linh_vuc_kd' THEN cur.linh_vuc_kd := p->>'linh_vuc_kd'; END IF;
    IF v_full OR p ? 'tai_khoan' THEN cur.tai_khoan := p->>'tai_khoan'; END IF;
    IF v_full OR p ? 'ngan_hang' THEN cur.ngan_hang := p->>'ngan_hang'; END IF;
    IF v_full OR p ? 'cap' THEN cur.cap := nullif(p->>'cap', '')::integer; END IF;
    -- One old screen is one side: its openings are that side's openings.
    IF v_table = 'tbldmkhachhang' OR (NOT v_full AND p ? 'du_no') THEN cur.du_no := nullif(p->>'du_no', '')::numeric; END IF;
    IF v_table = 'tbldmkhachhang' OR (NOT v_full AND p ? 'du_co') THEN cur.du_co := nullif(p->>'du_co', '')::numeric; END IF;
    IF v_table = 'tbldmnhacungcap' THEN
        cur.du_no_ncc := nullif(p->>'du_no', '')::numeric;
        cur.du_co_ncc := nullif(p->>'du_co', '')::numeric;
    ELSIF NOT v_full THEN
        IF p ? 'du_no_ncc' THEN cur.du_no_ncc := nullif(p->>'du_no_ncc', '')::numeric; END IF;
        IF p ? 'du_co_ncc' THEN cur.du_co_ncc := nullif(p->>'du_co_ncc', '')::numeric; END IF;
    END IF;
    cur.khach_hang := coalesce(nullif(p->>'khach_hang', '')::boolean, cur.khach_hang, false) OR v_role IS NOT DISTINCT FROM 'customer';
    cur.nha_cungcap := coalesce(nullif(p->>'nha_cungcap', '')::boolean, cur.nha_cungcap, false) OR v_role IS NOT DISTINCT FROM 'supplier';
    IF v_full OR p ? 'trang_thai' THEN cur.trang_thai := coalesce(nullif(p->>'trang_thai', '')::smallint, 1); END IF;
    IF NOT (cur.khach_hang OR cur.nha_cungcap) THEN
        OPEN p_result FOR SELECT 'invalid' AS outcome, v_id AS id, 'Chọn ít nhất một vai trò: khách hàng hoặc nhà cung cấp.' AS message;
        RETURN;
    END IF;

    IF NOT v_exists THEN
        v_tax := nullif(cur.mst_kh_ncc, '-');
        -- Old screens cannot answer the question, so only the new table code is asked (SPEC 5.1).
        IF NOT v_full AND v_tax IS NOT NULL AND NOT coalesce((p->>'allow_duplicate')::boolean, false) THEN
            SELECT jsonb_agg(jsonb_build_object('id', k.id, 'name', k.ten_congty, 'address', k.dia_chi, 'roles',
                    to_jsonb(array_remove(ARRAY[CASE WHEN k.khach_hang THEN 'customer' END,
                                                CASE WHEN k.nha_cungcap THEN 'supplier' END], NULL))) ORDER BY k.id)
                INTO v_partners FROM public.tblkhachhang_nhacungcap k
                WHERE k.mst = v_mst AND k.mst_kh_ncc = v_tax AND k.gop_vao IS NULL;
            IF v_partners IS NOT NULL THEN
                OPEN p_result FOR SELECT 'exists' AS outcome, v_id AS id, v_partners AS partners;
                RETURN;
            END IF;
        END IF;
        IF v_id IS NULL THEN
            v_number := portal_v2.partner_last_number(v_mst) + 1;
            v_id := portal_v2.partner_code(v_number);
        END IF;
        INSERT INTO public.tblkhachhang_nhacungcap(id, mst, mst_kh_ncc, ten_congty, du_no, du_co, du_no_ncc, du_co_ncc,
            dia_chi, huyen, tinh, dien_thoai, ten_giamdoc, ten_ketoan, linh_vuc_kd, khach_hang, nha_cungcap, tai_khoan,
            ngan_hang, cap, trang_thai, updated_by, updated_at)
        VALUES (v_id, v_mst, cur.mst_kh_ncc, cur.ten_congty, cur.du_no, cur.du_co, cur.du_no_ncc, cur.du_co_ncc,
            cur.dia_chi, cur.huyen, cur.tinh, cur.dien_thoai, cur.ten_giamdoc, cur.ten_ketoan, cur.linh_vuc_kd,
            cur.khach_hang, cur.nha_cungcap, cur.tai_khoan, cur.ngan_hang, cur.cap, coalesce(cur.trang_thai, 1),
            v_actor, now());
    ELSE
        UPDATE public.tblkhachhang_nhacungcap SET mst_kh_ncc = cur.mst_kh_ncc, ten_congty = cur.ten_congty,
            du_no = cur.du_no, du_co = cur.du_co, du_no_ncc = cur.du_no_ncc, du_co_ncc = cur.du_co_ncc,
            dia_chi = cur.dia_chi, huyen = cur.huyen, tinh = cur.tinh, dien_thoai = cur.dien_thoai,
            ten_giamdoc = cur.ten_giamdoc, ten_ketoan = cur.ten_ketoan, linh_vuc_kd = cur.linh_vuc_kd,
            khach_hang = cur.khach_hang, nha_cungcap = cur.nha_cungcap, tai_khoan = cur.tai_khoan,
            ngan_hang = cur.ngan_hang, cap = cur.cap, trang_thai = cur.trang_thai, version = version + 1,
            updated_by = v_actor, updated_at = now()
        WHERE mst = v_mst AND id = v_id;
    END IF;
    OPEN p_result FOR SELECT 'ok' AS outcome, v_id AS id;
END $$;

-- Deactivate or use again (SPEC A5: nothing is deleted). A partner is one thing, so both roles follow.
CREATE OR REPLACE PROCEDURE portal_v2.partner_status_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(p #>> '{user,tax_code}', '');
    v_id text := nullif(btrim(p->>'id'), '');
    v_target text;
BEGIN
    IF v_mst IS NULL OR coalesce(p->>'trang_thai', '') NOT IN ('0', '1') THEN
        RAISE EXCEPTION 'Trạng thái đối tác không hợp lệ.' USING ERRCODE = 'V0400';
    END IF;
    PERFORM portal_v2.partner_lock(v_mst);
    SELECT gop_vao INTO v_target FROM public.tblkhachhang_nhacungcap WHERE mst = v_mst AND id = v_id FOR UPDATE;
    IF NOT FOUND THEN
        OPEN p_result FOR SELECT 'missing' AS outcome, v_id AS id;
    ELSIF v_target IS NOT NULL THEN
        OPEN p_result FOR SELECT 'merged' AS outcome, v_id AS id, v_target AS kept;
    ELSE
        UPDATE public.tblkhachhang_nhacungcap SET trang_thai = (p->>'trang_thai')::smallint, version = version + 1,
            updated_by = coalesce(nullif(p #>> '{user,uid}', ''), 'user'), updated_at = now()
        WHERE mst = v_mst AND id = v_id;
        OPEN p_result FOR SELECT 'ok' AS outcome, v_id AS id;
    END IF;
END $$;

-- POST /dm/update of the Đợt 1 screens (update_type KH-NCC): the two role boxes of a card.
CREATE OR REPLACE PROCEDURE portal_v2.partner_roles_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(p #>> '{user,tax_code}', '');
    v_id text := nullif(btrim(p->>'id'), '');
    cur public.tblkhachhang_nhacungcap;
BEGIN
    IF coalesce(p->>'update_type', '') <> 'KH-NCC' THEN
        OPEN p_result FOR SELECT 'ok' AS outcome, v_id AS id;
        RETURN;
    END IF;
    PERFORM portal_v2.partner_lock(v_mst);
    SELECT * INTO cur FROM public.tblkhachhang_nhacungcap WHERE mst = v_mst AND id = v_id FOR UPDATE;
    IF NOT FOUND THEN
        OPEN p_result FOR SELECT 'missing' AS outcome, v_id AS id;
        RETURN;
    ELSIF cur.gop_vao IS NOT NULL THEN
        OPEN p_result FOR SELECT 'merged' AS outcome, v_id AS id, cur.gop_vao::text AS kept;
        RETURN;
    END IF;
    cur.khach_hang := coalesce(nullif(p->>'khach_hang', '')::boolean, cur.khach_hang, false);
    cur.nha_cungcap := coalesce(nullif(p->>'nha_cungcap', '')::boolean, cur.nha_cungcap, false);
    IF NOT (cur.khach_hang OR cur.nha_cungcap) THEN
        OPEN p_result FOR SELECT 'invalid' AS outcome, v_id AS id, 'Chọn ít nhất một vai trò: khách hàng hoặc nhà cung cấp.' AS message;
        RETURN;
    END IF;
    UPDATE public.tblkhachhang_nhacungcap SET khach_hang = cur.khach_hang, nha_cungcap = cur.nha_cungcap,
        version = version + 1, updated_by = coalesce(nullif(p #>> '{user,uid}', ''), 'user'), updated_at = now()
    WHERE mst = v_mst AND id = v_id;
    OPEN p_result FOR SELECT 'ok' AS outcome, v_id AS id;
END $$;

-- ---- merging partners (SPEC 3.C, 5.2) ----
CREATE OR REPLACE FUNCTION portal_v2.partner_card(k public.tblkhachhang_nhacungcap)
RETURNS jsonb LANGUAGE sql STABLE AS $$
SELECT jsonb_build_object('id', k.id, 'name', k.ten_congty, 'tax_code', k.mst_kh_ncc, 'address', k.dia_chi,
    'district', k.huyen, 'province', k.tinh, 'phone', k.dien_thoai, 'email', k.email, 'director', k.ten_giamdoc,
    'accountant', k.ten_ketoan, 'business', k.linh_vuc_kd,
    'roles', to_jsonb(array_remove(ARRAY[CASE WHEN k.khach_hang THEN 'customer' END,
                                         CASE WHEN k.nha_cungcap THEN 'supplier' END], NULL)),
    'active', coalesce(k.trang_thai, 1) = 1, 'version', k.version)
$$;

-- Only the unit manager merges and undoes (SPEC C6).
CREATE OR REPLACE FUNCTION portal_v2.partner_manager(p_mst text, p_uid text)
RETURNS boolean LANGUAGE sql STABLE AS $$
SELECT EXISTS (SELECT FROM portal_v2.unit_access WHERE mst = p_mst AND user_id = p_uid AND role = 'manager')
$$;

-- The 2 to 10 partners of {keep, merge[]}, the kept one first. Codes of another unit are simply not found.
CREATE OR REPLACE FUNCTION portal_v2.partner_selection(p_mst text, p jsonb)
RETURNS text[] LANGUAGE plpgsql AS $$
DECLARE
    v_merge jsonb := CASE WHEN jsonb_typeof(p->'merge') = 'array' THEN p->'merge' ELSE '[]'::jsonb END;
    v_ids text[];
    v_id text;
    v_target text;
    v_field text;
BEGIN
    IF coalesce(jsonb_typeof(p->'keep'), '') <> 'string' OR btrim(p->>'keep') = ''
       OR jsonb_array_length(v_merge) NOT BETWEEN 1 AND 9
       OR EXISTS (SELECT FROM jsonb_array_elements(v_merge) e WHERE jsonb_typeof(e) <> 'string') THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Chọn đối tác giữ lại và từ 1 đến 9 đối tác ghép vào.');
    END IF;
    v_ids := ARRAY[p->>'keep'] || ARRAY(SELECT e FROM jsonb_array_elements_text(v_merge) WITH ORDINALITY x(e, n) ORDER BY n);
    IF (SELECT count(DISTINCT x) FROM unnest(v_ids) x) <> cardinality(v_ids) THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Mỗi đối tác chỉ chọn một lần.');
    END IF;
    FOREACH v_id IN ARRAY v_ids LOOP
        v_field := CASE WHEN v_id = v_ids[1] THEN 'keep' ELSE 'merge' END;
        SELECT gop_vao INTO v_target FROM public.tblkhachhang_nhacungcap WHERE mst = p_mst AND id = v_id;
        IF NOT FOUND THEN
            PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy đối tác.');
        ELSIF v_target IS NOT NULL THEN
            RAISE EXCEPTION USING ERRCODE = 'V0409', MESSAGE = 'Đối tác ' || v_id || ' đã được ghép vào ' || v_target || '.',
                DETAIL = jsonb_build_object('code', 'partner_merged', 'errors', jsonb_build_array(
                    jsonb_build_object('field', v_field, 'partner_code', v_id, 'kept_code', v_target)))::text;
        END IF;
    END LOOP;
    RETURN v_ids;
END $$;

-- Suggested groups (same tax code; same name where a tax code is missing) and the merge history.
CREATE OR REPLACE PROCEDURE portal_v2.partner_merge_list_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_tab text := coalesce(nullif(p->>'tab', ''), 'suggested');
    v_page integer := coalesce((p->>'page')::integer, 1);
    v_size integer := coalesce((p->>'size')::integer, 25);
    v_term text := lower(btrim(coalesce(p->>'search', '')));
    v_name text := portal_v2.partner_name_key(p->>'search');
    v_may boolean := portal_v2.partner_manager(p->>'mst', p->>'uid');
BEGIN
    IF v_tab NOT IN ('suggested', 'done') OR v_page < 1 OR v_page > 1000000 OR v_size < 1 OR v_size > 100 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Bộ lọc danh sách ghép không hợp lệ.');
    END IF;

    IF v_tab = 'suggested' THEN
        OPEN p_result FOR
        WITH old_code AS (
            SELECT DISTINCT partner_id FROM portal_v2.partner_alias
            WHERE mst = v_mst AND v_term <> '' AND position(v_term IN lower(old_id)) > 0
        ), card AS (
            SELECT k.id::text AS id, nullif(nullif(btrim(k.mst_kh_ncc), ''), '-') AS tax,
                portal_v2.partner_name_key(k.ten_congty) AS name_key,
                v_term = '' OR position(v_term IN lower(k.id)) > 0 OR position(v_term IN lower(coalesce(k.mst_kh_ncc, ''))) > 0
                    OR coalesce(position(v_name IN portal_v2.partner_name_key(k.ten_congty)) > 0, false)
                    OR o.partner_id IS NOT NULL AS hit
            FROM public.tblkhachhang_nhacungcap k LEFT JOIN old_code o ON o.partner_id = k.id
            WHERE k.mst = v_mst AND k.gop_vao IS NULL
        ), grp AS (
            SELECT 'tax:' || tax AS key, 'tax_code' AS reason, false AS needs_check,
                array_agg(id ORDER BY id) AS ids, bool_or(hit) AS hit
            FROM card WHERE tax IS NOT NULL GROUP BY tax HAVING count(*) > 1
            UNION ALL
            -- Two different tax codes are two legal persons: then only the cards without one are put together.
            SELECT 'name:' || name_key, 'name', true,
                CASE WHEN count(DISTINCT tax) > 1 THEN array_agg(id ORDER BY id) FILTER (WHERE tax IS NULL)
                     ELSE array_agg(id ORDER BY id) END,
                CASE WHEN count(DISTINCT tax) > 1 THEN bool_or(hit) FILTER (WHERE tax IS NULL) ELSE bool_or(hit) END
            FROM card WHERE name_key IS NOT NULL GROUP BY name_key HAVING count(*) > 1 AND bool_or(tax IS NULL)
        ), found AS (
            SELECT * FROM grp WHERE cardinality(ids) > 1 AND hit
        ), shown AS (
            SELECT * FROM found ORDER BY needs_check, key LIMIT v_size OFFSET (v_page - 1) * v_size
        ), member AS (
            SELECT s.key, jsonb_agg(portal_v2.partner_card(k) ORDER BY k.id) AS partners
            FROM shown s CROSS JOIN LATERAL unnest(s.ids) m(id)
            JOIN public.tblkhachhang_nhacungcap k ON k.mst = v_mst AND k.id = m.id
            GROUP BY s.key
        )
        SELECT (SELECT count(*) FROM found)::integer AS total, v_page AS page, v_size AS size, v_may AS may_merge,
            coalesce((SELECT jsonb_agg(jsonb_build_object('key', s.key, 'reason', s.reason, 'needs_check', s.needs_check,
                    'partners', m.partners) ORDER BY s.needs_check, s.key)
                FROM shown s JOIN member m ON m.key = s.key), '[]'::jsonb) AS rows;
        RETURN;
    END IF;

    OPEN p_result FOR
    WITH found AS (
        SELECT m.* FROM portal_v2.partner_merge m WHERE m.mst = v_mst AND (v_term = ''
            OR EXISTS (SELECT FROM jsonb_array_elements(jsonb_build_array(m.before->'kept') || (m.before->'merged')) c
                       WHERE position(v_term IN lower(c->>'id')) > 0
                          OR position(v_term IN lower(coalesce(c->>'mst_kh_ncc', ''))) > 0
                          OR coalesce(position(v_name IN portal_v2.partner_name_key(c->>'ten_congty')) > 0, false)))
    ), shown AS (
        SELECT * FROM found ORDER BY at DESC, id LIMIT v_size OFFSET (v_page - 1) * v_size
    )
    SELECT (SELECT count(*) FROM found)::integer AS total, v_page AS page, v_size AS size, v_may AS may_merge,
        coalesce((SELECT jsonb_agg(jsonb_build_object('id', s.id, 'at', s.at, 'actor', s.actor,
                'kept', portal_v2.partner_card(jsonb_populate_record(NULL::public.tblkhachhang_nhacungcap, s.before->'kept')),
                'merged', (SELECT jsonb_agg(portal_v2.partner_card(jsonb_populate_record(NULL::public.tblkhachhang_nhacungcap, c))
                                            ORDER BY n) FROM jsonb_array_elements(s.before->'merged') WITH ORDINALITY x(c, n)),
                'values', coalesce(s.kept_values, '{}'::jsonb),
                'result', portal_v2.partner_card(jsonb_populate_record(NULL::public.tblkhachhang_nhacungcap, s.before->'after')),
                'undone_at', s.undone_at, 'undone_by', s.undone_by, 'undo_reason', s.undo_reason,
                'can_undo', v_may AND s.undone_at IS NULL AND NOT EXISTS (
                    SELECT FROM portal_v2.partner_merge n WHERE n.mst = v_mst AND n.undone_at IS NULL AND n.at > s.at
                        AND (n.kept_id = s.kept_id OR s.kept_id = ANY(n.merged_ids))))
            ORDER BY s.at DESC, s.id) FROM shown s), '[]'::jsonb) AS rows;
END $$;

-- What would happen: each card with its openings and TK 131/331 turnover, the fields that differ, and the result.
CREATE OR REPLACE PROCEDURE portal_v2.partner_merge_preview_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_ids text[];
    v_after public.tblkhachhang_nhacungcap;
    v_other public.tblkhachhang_nhacungcap;
    v_id text;
    v_partners jsonb;
    v_total jsonb;
BEGIN
    v_ids := portal_v2.partner_selection(v_mst, p);
    WITH line AS (
        SELECT partner_code AS id, left(account, 3) AS account, sum(lines) AS lines, sum(debit) AS debit,
            sum(credit) AS credit
        FROM portal_v2.partner_debt_rows(v_mst, date '1900-01-01', date '9999-12-31')
        WHERE partner_code = ANY(v_ids) GROUP BY 1, 2
    ), side AS (
        SELECT i.id, i.n, a.account, coalesce(l.lines, 0) AS lines, coalesce(l.debit, 0) AS debit,
            coalesce(l.credit, 0) AS credit
        FROM unnest(v_ids) WITH ORDINALITY i(id, n)
        CROSS JOIN (VALUES ('131'), ('331')) a(account)
        LEFT JOIN line l ON l.id = i.id AND l.account = a.account
    ), turnover AS (
        SELECT s.id, s.n, jsonb_object_agg(s.account,
            jsonb_build_object('lines', s.lines, 'debit', s.debit, 'credit', s.credit)) AS sides
        FROM side s GROUP BY s.id, s.n
    )
    SELECT (SELECT jsonb_agg(portal_v2.partner_card(k) || jsonb_build_object('du_no', k.du_no, 'du_co', k.du_co,
                    'du_no_ncc', k.du_no_ncc, 'du_co_ncc', k.du_co_ncc, 'turnover', t.sides) ORDER BY t.n)
            FROM turnover t JOIN public.tblkhachhang_nhacungcap k ON k.mst = v_mst AND k.id = t.id),
        (SELECT jsonb_object_agg(a.account, jsonb_build_object('lines', a.lines, 'debit', a.debit, 'credit', a.credit))
         FROM (SELECT account, sum(lines) AS lines, sum(debit) AS debit, sum(credit) AS credit FROM side GROUP BY account) a)
    INTO v_partners, v_total;

    SELECT * INTO v_after FROM public.tblkhachhang_nhacungcap WHERE mst = v_mst AND id = v_ids[1];
    FOREACH v_id IN ARRAY v_ids[2:] LOOP
        SELECT * INTO v_other FROM public.tblkhachhang_nhacungcap WHERE mst = v_mst AND id = v_id;
        v_after := portal_v2.partner_combine(v_after, v_other);
    END LOOP;

    OPEN p_result FOR
    SELECT v_ids[1] AS keep, v_partners AS partners,
        coalesce((SELECT jsonb_agg(jsonb_build_object('field', d.field, 'values', d.options) ORDER BY d.n) FROM (
            SELECT f.field, f.n,
                jsonb_agg(jsonb_build_object('id', c.card->>'id', 'value', c.card->>f.field) ORDER BY c.m) AS options
            FROM unnest(ARRAY['name', 'tax_code', 'address', 'district', 'province', 'phone', 'email', 'director',
                              'accountant', 'business']) WITH ORDINALITY f(field, n)
            CROSS JOIN jsonb_array_elements(v_partners) WITH ORDINALITY c(card, m)
            WHERE coalesce(btrim(c.card->>f.field), '') NOT IN ('', '-')
            GROUP BY f.field, f.n HAVING count(DISTINCT btrim(c.card->>f.field)) > 1) d), '[]'::jsonb) AS conflicts,
        portal_v2.partner_card(v_after) || jsonb_build_object('du_no', v_after.du_no, 'du_co', v_after.du_co,
            'du_no_ncc', v_after.du_no_ncc, 'du_co_ncc', v_after.du_co_ncc, 'turnover', v_total) AS after,
        (SELECT jsonb_object_agg(c->>'id', c->'version') FROM jsonb_array_elements(v_partners) c) AS versions,
        portal_v2.partner_manager(v_mst, p->>'uid') AS may_merge;
END $$;

-- Merge. The same id with the same content answers as the first time, so a repeated request merges once.
CREATE OR REPLACE PROCEDURE portal_v2.partner_merge_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_values jsonb := CASE WHEN coalesce(jsonb_typeof(p->'values'), 'null') = 'null' THEN '{}'::jsonb ELSE p->'values' END;
    v_request jsonb;
    v_id uuid;
    v_ids text[];
    v_field text;
    v_value jsonb;
    v_limit integer;
    v_code text;
    v_version integer;
    done portal_v2.partner_merge;
BEGIN
    IF NOT portal_v2.partner_manager(v_mst, p->>'uid') THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Chỉ quản trị đơn vị được ghép đối tác.');
    END IF;
    IF coalesce(p->>'id', '') !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Mã yêu cầu ghép không hợp lệ.');
    END IF;
    v_id := (p->>'id')::uuid;
    IF jsonb_typeof(v_values) <> 'object' THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Thông tin giữ lại không hợp lệ.');
    END IF;
    -- Only these fields, with the lengths of their columns (SPEC 5.2).
    FOR v_field, v_value IN SELECT key, value FROM jsonb_each(v_values) LOOP
        v_limit := CASE v_field WHEN 'name' THEN 150 WHEN 'tax_code' THEN 15 WHEN 'address' THEN 150 WHEN 'district' THEN 50
            WHEN 'province' THEN 50 WHEN 'phone' THEN 30 WHEN 'email' THEN 254 WHEN 'director' THEN 30
            WHEN 'accountant' THEN 30 WHEN 'business' THEN 100 END;
        IF v_limit IS NULL OR jsonb_typeof(v_value) NOT IN ('string', 'null')
           OR length(btrim(coalesce(v_values->>v_field, ''))) > v_limit
           OR (v_field = 'name' AND btrim(coalesce(v_values->>v_field, '')) = '') THEN
            RAISE EXCEPTION USING ERRCODE = 'V0400', MESSAGE = 'Thông tin giữ lại không hợp lệ.',
                DETAIL = jsonb_build_object('code', 'validation_failed', 'errors',
                    jsonb_build_array(jsonb_build_object('field', 'values.' || v_field)))::text;
        END IF;
    END LOOP;
    v_request := jsonb_build_object('keep', p->'keep', 'merge', p->'merge', 'values', v_values, 'versions', p->'versions');

    PERFORM portal_v2.partner_lock(v_mst);
    SELECT * INTO done FROM portal_v2.partner_merge WHERE id = v_id;
    IF FOUND THEN
        IF done.mst <> v_mst OR done.request IS DISTINCT FROM v_request THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed', 'Mã yêu cầu ghép đã dùng cho nội dung khác.');
        END IF;
        OPEN p_result FOR SELECT v_id::text AS id, portal_v2.partner_card(
            jsonb_populate_record(NULL::public.tblkhachhang_nhacungcap, done.before->'after')) AS partner;
        RETURN;
    END IF;

    v_ids := portal_v2.partner_selection(v_mst, p);
    FOREACH v_code IN ARRAY v_ids LOOP
        IF coalesce(jsonb_typeof(p->'versions'->v_code), '') <> 'number' THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed', 'Thiếu phiên bản của đối tác đã xem.');
        END IF;
        SELECT version INTO v_version FROM public.tblkhachhang_nhacungcap WHERE mst = v_mst AND id = v_code;
        IF (p->'versions'->>v_code)::numeric <> v_version THEN
            PERFORM portal_v2.fail('V0409', 'version_conflict', 'Đối tác đã được sửa. Xem lại trước khi ghép.');
        END IF;
    END LOOP;
    PERFORM portal_v2.partner_merge_apply(v_mst, v_ids[1], v_ids[2:], v_values, p->>'uid', v_id, v_request);
    OPEN p_result FOR SELECT v_id::text AS id, portal_v2.partner_card(k) AS partner
        FROM public.tblkhachhang_nhacungcap k WHERE k.mst = v_mst AND k.id = v_ids[1];
END $$;

-- Undo the latest merge of a partner (SPEC C5). Vouchers posted after the merge stay with the kept partner.
CREATE OR REPLACE PROCEDURE portal_v2.partner_merge_undo_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_uid text := p->>'uid';
    v_reason text := btrim(coalesce(p->>'reason', ''));
    m portal_v2.partner_merge;
    cur public.tblkhachhang_nhacungcap;
    v_b jsonb;
    v_a jsonb;
    v_c jsonb;
    v_restored jsonb;
    v_lines jsonb;
    v_key text;
    v_account text;
    v_result jsonb;
BEGIN
    IF NOT portal_v2.partner_manager(v_mst, v_uid) THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Chỉ quản trị đơn vị được hoàn tác ghép đối tác.');
    END IF;
    IF v_reason = '' OR length(v_reason) > 500 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Nhập lý do hoàn tác, tối đa 500 ký tự.');
    END IF;
    PERFORM portal_v2.partner_lock(v_mst);
    SELECT * INTO m FROM portal_v2.partner_merge WHERE mst = v_mst AND id::text = lower(p->>'id') FOR UPDATE;
    IF NOT FOUND THEN
        PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy lần ghép.');
    END IF;
    IF m.undone_at IS NOT NULL THEN
        OPEN p_result FOR SELECT m.id::text AS id, m.before->'undone' AS partners;
        RETURN;
    END IF;
    IF EXISTS (SELECT FROM portal_v2.partner_merge n WHERE n.mst = v_mst AND n.undone_at IS NULL AND n.at > m.at
               AND (n.kept_id = m.kept_id OR m.kept_id = ANY(n.merged_ids))) THEN
        PERFORM portal_v2.fail('V0409', 'merge_not_latest', 'Hoàn tác lần ghép sau của đối tác này trước.');
    END IF;

    UPDATE public.tblkhachhang_nhacungcap SET gop_vao = NULL, version = version + 1, updated_by = v_uid, updated_at = now()
    WHERE mst = v_mst AND id = ANY(m.merged_ids);
    UPDATE public.tblkhachhang_nhacungcap k SET gop_vao = r.gop_vao
    FROM jsonb_to_recordset(m.before->'repointed') r(id text, gop_vao text) WHERE k.mst = v_mst AND k.id = r.id;

    -- The kept card: what the merge changed goes back, what somebody changed afterwards stays.
    SELECT * INTO STRICT cur FROM public.tblkhachhang_nhacungcap WHERE mst = v_mst AND id = m.kept_id FOR UPDATE;
    v_b := m.before->'kept';
    v_a := m.before->'after';
    v_c := to_jsonb(cur);
    v_restored := v_c;
    FOREACH v_key IN ARRAY ARRAY['mst_kh_ncc', 'ten_congty', 'dia_chi', 'huyen', 'tinh', 'dien_thoai', 'ten_giamdoc',
                                 'ten_ketoan', 'linh_vuc_kd', 'email', 'tai_khoan', 'ngan_hang'] LOOP
        IF v_c->v_key = v_a->v_key THEN
            v_restored := jsonb_set(v_restored, ARRAY[v_key], v_b->v_key);
        END IF;
    END LOOP;
    -- Openings typed after the merge are kept: only the amount the merge added is taken away.
    FOREACH v_key IN ARRAY ARRAY['du_no', 'du_co', 'du_no_ncc', 'du_co_ncc'] LOOP
        IF v_c->v_key = v_a->v_key THEN
            v_restored := jsonb_set(v_restored, ARRAY[v_key], v_b->v_key);
        ELSIF v_a->v_key IS DISTINCT FROM v_b->v_key THEN
            v_restored := jsonb_set(v_restored, ARRAY[v_key], to_jsonb(coalesce((v_c->>v_key)::numeric, 0)
                - (coalesce((v_a->>v_key)::numeric, 0) - coalesce((v_b->>v_key)::numeric, 0))));
        END IF;
    END LOOP;
    -- A role that came with the merge goes away, unless the partner was posted on that account afterwards.
    v_lines := portal_v2.partner_role_lines(v_mst, m.kept_id);
    FOR v_key, v_account IN VALUES ('khach_hang', '131'), ('nha_cungcap', '331') LOOP
        IF v_c->v_key = v_a->v_key AND v_c->v_key = 'true'::jsonb AND v_b->v_key IS DISTINCT FROM 'true'::jsonb
           AND (v_lines->>v_account)::bigint <= (m.before->'lines'->>v_account)::bigint THEN
            v_restored := jsonb_set(v_restored, ARRAY[v_key], 'false'::jsonb);
        END IF;
    END LOOP;
    cur := jsonb_populate_record(cur, v_restored);
    IF cur.khach_hang IS NOT TRUE AND cur.nha_cungcap IS NOT TRUE THEN
        cur.khach_hang := (v_b->>'khach_hang')::boolean;
        cur.nha_cungcap := (v_b->>'nha_cungcap')::boolean;
    END IF;
    UPDATE public.tblkhachhang_nhacungcap SET du_no = cur.du_no, du_co = cur.du_co, du_no_ncc = cur.du_no_ncc,
        du_co_ncc = cur.du_co_ncc, khach_hang = cur.khach_hang, nha_cungcap = cur.nha_cungcap,
        mst_kh_ncc = cur.mst_kh_ncc, ten_congty = cur.ten_congty, dia_chi = cur.dia_chi, huyen = cur.huyen,
        tinh = cur.tinh, dien_thoai = cur.dien_thoai, ten_giamdoc = cur.ten_giamdoc, ten_ketoan = cur.ten_ketoan,
        linh_vuc_kd = cur.linh_vuc_kd, email = cur.email, tai_khoan = cur.tai_khoan, ngan_hang = cur.ngan_hang,
        version = version + 1, updated_by = v_uid, updated_at = now()
    WHERE mst = v_mst AND id = m.kept_id;

    SELECT jsonb_agg(portal_v2.partner_card(k) ORDER BY array_position(m.kept_id || m.merged_ids, k.id::text))
        INTO v_result FROM public.tblkhachhang_nhacungcap k WHERE k.mst = v_mst AND k.id = ANY(m.kept_id || m.merged_ids);
    UPDATE portal_v2.partner_merge SET undone_by = v_uid, undone_at = clock_timestamp(), undo_reason = v_reason,
        before = before || jsonb_build_object('undone', v_result) WHERE id = m.id;
    OPEN p_result FOR SELECT m.id::text AS id, v_result AS partners;
END $$;

REVOKE EXECUTE ON PROCEDURE portal_v2.partner_options_v1(text, refcursor), portal_v2.partner_save_v1(text, refcursor),
    portal_v2.partner_status_v1(text, refcursor), portal_v2.partner_roles_v1(text, refcursor),
    portal_v2.partner_merge_list_v1(text, refcursor), portal_v2.partner_merge_preview_v1(text, refcursor),
    portal_v2.partner_merge_v1(text, refcursor), portal_v2.partner_merge_undo_v1(text, refcursor) FROM PUBLIC;

REVOKE EXECUTE ON FUNCTION portal_v2.partner_name_key(text), portal_v2.partner_target_check(), portal_v2.partner_lock(text),
    portal_v2.purchase_headers(text), portal_v2.partner_debt_rows(text, date, date),
    portal_v2.object_names(text, text[], text[], text[]),
    portal_v2.partner_add_role(text, text, text, text, text), portal_v2.partner_post_code(text, text, text, text, text),
    portal_v2.partner_lock_shared(text), portal_v2.partner_code(bigint), portal_v2.partner_last_number(text),
    portal_v2.partner_code_taken(text, text), portal_v2.partner_resolve(text, text, text),
    portal_v2.partner_resolve_set(text, text[], text[]), portal_v2.partner_source(text, boolean),
    portal_v2.partner_match(text, text, text), portal_v2.partner_add(numeric, numeric),
    portal_v2.partner_merge_apply(text, text, text[], jsonb, text, uuid, jsonb, jsonb), portal_v2.partner_migrate_v1(text),
    portal_v2.partner_combine(public.tblkhachhang_nhacungcap, public.tblkhachhang_nhacungcap),
    portal_v2.partner_role_lines(text, text), portal_v2.partner_card(public.tblkhachhang_nhacungcap),
    portal_v2.partner_manager(text, text), portal_v2.partner_selection(text, jsonb)
    FROM PUBLIC;

SELECT portal_v2.partner_migrate_v1(NULL);
ANALYZE public.tblkhachhang_nhacungcap, portal_v2.partner_alias;

COMMIT;
