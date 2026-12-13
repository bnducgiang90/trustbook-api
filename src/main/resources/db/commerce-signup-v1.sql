begin;

create or replace procedure commerce.signup_gateway_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select o.id,o.total-o.allocated as amount,o.transfer_code as reference,o.expires from commerce.orders o
    join commerce.membership m on m.workspace=o.workspace where o.id=(p->>'id')::uuid and o.workspace=(p->>'wid')::uuid
    and m.user_id=p->>'uid' and m.role in ('owner','billing') and o.state='pending' and o.expires>now();
end $$;

create or replace procedure commerce.signup_offer_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select terms_version from commerce.offer where plan=p->>'plan' and enabled limit 1;
end $$;

create or replace procedure commerce.signup_email_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select email from public.k_users where u_id=p->>'uid';
end $$;

create or replace procedure commerce.signup_lock_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    perform pg_advisory_xact_lock(hashtext('signup:'||(p->>'uid')));
    open p_result for select workspace from commerce.orders where id=(p->>'requestId')::uuid and created_by=p->>'uid';
end $$;

create or replace procedure commerce.signup_checks_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select
        exists(select from public.k_orgs where replace(tax_code,'-','')=replace(p->>'mst','-','')) as registered,
        exists(select from commerce.trial where replace(mst,'-','')=replace(p->>'mst','-','')) as tried,
        exists(select from commerce.trial where lower(email)=p->>'email') as used;
end $$;

create or replace procedure commerce.signup_spaces_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select w.id,w.plan from commerce.workspace w join commerce.membership m on m.workspace=w.id
                    where m.user_id=(p->>'uid') and m.role='owner' order by (w.plan is null) desc,w.id limit 1;
end $$;

create or replace procedure commerce.signup_pending_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.orders o join commerce.membership m on m.workspace=o.workspace and m.user_id=(p->>'uid') and m.role='owner'
                where o.state in ('pending','confirming');
end $$;

create or replace procedure commerce.signup_trial_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.workspace set plan=p->>'plan',begins=now(),ends=now()+interval '14 days',
        anchor=extract(day from now() at time zone 'Asia/Ho_Chi_Minh')::int,unit_limit=1,seat_limit=2 where id=(p->>'wid')::uuid;
    insert into commerce.trial(workspace,user_id,mst,email,plan,terms_version,ends)
        values((p->>'wid')::uuid,p->>'uid',p->>'mst',p->>'email',p->>'plan',p->>'termsVersion',now()+interval '14 days');
    open p_result for select 14 as days;
end $$;

create or replace procedure commerce.signup_savepaid_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare saved uuid;
    begin
        insert into commerce.unit_request(id,workspace,applicant,mst,name,mode,opened,email,address,status,order_id,lookup,open_now,open_note,verify_note,history)
                values((p->>'request')::uuid,(p->>'wid')::uuid,(p->>'uid'),(p->>'mst'),(p->>'name'),(p->>'mode'),(p->>'opened')::date,(p->>'email'),(p->>'address'),'awaiting_payment',(p->>'order')::uuid,(p->>'lookup')::jsonb,(p->>'open')::boolean,(p->>'blockers'),nullif((p->>'later'),''),jsonb_build_array(jsonb_build_object('at',now(),'actor',(p->>'uid')::text,'state','awaiting_payment','note','')))
                on conflict(workspace,mst) do update set name=excluded.name,mode=excluded.mode,opened=excluded.opened,email=excluded.email,
                  address=excluded.address,status='awaiting_payment',order_id=excluded.order_id,lookup=excluded.lookup,open_now=excluded.open_now,
                  open_note=excluded.open_note,verify_note=excluded.verify_note,verified_at=null,verified_by=null,applicant=excluded.applicant,evidence=null,reviewed_at=null,assignee=null,info_request=null,
                  info_reply=null,decline_code=null,history=commerce.unit_request.history||excluded.history
                  where commerce.unit_request.status in ('awaiting_payment','declined') or commerce.unit_request.order_id=excluded.order_id
                returning id into saved;
        open p_result for select saved as id where saved is not null;
    end;
end $$;

create or replace procedure commerce.signup_savetrial_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare saved uuid;
    begin
        insert into commerce.unit_request(id,workspace,applicant,mst,name,mode,opened,email,address,status,lookup,open_now,open_note,verify_note,history)
                values((p->>'request')::uuid,(p->>'wid')::uuid,(p->>'uid'),(p->>'mst'),(p->>'name'),(p->>'mode'),(p->>'opened')::date,(p->>'email'),(p->>'address'),'awaiting_payment',(p->>'lookup')::jsonb,(p->>'open')::boolean,(p->>'blockers'),nullif((p->>'later'),''),jsonb_build_array(jsonb_build_object('at',now(),'actor',(p->>'uid')::text,'state','trial','note','')))
                on conflict(workspace,mst) do update set status='awaiting_payment',lookup=excluded.lookup,open_now=excluded.open_now,open_note=excluded.open_note,
                  verify_note=excluded.verify_note,verified_at=null,verified_by=null
                  where commerce.unit_request.status in ('awaiting_payment','declined')
                returning id into saved;
        open p_result for select saved as id where saved is not null;
    end;
end $$;

create or replace procedure commerce.signup_notice_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.notice(workspace,event_key,title)
        values((p->>'wid')::uuid,'trial-'||(p->>'wid'),'Bắt đầu dùng thử 14 ngày, gói '||(p->>'plan')) on conflict do nothing;
    open p_result for select true as notified;
end $$;

create or replace procedure commerce.signup_status_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select status from commerce.unit_request where id=(p->>'request')::uuid;
end $$;

revoke execute on procedure commerce.signup_gateway_v1(text,refcursor),
    commerce.signup_offer_v1(text,refcursor),
    commerce.signup_email_v1(text,refcursor),
    commerce.signup_lock_v1(text,refcursor),
    commerce.signup_checks_v1(text,refcursor),
    commerce.signup_spaces_v1(text,refcursor),
    commerce.signup_pending_v1(text,refcursor),
    commerce.signup_trial_v1(text,refcursor),
    commerce.signup_savepaid_v1(text,refcursor),
    commerce.signup_savetrial_v1(text,refcursor),
    commerce.signup_notice_v1(text,refcursor),
    commerce.signup_status_v1(text,refcursor) from public;
commit;
