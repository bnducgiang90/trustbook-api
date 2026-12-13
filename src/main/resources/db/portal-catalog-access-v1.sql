begin;
create or replace procedure portal_v2.chart_access_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select (not exists(select from portal_v2.unit_access where mst=p->>'mst' and role='manager')
        or exists(select from portal_v2.unit_access where mst=p->>'mst' and user_id=p->>'uid' and role='manager')) as allowed;
end $$;

create or replace procedure portal_v2.asset_taken_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select exists(select from public.tbldmtaisan where mst=p->>'mst'
        and upper(btrim(ma_taisan))=upper(btrim(p->>'code')) and trang_thai=1) as taken;
end $$;
revoke execute on procedure portal_v2.chart_access_v1(text,refcursor), portal_v2.asset_taken_v1(text,refcursor) from public;
commit;
