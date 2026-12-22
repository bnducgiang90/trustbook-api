-- Preserve text representations of the two opening balances.
begin;

create or replace procedure portal_v2.lookup_accounts_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    select sohieutk, ten_tk, sohieutk_cha, trang_thai,
                       du_no_dau_ky::text, du_co_dau_ky::text,
                       d.source is not null as requires_detail,
                       case d.source when 'employee' then 'account_detail' else d.source end as detail_source,
                       case when d.source='employee' then 'employee' end as detail_kind
                from public.tbldmtaikhoan a
                cross join lateral (select portal_v2.account_detail_source(a.mst,a.sohieutk) as source) d
                where a.mst = p->>'mst'
                order by sohieutk;
end $$;

create or replace procedure portal_v2.lookup_details_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    -- Advances are tracked per employee, kept in their own catalog with the same response fields.
    if p->>'code' like '141%' then
        open p_result for
        select ma_vattu as ma_chitiet, ten_vattu as ten_chitiet, du_no_dauky::text as du_no_dau_ky,
            null::text as du_co_dau_ky
        from public.tbldmcanbo_141
        where mst = p->>'mst' and coalesce(trang_thai,1) = 1
        order by ma_vattu;
        return;
    end if;
    open p_result for
    select ma_chitiet, ten_chitiet, du_no_dau_ky::text, du_co_dau_ky::text
                from public.tbldmtaikhoan_chitiet
                where mst = p->>'mst' and sohieutk = p->>'code'
                order by ma_chitiet;
end $$;

revoke execute on procedure portal_v2.lookup_accounts_v1(text,refcursor),
    portal_v2.lookup_details_v1(text,refcursor) from public;
commit;
