-- Apply to the PostgreSQL business database once, in a single transaction.
BEGIN;
CREATE SCHEMA purchase;
CREATE TABLE purchase.unit (
    mst varchar(15) PRIMARY KEY,
    name text NOT NULL
);
CREATE TABLE purchase.member (
    uid text NOT NULL,
    mst varchar(15) REFERENCES purchase.unit,
    reviewer boolean NOT NULL DEFAULT false,
    PRIMARY KEY (uid, mst)
);
CREATE TABLE purchase.period (
    mst varchar(15) REFERENCES purchase.unit,
    month date NOT NULL CHECK (extract(day from month) = 1),
    is_open boolean NOT NULL DEFAULT true,
    PRIMARY KEY (mst, month)
);
CREATE SEQUENCE purchase.header_seq;
CREATE TABLE purchase.receipt (
    id uuid PRIMARY KEY,
    mst varchar(15) NOT NULL,
    month date NOT NULL,
    number bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    version integer NOT NULL DEFAULT 1,
    status text NOT NULL CHECK (status IN ('DRAFT','PENDING','APPROVED','POSTED')),
    owner_uid text NOT NULL,
    body jsonb NOT NULL,
    history jsonb NOT NULL DEFAULT '[]',
    header_id text UNIQUE,
    FOREIGN KEY (mst, month) REFERENCES purchase.period
);
CREATE INDEX receipt_period ON purchase.receipt(mst, month, number DESC);
CREATE UNIQUE INDEX purchase_invoice ON purchase.receipt
    (mst, (body->>'supplier'), (upper(btrim(body->>'series'))), (upper(btrim(body->>'invoice'))),
     (left(body->>'invoiceDate',4))) WHERE status <> 'DRAFT';

-- One atomic operation writes the same accounting detail tables used by the legacy portal.
CREATE FUNCTION purchase.post_receipt(doc purchase.receipt, actor text) RETURNS text
LANGUAGE plpgsql AS $$
DECLARE
    h text := 'PN' || nextval('purchase.header_seq');
    partner public.tbldmkhachhang;
    item public.tbldmvattu_hanghoa;
    line jsonb;
    d date := (doc.body->>'date')::date;
    amount numeric;
    tax numeric;
    n integer := 0;
    row_id text;
BEGIN
    SELECT * INTO STRICT partner FROM public.tbldmkhachhang
      WHERE mst=doc.mst AND id=doc.body->>'supplier' AND nha_cungcap AND trang_thai=1;
    IF EXISTS (SELECT FROM public.tblchungtu_dtl_hoadon i WHERE i.mst=doc.mst
        AND i.mst_nguoi_muaban=partner.mst_kh_ncc AND upper(btrim(i.kyhieu_hoadon))=upper(btrim(doc.body->>'series'))
        AND upper(btrim(i.so_hoadon))=upper(btrim(doc.body->>'invoice'))
        AND extract(year FROM i.ngay_hoadon)=extract(year FROM (doc.body->>'invoiceDate')::date)) THEN
        RAISE EXCEPTION 'Hóa đơn của nhà cung cấp đã có trong sổ mua vào.';
    END IF;
    INSERT INTO public.tblchungtu_hdr(id,mst,kyhieu_ct,loai_chungtu,ngay_ct,noi_dung,ma_dv,
        mst_donvi,ten_donvi,hinhthuctt,nsd,ngay_thaydoi)
      VALUES(h,doc.mst,'PN-'||doc.number,'PN',d,doc.body->>'note',partner.id,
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

CREATE FUNCTION purchase.change_receipt(actor text, actor_name text, unit_id text, period_start date,
    doc_id uuid, expected integer, action text, payload jsonb, reason text) RETURNS integer
LANGUAGE plpgsql AS $$
DECLARE
    doc purchase.receipt;
    can_review boolean;
    open_period boolean;
    next_status text;
    h text;
BEGIN
    SELECT reviewer INTO can_review FROM purchase.member WHERE uid=actor AND mst=unit_id FOR SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Bạn chưa được giao đơn vị này.' USING ERRCODE='42501'; END IF;
    SELECT is_open INTO open_period FROM purchase.period WHERE mst=unit_id AND month=period_start FOR SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Kỳ kế toán chưa được thiết lập.' USING ERRCODE='P0001'; END IF;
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
    ELSIF action='APPROVE' AND doc.status='PENDING' THEN next_status:='APPROVED';
    ELSIF action='POST' AND doc.status='APPROVED' THEN
        next_status:='POSTED';
        h:=purchase.post_receipt(doc,actor_name);
    ELSE RAISE EXCEPTION 'Thao tác không phù hợp với trạng thái chứng từ.';
    END IF;
    UPDATE purchase.receipt SET version=version+1, status=next_status,
      body=CASE WHEN action='SAVE' THEN payload ELSE body END, header_id=coalesce(h,header_id),
      history=history||jsonb_build_object('action',action,'actor',actor_name,'at',now(),'reason',reason)
      WHERE id=doc_id;
    RETURN doc.version+1;
END $$;
CREATE FUNCTION purchase.workspace(actor text, unit_id text, period_start date) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
DECLARE result jsonb;
BEGIN
    IF NOT EXISTS (SELECT FROM purchase.member JOIN purchase.period USING(mst)
                   WHERE uid=actor AND mst=unit_id AND month=period_start) THEN
        RAISE EXCEPTION 'Bạn chưa được giao đơn vị hoặc kỳ này.' USING ERRCODE='42501';
    END IF;
    WITH docs AS (
        SELECT id, 'PN-'||number AS code, number, status, version, owner_uid=actor AS mine,
               body, history, header_id FROM purchase.receipt WHERE mst=unit_id AND month=period_start
    ), partners AS (
        SELECT id, ten_congty AS name FROM public.tbldmkhachhang
          WHERE mst=unit_id AND nha_cungcap AND trang_thai=1 ORDER BY ten_congty
    ), items AS (
        SELECT ma_vattu AS sku, ten_vattu AS name, ma_kho AS warehouse, ma_nhom AS "group",
               sohieutk AS account, dvt AS unit FROM public.tbldmvattu_hanghoa
          WHERE mst=unit_id AND trang_thai=1 AND (nam IS NULL OR nam=extract(year FROM period_start))
          ORDER BY ma_vattu,ma_kho
    ), entries AS (
        SELECT d.id, d.code, t.dong_ct AS line, t.tk_no AS debit, t.tk_co AS credit,
               t.doituong_co AS supplier, t.so_tien AS amount FROM docs d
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
COMMIT;
