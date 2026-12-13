-- Both existing creation endpoints use the same reservation and authorization.
begin;
create or replace procedure portal_v2.user_create_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    with allowed as (
        select k.id,k.u_id from public.k_orgs k
        join portal_v2.unit_access a on a.mst=k.tax_code and a.user_id=p->>'uid' and a.role='manager'
        where k.tax_code=p->>'mst' for share of a
    ), reserved as (
        insert into portal_v2.provisioned_login(username)
        select p->>'username' from allowed where not exists(
            select from public.k_users u where u.username=p->>'username')
        on conflict do nothing returning username
    ), created as (
        insert into public.k_users(username,email,hash_password,password,fullname,org_id,org_u_id)
        select r.username,p->>'email',p->>'hash','',p->>'name',a.id,a.u_id
        from allowed a cross join reserved r returning u_id
    )
    select u_id from created;
end $$;
revoke execute on procedure portal_v2.user_create_v1(text,refcursor) from public;
commit;
