-- Apply after product-v5 while posting is paused. Preserve all historical headers.
BEGIN;
CREATE TABLE IF NOT EXISTS portal_v2.voucher_counter (
  mst text NOT NULL,
  year integer NOT NULL CHECK (year BETWEEN 1900 AND 2200),
  scope_key text NOT NULL,
  last_value integer NOT NULL DEFAULT 0 CHECK (last_value >= 0),
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (mst, year, scope_key)
);

CREATE TABLE IF NOT EXISTS portal_v2.voucher_number_registry (
  mst text NOT NULL,
  year integer NOT NULL CHECK (year BETWEEN 1900 AND 2200),
  voucher_number text NOT NULL,
  kind_code text NOT NULL,
  source_type text NOT NULL CHECK (source_type IN ('voucher_review', 'purchase_receipt', 'purchase_payment')),
  source_id text NOT NULL,
  issued_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (mst, year, voucher_number),
  UNIQUE (mst, source_type, source_id)
);

ALTER TABLE portal_v2.voucher_review
    ADD COLUMN IF NOT EXISTS voucher_number varchar(20),
    ADD COLUMN IF NOT EXISTS stt_gs integer;
ALTER TABLE purchase.receipt
    ADD COLUMN IF NOT EXISTS voucher_number varchar(20),
    ADD COLUMN IF NOT EXISTS stt_gs integer;

DO $$
DECLARE target regclass;
BEGIN
    FOREACH target IN ARRAY ARRAY['portal_v2.voucher_review'::regclass, 'purchase.receipt'::regclass] LOOP
        IF NOT EXISTS (SELECT FROM pg_constraint WHERE conrelid=target AND conname='voucher_number_valid') THEN
            EXECUTE format($check$ALTER TABLE %s ADD CONSTRAINT voucher_number_valid
                CHECK (voucher_number IS NULL OR btrim(voucher_number) <> '')$check$, target);
        END IF;
        IF NOT EXISTS (SELECT FROM pg_constraint WHERE conrelid=target AND conname='book_stt_valid') THEN
            EXECUTE format('ALTER TABLE %s ADD CONSTRAINT book_stt_valid CHECK (stt_gs IS NULL OR stt_gs > 0)', target);
        END IF;
    END LOOP;
END $$;

CREATE OR REPLACE FUNCTION portal_v2.voucher_kind_code(p_kind text) RETURNS text
LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE p_kind
        WHEN 'phieuthutienmat' THEN 'PT'
        WHEN 'phieuchitienmat' THEN 'PC'
        WHEN 'banhangthutiensau' THEN 'BH'
        WHEN 'phieunhapvattucongcu' THEN 'PN'
        WHEN 'phieuxuatvattucongcu' THEN 'PX'
        WHEN 'chungtunganhang' THEN 'NH'
        WHEN 'tangtaisan' THEN 'TT'
        WHEN 'giamtaisan' THEN 'GT'
        WHEN 'khauhaotaisan' THEN 'KH'
        WHEN 'chungtughiso' THEN 'GS'
        WHEN 'chungtuluuchuyennoibo' THEN 'LC'
        WHEN 'purchase.pay' THEN 'UNC'
        WHEN 'purchase.receipt' THEN 'PN'
    END;
$$;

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
       OR p_code IS NULL OR p_code NOT IN ('PT','PC','BH','PN','PX','NH','TT','GT','TS+','TS-','KH','GS','LC','UNC')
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

-- A numbered voucher keeps its kind and year (SPEC C4). TS+ and TS- are the former codes of TT and GT.
CREATE OR REPLACE FUNCTION portal_v2.assert_number_scope(
    p_mst text, p_source_type text, p_source_id text, p_code text, p_year integer
) RETURNS void LANGUAGE plpgsql STABLE AS $$
DECLARE r portal_v2.voucher_number_registry;
BEGIN
    SELECT * INTO r FROM portal_v2.voucher_number_registry
    WHERE mst=p_mst AND source_type=p_source_type AND source_id=p_source_id;
    IF NOT FOUND THEN RETURN; END IF;
    IF r.year <> p_year OR (p_code IS NOT NULL
            AND replace(replace(r.kind_code,'TS+','TT'),'TS-','GT') <> replace(replace(p_code,'TS+','TT'),'TS-','GT')) THEN
        PERFORM portal_v2.fail('V0409','number_locked', format(
            'Phiếu đã có số %s nên không đổi loại hoặc chuyển sang năm khác. Bỏ phiếu này và lập phiếu mới.', r.voucher_number));
    END IF;
END $$;

CREATE OR REPLACE FUNCTION portal_v2.next_book_stt(p_mst text, p_year integer)
RETURNS integer LANGUAGE plpgsql AS $$
DECLARE v_next integer;
BEGIN
    IF nullif(btrim(p_mst),'') IS NULL OR p_year IS NULL OR p_year NOT BETWEEN 1900 AND 2200 THEN
        RAISE EXCEPTION 'Đơn vị hoặc năm ghi sổ không hợp lệ.' USING ERRCODE='22023';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|','vnum',p_mst,p_year::text,'BOOK_STT'),0));
    IF NOT EXISTS (SELECT FROM portal_v2.voucher_counter WHERE mst=p_mst AND year=p_year AND scope_key='BOOK_STT') THEN
        INSERT INTO portal_v2.voucher_counter(mst,year,scope_key,last_value)
        SELECT p_mst,p_year,'BOOK_STT',greatest(0,
            (SELECT max(stt_gs) FROM public.tblchungtu_hdr WHERE mst=p_mst AND extract(year FROM ngay_ct)=p_year),
            (SELECT max(stt_gs) FROM public.tblgiaodich_taikhoan WHERE mst=p_mst AND extract(year FROM ngay_ct)=p_year))
        ON CONFLICT DO NOTHING;
    END IF;
    UPDATE portal_v2.voucher_counter SET last_value=last_value+1, updated_at=now()
    WHERE mst=p_mst AND year=p_year AND scope_key='BOOK_STT' RETURNING last_value INTO v_next;
    RETURN v_next;
END $$;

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
    setting portal_v2.voucher_setting;
    deduct boolean; extra numeric; pending boolean; submitted_pending boolean; warnings jsonb; buyer text;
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
 -- No merge or undo while codes are turned into partner codes.
 PERFORM portal_v2.partner_lock_shared(v.mst);
    IF v.kind IN ('phieuthutienmat','phieuchitienmat') AND v_payment IS NULL THEN
        v_payment := 'TM';
    END IF;
    IF length(v_email)>254 OR v_email !~ '^[^\s@]+@[^\s@]+\.[^\s@]+$' THEN
        RAISE EXCEPTION 'Email đối tác không hợp lệ.' USING ERRCODE='V0400';
    END IF;
    IF length(btrim(v.payload#>>'{header,soTaiKhoan}'))>50 OR length(btrim(v.payload#>>'{header,nganHang}'))>150 THEN
        RAISE EXCEPTION 'Số tài khoản tối đa 50 ký tự, tên ngân hàng tối đa 150 ký tự.' USING ERRCODE='V0400';
    END IF;
    IF coalesce(v.payload#>>'{header,luuTaiKhoan}','') <> 'false' THEN
        PERFORM portal_v2.upsert_partner_bank_account(v.mst,v.payload#>>'{header,maSoThue}',
            v.payload#>>'{header,soTaiKhoan}',v.payload#>>'{header,nganHang}',false);
    END IF;
 PERFORM portal_v2.check_account_details(v.mst, v.payload->'entries');
 PERFORM portal_v2.check_deduction(v.payload, places);
 deduct := portal_v2.has_non_deductible(v.payload);
 setting := portal_v2.unit_setting(v.mst);
 SELECT coalesce(bool_or(h.value->>'pendingInvoice' = 'true'), false) INTO submitted_pending
   FROM jsonb_array_elements(v.history) h WHERE h.value->>'action' IN ('submit','resubmit');
 seq:=nextval('purchase.header_seq');
 header:='TBV'||seq;
 v_num := coalesce(nullif(btrim(v.voucher_number),''),portal_v2.next_voucher_number(v.mst,v_year,code,'voucher_review',v.id::text));
 v_stt := portal_v2.next_book_stt(v.mst,v_year);
 IF v_num LIKE 'TS+%' THEN code := 'TS+'; ELSIF v_num LIKE 'TS-%' THEN code := 'TS-'; END IF;
 -- Stock is read after the yearly STT lock and before any stock row, so two postings cannot see the same balance.
 warnings := portal_v2.stock_warnings(v.mst, v.day, v.payload);
 IF jsonb_array_length(warnings) > 0 AND setting.overstock = 'block' THEN
    RAISE EXCEPTION USING ERRCODE='V0409',
        MESSAGE=(SELECT string_agg(w.value->>'message', ' ') FROM jsonb_array_elements(warnings) w),
        DETAIL=jsonb_build_object('code','stock_short','errors',(SELECT jsonb_agg(jsonb_build_object(
            'tab','stockOut','line',w.value->'line','field','soLuong')) FROM jsonb_array_elements(warnings) w))::text;
 END IF;
 PERFORM set_config('portal_v2.stock_warnings', warnings::text, true);
 INSERT INTO public.tblchungtu_hdr(id,mst,kyhieu_ct,stt_gs,loai_chungtu,ngay_ct,noi_dung,ma_dv,ten_nguoi_giao_dich,mst_donvi,ten_donvi,dia_chi,dien_thoai,so_tknh,ngan_hang,hinhthuctt,email,nsd,ngay_thaydoi,ngoai_te,ma_nguoi_giao_dich)
 VALUES(header,v.mst,v_num,v_stt,code,v.day,v.title,coalesce(
   portal_v2.partner_resolve(v.mst,'customer',nullif(v.payload#>>'{header,khachHang}','')),nullif(v.payload#>>'{header,khachHang}',''),
   portal_v2.partner_resolve(v.mst,'supplier',nullif(v.payload#>>'{header,nhaCungCap}','')),nullif(v.payload#>>'{header,nhaCungCap}','')),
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
   extra := 0;
   IF deduct THEN
     extra := coalesce(nullif(btrim(l->>'thueKhongKhauTru'),''),'0')::numeric
       + coalesce((SELECT sum(nullif(btrim(s->>'thueKhongKhauTru'),'')::numeric)
                   FROM jsonb_array_elements(portal_v2.rows_of(v.payload,'stockIn')) s
                   WHERE btrim(s->>'dongHachToan') = n::text), 0);
     value := value + extra;
   END IF;
   INSERT INTO public.tblchungtu_dtl_hachtoan(id,mst,hdr_id,ngay_ct,dong_ct,tk_no,tk_co,so_tien,doituong_no,doituong_co,kyhieu_so_hoadon,
       thoihan_thanhtoan,thoihan_chietkhau,ma_ngoaite,ty_gia,nguyen_te)
   VALUES(header||'-'||n,v.mst,header,v.day,n,l->>'debit',l->>'credit',round(value*rate),
       portal_v2.partner_post_code(v.mst,l->>'debit',nullif(l->>'chiTietNo',''),actor,header),
       portal_v2.partner_post_code(v.mst,l->>'credit',nullif(l->>'chiTietCo',''),actor,header),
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
                amount := coalesce(amount,round(qty*price,places));
                extra := CASE WHEN deduct THEN coalesce(nullif(btrim(l->>'thueKhongKhauTru'),''),'0')::numeric ELSE 0 END;
                IF extra > 0 THEN
                    -- Tax that cannot be deducted is part of the cost of the goods (SPEC G4).
                    amount := amount + extra;
                    price := round(amount/qty, 8);
                END IF;
                amount := round(amount*rate);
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
   n:=0; is_in:=tab='invoiceIn';
   item:=CASE WHEN is_in THEN 'tblchungtu_dtl_hoadon' ELSE 'tblchungtu_dtl_hoadon_banra' END;
   FOR l IN SELECT jsonb_array_elements(portal_v2.rows_of(v.payload,tab)) LOOP
     n:=n+1; invno:=l->>'soHoaDon'; taxid:=l->>'maSoThue';
     series:=coalesce(nullif(l->>'kyHieu',''),source_invoice->>'series','');
     d:=portal_v2.voucher_day(l->>'ngayHoaDon');
     pending := NOT is_in AND portal_v2.invoice_blank(l) AND (setting.pending_invoice OR submitted_pending);
     IF pending THEN
       invno:=''; d:=NULL;
     ELSIF d IS NULL OR nullif(invno,'') IS NULL OR nullif(taxid,'') IS NULL THEN
       RAISE EXCEPTION 'Kiểm tra ngày, số hóa đơn và MST dòng %',n USING ERRCODE='22023';
     ELSE
       -- A sales invoice is unique by series, number and year; its buyer may have no tax code (SPEC G13).
       buyer := CASE WHEN is_in THEN taxid END;
       PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|',v.mst,item,buyer,upper(series),invno,extract(year from d)),0));
       EXECUTE format('select count(*) from public.%I where mst=$1 and ($2::text is null or mst_nguoi_muaban=$2)
         and upper(coalesce(kyhieu_hoadon,%L))=upper($3)
         and so_hoadon=$4 and extract(year from ngay_hoadon)=extract(year from $5::date) and hdr_id<>$6',item,'')
         INTO counter USING v.mst,buyer,series,invno,d,header;
       IF counter>0 THEN
         PERFORM portal_v2.fail('V0409','invoice_duplicate',format('Hóa đơn đã có trong sổ: ký hiệu %s số %s.',series,invno),tab,n,'soHoaDon');
       END IF;
     END IF;
     line_id := header||CASE WHEN is_in THEN 'M' ELSE 'B' END||n;
     EXECUTE format('insert into public.%I(id,mst,hdr_id,ngay_ct,tk_no,tk_co,mau_hoadon,kyhieu_hoadon,so_hoadon,ngay_hoadon,nguoi_muaban,mst_nguoi_muaban,tien_hang,thuesuat,thue,tongtien,ma_loai_thuesuat)
       values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16,$17)',item)
       USING line_id,v.mst,header,v.day,
       CASE WHEN is_in AND l->>'khongKhauTru'='true' THEN NULL ELSE l->>'tkThueDauVao' END,
       l->>'tkThueDauRa',coalesce(l->>'mauHoaDon',source_invoice->>'form'),series,invno,d,
       l->>'nguoiMuaBan',nullif(taxid,''),round(nullif(l->>'tienHang','')::numeric*rate),nullif(l->>'thueSuat','')::numeric,
       round(nullif(l->>'tienThue','')::numeric*rate),round(nullif(l->>'tongTien','')::numeric*rate),
       portal_v2.tax_type_code(l->>'hangHoaChiuThue');
     IF is_in THEN
       UPDATE public.tblchungtu_dtl_hoadon SET khong_khau_tru = coalesce(l->>'khongKhauTru'='true', false)
       WHERE id=line_id AND mst=v.mst AND hdr_id=header;
     ELSE
       UPDATE public.tblchungtu_dtl_hoadon_banra SET trang_thai_phat_hanh = CASE WHEN pending THEN 'pending' ELSE 'issued' END
       WHERE id=line_id AND mst=v.mst AND hdr_id=header;
     END IF;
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
           card.ma_taisan,card.ten_taisan,card.dvt,qty,
           amount + CASE WHEN deduct AND is_in THEN coalesce(nullif(btrim(linked->>'thueKhongKhauTru'),''),'0')::numeric ELSE 0 END,
           counter;
     END IF;
   END LOOP;
 END IF;
 RETURN header;
END $$;

CREATE OR REPLACE FUNCTION purchase.post_receipt(doc purchase.receipt, actor text) RETURNS text
LANGUAGE plpgsql AS $$
DECLARE
    h text := 'PN' || nextval('purchase.header_seq');
    partner public.tblkhachhang_nhacungcap;
    item public.tbldmvattu_hanghoa;
    line jsonb;
    d date := (doc.body->>'date')::date;
    v_year integer := extract(year FROM d);
    v_num text;
    v_stt integer;
    amount numeric;
    tax numeric;
    n integer := 0;
    row_id text;
BEGIN
    -- The screen's supplier codes came from the customer catalogue (SPEC H3); the partner gets the supplier role.
    PERFORM portal_v2.partner_lock_shared(doc.mst);
    SELECT * INTO STRICT partner FROM public.tblkhachhang_nhacungcap
      WHERE mst=doc.mst AND id=portal_v2.partner_resolve(doc.mst,'customer',doc.body->>'supplier') AND trang_thai=1;
    PERFORM portal_v2.partner_add_role(doc.mst,partner.id,'supplier',actor,h);
    IF EXISTS (SELECT FROM public.tblchungtu_dtl_hoadon i WHERE i.mst=doc.mst
        AND i.mst_nguoi_muaban=partner.mst_kh_ncc AND upper(btrim(i.kyhieu_hoadon))=upper(btrim(doc.body->>'series'))
        AND upper(btrim(i.so_hoadon))=upper(btrim(doc.body->>'invoice'))
        AND extract(year FROM i.ngay_hoadon)=extract(year FROM (doc.body->>'invoiceDate')::date)) THEN
        RAISE EXCEPTION 'Hóa đơn của nhà cung cấp đã có trong sổ mua vào.';
    END IF;
    v_num := coalesce(nullif(btrim(doc.voucher_number),''),portal_v2.next_voucher_number(doc.mst,v_year,'PN','purchase_receipt',doc.id::text));
    v_stt := portal_v2.next_book_stt(doc.mst,v_year);
    INSERT INTO public.tblchungtu_hdr(id,mst,kyhieu_ct,stt_gs,loai_chungtu,ngay_ct,noi_dung,ma_dv,
        mst_donvi,ten_donvi,hinhthuctt,nsd,ngay_thaydoi)
      VALUES(h,doc.mst,v_num,v_stt,'PN',d,doc.body->>'note',partner.id,
        partner.mst_kh_ncc,partner.ten_congty,'Công nợ',actor,now());
    FOR line IN SELECT value FROM jsonb_array_elements(doc.body->'lines') LOOP
        n := n+1;
        SELECT * INTO STRICT item FROM public.tbldmvattu_hanghoa WHERE mst=doc.mst
          AND sohieutk=line->>'account' AND ma_kho=line->>'warehouse' AND ma_nhom=line->>'group'
          AND ma_vattu=line->>'sku' AND trang_thai=1 AND (nam IS NULL OR nam=extract(year FROM d));
        amount := round((line->>'qty')::numeric * (line->>'price')::numeric);
        tax := round(amount * (line->>'vat')::numeric / 100);
        row_id := h || '-' || n;
        INSERT INTO public.tblchungtu_dtl_nhapvattu
          (id,mst,hdr_id,ngay_ct,tk_no,tk_no_ma_kho,tk_no_ma_nhom,tk_co,ma_vattu,ten_vattu,
           dvt,soluong,soluong_theochungtu,don_gia,thanh_tien,dong_hachtoan)
          VALUES(row_id,doc.mst,h,d,item.sohieutk,item.ma_kho,item.ma_nhom,'331',item.ma_vattu,
           item.ten_vattu,item.dvt,(line->>'qty')::numeric,(line->>'qty')::numeric,
           (line->>'price')::numeric,amount,2*n-1);
        INSERT INTO public.tblchungtu_dtl_hachtoan
          (id,mst,hdr_id,ngay_ct,dong_ct,tk_no,tk_co,doituong_co,so_tien,kyhieu_so_hoadon)
          VALUES(row_id,doc.mst,h,d,2*n-1,item.sohieutk,'331',partner.id,amount,doc.body->>'invoice');
        IF tax > 0 THEN
          INSERT INTO public.tblchungtu_dtl_hachtoan
            (id,mst,hdr_id,ngay_ct,dong_ct,tk_no,tk_co,doituong_co,so_tien,kyhieu_so_hoadon)
            VALUES(row_id||'T',doc.mst,h,d,2*n,'1331','331',partner.id,tax,doc.body->>'invoice');
        END IF;
        INSERT INTO public.tblchungtu_dtl_hoadon
          (id,mst,hdr_id,ngay_ct,tk_no,tk_co,kyhieu_hoadon,so_hoadon,ngay_hoadon,nguoi_muaban,
           mst_nguoi_muaban,tien_hang,thuesuat,thue,tongtien)
          VALUES(row_id,doc.mst,h,d,'1331','331',doc.body->>'series',doc.body->>'invoice',
           (doc.body->>'invoiceDate')::date,left(partner.ten_congty,100),partner.mst_kh_ncc,
           amount,(line->>'vat')::numeric,tax,amount+tax);
    END LOOP;
    RETURN h;
END $$;

CREATE OR REPLACE FUNCTION purchase.change_receipt(actor text, actor_name text, unit_id text, period_start date,
    doc_id uuid, expected integer, action text, payload jsonb, reason text) RETURNS integer
LANGUAGE plpgsql AS $$
DECLARE
    doc purchase.receipt;
    can_review boolean;
    open_period boolean;
    next_status text;
    h text; v_num text; v_stt integer;
    on_create boolean := (portal_v2.unit_setting(unit_id)).numbering = 'on_create';
    v_year integer := extract(year FROM coalesce(portal_v2.voucher_day(payload->>'date'), period_start));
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
        IF FOUND THEN
            IF on_create THEN
                UPDATE purchase.receipt SET voucher_number=portal_v2.next_voucher_number(
                    unit_id,v_year,'PN','purchase_receipt',doc_id::text) WHERE id=doc_id;
            END IF;
            RETURN 1;
        END IF;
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
    IF action='SAVE' AND doc.status='DRAFT' THEN
        next_status:='DRAFT';
        PERFORM portal_v2.assert_number_scope(unit_id,'purchase_receipt',doc_id::text,'PN',v_year);
        IF on_create AND doc.voucher_number IS NULL THEN
            v_num := portal_v2.next_voucher_number(unit_id,v_year,'PN','purchase_receipt',doc_id::text);
        END IF;
    ELSIF action='SUBMIT' AND doc.status='DRAFT' THEN
        IF NOT EXISTS (SELECT 1 FROM public.tblkhachhang_nhacungcap WHERE mst=unit_id
                       AND id=portal_v2.partner_resolve(unit_id,'customer',doc.body->>'supplier') AND trang_thai=1)
        THEN RAISE EXCEPTION 'Nhà cung cấp đã ngừng sử dụng.'; END IF;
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

CREATE OR REPLACE FUNCTION purchase.workspace(actor text, unit_id text, period_start date) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
DECLARE result jsonb;
BEGIN
    IF NOT EXISTS (SELECT FROM purchase.member JOIN purchase.period USING(mst)
                   WHERE uid=actor AND mst=unit_id AND month=period_start) THEN
        RAISE EXCEPTION 'Bạn chưa được giao đơn vị hoặc kỳ này.' USING ERRCODE='42501';
    END IF;
    WITH docs AS (
        SELECT r.id, coalesce(r.voucher_number,h.kyhieu_ct,'PN-'||r.number) AS code,
               r.number,r.status,r.version,r.owner_uid=actor AS mine,
               CASE WHEN r.body->>'supplier' IS NULL THEN r.body ELSE jsonb_set(r.body,'{supplier}',to_jsonb(coalesce(
                   portal_v2.partner_resolve(unit_id,'customer',r.body->>'supplier'),r.body->>'supplier'))) END AS body,
               r.history,r.header_id,
               coalesce(r.voucher_number,h.kyhieu_ct,CASE WHEN r.status='POSTED' THEN 'PN-'||r.number END) AS voucher_number,
               coalesce(r.stt_gs,h.stt_gs) AS stt_gs
        FROM purchase.receipt r LEFT JOIN public.tblchungtu_hdr h ON h.mst=r.mst AND h.id=r.header_id
        WHERE r.mst=unit_id AND r.month=period_start
    ), partners AS (
        SELECT id, ten_congty AS name FROM public.tblkhachhang_nhacungcap
          WHERE mst=unit_id AND gop_vao IS NULL AND nha_cungcap AND trang_thai=1 ORDER BY ten_congty
    ), items AS (
        SELECT ma_vattu AS sku, ten_vattu AS name, ma_kho AS warehouse, ma_nhom AS "group",
               sohieutk AS account, dvt AS unit FROM public.tbldmvattu_hanghoa
          WHERE mst=unit_id AND trang_thai=1 AND (nam IS NULL OR nam=extract(year FROM period_start))
          ORDER BY ma_vattu,ma_kho
    ), entries AS (
        SELECT d.id, d.code, t.dong_ct AS line, t.tk_no AS debit, t.tk_co AS credit,
               coalesce(portal_v2.partner_resolve(unit_id,'customer',t.doituong_co),t.doituong_co) AS supplier,
               t.so_tien AS amount FROM docs d
          JOIN public.tblchungtu_dtl_hachtoan t ON t.hdr_id=d.header_id AND t.mst=unit_id
          ORDER BY d.number DESC,t.dong_ct
    ), stock AS (
        SELECT d.id, d.code, s.ma_vattu AS sku, s.ten_vattu AS name, s.tk_no_ma_kho AS warehouse,
               s.soluong AS qty,s.dvt AS unit,s.thanh_tien AS amount FROM docs d
          JOIN public.tblchungtu_dtl_nhapvattu s ON s.hdr_id=d.header_id AND s.mst=unit_id
          ORDER BY d.number DESC,s.dong_hachtoan
    )
    SELECT jsonb_build_object('docs',coalesce((SELECT jsonb_agg(to_jsonb(d) ORDER BY number DESC) FROM docs d),'[]'),
        'partners',coalesce((SELECT jsonb_agg(to_jsonb(p)) FROM partners p),'[]'),
        'items',coalesce((SELECT jsonb_agg(to_jsonb(i)) FROM items i),'[]'),
        'entries',coalesce((SELECT jsonb_agg(to_jsonb(e)) FROM entries e),'[]'),
        'stock',coalesce((SELECT jsonb_agg(to_jsonb(s)) FROM stock s),'[]')) INTO result;
    RETURN result;
END $$;

CREATE OR REPLACE FUNCTION purchase.pay(actor_id text, unit_id text, source_month date, doc_id uuid,
    payment_id uuid, paid_day date, value_vnd bigint, bank text) RETURNS text LANGUAGE plpgsql AS $$
DECLARE doc purchase.receipt; old purchase.payment; balance numeric; header text; supplier text;
    v_num text; v_stt integer; v_year integer := extract(year FROM paid_day);
BEGIN
    IF NOT EXISTS (SELECT FROM purchase.member WHERE uid=actor_id AND mst=unit_id AND reviewer FOR SHARE)
       THEN RAISE EXCEPTION 'Cần người được phép ghi sổ.' USING ERRCODE='42501'; END IF;
    SELECT * INTO STRICT doc FROM purchase.receipt WHERE id=doc_id AND mst=unit_id AND month=source_month FOR UPDATE;
    SELECT * INTO old FROM purchase.payment WHERE id=payment_id;
    IF FOUND THEN
        IF old.receipt=doc_id AND old.amount=value_vnd AND old.day=paid_day AND old.bank_account=bank AND old.actor=actor_id
        THEN RETURN old.header_id; END IF;
        RAISE EXCEPTION 'Mã thanh toán đã dùng.';
    END IF;
    IF doc.status<>'POSTED' OR paid_day<(doc.body->>'date')::date OR value_vnd<=0
        OR EXISTS (SELECT FROM portal_v2.period_lock WHERE mst=unit_id AND month=date_trunc('month',paid_day)::date)
        OR NOT EXISTS (SELECT FROM purchase.period WHERE mst=unit_id AND month=date_trunc('month',paid_day)::date AND is_open FOR SHARE)
        THEN RAISE EXCEPTION 'Kiểm tra số tiền, chứng từ và kỳ thanh toán.'; END IF;
    IF bank !~ '^112[0-9]*$' OR NOT EXISTS (SELECT FROM public.tbldmtaikhoan WHERE mst=unit_id AND sohieutk=bank AND trang_thai=1)
        THEN RAISE EXCEPTION 'Chọn tài khoản ngân hàng đang sử dụng.'; END IF;
    SELECT coalesce(sum(so_tien),0) INTO balance FROM public.tblchungtu_dtl_hachtoan
        WHERE mst=unit_id AND hdr_id=doc.header_id AND tk_co='331';
    balance:=balance-coalesce((SELECT sum(amount) FROM purchase.payment WHERE receipt=doc.id),0);
    IF value_vnd>balance THEN RAISE EXCEPTION 'Số thanh toán vượt khoản phải trả.'; END IF;
    PERFORM portal_v2.partner_lock_shared(unit_id);
    header:='PC'||nextval('purchase.header_seq');
    supplier:=portal_v2.partner_resolve(unit_id,'customer',doc.body->>'supplier');
    PERFORM portal_v2.partner_add_role(unit_id,supplier,'supplier',actor_id,header);
    supplier:=coalesce(supplier,doc.body->>'supplier');
    v_num := portal_v2.next_voucher_number(unit_id,v_year,'UNC','purchase_payment',payment_id::text);
    v_stt := portal_v2.next_book_stt(unit_id,v_year);
    INSERT INTO public.tblchungtu_hdr(id,mst,kyhieu_ct,stt_gs,loai_chungtu,ngay_ct,noi_dung,ma_dv,hinhthuctt,nsd,ngay_thaydoi)
        VALUES(header,unit_id,v_num,v_stt,'UNC',paid_day,'Thanh toán NCC cho '||doc.header_id,supplier,'Ngân hàng',actor_id,now());
    INSERT INTO public.tblchungtu_dtl_hachtoan(id,mst,hdr_id,ngay_ct,dong_ct,tk_no,doituong_no,tk_co,so_tien)
        VALUES(header||'-1',unit_id,header,paid_day,1,'331',supplier,bank,value_vnd);
    PERFORM purchase.write_ledger(unit_id,header);
    INSERT INTO purchase.payment VALUES(payment_id,doc_id,value_vnd,paid_day,bank,header,actor_id,now());
    RETURN header;
END $$;

CREATE OR REPLACE FUNCTION portal_v2.guard_header_number() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.id IS DISTINCT FROM OLD.id OR NEW.mst IS DISTINCT FROM OLD.mst
       OR (nullif(btrim(OLD.kyhieu_ct),'') IS NOT NULL AND NEW.kyhieu_ct IS DISTINCT FROM OLD.kyhieu_ct)
       OR (OLD.stt_gs IS NOT NULL AND NEW.stt_gs IS DISTINCT FROM OLD.stt_gs) THEN
        PERFORM portal_v2.fail('TBLCK','number_locked','Không được đánh lại hoặc thay đổi số chứng từ, STT ghi sổ hoặc mã đầu phiếu đã ghi sổ.');
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION portal_v2.guard_document_number() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (nullif(btrim(OLD.voucher_number),'') IS NOT NULL AND NEW.voucher_number IS DISTINCT FROM OLD.voucher_number)
       OR (OLD.stt_gs IS NOT NULL AND NEW.stt_gs IS DISTINCT FROM OLD.stt_gs)
       OR (nullif(btrim(OLD.header_id),'') IS NOT NULL AND NEW.header_id IS DISTINCT FROM OLD.header_id) THEN
        PERFORM portal_v2.fail('TBLCK','number_locked','Không được thay đổi số chứng từ, STT ghi sổ hoặc mã đầu phiếu đã cấp.');
    END IF;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS period_number_guard ON public.tblchungtu_hdr;
CREATE TRIGGER period_number_guard BEFORE UPDATE ON public.tblchungtu_hdr
    FOR EACH ROW EXECUTE FUNCTION portal_v2.guard_header_number();

DROP TRIGGER IF EXISTS review_number_guard ON portal_v2.voucher_review;
CREATE TRIGGER review_number_guard BEFORE UPDATE ON portal_v2.voucher_review
    FOR EACH ROW EXECUTE FUNCTION portal_v2.guard_document_number();

DROP TRIGGER IF EXISTS receipt_number_guard ON purchase.receipt;
CREATE TRIGGER receipt_number_guard BEFORE UPDATE ON purchase.receipt
    FOR EACH ROW EXECUTE FUNCTION portal_v2.guard_document_number();

REVOKE EXECUTE ON FUNCTION portal_v2.voucher_kind_code(text), portal_v2.next_voucher_number(text,integer,text,text,text), portal_v2.next_book_stt(text,integer),
    portal_v2.assert_number_scope(text,text,text,text,integer) FROM PUBLIC;
COMMIT;
