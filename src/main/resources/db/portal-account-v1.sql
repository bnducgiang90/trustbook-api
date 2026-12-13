-- Profile and session state. All account identities come from the authenticated context.
begin;

create or replace procedure portal_v2.account_profile_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    who text := p->>'uid';
begin
    open p_result for
    select u.u_id as uid,u.username,u.email,coalesce(u.fullname,'') as "fullName",
        coalesce(u.phone,'') as phone,coalesce(u.address,'') as address,coalesce(f.title,'') as title,
        floor(extract(epoch from a.updated_at)*1000)::bigint::text as avatar,
        i.email is not null as buyer,coalesce(i.marketing,false) as marketing
    from public.k_users u left join portal_v2.user_profile f on f.user_id=u.u_id
    left join portal_v2.user_avatar a on a.user_id=u.u_id left join commerce.identity i on i.user_id=u.u_id
    where u.u_id=who;
end $$;

create or replace procedure portal_v2.account_update_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    who text := p->>'uid';
begin
    update public.k_users set fullname=p->>'fullName',phone=p->>'phone',address=nullif(p->>'address',''),
        updated_at=now(),updated_by=username where u_id=who;
    insert into portal_v2.user_profile(user_id,title,updated_at) values(who,nullif(p->>'title',''),now())
    on conflict(user_id) do update set title=excluded.title,updated_at=now();
    if p->>'marketing' is not null then
        update commerce.identity set marketing=(p->>'marketing')::boolean,
            marketing_at=case when (p->>'marketing')::boolean then now() else marketing_at end
        where user_id=who and marketing is distinct from (p->>'marketing')::boolean;
    end if;
    call portal_v2.account_profile_v1(p_params,p_result);
end $$;

create or replace procedure portal_v2.account_picture_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    who text := p->>'uid';
begin
    open p_result for select content from portal_v2.user_avatar where user_id=who;
end $$;

create or replace procedure portal_v2.account_avatar_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    who text := p->>'uid';
begin
    if p->>'content' is null then
        delete from portal_v2.user_avatar where user_id=who;
    else
        insert into portal_v2.user_avatar(user_id,content,content_type,updated_at)
        values(who,decode(p->>'content','base64'),'image/png',now())
        on conflict(user_id) do update set content=excluded.content,content_type=excluded.content_type,updated_at=now();
    end if;
    call portal_v2.account_profile_v1(p_params,p_result);
end $$;

create or replace procedure portal_v2.account_revoked_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    who text := p->>'uid';
begin
    open p_result for select exists(select from portal_v2.user_session
        where user_id=who and valid_after>(p->>'issuedAt')::timestamptz) as revoked;
end $$;

create or replace procedure portal_v2.account_end_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    who text := p->>'uid';
begin
    insert into portal_v2.user_session(user_id,valid_after) values(who,(p->>'at')::timestamptz)
    on conflict(user_id) do update set valid_after=excluded.valid_after;
    open p_result for select true as ended;
end $$;

create or replace procedure portal_v2.account_attempt_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    who text := p->>'uid';
begin
    perform pg_advisory_xact_lock(hashtext('password-change:'||who));
    if (select count(*) from commerce.rate_event where kind='password-change' and key=who and at>now()-interval '1 hour')>=10 then
        open p_result for select 'limit' as error;
        return;
    end if;
    insert into commerce.rate_event(kind,key) values('password-change',who);
    open p_result for select username,email,hash_password from public.k_users where u_id=who;
end $$;

create or replace procedure portal_v2.account_change_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    who text := p->>'uid';
begin
    update public.k_users set hash_password=p->>'hash',updated_at=now(),updated_by=username where u_id=who;
    insert into portal_v2.user_session(user_id,valid_after) values(who,(p->>'at')::timestamptz)
    on conflict(user_id) do update set valid_after=excluded.valid_after;
    insert into commerce.mail_outbox(event_key,template,recipient,data,priority)
    select 'E04:'||who||':'||gen_random_uuid(),'E04',lower(btrim(u.email)),jsonb_build_object('at',p->>'changedAt'),2
    from public.k_users u where u.u_id=who and coalesce(btrim(u.email),'')<>''
        and not exists(select from commerce.mail_bounce b where b.email=lower(btrim(u.email)))
    on conflict(event_key) do nothing;
    open p_result for select true as changed;
end $$;

revoke execute on procedure portal_v2.account_profile_v1(text,refcursor),
    portal_v2.account_update_v1(text,refcursor),
    portal_v2.account_picture_v1(text,refcursor),
    portal_v2.account_avatar_v1(text,refcursor),
    portal_v2.account_revoked_v1(text,refcursor),
    portal_v2.account_end_v1(text,refcursor),
    portal_v2.account_attempt_v1(text,refcursor),
    portal_v2.account_change_v1(text,refcursor) from public;
commit;
