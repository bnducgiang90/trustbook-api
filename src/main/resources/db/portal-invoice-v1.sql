-- C150, C164-C166, C168. The service holds the source row lock across intake and statistics.
begin;
create or replace procedure portal_v2.connection_list_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for
    select id::text,title,expires_at::date::text as expiry,last_received::text,received,
        case when revoked then 'Đã thu hồi' when expires_at<=now() then 'Hết hạn' else 'Đang nhận' end status
    from portal_v2.invoice_connection where mst=p_params::jsonb->>'mst' order by title,id;
end $$;

create or replace procedure portal_v2.connection_create_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    with created as (
        insert into portal_v2.invoice_connection(id,mst,title,digest,owner_id,expires_at)
        select (p->>'id')::uuid,a.mst,p->>'title',p->>'digest',a.user_id,now()+(p->>'days')::int*interval '1 day'
        from portal_v2.unit_access a where a.mst=p->>'mst' and a.user_id=p->>'uid' and a.role='manager'
        returning id
    ) select id from created;
end $$;

create or replace procedure portal_v2.connection_revoke_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    with changed as (
        update portal_v2.invoice_connection c set revoked=true from portal_v2.unit_access a
        where a.mst=p->>'mst' and a.user_id=p->>'uid' and a.role='manager'
            and c.mst=a.mst and c.id=(p->>'id')::uuid returning c.id
    ) select id from changed;
end $$;

create or replace procedure portal_v2.connection_lock_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for select id::text,mst from portal_v2.invoice_connection
        where digest=p_params::jsonb->>'digest' and not revoked and expires_at>now() for update;
end $$;

create or replace procedure portal_v2.invoice_receive_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    inserted boolean;
    identical boolean;
begin
    insert into portal_v2.invoice_inbox(mst,imported_by,seller,buyer,form,series,number,invoice_date,partner,net,tax,gross,currency,lines)
    values(p->>'mst',p->>'uid',p->>'seller',p->>'buyer',p->>'form',p->>'series',p->>'number',
        (p->>'date')::date,p->>'partner',(p->>'net')::numeric,(p->>'tax')::numeric,
        (p->>'gross')::numeric,p->>'currency',p->'lines') on conflict do nothing;
    inserted := found;
    -- A separate statement sees a concurrent insert after the unique-index wait.
    if not inserted then
        select exists (
            select from portal_v2.invoice_inbox
            where (mst,seller,buyer,form,series,number,invoice_date,partner,net,tax,gross,currency,lines)
                is not distinct from (p->>'mst',p->>'seller',p->>'buyer',p->>'form',p->>'series',p->>'number',
                    (p->>'date')::date,p->>'partner',(p->>'net')::numeric,(p->>'tax')::numeric,
                    (p->>'gross')::numeric,p->>'currency',p->'lines')
        ) into identical;
    end if;
    open p_result for select inserted as created where inserted or identical;
end $$;

create or replace procedure portal_v2.connection_count_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update portal_v2.invoice_connection set received=received+(p->>'increment')::int,last_received=clock_timestamp()
    where id=(p->>'id')::uuid;
    if not found then raise exception 'Invoice connection update failed'; end if;
    open p_result for select true as updated;
end $$;

revoke execute on procedure portal_v2.connection_list_v1(text,refcursor), portal_v2.connection_create_v1(text,refcursor),
    portal_v2.connection_revoke_v1(text,refcursor), portal_v2.connection_lock_v1(text,refcursor),
    portal_v2.invoice_receive_v1(text,refcursor), portal_v2.connection_count_v1(text,refcursor) from public;
commit;
