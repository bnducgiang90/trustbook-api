-- C151, C152, C158, C159. Issuance and verification never return a code to the browser.
begin;

create or replace procedure portal_v2.membership_scope_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    target_id text;
    target_role text;
begin
    select u_id into target_id from public.k_users where username=p->>'username' limit 1;
    select role into target_role from portal_v2.unit_access where mst=book and user_id=target_id;
    if target_role is null and exists(select from public.k_users u join public.k_orgs k on k.u_id=u.org_u_id
        where u.u_id=target_id and k.tax_code=book) then target_role := 'accountant'; end if;
    open p_result for select target_id as target,target_role,
        exists(select from portal_v2.unit_access where mst=book and user_id=who and role='manager') as manager,
        exists(select from public.k_users u join public.k_orgs k on k.u_id=u.org_u_id where u.u_id=who and k.tax_code=book) as home,
        exists(select from commerce.unit c join commerce.membership m on m.workspace=c.workspace and m.role='owner'
            where c.mst=book and m.user_id=who) as owner,
        (select email from public.k_users where u_id=who limit 1) as email;
end $$;

create or replace procedure portal_v2.membership_history_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    
begin
    open p_result for
    select l.at,l.action,l.old_role,l.new_role,
        coalesce(nullif(a.fullname,''),a.email,a.username,l.actor) as actor,
        coalesce(nullif(t.fullname,''),t.email,t.username,l.target) as target
    from portal_v2.access_log l left join public.k_users a on a.u_id=l.actor left join public.k_users t on t.u_id=l.target
    where l.mst=book order by l.at desc,l.id desc limit 200;
end $$;

create or replace procedure portal_v2.membership_issue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    recipient_email text := lower(btrim(p->>'email'));
    person text;
    unit_name text;
begin
    perform pg_advisory_xact_lock(hashtext('transfer-code:'||who));
    if (select count(*) from commerce.rate_event where kind='transfer-code' and key=who and at>now()-interval '1 hour')>=5 then
        open p_result for select 'limit' as error;
        return;
    end if;
    insert into commerce.rate_event(kind,key) values('transfer-code',who);
    select k_name into unit_name from public.k_orgs where tax_code=book limit 1;
    select coalesce(nullif(fullname,''),email,username) into strict person from public.k_users where u_id=p->>'target';
    insert into portal_v2.action_code(user_id,purpose,digest,payload,attempts,sent_at,expires)
    values(who,'transfer',p->>'digest',jsonb_build_object('mst',book,'target',p->>'target'),0,now(),now()+interval '10 minutes')
    on conflict(user_id,purpose) do update set digest=excluded.digest,payload=excluded.payload,attempts=0,
        sent_at=now(),expires=excluded.expires;
    insert into commerce.mail_outbox(event_key,template,recipient,data,priority)
    select 'E22:'||who||':'||gen_random_uuid(),'E22',recipient_email,
        jsonb_build_object('code',p->>'code','action','chuyển quyền quản trị đơn vị '||coalesce(unit_name,book)||' cho '||person),1
    where not exists(select from commerce.mail_bounce where email=recipient_email)
    on conflict(event_key) do nothing;
    open p_result for select true as sent;
end $$;

create or replace procedure portal_v2.membership_attempt_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    attempt record;
begin
    update portal_v2.action_code set attempts=attempts+1 where user_id=who and purpose='transfer' and expires>now()
    returning digest,attempts,payload->>'mst' as mst,payload->>'target' as target into attempt;
    if not found or attempt.attempts>5 then
        delete from portal_v2.action_code where user_id=who and purpose='transfer';
        open p_result for select 'expired' as error;
    elsif book is distinct from attempt.mst or p->>'target' is distinct from attempt.target then
        open p_result for select 'expired' as error;
    else
        open p_result for select attempt.digest as digest;
    end if;
end $$;

create or replace procedure portal_v2.membership_leave_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    mine text;
begin
    perform 1 from portal_v2.unit_access where mst=book order by user_id for update;
    select role into mine from portal_v2.unit_access where mst=book and user_id=who;
    if not found then open p_result for select 'absent' as error; return; end if;
    if mine='manager' and (select count(*) from portal_v2.unit_access where mst=book and role='manager')<=1 then
        open p_result for select 'last' as error; return;
    end if;
    delete from portal_v2.unit_access where mst=book and user_id=who;
        delete from purchase.member where mst=book and uid=who;
        delete from portal_v2.voucher_signer where mst=book and uid=who;
    insert into portal_v2.access_log(mst,actor,target,action,old_role,new_role) values(book,who,who,'leave',mine,null);
    open p_result for select true as left;
end $$;

create or replace procedure portal_v2.membership_transfer_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    dest text := p->>'target';
    departing boolean := (p->>'leave')::boolean;
    email_to text;
    by_name text;
begin
    perform 1 from portal_v2.unit_access where mst=book order by user_id for update;
    if not exists(select from portal_v2.unit_access where mst=book and user_id=who and role='manager') then
        open p_result for select 'manager' as error; return;
    end if;
    delete from portal_v2.action_code where user_id=who and purpose='transfer' and digest=p->>'digest'
        and payload->>'mst'=book and payload->>'target'=dest;
    if not found then open p_result for select 'expired' as error; return; end if;
    insert into portal_v2.unit_access(mst,user_id,role) values(book,dest,'manager')
    on conflict(mst,user_id) do update set role='manager';
    insert into portal_v2.access_log(mst,actor,target,action,old_role,new_role)
    values(book,who,dest,'transfer','accountant','manager');
    select lower(btrim(email)) into email_to from public.k_users where u_id=dest;
    select coalesce(nullif(fullname,''),email,username) into by_name from public.k_users where u_id=who;
    if coalesce(email_to,'')<>'' then
        insert into commerce.mail_outbox(event_key,template,recipient,data,priority)
        select 'E21:'||book||':'||dest||':'||gen_random_uuid(),'E21',email_to,
            jsonb_build_object('mst',book,'actor',coalesce(by_name,'Quản trị đơn vị'),
                'at',to_char(clock_timestamp() at time zone 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                'change',p->>'change','hasAccess',true),3
        where not exists(select from commerce.mail_bounce where email=email_to)
        on conflict(event_key) do nothing;
    end if;
    if departing then
        delete from portal_v2.unit_access where mst=book and user_id=who;
        delete from purchase.member where mst=book and uid=who;
        delete from portal_v2.voucher_signer where mst=book and uid=who;
    else
        update portal_v2.unit_access set role='accountant' where mst=book and user_id=who;
    end if;
    insert into portal_v2.access_log(mst,actor,target,action,old_role,new_role)
    values(book,who,who,case when departing then 'leave' else 'change' end,'manager',
        case when not departing then 'accountant' end);
    open p_result for select true as transferred,departing as left;
end $$;

revoke execute on procedure portal_v2.membership_scope_v1(text,refcursor),
    portal_v2.membership_history_v1(text,refcursor),
    portal_v2.membership_issue_v1(text,refcursor),
    portal_v2.membership_attempt_v1(text,refcursor),
    portal_v2.membership_leave_v1(text,refcursor),
    portal_v2.membership_transfer_v1(text,refcursor) from public;
commit;
