BEGIN;
CREATE TABLE IF NOT EXISTS commerce.setup_draft (
    workspace uuid NOT NULL, applicant text NOT NULL, version integer NOT NULL,
    name text NOT NULL, mst text NOT NULL, email text NOT NULL, opened text NOT NULL, mode text NOT NULL,
    PRIMARY KEY(workspace,applicant),
    FOREIGN KEY(workspace,applicant) REFERENCES commerce.membership(workspace,user_id)
);
ALTER TABLE commerce.setup_draft ADD COLUMN IF NOT EXISTS address text NOT NULL DEFAULT '';
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS address text NOT NULL DEFAULT '';
ALTER TABLE commerce.service_request ADD COLUMN IF NOT EXISTS order_id uuid REFERENCES commerce.orders;
CREATE TABLE IF NOT EXISTS commerce.invoice_amendment (
    case_id uuid PRIMARY KEY REFERENCES commerce.service_request,
    order_id uuid NOT NULL REFERENCES commerce.invoice_request,
    reference text NOT NULL UNIQUE, issued_at timestamptz NOT NULL, lookup_url text NOT NULL,
    buyer_name text NOT NULL, address text NOT NULL
);
ALTER TABLE commerce.orders ADD COLUMN IF NOT EXISTS replaces uuid REFERENCES commerce.orders;
CREATE TABLE IF NOT EXISTS commerce.notice_mail(
 workspace uuid NOT NULL,event_key text NOT NULL,uid text NOT NULL,attempts integer NOT NULL DEFAULT 0,
 next_attempt timestamptz NOT NULL DEFAULT now(),sent_at timestamptz,PRIMARY KEY(workspace,event_key,uid),
 FOREIGN KEY(workspace,event_key) REFERENCES commerce.notice(workspace,event_key));
CREATE OR REPLACE FUNCTION commerce.enqueue_notice() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO commerce.notice_mail(workspace,event_key,uid)
 SELECT NEW.workspace,NEW.event_key,m.user_id FROM commerce.membership m WHERE m.workspace=NEW.workspace AND m.role IN ('owner','billing')
 ON CONFLICT DO NOTHING;
 RETURN NEW;
END $$;
CREATE OR REPLACE TRIGGER queue_notice AFTER INSERT ON commerce.notice FOR EACH ROW EXECUTE FUNCTION commerce.enqueue_notice();
CREATE TABLE IF NOT EXISTS commerce.household_due(
 mst text NOT NULL REFERENCES commerce.unit,id uuid NOT NULL,day date NOT NULL,direction text NOT NULL CHECK(direction IN ('receipt','expense')),
 amount bigint NOT NULL CHECK(amount>0),partner text NOT NULL,actor text NOT NULL,PRIMARY KEY(mst,id));
ALTER TABLE commerce.cash_entry ADD COLUMN IF NOT EXISTS due_id uuid;
CREATE INDEX IF NOT EXISTS household_cash_due ON commerce.cash_entry(mst,due_id) WHERE due_id IS NOT NULL;
CREATE TABLE IF NOT EXISTS commerce.handover(
 source_case uuid PRIMARY KEY REFERENCES commerce.service_request,target_case uuid NOT NULL UNIQUE REFERENCES commerce.service_request,
 mst text NOT NULL,operator text NOT NULL,evidence text NOT NULL,completed_at timestamptz NOT NULL DEFAULT now());
ALTER TABLE commerce.service_request ADD COLUMN IF NOT EXISTS handler text;
ALTER TABLE commerce.service_request ADD COLUMN IF NOT EXISTS history jsonb NOT NULL DEFAULT '[]';
ALTER TABLE portal_v2.invoice_inbox ADD COLUMN IF NOT EXISTS lines jsonb NOT NULL DEFAULT '[]';
CREATE TABLE IF NOT EXISTS portal_v2.voucher_review (
 mst text NOT NULL, id uuid NOT NULL, author text NOT NULL, day date NOT NULL, kind text NOT NULL,
 title text NOT NULL, payload jsonb NOT NULL, state text NOT NULL CHECK(state IN ('pending','returned','approved','posted')),
 version integer NOT NULL, history jsonb NOT NULL, header_id text,
 PRIMARY KEY (mst,id), UNIQUE(mst,header_id));
ALTER TABLE portal_v2.report_share ADD COLUMN IF NOT EXISTS revoked boolean NOT NULL DEFAULT false;
ALTER TABLE portal_v2.voucher_review ADD COLUMN IF NOT EXISTS signing_required boolean NOT NULL DEFAULT false;
ALTER TABLE portal_v2.voucher_review ADD COLUMN IF NOT EXISTS approved_by text;
ALTER TABLE portal_v2.voucher_review ADD COLUMN IF NOT EXISTS signed_by text;
CREATE TABLE IF NOT EXISTS portal_v2.voucher_signer(mst text NOT NULL,uid text NOT NULL,PRIMARY KEY(mst,uid));
CREATE OR REPLACE FUNCTION portal_v2.voucher_day(value text) RETURNS date LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
 IF value IS NULL OR btrim(value)='' THEN RETURN NULL; END IF;
 IF value ~ '^\d{2}/\d{2}/\d{4}$' THEN
   RETURN make_date(right(value,4)::int,substr(value,4,2)::int,left(value,2)::int);
 END IF;
 IF value ~ '^\d{4}-\d{2}-\d{2}$' THEN RETURN value::date; END IF;
 RAISE EXCEPTION 'Ngày chứng từ không hợp lệ' USING ERRCODE='22007';
END $$;
-- Code of the person dealing for the partner (tbldmnguoi_giaodich.ma_nguoi_gd); the older screens kept only the name.
ALTER TABLE public.tblchungtu_hdr ADD COLUMN IF NOT EXISTS ma_nguoi_giao_dich varchar(50);
CREATE OR REPLACE FUNCTION portal_v2.post_voucher(v portal_v2.voucher_review,actor text)
RETURNS text LANGUAGE plpgsql AS $$
DECLARE
 header text; seq bigint; code text; l jsonb; n integer; value numeric; d date;
 tab text; line_id text; is_in boolean; item text; wh text; qty numeric; price numeric; amount numeric;
 card public.tbldmtaisan; linked jsonb; available numeric; accumulated numeric; cost numeric;
 invno text; series text; taxid text; counter integer; source_invoice jsonb:=v.payload->'invoice';
 cur text:=upper(coalesce(nullif(trim(v.payload->>'currency'),''),'VND')); is_foreign boolean; rate numeric:=1; places integer:=0;
BEGIN
 IF v.state<>'approved' THEN RAISE EXCEPTION 'Chứng từ cần được duyệt'; END IF;
 -- Amounts in a foreign currency are entered in that currency (2 decimals) and booked in VND at the voucher's rate.
 is_foreign:=cur<>'VND';
 IF is_foreign THEN
   rate:=nullif(v.payload->>'rate','')::numeric; places:=2;
   IF cur !~ '^[A-Z]{3}$' OR rate IS NULL OR rate<=0 THEN RAISE EXCEPTION 'Nhập tỷ giá quy đổi % sang VND',cur USING ERRCODE='22023'; END IF;
   IF v.kind IN ('tangtaisan','giamtaisan','khauhaotaisan') THEN RAISE EXCEPTION 'Chứng từ tài sản ghi bằng VND' USING ERRCODE='22023'; END IF;
 END IF;
 code:=CASE v.kind WHEN 'phieuthutienmat' THEN 'PT' WHEN 'phieuchitienmat' THEN 'PC'
  WHEN 'banhangthutiensau' THEN 'BH' WHEN 'phieunhapvattucongcu' THEN 'PN'
  WHEN 'phieuxuatvattucongcu' THEN 'PX' WHEN 'chungtunganhang' THEN 'NH'
  WHEN 'tangtaisan' THEN 'TS+' WHEN 'giamtaisan' THEN 'TS-' WHEN 'khauhaotaisan' THEN 'KH' WHEN 'chungtughiso' THEN 'GS' WHEN 'chungtuluuchuyennoibo' THEN 'LC' END;
 IF code IS NULL OR jsonb_array_length(v.payload->'entries')<1 THEN RAISE EXCEPTION 'Thiếu loại hoặc dòng hạch toán'; END IF;
 seq:=nextval('purchase.header_seq');
 header:='TBV'||seq;
 INSERT INTO public.tblchungtu_hdr(id,mst,kyhieu_ct,loai_chungtu,ngay_ct,noi_dung,ma_dv,ten_nguoi_giao_dich,mst_donvi,ten_donvi,dia_chi,dien_thoai,so_tknh,ngan_hang,hinhthuctt,nsd,ngay_thaydoi,ngoai_te,ma_nguoi_giao_dich)
 VALUES(header,v.mst,code||'-'||seq,code,v.day,v.title,coalesce(nullif(v.payload#>>'{header,khachHang}',''),nullif(v.payload#>>'{header,nhaCungCap}','')),
 v.payload#>>'{header,tenNguoiGiaoDich}',v.payload#>>'{header,maSoThue}',coalesce(nullif(v.payload#>>'{header,tenDonVi}',''),v.payload->>'partner'),
 v.payload#>>'{header,diaChi}',v.payload#>>'{header,dienThoai}',v.payload#>>'{header,soTaiKhoan}',v.payload#>>'{header,nganHang}',v.payload#>>'{header,hinhThucTT}',actor,now(),
 is_foreign,nullif(v.payload#>>'{header,maNguoiGiaoDich}',''));
 n:=0;
 FOR l IN SELECT jsonb_array_elements(v.payload->'entries') LOOP
   n:=n+1; value:=(l->>'amount')::numeric;
   IF value IS NULL OR value<=0 OR value<>round(value,places) OR round(value*rate)<=0 OR
      NOT EXISTS(SELECT FROM public.tbldmtaikhoan WHERE mst=v.mst AND sohieutk=l->>'debit' AND trang_thai=1) OR
      NOT EXISTS(SELECT FROM public.tbldmtaikhoan WHERE mst=v.mst AND sohieutk=l->>'credit' AND trang_thai=1)
   THEN RAISE EXCEPTION 'Kiểm tra tài khoản, số tiền hạch toán dòng %',n USING ERRCODE='22023'; END IF;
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
 FOREACH tab IN ARRAY ARRAY['stockIn','stockOut'] LOOP
   is_in:=tab='stockIn'; n:=0;
   FOR l IN SELECT jsonb_array_elements(v.payload->tab) LOOP
     n:=n+1; item:=l->>'maVatTu'; wh:=CASE WHEN is_in THEN l->>'maKhoNhap' ELSE l->>'maKhoXuat' END;
     qty:=nullif(l->>'soLuong','')::numeric; price:=nullif(l->>'donGiaBan','')::numeric;
     amount:=coalesce(nullif(l->>'thanhTien','')::numeric,round(qty*price,places));
     IF qty IS NULL OR qty<=0 OR amount IS NULL OR amount<0 OR NOT EXISTS (SELECT FROM public.tbldmvattu_hanghoa
       WHERE mst=v.mst AND ma_vattu=item AND ma_kho=wh AND trang_thai=1)
     THEN RAISE EXCEPTION 'Kiểm tra kho, hàng hóa và giá trị dòng %',n USING ERRCODE='22023'; END IF;
     -- Stock is valued in VND.
     amount:=round(amount*rate); price:=price*rate;
     line_id:=header||CASE WHEN is_in THEN 'N' ELSE 'X' END||n;
     EXECUTE format('insert into public.%I(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_no_ma_kho,tk_co_ma_kho,ma_vattu,ten_vattu,dvt,soluong,soluong_theochungtu,don_gia,thanh_tien,dong_hachtoan)
       values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16)',
       CASE WHEN is_in THEN 'tblchungtu_dtl_nhapvattu' ELSE 'tblchungtu_dtl_xuatvattu' END)
       USING line_id,v.mst,header,v.day,l->>'tkNhap',l->>'tkXuat',CASE WHEN is_in THEN wh END,CASE WHEN NOT is_in THEN wh END,
       item,l->>'tenVatTu',l->>'dvt',qty,nullif(l->>'soLuongTheoChungTu','')::numeric,price,amount,nullif(l->>'dongHachToan','')::int;
     INSERT INTO public.tblgiaodich_vattu(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_no_ma_kho,tk_co_ma_kho,ma_vattu,ten_vattu,dvt,soluong,don_gia,thanh_tien)
     VALUES(line_id,v.mst,header,v.day,l->>'tkNhap',l->>'tkXuat',CASE WHEN is_in THEN wh END,CASE WHEN NOT is_in THEN wh END,
       item,l->>'tenVatTu',l->>'dvt',qty,price,amount);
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
COMMIT;
