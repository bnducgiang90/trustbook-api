-- Synthetic data for the isolated test database. Safe to run repeatedly.
-- Nothing here comes from a real dump. Tax code 9800000001 is reserved for this file.
--
--   psql -v ON_ERROR_STOP=1 -h localhost -p 5433 -U trustbook_agent -d trustbook_agent_test \
--        -f src/test/resources/db-test/seed-test-data.sql
--
-- Optional: -v login_hash=<BCrypt hash> lets both users sign in (see README.md in this folder).
\set ON_ERROR_STOP on
\encoding UTF8

do $$
begin
    if current_database() not in ('trustbook_test', 'trustbook_agent_test') then
        raise exception 'Chỉ nạp dữ liệu giả vào DB test, không phải %', current_database();
    end if;
end $$;

begin;

insert into public.k_orgs(u_id, tax_code, k_name, email)
select '98000000-0000-4000-8000-000000000000', '9800000001', 'Công ty TNHH Dữ Liệu Thử', 'donvi@seed.test'
where not exists (select 1 from public.k_orgs where tax_code = '9800000001');

-- Two people: the manager approves, the accountant writes vouchers. '!' matches no password.
insert into public.k_users(u_id, username, email, hash_password, password, fullname, org_id, org_u_id)
select seed.u_id, seed.email, seed.email, '!', '', seed.fullname, o.id, o.u_id
from (values ('98000000-0000-4000-8000-000000000001', 'quanly@seed.test', 'Quản lý thử'),
             ('98000000-0000-4000-8000-000000000002', 'ketoan@seed.test', 'Kế toán thử')) seed(u_id, email, fullname)
join public.k_orgs o on o.tax_code = '9800000001'
where not exists (select 1 from public.k_users u where u.u_id = seed.u_id)
order by seed.u_id;

\if :{?login_hash}
update public.k_users set hash_password = :'login_hash'
where u_id in ('98000000-0000-4000-8000-000000000001', '98000000-0000-4000-8000-000000000002');
\endif

insert into portal_v2.unit_access(mst, user_id, role, may_create_unit) values
    ('9800000001', '98000000-0000-4000-8000-000000000001', 'manager', true),
    ('9800000001', '98000000-0000-4000-8000-000000000002', 'accountant', false)
on conflict do nothing;

insert into public.tbldmnamtaichinh(mst, namtc, ten_namtc, trang_thai)
values ('9800000001', 2026, 'Năm 2026', 1) on conflict do nothing;

insert into portal_v2.unit_profile(mst, mode) values ('9800000001', 'sme') on conflict (mst) do nothing;

insert into purchase.unit(mst, name) values ('9800000001', 'Công ty TNHH Dữ Liệu Thử') on conflict do nothing;
insert into purchase.member(uid, mst, reviewer) values
    ('98000000-0000-4000-8000-000000000001', '9800000001', true),
    ('98000000-0000-4000-8000-000000000002', '9800000001', false)
on conflict do nothing;
insert into purchase.period(mst, month, is_open)
select '9800000001', month::date, true from generate_series(date '2026-01-01', date '2026-12-01', interval '1 month') month
on conflict do nothing;

-- A workspace holding the unit; the data export route needs it. It deliberately has no member:
-- a user who already owns a workspace would change how the signup tests open a new unit.
insert into commerce.workspace(id, name, ends)
values ('98000000-0000-4000-8000-0000000000aa', 'Không gian thử', timestamptz '2099-12-31') on conflict do nothing;
insert into commerce.unit(mst, workspace, opened, mode, name)
values ('9800000001', '98000000-0000-4000-8000-0000000000aa', '2026-01-01', 'sme', 'Công ty TNHH Dữ Liệu Thử') on conflict do nothing;

-- Chart of accounts from the product's TT99 template.
select public.sp_seed_unit_catalog('9800000001', 'TT99-2026', 'seed-test-data')
where not exists (select 1 from public.tbldmtaikhoan where mst = '9800000001');

-- Balanced opening balances; partner details add up to their account.
update public.tbldmtaikhoan set du_no_dau_ky = 10000000 where mst = '9800000001' and sohieutk = '111' and coalesce(du_no_dau_ky, 0) = 0;
update public.tbldmtaikhoan set du_no_dau_ky = 5000000 where mst = '9800000001' and sohieutk = '131' and coalesce(du_no_dau_ky, 0) = 0;
update public.tbldmtaikhoan set du_co_dau_ky = 15000000 where mst = '9800000001' and sohieutk = '4111' and coalesce(du_co_dau_ky, 0) = 0;

insert into public.tbldmtaikhoan_chitiet(mst, sohieutk, ma_chitiet, ten_chitiet, du_no_dau_ky, du_co_dau_ky, su_dung, trang_thai) values
    ('9800000001', '131', '9800000101', 'Khách hàng thử Một', 3000000, 0, true, 1),
    ('9800000001', '131', '9800000102', 'Khách hàng thử Hai', 2000000, 0, true, 1)
on conflict do nothing;

insert into public.tbldmkhachhang(id, mst, mst_kh_ncc, ten_congty, dia_chi, khach_hang, nha_cungcap, trang_thai)
select seed.id, '9800000001', seed.tax, seed.name, 'Địa chỉ thử', seed.buys, seed.sells, 1
from (values ('seed-khach-1', '9800000101', 'Khách hàng thử Một', true, false),
             ('seed-khach-2', '9800000102', 'Khách hàng thử Hai', true, false),
             ('seed-ncc-1', '9800000201', 'Nhà cung cấp thử', false, true)) seed(id, tax, name, buys, sells)
where not exists (select 1 from public.tbldmkhachhang k where k.id = seed.id);

insert into public.tbldmvattu_hanghoa(mst, sohieutk, ma_kho, ma_nhom, ma_vattu, ten_vattu, dvt, luong_dau_ky, gia_tri_dau_ky, nam, trang_thai)
select '9800000001', '156', 'KHO01', 'HH', 'HH001', 'Hàng thử', 'Cái', 0, 0, 2026, 1
where not exists (select 1 from public.tbldmvattu_hanghoa where mst = '9800000001' and ma_vattu = 'HH001');

-- Two posted vouchers from before the review flow, so lists and period reports have rows.
-- Their numbers use a MAU prefix that the product never allocates.
create temporary table seed_voucher(id text, no text, kind text, day timestamp, stt int, memo text, debit text, credit text, amount numeric) on commit drop;
insert into seed_voucher values
    ('seed-ct-1', 'MAU-1', 'PT', '2026-01-05', 1, 'Thu tiền bán hàng thử', '111', '511', 2000000),
    ('seed-ct-2', 'MAU-2', 'PC', '2026-01-06', 2, 'Chi phí văn phòng thử', '642', '111', 500000);

create temporary table seed_new on commit drop as
select * from seed_voucher s where not exists (select 1 from public.tblchungtu_hdr h where h.id = s.id);

insert into public.tblchungtu_hdr(id, mst, kyhieu_ct, stt_gs, loai_chungtu, ngay_ct, noi_dung, ten_nguoi_giao_dich, hinhthuctt, nsd, ngay_thaydoi)
select id, '9800000001', no, stt, kind, day, memo, 'Người giao dịch thử', 'TM', 'seed-test-data', day from seed_new;
insert into public.tblchungtu_dtl_hachtoan(id, mst, hdr_id, ngay_ct, stt_gs, dong_ct, tk_no, tk_co, so_tien)
select id || '-1', '9800000001', id, day, stt, 1, debit, credit, amount from seed_new;
insert into public.tblgiaodich_taikhoan(mst, hdr_id, htoan_id, stt_gs, ngay_ct, noi_dung, sohieutk, so_tien_no, so_tien_co, sohieutk_doiung)
select '9800000001', id, id || '-1', stt, day, memo, leg.account, leg.debit_amount, leg.credit_amount, leg.other
from seed_new cross join lateral (values (debit, amount, 0::numeric, credit), (credit, 0::numeric, amount, debit))
    leg(account, debit_amount, credit_amount, other);

-- The application reads the common partner catalogue: convert the cards above (FEAT-PARTNER-MERGE-01, safe to repeat).
select portal_v2.partner_migrate_v1('9800000001');

commit;
