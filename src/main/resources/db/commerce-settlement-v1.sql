begin;

create or replace procedure commerce.settlement_register_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.receipt(source,reference,amount,memo,source_at)
    values(p->>'source',p->>'reference',(p->>'amount')::bigint,p->>'memo',(p->>'sourceAt')::timestamptz)
    on conflict(source,reference) do nothing;
    if found then
        open p_result for select true as inserted;
    else
        open p_result for select false as inserted,amount,memo,source_at,state from commerce.receipt
            where source=p->>'source' and reference=p->>'reference';
    end if;
end $$;

create or replace procedure commerce.settlement_held_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select amount,state from commerce.receipt
    where source=p->>'source' and reference=p->>'reference' for update;
end $$;

create or replace procedure commerce.settlement_link_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select id,workspace from commerce.orders where
    case when p ? 'code' then transfer_code=p->>'code' else id=(p->>'id')::uuid end;
end $$;

create or replace procedure commerce.settlement_workspace_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select w.* from commerce.workspace w join commerce.orders o on o.workspace=w.id
    where o.id=(p->>'id')::uuid for update of w;
end $$;

create or replace procedure commerce.settlement_order_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select * from commerce.orders where id=(p->>'id')::uuid for update;
end $$;

create or replace procedure commerce.settlement_review_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.receipt set order_id=(p->>'id')::uuid,reason=p->>'reason'
        where source=p->>'source' and reference=p->>'reference';
    if p ? 'id' then
        insert into commerce.notice(workspace,event_key,title,order_id)
        select workspace,'reconcile-'||(p->>'source')||'-'||(p->>'reference'),'Giao dịch cần đối soát',id
        from commerce.orders where id=(p->>'id')::uuid on conflict do nothing;
    end if;
    open p_result for select 'review'::text as state;
end $$;

create or replace procedure commerce.settlement_apply_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare
        target uuid := (p->>'id')::uuid;
        applied bigint := (p->>'applied')::bigint;
        paid boolean;
    begin
        update commerce.receipt set order_id=target,allocated=applied,state='allocated'
            where source=p->>'source' and reference=p->>'reference' and state='review';
        if not found then raise exception 'Receipt is no longer pending'; end if;
        update commerce.orders set allocated=allocated+applied where id=target returning allocated=total into strict paid;
        if paid then
            update commerce.orders set state='paid',paid_at=clock_timestamp() where id=target;
            insert into commerce.invoice_request(order_id) values(target);
            insert into commerce.notice(workspace,event_key,title,order_id)
                values((p->>'wid')::uuid,'paid-'||target,'Đã xác nhận đủ tiền',target) on conflict do nothing;
        end if;
        open p_result for select 'allocated'::text as state,paid as complete;
    end;
end $$;

create or replace procedure commerce.settlement_clock_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select clock_timestamp() as stamp;
end $$;

create or replace procedure commerce.settlement_activate_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare
        wid uuid := (p->>'wid')::uuid;
        target uuid := (p->>'id')::uuid;
        begins_at timestamptz := (p->>'start')::timestamptz;
        ends_at timestamptz := (p->>'end')::timestamptz;
        keep jsonb;
    begin
        if (p->>'change')::boolean then
            update commerce.workspace set plan=p->>'plan',ends=ends_at,unit_limit=(p->>'units')::int,seat_limit=(p->>'seats')::int where id=wid;
            select keep_units into keep from commerce.quote where id=(p->>'quote_id')::uuid;
            update commerce.unit u set read_only=keep is not null and not exists(
                select from jsonb_array_elements_text(keep) k where k=u.mst) where u.workspace=wid;
        else
            update commerce.workspace set plan=p->>'plan',begins=coalesce(begins,begins_at),ends=ends_at,
                anchor=(p->>'anchor')::int,unit_limit=(p->>'units')::int,seat_limit=(p->>'seats')::int where id=wid;
        end if;
        update commerce.orders set period_start=begins_at,period_end=ends_at where id=target;
        insert into commerce.notice(workspace,event_key,title,order_id)
            values(wid,'ready-'||target,p->>'title',target) on conflict do nothing;
        open p_result for select true as activated;
    end;
end $$;

create or replace procedure commerce.settlement_notices_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    with due as (select w.*,ceil(extract(epoch from (ends-now()))/86400)::int as days from commerce.workspace w where ends is not null)
            insert into commerce.notice(workspace,event_key,title,expected_end,order_id)
            select id,'renew-'||extract(epoch from ends)||'-'||days,
                case when days>0 then 'Gói còn '||days||' ngày. Kiểm tra đơn gia hạn.'
                     when days=0 then 'Gói đã đến hạn. Kiểm tra quyền ghi sổ và gia hạn.'
                     else 'Gói đã hết hạn '||abs(days)||' ngày. Kiểm tra quyền xuất dữ liệu và gia hạn.' end, ends,
                (select o.id from commerce.orders o where o.workspace=due.id and o.state='pending' and o.expires>now() order by o.accepted_at desc limit 1)
            from due where days in (15,7,1,-7,-greatest(0,(p->>'days')::int-7),-(p->>'days')::int) or (days=0 and ends<=now())
            on conflict do nothing;
    with gone as (update commerce.orders set state='expired' where state='pending' and allocated=0 and expires<=now() returning id,workspace)
            insert into commerce.notice(workspace,event_key,title,order_id) select workspace,'expired-'||id,'Đơn đã hết hạn thanh toán',id from gone
            on conflict do nothing;
    insert into commerce.notice(workspace,event_key,title,order_id)
            select workspace,'reminder-'||id,'Đơn sắp hết hạn thanh toán',id from commerce.orders o
            where state='pending' and allocated=0 and expires>now() and expires<=now()+interval '12 hours'
              and not exists(select 1 from commerce.payment_claim c where c.order_id=o.id)
            on conflict do nothing;
    insert into commerce.notice(workspace,event_key,title,order_id)
            select workspace,'activation-delay-'||id,'Đã nhận tiền, dịch vụ đang khởi tạo lâu hơn dự kiến',id from commerce.orders
            where state='paid' and period_start is null and paid_at<now()-interval '15 minutes'
              and (effective_at is null or effective_at<now()-interval '15 minutes')
            on conflict do nothing;
    open p_result for select true as checked;
end $$;

create or replace procedure commerce.settlement_pending_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select id from commerce.orders where state='paid' and period_start is null order by paid_at limit 100;
end $$;

create or replace procedure commerce.settlement_books_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select r.order_id from commerce.unit_request r join commerce.orders o on o.id=r.order_id
            where r.status='awaiting_payment' and o.state='paid' and o.period_start is not null limit 50;
end $$;

create or replace procedure commerce.settlement_allocated_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select order_id from commerce.receipt
    where source=p->>'source' and reference=p->>'reference' and state='allocated';
end $$;

revoke execute on procedure commerce.settlement_register_v1(text,refcursor),
    commerce.settlement_held_v1(text,refcursor),
    commerce.settlement_link_v1(text,refcursor),
    commerce.settlement_workspace_v1(text,refcursor),
    commerce.settlement_order_v1(text,refcursor),
    commerce.settlement_review_v1(text,refcursor),
    commerce.settlement_apply_v1(text,refcursor),
    commerce.settlement_clock_v1(text,refcursor),
    commerce.settlement_activate_v1(text,refcursor),
    commerce.settlement_notices_v1(text,refcursor),
    commerce.settlement_pending_v1(text,refcursor),
    commerce.settlement_books_v1(text,refcursor),
    commerce.settlement_allocated_v1(text,refcursor) from public;
commit;
