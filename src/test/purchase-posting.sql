-- Regression checks against the disposable purchase-demo fixture.
BEGIN;
DO $$
DECLARE
    doc uuid := gen_random_uuid();
    unit_id text := '9900000002';
    period_start date := '2026-11-01';
    payload jsonb := '{"date":"2026-11-12","invoiceDate":"2026-11-12","supplier":"NCC01",
        "series":"LAB","invoice":"TX-ROLLBACK","note":"Transaction test",
        "lines":[{"sku":"VT01","warehouse":"K01","group":"VL","account":"152","qty":1,"price":100,"vat":10}]}';
    doc_code text;
BEGIN
    PERFORM purchase.change_receipt('pilot-1','nguoilap',unit_id,period_start,doc,0,'SAVE',payload,NULL);
    PERFORM purchase.change_receipt('pilot-1','nguoilap',unit_id,period_start,doc,1,'SUBMIT',NULL,NULL);
    PERFORM purchase.change_receipt('pilot-2','nguoiduyet',unit_id,period_start,doc,2,'APPROVE',NULL,NULL);
    SELECT 'PN-'||number INTO doc_code FROM purchase.receipt WHERE id=doc;
    UPDATE purchase.period SET is_open=false WHERE mst=unit_id AND month=period_start;
    BEGIN
        PERFORM purchase.change_receipt('pilot-2','nguoiduyet',unit_id,period_start,doc,3,'POST',NULL,NULL);
        RAISE EXCEPTION 'Expected a closed-period rejection' USING ERRCODE='XX000';
    EXCEPTION WHEN raise_exception THEN
        IF SQLERRM <> 'Kỳ kế toán đã khóa.' THEN RAISE; END IF;
    END;
    UPDATE purchase.period SET is_open=true WHERE mst=unit_id AND month=period_start;
    UPDATE public.tbldmvattu_hanghoa SET trang_thai=0 WHERE mst=unit_id AND ma_vattu='VT01';
    BEGIN
        PERFORM purchase.change_receipt('pilot-2','nguoiduyet',unit_id,period_start,doc,3,'POST',NULL,NULL);
        RAISE EXCEPTION 'Expected a catalog rejection' USING ERRCODE='XX000';
    EXCEPTION WHEN no_data_found THEN NULL;
    END;
    IF EXISTS (SELECT FROM public.tblchungtu_hdr WHERE mst=unit_id AND kyhieu_ct=doc_code)
       OR NOT EXISTS (SELECT FROM purchase.receipt WHERE id=doc AND version=3 AND status='APPROVED' AND header_id IS NULL)
    THEN RAISE EXCEPTION 'Partial posting was not rolled back'; END IF;
END $$;
ROLLBACK;
