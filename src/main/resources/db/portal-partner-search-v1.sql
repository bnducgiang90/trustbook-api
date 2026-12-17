-- Only the server-supplied user scopes the cursor. See FEAT-PORTAL-L03-L04 §2.
begin;
-- The patterns arrive already escaped for ILIKE.
create or replace function portal_v2.partner_matches(p_mst text, p_role text, p_status int, p_term text, p_tax text, p_name text)
returns setof public.tblkhachhang_nhacungcap language sql stable as $$
    select t.* from public.tblkhachhang_nhacungcap t
    where t.mst = p_mst and t.gop_vao is null
      and (p_role is null or (p_role = 'customer' and t.khach_hang) or (p_role = 'supplier' and t.nha_cungcap))
      and (p_status is null or t.trang_thai = p_status)
      and (p_term is null or coalesce(t.mst_kh_ncc,'') ilike p_term escape '\'
           or coalesce(t.ten_congty,'') ilike p_term escape '\' or t.id ilike p_term escape '\'
           or exists (select 1 from portal_v2.partner_alias a
                      join public.tblkhachhang_nhacungcap m on m.mst = a.mst and m.id = a.partner_id
                      where a.mst = t.mst and coalesce(m.gop_vao, m.id) = t.id and a.old_id ilike p_term escape '\')
           or exists (select 1 from public.tblkhachhang_nhacungcap m
                      where m.mst = t.mst and m.gop_vao = t.id and m.id ilike p_term escape '\'))
      and (p_tax is null or t.mst_kh_ncc ilike p_tax escape '\')
      and (p_name is null or t.ten_congty ilike p_name escape '\')
$$;
create or replace procedure portal_v2.partner_search_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p_input jsonb := p_params::jsonb;
    v_tenant text := nullif(p_input #>> '{user,tax_code}', '');
    v_term text := coalesce(nullif(trim(p_input->>'keyword'),''), nullif(trim(p_input->>'search'),''));
    v_tax text := nullif(trim(p_input->>'mst_kh_ncc'),'');
    v_name text := nullif(trim(p_input->>'ten_congty'),'');
    v_status int;
    v_page_raw text := trim(p_input->>'page');
    v_size_raw text := coalesce(nullif(trim(p_input->>'pageSize'),''), trim(p_input->>'size'));
    v_page int := 1;
    v_size int := 10;
    v_offset bigint;
    v_table text;
    v_role text;
begin
    if trim(coalesce(p_input->>'trang_thai','')) in ('0','1') then
        v_status := trim(p_input->>'trang_thai')::int;
    end if;
    if v_page_raw ~ '^\d+$' then
        v_page := greatest(1, least(left('0' || ltrim(v_page_raw,'0'),12)::bigint,2147483647))::int;
    end if;
    if v_size_raw ~ '^\d+$' then
        v_size := greatest(1, least(left('0' || ltrim(v_size_raw,'0'),5)::int,500));
    end if;
    v_offset := (v_page - 1)::bigint * v_size;

    if v_term is null and v_tax = v_name then
        v_term := v_tax;
    end if;
    if v_term is not null then
        v_tax := null;
        v_name := null;
    end if;
    v_term := '%' || replace(replace(replace(v_term, '\', '\\'), '%', '\%'), '_', '\_') || '%';
    v_tax := '%' || replace(replace(replace(v_tax, '\', '\\'), '%', '\%'), '_', '\_') || '%';
    v_name := '%' || replace(replace(replace(v_name, '\', '\\'), '%', '\%'), '_', '\_') || '%';

    v_table := lower(coalesce(p_input->>'table_code', ''));
    if v_table not in ('tbldmkhachhang', 'tbldmnhacungcap', 'tblkhachhang_nhacungcap') then
        raise exception 'Unsupported partner table';
    end if;
    v_role := case v_table when 'tbldmkhachhang' then 'customer' when 'tbldmnhacungcap' then 'supplier'
                           else nullif(p_input->>'role', '') end;

    -- One catalogue for the three table codes (FEAT-PARTNER-MERGE-01). Merged partners never show; their codes and
    -- the codes of the two old catalogues still find the partner they became.
    if v_table = 'tblkhachhang_nhacungcap' then
        open p_result for
        select t.mst, t.id, t.mst_kh_ncc, t.ten_congty, t.du_no, t.du_co, t.du_no_ncc, t.du_co_ncc, t.dia_chi, t.huyen,
            t.tinh, t.dien_thoai, t.ten_giamdoc, t.ten_ketoan, t.linh_vuc_kd, t.khach_hang, t.nha_cungcap, t.tai_khoan,
            t.ngan_hang, t.cap, t.trang_thai, t.email, t.version, count(*) over()::int as total
        from portal_v2.partner_matches(v_tenant, v_role, v_status, v_term, v_tax, v_name) t
        order by t.id asc limit v_size offset v_offset;
    else
        open p_result for
        select t.mst, t.id, t.mst_kh_ncc, t.ten_congty,
            case when v_table = 'tbldmnhacungcap' then t.du_no_ncc else t.du_no end as du_no,
            case when v_table = 'tbldmnhacungcap' then t.du_co_ncc else t.du_co end as du_co,
            t.dia_chi, t.huyen, t.tinh, t.dien_thoai, t.ten_giamdoc, t.ten_ketoan, t.linh_vuc_kd, t.khach_hang,
            t.nha_cungcap, t.tai_khoan, t.ngan_hang, t.cap, t.trang_thai, t.email, count(*) over()::int as total
        from portal_v2.partner_matches(v_tenant, v_role, v_status, v_term, v_tax, v_name) t
        order by t.id asc limit v_size offset v_offset;
    end if;
end $$;
revoke execute on function portal_v2.partner_matches(text,text,int,text,text,text) from public;
revoke execute on procedure portal_v2.partner_search_v1(text,refcursor) from public;
commit;
