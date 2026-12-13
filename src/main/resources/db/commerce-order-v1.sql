begin;

create or replace procedure commerce.order_scope_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select w.*,m.role from commerce.workspace w join commerce.membership m on w.id=m.workspace
    where w.id=(p->>'wid')::uuid and m.user_id=p->>'uid' for update of w,m;
end $$;

create or replace procedure commerce.order_prior_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select * from commerce.orders where id=(p->>'requestId')::uuid
    and workspace=(p->>'wid')::uuid and created_by=p->>'uid';
end $$;

create or replace procedure commerce.order_recovery_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select exists(select from commerce.service_request where workspace=(p->>'wid')::uuid
    and kind='retention' and state<>'resolved') as pending;
end $$;

create or replace procedure commerce.order_offer_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select * from commerce.offer where enabled and plan=p->>'plan' and version=p->>'version'
    and terms_version=p->>'termsVersion' and effective_from<=now() and (effective_to is null or effective_to>now()) for share;
end $$;

create or replace procedure commerce.order_pending_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select id from commerce.orders where workspace=(p->>'wid')::uuid
    and (state in ('pending','confirming') or (state='paid' and period_start is null));
end $$;

create or replace procedure commerce.order_insertorder_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.orders(id,workspace,created_by,buyer_name,buyer_tax,address,email,plan,months,
        offer_version,terms_version,terms,monthly,discount,tax_label,tax,total,units,seats,bank_name,bank_account,
        beneficiary,transfer_code,kind,buyer_kind,phone)
    select (p->>'requestId')::uuid,(p->>'wid')::uuid,p->>'uid',p->>'buyer',p->>'taxCode',p->>'address',p->>'email',
        o.plan,(p->>'months')::int,o.version,o.terms_version,o.terms,o.monthly,(p->>'discount')::bigint,
        o.tax_label,(p->>'tax')::bigint,(p->>'total')::bigint,o.units,o.seats,o.bank_name,o.bank_account,
        o.beneficiary,p->>'code',p->>'kind',p->>'buyerKind',p->>'phone'
    from commerce.offer o where o.plan=p->>'plan' and o.version=p->>'version'
    on conflict(transfer_code) do nothing;
    open p_result for select found as inserted;
end $$;

create or replace procedure commerce.order_stamp_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.orders set expires=now()+((p->>'hours')::integer * interval '1 hour') where id=(p->>'id')::uuid;
    update commerce.orders o set bank_account_id=b.id,bank_bin=b.bin,bank_name=b.bank_name,bank_account=b.account_no,beneficiary=b.holder
        from commerce.bank_account b where b.state='active' and o.id=(p->>'id')::uuid;
    open p_result for select true as stamped;
end $$;

create or replace procedure commerce.order_finish_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.billing_profile(workspace,buyer_kind,buyer_name,buyer_tax,address,email,phone)
    values((p->>'wid')::uuid,p->>'buyerKind',p->>'buyer',p->>'taxCode',p->>'address',p->>'email',p->>'phone')
    on conflict(workspace) do update set buyer_kind=excluded.buyer_kind,buyer_name=excluded.buyer_name,buyer_tax=excluded.buyer_tax,
        address=excluded.address,email=excluded.email,phone=excluded.phone,updated_at=now();
    update commerce.orders n set replaces=(select prev.id from commerce.orders prev where prev.workspace=n.workspace
        and prev.state in ('cancelled','expired') and prev.accepted_at<n.accepted_at and not exists(
            select 1 from commerce.orders later where later.workspace=prev.workspace and later.accepted_at>prev.accepted_at
            and later.accepted_at<n.accepted_at) order by prev.accepted_at desc limit 1) where n.id=(p->>'requestId')::uuid;
    insert into commerce.notice(workspace,event_key,title,order_id)
    values((p->>'wid')::uuid,'order-'||(p->>'requestId'),'Đơn hàng đã tạo',(p->>'requestId')::uuid) on conflict do nothing;
    open p_result for select * from commerce.orders where id=(p->>'requestId')::uuid;
end $$;

create or replace procedure commerce.order_parent_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.unit where workspace=(p->>'wid')::uuid
    and mst=p->>'parent' and structure in ('company','group','subsidiary');
end $$;

create or replace procedure commerce.order_books_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select k.k_name from public.k_orgs k join portal_v2.unit_access a on a.mst=k.tax_code
    join public.tbldmnamtaichinh y on y.mst=k.tax_code and y.namtc=(p->>'year')::integer
    where a.user_id=p->>'uid' and a.role='manager' and k.tax_code=p->>'mst';
end $$;

create or replace procedure commerce.order_count_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select count(*) as units from commerce.unit where workspace=(p->>'wid')::uuid;
end $$;

create or replace procedure commerce.order_setup_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.unit(mst,workspace,opened,mode,name,structure,parent_mst)
    values(p->>'mst',(p->>'wid')::uuid,(p->>'opened')::date,p->>'mode',p->>'name',p->>'structure',p->>'parent')
    on conflict do nothing;
    if not found then
        open p_result for select false as linked;
        return;
    end if;
    if p->>'mode'<>'household' then
        insert into purchase.unit(mst,name) values(p->>'mst',p->>'name') on conflict do nothing;
        insert into purchase.member(uid,mst,reviewer) values(p->>'uid',p->>'mst',false) on conflict do nothing;
        insert into purchase.period(mst,month) values(p->>'mst',date_trunc('month',(p->>'opened')::date)::date) on conflict do nothing;
    end if;
    open p_result for select true as linked;
end $$;

revoke execute on procedure commerce.order_scope_v1(text,refcursor),
    commerce.order_prior_v1(text,refcursor),
    commerce.order_recovery_v1(text,refcursor),
    commerce.order_offer_v1(text,refcursor),
    commerce.order_pending_v1(text,refcursor),
    commerce.order_insertorder_v1(text,refcursor),
    commerce.order_stamp_v1(text,refcursor),
    commerce.order_finish_v1(text,refcursor),
    commerce.order_parent_v1(text,refcursor),
    commerce.order_books_v1(text,refcursor),
    commerce.order_count_v1(text,refcursor),
    commerce.order_setup_v1(text,refcursor) from public;
commit;
