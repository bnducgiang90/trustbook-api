begin;

create or replace procedure commerce.staff_identity_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select s.user_id,s.name,to_jsonb(s.roles) as roles,
        (select email from public.k_users where u_id=s.user_id limit 1) as email
        from commerce.staff s where user_id=p->>'uid';
end $$;

create or replace procedure commerce.staff_verified_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select exists(select from commerce.staff_pass where digest=p->>'digest'
        and user_id=p->>'uid' and expires>now()) as valid;
end $$;

create or replace procedure commerce.staff_log_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.ops_log(actor,action,ref,detail)
        values(p->>'uid',p->>'action',p->>'ref',coalesce(p->'detail','{}'::jsonb));
    open p_result for select true as logged;
end $$;

create or replace procedure commerce.staff_list_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select s.user_id,s.name,to_jsonb(s.roles) as roles,s.created_at,s.updated_at,u.email,u.username,
                   coalesce(nullif(a.fullname,''),a.email,s.added_by) as added_by
            from commerce.staff s left join public.k_users u on u.u_id=s.user_id left join public.k_users a on a.u_id=s.added_by
            order by s.name;
end $$;

create or replace procedure commerce.staff_people_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select u_id,coalesce(nullif(fullname,''),email,username) as name,email from public.k_users where lower(email)=p->>'email';
end $$;

create or replace procedure commerce.staff_prior_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    perform pg_advisory_xact_lock(hashtext('commerce.staff.roles'));
    open p_result for select to_jsonb(s.roles) as roles,u.email from commerce.staff s
        left join public.k_users u on u.u_id=s.user_id where s.user_id=p->>'target' for update of s;
end $$;

create or replace procedure commerce.staff_others_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select count(*) as total from commerce.staff
        where 'admin'=any(roles) and user_id<>p->>'uid';
end $$;

create or replace procedure commerce.staff_save_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.staff(user_id,name,roles,added_by)
        values(p->>'target',p->>'name',array(select jsonb_array_elements_text(p->'roles')),p->>'uid')
        on conflict(user_id) do update set roles=excluded.roles,updated_at=now();
    open p_result for select p->>'target' as "userId",p->'roles' as roles;
end $$;

create or replace procedure commerce.staff_remove_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    delete from commerce.staff where user_id=p->>'target';
    delete from commerce.staff_pass where user_id=p->>'target';
    delete from commerce.operator where user_id=p->>'target';
    open p_result for select true as removed;
end $$;

create or replace procedure commerce.staff_actor_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select coalesce(nullif(fullname,''),email,username) as name
        from public.k_users where u_id=p->>'uid';
end $$;

create or replace procedure commerce.staff_customers_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select distinct w.id,w.name,w.plan,w.begins,w.ends,w.unit_limit,w.seat_limit,
                   (select coalesce(nullif(u.fullname,''),u.email) from commerce.membership m join public.k_users u on u.u_id=m.user_id
                     where m.workspace=w.id and m.role='owner' limit 1) as owner,
                   (select u.email from commerce.membership m join public.k_users u on u.u_id=m.user_id
                     where m.workspace=w.id and m.role='owner' limit 1) as owner_email
            from commerce.workspace w
            where exists(select from commerce.membership m join public.k_users u on u.u_id=m.user_id where m.workspace=w.id and lower(u.email) like (p->>'pattern'))
               or exists(select from commerce.orders o where o.workspace=w.id and (lower(o.transfer_code) like (p->>'pattern') or o.buyer_tax like (p->>'pattern') or lower(o.email) like (p->>'pattern')))
               or exists(select from commerce.unit n where n.workspace=w.id and n.mst like (p->>'pattern'))
               or exists(select from commerce.unit_request r where r.workspace=w.id and r.mst like (p->>'pattern'))
               or lower(w.name) like (p->>'pattern')
            order by w.name limit 30;
end $$;

create or replace procedure commerce.staff_orders_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select transfer_code,plan,months,total,allocated,state,accepted_at,paid_at from commerce.orders
                where workspace=(p->>'id')::uuid order by accepted_at desc limit 10;
end $$;

create or replace procedure commerce.staff_units_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select mst,name,mode,opened,read_only from commerce.unit
        where workspace=(p->>'id')::uuid order by mst;
end $$;

create or replace procedure commerce.staff_requests_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select mst,name,status,created_at,reviewed_at from commerce.unit_request where workspace=(p->>'id')::uuid order by created_at desc limit 10;
end $$;

create or replace procedure commerce.staff_issue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into portal_v2.action_code(user_id,purpose,digest,payload,attempts,sent_at,expires)
        values(p->>'uid','staff',p->>'digest','{}'::jsonb,0,now(),now()+interval '10 minutes')
        on conflict(user_id,purpose) do update set digest=excluded.digest,attempts=0,sent_at=now(),expires=excluded.expires;
    open p_result for select true as issued;
end $$;

create or replace procedure commerce.staff_attempt_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update portal_v2.action_code set attempts=attempts+1 where user_id=p->>'uid'
        and purpose='staff' and expires>now();
    open p_result for select digest,attempts from portal_v2.action_code
        where user_id=p->>'uid' and purpose='staff' and expires>now();
end $$;

create or replace procedure commerce.staff_clear_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    delete from portal_v2.action_code where user_id=p->>'uid' and purpose='staff';
    open p_result for select true as cleared;
end $$;

create or replace procedure commerce.staff_enter_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    delete from commerce.staff_pass where user_id=p->>'uid' and expires<=now();
    insert into commerce.staff_pass(digest,user_id,expires)
        values(p->>'digest',p->>'uid',now()+((p->>'hours')::integer * interval '1 hour'));
    insert into commerce.ops_log(actor,action,ref,detail) values(p->>'uid','staff.enter',p->>'uid','{}'::jsonb);
    open p_result for select true as verified;
end $$;

revoke execute on procedure commerce.staff_identity_v1(text,refcursor),
    commerce.staff_verified_v1(text,refcursor),
    commerce.staff_log_v1(text,refcursor),
    commerce.staff_list_v1(text,refcursor),
    commerce.staff_people_v1(text,refcursor),
    commerce.staff_prior_v1(text,refcursor),
    commerce.staff_others_v1(text,refcursor),
    commerce.staff_save_v1(text,refcursor),
    commerce.staff_remove_v1(text,refcursor),
    commerce.staff_actor_v1(text,refcursor),
    commerce.staff_customers_v1(text,refcursor),
    commerce.staff_orders_v1(text,refcursor),
    commerce.staff_units_v1(text,refcursor),
    commerce.staff_requests_v1(text,refcursor),
    commerce.staff_issue_v1(text,refcursor),
    commerce.staff_attempt_v1(text,refcursor),
    commerce.staff_clear_v1(text,refcursor),
    commerce.staff_enter_v1(text,refcursor) from public;
commit;
