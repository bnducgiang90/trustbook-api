-- C001-C004. JSON keys and error contract in docs/be-compatibility.md.
begin;
create or replace procedure purchase.assignments_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare v_actor text := p_params::jsonb->>'uid';
begin
    open p_result for
    select u.mst, u.name, m.reviewer, p.month::text as month, p.is_open
    from purchase.member m join purchase.unit u using(mst) join purchase.period p using(mst)
    where m.uid=v_actor and (not exists(select 1 from commerce.unit c where c.mst=u.mst)
      or exists(select 1 from portal_v2.unit_access a where a.user_id=m.uid and a.mst=u.mst)
      or exists(select 1 from public.k_users k join public.k_orgs g on g.u_id=k.org_u_id where k.u_id=m.uid and g.tax_code=u.mst))
    order by u.name,p.month desc;
end $$;

create or replace procedure purchase.workspace_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    v_actor text := p->>'uid';
    unit_id text := p->>'mst';
    first_day date := (p->>'month')::date;
    workspace_data jsonb;
begin
    workspace_data := purchase.workspace(v_actor,unit_id,first_day);
    open p_result for
    select workspace_data || jsonb_build_object('payments',coalesce((
        select jsonb_agg(jsonb_build_object('id',pay.id,'receipt',pay.receipt,'amount',pay.amount,
                    'day',pay.day::text,'header_id',pay.header_id,
                    'voucher_number',h.kyhieu_ct,'stt_gs',h.stt_gs) order by pay.created_at)
        from purchase.payment pay join purchase.receipt r on r.id=pay.receipt
        left join public.tblchungtu_hdr h on h.mst=r.mst and h.id=pay.header_id
        join purchase.member m on m.mst=r.mst
        where m.uid=v_actor and r.mst=unit_id and r.month=first_day
    ),'[]'::jsonb)) as data;
end $$;

create or replace procedure purchase.change_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select purchase.change_receipt(p->>'uid',p->>'username',p->>'mst',
        (p->>'month')::date,(p->>'id')::uuid,(p->>'version')::integer,p->>'action',
        p->'draft',p->>'reason') as version;
end $$;

create or replace procedure purchase.pay_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select purchase.pay(p->>'uid',p->>'mst',(p->>'month')::date,
        (p->>'id')::uuid,(p->>'paymentId')::uuid,(p->>'date')::date,(p->>'amount')::bigint,p->>'bank') as header;
end $$;

revoke execute on procedure purchase.assignments_v1(text,refcursor), purchase.workspace_v1(text,refcursor),
    purchase.change_v1(text,refcursor), purchase.pay_v1(text,refcursor) from public;
commit;

