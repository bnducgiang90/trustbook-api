-- C169-C171. Limit before muting, preserving the original source priority on ties.
begin;
create or replace procedure portal_v2.notice_list_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare who text := p_params::jsonb->>'uid';
begin
    open p_result for
    with service_items as (
        select n.workspace,n.title,n.order_id,n.created_at,
            n.event_key like 'book-%' or n.event_key like 'unit-%' as book
        from commerce.notice n join commerce.membership m on m.workspace=n.workspace and m.user_id=who
        where n.created_at>now()-interval '90 days' order by n.created_at desc limit 40
    ), changes as (
        select l.mst,l.action,l.at,coalesce(k.k_name,l.mst) as unit,
            case l.old_role when 'manager' then 'quản trị đơn vị' when 'accountant' then 'kế toán' else 'chưa có quyền' end as previous,
            case l.new_role when 'manager' then 'quản trị đơn vị' when 'accountant' then 'kế toán' else '' end as following_role
        from portal_v2.access_log l left join public.k_orgs k on k.tax_code=l.mst
        where l.target=who and l.actor<>l.target and l.at>now()-interval '90 days' order by l.at desc limit 20
    ), returned as (
        select v.mst,v.title,coalesce(k.k_name,v.mst) as unit,
            coalesce((v.history->-1->>'at')::timestamptz,v.day::timestamptz) as at
        from portal_v2.voucher_review v left join public.k_orgs k on k.tax_code=v.mst
        where v.author=who and v.state='returned' order by 4 desc limit 20
    ), notices(priority,category,title,at,link) as (
        select 1,case when book then 'books' else 'service' end,coalesce(title,''),created_at,
            '/portal/service?workspace='||workspace||case when book then '&tab=units'
                when order_id is not null then '&order='||order_id else '' end from service_items
        union all
        select 2,'access',unit||': '||case action when 'revoke' then 'Thu hồi quyền '||previous
            when 'transfer' then 'Được chuyển quyền quản trị đơn vị'
            else 'Đổi từ '||previous||' sang '||following_role end,at,'/portal/units' from changes
        union all
        select 3,'vouchers',coalesce(k.k_name,v.mst)||': '||count(*)||' chứng từ chờ bạn duyệt',
            max(coalesce((v.history->-1->>'at')::timestamptz,v.day::timestamptz)),
            '/portal/voucher-reviews?unit='||v.mst
        from portal_v2.voucher_review v join purchase.member m on m.mst=v.mst and m.uid=who and m.reviewer
        left join public.k_orgs k on k.tax_code=v.mst
        where v.state='pending' and v.author<>m.uid group by v.mst,k.k_name
        union all
        select 4,'vouchers',unit||': chứng từ '||title||' bị trả lại',at,'/portal/voucher-reviews?unit='||mst from returned
    ), latest as (
        select * from notices order by at desc,priority limit 50
    )
    select to_jsonb(coalesce(s.muted,'{}'::text[])) as muted,n.category,n.title,n.at,n.link,
        n.at>coalesce(s.read_until,'epoch'::timestamptz) as unread
    from (values(who)) as account(uid)
    left join portal_v2.notice_state s on s.user_id=account.uid
    left join latest n on not (n.category=any(coalesce(s.muted,'{}'::text[])))
    order by n.at desc,n.priority;
end $$;

create or replace procedure portal_v2.notice_read_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    insert into portal_v2.notice_state(user_id,read_until) values(p_params::jsonb->>'uid',now())
    on conflict(user_id) do update set read_until=excluded.read_until,updated_at=now();
    open p_result for select true as read;
end $$;

create or replace procedure portal_v2.notice_mute_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into portal_v2.notice_state(user_id,muted)
    values(p->>'uid',array(select jsonb_array_elements_text(p->'groups')))
    on conflict(user_id) do update set muted=excluded.muted,updated_at=now();
    open p_result for select p->'groups' as muted;
end $$;
revoke execute on procedure portal_v2.notice_list_v1(text,refcursor), portal_v2.notice_read_v1(text,refcursor),
    portal_v2.notice_mute_v1(text,refcursor) from public;
commit;
