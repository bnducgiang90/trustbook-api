begin;

create or replace procedure commerce.provider_member_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.membership where workspace=(p->>'wid')::uuid and user_id=(p->>'uid') and role in ('owner','billing');
end $$;

create or replace procedure commerce.provider_expired_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.workspace w join commerce.membership m on m.workspace=w.id where w.id=(p->>'wid')::uuid
              and m.user_id=(p->>'uid') and m.role='owner' and w.ends<=now() for update of w;
end $$;

create or replace procedure commerce.provider_invoice_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.orders o join commerce.invoice_request i on i.order_id=o.id
            where o.workspace=(p->>'wid')::uuid and o.id=(p->>'orderId')::uuid and i.state='issued';
end $$;

create or replace procedure commerce.provider_lockmember_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.membership where workspace=(p->>'wid')::uuid and user_id=(p->>'uid') and role in ('owner','billing') for share;
end $$;

create or replace procedure commerce.provider_transition_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.service_request set state=(p->>'state'),handler=(p->>'uid'),history=history||jsonb_build_object(
                'at',now(),'actor',(p->>'uid')::text,'state',(p->>'state')::text,'note',(p->>'note')::text)
            where workspace=(p->>'wid')::uuid and id=(p->>'id')::uuid and state=(p->>'before') and (kind<>'retention' or (p->>'state')<>'resolved');
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.provider_create_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.service_request(id,workspace,kind,email,plan,description,applicant,order_id) values((p->>'id')::uuid,(p->>'wid')::uuid,(p->>'kind'),(p->>'email'),(p->>'plan'),(p->>'description'),(p->>'uid'),(p->>'orderId')::uuid);
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.provider_feed_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select o.id,o.buyer_name,o.buyer_tax,o.address,o.email,o.plan,o.months,o.monthly,o.discount,o.tax_label,o.tax,o.total,
                   o.paid_at,min(r.source_at) as first_source_at,max(r.source_at) as last_source_at
            from commerce.invoice_request i join commerce.orders o on o.id=i.order_id
            left join commerce.receipt r on r.order_id=o.id and r.state='allocated'
            where i.state in ('pending','error') group by o.id order by o.paid_at limit 100;
end $$;

create or replace procedure commerce.provider_cases_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select r.state,i.reference,to_char(i.issued_at at time zone 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') as issued_at from commerce.service_request r join commerce.invoice_request i on r.order_id=i.order_id
            where r.id=(p->>'caseId')::uuid and r.order_id=(p->>'id')::uuid and r.kind='invoice' and i.state='issued' for update of r,i;
end $$;

create or replace procedure commerce.provider_prior_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select reference,buyer_name,address,lookup_url,to_char(issued_at at time zone 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') as issued_at from commerce.invoice_amendment where case_id=(p->>'caseId')::uuid;
end $$;

create or replace procedure commerce.provider_replace_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.invoice_amendment(case_id,order_id,reference,issued_at,lookup_url,buyer_name,address) values((p->>'caseId')::uuid,(p->>'id')::uuid,(p->>'reference'),(p->>'issuedAt')::timestamptz,(p->>'lookupUrl'),(p->>'buyer'),(p->>'address'));
    update commerce.service_request set state='resolved',handler='invoice-provider',history=history||jsonb_build_object(
              'at',now(),'actor','invoice-provider','state','resolved','note',(p->>'reference')::text) where id=(p->>'caseId')::uuid;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.provider_lock_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select * from commerce.invoice_request where order_id=(p->>'id')::uuid for update;
end $$;

create or replace procedure commerce.provider_failed_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.invoice_request set state='error' where order_id=(p->>'id')::uuid;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.provider_issue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.invoice_request set state='issued',reference=(p->>'reference'),issued_at=(p->>'issuedAt')::timestamptz,lookup_url=(p->>'lookupUrl') where order_id=(p->>'id')::uuid;
    insert into commerce.notice(workspace,event_key,title,order_id)
            select workspace,'invoice-'||id,'Hóa đơn dịch vụ đã phát hành',id from commerce.orders where id=(p->>'id')::uuid
            on conflict do nothing;
    open p_result for select found as changed;
end $$;

revoke execute on procedure commerce.provider_member_v1(text,refcursor),
    commerce.provider_expired_v1(text,refcursor),
    commerce.provider_invoice_v1(text,refcursor),
    commerce.provider_lockmember_v1(text,refcursor),
    commerce.provider_transition_v1(text,refcursor),
    commerce.provider_create_v1(text,refcursor),
    commerce.provider_feed_v1(text,refcursor),
    commerce.provider_cases_v1(text,refcursor),
    commerce.provider_prior_v1(text,refcursor),
    commerce.provider_replace_v1(text,refcursor),
    commerce.provider_lock_v1(text,refcursor),
    commerce.provider_failed_v1(text,refcursor),
    commerce.provider_issue_v1(text,refcursor) from public;
commit;
