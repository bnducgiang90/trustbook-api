-- C172-C174. Units without a manager retain the historical chart-edit policy.
begin;
create or replace procedure portal_v2.onboarding_state_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    v_mst text := p_params::jsonb->>'mst';
    v_uid text := p_params::jsonb->>'uid';
begin
    open p_result for
    with marks as (select step from portal_v2.unit_onboarding where mst=v_mst)
            select
              (select count(*) from public.tbldmtaikhoan where mst=v_mst) as accounts,
              exists(select from public.tbldmtaikhoan where mst=v_mst and (coalesce(du_no_dau_ky,0)<>0 or coalesce(du_co_dau_ky,0)<>0))
                or exists(select from public.tbldmtaikhoan_chitiet where mst=v_mst and (coalesce(du_no_dau_ky,0)<>0 or coalesce(du_co_dau_ky,0)<>0))
                or exists(select from marks where step='balances') as balances,
              exists(select from public.tbldmkhachhang where mst=v_mst) or exists(select from public.tbldmnhacungcap where mst=v_mst)
                or exists(select from marks where step='partners') as partners,
              (select count(*) from portal_v2.unit_access where mst=v_mst)>1 or exists(select from marks where step='invite') as invite,
              exists(select from public.tblchungtu_hdr where mst=v_mst) or exists(select from marks where step='voucher') as voucher,
              exists(select from marks where step='hidden') as hidden,
              (select mode from portal_v2.unit_profile where mst=v_mst) as mode,
              not exists(select from portal_v2.unit_access where mst=v_mst and role='manager')
                or exists(select from portal_v2.unit_access where mst=v_mst and user_id=v_uid and role='manager') as manager;
end $$;

create or replace procedure portal_v2.onboarding_mark_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into portal_v2.unit_onboarding(mst,step,done_by) values(p->>'mst',p->>'step',p->>'uid')
    on conflict(mst,step) do nothing;
    call portal_v2.onboarding_state_v1(p_params,p_result);
end $$;

create or replace procedure portal_v2.onboarding_seed_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_uid text := p->>'uid';
    template_code text := p->>'template';
    added integer;
begin
    perform pg_advisory_xact_lock(hashtextextended('onboarding:'||v_mst,0));
    if exists(select from portal_v2.unit_access where mst=v_mst and role='manager')
       and not exists(select from portal_v2.unit_access where mst=v_mst and user_id=v_uid and role='manager') then
        open p_result for select 'manager' as error;
    elsif exists(select from public.tbldmtaikhoan where mst=v_mst) then
        open p_result for select 'exists' as error;
    elsif not exists(select from public.dm_template where code=template_code and state='published') then
        open p_result for select 'unavailable' as error;
    else
        insert into portal_v2.unit_profile(mst,mode) values(v_mst,'sme') on conflict(mst) do nothing;
        added := public.sp_seed_unit_catalog(v_mst,template_code,v_uid);
        open p_result for select added as added;
    end if;
end $$;
revoke execute on procedure portal_v2.onboarding_state_v1(text,refcursor), portal_v2.onboarding_mark_v1(text,refcursor),
    portal_v2.onboarding_seed_v1(text,refcursor) from public;
commit;
