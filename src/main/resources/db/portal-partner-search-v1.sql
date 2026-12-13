-- Only the server-supplied user scopes the cursor. See FEAT-PORTAL-L03-L04 §2.
begin;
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

    if p_input->>'table_code' = 'tbldmnhacungcap' then
        open p_result for
        select t.*, count(*) over()::int as total
        from public.tbldmnhacungcap t
        where t.mst = v_tenant
          and (v_status is null or t.trang_thai = v_status)
          and (v_term is null or coalesce(t.mst_kh_ncc,'') ilike v_term escape '\'
                              or coalesce(t.ten_congty,'') ilike v_term escape '\')
          and (v_tax is null or t.mst_kh_ncc ilike v_tax escape '\')
          and (v_name is null or t.ten_congty ilike v_name escape '\')
        order by t.id asc limit v_size offset v_offset;
    elsif p_input->>'table_code' = 'tbldmkhachhang' then
        open p_result for
        select t.*, count(*) over()::int as total
        from public.tbldmkhachhang t
        where t.mst = v_tenant
          and (v_status is null or t.trang_thai = v_status)
          and (v_term is null or coalesce(t.mst_kh_ncc,'') ilike v_term escape '\'
                              or coalesce(t.ten_congty,'') ilike v_term escape '\')
          and (v_tax is null or t.mst_kh_ncc ilike v_tax escape '\')
          and (v_name is null or t.ten_congty ilike v_name escape '\')
        order by t.id asc limit v_size offset v_offset;
    else
        raise exception 'Unsupported partner table';
    end if;
end $$;
revoke execute on procedure portal_v2.partner_search_v1(text,refcursor) from public;
commit;
