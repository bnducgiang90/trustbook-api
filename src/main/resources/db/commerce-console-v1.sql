begin;

create or replace procedure commerce.console_overview_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select key,"targetMinutes",count,oldest,late from (
    select 0 as pos,'payments' as key,(p->>'payments')::int as "targetMinutes",count(*) as count,min(at) as oldest,
        count(*) filter(where at<now()-((p->>'payments')::int * interval '1 minute')) as late from (select c.created_at as at from commerce.payment_claim c where c.state='open'
              and not exists(select 1 from commerce.payment_entry e where e.claim_id=c.id and e.state='proposed')
            union all select created_at from commerce.payment_entry where state='proposed') q
    union all
    select 1 as pos,'receipts' as key,(p->>'receipts')::int as "targetMinutes",count(*) as count,min(at) as oldest,
        count(*) filter(where at<now()-((p->>'receipts')::int * interval '1 minute')) as late from (select received_at as at from commerce.receipt where state='review') q
    union all
    select 2 as pos,'activations' as key,(p->>'activations')::int as "targetMinutes",count(*) as count,min(at) as oldest,
        count(*) filter(where at<now()-((p->>'activations')::int * interval '1 minute')) as late from (select paid_at as at from commerce.orders where state='paid' and period_start is null and (effective_at is null or effective_at<=now())) q
    union all
    select 3 as pos,'invoices' as key,(p->>'invoices')::int as "targetMinutes",count(*) as count,min(at) as oldest,
        count(*) filter(where at<now()-((p->>'invoices')::int * interval '1 minute')) as late from (select created_at as at from commerce.invoice_request where state in ('pending','error')) q
    union all
    select 4 as pos,'requests' as key,(p->>'requests')::int as "targetMinutes",count(*) as count,min(at) as oldest,
        count(*) filter(where at<now()-((p->>'requests')::int * interval '1 minute')) as late from (select created_at as at from commerce.service_request where state<>'resolved') q
    union all
    select 5 as pos,'books' as key,(p->>'books')::int as "targetMinutes",count(*) as count,min(at) as oldest,
        count(*) filter(where at<now()-((p->>'books')::int * interval '1 minute')) as late from (select created_at as at from commerce.unit_request where status in ('pending','in_review')) q
    ) queues order by pos;
end $$;

create or replace procedure commerce.console_receipts_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select r.source,r.reference,r.amount,r.memo,r.source_at,r.received_at,r.reason,r.order_id,
                   o.transfer_code,o.state as order_state,o.total-o.allocated as order_left,w.name as workspace_name,
                   c.id as case_id,c.action as case_action,c.order_id as case_order,c.evidence as case_evidence,c.proposed_by as case_by,
                   co.transfer_code as case_code
            from commerce.receipt r left join commerce.orders o on o.id=r.order_id left join commerce.workspace w on w.id=o.workspace
            left join commerce.receipt_case c on c.source=r.source and c.reference=r.reference and c.state='proposed'
            left join commerce.orders co on co.id=c.order_id
            where r.state='review' order by r.received_at limit 200;
end $$;

create or replace procedure commerce.console_receipt_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select state from commerce.receipt where source=(p->>'source') and reference=(p->>'reference') for update;
end $$;

create or replace procedure commerce.console_order_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select id from commerce.orders where transfer_code=(p->>'code');
end $$;

create or replace procedure commerce.console_propose_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.receipt_case(id,source,reference,action,order_id,evidence,proposed_by) values((p->>'id')::uuid,(p->>'source'),(p->>'reference'),(p->>'action'),(p->>'order')::uuid,(p->>'evidence'),(p->>'uid')) on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_proposal_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select * from commerce.receipt_case where id=(p->>'id')::uuid for update;
end $$;

create or replace procedure commerce.console_refund_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.receipt set state='refund',reason=coalesce(reason,'')||' | Hoàn tiền: '||(p->>'evidence') where source=(p->>'source') and reference=(p->>'reference') and state='review';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_decide_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.receipt_case set state=(p->>'state'),decided_by=(p->>'uid'),decided_at=now() where id=(p->>'id')::uuid;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_activations_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select o.id,o.transfer_code,o.kind,o.plan,o.months,o.total,o.paid_at,o.effective_at,w.name as workspace_name,w.id as workspace,
                   exists(select from commerce.service_request r where r.workspace=w.id and r.kind='retention' and r.state<>'resolved') as recovery_hold
            from commerce.orders o join commerce.workspace w on w.id=o.workspace
            where o.state='paid' and o.period_start is null order by o.paid_at limit 200;
end $$;

create or replace procedure commerce.console_started_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select period_start from commerce.orders where id=(p->>'id')::uuid and period_start is not null;
end $$;

create or replace procedure commerce.console_invoices_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select i.order_id,i.state,i.created_at,o.transfer_code,o.buyer_name,o.buyer_tax,o.email,o.total,o.paid_at,w.name as workspace_name,
                   i.series,i.number,i.lookup_code,i.lookup_url,i.issued_at,i.recorded_at,i.file_id is not null as has_file,
                   coalesce(op.name,i.issued_by) as issued_by_name
            from commerce.invoice_request i join commerce.orders o on o.id=i.order_id join commerce.workspace w on w.id=o.workspace
            left join commerce.staff op on op.user_id=i.issued_by
            where i.state in ('pending','error') or (i.issued_by is not null and i.recorded_at>now()-interval '24 hours')
            order by i.state desc,i.created_at limit 200;
end $$;

create or replace procedure commerce.console_current_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select i.state,i.issued_by,i.recorded_at,i.file_id,o.paid_at from commerce.invoice_request i join commerce.orders o on o.id=i.order_id
            where i.order_id=(p->>'id')::uuid for update of i;
end $$;

create or replace procedure commerce.console_pdf_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.invoice_file(id,order_id,sha256,name,content_type,size,content,uploaded_by) values((p->>'fileId')::uuid,(p->>'id')::uuid,(p->>'hash'),(p->>'name'),(p->>'type'),(p->>'size')::int,decode(p->>'content','base64'),(p->>'uid'));
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_issue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.invoice_request set state='issued',series=(p->>'series'),number=(p->>'number'),reference=(p->>'reference'),issued_at=(p->>'issued')::timestamptz,lookup_url=(p->>'url'),lookup_code=(p->>'code'),file_id=(p->>'fileId')::uuid,
              issued_by=(p->>'uid'),recorded_at=coalesce(recorded_at,now()) where order_id=(p->>'id')::uuid;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_notice_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.notice(workspace,event_key,title,order_id)
                select workspace,'invoice-'||id,'Hóa đơn dịch vụ đã phát hành',id from commerce.orders where id=(p->>'id')::uuid
                on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_requeue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.invoice_request set state='pending' where order_id=(p->>'id')::uuid and state='error';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_requests_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select r.id,r.kind,r.email,r.plan,r.description,r.state,r.handler,r.created_at,r.history::text as history,
                   r.workspace,w.name as workspace_name,w.plan as workspace_plan
            from commerce.service_request r left join commerce.workspace w on w.id=r.workspace
            where r.state<>'resolved' order by r.created_at limit 300;
end $$;

create or replace procedure commerce.console_step_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.service_request set state=(p->>'state'),handler=(p->>'uid'),history=history||jsonb_build_object('at',now(),'actor',(p->>'uid')::text,'state',(p->>'state')::text,'note',(p->>'note')::text)
            where id=(p->>'id')::uuid and state=(p->>'before') and (kind not in ('retention','handover') or (p->>'state')<>'resolved');
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_books_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select r.id,r.mst,r.name,r.mode,r.opened,r.email,r.address,r.created_at,r.status,r.assignee,r.info_request,r.info_reply,
                   r.lookup::text as lookup,r.open_note,r.history::text as history,w.name as workspace_name,w.plan,
                   coalesce(s.name,r.assignee) as assignee_name,o.transfer_code,o.state as order_state,
                   exists(select from public.k_orgs k where replace(k.tax_code,'-','')=replace(r.mst,'-','')) as exists_in_books,
                   (select coalesce(json_agg(json_build_object('id',f.id,'name',f.name,'type',f.content_type,'size',f.size) order by f.created_at),'[]')::text
                      from commerce.unit_request_file rf join commerce.payment_file f on f.id=rf.file_id where rf.request_id=r.id) as files
            from commerce.unit_request r join commerce.workspace w on w.id=r.workspace
            left join commerce.staff s on s.user_id=r.assignee left join commerce.orders o on o.id=r.order_id
            where r.status in ('pending','in_review','need_info') order by r.created_at limit 200;
end $$;

create or replace procedure commerce.console_later_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select r.id,r.mst,r.name,r.mode,r.address,r.email,r.reviewed_at,r.verify_note,r.lookup::text as lookup,w.name as workspace_name,
                   w.plan,o.transfer_code,o.buyer_name as buyer,o.buyer_tax,exists(select from commerce.trial t where t.workspace=r.workspace) as trial
            from commerce.unit_request r join commerce.workspace w on w.id=r.workspace left join commerce.orders o on o.id=r.order_id
            where r.status='approved' and r.verify_note is not null and r.verified_at is null order by r.reviewed_at limit 200;
end $$;

create or replace procedure commerce.console_verify_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare saved commerce.unit_request%rowtype;
    begin
        update commerce.unit_request set verified_at=now(),verified_by=(p->>'uid'),verify_result=(p->>'result')
            where id=(p->>'id')::uuid and status='approved' and verify_note is not null and verified_at is null returning * into saved;
        open p_result for select saved.workspace,saved.name where saved.id is not null;
    end;
end $$;

create or replace procedure commerce.console_alert_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.notice(workspace,event_key,title) values((p->>'wid')::uuid,(p->>'key'),(p->>'title')) on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_status_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select status from commerce.unit_request where id=(p->>'id')::uuid;
end $$;

create or replace procedure commerce.console_unit_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select tax_code as mst,k_name as name from public.k_orgs where tax_code=(p->>'mst');
end $$;

create or replace procedure commerce.console_users_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select u.username,u.fullname,u.email,coalesce(k.tax_code=(p->>'mst'),false) as home,a.role
            from public.k_users u left join public.k_orgs k on k.u_id=u.org_u_id
            left join portal_v2.unit_access a on a.user_id=u.u_id and a.mst=(p->>'mst')
            where k.tax_code=(p->>'mst') or a.user_id is not null order by a.role nulls last,u.username limit 200;
end $$;

create or replace procedure commerce.console_self_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select exists(select from public.k_users where username=(p->>'username') and u_id=(p->>'uid'));
end $$;

create or replace procedure commerce.console_grantmanager_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into portal_v2.unit_access(mst,user_id,role)
            select (p->>'mst'),u.u_id,'manager' from public.k_users u
            where u.username=(p->>'username') and (exists(select from public.k_orgs k where k.u_id=u.org_u_id and k.tax_code=(p->>'mst')) or exists(select from portal_v2.unit_access a where a.mst=(p->>'mst') and a.user_id=u.u_id))
            on conflict(mst,user_id) do update set role='manager';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_purchase_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into purchase.unit(mst,name) select tax_code,k_name from public.k_orgs where tax_code=(p->>'mst') on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_items_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select n.id,n.kind,n.ref,n.title,n.link,n.created_at,n.created_at>coalesce(r.read_until,'-infinity') as unread
            from commerce.staff_notice n left join commerce.staff_notice_read r on r.user_id=(p->>'uid')
            where (n.user_id is null and n.role=any(array(select jsonb_array_elements_text(p->'roles'))::text[])) or n.user_id=(p->>'uid') order by n.created_at desc limit 30;
end $$;

create or replace procedure commerce.console_unread_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select count(*) from commerce.staff_notice n left join commerce.staff_notice_read r on r.user_id=(p->>'uid')
            where ((n.user_id is null and n.role=any(array(select jsonb_array_elements_text(p->'roles'))::text[])) or n.user_id=(p->>'uid')) and n.created_at>coalesce(r.read_until,'-infinity');
end $$;

create or replace procedure commerce.console_mark_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.staff_notice_read(user_id,read_until) values((p->>'uid'),now())
            on conflict(user_id) do update set read_until=excluded.read_until;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_log_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select l.id,l.at,l.actor,coalesce(o.name,l.actor) as actor_name,l.action,l.ref,l.detail::text as detail
            from commerce.ops_log l left join commerce.staff o on o.user_id=l.actor order by l.id desc limit 200;
end $$;

revoke execute on procedure commerce.console_overview_v1(text,refcursor),
    commerce.console_receipts_v1(text,refcursor),
    commerce.console_receipt_v1(text,refcursor),
    commerce.console_order_v1(text,refcursor),
    commerce.console_propose_v1(text,refcursor),
    commerce.console_proposal_v1(text,refcursor),
    commerce.console_refund_v1(text,refcursor),
    commerce.console_decide_v1(text,refcursor),
    commerce.console_activations_v1(text,refcursor),
    commerce.console_started_v1(text,refcursor),
    commerce.console_invoices_v1(text,refcursor),
    commerce.console_current_v1(text,refcursor),
    commerce.console_pdf_v1(text,refcursor),
    commerce.console_issue_v1(text,refcursor),
    commerce.console_notice_v1(text,refcursor),
    commerce.console_requeue_v1(text,refcursor),
    commerce.console_requests_v1(text,refcursor),
    commerce.console_step_v1(text,refcursor),
    commerce.console_books_v1(text,refcursor),
    commerce.console_later_v1(text,refcursor),
    commerce.console_verify_v1(text,refcursor),
    commerce.console_alert_v1(text,refcursor),
    commerce.console_status_v1(text,refcursor),
    commerce.console_unit_v1(text,refcursor),
    commerce.console_users_v1(text,refcursor),
    commerce.console_self_v1(text,refcursor),
    commerce.console_grantmanager_v1(text,refcursor),
    commerce.console_purchase_v1(text,refcursor),
    commerce.console_items_v1(text,refcursor),
    commerce.console_unread_v1(text,refcursor),
    commerce.console_mark_v1(text,refcursor),
    commerce.console_log_v1(text,refcursor) from public;
commit;
