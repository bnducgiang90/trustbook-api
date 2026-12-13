begin;

create or replace procedure commerce.proposal_space_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select plan,ends,unit_limit,seat_limit from commerce.workspace where id=(p->>'wid')::uuid for update;
end $$;

create or replace procedure commerce.proposal_ticket_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.service_request where id=(p->>'requestId')::uuid and workspace=(p->>'wid')::uuid;
end $$;

create or replace procedure commerce.proposal_limits_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select units,seats from commerce.offer where enabled and plan=(p->>'plan') and effective_from<=now() and (effective_to is null or effective_to>now());
end $$;

create or replace procedure commerce.proposal_prepare_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.quote(id,workspace,request_id,kind,from_plan,to_plan,months,units,seats,effective_at,lines,tax,total,valid_until,prepared_by,history)
            values((p->>'id')::uuid,(p->>'wid')::uuid,(p->>'requestId')::uuid,(p->>'kind'),(p->>'fromPlan'),(p->>'plan'),(p->>'months')::integer,(p->>'units')::integer,(p->>'seats')::integer,(p->>'effectiveAt')::timestamptz,(p->>'lines')::jsonb,(p->>'tax')::bigint,(p->>'total')::bigint,now()+((p->>'validDays')::integer * interval '1 day'),(p->>'uid'),(p->>'history')::jsonb);
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.proposal_lock_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select workspace,prepared_by,state from commerce.quote where id=(p->>'id')::uuid for update;
end $$;

create or replace procedure commerce.proposal_approve_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.quote set state='sent',approved_by=(p->>'uid'),history=history||(p->>'history')::jsonb where id=(p->>'id')::uuid;
    insert into commerce.notice(workspace,event_key,title) values((p->>'wid')::uuid,(p->>'key'),'Có báo giá đổi gói mới, xem trong Gói dịch vụ')
            on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.proposal_withdraw_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.quote set state='withdrawn',history=history||(p->>'history')::jsonb where id=(p->>'id')::uuid and state in ('draft','sent');
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.proposal_list_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.quote set state='expired' where state='sent' and valid_until<=now();
    open p_result for select q.id,q.workspace,w.name as workspace_name,q.kind,q.from_plan,q.to_plan,q.months,q.units,q.seats,q.effective_at,
                   q.lines::text as lines,q.tax,q.total,q.valid_until,q.state,q.prepared_by,q.approved_by,q.order_id,q.created_at
            from commerce.quote q join commerce.workspace w on w.id=q.workspace order by q.created_at desc limit 200;
end $$;

create or replace procedure commerce.proposal_member_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.membership where workspace=(p->>'wid')::uuid and user_id=(p->>'uid') and role in ('owner','billing') for share;
end $$;

create or replace procedure commerce.proposal_quote_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select *,to_char(effective_at at time zone 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') as precise_time from commerce.quote where id=(p->>'id')::uuid and workspace=(p->>'wid')::uuid for update;
end $$;

create or replace procedure commerce.proposal_units_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select mst from commerce.unit where workspace=(p->>'wid')::uuid;
end $$;

create or replace procedure commerce.proposal_pending_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.orders set state='expired' where workspace=(p->>'wid')::uuid and state='pending' and allocated=0 and expires<=now();
    open p_result for select 1 from commerce.orders where workspace=(p->>'wid')::uuid and (state in ('pending','confirming') or (state='paid' and period_start is null));
end $$;

create or replace procedure commerce.proposal_offer_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select * from commerce.offer where enabled and plan=(p->>'plan') and effective_from<=now() and (effective_to is null or effective_to>now());
end $$;

create or replace procedure commerce.proposal_buyer_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select buyer_name,buyer_tax,address,email,buyer_kind,phone from commerce.orders where workspace=(p->>'wid')::uuid order by accepted_at desc limit 1;
end $$;

create or replace procedure commerce.proposal_place_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.orders(id,workspace,created_by,buyer_name,buyer_tax,address,email,plan,months,
                  offer_version,terms_version,terms,monthly,discount,tax_label,tax,total,units,seats,bank_name,bank_account,beneficiary,
                  transfer_code,kind,effective_at,quote_id)
                values((p->>'order')::uuid,(p->>'wid')::uuid,(p->>'uid'),(p->>'buyer_name'),(p->>'buyer_tax'),(p->>'address'),(p->>'email'),(p->>'plan'),(p->>'months')::integer,(p->>'version'),(p->>'terms_version'),(p->>'terms'),(p->>'monthly')::bigint,0,(p->>'tax_label'),(p->>'tax')::bigint,(p->>'total')::bigint,(p->>'units')::integer,(p->>'seats')::integer,(p->>'bank_name'),(p->>'bank_account'),(p->>'beneficiary'),(p->>'code'),(p->>'kind'),(p->>'effectiveAt')::timestamptz,(p->>'id')::uuid) on conflict(transfer_code) do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.proposal_contact_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.orders set buyer_kind=(p->>'buyer_kind'),phone=(p->>'phone') where id=(p->>'order')::uuid;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.proposal_accept_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.quote set state='accepted',order_id=(p->>'order')::uuid,keep_units=(p->>'keep')::jsonb,history=history||(p->>'history')::jsonb where id=(p->>'id')::uuid;
    insert into commerce.notice(workspace,event_key,title,order_id) values((p->>'wid')::uuid,(p->>'key'),'Đơn hàng đã tạo',(p->>'order')::uuid) on conflict do nothing;
    open p_result for select * from commerce.orders where id=(p->>'order')::uuid;
end $$;

revoke execute on procedure commerce.proposal_space_v1(text,refcursor),
    commerce.proposal_ticket_v1(text,refcursor),
    commerce.proposal_limits_v1(text,refcursor),
    commerce.proposal_prepare_v1(text,refcursor),
    commerce.proposal_lock_v1(text,refcursor),
    commerce.proposal_approve_v1(text,refcursor),
    commerce.proposal_withdraw_v1(text,refcursor),
    commerce.proposal_list_v1(text,refcursor),
    commerce.proposal_member_v1(text,refcursor),
    commerce.proposal_quote_v1(text,refcursor),
    commerce.proposal_units_v1(text,refcursor),
    commerce.proposal_pending_v1(text,refcursor),
    commerce.proposal_offer_v1(text,refcursor),
    commerce.proposal_buyer_v1(text,refcursor),
    commerce.proposal_place_v1(text,refcursor),
    commerce.proposal_contact_v1(text,refcursor),
    commerce.proposal_accept_v1(text,refcursor) from public;
commit;
