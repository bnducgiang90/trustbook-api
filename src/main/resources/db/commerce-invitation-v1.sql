begin;

create or replace procedure commerce.invitation_owner_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select w.seat_limit from commerce.workspace w join commerce.membership m on m.workspace=w.id
            where w.id=(p->>'wid')::uuid and m.user_id=(p->>'uid') and m.role='owner' and w.ends>now() for update of w;
end $$;

create or replace procedure commerce.invitation_manager_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.unit u join portal_v2.unit_access a on a.mst=u.mst
                where u.mst=(p->>'mst') and u.workspace=(p->>'wid')::uuid and a.user_id=(p->>'uid') and a.role='manager';
end $$;

create or replace procedure commerce.invitation_member_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.membership m join public.k_users u on m.user_id=u.u_id
            where m.workspace=(p->>'wid')::uuid and lower(u.email)=(p->>'email');
end $$;

create or replace procedure commerce.invitation_prior_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select id,role,mst from commerce.invitation
    where workspace=(p->>'wid')::uuid and email=p->>'email' and accepted_at is null and expires>now();
end $$;

create or replace procedure commerce.invitation_usage_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select (select count(*) from commerce.membership where workspace=(p->>'wid')::uuid)
                 + (select count(*) from commerce.invitation where workspace=(p->>'wid')::uuid and accepted_at is null and expires>now()) as seats;
end $$;

create or replace procedure commerce.invitation_create_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.invitation(id,workspace,email,role,mst,issuer)
    values((p->>'id')::uuid,(p->>'wid')::uuid,p->>'email',p->>'role',p->>'mst',p->>'uid');
    open p_result for select p->>'id' as id;
end $$;

create or replace procedure commerce.invitation_lock_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select i.* from commerce.invitation i join commerce.workspace w on w.id=i.workspace
            join public.k_users u on lower(u.email)=i.email and u.u_id=(p->>'uid')
            join commerce.membership m on m.workspace=w.id and m.user_id=i.issuer and m.role='owner'
            where i.id=(p->>'id')::uuid and w.ends>now() and (i.expires>now() or i.accepted_by=(p->>'uid')) for update of w,i;
end $$;

create or replace procedure commerce.invitation_accept_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    if p->>'mst' is not null then
        perform 1 from portal_v2.unit_access where mst=p->>'mst' and user_id=p->>'issuer' and role='manager' for share;
        if not found then
            open p_result for select false where false;
            return;
        end if;
        insert into portal_v2.unit_access(mst,user_id,role) values(p->>'mst',p->>'uid','accountant') on conflict do nothing;
    end if;
    insert into commerce.membership(workspace,user_id,role) values((p->>'workspace')::uuid,p->>'uid',p->>'role') on conflict do nothing;
    update commerce.invitation set accepted_at=now(),accepted_by=p->>'uid' where id=(p->>'id')::uuid;
    open p_result for select p->>'workspace' as workspace;
end $$;

revoke execute on procedure commerce.invitation_owner_v1(text,refcursor),
    commerce.invitation_manager_v1(text,refcursor),
    commerce.invitation_member_v1(text,refcursor),
    commerce.invitation_prior_v1(text,refcursor),
    commerce.invitation_usage_v1(text,refcursor),
    commerce.invitation_create_v1(text,refcursor),
    commerce.invitation_lock_v1(text,refcursor),
    commerce.invitation_accept_v1(text,refcursor) from public;
commit;
