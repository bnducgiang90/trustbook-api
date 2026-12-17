BEGIN;

ALTER TABLE public.tbldmkhachhang
  ADD COLUMN IF NOT EXISTS email varchar(254);

ALTER TABLE public.tbldmnhacungcap
  ADD COLUMN IF NOT EXISTS email varchar(254);

ALTER TABLE public.tblchungtu_hdr
  ADD COLUMN IF NOT EXISTS email varchar(254);

ALTER TABLE public.tblchungtu_dtl_xuatvattu
  ADD COLUMN IF NOT EXISTS don_gia_ban numeric,
  ADD COLUMN IF NOT EXISTS thanh_tien_ban numeric;

CREATE TABLE IF NOT EXISTS portal_v2.partner_bank_account (
  mst text NOT NULL,
  partner_tax_code text NOT NULL,
  account_number text NOT NULL,
  bank_name text NOT NULL DEFAULT '',
  is_default boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (mst, partner_tax_code, account_number),
  CHECK (btrim(mst) <> ''),
  CHECK (btrim(partner_tax_code) <> ''),
  CHECK (btrim(account_number) <> '' AND char_length(account_number) <= 50),
  CHECK (char_length(bank_name) <= 150)
);

CREATE INDEX IF NOT EXISTS partner_bank_account_mst_partner_idx
  ON portal_v2.partner_bank_account (mst, partner_tax_code, is_default DESC, updated_at DESC);

CREATE OR REPLACE FUNCTION portal_v2.account_detail_source(p_mst text, p_account text)
RETURNS text LANGUAGE sql STABLE AS $$
SELECT CASE
  WHEN a.sohieutk IS NULL THEN NULL
  WHEN left(a.sohieutk, 3) = '141' THEN 'employee'
  WHEN coalesce(a.chitiet_doituong, 0) = 1 AND left(a.sohieutk, 3) = '131' THEN 'customer'
  WHEN coalesce(a.chitiet_doituong, 0) = 1 AND left(a.sohieutk, 3) = '331' THEN 'supplier'
  WHEN left(a.sohieutk, 4) IN ('1388', '3388') THEN 'account_detail'
  WHEN EXISTS (
    SELECT 1 FROM public.tbldmtaikhoan_chitiet d
    WHERE d.mst = a.mst AND d.sohieutk = a.sohieutk AND coalesce(d.trang_thai, 1) = 1
  ) THEN 'account_detail'
  ELSE NULL
END
FROM public.tbldmtaikhoan a
WHERE a.mst = p_mst AND a.sohieutk = p_account AND a.trang_thai = 1
LIMIT 1;
$$;

-- Which detail codes a line may carry, at submit and at posting. Accounts without a detail source accept anything.
CREATE OR REPLACE FUNCTION portal_v2.account_detail_valid(p_mst text, p_account text, p_detail text)
RETURNS boolean LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_source text := portal_v2.account_detail_source(p_mst, p_account);
    v_detail text := nullif(btrim(p_detail), '');
BEGIN
    IF v_source IS NULL THEN RETURN true; END IF;
    IF v_detail IS NULL THEN RETURN false; END IF;
    IF v_source IN ('customer','supplier') THEN
        -- Any active partner is accepted on TK 131 and 331, whatever its role (FEAT-PARTNER-MERGE-01, SPEC B2). Old
        -- codes of drafts still pass. A tax code that does not name one partner stays accepted when a partner of this
        -- role carries it, or carries it on a card merged into it, so that a voucher already submitted can be posted:
        -- the line keeps the tax code and reads "Chưa xác định" in reports. Submit refuses it, see below.
        RETURN EXISTS (SELECT FROM public.tblkhachhang_nhacungcap k
                WHERE k.mst=p_mst AND k.id=portal_v2.partner_resolve(p_mst,v_source,v_detail) AND coalesce(k.trang_thai,1)=1)
            OR (portal_v2.partner_resolve(p_mst,v_source,v_detail) IS NULL AND EXISTS (
                SELECT FROM public.tblkhachhang_nhacungcap k
                JOIN public.tblkhachhang_nhacungcap r ON r.mst=k.mst AND r.id=coalesce(k.gop_vao,k.id)
                WHERE k.mst=p_mst AND k.mst_kh_ncc=v_detail AND v_detail<>'-'
                  AND coalesce(r.trang_thai,1)=1 AND CASE v_source WHEN 'customer' THEN r.khach_hang ELSE r.nha_cungcap END));
    ELSIF v_source = 'employee' THEN
        RETURN EXISTS (SELECT FROM public.tbldmcanbo_141 e
            WHERE e.mst=p_mst AND e.ma_vattu=v_detail AND e.trang_thai=1);
    END IF;
    RETURN EXISTS (SELECT FROM public.tbldmtaikhoan_chitiet d
        WHERE d.mst=p_mst AND d.sohieutk=p_account AND d.ma_chitiet=v_detail AND coalesce(d.trang_thai,1)=1);
END $$;

-- p_one_partner is set at submit (SPEC 4.5): a new voucher on TK 131 or 331 has to say which partner it means, so a
-- tax code that several partners carry is refused there. "Chưa xác định" is for reading old lines, not for new ones.
CREATE OR REPLACE FUNCTION portal_v2.check_account_details(p_mst text, p_entries jsonb, p_one_partner boolean)
RETURNS void LANGUAGE plpgsql STABLE AS $$
DECLARE
    r record;
    v_source text;
    v_message text;
    v_link text;
    v_shared boolean;
BEGIN
    FOR r IN
        SELECT x.n::integer AS n, side.label, side.field, side.account, side.detail
        FROM jsonb_array_elements(p_entries) WITH ORDINALITY x(l,n)
        CROSS JOIN LATERAL (VALUES
            (1, 'Nợ', 'chiTietNo', x.l->>'debit', x.l->>'chiTietNo'),
            (2, 'Có', 'chiTietCo', x.l->>'credit', x.l->>'chiTietCo')) side(ord, label, field, account, detail)
        ORDER BY x.n, side.ord
    LOOP
        v_source := portal_v2.account_detail_source(p_mst, r.account);
        -- Accounts 131 and 331 store a partner code, except those that list their own detail codes.
        v_shared := p_one_partner AND left(r.account, 3) IN ('131', '331')
            AND v_source IS DISTINCT FROM 'account_detail'
            AND portal_v2.partner_resolve(p_mst, CASE left(r.account, 3) WHEN '131' THEN 'customer' ELSE 'supplier' END,
                    btrim(r.detail)) IS NULL
            AND EXISTS (SELECT FROM public.tblkhachhang_nhacungcap k
                    WHERE k.mst = p_mst AND k.mst_kh_ncc = btrim(r.detail) AND btrim(r.detail) <> '-');
        CONTINUE WHEN NOT v_shared AND portal_v2.account_detail_valid(p_mst, r.account, r.detail);
        v_link := NULL;
        IF v_shared THEN
            v_message := format('Dòng %s · Chi tiết %s TK %s: mã số thuế %s có nhiều đối tác. Chọn lại đối tác ở dòng này.',
                r.n, r.label, r.account, btrim(r.detail));
        ELSIF v_source = 'account_detail' AND left(r.account, 4) IN ('1388', '3388') AND NOT EXISTS (
                SELECT FROM public.tbldmtaikhoan_chitiet d
                WHERE d.mst=p_mst AND d.sohieutk=r.account AND coalesce(d.trang_thai,1)=1) THEN
            v_message := format('Dòng %s · TK %s chưa khai tài khoản chi tiết. Khai ở màn Quản lý tài khoản.', r.n, r.account);
            v_link := '/dm-tai-khoan/quan-ly';
        ELSIF nullif(btrim(r.detail), '') IS NULL THEN
            v_message := format('Dòng %s · Chi tiết %s TK %s chưa chọn %s.', r.n, r.label, r.account,
                CASE v_source WHEN 'customer' THEN 'khách hàng' WHEN 'supplier' THEN 'nhà cung cấp'
                    WHEN 'employee' THEN 'nhân viên' ELSE 'tài khoản chi tiết' END);
        ELSE
            v_message := format('Dòng %s · Chi tiết %s TK %s không hợp lệ.', r.n, r.label, r.account);
        END IF;
        PERFORM portal_v2.fail('V0400', 'validation_failed', v_message, 'entries', r.n, r.field, v_link);
    END LOOP;
END $$;

-- Posting: a voucher submitted or approved earlier is not held back by a tax code that became shared since.
CREATE OR REPLACE FUNCTION portal_v2.check_account_details(p_mst text, p_entries jsonb)
RETURNS void LANGUAGE sql STABLE AS $$
SELECT portal_v2.check_account_details(p_mst, p_entries, false)
$$;

CREATE OR REPLACE FUNCTION portal_v2.upsert_partner_bank_account(
    p_mst text,p_partner_tax text,p_account text,p_bank text,p_default boolean DEFAULT false)
RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    v_mst text := nullif(btrim(p_mst),'');
    v_tax text := nullif(btrim(p_partner_tax),'');
    v_account text := nullif(btrim(p_account),'');
    v_bank text := coalesce(btrim(p_bank),'');
BEGIN
    IF v_mst IS NULL OR v_tax IS NULL OR v_account IS NULL THEN RETURN; END IF;
    IF char_length(v_account)>50 OR char_length(v_bank)>150 THEN
        RAISE EXCEPTION 'Số tài khoản tối đa 50 ký tự, tên ngân hàng tối đa 150 ký tự.' USING ERRCODE='V0400';
    END IF;
    -- A deactivated account stays deactivated when a voucher or card mentions it again, and is never the default.
    IF EXISTS (SELECT FROM portal_v2.partner_bank_account
               WHERE mst=v_mst AND partner_tax_code=v_tax AND account_number=v_account AND NOT active) THEN
        p_default := false;
    END IF;
    IF p_default THEN
        PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|',v_mst,v_tax),0));
        UPDATE portal_v2.partner_bank_account SET is_default=false
        WHERE mst=v_mst AND partner_tax_code=v_tax AND account_number<>v_account AND is_default;
    END IF;
    INSERT INTO portal_v2.partner_bank_account AS b(mst,partner_tax_code,account_number,bank_name,is_default)
    VALUES(v_mst,v_tax,v_account,v_bank,coalesce(p_default,false))
    ON CONFLICT (mst,partner_tax_code,account_number) DO UPDATE SET
        bank_name=coalesce(nullif(excluded.bank_name,''),b.bank_name),
        is_default=(excluded.is_default OR b.is_default) AND b.active, updated_at=now();
END $$;

-- Missing email/list preserves existing values. Scope comes from the authenticated service.
CREATE OR REPLACE PROCEDURE portal_v2.partner_profile_sync_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'),'');
    v_table text := coalesce(p->>'table_code','');
    v_id text := nullif(btrim(p->>'id'),'');
    v_email text := nullif(btrim(p->>'email'),'');
    v_tax text := nullif(btrim(p->>'mst_kh_ncc'),'');
    v_primary text := nullif(btrim(p->>'tai_khoan'),'');
    bank jsonb;
    v_active boolean;
    v_code text;
BEGIN
    IF v_mst IS NULL OR v_table NOT IN ('tbldmkhachhang','tbldmnhacungcap','tblkhachhang_nhacungcap') THEN
        RAISE EXCEPTION 'Đơn vị hoặc danh mục không hợp lệ.' USING ERRCODE='V0400';
    END IF;
    IF (p->>'has_email')::boolean THEN
        IF v_id IS NULL THEN
            RAISE EXCEPTION 'Thiếu mã định danh đối tác để cập nhật email.' USING ERRCODE='V0400';
        END IF;
        IF char_length(v_email)>254 OR v_email !~ '^[^\s@]+@[^\s@]+\.[^\s@]+$' THEN
            RAISE EXCEPTION 'Email đối tác không hợp lệ.' USING ERRCODE='V0400';
        END IF;
        UPDATE public.tblkhachhang_nhacungcap SET email=v_email WHERE mst=v_mst AND id=v_id;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Không tìm thấy đối tác để lưu email.' USING ERRCODE='V0400';
        END IF;
    END IF;
    IF v_tax IS NOT NULL THEN
        PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|',v_mst,v_tax),0));
        IF (p->>'sync_banks')::boolean AND jsonb_typeof(p->'bank_accounts')='array' THEN
            -- Accounts left out of the list are deactivated, never deleted (SPEC D3).
            UPDATE portal_v2.partner_bank_account b SET active=false, is_default=false, updated_at=now()
            WHERE b.mst=v_mst AND b.partner_tax_code=v_tax AND b.account_number<>coalesce(v_primary,'') AND b.active
              AND NOT EXISTS (SELECT FROM jsonb_array_elements(p->'bank_accounts') x
                              WHERE btrim(x->>'code')=b.account_number);
            FOR bank IN SELECT jsonb_array_elements(p->'bank_accounts') LOOP
                v_code := nullif(btrim(bank->>'code'),'');
                v_active := coalesce((bank->>'active')::boolean, true);
                PERFORM portal_v2.upsert_partner_bank_account(v_mst,v_tax,v_code,bank->>'name',false);
                UPDATE portal_v2.partner_bank_account SET active=v_active, is_default=is_default AND v_active, updated_at=now()
                WHERE mst=v_mst AND partner_tax_code=v_tax AND account_number=v_code;
                IF v_active AND coalesce((bank->>'is_default')::boolean, false) THEN
                    PERFORM portal_v2.upsert_partner_bank_account(v_mst,v_tax,v_code,bank->>'name',true);
                END IF;
            END LOOP;
        END IF;
        PERFORM portal_v2.upsert_partner_bank_account(v_mst,v_tax,v_primary,p->>'ngan_hang',
            NOT EXISTS (SELECT FROM portal_v2.partner_bank_account
                        WHERE mst=v_mst AND partner_tax_code=v_tax AND is_default));
    END IF;
    OPEN p_result FOR SELECT true AS ok;
END $$;

REVOKE EXECUTE ON FUNCTION portal_v2.account_detail_source(text, text), portal_v2.account_detail_valid(text, text, text),
    portal_v2.check_account_details(text, jsonb), portal_v2.check_account_details(text, jsonb, boolean),
    portal_v2.upsert_partner_bank_account(text, text, text, text, boolean) FROM PUBLIC;
REVOKE EXECUTE ON PROCEDURE portal_v2.partner_profile_sync_v1(text, refcursor) FROM PUBLIC;

COMMIT;
