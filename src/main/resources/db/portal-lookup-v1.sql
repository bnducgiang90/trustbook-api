-- Preserve text representations of the two opening balances.
begin;

create or replace procedure portal_v2.lookup_accounts_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    select sohieutk, ten_tk, sohieutk_cha, trang_thai,
                       du_no_dau_ky::text, du_co_dau_ky::text,
                       portal_v2.account_detail_source(a.mst,a.sohieutk) is not null as requires_detail,
                       portal_v2.account_detail_source(a.mst,a.sohieutk) as detail_source
                from public.tbldmtaikhoan a
                where mst = p->>'mst'
                order by sohieutk;
end $$;

create or replace procedure portal_v2.lookup_details_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    select ma_chitiet, ten_chitiet, du_no_dau_ky::text, du_co_dau_ky::text
                from public.tbldmtaikhoan_chitiet
                where mst = p->>'mst' and sohieutk = p->>'code'
                order by ma_chitiet;
end $$;

revoke execute on procedure portal_v2.lookup_accounts_v1(text,refcursor),
    portal_v2.lookup_details_v1(text,refcursor) from public;
commit;
