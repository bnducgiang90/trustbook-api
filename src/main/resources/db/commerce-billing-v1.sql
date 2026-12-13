begin;

create or replace procedure commerce.billing_member_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select role from commerce.membership where workspace=(p->>'wid')::uuid and user_id=(p->>'uid');
end $$;

create or replace procedure commerce.billing_units_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select u.mst,u.name,u.opened,u.mode,u.structure,u.parent_mst,u.read_only,
                (select count(*) from purchase.receipt d where d.mst=u.mst and d.status='POSTED') as posted
            from commerce.unit u join portal_v2.unit_access a on a.mst=u.mst
            where u.workspace=(p->>'wid')::uuid and a.user_id=(p->>'uid') order by u.name;
end $$;

create or replace procedure commerce.billing_orders_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select o.*,i.state as invoice_state,i.reference as invoice_reference,i.lookup_url,i.issued_at from commerce.orders o
            left join commerce.invoice_request i on i.order_id=o.id where o.workspace=(p->>'wid')::uuid order by o.accepted_at desc;
end $$;

create or replace procedure commerce.billing_payments_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select r.reference,r.source,r.amount,r.allocated,r.memo,r.source_at,r.received_at,r.order_id,r.state,r.reason,o.transfer_code
            from commerce.receipt r join commerce.orders o on o.id=r.order_id where o.workspace=(p->>'wid')::uuid order by r.received_at desc;
end $$;

create or replace procedure commerce.billing_requests_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select r.id,r.mst,r.name,r.address,r.opened,r.mode,r.status,r.info_request,r.info_reply,r.decline_code,r.created_at,r.reviewed_at,
                       o.transfer_code,
                       (select coalesce(json_agg(json_build_object('id',f.id,'name',f.name,'type',f.content_type,'size',f.size) order by f.created_at),'[]')::text
                          from commerce.unit_request_file rf join commerce.payment_file f on f.id=rf.file_id where rf.request_id=r.id) as files
                from commerce.unit_request r left join commerce.orders o on o.id=r.order_id
                where r.workspace=(p->>'wid')::uuid and r.applicant=(p->>'uid') order by r.name;
end $$;

create or replace procedure commerce.billing_amendments_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select a.case_id,a.order_id,a.reference,a.lookup_url,a.issued_at from commerce.invoice_amendment a
                join commerce.orders o on o.id=a.order_id where o.workspace=(p->>'wid')::uuid order by a.issued_at;
end $$;

create or replace procedure commerce.billing_cases_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select id,order_id,description,state,handler,created_at,history::text as timeline from commerce.service_request where workspace=(p->>'wid')::uuid order by created_at desc;
end $$;

create or replace procedure commerce.billing_notices_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select n.title,n.created_at,n.order_id from commerce.notice n join commerce.workspace w on w.id=n.workspace
                where w.id=(p->>'wid')::uuid and (n.expected_end is null or n.expected_end=w.ends) order by n.created_at desc limit 40;
end $$;

create or replace procedure commerce.billing_seen_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select read_until from commerce.notice_read where workspace=(p->>'wid')::uuid and user_id=(p->>'uid');
end $$;

create or replace procedure commerce.billing_claims_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select c.id,c.order_id,c.amount,c.paid_at,c.bank,c.file_id,c.state,c.reject_code,c.reject_message,c.created_at
                from commerce.payment_claim c join commerce.orders o on o.id=c.order_id where o.workspace=(p->>'wid')::uuid order by c.created_at desc;
end $$;

create or replace procedure commerce.billing_mails_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select m.order_id,m.template,m.recipient,m.state,m.sent_at,m.created_at from commerce.mail_outbox m
                where m.workspace=(p->>'wid')::uuid and m.order_id is not null and m.state in ('sent','queued') order by m.id;
end $$;

create or replace procedure commerce.billing_catalog_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select plan,version,monthly,tax_label,tax_bps,units,seats,terms_version,terms,effective_from,effective_to
            from commerce.offer where enabled and effective_from<=now() and (effective_to is null or effective_to>now())
            order by monthly,plan;
end $$;

create or replace procedure commerce.billing_spaces_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select w.*,m.role,
              exists(select from commerce.trial t where t.workspace=w.id and w.ends<=t.ends) as trial
            from commerce.workspace w join commerce.membership m on w.id=m.workspace
            where m.user_id=(p->>'uid') order by w.name,w.id;
end $$;

create or replace procedure commerce.billing_profile_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select buyer_kind,buyer_name,buyer_tax,address,email,phone from commerce.billing_profile where workspace=(p->>'wid')::uuid;
end $$;

create or replace procedure commerce.billing_usage_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select w.unit_limit as "unitLimit",w.seat_limit as "seatLimit",
              (select count(*) from commerce.unit u where u.workspace=w.id) as units,
              (select count(*) from commerce.membership m where m.workspace=w.id)
                + (select count(*) from commerce.invitation i where i.workspace=w.id and i.accepted_at is null and i.expires>now()) as seats
            from commerce.workspace w where w.id=(p->>'wid')::uuid;
end $$;

create or replace procedure commerce.billing_pending_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select o.id,o.workspace,w.name as workspace_name,o.plan,o.months,o.total,o.allocated,o.expires,o.transfer_code,o.state
            from commerce.orders o join commerce.workspace w on w.id=o.workspace
            join commerce.membership m on m.workspace=o.workspace and m.user_id=(p->>'uid') and m.role in ('owner','billing')
            where (o.state='pending' and o.expires>now()) or o.state='confirming' order by o.expires;
end $$;

create or replace procedure commerce.billing_status_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select w.id as workspace,w.plan,w.ends,m.role
            from commerce.unit u join commerce.workspace w on w.id=u.workspace
            join portal_v2.unit_access a on a.mst=u.mst and a.user_id=(p->>'uid')
            left join commerce.membership m on m.workspace=w.id and m.user_id=(p->>'uid')
            where u.mst=(p->>'mst');
end $$;

create or replace procedure commerce.billing_terms_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select terms_version,terms from (
              select terms_version,terms,0 as rank from commerce.offer where terms_version=(p->>'version')
              union all select terms_version,terms,1 from commerce.orders where terms_version=(p->>'version')
            ) t order by rank limit 1;
end $$;

create or replace procedure commerce.billing_quotes_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.quote set state='expired' where workspace=(p->>'wid')::uuid and state='sent' and valid_until<=now();
    open p_result for select id,kind,from_plan,to_plan,months,units,seats,effective_at,lines::text as lines,tax,total,valid_until,state,order_id
            from commerce.quote where workspace=(p->>'wid')::uuid and state in ('sent','accepted','expired') order by created_at desc;
end $$;

create or replace procedure commerce.billing_expire_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    with gone as (update commerce.orders set state='expired' where workspace=(p->>'wid')::uuid and state='pending' and allocated=0 and expires<=now() returning id,workspace)
            insert into commerce.notice(workspace,event_key,title,order_id) select workspace,'expired-'||id,'Đơn đã hết hạn thanh toán',id from gone
            on conflict do nothing;
    open p_result for select true as checked;
end $$;

create or replace procedure commerce.billing_mark_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.notice_read(workspace,user_id,read_until) values((p->>'wid')::uuid,(p->>'uid'),now())
            on conflict(workspace,user_id) do update set read_until=excluded.read_until;
    open p_result for select 0 as unread;
end $$;

create or replace procedure commerce.billing_create_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.workspace(id,name) values((p->>'wid')::uuid,p->>'name');
    insert into commerce.membership(workspace,user_id,role) values((p->>'wid')::uuid,p->>'uid','owner');
    open p_result for select p->>'wid' as id;
end $$;

create or replace procedure commerce.billing_cancel_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.orders set state='cancelled' where workspace=(p->>'wid')::uuid and id=(p->>'id')::uuid
        and state='pending' and allocated=0;
    open p_result for select found as cancelled;
end $$;

revoke execute on procedure commerce.billing_member_v1(text,refcursor),
    commerce.billing_units_v1(text,refcursor),
    commerce.billing_orders_v1(text,refcursor),
    commerce.billing_payments_v1(text,refcursor),
    commerce.billing_requests_v1(text,refcursor),
    commerce.billing_amendments_v1(text,refcursor),
    commerce.billing_cases_v1(text,refcursor),
    commerce.billing_notices_v1(text,refcursor),
    commerce.billing_seen_v1(text,refcursor),
    commerce.billing_claims_v1(text,refcursor),
    commerce.billing_mails_v1(text,refcursor),
    commerce.billing_catalog_v1(text,refcursor),
    commerce.billing_spaces_v1(text,refcursor),
    commerce.billing_profile_v1(text,refcursor),
    commerce.billing_usage_v1(text,refcursor),
    commerce.billing_pending_v1(text,refcursor),
    commerce.billing_status_v1(text,refcursor),
    commerce.billing_terms_v1(text,refcursor),
    commerce.billing_quotes_v1(text,refcursor),
    commerce.billing_expire_v1(text,refcursor),
    commerce.billing_mark_v1(text,refcursor),
    commerce.billing_create_v1(text,refcursor),
    commerce.billing_cancel_v1(text,refcursor) from public;
commit;
