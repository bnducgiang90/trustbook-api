-- Read-only inventory before FEAT-VOUCHER-ENTRY-01. Safe to run before the migration and on any database:
--   psql -X -v ON_ERROR_STOP=1 -f tools/voucher_number_audit.sql
-- Every section should be empty. Rows name the unit and the voucher so an accountant can fix them by hand.
BEGIN TRANSACTION READ ONLY;

\echo '== 1. Posted vouchers without a book number (STT ghi so); fill with tools/voucher_stt_backfill.sql'
select mst, extract(year from ngay_ct)::int as year, id, kyhieu_ct, ngay_ct::date as day
from public.tblchungtu_hdr where stt_gs is null order by 1, 2, 5, 3;

\echo '== 2. Book numbers used twice in one unit and year'
select mst, extract(year from ngay_ct)::int as year, stt_gs, count(*), string_agg(id, ', ' order by id) as headers
from public.tblchungtu_hdr where stt_gs is not null group by 1, 2, 3 having count(*) > 1 order by 1, 2, 3;

\echo '== 3. Posted vouchers without a voucher number'
select mst, extract(year from ngay_ct)::int as year, id, stt_gs, ngay_ct::date as day
from public.tblchungtu_hdr where coalesce(btrim(kyhieu_ct), '') = '' order by 1, 2, 5, 3;

\echo '== 4. Voucher numbers used twice in one unit and year'
select mst, extract(year from ngay_ct)::int as year, kyhieu_ct, count(*), string_agg(id, ', ' order by id) as headers
from public.tblchungtu_hdr where coalesce(btrim(kyhieu_ct), '') <> '' group by 1, 2, 3 having count(*) > 1 order by 1, 2, 3;

\echo '== 5. Posted lines on 141, 1388 or 3388 without a detail code'
select t.mst, t.hdr_id, t.dong_ct, side.name as side, side.account
from public.tblchungtu_dtl_hachtoan t
cross join lateral (values ('No', t.tk_no, t.doituong_no), ('Co', t.tk_co, t.doituong_co)) side(name, account, detail)
where (side.account like '141%' or side.account like '1388%' or side.account like '3388%')
  and coalesce(btrim(side.detail), '') = ''
order by 1, 2, 3, 4;

\echo '== 6. Vouchers waiting to be posted that the new rules would reject'
with unposted as (
    select mst, id, title, state, day, payload from portal_v2.voucher_review where state in ('pending', 'approved')
), entry as (
    select u.mst, u.id, u.title, u.state, line.n, side.name, side.account, side.detail
    from unposted u
    cross join lateral jsonb_array_elements(case when jsonb_typeof(u.payload->'entries') = 'array'
        then u.payload->'entries' else '[]'::jsonb end) with ordinality line(value, n)
    cross join lateral (values ('No', line.value->>'debit', line.value->>'chiTietNo'),
        ('Co', line.value->>'credit', line.value->>'chiTietCo')) side(name, account, detail)
), problem as (
    select mst, id, title, state, format('Dong %s: TK %s ben %s chua co chi tiet', n, account, name) as problem
    from entry where (account like '141%' or account like '1388%' or account like '3388%') and coalesce(btrim(detail), '') = ''
    union all
    select u.mst, u.id, u.title, u.state, format('Hoa don ban ra ky hieu %s so %s da co trong so',
        coalesce(line.value->>'kyHieu', ''), line.value->>'soHoaDon')
    from unposted u
    cross join lateral jsonb_array_elements(case when jsonb_typeof(u.payload->'invoiceOut') = 'array'
        then u.payload->'invoiceOut' else '[]'::jsonb end) line(value)
    where coalesce(btrim(line.value->>'soHoaDon'), '') <> '' and exists (
        select from public.tblchungtu_dtl_hoadon_banra b
        where b.mst = u.mst and b.so_hoadon = btrim(line.value->>'soHoaDon')
          and upper(coalesce(b.kyhieu_hoadon, '')) = upper(coalesce(line.value->>'kyHieu', u.payload#>>'{invoice,series}', ''))
          and extract(year from b.ngay_hoadon)::text in (left(line.value->>'ngayHoaDon', 4), right(line.value->>'ngayHoaDon', 4)))
)
select mst, id, title, state, problem, count(*) over () as total from problem order by 1, 2, 5;

\echo '== 7. Employee codes declared twice (the migration stops until they are merged)'
select mst, ma_vattu as employee_code, count(*) from public.tbldmcanbo_141 group by 1, 2 having count(*) > 1 order by 1, 2;

\echo '== 8. Taxable goods values on unposted vouchers that no catalog code matches (they are not stored)'
with source as (
    select mst, id::text as id, payload from portal_v2.voucher_review where state <> 'posted'
    union all
    select mst, item_id::text, details from portal_v2.work_item where category = 'vouchers'
), value as (
    select s.mst, s.id, btrim(line.value->>'hangHoaChiuThue') as value
    from source s
    cross join lateral (values ('invoiceIn'), ('invoiceOut')) tab(name)
    cross join lateral jsonb_array_elements(case when jsonb_typeof(s.payload->tab.name) = 'array'
        then s.payload->tab.name else '[]'::jsonb end) line(value)
)
select mst, id, value from value v
where coalesce(value, '') <> '' and upper(value) not in ('0%', '5%', '8%', '10%', 'KCT', 'KKKNT')
  and not exists (select from public.tbldmthue_suat_banra t where t.ma_loai = v.value)
group by 1, 2, 3 order by 1, 2, 3;

ROLLBACK;
