-- FEAT-PARTNER-MERGE-01: made-up cards and ledger lines in the two OLD catalogues, one case per trap of SPEC H1-H3.
-- Unit 9800000002, isolated test database only. Safe to run again: existing rows are kept.
--   psql -v ON_ERROR_STOP=1 -h localhost -p 5433 -U trustbook_agent -d trustbook_agent_test -f seed-partner-data.sql
-- Expected result of tools/partner_audit.sql for this unit (PartnerToolsDatabaseTests checks it):
--   customers 5, suppliers 5, auto_pairs 1 (7+9), review_groups 2 (tax 2000000008, name of 12+13), shared_codes 1 (5),
--   payable_lines_mixed 3, unresolved_lines 2 ('999' and tax 2000000008), lines_without_code 1.
BEGIN;

insert into public.tbldmkhachhang(mst, id, mst_kh_ncc, ten_congty, dia_chi, khach_hang, nha_cungcap, du_no, du_co, trang_thai)
select '9800000002', seed.id, seed.tax, seed.name, seed.address, seed.buys, seed.sells, seed.debit, seed.credit, 1
from (values
    ('5', '2000000005', 'Công ty TNHH An Phát', '5 Lý Thường Kiệt', true, true, 100000, 0),
    ('7', '2000000007', 'Công ty Cổ phần Cặp Đôi', '7 Hàng Bài', true, false, 700000, 0),
    ('8', '2000000008', 'Công ty TNHH Khác Địa Chỉ', '1 Phố Huế', true, false, 0, 0),
    ('11', '2000000011', 'Công ty TNHH Hai Vai', '11 Trần Phú', true, true, 0, 0),
    ('12', null, 'Cửa hàng Không Thuế', null, true, false, 0, 0)) seed(id, tax, name, address, buys, sells, debit, credit)
where not exists (select 1 from public.tbldmkhachhang k where k.mst = '9800000002' and k.id = seed.id);

insert into public.tbldmnhacungcap(mst, id, mst_kh_ncc, ten_congty, dia_chi, khach_hang, nha_cungcap, du_no, du_co, trang_thai)
select '9800000002', seed.id, seed.tax, seed.name, seed.address, false, true, seed.debit, seed.credit, 1
from (values
    ('5', '2000000015', 'Công ty TNHH Bình Minh', '15 Giải Phóng', 0, 500000),
    ('9', '2000000007', 'CONG TY  CO PHAN CAP DOI', null, 0, 900000),
    ('10', '2000000008', 'Công ty TNHH Khác Địa Chỉ', '2 Tràng Tiền', 0, 0),
    ('NHACUNGCAP-DAI-0001', '2000000016', 'Công ty TNHH Mã Dài', null, 0, 0),
    ('13', '-', 'cua hang khong thue', null, 0, 0)) seed(id, tax, name, address, debit, credit)
where not exists (select 1 from public.tbldmnhacungcap k where k.mst = '9800000002' and k.id = seed.id);

insert into purchase.unit(mst, name) values ('9800000002', 'Công ty Thử Đối Tác') on conflict do nothing;
insert into purchase.period(mst, month, is_open) values ('9800000002', '2026-01-01', true) on conflict do nothing;

-- A posted goods receipt of the purchase screen: its TK 331 code is a CUSTOMER card (5 = An Phát), and its payment.
insert into purchase.receipt(id, mst, month, status, owner_uid, body, header_id)
values ('98000000-0000-4000-8000-000000000201', '9800000002', '2026-01-01', 'POSTED', 'seed',
    '{"date":"2026-01-10","supplier":"5","series":"AA","invoice":"1","invoiceDate":"2026-01-10","lines":[]}'::jsonb, 'seed2-PN1'),
  ('98000000-0000-4000-8000-000000000202', '9800000002', '2026-01-01', 'POSTED', 'seed',
    '{"date":"2026-01-11","supplier":"7","series":"AA","invoice":"2","invoiceDate":"2026-01-11","lines":[]}'::jsonb, 'seed2-PN2')
on conflict do nothing;
insert into purchase.payment(id, receipt, amount, day, bank_account, header_id, actor)
values ('98000000-0000-4000-8000-000000000301', '98000000-0000-4000-8000-000000000201', 500000, '2026-01-20', '1121', 'seed2-UNC1', 'seed')
on conflict do nothing;

create temporary table seed_line(header text, day date, debit text, credit text, debit_code text, credit_code text, amount numeric) on commit drop;
insert into seed_line values
    ('seed2-PN1', '2026-01-10', '156', '331', null, '5', 1100000),
    ('seed2-PN2', '2026-01-11', '156', '331', null, '7', 700000),
    ('seed2-UNC1', '2026-01-20', '331', '1121', '5', null, 500000),
    -- General entry screen: the TK 331 code is a SUPPLIER card (5 = Bình Minh, 9 = the pair of customer 7).
    ('seed2-NH1', '2026-01-12', '642', '331', null, '5', 2200000),
    ('seed2-NH2', '2026-01-13', '642', '331', null, '9', 300000),
    ('seed2-BH1', '2026-01-14', '131', '511', '5', null, 3300000),
    -- A line that stored the tax code instead of the partner code (H2), an unknown code, an ambiguous tax code.
    ('seed2-BH2', '2026-01-15', '131', '511', '2000000007', null, 400000),
    ('seed2-BH3', '2026-01-16', '131', '511', '999', null, 50000),
    ('seed2-BH4', '2026-01-17', '131', '511', '2000000008', null, 60000),
    ('seed2-BH5', '2026-01-18', '131', '511', null, null, 70000);

create temporary table seed_new on commit drop as
select s.*, row_number() over (order by s.day)::int as stt from seed_line s
where not exists (select 1 from public.tblchungtu_hdr h where h.mst = '9800000002' and h.id = s.header);

insert into public.tblchungtu_hdr(id, mst, kyhieu_ct, stt_gs, loai_chungtu, ngay_ct, noi_dung, nsd, ngay_thaydoi)
select header, '9800000002', header, stt, left(split_part(header, '-', 2), length(split_part(header, '-', 2)) - 1), day,
    'Dữ liệu thử đối tác', 'seed-partner-data', day from seed_new;
insert into public.tblchungtu_dtl_hachtoan(id, mst, hdr_id, ngay_ct, stt_gs, dong_ct, tk_no, tk_co, so_tien, doituong_no, doituong_co)
select header || '-1', '9800000002', header, day, stt, 1, debit, credit, amount, debit_code, credit_code from seed_new;
insert into public.tblgiaodich_taikhoan(mst, hdr_id, htoan_id, stt_gs, ngay_ct, noi_dung, sohieutk, doituong, so_tien_no, so_tien_co, sohieutk_doiung)
select '9800000002', header, header || '-1', stt, day, 'Dữ liệu thử đối tác', leg.account, leg.code, leg.debit_amount, leg.credit_amount, leg.other
from seed_new cross join lateral (values (debit, debit_code, amount, 0::numeric, credit), (credit, credit_code, 0::numeric, amount, debit))
    leg(account, code, debit_amount, credit_amount, other);

COMMIT;
