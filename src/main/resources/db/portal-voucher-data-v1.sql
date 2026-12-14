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
  WHEN coalesce(a.chitiet_doituong, 0) = 1 AND left(a.sohieutk, 3) = '131' THEN 'customer'
  WHEN coalesce(a.chitiet_doituong, 0) = 1 AND left(a.sohieutk, 3) = '331' THEN 'supplier'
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
    IF p_default THEN
        PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|',v_mst,v_tax),0));
        UPDATE portal_v2.partner_bank_account SET is_default=false
        WHERE mst=v_mst AND partner_tax_code=v_tax AND account_number<>v_account AND is_default;
    END IF;
    INSERT INTO portal_v2.partner_bank_account AS b(mst,partner_tax_code,account_number,bank_name,is_default)
    VALUES(v_mst,v_tax,v_account,v_bank,coalesce(p_default,false))
    ON CONFLICT (mst,partner_tax_code,account_number) DO UPDATE SET
        bank_name=coalesce(nullif(excluded.bank_name,''),b.bank_name),
        is_default=excluded.is_default OR b.is_default, updated_at=now();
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
BEGIN
    IF v_mst IS NULL OR v_table NOT IN ('tbldmkhachhang','tbldmnhacungcap') THEN
        RAISE EXCEPTION 'Đơn vị hoặc danh mục không hợp lệ.' USING ERRCODE='V0400';
    END IF;
    IF (p->>'has_email')::boolean THEN
        IF v_id IS NULL THEN
            RAISE EXCEPTION 'Thiếu mã định danh đối tác để cập nhật email.' USING ERRCODE='V0400';
        END IF;
        IF char_length(v_email)>254 OR v_email !~ '^[^\s@]+@[^\s@]+\.[^\s@]+$' THEN
            RAISE EXCEPTION 'Email đối tác không hợp lệ.' USING ERRCODE='V0400';
        END IF;
        IF v_table='tbldmkhachhang' THEN
            UPDATE public.tbldmkhachhang SET email=v_email WHERE mst=v_mst AND id::text=v_id;
        ELSE
            UPDATE public.tbldmnhacungcap SET email=v_email WHERE mst=v_mst AND id::text=v_id;
        END IF;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Không tìm thấy đối tác để lưu email.' USING ERRCODE='V0400';
        END IF;
    END IF;
    IF v_tax IS NOT NULL THEN
        PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|',v_mst,v_tax),0));
        IF (p->>'sync_banks')::boolean AND jsonb_typeof(p->'bank_accounts')='array' THEN
            DELETE FROM portal_v2.partner_bank_account b
            WHERE b.mst=v_mst AND b.partner_tax_code=v_tax AND b.account_number<>coalesce(v_primary,'')
              AND NOT EXISTS (SELECT FROM jsonb_array_elements(p->'bank_accounts') x
                              WHERE btrim(x->>'code')=b.account_number);
            FOR bank IN SELECT jsonb_array_elements(p->'bank_accounts') LOOP
                PERFORM portal_v2.upsert_partner_bank_account(v_mst,v_tax,bank->>'code',bank->>'name',
                    (bank->>'is_default')::boolean);
            END LOOP;
        END IF;
        PERFORM portal_v2.upsert_partner_bank_account(v_mst,v_tax,v_primary,p->>'ngan_hang',
            NOT EXISTS (SELECT FROM portal_v2.partner_bank_account
                        WHERE mst=v_mst AND partner_tax_code=v_tax AND is_default));
    END IF;
    OPEN p_result FOR SELECT true AS ok;
END $$;

REVOKE EXECUTE ON FUNCTION portal_v2.account_detail_source(text, text),
    portal_v2.upsert_partner_bank_account(text, text, text, text, boolean) FROM PUBLIC;
REVOKE EXECUTE ON PROCEDURE portal_v2.partner_profile_sync_v1(text, refcursor) FROM PUBLIC;

COMMIT;
