-- C181-C183, C193. Preserve the monthly close log and voucher snapshots.
begin;
create or replace procedure portal_v2.period_months_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    y integer := (p->>'year')::integer;
begin
    open p_result for
    select to_char(m,'YYYY-MM-DD') as month,l.locked_at,coalesce(nullif(u.fullname,''),u.email,u.username,l.locked_by) as locked_by,
        (select count(*) from public.tblchungtu_hdr h where h.mst=p->>'mst'
            and h.ngay_ct>=m and h.ngay_ct<m+interval '1 month') as vouchers
    from generate_series(make_date(y,1,1),make_date(y,12,1),interval '1 month') m
    left join portal_v2.period_lock l on l.mst=p->>'mst' and l.month=m::date
    left join public.k_users u on u.u_id=l.locked_by order by m;
end $$;

create or replace procedure portal_v2.period_log_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    select to_char(g.month,'YYYY-MM-DD') as month,g.action,g.reason,g.at,
        coalesce(nullif(u.fullname,''),u.email,u.username,g.actor) as actor
    from portal_v2.period_log g left join public.k_users u on u.u_id=g.actor
    where g.mst=p->>'mst' and extract(year from g.month)=(p->>'year')::int order by g.at desc limit 50;
end $$;

create or replace procedure portal_v2.period_change_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_uid text := p->>'uid';
    first_day date := date_trunc('month',(p->>'month')::date)::date;
    do_lock boolean := (p->>'locked')::boolean;
begin
    perform 1 from portal_v2.unit_access where mst=v_mst and user_id=v_uid and role='manager' for share;
    if not found then open p_result for select 'manager' as error; return; end if;
    if first_day is null or do_lock is null then raise exception 'Missing period or action'; end if;
    if do_lock then
        insert into portal_v2.period_lock(mst,month,locked_by) values(v_mst,first_day,v_uid) on conflict do nothing;
        if found then
            insert into portal_v2.period_log(mst,month,action,reason,actor) values(v_mst,first_day,'lock',p->>'reason',v_uid);
        end if;
    else
        delete from portal_v2.period_lock where mst=v_mst and month=first_day;
        if not found then open p_result for select 'open' as error; return; end if;
        insert into portal_v2.period_log(mst,month,action,reason,actor) values(v_mst,first_day,'unlock',p->>'reason',v_uid);
    end if;
    open p_result for select first_day::text as month,do_lock as locked;
end $$;

create or replace procedure portal_v2.voucher_history_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    select v.id,v.before as state,v.op as change,v.at as "changedAt",
        coalesce(nullif(u.fullname,''),u.email,u.username,v.actor) as "changedBy",false as current
    from portal_v2.voucher_history v
    left join lateral (select fullname,email,username from public.k_users k where k.username=v.actor or k.u_id=v.actor limit 1) u on true
    where v.mst=p->>'mst' and v.hdr_id=p->>'id'
    union all
    select null,jsonb_build_object('header',to_jsonb(h),'lines',coalesce((
        select jsonb_agg(to_jsonb(d) order by d.dong_ct,d.id) from public.tblchungtu_dtl_hachtoan d
        where d.mst=h.mst and d.hdr_id=h.id),'[]'::jsonb)),null,null,null,true
    from public.tblchungtu_hdr h where h.mst=p->>'mst' and h.id=p->>'id'
    order by id nulls last;
end $$;
revoke execute on procedure portal_v2.period_months_v1(text,refcursor), portal_v2.period_log_v1(text,refcursor),
    portal_v2.period_change_v1(text,refcursor), portal_v2.voucher_history_v1(text,refcursor) from public;
commit;
