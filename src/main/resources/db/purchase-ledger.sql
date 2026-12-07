-- Apply after purchase-workflow.sql. Only new postings write ledger movements.
BEGIN;
CREATE OR REPLACE FUNCTION purchase.write_ledger(unit_id text, header text) RETURNS void LANGUAGE sql AS $$
    INSERT INTO public.tblgiaodich_taikhoan
        (mst,hdr_id,htoan_id,stt_gs,ngay_ct,noi_dung,sohieutk,doituong,so_tien_no,so_tien_co,sohieutk_doiung)
    SELECT d.mst,d.hdr_id,d.id,h.stt_gs,d.ngay_ct,h.noi_dung,l.account,l.partner,l.debit,l.credit,l.opposite
    FROM public.tblchungtu_dtl_hachtoan d JOIN public.tblchungtu_hdr h ON h.mst=d.mst AND h.id=d.hdr_id
    CROSS JOIN LATERAL (VALUES
        (d.tk_no,d.doituong_no,d.so_tien,0,d.tk_co),(d.tk_co,d.doituong_co,0,d.so_tien,d.tk_no)
    ) l(account,partner,debit,credit,opposite)
    WHERE d.mst=unit_id AND d.hdr_id=header;
$$;
CREATE OR REPLACE FUNCTION purchase.on_post() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM purchase.write_ledger(NEW.mst,NEW.header_id);
    INSERT INTO public.tblgiaodich_vattu
        (id,mst,hdr_id,ngay_ct,tk_no,tk_no_ma_kho,tk_no_ma_nhom,tk_co,ma_vattu,ten_vattu,dvt,
         soluong,soluong_theochungtu,don_gia,thanh_tien,dong_hachtoan)
    SELECT id,mst,hdr_id,ngay_ct,tk_no,tk_no_ma_kho,tk_no_ma_nhom,tk_co,ma_vattu,ten_vattu,dvt,
         soluong,soluong_theochungtu,don_gia,thanh_tien,dong_hachtoan
    FROM public.tblchungtu_dtl_nhapvattu WHERE mst=NEW.mst AND hdr_id=NEW.header_id;
    RETURN NEW;
END $$;
CREATE OR REPLACE TRIGGER purchase_post_ledger AFTER UPDATE OF status ON purchase.receipt
    FOR EACH ROW WHEN (OLD.status='APPROVED' AND NEW.status='POSTED') EXECUTE FUNCTION purchase.on_post();

CREATE TABLE IF NOT EXISTS purchase.payment (
    id uuid PRIMARY KEY, receipt uuid NOT NULL REFERENCES purchase.receipt, amount bigint NOT NULL CHECK(amount>0),
    day date NOT NULL, bank_account text NOT NULL, header_id text UNIQUE NOT NULL,
    actor text NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE OR REPLACE FUNCTION purchase.pay(actor_id text, unit_id text, source_month date, doc_id uuid,
    payment_id uuid, paid_day date, value_vnd bigint, bank text) RETURNS text LANGUAGE plpgsql AS $$
DECLARE doc purchase.receipt; old purchase.payment; balance numeric; header text; supplier text;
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
        OR NOT EXISTS (SELECT FROM purchase.period WHERE mst=unit_id AND month=date_trunc('month',paid_day)::date AND is_open FOR SHARE)
        THEN RAISE EXCEPTION 'Kiểm tra số tiền, chứng từ và kỳ thanh toán.'; END IF;
    IF bank !~ '^112[0-9]*$' OR NOT EXISTS (SELECT FROM public.tbldmtaikhoan WHERE mst=unit_id AND sohieutk=bank AND trang_thai=1)
        THEN RAISE EXCEPTION 'Chọn tài khoản ngân hàng đang sử dụng.'; END IF;
    SELECT coalesce(sum(so_tien),0) INTO balance FROM public.tblchungtu_dtl_hachtoan
        WHERE mst=unit_id AND hdr_id=doc.header_id AND tk_co='331';
    balance:=balance-coalesce((SELECT sum(amount) FROM purchase.payment WHERE receipt=doc.id),0);
    IF value_vnd>balance THEN RAISE EXCEPTION 'Số thanh toán vượt khoản phải trả.'; END IF;
    header:='PC'||nextval('purchase.header_seq'); supplier:=doc.body->>'supplier';
    INSERT INTO public.tblchungtu_hdr(id,mst,kyhieu_ct,loai_chungtu,ngay_ct,noi_dung,ma_dv,hinhthuctt,nsd,ngay_thaydoi)
        VALUES(header,unit_id,header,'UNC',paid_day,'Thanh toán NCC cho '||doc.header_id,supplier,'Ngân hàng',actor_id,now());
    INSERT INTO public.tblchungtu_dtl_hachtoan(id,mst,hdr_id,ngay_ct,dong_ct,tk_no,doituong_no,tk_co,so_tien)
        VALUES(header||'-1',unit_id,header,paid_day,1,'331',supplier,bank,value_vnd);
    PERFORM purchase.write_ledger(unit_id,header);
    INSERT INTO purchase.payment VALUES(payment_id,doc_id,value_vnd,paid_day,bank,header,actor_id,now());
    RETURN header;
END $$;
COMMIT;
