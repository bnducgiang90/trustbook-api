-- Only for disposable clones, after the ordinary A/B1/B2/B3 reconciliation.
begin;
do $$
begin
    if current_database() not in ('tb_v38_a','tb_v38_b1','tb_v38_b2','tb_v38r_a','tb_v38r_b1','tb_v38r_b2')
       or inet_server_addr() is distinct from '127.0.0.1'::inet
       or inet_server_port() <> (case when current_database() in ('tb_v38_a','tb_v38r_a') then 56431 else 56432 end)
       or not exists(select from public.k_users where u_id='pilot-2')
       then raise exception 'Expected the local compatibility fixture'; end if;
end $$;
insert into public.tbldmnhacungcap(id,mst,mst_kh_ncc,ten_congty,du_no,du_co,nha_cungcap,khach_hang,trang_thai)
select 'LABNCC'||i,'9900000001','99000000'||lpad(i::text,2,'0'),'Nhà cung cấp thử '||i,0,0,true,false,1 from generate_series(1,15) i
where not exists(select from public.tbldmnhacungcap where mst='9900000001' and mst_kh_ncc='99000000'||lpad(i::text,2,'0'));
insert into public.k_orgs(tax_code,k_name,email,address)
select '9900001011','Lab archived','archive@example.test','Lab'
where not exists(select from public.k_orgs where tax_code='9900001011');
insert into public.tbldmnamtaichinh(mst,namtc,ten_namtc,trang_thai)
select '9900001011',2026,'Lab 2026',1 where not exists(select from public.tbldmnamtaichinh where mst='9900001011');
insert into portal_v2.unit_access values ('9900001011','pilot-2','manager',false) on conflict do nothing;
insert into commerce.workspace(id,name,plan,begins,ends,anchor,unit_limit,seat_limit)
values ('ce04ea46-e715-4907-819a-453dd39aab78','Lab archive','Basic',now()-interval '2 years',now()-interval '1 year',1,1,2)
on conflict do nothing;
insert into commerce.unit(mst,workspace,opened,mode,name)
values ('9900001011','ce04ea46-e715-4907-819a-453dd39aab78','2026-01-01','sme','Lab archive') on conflict do nothing;
commit;
