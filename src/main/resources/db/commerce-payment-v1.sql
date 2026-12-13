begin;

create or replace procedure commerce.payment_scope_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    if (p->>'write')::boolean then
        open p_result for select w.name,m.role from commerce.workspace w join commerce.membership m on w.id=m.workspace
            where w.id=(p->>'wid')::uuid and m.user_id=p->>'uid' for update of w,m;
    else
        open p_result for select w.name,m.role from commerce.workspace w join commerce.membership m on w.id=m.workspace
            where w.id=(p->>'wid')::uuid and m.user_id=p->>'uid';
    end if;
end $$;

create or replace procedure commerce.payment_order_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    if (p->>'write')::boolean then
        open p_result for select * from commerce.orders
            where id=(p->>'id')::uuid and workspace=(p->>'wid')::uuid for update;
    else
        open p_result for select * from commerce.orders
            where id=(p->>'id')::uuid and workspace=(p->>'wid')::uuid;
    end if;
end $$;

create or replace procedure commerce.payment_buyer_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select coalesce(nullif(fullname,''),email) as name,email
        from public.k_users where u_id=p->>'created_by';
end $$;

create or replace procedure commerce.payment_receipts_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select reference,allocated as amount,source_at,received_at from commerce.receipt
        where order_id=(p->>'id')::uuid and state='allocated' order by source_at;
end $$;

create or replace procedure commerce.payment_store_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.payment_file(id,sha256,name,content_type,size,content,uploaded_by,uploader_kind,workspace)
    values((p->>'id')::uuid,p->>'sha256',p->>'name',p->>'type',(p->>'size')::int,decode(p->>'data','base64'),
        p->>'uid',p->>'kind',(p->>'wid')::uuid);
    open p_result for select p->>'id' as id;
end $$;

create or replace procedure commerce.payment_claim_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.payment_claim(id,order_id,user_id,amount,paid_at,bank,file_id,ip,user_agent)
    values((p->>'claim')::uuid,(p->>'id')::uuid,p->>'uid',(p->>'amount')::bigint,(p->>'paidAt')::timestamptz,
        p->>'bank',(p->>'fileId')::uuid,p->>'ip',p->>'agent');
    update commerce.orders set state='confirming' where id=(p->>'id')::uuid and state='pending';
    insert into commerce.notice(workspace,event_key,title,order_id)
    values((p->>'wid')::uuid,'claim-'||(p->>'claim'),'Đã nhận thông tin chuyển khoản',(p->>'id')::uuid)
    on conflict do nothing;
    open p_result for select p->>'claim' as id,'confirming'::text as state;
end $$;

create or replace procedure commerce.payment_download_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
        select f.name,f.content_type,f.content,
          exists(select from commerce.staff where user_id=p->>'uid') as staff,
          f.uploader_kind='customer' and exists(select from commerce.membership
              where workspace=f.workspace and user_id=p->>'uid' and role in ('owner','billing')) as buyer
        from commerce.payment_file f where f.id=(p->>'id')::uuid;
end $$;

create or replace procedure commerce.payment_audit_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.ops_log(actor,action,ref,detail)
    values(p->>'uid','file.view',p->>'id',jsonb_build_object('name',p->>'name'));
    open p_result for select true as logged;
end $$;

revoke execute on procedure commerce.payment_scope_v1(text,refcursor),
    commerce.payment_order_v1(text,refcursor),
    commerce.payment_buyer_v1(text,refcursor),
    commerce.payment_receipts_v1(text,refcursor),
    commerce.payment_store_v1(text,refcursor),
    commerce.payment_claim_v1(text,refcursor),
    commerce.payment_download_v1(text,refcursor),
    commerce.payment_audit_v1(text,refcursor) from public;
commit;
