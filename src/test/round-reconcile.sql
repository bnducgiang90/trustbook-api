-- Read independently after compatibility-round.ps1. No writes, including on B3.
\set ON_ERROR_STOP on
begin read only;
do $$
declare
    expected integer;
    n integer;
begin
    if current_database() not in ('tb_round_a','tb_round_b1','tb_round_b2','tb_v23_a','tb_v23_b1','tb_v23_b2','tb_v32_a','tb_v32_b1','tb_v32_b2','tb_v38_a','tb_v38_b1','tb_v38_b2','tb_v38r_a','tb_v38r_b1','tb_v38r_b2') or inet_server_addr() is distinct from '127.0.0.1'::inet
        or inet_server_port() not in (56431,56432) then raise exception 'Wrong fixture'; end if;
    expected := case when exists(select from purchase.receipt where number=5) then 7 else 4 end;
    select count(*) into n from public.tblchungtu_hdr where mst='9900000001';
    if n<>expected then raise exception 'Expected % headers, found %',expected,n; end if;
    if exists(select from public.tblchungtu_hdr where mst='9900000001' group by kyhieu_ct having count(*)<>1)
        then raise exception 'Duplicate document code'; end if;
    if exists(
        with links as (
            select header_id from purchase.receipt where mst='9900000001' and status='POSTED'
            union all select header_id from purchase.payment
            union all select header_id from portal_v2.voucher_review where mst='9900000001' and state='posted'
        )
        select from links full join public.tblchungtu_hdr h on h.id=links.header_id and h.mst='9900000001'
        group by h.id having count(*)<>1 or count(links.header_id)<>1 or count(h.id)<>1
    ) then raise exception 'Header link missing or repeated'; end if;
    if exists(
        select from public.tblchungtu_hdr h
        left join lateral (select sum(so_tien) as amount from public.tblchungtu_dtl_hachtoan
            where mst=h.mst and hdr_id=h.id) d on true
        left join lateral (select sum(so_tien_no) as dr,sum(so_tien_co) as cr from public.tblgiaodich_taikhoan
            where mst=h.mst and hdr_id=h.id) g on true
        where h.mst='9900000001' and (d.amount is null or d.amount is distinct from g.dr or g.dr is distinct from g.cr)
    ) then raise exception 'Missing or unbalanced journal entries'; end if;
    if not exists(select from portal_v2.voucher_review where id='da1afefd-dcaa-474d-850d-bbfa1889f041'
        and version=5 and state='posted' and jsonb_array_length(history)=5)
        then raise exception 'Review history incomplete'; end if;
    if exists(select from purchase.receipt r where r.status='POSTED' and
        (select count(*) from jsonb_array_elements(r.history) e where e->>'action'='POST')<>1)
        then raise exception 'Repeated or missing posting'; end if;
    if exists(select from purchase.payment p left join public.tblchungtu_dtl_hachtoan d
        on d.mst='9900000001' and d.hdr_id=p.header_id group by p.id,p.amount
        having sum(d.so_tien) is distinct from p.amount)
        then raise exception 'Payment mismatch'; end if;
end $$;
select current_database(), count(*) as headers, count(distinct kyhieu_ct) as distinct_codes
from public.tblchungtu_hdr where mst='9900000001';
rollback;
