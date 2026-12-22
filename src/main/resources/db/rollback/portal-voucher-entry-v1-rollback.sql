-- Restores the behaviour before FEAT-VOUCHER-ENTRY-01 (base 8ff2e27). Tables, columns and data are kept,
-- including issued voucher numbers. Run as the database owner with psql -v ON_ERROR_STOP=1 -v app_role=<application role>.
BEGIN;

-- portal-voucher-data-v1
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

-- portal-voucher-data-v1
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

-- portal-voucher-data-v1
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

-- portal-voucher-numbering-v1
CREATE OR REPLACE FUNCTION portal_v2.voucher_kind_code(p_kind text) RETURNS text
LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE p_kind
        WHEN 'phieuthutienmat' THEN 'PT'
        WHEN 'phieuchitienmat' THEN 'PC'
        WHEN 'banhangthutiensau' THEN 'BH'
        WHEN 'phieunhapvattucongcu' THEN 'PN'
        WHEN 'phieuxuatvattucongcu' THEN 'PX'
        WHEN 'chungtunganhang' THEN 'NH'
        WHEN 'tangtaisan' THEN 'TS+'
        WHEN 'giamtaisan' THEN 'TS-'
        WHEN 'khauhaotaisan' THEN 'KH'
        WHEN 'chungtughiso' THEN 'GS'
        WHEN 'chungtuluuchuyennoibo' THEN 'LC'
        WHEN 'purchase.pay' THEN 'UNC'
        WHEN 'purchase.receipt' THEN 'PN'
    END;
$$;

-- portal-voucher-numbering-v1
CREATE OR REPLACE FUNCTION portal_v2.next_voucher_number(
    p_mst text, p_year integer, p_code text, p_source_type text, p_source_id text
) RETURNS text LANGUAGE plpgsql AS $$
DECLARE
    v_scope text := 'KIND:' || p_code;
    v_prefix text := p_code || lpad((p_year % 100)::text, 2, '0') || '-';
    v_num text;
    v_seed integer;
    v_next integer;
BEGIN
    IF nullif(btrim(p_mst),'') IS NULL OR p_year IS NULL OR p_year NOT BETWEEN 1900 AND 2200
       OR p_code IS NULL OR p_code NOT IN ('PT','PC','BH','PN','PX','NH','TS+','TS-','KH','GS','LC','UNC')
       OR p_source_type IS NULL OR p_source_type NOT IN ('voucher_review','purchase_receipt','purchase_payment')
       OR nullif(btrim(p_source_id),'') IS NULL THEN
        RAISE EXCEPTION 'Thông tin cấp số chứng từ không hợp lệ.' USING ERRCODE='22023';
    END IF;
    SELECT voucher_number INTO v_num FROM portal_v2.voucher_number_registry
    WHERE mst=p_mst AND source_type=p_source_type AND source_id=p_source_id;
    IF FOUND THEN RETURN v_num; END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|','vnum',p_mst,p_year::text,v_scope),0));
    -- Another transaction may have registered this source while we waited.
    SELECT voucher_number INTO v_num FROM portal_v2.voucher_number_registry
    WHERE mst=p_mst AND source_type=p_source_type AND source_id=p_source_id;
    IF FOUND THEN RETURN v_num; END IF;

    IF NOT EXISTS (SELECT FROM portal_v2.voucher_counter WHERE mst=p_mst AND year=p_year AND scope_key=v_scope) THEN
        SELECT greatest(0, max(substr(num,length(v_prefix)+1)::integer)) INTO v_seed
        FROM (
            SELECT kyhieu_ct AS num FROM public.tblchungtu_hdr WHERE mst=p_mst AND extract(year FROM ngay_ct)=p_year
            UNION ALL
            SELECT voucher_number FROM portal_v2.voucher_review WHERE mst=p_mst AND extract(year FROM day)=p_year
            UNION ALL
            SELECT voucher_number FROM purchase.receipt WHERE mst=p_mst AND extract(year FROM month)=p_year
            UNION ALL
            SELECT voucher_number FROM portal_v2.voucher_number_registry WHERE mst=p_mst AND year=p_year
        ) history
        WHERE left(num,length(v_prefix))=v_prefix AND substr(num,length(v_prefix)+1) ~ '^[0-9]{1,9}$';
        INSERT INTO portal_v2.voucher_counter(mst,year,scope_key,last_value)
        VALUES(p_mst,p_year,v_scope,v_seed) ON CONFLICT DO NOTHING;
    END IF;
    UPDATE portal_v2.voucher_counter SET last_value=last_value+1, updated_at=now()
    WHERE mst=p_mst AND year=p_year AND scope_key=v_scope RETURNING last_value INTO v_next;
    v_num := v_prefix || v_next::text;
    IF length(v_num)>20 THEN
        RAISE EXCEPTION 'Số chứng từ quá dài.' USING ERRCODE='22023';
    END IF;
    INSERT INTO portal_v2.voucher_number_registry(mst,year,voucher_number,kind_code,source_type,source_id)
    VALUES(p_mst,p_year,v_num,p_code,p_source_type,p_source_id);
    RETURN v_num;
END $$;

-- portal-voucher-numbering-v1
CREATE OR REPLACE FUNCTION portal_v2.post_voucher(v portal_v2.voucher_review,actor text)
RETURNS text LANGUAGE plpgsql AS $$
DECLARE
 v_year integer := extract(year FROM v.day); v_num text; v_stt integer;
 header text; seq bigint; code text; l jsonb; n integer; value numeric; d date;
 tab text; line_id text; is_in boolean; item text; wh text; qty numeric; price numeric; amount numeric;
 card public.tbldmtaisan; linked jsonb; available numeric; accumulated numeric; cost numeric;
 invno text; series text; taxid text; counter integer; source_invoice jsonb:=v.payload->'invoice';
 cur text:=upper(coalesce(nullif(trim(v.payload->>'currency'),''),'VND')); is_foreign boolean; rate numeric:=1; places integer:=0;
    v_email text := nullif(btrim(v.payload#>>'{header,email}'),'');
    v_payment text := nullif(btrim(v.payload#>>'{header,hinhThucTT}'),'');
    v_side record; v_src text; v_detail text;
    v_tk text; v_grp text; v_resolved_grp text; v_groups integer; v_locked boolean;
    v_has_year_items boolean; v_field text; v_raw text; v_link integer;
    is_v3_stock_out boolean;
    cogs_price numeric; cogs_amount numeric; sales_price numeric; sales_amount numeric;
BEGIN
 IF v.state<>'approved' THEN RAISE EXCEPTION 'Chứng từ cần được duyệt'; END IF;
 -- Amounts in a foreign currency are entered in that currency (2 decimals) and booked in VND at the voucher's rate.
 is_foreign:=cur<>'VND';
 IF is_foreign THEN
   rate:=nullif(v.payload->>'rate','')::numeric; places:=2;
   IF cur !~ '^[A-Z]{3}$' OR rate IS NULL OR rate<=0 THEN RAISE EXCEPTION 'Nhập tỷ giá quy đổi % sang VND',cur USING ERRCODE='22023'; END IF;
   IF v.kind IN ('tangtaisan','giamtaisan','khauhaotaisan') THEN RAISE EXCEPTION 'Chứng từ tài sản ghi bằng VND' USING ERRCODE='22023'; END IF;
 END IF;
 code:=portal_v2.voucher_kind_code(v.kind);
 IF code IS NULL OR jsonb_array_length(v.payload->'entries')<1 THEN RAISE EXCEPTION 'Thiếu loại hoặc dòng hạch toán'; END IF;
    IF v.kind IN ('phieuthutienmat','phieuchitienmat') THEN
        IF upper(v_payment)<>'TM' AND lower(v_payment)<>'tiền mặt' THEN
            RAISE EXCEPTION 'Phiếu thu/chi tiền mặt bắt buộc hình thức thanh toán là Tiền mặt (TM).' USING ERRCODE='V0400';
        END IF;
        v_payment := 'TM';
    END IF;
    IF length(v_email)>254 OR v_email !~ '^[^\s@]+@[^\s@]+\.[^\s@]+$' THEN
        RAISE EXCEPTION 'Email đối tác không hợp lệ.' USING ERRCODE='V0400';
    END IF;
    IF length(btrim(v.payload#>>'{header,soTaiKhoan}'))>50 OR length(btrim(v.payload#>>'{header,nganHang}'))>150 THEN
        RAISE EXCEPTION 'Số tài khoản tối đa 50 ký tự, tên ngân hàng tối đa 150 ký tự.' USING ERRCODE='V0400';
    END IF;
    PERFORM portal_v2.upsert_partner_bank_account(v.mst,v.payload#>>'{header,maSoThue}',
        v.payload#>>'{header,soTaiKhoan}',v.payload#>>'{header,nganHang}',false);
 seq:=nextval('purchase.header_seq');
 header:='TBV'||seq;
 v_num := coalesce(nullif(btrim(v.voucher_number),''),portal_v2.next_voucher_number(v.mst,v_year,code,'voucher_review',v.id::text));
 v_stt := portal_v2.next_book_stt(v.mst,v_year);
 INSERT INTO public.tblchungtu_hdr(id,mst,kyhieu_ct,stt_gs,loai_chungtu,ngay_ct,noi_dung,ma_dv,ten_nguoi_giao_dich,mst_donvi,ten_donvi,dia_chi,dien_thoai,so_tknh,ngan_hang,hinhthuctt,email,nsd,ngay_thaydoi,ngoai_te,ma_nguoi_giao_dich)
 VALUES(header,v.mst,v_num,v_stt,code,v.day,v.title,coalesce(nullif(v.payload#>>'{header,khachHang}',''),nullif(v.payload#>>'{header,nhaCungCap}','')),
 v.payload#>>'{header,tenNguoiGiaoDich}',v.payload#>>'{header,maSoThue}',coalesce(nullif(v.payload#>>'{header,tenDonVi}',''),v.payload->>'partner'),
 v.payload#>>'{header,diaChi}',v.payload#>>'{header,dienThoai}',btrim(v.payload#>>'{header,soTaiKhoan}'),btrim(v.payload#>>'{header,nganHang}'),v_payment,v_email,actor,now(),
 is_foreign,nullif(v.payload#>>'{header,maNguoiGiaoDich}',''));
 n:=0;
 FOR l IN SELECT jsonb_array_elements(v.payload->'entries') LOOP
   n:=n+1; value:=(l->>'amount')::numeric;
   IF value IS NULL OR value<=0 OR value<>round(value,places) OR round(value*rate)<=0 OR
      NOT EXISTS(SELECT FROM public.tbldmtaikhoan WHERE mst=v.mst AND sohieutk=l->>'debit' AND trang_thai=1) OR
      NOT EXISTS(SELECT FROM public.tbldmtaikhoan WHERE mst=v.mst AND sohieutk=l->>'credit' AND trang_thai=1)
   THEN RAISE EXCEPTION 'Kiểm tra tài khoản, số tiền hạch toán dòng %',n USING ERRCODE='22023'; END IF;
    FOR v_side IN SELECT * FROM (VALUES
        (l->>'debit',l->>'chiTietNo','Nợ'), (l->>'credit',l->>'chiTietCo','Có')
    ) AS sides(acct,detail,label) LOOP
        v_src := portal_v2.account_detail_source(v.mst,v_side.acct);
        IF v_src IS NULL THEN CONTINUE; END IF;
        v_detail := nullif(btrim(v_side.detail),'');
        IF v_detail IS NULL OR NOT (CASE v_src
            WHEN 'customer' THEN EXISTS (SELECT FROM public.tbldmkhachhang c
                WHERE c.mst=v.mst AND coalesce(c.trang_thai,1)=1 AND v_detail IN (c.id::text,c.mst_kh_ncc))
            WHEN 'supplier' THEN EXISTS (SELECT FROM public.tbldmnhacungcap s
                WHERE s.mst=v.mst AND coalesce(s.trang_thai,1)=1 AND v_detail IN (s.id::text,s.mst_kh_ncc))
            ELSE EXISTS (SELECT FROM public.tbldmtaikhoan_chitiet a
                WHERE a.mst=v.mst AND a.sohieutk=v_side.acct AND a.ma_chitiet=v_detail AND coalesce(a.trang_thai,1)=1)
        END) THEN
            RAISE EXCEPTION 'Dòng % · Chi tiết % TK % không hợp lệ.',n,v_side.label,v_side.acct USING ERRCODE='V0400';
        END IF;
    END LOOP;
   INSERT INTO public.tblchungtu_dtl_hachtoan(id,mst,hdr_id,ngay_ct,dong_ct,tk_no,tk_co,so_tien,doituong_no,doituong_co,kyhieu_so_hoadon,
       thoihan_thanhtoan,thoihan_chietkhau,ma_ngoaite,ty_gia,nguyen_te)
   VALUES(header||'-'||n,v.mst,header,v.day,n,l->>'debit',l->>'credit',round(value*rate),nullif(l->>'chiTietNo',''),nullif(l->>'chiTietCo',''),
       nullif(l->>'kyHieuSoHoaDon',''),portal_v2.voucher_day(l->>'thoiHanThanhToan'),portal_v2.voucher_day(l->>'thoiHanChietKhau'),
       CASE WHEN is_foreign THEN cur END,CASE WHEN is_foreign THEN rate END,CASE WHEN is_foreign THEN value END);
 END LOOP;
 PERFORM purchase.write_ledger(v.mst,header);
 IF is_foreign THEN
   -- Foreign currency book per account, both sides of each line, as tblgiaodich_taikhoan does for VND.
   INSERT INTO public.tblgiaodich_ngoaite(mst,hdr_id,htoan_id,ngay_ct,noi_dung,sohieutk,ma_ngoaite,ngoaite_no,ngoaite_co,tygia,
       so_tien_no,so_tien_co,sohieutk_doiung,ma_chitiet)
   SELECT d.mst,d.hdr_id,d.id,d.ngay_ct,v.title,x.account,d.ma_ngoaite,x.fc_debit,x.fc_credit,d.ty_gia,x.debit,x.credit,x.opposite,x.detail
   FROM public.tblchungtu_dtl_hachtoan d CROSS JOIN LATERAL (VALUES
       (d.tk_no,d.nguyen_te,0::numeric,d.so_tien,0::numeric,d.tk_co,d.doituong_no),
       (d.tk_co,0::numeric,d.nguyen_te,0::numeric,d.so_tien,d.tk_no,d.doituong_co)
   ) x(account,fc_debit,fc_credit,debit,credit,opposite,detail)
   WHERE d.mst=v.mst AND d.hdr_id=header;
 END IF;
    v_has_year_items := EXISTS (SELECT FROM public.tbldmvattu_hanghoa x
        WHERE x.mst=v.mst AND x.trang_thai=1 AND (x.nam IS NULL OR x.nam=extract(year from v.day)::int));
    FOREACH tab IN ARRAY ARRAY['stockIn','stockOut'] LOOP
        is_in := tab='stockIn';
        n := 0;
        FOR l IN SELECT jsonb_array_elements(CASE WHEN jsonb_typeof(v.payload->tab)='array' THEN v.payload->tab ELSE '[]'::jsonb END) LOOP
            n := n+1;
            item := nullif(btrim(l->>'maVatTu'),'');
            wh := nullif(btrim(CASE WHEN is_in THEN l->>'maKhoNhap' ELSE l->>'maKhoXuat' END),'');
            v_tk := nullif(btrim(CASE WHEN is_in THEN l->>'tkNhap' ELSE l->>'tkXuat' END),'');
            v_grp := nullif(btrim(l->>'maNhom'),'');
            WITH matched AS (
                SELECT i.ma_nhom,i.sohieutk FROM public.tbldmvattu_hanghoa i
                WHERE i.mst=v.mst AND i.ma_kho=wh AND i.ma_vattu=item AND i.trang_thai=1
                  AND (v_tk IS NULL OR i.sohieutk = v_tk)
                  AND (NOT v_has_year_items OR i.nam IS NULL OR i.nam=extract(year from v.day)::int)
                  AND (v_grp IS NULL OR i.ma_nhom=v_grp)
            )
            SELECT count(distinct matched.ma_nhom),min(matched.ma_nhom),bool_or(EXISTS (
                SELECT FROM public.tbldmkhohang w WHERE w.mst=v.mst AND w.sohieutk = matched.sohieutk
                  AND w.ma_kho=wh AND coalesce(w.trang_thai,1)=0))
            INTO v_groups,v_resolved_grp,v_locked FROM matched;
            IF v_groups>1 THEN
                RAISE EXCEPTION 'Dòng % · Chọn Nhóm vật tư cho mã %.',n,item USING ERRCODE='V0400';
            ELSIF v_groups=0 OR v_locked THEN
                RAISE EXCEPTION 'Dòng % · Kiểm tra kho, nhóm và mã vật tư.',n USING ERRCODE='V0400';
            END IF;
            BEGIN
                v_raw := nullif(btrim(l->>'dongHachToan'),'');
                v_link := v_raw::integer;
                IF v_raw !~ '^[0-9]+$' OR v_link NOT BETWEEN 1 AND jsonb_array_length(v.payload->'entries') THEN
                    RAISE EXCEPTION 'Dòng % · Dòng hạch toán không hợp lệ.',n USING ERRCODE='V0400';
                END IF;
                FOREACH v_field IN ARRAY ARRAY['soLuong','soLuongTheoChungTu','donGiaVon','donGiaBan','thanhTien','thanhTienBan'] LOOP
                    v_raw := nullif(btrim(l->>v_field),'');
                    IF (v_field='soLuong' AND (v_raw IS NULL OR v_raw::numeric<=0))
                       OR v_raw::numeric<0 OR v_raw::numeric>='Infinity'::numeric THEN
                        RAISE EXCEPTION 'Dòng % · % không hợp lệ.',n,v_field USING ERRCODE='V0400';
                    END IF;
                END LOOP;
                qty := btrim(l->>'soLuong')::numeric;
                IF is_in AND nullif(btrim(l->>'thanhTien'),'') IS NULL AND nullif(btrim(l->>'donGiaBan'),'') IS NULL THEN
                    RAISE EXCEPTION 'Dòng % · Thiếu giá trị nhập kho.',n USING ERRCODE='V0400';
                END IF;
            EXCEPTION WHEN data_exception THEN
                RAISE EXCEPTION 'Dòng % · Kiểm tra số lượng, đơn giá, thành tiền và dòng hạch toán.',n USING ERRCODE='V0400';
            END;
            line_id := header||CASE WHEN is_in THEN 'N' ELSE 'X' END||n;
            price := nullif(btrim(l->>'donGiaBan'),'')::numeric;
            amount := nullif(btrim(l->>'thanhTien'),'')::numeric;
            IF is_in THEN
                amount := round(coalesce(amount,round(qty*price,places))*rate);
                price := price*rate;
                INSERT INTO public.tblchungtu_dtl_nhapvattu(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_no_ma_kho,tk_no_ma_nhom,
                    ma_vattu,ten_vattu,dvt,soluong,soluong_theochungtu,don_gia,thanh_tien,dong_hachtoan)
                VALUES(line_id,v.mst,header,v.day,l->>'tkNhap',l->>'tkXuat',wh,v_resolved_grp,
                    item,l->>'tenVatTu',l->>'dvt',qty,nullif(btrim(l->>'soLuongTheoChungTu'),'')::numeric,price,amount,v_link);
            ELSE
                BEGIN
                    is_v3_stock_out := coalesce(nullif(v.payload->>'schemaVersion','')::int,0)>=3
                        OR l ? 'donGiaVon' OR l ? 'thanhTienBan';
                EXCEPTION WHEN data_exception THEN
                    RAISE EXCEPTION 'Phiên bản chứng từ không hợp lệ.' USING ERRCODE='V0400';
                END;
                IF is_v3_stock_out THEN
                    cogs_price := nullif(btrim(l->>'donGiaVon'),'')::numeric;
                    cogs_amount := coalesce(amount,round(qty*cogs_price,places),0);
                    sales_price := price;
                    sales_amount := coalesce(nullif(btrim(l->>'thanhTienBan'),'')::numeric,round(qty*sales_price,places));
                ELSE
                    -- Legacy donGiaBan is cost, never a sale.
                    cogs_price := price;
                    cogs_amount := coalesce(amount,round(qty*price,places));
                    IF cogs_amount IS NULL THEN
                        RAISE EXCEPTION 'Dòng % · Thiếu giá trị xuất kho.',n USING ERRCODE='V0400';
                    END IF;
                    sales_price := NULL;
                    sales_amount := NULL;
                END IF;
                cogs_amount := round(cogs_amount*rate);
                cogs_price := cogs_price*rate;
                sales_amount := round(sales_amount*rate);
                sales_price := sales_price*rate;
                INSERT INTO public.tblchungtu_dtl_xuatvattu(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_co_ma_kho,tk_co_ma_nhom,
                    ma_vattu,ten_vattu,dvt,soluong,soluong_theochungtu,don_gia,thanh_tien,don_gia_ban,thanh_tien_ban,dong_hachtoan)
                VALUES(line_id,v.mst,header,v.day,l->>'tkNhap',l->>'tkXuat',wh,v_resolved_grp,
                    item,l->>'tenVatTu',l->>'dvt',qty,nullif(btrim(l->>'soLuongTheoChungTu'),'')::numeric,
                    cogs_price,cogs_amount,sales_price,sales_amount,v_link);
                price := cogs_price;
                amount := cogs_amount;
            END IF;
            INSERT INTO public.tblgiaodich_vattu(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_no_ma_kho,tk_co_ma_kho,
                tk_no_ma_nhom,tk_co_ma_nhom,ma_vattu,ten_vattu,dvt,soluong,don_gia,thanh_tien)
            VALUES(line_id,v.mst,header,v.day,l->>'tkNhap',l->>'tkXuat',CASE WHEN is_in THEN wh END,CASE WHEN NOT is_in THEN wh END,
                CASE WHEN is_in THEN v_resolved_grp END,CASE WHEN NOT is_in THEN v_resolved_grp END,item,l->>'tenVatTu',l->>'dvt',qty,price,amount);
        END LOOP;
    END LOOP;
 FOREACH tab IN ARRAY ARRAY['invoiceIn','invoiceOut'] LOOP
   n:=0;
   FOR l IN SELECT jsonb_array_elements(v.payload->tab) LOOP
     n:=n+1; is_in:=tab='invoiceIn'; invno:=l->>'soHoaDon'; taxid:=l->>'maSoThue';
     series:=coalesce(nullif(l->>'kyHieu',''),source_invoice->>'series','');
     d:=portal_v2.voucher_day(l->>'ngayHoaDon');
     IF d IS NULL OR nullif(invno,'') IS NULL OR nullif(taxid,'') IS NULL THEN
       RAISE EXCEPTION 'Kiểm tra ngày, số hóa đơn và MST dòng %',n USING ERRCODE='22023'; END IF;
     item:=CASE WHEN is_in THEN 'tblchungtu_dtl_hoadon' ELSE 'tblchungtu_dtl_hoadon_banra' END;
     PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|',v.mst,item,taxid,upper(series),invno,extract(year from d)),0));
     EXECUTE format('select count(*) from public.%I where mst=$1 and mst_nguoi_muaban=$2 and upper(coalesce(kyhieu_hoadon,%L))=upper($3)
       and so_hoadon=$4 and extract(year from ngay_hoadon)=extract(year from $5::date) and hdr_id<>$6',item,'')
       INTO counter USING v.mst,taxid,series,invno,d,header;
     IF counter>0 THEN RAISE EXCEPTION 'Hóa đơn đã có trong sổ' USING ERRCODE='23505'; END IF;
     EXECUTE format('insert into public.%I(id,mst,hdr_id,ngay_ct,tk_no,tk_co,mau_hoadon,kyhieu_hoadon,so_hoadon,ngay_hoadon,nguoi_muaban,mst_nguoi_muaban,tien_hang,thuesuat,thue,tongtien)
       values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16)',item)
       USING header||CASE WHEN is_in THEN 'M' ELSE 'B' END||n,v.mst,header,v.day,l->>'tkThueDauVao',l->>'tkThueDauRa',coalesce(l->>'mauHoaDon',source_invoice->>'form'),series,invno,d,
       l->>'nguoiMuaBan',taxid,round(nullif(l->>'tienHang','')::numeric*rate),nullif(l->>'thueSuat','')::numeric,
       round(nullif(l->>'tienThue','')::numeric*rate),round(nullif(l->>'tongTien','')::numeric*rate);
   END LOOP;
 END LOOP;
 IF v.kind IN ('tangtaisan','giamtaisan','khauhaotaisan') THEN
   IF coalesce(jsonb_array_length(v.payload->'assets'),0)=0 THEN RAISE EXCEPTION 'Chọn thẻ tài sản' USING ERRCODE='22023'; END IF;
   n:=0;
   FOR l IN SELECT jsonb_array_elements(v.payload->'assets') LOOP
     n:=n+1;
     SELECT * INTO STRICT card FROM public.tbldmtaisan WHERE mst=v.mst AND ma_taisan=l->>'code'
       AND sohieutk=l->>'account' AND ma_kho=l->>'warehouse' AND ma_nhom=l->>'group' AND trang_thai=1;
     PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|',v.mst,card.sohieutk,card.ma_kho,card.ma_nhom,card.ma_taisan),0));
     counter:=nullif(l->>'entry','')::int;
     IF counter IS NULL OR counter<1 OR counter>jsonb_array_length(v.payload->'entries') THEN
       RAISE EXCEPTION 'Chọn dòng hạch toán tài sản' USING ERRCODE='22023'; END IF;
     linked:=v.payload->'entries'->(counter-1); qty:=(l->>'quantity')::numeric; amount:=(l->>'value')::numeric;
     IF qty IS NULL OR qty<=0 OR amount IS NULL OR amount<=0 OR amount<>(linked->>'amount')::numeric
       OR (v.kind='tangtaisan' AND linked->>'debit'<>card.sohieutk)
       OR (v.kind='giamtaisan' AND linked->>'credit'<>card.sohieutk)
       OR (SELECT count(*) FROM jsonb_array_elements(v.payload->'assets') x WHERE x->>'entry'=l->>'entry')<>1 THEN
       RAISE EXCEPTION 'Kiểm tra số lượng, giá trị và định khoản tài sản' USING ERRCODE='22023'; END IF;
     SELECT coalesce(card.soluong_dauky,0)+coalesce(sum(q),0),coalesce(card.nguyengia,0)+coalesce(sum(a),0) INTO available,cost
       FROM (SELECT soluong q,thanh_tien a FROM public.tblchungtu_dtl_tangtaisan WHERE mst=v.mst AND ma_taisan=card.ma_taisan AND
          (tk_no,tk_no_ma_kho,tk_no_ma_nhom)=(card.sohieutk,card.ma_kho,card.ma_nhom) AND ngay_ct::date<=v.day
          UNION ALL SELECT -soluong,-thanh_tien FROM public.tblchungtu_dtl_giamtaisan WHERE mst=v.mst AND ma_taisan=card.ma_taisan
          AND (tk_co,tk_co_ma_kho,tk_co_ma_nhom)=(card.sohieutk,card.ma_kho,card.ma_nhom) AND ngay_ct::date<=v.day) changes;
     IF v.kind='khauhaotaisan' THEN
       IF EXISTS(SELECT FROM public.tblchungtu_dtl_khaohao WHERE mst=v.mst AND (ma_taisan,sohieutk,ma_kho,ma_nhom)=
         (card.ma_taisan,card.sohieutk,card.ma_kho,card.ma_nhom) AND date_trunc('month',ngay_ct)=date_trunc('month',v.day::timestamp)) THEN
         RAISE EXCEPTION 'Thẻ đã phân bổ trong tháng' USING ERRCODE='23505'; END IF;
       SELECT coalesce(card.haomon_luyke,0)+coalesce(sum(muctrich),0)+amount INTO accumulated FROM public.tblchungtu_dtl_khaohao
         WHERE mst=v.mst AND (ma_taisan,sohieutk,ma_kho,ma_nhom)=(card.ma_taisan,card.sohieutk,card.ma_kho,card.ma_nhom) AND ngay_ct::date<=v.day;
       IF qty>available OR accumulated>cost THEN RAISE EXCEPTION 'Vượt giá trị phân bổ còn lại' USING ERRCODE='22023'; END IF;
       INSERT INTO public.tblchungtu_dtl_khaohao(id,mst,hdr_id,ngay_ct,sohieutk,ma_kho,ma_nhom,ma_taisan,ten_taisan,soluong,
         sohieutk_khauhao,taikhoan_phanbo,nguyengia,haomon_luyke,giatri_conlai,muctrich)
         VALUES(header||'K'||n,v.mst,header,v.day,card.sohieutk,card.ma_kho,card.ma_nhom,card.ma_taisan,card.ten_taisan,qty,
         linked->>'credit',linked->>'debit',cost,accumulated,cost-accumulated,amount);
     ELSE
       is_in:=v.kind='tangtaisan';
       IF NOT is_in AND (qty>available OR amount>cost) THEN RAISE EXCEPTION 'Vượt tài sản hiện có' USING ERRCODE='22023'; END IF;
       EXECUTE format('insert into public.%I(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_no_ma_kho,tk_co_ma_kho,tk_no_ma_nhom,tk_co_ma_nhom,
         ma_taisan,ten_taisan,dvt,soluong,thanh_tien,dong_hachtoan) values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16)',
         CASE WHEN is_in THEN 'tblchungtu_dtl_tangtaisan' ELSE 'tblchungtu_dtl_giamtaisan' END)
         USING header||'T'||n,v.mst,header,v.day,linked->>'debit',linked->>'credit',CASE WHEN is_in THEN card.ma_kho END,
           CASE WHEN NOT is_in THEN card.ma_kho END,CASE WHEN is_in THEN card.ma_nhom END,CASE WHEN NOT is_in THEN card.ma_nhom END,
           card.ma_taisan,card.ten_taisan,card.dvt,qty,amount,counter;
     END IF;
   END LOOP;
 END IF;
 RETURN header;
END $$;

-- portal-voucher-numbering-v1
CREATE OR REPLACE FUNCTION purchase.change_receipt(actor text, actor_name text, unit_id text, period_start date,
    doc_id uuid, expected integer, action text, payload jsonb, reason text) RETURNS integer
LANGUAGE plpgsql AS $$
DECLARE
    doc purchase.receipt;
    can_review boolean;
    open_period boolean;
    next_status text;
    h text; v_num text; v_stt integer;
BEGIN
    SELECT reviewer INTO can_review FROM purchase.member WHERE uid=actor AND mst=unit_id FOR SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Bạn chưa được giao đơn vị này.' USING ERRCODE='42501'; END IF;
    SELECT is_open INTO open_period FROM purchase.period WHERE mst=unit_id AND month=period_start FOR SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Kỳ kế toán chưa được thiết lập.' USING ERRCODE='P0001'; END IF;
    IF EXISTS (SELECT FROM portal_v2.period_lock WHERE mst=unit_id AND month=period_start) THEN
        open_period := false;
    END IF;
    IF action='SAVE' AND expected=0 THEN
        IF NOT open_period THEN RAISE EXCEPTION 'Kỳ kế toán đã khóa.'; END IF;
        INSERT INTO purchase.receipt(id,mst,month,status,owner_uid,body,history)
          VALUES(doc_id,unit_id,period_start,'DRAFT',actor,payload,
           jsonb_build_array(jsonb_build_object('action','SAVE','actor',actor_name,'at',now())))
          ON CONFLICT(id) DO NOTHING;
        IF FOUND THEN RETURN 1; END IF;
    END IF;
    SELECT * INTO doc FROM purchase.receipt WHERE id=doc_id AND mst=unit_id AND month=period_start FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Không tìm thấy chứng từ trong kỳ này.' USING ERRCODE='P0002'; END IF;
    IF action IN ('APPROVE','RETURN','POST') AND (NOT can_review OR actor=doc.owner_uid) THEN
        RAISE EXCEPTION 'Cần người duyệt được phân công, khác người lập.' USING ERRCODE='42501';
    END IF;
    IF action IN ('SUBMIT','SAVE') AND actor<>doc.owner_uid THEN
        RAISE EXCEPTION 'Chỉ người lập được sửa hoặc gửi duyệt.' USING ERRCODE='42501';
    END IF;
    IF action='APPROVE' AND doc.status='APPROVED' AND expected=doc.version-1
        AND doc.history->-1->>'action'='APPROVE' AND doc.history->-1->>'actor'=actor_name THEN
        RETURN doc.version;
    END IF;
    IF action='POST' AND doc.status='POSTED' THEN RETURN doc.version; END IF;
    IF action='SAVE' AND expected=0 AND doc.body=payload AND doc.version=1 THEN RETURN 1; END IF;
    IF doc.version<>expected THEN RAISE EXCEPTION 'Chứng từ đã thay đổi. Hãy tải lại.'; END IF;
    IF NOT open_period THEN RAISE EXCEPTION 'Kỳ kế toán đã khóa.'; END IF;
    IF action='SAVE' AND doc.status='DRAFT' THEN next_status:='DRAFT';
    ELSIF action='SUBMIT' AND doc.status='DRAFT' THEN
        IF NOT EXISTS (SELECT 1 FROM public.tbldmkhachhang WHERE mst=unit_id AND id=doc.body->>'supplier'
                       AND nha_cungcap AND trang_thai=1) THEN RAISE EXCEPTION 'Nhà cung cấp đã ngừng sử dụng.'; END IF;
        IF EXISTS (
            SELECT FROM jsonb_array_elements(doc.body->'lines') l WHERE NOT EXISTS (
              SELECT FROM public.tbldmvattu_hanghoa i WHERE i.mst=unit_id AND i.ma_vattu=l->>'sku'
                AND i.ma_kho=l->>'warehouse' AND i.ma_nhom=l->>'group' AND i.sohieutk=l->>'account'
                AND i.trang_thai=1 AND (i.nam IS NULL OR i.nam=extract(year FROM period_start)))
        ) THEN RAISE EXCEPTION 'Có vật tư không còn hiệu lực trong kỳ.'; END IF;
        next_status:='PENDING';
    ELSIF action='RETURN' AND doc.status='PENDING' AND length(btrim(reason)) BETWEEN 1 AND 500 THEN next_status:='DRAFT';
    ELSIF action='APPROVE' AND doc.status='PENDING' THEN
        next_status:='APPROVED';
        v_num := coalesce(nullif(btrim(doc.voucher_number),''),portal_v2.next_voucher_number(
            unit_id,extract(year FROM (doc.body->>'date')::date)::int,'PN','purchase_receipt',doc_id::text));
    ELSIF action='POST' AND doc.status='APPROVED' THEN
        next_status:='POSTED';
        h:=purchase.post_receipt(doc,actor_name);
        SELECT kyhieu_ct,stt_gs INTO STRICT v_num,v_stt FROM public.tblchungtu_hdr WHERE mst=unit_id AND id=h;
    ELSE RAISE EXCEPTION 'Thao tác không phù hợp với trạng thái chứng từ.';
    END IF;
    UPDATE purchase.receipt SET version=version+1, status=next_status,
      body=CASE WHEN action='SAVE' THEN payload ELSE body END, header_id=coalesce(h,header_id),
      voucher_number=coalesce(v_num,voucher_number), stt_gs=coalesce(v_stt,stt_gs),
      history=history||jsonb_build_object('action',action,'actor',actor_name,'at',now(),'reason',reason)
      WHERE id=doc_id;
    RETURN doc.version+1;
END $$;

-- portal-voucher-numbering-v1
CREATE OR REPLACE FUNCTION portal_v2.guard_header_number() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.id IS DISTINCT FROM OLD.id OR NEW.mst IS DISTINCT FROM OLD.mst
       OR (nullif(btrim(OLD.kyhieu_ct),'') IS NOT NULL AND NEW.kyhieu_ct IS DISTINCT FROM OLD.kyhieu_ct)
       OR (OLD.stt_gs IS NOT NULL AND NEW.stt_gs IS DISTINCT FROM OLD.stt_gs) THEN
        RAISE EXCEPTION 'Không được đánh lại hoặc thay đổi số chứng từ, STT ghi sổ hoặc mã đầu phiếu đã ghi sổ.' USING ERRCODE='TBLCK';
    END IF;
    RETURN NEW;
END $$;

-- portal-voucher-numbering-v1
CREATE OR REPLACE FUNCTION portal_v2.guard_document_number() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (nullif(btrim(OLD.voucher_number),'') IS NOT NULL AND NEW.voucher_number IS DISTINCT FROM OLD.voucher_number)
       OR (OLD.stt_gs IS NOT NULL AND NEW.stt_gs IS DISTINCT FROM OLD.stt_gs)
       OR (nullif(btrim(OLD.header_id),'') IS NOT NULL AND NEW.header_id IS DISTINCT FROM OLD.header_id) THEN
        RAISE EXCEPTION 'Không được thay đổi số chứng từ, STT ghi sổ hoặc mã đầu phiếu đã cấp.' USING ERRCODE='TBLCK';
    END IF;
    RETURN NEW;
END $$;

-- portal-review-v1
create or replace procedure portal_v2.review_queue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    
begin
    open p_result for select v.id,v.day,v.kind,v.title,v.state,v.version,v.header_id,
                   coalesce(v.voucher_number,h.kyhieu_ct) as voucher_number,coalesce(v.stt_gs,h.stt_gs) as stt_gs,
                   v.payload::text as body,v.history::text as history,
                   v.signing_required,v.signed_by,v.approved_by,exists(select from portal_v2.voucher_signer s where s.mst=v.mst and s.uid=m.uid)
                   and v.approved_by<>m.uid and v.author<>m.uid as may_sign,v.author=m.uid as mine, m.reviewer and v.author<>m.uid as may_review
            from portal_v2.voucher_review v join purchase.member m using(mst)
            left join public.tblchungtu_hdr h on h.mst=v.mst and h.id=v.header_id
            where m.mst=v_mst and m.uid=actor and (m.reviewer or v.author=m.uid) and extract(year from v.day)=(args->>'year')::int
            order by v.day desc,v.id;
end $$;

-- portal-review-v1
create or replace procedure portal_v2.review_decide_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    vid uuid := (args->>'id')::uuid;
    rights record;
    v portal_v2.voucher_review%rowtype;
    v_day date;
    op text := args->>'action';
    next_state text;
    hdr text;
    v_num text;
    v_stt integer;
begin
    select * into v from portal_v2.voucher_review where mst=v_mst and id=vid for update;
    if not found then raise sqlstate 'V0404' using message='Yêu cầu không hợp lệ.'; end if;
    hdr := v.header_id;
    v_num := v.voucher_number;
    v_stt := v.stt_gs;
    v_day := v.day;
    if extract(year from v_day)::text is distinct from args->>'year' then
        raise sqlstate 'V0400' using message='Chọn đúng năm làm việc.';
    end if;
    select m.reviewer,p.is_open,u.opened into rights from purchase.member m join purchase.period p using(mst)
    left join commerce.unit u using(mst) where m.uid=actor and m.mst=v_mst and p.month=date_trunc('month',v_day)::date for share of m,p;
    if not found then raise sqlstate 'V0403' using message='Cần phân công người làm việc và mở kỳ của đơn vị.'; end if;
    if rights.is_open is not true or v_day<rights.opened then
        raise sqlstate 'V0400' using message='Kỳ đã khóa hoặc ngày chứng từ trước ngày mở sổ.';
    end if;
    if exists(select from portal_v2.period_lock where mst=v_mst and month=date_trunc('month',v_day)::date) then
        raise sqlstate 'V0400' using message='Kỳ đã khóa sổ. Nhờ quản trị đơn vị mở khóa kỳ.';
    end if;
    if rights.reviewer is not true or actor=v.author then raise sqlstate 'V0403' using message='Yêu cầu không hợp lệ.'; end if;
    if op='post' and v.state='posted' then
        open p_result for select v.state,v.version,hdr as header_id,
            coalesce(v.voucher_number,h.kyhieu_ct) as voucher_number,coalesce(v.stt_gs,h.stt_gs) as stt_gs
            from (values (hdr)) as ref(id) left join public.tblchungtu_hdr h on h.mst=v_mst and h.id=ref.id;
        return;
    end if;
    if v.state='approved' and (args->>'version')::int=v.version-1 and v.history->-1->>'action'=op
        and ((op='approve' and v.approved_by=actor) or (op='sign' and v.signing_required and v.signed_by=actor)) then
        open p_result for select v.state,v.version,hdr as header_id,v_num as voucher_number,v_stt as stt_gs;
        return;
    end if;
    if (args->>'version')::int is distinct from v.version then
        raise sqlstate 'V0409' using message='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.';
    end if;
    if op='approve' and v.state='pending' then next_state := 'approved';
    elsif op='sign' and v.state='approved' and v.signing_required and v.signed_by is null then
        if actor=v.approved_by or not exists(select from portal_v2.voucher_signer where mst=v_mst and uid=actor) then
            raise sqlstate 'V0403' using message='Cần người ký độc lập.';
        end if;
        next_state := 'approved';
    elsif op='return' and v.state='pending' and (args->>'validReason')::boolean then next_state := 'returned';
    elsif op='post' and v.state='approved' then
        if v.signing_required and v.signed_by is null then raise sqlstate 'V0400' using message='Chứng từ cần chữ ký cấp hai.'; end if;
        begin
            hdr := portal_v2.post_voucher(v,actor);
            select kyhieu_ct,stt_gs into strict v_num,v_stt from public.tblchungtu_hdr where mst=v_mst and id=hdr;
        exception
            when unique_violation then raise sqlstate 'V0409' using message='Hóa đơn hoặc mã chứng từ đã có trong sổ.';
            when no_data_found or too_many_rows then raise sqlstate 'V0400' using message='Kiểm tra mã, tài khoản, kho và nhóm trên thẻ tài sản.';
            when data_exception then raise sqlstate 'V0400' using message='Kiểm tra tài khoản, ngày, kho, số tiền và thông tin hóa đơn.';
        end;
        next_state := 'posted';
    else raise sqlstate 'V0400' using message='Kiểm tra trạng thái, thao tác và lý do trả lại.';
    end if;
    if op='sign' or (op='approve' and not v.signing_required) then
        v_num := coalesce(nullif(btrim(v.voucher_number),''),portal_v2.next_voucher_number(
            v_mst,extract(year from v_day)::int,portal_v2.voucher_kind_code(v.kind),'voucher_review',v.id::text));
    end if;
    update portal_v2.voucher_review set state=next_state,version=version+1,header_id=hdr,
        voucher_number=coalesce(v_num,voucher_number),stt_gs=coalesce(v_stt,stt_gs),
        approved_by=case when op='approve' then actor else approved_by end,
        signed_by=case when op='sign' then actor else signed_by end,
        history=history||jsonb_build_object('action',op,'actor',actor,'reason',args->>'reason','at',now())
    where mst=v_mst and id=vid;
    open p_result for select next_state as state,v.version+1 as version,hdr as header_id,v_num as voucher_number,v_stt as stt_gs;
end $$;

-- portal-review-v1
create or replace procedure portal_v2.review_submit_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    vid uuid := (args->>'id')::uuid;
    rights record;
    v portal_v2.voucher_review%rowtype;
    v_day date := (args->>'day')::date;
    doc jsonb := args->'payload';
    tab text;
    line jsonb;
    num text;
    tax text;
    series text;
    issue_day text;
    queued text;
    posted boolean;
    v_kind text := args->>'kind';
    l jsonb; n integer := 0; is_in boolean; item text; wh text; qty numeric;
    v_email text := nullif(btrim(doc#>>'{header,email}'),'');
    v_payment text := nullif(btrim(doc#>>'{header,hinhThucTT}'),'');
    v_side record; v_src text; v_detail text;
    v_tk text; v_grp text; v_resolved_grp text; v_groups integer; v_locked boolean;
    v_has_year_items boolean; v_field text; v_raw text; v_link integer;
begin
    select m.reviewer,p.is_open,u.opened into rights from purchase.member m join purchase.period p using(mst)
    left join commerce.unit u using(mst) where m.uid=actor and m.mst=v_mst and p.month=date_trunc('month',v_day)::date for share of m,p;
    if not found then raise sqlstate 'V0403' using message='Cần phân công người làm việc và mở kỳ của đơn vị.'; end if;
    if rights.is_open is not true or v_day<rights.opened then
        raise sqlstate 'V0400' using message='Kỳ đã khóa hoặc ngày chứng từ trước ngày mở sổ.';
    end if;
    if exists(select from portal_v2.period_lock where mst=v_mst and month=date_trunc('month',v_day)::date) then
        raise sqlstate 'V0400' using message='Kỳ đã khóa sổ. Nhờ quản trị đơn vị mở khóa kỳ.';
    end if;
    if exists(select from jsonb_array_elements(doc->'entries') entry_row cross join lateral (values (entry_row->>'debit'),(entry_row->>'credit')) k(code)
        where not exists(select from public.tbldmtaikhoan a where a.mst=v_mst and a.sohieutk=k.code and a.trang_thai=1))
    then raise sqlstate 'V0400' using message='Có tài khoản chưa mở trong sổ của đơn vị.'; end if;
    if extract(year from v_day)::text<>args->>'year' then
        raise sqlstate 'V0400' using message='Ngày chứng từ thuộc năm khác năm làm việc.';
    end if;
    IF v_kind IN ('phieuthutienmat','phieuchitienmat') THEN
        IF upper(v_payment)<>'TM' AND lower(v_payment)<>'tiền mặt' THEN
            RAISE EXCEPTION 'Phiếu thu/chi tiền mặt bắt buộc hình thức thanh toán là Tiền mặt (TM).' USING ERRCODE='V0400';
        END IF;
        v_payment := 'TM';
    END IF;
    IF length(v_email)>254 OR v_email !~ '^[^\s@]+@[^\s@]+\.[^\s@]+$' THEN
        RAISE EXCEPTION 'Email đối tác không hợp lệ.' USING ERRCODE='V0400';
    END IF;
    IF length(btrim(doc#>>'{header,soTaiKhoan}'))>50 OR length(btrim(doc#>>'{header,nganHang}'))>150 THEN
        RAISE EXCEPTION 'Số tài khoản tối đa 50 ký tự, tên ngân hàng tối đa 150 ký tự.' USING ERRCODE='V0400';
    END IF;
    FOR l IN SELECT jsonb_array_elements(doc->'entries') LOOP
        n := n+1;
        FOR v_side IN SELECT * FROM (VALUES
            (l->>'debit',l->>'chiTietNo','Nợ'), (l->>'credit',l->>'chiTietCo','Có')
        ) AS sides(acct,detail,label) LOOP
            v_src := portal_v2.account_detail_source(v_mst,v_side.acct);
            IF v_src IS NULL THEN CONTINUE; END IF;
            v_detail := nullif(btrim(v_side.detail),'');
            IF v_detail IS NULL OR NOT (CASE v_src
                WHEN 'customer' THEN EXISTS (SELECT FROM public.tbldmkhachhang c
                    WHERE c.mst=v_mst AND coalesce(c.trang_thai,1)=1 AND v_detail IN (c.id::text,c.mst_kh_ncc))
                WHEN 'supplier' THEN EXISTS (SELECT FROM public.tbldmnhacungcap s
                    WHERE s.mst=v_mst AND coalesce(s.trang_thai,1)=1 AND v_detail IN (s.id::text,s.mst_kh_ncc))
                ELSE EXISTS (SELECT FROM public.tbldmtaikhoan_chitiet a
                    WHERE a.mst=v_mst AND a.sohieutk=v_side.acct AND a.ma_chitiet=v_detail AND coalesce(a.trang_thai,1)=1)
            END) THEN
                RAISE EXCEPTION 'Dòng % · Chi tiết % TK % không hợp lệ.',n,v_side.label,v_side.acct USING ERRCODE='V0400';
            END IF;
        END LOOP;
    END LOOP;
    v_has_year_items := EXISTS (SELECT FROM public.tbldmvattu_hanghoa x
        WHERE x.mst=v_mst AND x.trang_thai=1 AND (x.nam IS NULL OR x.nam=extract(year from v_day)::int));
    FOREACH tab IN ARRAY ARRAY['stockIn','stockOut'] LOOP
        is_in := tab='stockIn';
        n := 0;
        FOR l IN SELECT jsonb_array_elements(CASE WHEN jsonb_typeof(doc->tab)='array' THEN doc->tab ELSE '[]'::jsonb END) LOOP
            n := n+1;
            item := nullif(btrim(l->>'maVatTu'),'');
            wh := nullif(btrim(CASE WHEN is_in THEN l->>'maKhoNhap' ELSE l->>'maKhoXuat' END),'');
            v_tk := nullif(btrim(CASE WHEN is_in THEN l->>'tkNhap' ELSE l->>'tkXuat' END),'');
            v_grp := nullif(btrim(l->>'maNhom'),'');
            WITH matched AS (
                SELECT i.ma_nhom,i.sohieutk FROM public.tbldmvattu_hanghoa i
                WHERE i.mst=v_mst AND i.ma_kho=wh AND i.ma_vattu=item AND i.trang_thai=1
                  AND (v_tk IS NULL OR i.sohieutk = v_tk)
                  AND (NOT v_has_year_items OR i.nam IS NULL OR i.nam=extract(year from v_day)::int)
                  AND (v_grp IS NULL OR i.ma_nhom=v_grp)
            )
            SELECT count(distinct matched.ma_nhom),min(matched.ma_nhom),bool_or(EXISTS (
                SELECT FROM public.tbldmkhohang w WHERE w.mst=v_mst AND w.sohieutk = matched.sohieutk
                  AND w.ma_kho=wh AND coalesce(w.trang_thai,1)=0))
            INTO v_groups,v_resolved_grp,v_locked FROM matched;
            IF v_groups>1 THEN
                RAISE EXCEPTION 'Dòng % · Chọn Nhóm vật tư cho mã %.',n,item USING ERRCODE='V0400';
            ELSIF v_groups=0 OR v_locked THEN
                RAISE EXCEPTION 'Dòng % · Kiểm tra kho, nhóm và mã vật tư.',n USING ERRCODE='V0400';
            END IF;
            BEGIN
                v_raw := nullif(btrim(l->>'dongHachToan'),'');
                v_link := v_raw::integer;
                IF v_raw !~ '^[0-9]+$' OR v_link NOT BETWEEN 1 AND jsonb_array_length(doc->'entries') THEN
                    RAISE EXCEPTION 'Dòng % · Dòng hạch toán không hợp lệ.',n USING ERRCODE='V0400';
                END IF;
                FOREACH v_field IN ARRAY ARRAY['soLuong','soLuongTheoChungTu','donGiaVon','donGiaBan','thanhTien','thanhTienBan'] LOOP
                    v_raw := nullif(btrim(l->>v_field),'');
                    IF (v_field='soLuong' AND (v_raw IS NULL OR v_raw::numeric<=0))
                       OR v_raw::numeric<0 OR v_raw::numeric>='Infinity'::numeric THEN
                        RAISE EXCEPTION 'Dòng % · % không hợp lệ.',n,v_field USING ERRCODE='V0400';
                    END IF;
                END LOOP;
                qty := btrim(l->>'soLuong')::numeric;
                IF is_in AND nullif(btrim(l->>'thanhTien'),'') IS NULL AND nullif(btrim(l->>'donGiaBan'),'') IS NULL THEN
                    RAISE EXCEPTION 'Dòng % · Thiếu giá trị nhập kho.',n USING ERRCODE='V0400';
                END IF;
            EXCEPTION WHEN data_exception THEN
                RAISE EXCEPTION 'Dòng % · Kiểm tra số lượng, đơn giá, thành tiền và dòng hạch toán.',n USING ERRCODE='V0400';
            END;
        END LOOP;
    END LOOP;
    foreach tab in array array['invoiceIn','invoiceOut'] loop
        for line in select value from jsonb_array_elements(case when jsonb_typeof(doc->tab)='array' then doc->tab else '[]'::jsonb end) loop
            num := btrim(coalesce(line->>'soHoaDon',''));
            tax := btrim(coalesce(line->>'maSoThue',''));
            if num='' or tax='' then continue; end if;
            series := coalesce(nullif(btrim(line->>'kyHieu'),''),doc#>>'{invoice,series}','');
            issue_day := coalesce(line->>'ngayHoaDon','');
            select exists(select from (
                select mst,mst_nguoi_muaban,kyhieu_hoadon,so_hoadon,ngay_hoadon from public.tblchungtu_dtl_hoadon where tab='invoiceIn'
                union all
                select mst,mst_nguoi_muaban,kyhieu_hoadon,so_hoadon,ngay_hoadon from public.tblchungtu_dtl_hoadon_banra where tab='invoiceOut'
            ) as h where h.mst=v_mst and h.mst_nguoi_muaban=tax and upper(coalesce(h.kyhieu_hoadon,''))=upper(series)
                and h.so_hoadon=num and (portal_v2.voucher_day(issue_day) is null
                or extract(year from h.ngay_hoadon)=extract(year from portal_v2.voucher_day(issue_day)))) into posted;
            if posted then
                raise sqlstate 'V0409' using message='Hóa đơn ký hiệu '||series||' số '||num||' của MST '||tax||' đã có trong sổ.';
            end if;
            select q.title into queued from portal_v2.voucher_review q
                cross join lateral jsonb_array_elements(coalesce(q.payload->tab,'[]'::jsonb)) x
            where q.mst=v_mst and q.id<>vid and q.state in ('pending','approved','returned')
                and x->>'soHoaDon'=num and x->>'maSoThue'=tax
                and upper(coalesce(nullif(x->>'kyHieu',''),q.payload#>>'{invoice,series}',''))=upper(series) limit 1;
            if found then
                raise sqlstate 'V0409' using message='Hóa đơn ký hiệu '||series||' số '||num||' đang nằm trong chứng từ chờ duyệt "'||coalesce(queued,'')||'".';
            end if;
        end loop;
    end loop;
    insert into portal_v2.voucher_review(mst,id,author,day,kind,title,payload,state,version,history,signing_required)
            values(v_mst,vid,actor,v_day,args->>'kind',args->>'title',doc::jsonb,'pending',1,jsonb_build_array(jsonb_build_object('action','submit','actor',actor::text,'at',now())),exists(select from portal_v2.voucher_signer s join purchase.member p using(mst,uid)
                join public.k_users u on u.u_id=s.uid where s.mst=v_mst and p.reviewer
                and (exists(select from portal_v2.unit_access g where g.mst=s.mst and g.user_id=s.uid)
                  or exists(select from public.k_orgs k where k.u_id=u.org_u_id and k.tax_code=s.mst))))
            on conflict(mst,id) do nothing;
    select * into strict v from portal_v2.voucher_review where mst=v_mst and id=vid for update;
    if v.author<>actor then raise sqlstate 'V0409' using message='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.'; end if;
    if v.state='returned' then
        update portal_v2.voucher_review set day=v_day,kind=args->>'kind',title=args->>'title',payload=doc,
            state='pending',version=version+1,history=history||jsonb_build_object('action','resubmit','actor',actor,'at',now())
        where mst=v_mst and id=vid;
    elsif (v.payload,v.day,v.kind,v.title) is distinct from (doc,v_day,args->>'kind',args->>'title') then
        raise sqlstate 'V0409' using message='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.';
    end if;
    PERFORM portal_v2.upsert_partner_bank_account(v_mst,doc#>>'{header,maSoThue}',
        doc#>>'{header,soTaiKhoan}',doc#>>'{header,nganHang}',false);
    open p_result for select id,state,version,header_id,voucher_number,stt_gs from portal_v2.voucher_review where mst=v_mst and id=vid;
end $$;

-- portal-work-v1
create or replace procedure portal_v2.work_list_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    select item_id::text as id, title, work_date::text as date, details::text as payload, version
    from portal_v2.work_item
    where mst=p->>'mst' and owner_id=p->>'owner' and category=p->>'category'
    order by work_date desc, updated_at desc, item_id;
end $$;

-- portal-work-v1
create or replace procedure portal_v2.work_save_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
    v_id text; v_title text; v_date text; v_payload text; v_version integer;
begin
    with input(mst,owner_id,category,item_id,title,work_date,details,version) as (
        values (p->>'mst',p->>'owner',p->>'category',(p->>'id')::uuid,p->>'title',
                (p->>'date')::date,p->'details',(p->>'version')::integer)
    ), inserted as (
        insert into portal_v2.work_item(mst,owner_id,category,item_id,title,work_date,details)
        select mst,owner_id,category,item_id,title,work_date,details from input where version=0
        on conflict do nothing returning *
    ), updated as (
        update portal_v2.work_item w set title=i.title,work_date=i.work_date,details=i.details,
            version=w.version+1,updated_at=now() from input i
        where (w.mst,w.owner_id,w.category,w.item_id,w.version)=(i.mst,i.owner_id,i.category,i.item_id,i.version)
        returning w.*
    )
    select item_id::text, title, work_date::text, details::text, version
    into v_id, v_title, v_date, v_payload, v_version
    from (select * from inserted union all select * from updated) saved;
    if found then
        if p->>'category'='vouchers' and length(coalesce(btrim(p#>>'{details,header,soTaiKhoan}'),''))<=50
            and length(coalesce(btrim(p#>>'{details,header,nganHang}'),''))<=150 then
            perform portal_v2.upsert_partner_bank_account(p->>'mst',p#>>'{details,header,maSoThue}',
                p#>>'{details,header,soTaiKhoan}',p#>>'{details,header,nganHang}',false);
        end if;
        open p_result for select v_id as id,v_title as title,v_date as date,v_payload as payload,v_version as version;
    else
        open p_result for select null::text as id,null::text as title,null::text as date,
            null::text as payload,null::integer as version where false;
    end if;
end $$;

-- portal-read-v1
create or replace procedure portal_v2.read_view_v1(in p_params text, inout p_result refcursor)
language plpgsql as $proc$
declare
    p jsonb := p_params::jsonb;
    source_sql text;
    sort_sql text;
begin
    case p->>'view'
    when 'DASHBOARD' then
        source_sql := $view$
            select (select count(*) from public.tblchungtu_hdr where mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1) as documents,
             (select count(*) from public.tbldmtaikhoan where mst=s.mst) as accounts,
             (select count(*) from public.tbldmkhachhang where mst=s.mst) as customers,
             (select count(*) from public.tbldmnhacungcap where mst=s.mst) as suppliers,
             (select count(distinct hdr_id) from public.tblgiaodich_taikhoan where mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1) as linked_documents,
             (select sum(du_co)::text from public.tbldmnhacungcap where mst=s.mst) as supplier_credit,
             (select sum(gia_tri_dau_ky)::text from public.tbldmvattu_hanghoa where mst=s.mst and nam::text=extract(year from s.start_date)::int::text) as stock_opening
             from scope s
        $view$;
        sort_sql := 'documents';
    when 'UNITS' then
        source_sql := $view$
            select tax_code code, k_name name, address, phone, email from public.k_orgs, scope s where tax_code=s.mst
        $view$;
        sort_sql := 'code';
    when 'PARTNER_BANKS' then
        source_sql := $view$
            select partner,code,name,is_default::text as is_default from (
                select distinct on (partner, code) partner,code,name,is_default
                from scope s cross join lateral (
                    select b.partner_tax_code partner,b.account_number code,b.bank_name name,
                           b.is_default,b.updated_at,1 priority
                    from portal_v2.partner_bank_account b where b.mst=s.mst
                    union all
                    select btrim(c.mst_kh_ncc),btrim(c.tai_khoan),coalesce(btrim(c.ngan_hang),''),true,null,2
                    from public.tbldmkhachhang c where c.mst=s.mst and coalesce(c.trang_thai,1)=1
                    union all
                    select btrim(v.mst_kh_ncc),btrim(v.tai_khoan),coalesce(btrim(v.ngan_hang),''),true,null,3
                    from public.tbldmnhacungcap v where v.mst=s.mst and coalesce(v.trang_thai,1)=1
                ) u
                where nullif(btrim(partner),'') is not null and nullif(btrim(code),'') is not null
                  and (s.ref='' or partner=btrim(s.ref))
                order by partner,code,priority asc,is_default desc,(nullif(name,'') is null) asc,updated_at desc nulls last
            ) chosen
        $view$;
        sort_sql := 'partner, is_default desc, code';
    when 'PARTNERS' then
        source_sql := $view$
            with customers as (
              select p.*,count(*) over(partition by mst_kh_ncc) copies from public.tbldmkhachhang p,scope s where p.mst=s.mst
            ), suppliers as (
              select p.*,count(*) over(partition by mst_kh_ncc) copies from public.tbldmnhacungcap p,scope s where p.mst=s.mst
            )
            select case when c.id is null then 'Nhà cung cấp' when v.id is null then 'Khách hàng' else 'Khách hàng / Nhà cung cấp' end kind,
              coalesce(c.mst_kh_ncc,v.mst_kh_ncc) code,coalesce(c.ten_congty,v.ten_congty) name,
              c.id::text customer_id,v.id::text supplier_id,
              v.ten_congty supplier_name,coalesce(c.dia_chi,v.dia_chi) address,coalesce(c.dien_thoai,v.dien_thoai) phone,
              c.du_no::text customer_debit,c.du_co::text customer_credit,v.du_no::text supplier_debit,v.du_co::text supplier_credit,
              coalesce(nullif(btrim(c.tai_khoan),''),nullif(btrim(v.tai_khoan),''),pb.account_number) bank_account,
              case when nullif(btrim(c.tai_khoan),'') is not null then coalesce(btrim(c.ngan_hang),'')
                   when nullif(btrim(v.tai_khoan),'') is not null then coalesce(btrim(v.ngan_hang),'')
                   else pb.bank_name end bank,
              coalesce(nullif(btrim(c.email),''),nullif(btrim(v.email),'')) email
            from customers c full join suppliers v on c.mst_kh_ncc=v.mst_kh_ncc and nullif(trim(c.mst_kh_ncc),'') is not null
              and c.copies=1 and v.copies=1
            left join lateral (
                select b.account_number,b.bank_name from portal_v2.partner_bank_account b
                where b.mst=coalesce(c.mst,v.mst) and b.partner_tax_code=coalesce(c.mst_kh_ncc,v.mst_kh_ncc)
                order by b.is_default desc,b.updated_at desc,b.account_number limit 1
            ) pb on true
        $view$;
        sort_sql := 'code';
    when 'ASSETS' then
        source_sql := $view$
            select 'Tài sản cố định' kind, ma_taisan code, ten_taisan name, sohieutk account, ma_kho warehouse, nguyengia::text cost, haomon_luyke::text accumulated, giatri_conlai::text residual
             from public.tbldmtaisan a, scope s where a.mst=s.mst
             union all
             select 'Chi phí trả trước', ma_taisan, ten_taisan, sohieutk, ma_kho, nguyengia::text, haomon_luyke::text, giatri_conlai::text
             from public.tbldmchiphi_tratruoc a, scope s where a.mst=s.mst
        $view$;
        sort_sql := 'code';
    when 'WAREHOUSES' then
        source_sql := $view$
            select ma_kho code, ten_kho name, sohieutk account from public.tbldmkhohang w, scope s where w.mst=s.mst
        $view$;
        sort_sql := 'code';
    when 'ITEMS' then
        source_sql := $view$
            select ma_vattu code, ten_vattu name, ma_kho warehouse, ma_nhom category, dvt unit, sohieutk account, nam as year, luong_dau_ky::text quantity, gia_tri_dau_ky::text amount
             from public.tbldmvattu_hanghoa i, scope s where i.mst=s.mst
        $view$;
        sort_sql := 'code';
    when 'STOCK' then
        source_sql := $view$
            select ngay_ct::date::text date, hdr_id::text document_id, ma_vattu code, ten_vattu name, tk_no_ma_kho warehouse_debit, tk_co_ma_kho warehouse_credit, dvt unit, soluong::text quantity, thanh_tien::text amount
             from public.tblgiaodich_vattu v, scope s where v.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
        $view$;
        sort_sql := 'date desc, code';
    when 'DOCUMENTS' then
        source_sql := $view$
            select h.ngay_ct::date::text date, h.kyhieu_ct code, h.stt_gs::text book_number, h.loai_chungtu kind, h.noi_dung description, h.ten_donvi partner, h.id::text document_id
             from public.tblchungtu_hdr h, scope s where h.mst=s.mst and
               ((s.ref='' and h.ngay_ct >= s.start_date and h.ngay_ct < s.end_date + 1) or h.id::text=s.ref)
        $view$;
        sort_sql := 'date desc,book_number,document_id';
    when 'ENTRIES' then
        source_sql := $view$
            select d.ngay_ct::date::text date, d.hdr_id::text document_id, h.kyhieu_ct code, h.stt_gs::text book_number, d.dong_ct line,
              d.tk_no debit_account, d.tk_co credit_account, d.doituong_no debit_object,
              d.doituong_co credit_object, d.so_tien::text amount, d.ma_ngoaite currency
             from public.tblchungtu_dtl_hachtoan d
             left join public.tblchungtu_hdr h on h.mst=d.mst and h.id=d.hdr_id
             cross join scope s where d.mst=s.mst and
               ((s.ref='' and d.ngay_ct >= s.start_date and d.ngay_ct < s.end_date + 1) or d.hdr_id::text=s.ref)
        $view$;
        sort_sql := 'date desc,code,book_number,line';
    when 'INVOICES' then
        source_sql := $view$
            select 'Mua vào' kind, ngay_hoadon::date::text date, so_hoadon code, kyhieu_hoadon series, nguoi_muaban partner, mst_nguoi_muaban tax_code, tien_hang::text net, thue::text tax, tongtien::text gross, hdr_id::text document_id
             from public.tblchungtu_dtl_hoadon i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
             union all
             select 'Bán ra', ngay_hoadon::date::text, so_hoadon, kyhieu_hoadon, nguoi_muaban, mst_nguoi_muaban, tien_hang::text, thue::text, tongtien::text, hdr_id::text
             from public.tblchungtu_dtl_hoadon_banra i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
        $view$;
        sort_sql := 'date desc,code';
    when 'LEDGER' then
        source_sql := $view$
            select ngay_ct::date::text date, stt_gs::text book_number, sohieutk account, sohieutk_doiung opposite, doituong object, noi_dung description, so_tien_no::text debit, so_tien_co::text credit, hdr_id::text document_id
             from public.tblgiaodich_taikhoan t, scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 and (s.ref='' or sohieutk=s.ref or (right(s.ref,1)='*' and starts_with(sohieutk,left(s.ref,-1))))
        $view$;
        sort_sql := 'date,book_number';
    when 'BALANCE' then
        source_sql := $view$
            select sohieutk account, sum(so_tien_no)::text debit, sum(so_tien_co)::text credit,
             (coalesce(sum(so_tien_no),0)-coalesce(sum(so_tien_co),0))::text difference
             from public.tblgiaodich_taikhoan t, scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 group by sohieutk
        $view$;
        sort_sql := 'account';
    when 'VAT' then
        source_sql := $view$
            select kind, count(*) invoices, sum(net)::text net, sum(tax)::text tax, sum(gross)::text gross from (
             select 'Mua vào' kind, tien_hang net, thue tax, tongtien gross from public.tblchungtu_dtl_hoadon i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
             union all
             select 'Bán ra', tien_hang, thue, tongtien from public.tblchungtu_dtl_hoadon_banra i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
             ) invoices group by kind
        $view$;
        sort_sql := 'kind';
    when 'RATES' then
        source_sql := $view$
            select ngay_ct::date::text date, ma_ngoaite currency, tygia::text rate, sohieutk account, noi_dung description, hdr_id::text document_id
             from public.tblgiaodich_ngoaite t, scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
        $view$;
        sort_sql := 'date desc,currency';
    when 'RECONCILIATION' then
        source_sql := $view$
            select coalesce(g.account,d.account) account, coalesce(g.debit,0)::text debit, coalesce(d.debit,0)::text entry_debit, coalesce(g.credit,0)::text credit, coalesce(d.credit,0)::text entry_credit,
             case when coalesce(g.debit,0)=coalesce(d.debit,0) and coalesce(g.credit,0)=coalesce(d.credit,0) then 'Khớp' else 'Chênh lệch' end status
             from (select sohieutk account, sum(so_tien_no) debit, sum(so_tien_co) credit from public.tblgiaodich_taikhoan t, scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 group by sohieutk) g
             full join (select account,sum(debit) debit,sum(credit) credit from public.tblchungtu_dtl_hachtoan d cross join scope s cross join lateral (values(d.tk_no,d.so_tien,0),(d.tk_co,0,d.so_tien)) l(account,debit,credit) where d.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 and nullif(account,'') is not null group by account) d on d.account=g.account
        $view$;
        sort_sql := 'account';
    when 'PERFORMANCE' then
        source_sql := $view$
            select to_char(date_trunc('month',ngay_ct),'YYYY-MM') as month,
              sum(case when left(sohieutk,3)='511' then coalesce(so_tien_co,0)-coalesce(so_tien_no,0) else 0 end)::text revenue,
              sum(case when left(sohieutk,3)='632' then coalesce(so_tien_no,0)-coalesce(so_tien_co,0) else 0 end)::text cost
            from public.tblgiaodich_taikhoan t,scope s where t.mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1
              and left(sohieutk,3) in ('511','632') and coalesce(left(sohieutk_doiung,3),'')<>'911'
            group by date_trunc('month',ngay_ct)
        $view$;
        sort_sql := 'month';
    when 'INCOME' then
        source_sql := $view$
            select left(sohieutk,3) account, sum(coalesce(so_tien_no,0))::text debit, sum(coalesce(so_tien_co,0))::text credit
            from public.tblgiaodich_taikhoan t,scope s
            where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
              and left(sohieutk,3) in ('511','515','521','632','635','641','642','711','811','821')
              and coalesce(left(sohieutk_doiung,3),'')<>'911'
            group by left(sohieutk,3)
        $view$;
        sort_sql := 'account';
    when 'CASHFLOW' then
        source_sql := $view$
            select left(sohieutk_doiung,3) opposite, sum(coalesce(so_tien_no,0))::text debit, sum(coalesce(so_tien_co,0))::text credit
            from public.tblgiaodich_taikhoan t,scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
              and left(sohieutk,3) in ('111','112') and coalesce(left(sohieutk_doiung,3),'') not in ('111','112')
            group by left(sohieutk_doiung,3)
        $view$;
        sort_sql := 'opposite';
    when 'OPENINGCHECK' then
        source_sql := $view$
            with accounts as (
              select sohieutk code,nullif(btrim(sohieutk_cha),'') parent,ten_tk name,
                coalesce(du_no_dau_ky,0)-coalesce(du_co_dau_ky,0) opening
              from public.tbldmtaikhoan t,scope s where t.mst=s.mst
            ), children as (select parent,sum(opening) amount from accounts where parent is not null group by parent),
            lines as (select a.code account,a.name,a.opening,c.amount as detail,a.opening-c.amount as difference
              from accounts a join children c on c.parent=a.code where a.opening<>c.amount
              union all select 'Σ','Tổng Nợ trừ Có các tài khoản chi tiết',sum(a.opening),0,sum(a.opening)
              from accounts a where not exists(select from children c where c.parent=a.code) having sum(a.opening)<>0
              union all select a.code,'Tài khoản thiếu tên',a.opening,null,null from accounts a where nullif(btrim(a.name),'') is null)
            select account,name,opening::text,detail::text,difference::text from lines
        $view$;
        sort_sql := 'account';
    when 'TRIAL' then
        source_sql := $view$
            with anchor as (
              select case when count(distinct ngay_nhap_so_du::date)=1 then min(ngay_nhap_so_du)::date end as opening_date
              from public.tblthongtindoanhnghiep o,scope s where o.mst=s.mst
            ), flows as (
              select sohieutk account,
                sum(coalesce(so_tien_no,0)-coalesce(so_tien_co,0)) filter (where ngay_ct>=a.opening_date and ngay_ct<s.start_date) prior,
                sum(so_tien_no) filter (where ngay_ct>=s.start_date) debit,
                sum(so_tien_co) filter (where ngay_ct>=s.start_date) credit
              from public.tblgiaodich_taikhoan t cross join scope s cross join anchor a
              where t.mst=s.mst and ngay_ct<s.end_date + 1 group by sohieutk
            ), catalogue as (
              select sohieutk account,sohieutk_cha parent,ten_tk name,du_no_dau_ky,du_co_dau_ky
              from public.tbldmtaikhoan t,scope s where t.mst=s.mst
            ), totals as (
              select coalesce(c.account,f.account) account,c.parent,c.name,
                case when a.opening_date<=s.start_date and c.account is not null and (c.du_no_dau_ky is not null or c.du_co_dau_ky is not null)
                  then coalesce(c.du_no_dau_ky,0)-coalesce(c.du_co_dau_ky,0)+coalesce(f.prior,0) end opening,
                coalesce(f.debit,0) debit,coalesce(f.credit,0) credit
              from catalogue c full join flows f using(account) cross join scope s cross join anchor a
            )
            select account,parent,name,opening::text,debit::text,credit::text,(opening+debit-credit)::text closing from totals,scope s
              where s.ref='' or account=s.ref
        $view$;
        sort_sql := 'account';
    when 'DEBTS' then
        source_sql := $view$
            select sohieutk account,doituong object,sum(so_tien_no)::text debit,sum(so_tien_co)::text credit,
              (coalesce(sum(so_tien_no),0)-coalesce(sum(so_tien_co),0))::text difference
            from public.tblgiaodich_taikhoan t,scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
              and left(sohieutk,3) in ('131','331') group by sohieutk,doituong
        $view$;
        sort_sql := 'account,object';
    when 'INBOX' then
        source_sql := $view$
            select case when i.seller=s.mst then 'Bán ra' else 'Mua vào' end kind, invoice_date::text date,number code,series,partner,
              seller,buyer,form,currency,net::text,tax::text,gross::text,imported_at::date::text imported,lines::text invoice_lines,
              case when net is null or tax is null then 'Thiếu tiền hàng hoặc tiền thuế'
                   when net+tax<>gross then 'Chênh lệch tiền hàng + thuế so với tổng'
                   when jsonb_array_length(lines)=0 then 'Thiếu chi tiết hàng hóa'
                   else 'Khớp tổng tiền' end check_result
            from portal_v2.invoice_inbox i,scope s where i.mst=s.mst and invoice_date >= s.start_date and invoice_date < s.end_date + 1
        $view$;
        sort_sql := 'date desc,series,code';
    when 'UNLISTED' then
        source_sql := $view$
            select case when i.seller=s.mst then 'Bán ra' else 'Mua vào' end kind, invoice_date::text date,number code,series,partner,
              seller,buyer,form,currency,net::text,tax::text,gross::text,imported_at::date::text imported,lines::text invoice_lines,
              case when net is null or tax is null then 'Thiếu tiền hàng hoặc tiền thuế'
                   when net+tax<>gross then 'Chênh lệch tiền hàng + thuế so với tổng'
                   when jsonb_array_length(lines)=0 then 'Thiếu chi tiết hàng hóa'
                   else 'Khớp tổng tiền' end check_result
            from portal_v2.invoice_inbox i,scope s where i.mst=s.mst and invoice_date >= s.start_date and invoice_date < s.end_date + 1
            and not exists (
              select 1 from public.tblchungtu_dtl_hoadon p
               where i.seller<>s.mst and p.mst=s.mst and p.mst_nguoi_muaban=i.seller
                 and p.mau_hoadon=i.form and p.kyhieu_hoadon=i.series and p.so_hoadon=i.number
              union all
              select 1 from public.tblchungtu_dtl_hoadon_banra p
               where i.seller=s.mst and p.mst=s.mst and coalesce(p.mst_nguoi_muaban,'')=i.buyer
                 and p.mau_hoadon=i.form and p.kyhieu_hoadon=i.series and p.so_hoadon=i.number
            )
        $view$;
        sort_sql := 'date desc,series,code';
    when 'INVENTORY' then
        source_sql := $view$
            with movement as (
              select ma_vattu code,tk_no_ma_kho warehouse,ten_vattu name,soluong qty,thanh_tien amount,ngay_ct dt,1 dir
              from public.tblchungtu_dtl_nhapvattu t,scope s where t.mst=s.mst and ngay_ct>=date_trunc('year',s.start_date) and ngay_ct<s.end_date+1
              union all select ma_vattu,tk_co_ma_kho,ten_vattu,soluong,thanh_tien,ngay_ct,-1
              from public.tblchungtu_dtl_xuatvattu t,scope s where t.mst=s.mst and ngay_ct>=date_trunc('year',s.start_date) and ngay_ct<s.end_date+1
            ), flows as (
              select code,warehouse,max(name) name,
                sum(dir*qty) filter(where dt<s.start_date) prior,
                sum(qty) filter(where dt>=s.start_date and dir=1) incoming,
                sum(qty) filter(where dt>=s.start_date and dir=-1) outgoing
              from movement cross join scope s group by code,warehouse
            ), opening as (
              select ma_vattu code,ma_kho warehouse,max(ten_vattu) name,sum(luong_dau_ky) qty
              from public.tbldmvattu_hanghoa t,scope s where t.mst=s.mst and nam::text=extract(year from s.start_date)::int::text group by ma_vattu,ma_kho
            ) select coalesce(o.code,f.code) code,coalesce(o.name,f.name) name,coalesce(o.warehouse,f.warehouse) warehouse,
              (o.qty+coalesce(f.prior,0))::text opening_qty,coalesce(f.incoming,0)::text incoming,coalesce(f.outgoing,0)::text outgoing,
              (o.qty+coalesce(f.prior,0)+coalesce(f.incoming,0)-coalesce(f.outgoing,0))::text closing_qty
              from opening o full join flows f on o.code=f.code and o.warehouse=f.warehouse
        $view$;
        sort_sql := 'code,warehouse';
    when 'ASSETMOVES' then
        source_sql := $view$
            select ngay_ct::date::text date,'Tăng tài sản' kind,ma_taisan code,ten_taisan name,soluong::text quantity,thanh_tien::text amount,hdr_id::text document_id
            from public.tblchungtu_dtl_tangtaisan t,scope s where t.mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1
            union all
            select ngay_ct::date::text,'Giảm tài sản',ma_taisan,ten_taisan,soluong::text,thanh_tien::text,hdr_id::text
            from public.tblchungtu_dtl_giamtaisan t,scope s where t.mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1
        $view$;
        sort_sql := 'date desc,code';
    when 'ALLOCATIONS' then
        source_sql := $view$
            select ngay_ct::date::text date,ma_taisan code,ten_taisan name,sohieutk account,taikhoan_phanbo opposite,
              nguyengia::text cost,haomon_luyke::text accumulated,giatri_conlai::text residual,muctrich::text amount,hdr_id::text document_id
            from public.tblchungtu_dtl_khaohao t,scope s where t.mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1
        $view$;
        sort_sql := 'date desc,code';
    when 'BANKS' then
        source_sql := $view$
            select ten_nh name, so_tk_nh code from public.tbldm_taikhoan_nganhang_donvi_sudung b, scope s where b.mst=s.mst
        $view$;
        sort_sql := 'code';
    when 'CONTACTS' then
        source_sql := $view$
            select ma_nguoi_gd code, ten_nguoi_gd name, mst_kh partner from public.tbldmnguoi_giaodich g, scope s where g.mst=s.mst
        $view$;
        sort_sql := 'name,code';
    when 'PAYMENT_METHODS' then
        source_sql := $view$
            select ma_httt code, trim(ten_httt) name, stt from public.tbldmhinhthuctt
        $view$;
        sort_sql := 'stt,code';
    when 'CURRENCIES' then
        source_sql := $view$
            select ma_ngoaite code, ten_ngoaite name from public.tbldmngoaite c, scope s where c.mst=s.mst
        $view$;
        sort_sql := 'code';
    else raise exception 'Unknown portal view' using errcode='P0002';
    end case;
    open p_result for execute format($page$
        with scope(mst,start_date,end_date,ref) as (values ($1,$2,$3,$4)),
        records as (%s),
        filtered as (select r.* from records r where strpos(lower(r::text),lower($5)) > 0),
        batch as (select * from filtered f order by %s, f::text limit $6 offset $7)
        select (select count(*) from filtered) as total, b.*
        from (values(1)) as single(n) left join batch b on true
        order by %s, b::text
    $page$, source_sql, sort_sql, sort_sql)
    using p->>'mst', (p->>'from')::date, (p->>'to')::date, p->>'ref', p->>'search',
          (p->>'size')::integer, (p->>'offset')::bigint;
end $proc$;

-- portal-lookup-v1
create or replace procedure portal_v2.lookup_accounts_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    select sohieutk, ten_tk, sohieutk_cha, trang_thai,
                       du_no_dau_ky::text, du_co_dau_ky::text,
                       portal_v2.account_detail_source(a.mst,a.sohieutk) is not null as requires_detail,
                       portal_v2.account_detail_source(a.mst,a.sohieutk) as detail_source
                from public.tbldmtaikhoan a
                where mst = p->>'mst'
                order by sohieutk;
end $$;

-- portal-lookup-v1
create or replace procedure portal_v2.lookup_details_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    select ma_chitiet, ten_chitiet, du_no_dau_ky::text, du_co_dau_ky::text
                from public.tbldmtaikhoan_chitiet
                where mst = p->>'mst' and sohieutk = p->>'code'
                order by ma_chitiet;
end $$;

-- commerce-book-v1
create or replace procedure commerce.book_export_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare
        relation text := p->>'relation';
        batch_size constant integer := 500;
        after_row tid := coalesce((p->>'after')::tid,'(0,0)'::tid);
    begin
        if relation='purchase.payment' then
            open p_result for select pay.ctid::text as position,row_to_json(pay)::text as line from purchase.payment pay
                join purchase.receipt r on r.id=pay.receipt where r.mst=p->>'mst'
                and pay.ctid>after_row order by pay.ctid limit batch_size;
        elsif relation='portal_v2.work_item' then
            open p_result for select t.ctid::text as position,row_to_json(t)::text as line from portal_v2.work_item t
                where mst=p->>'mst' and category in ('reports','vouchers','reconciliations','schedules')
                and t.ctid>after_row order by t.ctid limit batch_size;
        elsif relation in ('commerce.unit',
                'commerce.cash_entry',
                'commerce.household_due',
                'public.tbldmtaikhoan',
                'public.tbldmtaikhoan_chitiet',
                'public.tbldmkhachhang',
                'public.tbldmvattu_hanghoa',
                'public.tblchungtu_hdr',
                'public.tblchungtu_dtl_hachtoan',
                'public.tblchungtu_dtl_nhapvattu',
                'public.tblchungtu_dtl_hoadon',
                'public.tblchungtu_dtl_hoadon_banra',
                'public.tblgiaodich_taikhoan',
                'public.tblgiaodich_vattu',
                'public.tblchungtu_dtl_xuatvattu',
                'public.tbldmtaisan',
                'public.tbldmchiphi_tratruoc',
                'public.tblchungtu_dtl_tangtaisan',
                'public.tblchungtu_dtl_giamtaisan',
                'public.tblchungtu_dtl_khaohao',
                'public.tbldmnhacungcap',
                'portal_v2.voucher_review',
                'portal_v2.invoice_inbox',
                'purchase.receipt') then
            open p_result for execute format(
                'select t.ctid::text as position,row_to_json(t)::text as line from %I.%I t where mst=$1 and t.ctid>$3 order by t.ctid limit $2',
                split_part(relation,'.',1),split_part(relation,'.',2))
                using p->>'mst',batch_size,after_row;
        else raise sqlstate 'TB400';
        end if;
    end;
end $$;

DROP PROCEDURE IF EXISTS portal_v2.voucher_list_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.voucher_counts_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.voucher_kinds_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.taxable_goods_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.voucher_setting_get_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.voucher_setting_save_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.employee_search_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.employee_save_v1(text,refcursor);
DROP PROCEDURE IF EXISTS portal_v2.review_invoice_v1(text,refcursor);
DROP FUNCTION IF EXISTS portal_v2.voucher_rows(text,text,date,date);
DROP FUNCTION IF EXISTS portal_v2.draft_amount(jsonb);
DROP FUNCTION IF EXISTS portal_v2.draft_kind(jsonb);
DROP FUNCTION IF EXISTS portal_v2.check_deduction(jsonb,integer);
DROP FUNCTION IF EXISTS portal_v2.has_non_deductible(jsonb);
DROP FUNCTION IF EXISTS portal_v2.non_deductible_tax(jsonb);
DROP FUNCTION IF EXISTS portal_v2.stock_detail_warnings(text,jsonb);
DROP FUNCTION IF EXISTS portal_v2.stock_warnings(text,date,jsonb);
DROP FUNCTION IF EXISTS portal_v2.inventory_rows(text,date,date);
DROP FUNCTION IF EXISTS portal_v2.invoice_status(text,text);
DROP FUNCTION IF EXISTS portal_v2.invoice_lines(text,text);
DROP FUNCTION IF EXISTS portal_v2.payload_invoice_status(jsonb,boolean);
DROP FUNCTION IF EXISTS portal_v2.invoice_blank(jsonb);
DROP FUNCTION IF EXISTS portal_v2.tax_type_code(text);
DROP FUNCTION IF EXISTS portal_v2.unit_setting(text);
DROP FUNCTION IF EXISTS portal_v2.rows_of(jsonb,text);
DROP FUNCTION IF EXISTS portal_v2.assert_number_scope(text,text,text,text,integer);
DROP FUNCTION IF EXISTS portal_v2.check_account_details(text,jsonb);
DROP FUNCTION IF EXISTS portal_v2.account_detail_valid(text,text,text);
DROP FUNCTION IF EXISTS portal_v2.fail(text,text,text,text,integer,text,text);

-- Rights that only this release gave the application role (grants.sql, voucher entry). Routines dropped above
-- took their grants with them. Run with -v app_role=<application role>.
REVOKE INSERT, UPDATE ON public.tbldmcanbo_141 FROM :"app_role";
REVOKE UPDATE (mau_hoadon, kyhieu_hoadon, so_hoadon, ngay_hoadon, trang_thai_phat_hanh, nguon_cap_nhat, ma_tra_cuu,
  nguoi_cap_nhat, thoi_gian_cap_nhat) ON public.tblchungtu_dtl_hoadon_banra FROM :"app_role";

COMMIT;
