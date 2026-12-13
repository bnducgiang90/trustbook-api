-- Personal work items. Keep payload as text for JSON.parse in the existing Vue client.
begin;
create or replace procedure portal_v2.work_list_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    select item_id::text as id, title, work_date::text as date, details::text as payload, version
    from portal_v2.work_item
    where mst=p->>'mst' and owner_id=p->>'owner' and category=p->>'category'
    order by work_date desc, updated_at desc, item_id;
end $$;

create or replace procedure portal_v2.work_save_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    with input(mst,owner_id,category,item_id,title,work_date,details,version) as (
        values (p->>'mst',p->>'owner',p->>'category',(p->>'id')::uuid,p->>'title',
                (p->>'date')::date,p->'details',(p->>'version')::integer)
    ), inserted as (
        insert into portal_v2.work_item(mst,owner_id,category,item_id,title,work_date,details)
        select mst,owner_id,category,item_id,title,work_date,details from input where version=0
        on conflict do nothing returning *
    ), updated as (
        update portal_v2.work_item w set title=i.title,work_date=i.work_date,details=i.details,
            version=w.version+1,updated_at=now() from input i
        where (w.mst,w.owner_id,w.category,w.item_id,w.version)=(i.mst,i.owner_id,i.category,i.item_id,i.version)
        returning w.*
    )
    select item_id::text as id, title, work_date::text as date, details::text as payload, version
    from (select * from inserted union all select * from updated) saved;
end $$;

create or replace procedure portal_v2.work_remove_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    with removed as (
        delete from portal_v2.work_item
        where mst=p->>'mst' and owner_id=p->>'owner' and category=p->>'category'
          and item_id=(p->>'id')::uuid and version=(p->>'version')::integer
        returning item_id
    )
    select item_id from removed;
end $$;

revoke execute on procedure portal_v2.work_list_v1(text,refcursor), portal_v2.work_save_v1(text,refcursor),
    portal_v2.work_remove_v1(text,refcursor) from public;
commit;
