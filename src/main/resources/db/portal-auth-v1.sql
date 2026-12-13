-- Sign-in resolution, fiscal year and failure accounting.
begin;

create or replace procedure portal_v2.auth_identifier_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select coalesce((select username from public.k_users where username=p->>'identifier'),
        (select min(username) from public.k_users where position('@' in (p->>'identifier'))>0
            and lower(email)=lower(p->>'identifier') having count(*)=1)) as username;
end $$;

create or replace procedure portal_v2.auth_latest_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select max(namtc) as year from public.tbldmnamtaichinh where mst=p->>'mst';
end $$;

create or replace procedure portal_v2.auth_failures_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select count(*) filter(where account=p->>'account') as pair,count(*) as address
    from portal_v2.login_failure where ip=p->>'ip' and at>now()-interval '15 minutes';
end $$;

create or replace procedure portal_v2.auth_failed_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into portal_v2.login_failure(account,ip) values(p->>'account',p->>'ip');
    open p_result for select true as recorded;
end $$;

create or replace procedure portal_v2.auth_succeeded_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    delete from portal_v2.login_failure where account=p->>'account' and ip=p->>'ip';
    open p_result for select true as cleared;
end $$;

revoke execute on procedure portal_v2.auth_identifier_v1(text,refcursor),
    portal_v2.auth_latest_v1(text,refcursor),
    portal_v2.auth_failures_v1(text,refcursor),
    portal_v2.auth_failed_v1(text,refcursor),
    portal_v2.auth_succeeded_v1(text,refcursor) from public;
commit;
