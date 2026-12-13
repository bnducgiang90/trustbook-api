begin;

create or replace procedure commerce.cashdesk_claims_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select c.id,c.order_id,c.amount,c.paid_at,c.bank,c.file_id,c.created_at,
                   extract(epoch from now()-c.created_at)/60 as waiting_minutes,
                   o.transfer_code,o.buyer_name,o.total,o.allocated,o.state as order_state,o.workspace,
                   coalesce(nullif(u.fullname,''),u.email) as reporter,
                   exists(select 1 from commerce.payment_entry e where e.claim_id=c.id and e.state='proposed') as has_entry
            from commerce.payment_claim c join commerce.orders o on o.id=c.order_id left join public.k_users u on u.u_id=c.user_id
            where c.state='open' order by c.created_at limit 300;
end $$;

create or replace procedure commerce.cashdesk_refunds_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select f.id,f.source,f.reference,f.amount,f.created_at,o.transfer_code,o.buyer_name
            from commerce.refund f left join commerce.orders o on o.id=f.order_id where f.state='open' order by f.created_at;
end $$;

create or replace procedure commerce.cashdesk_accounts_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select id,bank_name,account_no,holder,state from commerce.bank_account where state in ('active','retired') order by state,created_at desc;
end $$;

create or replace procedure commerce.cashdesk_lookup_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select o.id,o.transfer_code,o.buyer_name,o.buyer_tax,o.plan,o.months,o.total,o.allocated,o.total-o.allocated as left_amount,
                   o.state,o.expires,o.bank_name,o.bank_account,o.beneficiary,o.bank_account_id,o.offer_version,w.name as workspace_name,
                   exists(select 1 from commerce.offer f where f.plan=o.plan and f.version=o.offer_version and f.terms_version=o.terms_version
                     and f.enabled and f.effective_from<=now() and (f.effective_to is null or f.effective_to>now())) as price_current
            from commerce.orders o join commerce.workspace w on w.id=o.workspace where o.transfer_code=(payload->>'code');
end $$;

create or replace procedure commerce.cashdesk_prior_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select e.created_at as at,coalesce(p.name,e.proposed_by) as who from commerce.payment_entry e
            left join commerce.staff p on p.user_id=e.proposed_by
            where e.bank_account_id=(payload->>'account')::uuid and lower(e.reference)=lower((payload->>'reference')) and e.state in ('proposed','approved')
            union all
            select r.received_at,'hệ thống đối soát' from commerce.receipt r where r.source=(payload->>'source') and lower(r.reference)=lower((payload->>'reference'))
            limit 1;
end $$;

create or replace procedure commerce.cashdesk_account_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select id from commerce.bank_account where id=(payload->>'account')::uuid and state in ('active','retired');
end $$;

create or replace procedure commerce.cashdesk_lockid_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select id from commerce.orders where id=(payload->>'order')::uuid for update;
end $$;

create or replace procedure commerce.cashdesk_claim_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.payment_claim where id=(payload->>'claim')::uuid and order_id=(payload->>'order')::uuid and state='open';
end $$;

create or replace procedure commerce.cashdesk_duplicate_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.payment_file pf join commerce.payment_entry_file ef on ef.file_id=pf.id where pf.sha256=(payload->>'sha256') limit 1;
end $$;

create or replace procedure commerce.cashdesk_record_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    insert into commerce.payment_entry(id,bank_account_id,reference,amount,paid_at,memo,order_id,claim_id,action,memo_override,note,proposed_by)
                values((payload->>'id')::uuid,(payload->>'account')::uuid,(payload->>'reference'),(payload->>'amount')::bigint,(payload->>'paidAt')::timestamptz,(payload->>'memo'),(payload->>'order')::uuid,(payload->>'claim')::uuid,(payload->>'action'),(payload->>'override'),(payload->>'note'),(payload->>'uid')) on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_workspace_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select workspace from commerce.orders where id=(payload->>'order')::uuid;
end $$;

create or replace procedure commerce.cashdesk_file_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    insert into commerce.payment_entry_file(entry_id,file_id) values((payload->>'id')::uuid,(payload->>'file')::uuid);
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_entry_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select *,to_char(paid_at at time zone 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') as precise_time from commerce.payment_entry where id=(payload->>'id')::uuid for update;
end $$;

create or replace procedure commerce.cashdesk_lockspace_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select id from commerce.workspace where id=(payload->>'wid')::uuid for update;
end $$;

create or replace procedure commerce.cashdesk_lockorder_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select * from commerce.orders where id=(payload->>'order')::uuid for update;
end $$;

create or replace procedure commerce.cashdesk_sendback_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    update commerce.payment_entry set state='returned',decided_by=(payload->>'uid'),decided_at=now(),decision_note=(payload->>'note') where id=(payload->>'id')::uuid;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_received_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.receipt where source=(payload->>'source') and lower(reference)=lower((payload->>'reference'));
end $$;

create or replace procedure commerce.cashdesk_receipt_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    insert into commerce.receipt(source,reference,amount,memo,source_at,state,reason) values((payload->>'source'),(payload->>'reference'),(payload->>'amount')::bigint,(payload->>'memo'),(payload->>'paidAt')::timestamptz,'review','Ghi nhận thủ công');
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_active_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.orders where workspace=(payload->>'wid')::uuid and id<>(payload->>'order')::uuid and (state in ('pending','confirming') or (state='paid' and period_start is null));
end $$;

create or replace procedure commerce.cashdesk_reopen_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    update commerce.orders set state='pending',expires=now()+((payload->>'hours')::int * interval '1 hour') where id=(payload->>'order')::uuid;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_opening_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    update commerce.unit_request set open_now=(payload->>'openBook')::boolean where order_id=(payload->>'order')::uuid and status='awaiting_payment';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_refund_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    insert into commerce.refund(id,source,reference,amount,order_id) values((payload->>'refundId')::uuid,(payload->>'source'),(payload->>'reference'),(payload->>'refund')::bigint,(payload->>'order')::uuid);
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_fullrefund_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    update commerce.receipt set state='refund',order_id=(payload->>'order')::uuid where source=(payload->>'source') and reference=(payload->>'reference');
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_used_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    update commerce.payment_claim set state='used',handled_by=(payload->>'uid'),handled_at=now() where id=(payload->>'claim')::uuid and state='open';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_approve_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    update commerce.payment_entry set state='approved',decided_by=(payload->>'uid'),decided_at=now(),decision_note=(payload->>'note'),receipt_source=(payload->>'source'),receipt_reference=(payload->>'reference') where id=(payload->>'id')::uuid;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_settled_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    update commerce.payment_claim set state='used',handled_by=(payload->>'uid'),handled_at=now() where order_id=(payload->>'order')::uuid and state='open';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_extend_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    update commerce.orders set state='pending',expires=greatest(expires,now()+((payload->>'hours')::int * interval '1 hour')) where id=(payload->>'order')::uuid and state in ('pending','confirming');
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_notice_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    insert into commerce.notice(workspace,event_key,title,order_id) values((payload->>'wid')::uuid,(payload->>'key'),(payload->>'title'),(payload->>'order')::uuid) on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_report_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select c.order_id,o.workspace,o.transfer_code from commerce.payment_claim c join commerce.orders o on o.id=c.order_id where c.id=(payload->>'id')::uuid for update of c;
end $$;

create or replace procedure commerce.cashdesk_proposed_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.payment_entry where claim_id=(payload->>'id')::uuid and state='proposed';
end $$;

create or replace procedure commerce.cashdesk_reject_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    update commerce.payment_claim set state='rejected',reject_code=(payload->>'code'),reject_message=(payload->>'message'),handled_by=(payload->>'uid'),handled_at=now() where id=(payload->>'id')::uuid and state='open';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_restore_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    update commerce.orders set state='pending',expires=greatest(expires,now()+interval '24 hours')
            where id=(payload->>'order')::uuid and state='confirming' and not exists(select 1 from commerce.payment_claim c where c.order_id=(payload->>'order')::uuid and c.state='open');
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_alert_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    insert into commerce.notice(workspace,event_key,title,order_id) values((payload->>'wid')::uuid,(payload->>'key'),(payload->>'title'),(payload->>'order')::uuid) on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_done_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    update commerce.refund set state='done',done_reference=(payload->>'reference'),done_by=(payload->>'uid'),done_at=now() where id=(payload->>'id')::uuid and state='open';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_waiting_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select o.transfer_code as code,'Khách báo đã chuyển' as kind,c.amount,c.created_at as since from commerce.payment_claim c
            join commerce.orders o on o.id=c.order_id where c.state='open'
              and not exists(select 1 from commerce.payment_entry e where e.claim_id=c.id and e.state='proposed')
            union all
            select o.transfer_code,'Chờ duyệt',e.amount,e.created_at from commerce.payment_entry e join commerce.orders o on o.id=e.order_id
            where e.state='proposed' and e.created_at<now()-interval '30 minutes'
            order by since limit 30;
end $$;

create or replace procedure commerce.cashdesk_tasks_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select mst as code,'Yêu cầu mở sổ' as kind,created_at as since from commerce.unit_request
            where status='pending' and created_at<now()-interval '4 hours'
            union all
            select coalesce(nullif(email,''),'Khách hàng'),'Yêu cầu của khách',created_at from commerce.service_request
            where state='open' and created_at<now()-interval '4 hours'
            order by since limit 30;
end $$;

create or replace procedure commerce.cashdesk_entries_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select e.id,e.bank_account_id,e.reference,e.amount,e.paid_at,e.memo,e.order_id,e.claim_id,e.action,e.memo_override,e.note,
               e.proposed_by,e.decided_by,e.decided_at,e.decision_note,e.state,e.created_at,
               coalesce(p.name,e.proposed_by) as proposed_name,coalesce(d.name,e.decided_by) as decided_name,
               o.transfer_code,o.buyer_name,o.buyer_tax,o.plan,o.months,o.total,o.allocated,o.state as order_state,o.workspace,
               b.bank_name,b.account_no,
               c.amount as claim_amount,c.paid_at as claim_paid_at,c.bank as claim_bank,c.file_id as claim_file,
               (select coalesce(json_agg(json_build_object('id',f.id,'name',f.name,'type',f.content_type,'size',f.size) order by f.created_at),'[]')::text
                  from commerce.payment_entry_file ef join commerce.payment_file f on f.id=ef.file_id where ef.entry_id=e.id) as files,
               (select json_build_object('id',r.id,'mst',r.mst,'name',r.name,'address',r.address,'mode',r.mode,'opened',r.opened,
                    'status',r.status,'openNow',r.open_now,'note',r.open_note,'lookup',r.lookup,
                    'exists',exists(select from public.k_orgs k where replace(k.tax_code,'-','')=replace(r.mst,'-','')))::text
                  from commerce.unit_request r where r.order_id=e.order_id) as book
        from commerce.payment_entry e join commerce.orders o on o.id=e.order_id join commerce.bank_account b on b.id=e.bank_account_id
        left join commerce.payment_claim c on c.id=e.claim_id
        left join commerce.staff p on p.user_id=e.proposed_by left join commerce.staff d on d.user_id=e.decided_by
        where e.state='proposed' order by e.created_at limit 300;
end $$;

create or replace procedure commerce.cashdesk_history_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select e.id,e.bank_account_id,e.reference,e.amount,e.paid_at,e.memo,e.order_id,e.claim_id,e.action,e.memo_override,e.note,
               e.proposed_by,e.decided_by,e.decided_at,e.decision_note,e.state,e.created_at,
               coalesce(p.name,e.proposed_by) as proposed_name,coalesce(d.name,e.decided_by) as decided_name,
               o.transfer_code,o.buyer_name,o.buyer_tax,o.plan,o.months,o.total,o.allocated,o.state as order_state,o.workspace,
               b.bank_name,b.account_no,
               c.amount as claim_amount,c.paid_at as claim_paid_at,c.bank as claim_bank,c.file_id as claim_file,
               (select coalesce(json_agg(json_build_object('id',f.id,'name',f.name,'type',f.content_type,'size',f.size) order by f.created_at),'[]')::text
                  from commerce.payment_entry_file ef join commerce.payment_file f on f.id=ef.file_id where ef.entry_id=e.id) as files,
               (select json_build_object('id',r.id,'mst',r.mst,'name',r.name,'address',r.address,'mode',r.mode,'opened',r.opened,
                    'status',r.status,'openNow',r.open_now,'note',r.open_note,'lookup',r.lookup,
                    'exists',exists(select from public.k_orgs k where replace(k.tax_code,'-','')=replace(r.mst,'-','')))::text
                  from commerce.unit_request r where r.order_id=e.order_id) as book
        from commerce.payment_entry e join commerce.orders o on o.id=e.order_id join commerce.bank_account b on b.id=e.bank_account_id
        left join commerce.payment_claim c on c.id=e.claim_id
        left join commerce.staff p on p.user_id=e.proposed_by left join commerce.staff d on d.user_id=e.decided_by
        where e.state in ('approved','returned') and e.decided_at>=(payload->>'start')::timestamptz and e.decided_at<(payload->>'end')::timestamptz order by e.decided_at desc limit 500;
end $$;

create or replace procedure commerce.cashdesk_export_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select e.id,e.bank_account_id,e.reference,e.amount,e.paid_at,e.memo,e.order_id,e.claim_id,e.action,e.memo_override,e.note,
               e.proposed_by,e.decided_by,e.decided_at,e.decision_note,e.state,e.created_at,
               coalesce(p.name,e.proposed_by) as proposed_name,coalesce(d.name,e.decided_by) as decided_name,
               o.transfer_code,o.buyer_name,o.buyer_tax,o.plan,o.months,o.total,o.allocated,o.state as order_state,o.workspace,
               b.bank_name,b.account_no,
               c.amount as claim_amount,c.paid_at as claim_paid_at,c.bank as claim_bank,c.file_id as claim_file,
               (select coalesce(json_agg(json_build_object('id',f.id,'name',f.name,'type',f.content_type,'size',f.size) order by f.created_at),'[]')::text
                  from commerce.payment_entry_file ef join commerce.payment_file f on f.id=ef.file_id where ef.entry_id=e.id) as files,
               (select json_build_object('id',r.id,'mst',r.mst,'name',r.name,'address',r.address,'mode',r.mode,'opened',r.opened,
                    'status',r.status,'openNow',r.open_now,'note',r.open_note,'lookup',r.lookup,
                    'exists',exists(select from public.k_orgs k where replace(k.tax_code,'-','')=replace(r.mst,'-','')))::text
                  from commerce.unit_request r where r.order_id=e.order_id) as book
        from commerce.payment_entry e join commerce.orders o on o.id=e.order_id join commerce.bank_account b on b.id=e.bank_account_id
        left join commerce.payment_claim c on c.id=e.claim_id
        left join commerce.staff p on p.user_id=e.proposed_by left join commerce.staff d on d.user_id=e.decided_by
        where e.state in ('approved','returned') and e.decided_at>=(payload->>'start')::timestamptz and e.decided_at<(payload->>'end')::timestamptz order by e.paid_at;
end $$;

revoke execute on procedure commerce.cashdesk_claims_v1(text,refcursor),
    commerce.cashdesk_refunds_v1(text,refcursor),
    commerce.cashdesk_accounts_v1(text,refcursor),
    commerce.cashdesk_lookup_v1(text,refcursor),
    commerce.cashdesk_prior_v1(text,refcursor),
    commerce.cashdesk_account_v1(text,refcursor),
    commerce.cashdesk_lockid_v1(text,refcursor),
    commerce.cashdesk_claim_v1(text,refcursor),
    commerce.cashdesk_duplicate_v1(text,refcursor),
    commerce.cashdesk_record_v1(text,refcursor),
    commerce.cashdesk_workspace_v1(text,refcursor),
    commerce.cashdesk_file_v1(text,refcursor),
    commerce.cashdesk_entry_v1(text,refcursor),
    commerce.cashdesk_lockspace_v1(text,refcursor),
    commerce.cashdesk_lockorder_v1(text,refcursor),
    commerce.cashdesk_sendback_v1(text,refcursor),
    commerce.cashdesk_received_v1(text,refcursor),
    commerce.cashdesk_receipt_v1(text,refcursor),
    commerce.cashdesk_active_v1(text,refcursor),
    commerce.cashdesk_reopen_v1(text,refcursor),
    commerce.cashdesk_opening_v1(text,refcursor),
    commerce.cashdesk_refund_v1(text,refcursor),
    commerce.cashdesk_fullrefund_v1(text,refcursor),
    commerce.cashdesk_used_v1(text,refcursor),
    commerce.cashdesk_approve_v1(text,refcursor),
    commerce.cashdesk_settled_v1(text,refcursor),
    commerce.cashdesk_extend_v1(text,refcursor),
    commerce.cashdesk_notice_v1(text,refcursor),
    commerce.cashdesk_report_v1(text,refcursor),
    commerce.cashdesk_proposed_v1(text,refcursor),
    commerce.cashdesk_reject_v1(text,refcursor),
    commerce.cashdesk_restore_v1(text,refcursor),
    commerce.cashdesk_alert_v1(text,refcursor),
    commerce.cashdesk_done_v1(text,refcursor),
    commerce.cashdesk_waiting_v1(text,refcursor),
    commerce.cashdesk_tasks_v1(text,refcursor),
    commerce.cashdesk_entries_v1(text,refcursor),
    commerce.cashdesk_history_v1(text,refcursor),
    commerce.cashdesk_export_v1(text,refcursor) from public;
commit;
