-- Seven closed catalog mappings. No client-supplied identifiers or SQL fragments.
begin;
-- The partner a code of an import file means, or null when the code names nobody. Old files carry old codes.
create or replace function portal_v2.partner_import_code(p_mst text, p_catalog text, p_code text)
returns text language sql stable as $$
    select coalesce(k.gop_vao, k.id)::text from public.tblkhachhang_nhacungcap k
    where k.mst = p_mst and k.id = coalesce(
        (select a.partner_id from portal_v2.partner_alias a where a.mst = p_mst and a.old_id = p_code
           and a.source = case p_catalog when 'customers' then 'customer' when 'suppliers' then 'supplier' end),
        (select x.id::text from public.tblkhachhang_nhacungcap x where x.mst = p_mst and upper(x.id) = upper(p_code)
         order by (x.id = p_code) desc, x.id limit 1))
$$;

create or replace function portal_v2.partner_copy(p_from text, p_to text, p_actor text)
returns jsonb language plpgsql as $$
declare
    s public.tblkhachhang_nhacungcap;
    have public.tblkhachhang_nhacungcap;
    v_before text[] := array(select id::text from public.tblkhachhang_nhacungcap where mst = p_to and gop_vao is null);
    v_code text;
    v_customers integer := 0;
    v_suppliers integer := 0;
begin
    for s in select * from public.tblkhachhang_nhacungcap where mst = p_from and gop_vao is null order by id loop
        -- Only partners the book had before this copy count: two partners of the source stay two.
        select * into have from public.tblkhachhang_nhacungcap t where t.mst = p_to and t.id = any(v_before)
            and case when coalesce(s.mst_kh_ncc, '') not in ('', '-') then t.mst_kh_ncc = s.mst_kh_ncc
                     else coalesce(t.mst_kh_ncc, '') in ('', '-')
                          and portal_v2.partner_name_key(t.ten_congty) = portal_v2.partner_name_key(s.ten_congty) end
            order by ((t.khach_hang or not s.khach_hang) and (t.nha_cungcap or not s.nha_cungcap)) is true desc, t.id limit 1;
        if found then
            if (s.khach_hang and have.khach_hang is not true) or (s.nha_cungcap and have.nha_cungcap is not true) then
                update public.tblkhachhang_nhacungcap set khach_hang = coalesce(khach_hang, false) or coalesce(s.khach_hang, false),
                    nha_cungcap = coalesce(nha_cungcap, false) or coalesce(s.nha_cungcap, false),
                    version = version + 1, updated_by = coalesce(p_actor, 'copy'), updated_at = now() where mst = p_to and id = have.id;
                v_customers := v_customers + case when s.khach_hang and have.khach_hang is not true then 1 else 0 end;
                v_suppliers := v_suppliers + case when s.nha_cungcap and have.nha_cungcap is not true then 1 else 0 end;
            end if;
            continue;
        end if;
        v_code := s.id;
        if portal_v2.partner_code_taken(p_to, v_code) then
            v_code := portal_v2.partner_code(portal_v2.partner_last_number(p_to) + 1);
        end if;
        insert into public.tblkhachhang_nhacungcap(id, mst, mst_kh_ncc, ten_congty, dia_chi, huyen, tinh, dien_thoai,
            ten_giamdoc, ten_ketoan, linh_vuc_kd, khach_hang, nha_cungcap, tai_khoan, ngan_hang, cap, email, trang_thai,
            updated_by, updated_at)
        values (v_code, p_to, s.mst_kh_ncc, s.ten_congty, s.dia_chi, s.huyen, s.tinh, s.dien_thoai, s.ten_giamdoc,
            s.ten_ketoan, s.linh_vuc_kd, s.khach_hang, s.nha_cungcap, s.tai_khoan, s.ngan_hang, s.cap, s.email,
            s.trang_thai, coalesce(p_actor, 'copy'), now());
        v_customers := v_customers + case when s.khach_hang then 1 else 0 end;
        v_suppliers := v_suppliers + case when s.nha_cungcap then 1 else 0 end;
    end loop;
    return jsonb_build_object('customers', v_customers, 'suppliers', v_suppliers);
end $$;
revoke execute on function portal_v2.partner_import_code(text,text,text), portal_v2.partner_copy(text,text,text) from public;

create or replace procedure portal_v2.catalog_export_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    
begin
    case p->>'catalog'
    when 'accounts' then open p_result for select sohieutk,ten_tk,ten_tk_ta,du_no_dau_ky,du_co_dau_ky
        from public.tbldmtaikhoan where mst=book order by sohieutk;
    when 'account-details' then open p_result for select sohieutk,ma_chitiet,ten_chitiet,du_no_dau_ky,du_co_dau_ky
        from public.tbldmtaikhoan_chitiet where mst=book order by sohieutk,ma_chitiet;
    -- The three partner files read the common catalogue (FEAT-PARTNER-MERGE-01).
    when 'customers' then open p_result for select id,mst_kh_ncc,ten_congty,dia_chi,tinh,dien_thoai,ten_giamdoc,tai_khoan,ngan_hang
        from public.tblkhachhang_nhacungcap where mst=book and gop_vao is null and khach_hang order by id;
    when 'suppliers' then open p_result for select id,mst_kh_ncc,ten_congty,dia_chi,tinh,dien_thoai,ten_giamdoc,tai_khoan,ngan_hang
        from public.tblkhachhang_nhacungcap where mst=book and gop_vao is null and nha_cungcap order by id;
    when 'partners' then open p_result for select id,mst_kh_ncc,ten_congty,dia_chi,tinh,dien_thoai,ten_giamdoc,tai_khoan,ngan_hang,
            case when khach_hang and nha_cungcap then 'Khách hàng / Nhà cung cấp'
                 when nha_cungcap then 'Nhà cung cấp' else 'Khách hàng' end as vai_tro
        from public.tblkhachhang_nhacungcap where mst=book and gop_vao is null order by id;
    when 'warehouses' then open p_result for select sohieutk,ma_kho,ten_kho
        from public.tbldmkhohang where mst=book order by sohieutk,ma_kho;
    when 'materials' then open p_result for select sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky
        from public.tbldmvattu_hanghoa where mst=book order by sohieutk,ma_kho,ma_nhom,ma_vattu;
    when 'assets' then open p_result for select sohieutk,ma_kho,ma_nhom,ma_taisan,ten_taisan,dvt,to_char(ngaylap_the,'YYYY-MM-DD') as ngaylap_the,nguyengia,haomon_luyke,so_nam_phanbo,taikhoan_phanbo
        from public.tbldmtaisan where mst=book order by sohieutk,ma_kho,ma_nhom,ma_taisan;
    else raise exception 'Unknown catalog';
    end case;
end $$;

create or replace procedure portal_v2.catalog_existing_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    
begin
    case p->>'catalog'
    when 'accounts' then
        perform pg_advisory_xact_lock(hashtext('catalog-import:'||book||':tbldmtaikhoan'));
        open p_result for select sohieutk from public.tbldmtaikhoan where mst=book;
    when 'account-details' then
        perform pg_advisory_xact_lock(hashtext('catalog-import:'||book||':tbldmtaikhoan_chitiet'));
        open p_result for select sohieutk,ma_chitiet from public.tbldmtaikhoan_chitiet where mst=book;
    when 'customers', 'suppliers', 'partners' then
        perform portal_v2.partner_lock(book);
        -- usable: the row of the file updates that partner. Otherwise the code is taken and cannot name a new one.
        open p_result for select c.id, portal_v2.partner_import_code(book, p->>'catalog', c.id) is not null as usable
            from (select id::text as id from public.tblkhachhang_nhacungcap where mst=book
                  union select old_id from portal_v2.partner_alias where mst=book) c;
    when 'warehouses' then
        perform pg_advisory_xact_lock(hashtext('catalog-import:'||book||':tbldmkhohang'));
        open p_result for select sohieutk,ma_kho from public.tbldmkhohang where mst=book;
    when 'materials' then
        perform pg_advisory_xact_lock(hashtext('catalog-import:'||book||':tbldmvattu_hanghoa'));
        open p_result for select sohieutk,ma_kho,ma_nhom,ma_vattu from public.tbldmvattu_hanghoa where mst=book;
    when 'assets' then
        perform pg_advisory_xact_lock(hashtext('catalog-import:'||book||':tbldmtaisan'));
        open p_result for select sohieutk,ma_kho,ma_nhom,ma_taisan from public.tbldmtaisan where mst=book;
    else raise exception 'Unknown catalog';
    end case;
end $$;

create or replace procedure portal_v2.catalog_references_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    
begin
    open p_result for select sohieutk,null::text as warehouse from public.tbldmtaikhoan where mst=book
    union all select sohieutk,upper(ma_kho) from public.tbldmkhohang where mst=book and ma_kho is not null;
end $$;

create or replace procedure portal_v2.catalog_write_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    r jsonb; seq bigint := floor(extract(epoch from clock_timestamp())*1000);
begin
    if p->>'catalog' in ('materials','assets') then
        insert into public.tbldmnhomhang(mst,sohieutk,ma_kho,ma_nhom,ten_nhom,trang_thai,created_at,created_by)
        select book,x->>'sohieutk',x->>'ma_kho',x->>'ma_nhom','Nhóm '||(x->>'ma_nhom'),1,now(),p->>'username'
        from jsonb_array_elements(p->'rows') x on conflict do nothing;
    end if;
    for r in select value from jsonb_array_elements(p->'rows') with ordinality
        order by case when p->>'catalog'='accounts' then length(value->>'sohieutk') end,ordinality loop
        if coalesce((r->>'_existing')::boolean,false) and not (p->>'update')::boolean then continue; end if;
        case p->>'catalog'
        when 'accounts' then
            if (r->>'_existing')::boolean then
                update public.tbldmtaikhoan set ten_tk=coalesce(r->>'ten_tk',ten_tk), ten_tk_ta=coalesce(r->>'ten_tk_ta',ten_tk_ta), du_no_dau_ky=coalesce((r->>'du_no_dau_ky')::numeric,du_no_dau_ky), du_co_dau_ky=coalesce((r->>'du_co_dau_ky')::numeric,du_co_dau_ky), sohieutk_cha=coalesce(r->>'sohieutk_cha',sohieutk_cha)
                where mst=book and sohieutk=r->>'sohieutk';
            else
                insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,ten_tk_ta,du_no_dau_ky,du_co_dau_ky,sohieutk_cha,trang_thai,co_chitiet,su_dung,tk_vattu_hanghoa,chitiet_doituong,cap_chitet)
                values(book,r->>'sohieutk',r->>'ten_tk',r->>'ten_tk_ta',coalesce((r->>'du_no_dau_ky')::numeric,0),coalesce((r->>'du_co_dau_ky')::numeric,0),r->>'sohieutk_cha',1,0,1,0,0,0);
            end if;
        when 'account-details' then
            if (r->>'_existing')::boolean then
                update public.tbldmtaikhoan_chitiet set ten_chitiet=coalesce(r->>'ten_chitiet',ten_chitiet), du_no_dau_ky=coalesce((r->>'du_no_dau_ky')::numeric,du_no_dau_ky), du_co_dau_ky=coalesce((r->>'du_co_dau_ky')::numeric,du_co_dau_ky)
                where mst=book and sohieutk=r->>'sohieutk' and ma_chitiet=r->>'ma_chitiet';
            else
                insert into public.tbldmtaikhoan_chitiet(mst,sohieutk,ma_chitiet,ten_chitiet,du_no_dau_ky,du_co_dau_ky,trang_thai,su_dung)
                values(book,r->>'sohieutk',r->>'ma_chitiet',r->>'ten_chitiet',coalesce((r->>'du_no_dau_ky')::numeric,0),coalesce((r->>'du_co_dau_ky')::numeric,0),1,true);
            end if;
        when 'customers', 'suppliers', 'partners' then
            if (r->>'_existing')::boolean then
                update public.tblkhachhang_nhacungcap set mst_kh_ncc=coalesce(r->>'mst_kh_ncc',mst_kh_ncc), ten_congty=coalesce(r->>'ten_congty',ten_congty), dia_chi=coalesce(r->>'dia_chi',dia_chi), tinh=coalesce(r->>'tinh',tinh), dien_thoai=coalesce(r->>'dien_thoai',dien_thoai), ten_giamdoc=coalesce(r->>'ten_giamdoc',ten_giamdoc), tai_khoan=coalesce(r->>'tai_khoan',tai_khoan), ngan_hang=coalesce(r->>'ngan_hang',ngan_hang),
                    khach_hang=coalesce((r->>'khach_hang')::boolean,khach_hang) or p->>'catalog'='customers',
                    nha_cungcap=coalesce((r->>'nha_cungcap')::boolean,nha_cungcap) or p->>'catalog'='suppliers',
                    version=version+1, updated_by=coalesce(who,'import'), updated_at=now()
                where mst=book and id=portal_v2.partner_import_code(book,p->>'catalog',r->>'id');
            else
                if r->>'id' is null then
                    r := r || jsonb_build_object('id', portal_v2.partner_code(portal_v2.partner_last_number(book)+1));
                end if;
                insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,dia_chi,tinh,dien_thoai,ten_giamdoc,tai_khoan,ngan_hang,khach_hang,nha_cungcap,trang_thai,updated_by,updated_at)
                values(book,r->>'id',r->>'mst_kh_ncc',r->>'ten_congty',r->>'dia_chi',r->>'tinh',r->>'dien_thoai',r->>'ten_giamdoc',r->>'tai_khoan',r->>'ngan_hang',
                    coalesce((r->>'khach_hang')::boolean,false) or p->>'catalog'='customers',
                    coalesce((r->>'nha_cungcap')::boolean,false) or p->>'catalog'='suppliers',1,coalesce(who,'import'),now());
            end if;
        when 'warehouses' then
            if (r->>'_existing')::boolean then
                update public.tbldmkhohang set ten_kho=coalesce(r->>'ten_kho',ten_kho)
                where mst=book and sohieutk=r->>'sohieutk' and ma_kho=r->>'ma_kho';
            else
                insert into public.tbldmkhohang(mst,sohieutk,ma_kho,ten_kho,created_at,trang_thai,created_by)
                values(book,r->>'sohieutk',r->>'ma_kho',r->>'ten_kho',now(),1,p->>'username');
            end if;
        when 'materials' then
            if (r->>'_existing')::boolean then
                update public.tbldmvattu_hanghoa set ten_vattu=coalesce(r->>'ten_vattu',ten_vattu), dvt=coalesce(r->>'dvt',dvt), luong_dau_ky=coalesce((r->>'luong_dau_ky')::numeric,luong_dau_ky), gia_tri_dau_ky=coalesce((r->>'gia_tri_dau_ky')::numeric,gia_tri_dau_ky)
                where mst=book and sohieutk=r->>'sohieutk' and ma_kho=r->>'ma_kho' and ma_nhom=r->>'ma_nhom' and ma_vattu=r->>'ma_vattu';
            else
                insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,trang_thai)
                values(book,r->>'sohieutk',r->>'ma_kho',r->>'ma_nhom',r->>'ma_vattu',r->>'ten_vattu',r->>'dvt',(r->>'luong_dau_ky')::numeric,(r->>'gia_tri_dau_ky')::numeric,1);
            end if;
        when 'assets' then
            if (r->>'_existing')::boolean then
                update public.tbldmtaisan set ten_taisan=coalesce(r->>'ten_taisan',ten_taisan), dvt=coalesce(r->>'dvt',dvt), ngaylap_the=coalesce((r->>'ngaylap_the')::timestamp,ngaylap_the), nguyengia=coalesce((r->>'nguyengia')::numeric,nguyengia), haomon_luyke=coalesce((r->>'haomon_luyke')::numeric,haomon_luyke), so_nam_phanbo=coalesce((r->>'so_nam_phanbo')::numeric,so_nam_phanbo), taikhoan_phanbo=coalesce(r->>'taikhoan_phanbo',taikhoan_phanbo)
                where mst=book and sohieutk=r->>'sohieutk' and ma_kho=r->>'ma_kho' and ma_nhom=r->>'ma_nhom' and ma_taisan=r->>'ma_taisan';
            else
                insert into public.tbldmtaisan(mst,sohieutk,ma_kho,ma_nhom,ma_taisan,ten_taisan,dvt,ngaylap_the,nguyengia,haomon_luyke,so_nam_phanbo,taikhoan_phanbo,trang_thai)
                values(book,r->>'sohieutk',r->>'ma_kho',r->>'ma_nhom',r->>'ma_taisan',r->>'ten_taisan',r->>'dvt',(r->>'ngaylap_the')::timestamp,(r->>'nguyengia')::numeric,(r->>'haomon_luyke')::numeric,(r->>'so_nam_phanbo')::numeric,r->>'taikhoan_phanbo',1);
            end if;
    else raise exception 'Unknown catalog';
    end case;
    end loop;
    open p_result for select true as written;
end $$;

create or replace procedure portal_v2.catalog_sources_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    
begin
    open p_result for select a.mst,k.k_name as name from portal_v2.unit_access a join public.k_orgs k on k.tax_code=a.mst
            where a.user_id=who and a.role='manager' and a.mst<>book order by k.k_name;
end $$;

create or replace procedure portal_v2.catalog_copy_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    src text := p->>'from'; n int; counts jsonb := '{}'::jsonb;
begin
    case p->>'group'
    when 'accounts' then
        insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,ten_tk_ta,sohieutk_cha,cap_chitet,chitiet_doituong,tk_vattu_hanghoa,
                          phieu_thu,phieu_chi,phieu_nhap,phieu_xuat,ban_hang,ngan_hang,tien_luong,khau_hao,gia_thanh,luu_chuyen_nb,tinh_gia_von,
                          chung_tu_khac,ngoai_bang,su_dung,co_chitiet,trang_thai,du_no_dau_ky,du_co_dau_ky)
                        select book,sohieutk,ten_tk,ten_tk_ta,sohieutk_cha,cap_chitet,chitiet_doituong,tk_vattu_hanghoa,
                          phieu_thu,phieu_chi,phieu_nhap,phieu_xuat,ban_hang,ngan_hang,tien_luong,khau_hao,gia_thanh,luu_chuyen_nb,tinh_gia_von,
                          chung_tu_khac,ngoai_bang,su_dung,co_chitiet,trang_thai,0,0
                        from public.tbldmtaikhoan where mst=src order by length(sohieutk),sohieutk
                        on conflict (mst,sohieutk) do nothing;
        get diagnostics n = row_count;
        counts := counts||jsonb_build_object('accounts',n);
        insert into public.tbldmtaikhoan_chitiet(mst,sohieutk,ma_chitiet,ten_chitiet,su_dung,trang_thai,du_no_dau_ky,du_co_dau_ky)
                        select book,c.sohieutk,c.ma_chitiet,c.ten_chitiet,c.su_dung,c.trang_thai,0,0 from public.tbldmtaikhoan_chitiet c
                        where c.mst=src and exists(select from public.tbldmtaikhoan a where a.mst=book and a.sohieutk=c.sohieutk)
                        on conflict (mst,sohieutk,ma_chitiet) do nothing;
        get diagnostics n = row_count;
        counts := counts||jsonb_build_object('accountDetails',n);
    when 'partners' then
        -- Openings are not copied. A partner the book already has, by tax code or by name without one, is skipped.
        perform portal_v2.partner_lock(book);
        counts := portal_v2.partner_copy(src, book, coalesce(who,'copy'));
    when 'materials' then
        insert into public.tbldmkhohang(mst,sohieutk,ma_kho,ten_kho,trang_thai,created_at,created_by)
                        select book,w.sohieutk,w.ma_kho,w.ten_kho,w.trang_thai,now(),coalesce(p->>'username','copy') from public.tbldmkhohang w
                        where w.mst=src and exists(select from public.tbldmtaikhoan a where a.mst=book and a.sohieutk=w.sohieutk)
                        on conflict (mst,sohieutk,ma_kho) do nothing;
        get diagnostics n = row_count;
        counts := counts||jsonb_build_object('warehouses',n);
        insert into public.tbldmnhomhang(mst,sohieutk,ma_kho,ma_nhom,ten_nhom,trang_thai,created_at,created_by)
                        select book,g.sohieutk,g.ma_kho,g.ma_nhom,g.ten_nhom,g.trang_thai,now(),coalesce(p->>'username','copy') from public.tbldmnhomhang g
                        where g.mst=src and exists(select from public.tbldmkhohang w where w.mst=book and w.sohieutk=g.sohieutk and w.ma_kho=g.ma_kho)
                        on conflict (mst,sohieutk,ma_kho,ma_nhom) do nothing;
        get diagnostics n = row_count;
        counts := counts||jsonb_build_object('groups',n);
        insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,he_so_quy_doi,ma_don_vi_quy_doi,
                          vi_tri_luu_tru,trang_thai)
                        select book,v.sohieutk,v.ma_kho,v.ma_nhom,v.ma_vattu,v.ten_vattu,v.dvt,v.he_so_quy_doi,v.ma_don_vi_quy_doi,v.vi_tri_luu_tru,v.trang_thai
                        from public.tbldmvattu_hanghoa v where v.mst=src
                        and exists(select from public.tbldmnhomhang g where g.mst=book and g.sohieutk=v.sohieutk and g.ma_kho=v.ma_kho and g.ma_nhom=v.ma_nhom)
                        on conflict (mst,sohieutk,ma_kho,ma_nhom,ma_vattu) do nothing;
        get diagnostics n = row_count;
        counts := counts||jsonb_build_object('materials',n);
    else raise exception 'Unknown catalog';
    end case;
    open p_result for select counts as result;
end $$;

create or replace procedure portal_v2.catalog_template_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    
begin
    open p_result for select coalesce((select catalog_template from portal_v2.unit_profile where mst=book),'TT99-2026') as template;
end $$;

create or replace procedure portal_v2.catalog_missing_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    
begin
    open p_result for select t.sohieutk,t.ten_tk,t.sohieutk_cha from public.dm_template_account t
            where t.template=p->>'template' and not exists(select from public.tbldmtaikhoan a where a.mst=book and a.sohieutk=t.sohieutk)
            order by t.ordinal,t.sohieutk;
end $$;

create or replace procedure portal_v2.catalog_add_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    n integer;
begin
    with recursive chosen(code) as (
              select t.sohieutk from public.dm_template_account t where t.template=p->>'template' and t.sohieutk = any(array(select jsonb_array_elements_text(p->'codes'))::text[])
              union select t.sohieutk_cha from chosen c join public.dm_template_account t on t.template=p->>'template' and t.sohieutk=c.code
              where t.sohieutk_cha is not null)
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,sohieutk_cha,cap_chitet,chitiet_doituong,tk_vattu_hanghoa,co_chitiet,su_dung,trang_thai,du_no_dau_ky,du_co_dau_ky)
            select book,t.sohieutk,t.ten_tk,t.sohieutk_cha,t.cap_chitet,t.chitiet_doituong,t.tk_vattu_hanghoa,0,1,1,0,0
            from public.dm_template_account t where t.template=p->>'template' and t.sohieutk in (select code from chosen)
            order by length(t.sohieutk),t.ordinal
            on conflict (mst,sohieutk) do nothing;
    get diagnostics n = row_count;
    open p_result for select n as added;
end $$;

revoke execute on procedure portal_v2.catalog_export_v1(text,refcursor),
    portal_v2.catalog_existing_v1(text,refcursor),
    portal_v2.catalog_references_v1(text,refcursor),
    portal_v2.catalog_write_v1(text,refcursor),
    portal_v2.catalog_sources_v1(text,refcursor),
    portal_v2.catalog_copy_v1(text,refcursor),
    portal_v2.catalog_template_v1(text,refcursor),
    portal_v2.catalog_missing_v1(text,refcursor),
    portal_v2.catalog_add_v1(text,refcursor) from public;
commit;
