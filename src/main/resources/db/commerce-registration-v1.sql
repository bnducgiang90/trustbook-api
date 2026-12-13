begin;

create or replace procedure commerce.registration_known_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.identity where email=(p->>'email');
end $$;

create or replace procedure commerce.registration_issue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.email_challenge(email,digest,purpose,attempts,expires) values((p->>'email'),(p->>'digest'),(p->>'purpose'),0,now()+interval '10 minutes')
                on conflict(email) do update set digest=excluded.digest,purpose=excluded.purpose,attempts=0,sent_at=now(),expires=excluded.expires
                where commerce.email_challenge.sent_at<now()-interval '1 minute';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.registration_legacy_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select u.u_id from public.k_users u where lower(u.email)=(p->>'email')
            and not exists(select from commerce.identity i where i.email=(p->>'email'));
end $$;

create or replace procedure commerce.registration_reset_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.email_challenge where email=(p->>'email') and purpose='reset';
end $$;

create or replace procedure commerce.registration_attempt_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare challenge commerce.email_challenge%rowtype;
    begin
        update commerce.email_challenge set attempts=attempts+1 where email=p->>'email' and expires>now()
            returning * into challenge;
        open p_result for select challenge.digest,challenge.attempts where challenge.email is not null;
    end;
end $$;

create or replace procedure commerce.registration_consume_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    delete from commerce.email_challenge where email=(p->>'email');
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.registration_legacychange_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update public.k_users set hash_password=(p->>'hash'),updated_at=now() where u_id=(p->>'uid');
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.registration_lock_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select user_id from commerce.identity where email=(p->>'email') for update;
end $$;

create or replace procedure commerce.registration_change_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update public.k_users set hash_password=(p->>'hash') where u_id=(p->>'uid');
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.registration_used_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from public.k_users where lower(email)=(p->>'email') or lower(username)=(p->>'email');
end $$;

create or replace procedure commerce.registration_reserve_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into portal_v2.provisioned_login(username) values((p->>'email')) on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.registration_create_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare org public.k_orgs%rowtype;
            account public.k_users%rowtype;
    begin
        insert into public.k_orgs(tax_code,k_name,email) values(p->>'holding',p->>'name',p->>'email') returning * into org;
        insert into public.k_users(username,email,hash_password,password,fullname,org_id,org_u_id)
            values(p->>'email',p->>'email',p->>'hash','',p->>'name',org.id,org.u_id) returning * into account;
        insert into commerce.identity(email,user_id,phone,terms_version,terms_at,terms_ip)
            values(p->>'email',account.u_id,p->>'phone',p->>'terms',now(),p->>'ip');
        open p_result for select account.u_id as uid;
    end;
end $$;

create or replace procedure commerce.registration_marketing_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.identity set marketing=true,marketing_at=coalesce(marketing_at,now()) where email=(p->>'email');
    open p_result for select found as changed;
end $$;

revoke execute on procedure commerce.registration_known_v1(text,refcursor),
    commerce.registration_issue_v1(text,refcursor),
    commerce.registration_legacy_v1(text,refcursor),
    commerce.registration_reset_v1(text,refcursor),
    commerce.registration_attempt_v1(text,refcursor),
    commerce.registration_consume_v1(text,refcursor),
    commerce.registration_legacychange_v1(text,refcursor),
    commerce.registration_lock_v1(text,refcursor),
    commerce.registration_change_v1(text,refcursor),
    commerce.registration_used_v1(text,refcursor),
    commerce.registration_reserve_v1(text,refcursor),
    commerce.registration_create_v1(text,refcursor),
    commerce.registration_marketing_v1(text,refcursor) from public;
commit;
