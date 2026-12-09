-- Privileges for the application role (BA spec G22, G23). Run as the database owner after every migration:
--   psql -v ON_ERROR_STOP=1 -v app_role=trustbook_app -f grants.sql
-- Grants cover the tables that exist when this runs, so a new table needs this script again.
BEGIN;

GRANT USAGE ON SCHEMA public, portal_v2, purchase, commerce TO :"app_role";

-- Application schemas: the application owns the rows; append-only tables are narrowed below.
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA portal_v2, purchase, commerce TO :"app_role";
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA portal_v2, purchase, commerce TO :"app_role";

-- Evidence tables: insert and read only.
REVOKE UPDATE, DELETE ON commerce.ops_log, commerce.invoice_amendment, commerce.handover,
  commerce.payment_file, commerce.payment_entry_file, commerce.invoice_file, portal_v2.access_log FROM :"app_role";
-- Money records change state but are never deleted by the application.
REVOKE DELETE ON commerce.receipt, commerce.payment_entry, commerce.payment_claim, commerce.refund,
  commerce.bank_account FROM :"app_role";
-- Product v4: lock logs and voucher history are evidence; a trial row is how one MST and one email get one trial.
REVOKE UPDATE, DELETE ON portal_v2.period_log, portal_v2.opening_log, portal_v2.voucher_history FROM :"app_role";
REVOKE DELETE ON commerce.trial FROM :"app_role";

-- Legacy accounting schema: read everything, write only what the portal and posting procedures need.
GRANT SELECT ON ALL TABLES IN SCHEMA public TO :"app_role";
GRANT INSERT, UPDATE ON public.k_orgs, public.k_users, public.tbldmnamtaichinh, public.tblchungtu_hdr,
  public.tblchungtu_dtl_hachtoan, public.tblchungtu_dtl_nhapvattu, public.tblchungtu_dtl_hoadon,
  public.tblgiaodich_taikhoan, public.tblgiaodich_vattu TO :"app_role";
-- Vouchers in a foreign currency also write the foreign currency book.
GRANT INSERT ON public.tblgiaodich_ngoaite TO :"app_role";
GRANT INSERT ON public.tblchungtu_dtl_xuatvattu, public.tblchungtu_dtl_hoadon_banra, public.tblchungtu_dtl_tangtaisan,
  public.tblchungtu_dtl_giamtaisan, public.tblchungtu_dtl_khaohao TO :"app_role";
GRANT USAGE ON SEQUENCE public.k_orgs_id_seq1, public.k_users_id_seq1 TO :"app_role";
-- Catalog screens write through sp_cate_upsert and sp_cate_update_status, which run with the caller's rights.
GRANT INSERT, UPDATE ON public.tbldmkhachhang, public.tbldmnhacungcap, public.tbldmtaisan, public.tbldmchiphi_tratruoc,
  public.tbldmvattu_hanghoa, public.tbldmkhohang, public.tbldmnhomhang, public.tbldmtaikhoan, public.tbldmtaikhoan_chitiet TO :"app_role";
GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA public TO :"app_role";

COMMIT;
