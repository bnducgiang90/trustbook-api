-- Exercise the published template on an empty unit and roll back all test data.
\set ON_ERROR_STOP on
begin;
do $$ begin
    if current_database() not in ('tb_fresh','tb_real_b2') or inet_server_port() is distinct from 56432
        or inet_server_addr() is distinct from '127.0.0.1'::inet
        or exists(select from public.k_orgs where tax_code='9900007998')
        or exists(select from public.tbldmtaikhoan where mst='9900007998')
    then raise exception 'Expected isolated fixture'; end if;
end $$;
insert into public.k_orgs(tax_code,k_name,email) values('9900007998','Thử danh mục','onboarding@example.invalid');
insert into portal_v2.unit_access(mst,user_id,role) values('9900007998','pilot-2','manager');
set local role tb_app;
do $$
declare
    c refcursor;
    r record;
    params text := '{"mst":"9900007998","uid":"pilot-2","template":"TT99-2026"}';
    expected integer := (select count(*) from public.dm_template_account where template='TT99-2026');
begin
    call portal_v2.onboarding_seed_v1(replace(params,'TT99-2026','absent'),c);
    fetch c into r;
    if r.error is distinct from 'unavailable' or exists(select from portal_v2.unit_profile where mst='9900007998')
        then raise exception 'Missing template must not create a profile'; end if;
    close c;
    call portal_v2.onboarding_seed_v1(params,c);
    fetch c into r;
    if expected=0 or r.added is null or (select count(*) from public.tbldmtaikhoan where mst='9900007998')<>expected
        then raise exception 'Catalog seed incomplete'; end if;
    close c;
    call portal_v2.onboarding_seed_v1(params,c);
    fetch c into r;
    if r.error is distinct from 'exists' then raise exception 'Retry was not refused'; end if;
    close c;
end $$;
rollback;
