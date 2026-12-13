-- Only use on the disposable fixture. DDL and test records are rolled back together.
\set ON_ERROR_STOP on
begin;
do $$
begin
    if current_database() <> 'tb_fresh' or inet_server_addr() is distinct from '127.0.0.1'::inet
       or inet_server_port() <> 56432 or exists(select from public.k_orgs where tax_code='9900007999')
       or not exists(select from portal_v2.unit_access where mst='9900000001' and user_id='pilot-2'
                     and role='manager' and may_create_unit)
    then raise exception 'Expected isolated fixture'; end if;
end $$;

create function pg_temp.reject_test_write() returns trigger language plpgsql as $$
begin
    raise exception 'failure injected at %',tg_table_name using errcode='Z9001';
end $$;
create trigger fail_test_seed before insert on public.tbldmtaikhoan for each row
    when (new.mst='9900007999') execute function pg_temp.reject_test_write();
create trigger fail_test_audit before insert on portal_v2.access_log for each row
    when (new.mst='9900007001') execute function pg_temp.reject_test_write();

set local role tb_app;
do $$
declare c refcursor;
begin
    begin
        call portal_v2.unit_create_v1('{"uid":"pilot-2","mst":"9900000001","newMst":"9900007999",
             "year":2026,"name":"Rollback","email":"rollback@example.invalid"}',c);
        raise exception 'Seed failure was not reached';
    exception when sqlstate 'Z9001' then
        if sqlerrm <> 'failure injected at tbldmtaikhoan' then raise; end if;
    end;
    if exists(select from public.k_orgs where tax_code='9900007999')
        or exists(select from portal_v2.unit_access where mst='9900007999')
        or exists(select from portal_v2.unit_profile where mst='9900007999')
        or exists(select from public.tbldmnamtaichinh where mst='9900007999')
    then raise exception 'Partial unit creation'; end if;

    begin
        call portal_v2.unit_role_v1('{"uid":"pilot-2","mst":"9900007001","username":"nguoilap","role":"accountant"}',c);
        raise exception 'Audit failure was not reached';
    exception when sqlstate 'Z9001' then
        if sqlerrm <> 'failure injected at access_log' then raise; end if;
    end;
    if exists(select from portal_v2.unit_access where mst='9900007001' and user_id='pilot-1')
    then raise exception 'Role survived failure to audit'; end if;
end $$;
rollback;
