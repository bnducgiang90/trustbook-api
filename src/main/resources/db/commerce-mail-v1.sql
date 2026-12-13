begin;

create or replace procedure commerce.mail_recipient_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select fullname from public.k_users where lower(email)=(p_params::jsonb->>'key') and coalesce(fullname,'')<>'' order by id limit 1;
end $$;

create or replace procedure commerce.mail_order_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select o.*,w.name as workspace_name,w.ends as workspace_ends from commerce.orders o
            join commerce.workspace w on w.id=o.workspace where o.id=(p_params::jsonb->>'key')::uuid;
end $$;

create or replace procedure commerce.mail_claim_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select amount,paid_at,bank from commerce.payment_claim where id=(p_params::jsonb->>'key')::uuid;
end $$;

create or replace procedure commerce.mail_entry_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select amount from commerce.payment_entry where id=(p_params::jsonb->>'key')::uuid;
end $$;

create or replace procedure commerce.mail_ready_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select 1 from commerce.notice where order_id=(p_params::jsonb->>'key')::uuid and event_key like 'ready-%';
end $$;

create or replace procedure commerce.mail_receipt_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select reference,source from commerce.receipt where order_id=(p_params::jsonb->>'key')::uuid and state='allocated'
                    order by received_at desc limit 1;
end $$;

create or replace procedure commerce.mail_books_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select mst from commerce.unit where workspace=(p_params::jsonb->>'key')::uuid order by mst limit 2;
end $$;

create or replace procedure commerce.mail_rejection_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select reject_code,reject_message,amount from commerce.payment_claim where id=(p_params::jsonb->>'key')::uuid;
end $$;

create or replace procedure commerce.mail_unit_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select workspace,mst,name,opened,status,evidence,decline_code from commerce.unit_request where id=(p_params::jsonb->>'key')::uuid;
end $$;

create or replace procedure commerce.mail_invoice_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select i.reference,i.issued_at,i.lookup_url,i.series,i.number,i.lookup_code,f.name as file_name,f.content_type,f.content
                    from commerce.invoice_request i left join commerce.invoice_file f on f.id=i.file_id where i.order_id=(p_params::jsonb->>'key')::uuid;
end $$;

create or replace procedure commerce.mail_workspace_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select ends,plan from commerce.workspace where id=(p_params::jsonb->>'key')::uuid;
end $$;

create or replace procedure commerce.mail_invite_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select i.id,i.role,i.mst,i.expires,w.name as workspace_name,coalesce(nullif(u.fullname,''),u.email) as inviter,
                           cu.name as unit_name
                    from commerce.invitation i join commerce.workspace w on w.id=i.workspace
                    left join public.k_users u on u.u_id=i.issuer left join commerce.unit cu on cu.mst=i.mst
                    where i.id=(p_params::jsonb->>'key')::uuid;
end $$;

create or replace procedure commerce.mail_quote_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select to_plan,total,valid_until,workspace from commerce.quote where id=(p_params::jsonb->>'key')::uuid;
end $$;

create or replace procedure commerce.mail_organization_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select tax_code,k_name from public.k_orgs where tax_code=(p_params::jsonb->>'key');
end $$;

create or replace procedure commerce.mail_request_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select workspace,mst,name,status,info_request from commerce.unit_request where id=(p_params::jsonb->>'key')::uuid;
end $$;

create or replace procedure commerce.mail_applicant_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select r.mst,r.name,r.mode,r.opened,r.email,r.address,r.status,w.name as workspace_name,w.plan,
                           coalesce(nullif(u.fullname,''),u.email,r.applicant) as applicant
                    from commerce.unit_request r join commerce.workspace w on w.id=r.workspace
                    left join public.k_users u on u.u_id=r.applicant where r.id=(p_params::jsonb->>'key')::uuid;
end $$;

create or replace procedure commerce.mail_claimed_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
        select 1 from commerce.payment_claim where order_id=(p_params::jsonb->>'key')::uuid;
end $$;

create or replace procedure commerce.mail_enqueue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.mail_outbox(event_key,template,recipient,data,priority,workspace,order_id)
    select p->>'key',p->>'template',p->>'recipient',p->'data',(p->>'priority')::integer,
           (p->>'workspace')::uuid,(p->>'order')::uuid
    where not exists (select from commerce.mail_bounce b where b.email=p->>'recipient')
    on conflict(event_key) do nothing;
    open p_result for select found as queued;
end $$;

create or replace procedure commerce.rate_hit_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    allowed boolean;
begin
    perform pg_advisory_xact_lock(hashtext((p->>'kind')||':'||(p->>'key')));
    select count(*) < (p->>'max')::integer into allowed
      from commerce.rate_event where kind=p->>'kind' and key=p->>'key'
      and at>now()-((p->>'seconds')::bigint * interval '1 second');
    if allowed then
        insert into commerce.rate_event(kind,key) values(p->>'kind',p->>'key');
    end if;
    open p_result for select allowed;
end $$;

revoke execute on procedure commerce.mail_recipient_v1(text,refcursor),
    commerce.mail_order_v1(text,refcursor),
    commerce.mail_claim_v1(text,refcursor),
    commerce.mail_entry_v1(text,refcursor),
    commerce.mail_ready_v1(text,refcursor),
    commerce.mail_receipt_v1(text,refcursor),
    commerce.mail_books_v1(text,refcursor),
    commerce.mail_rejection_v1(text,refcursor),
    commerce.mail_unit_v1(text,refcursor),
    commerce.mail_invoice_v1(text,refcursor),
    commerce.mail_workspace_v1(text,refcursor),
    commerce.mail_invite_v1(text,refcursor),
    commerce.mail_quote_v1(text,refcursor),
    commerce.mail_organization_v1(text,refcursor),
    commerce.mail_request_v1(text,refcursor),
    commerce.mail_applicant_v1(text,refcursor),
    commerce.mail_claimed_v1(text,refcursor),
    commerce.mail_enqueue_v1(text,refcursor),
    commerce.rate_hit_v1(text,refcursor) from public;
commit;
