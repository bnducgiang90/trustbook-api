-- Opening balances. Scope is bound by the service, never read from uploaded rows.
begin;

create or replace procedure portal_v2.opening_state_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := (p->>'year')::integer;
    
begin
    open p_result for select
        exists(select from portal_v2.unit_access where mst=book and user_id=who and role='manager') as manager,
        coalesce((select min(namtc) from public.tbldmnamtaichinh where mst=book),fy) as year,
        (select min(ngay_nhap_so_du)::date::text from public.tblthongtindoanhnghiep where mst=book) as "openingDate",
        l.mst is not null as locked,l.locked_at as "lockedAt",
        coalesce(nullif(u.fullname,''),u.email,u.username,l.locked_by) as "lockedBy"
    from (values(book)) b(mst) left join portal_v2.opening_lock l on l.mst=b.mst
    left join public.k_users u on u.u_id=l.locked_by;
end $$;

create or replace procedure portal_v2.opening_rows_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := (p->>'year')::integer;
    
begin
    case p->>'tab'
    when 'chart' then open p_result for
        select a.sohieutk as account,a.ten_tk as name,nullif(btrim(a.sohieutk_cha),'') as parent,
                   coalesce(a.du_no_dau_ky,0) as debit,coalesce(a.du_co_dau_ky,0) as credit,
                   not exists(select from public.tbldmtaikhoan c where c.mst=a.mst and nullif(btrim(c.sohieutk_cha),'')=a.sohieutk) as leaf,
                   coalesce(a.chitiet_doituong,0)=1 or coalesce(a.co_chitiet,0)=1 as detail,coalesce(a.tk_vattu_hanghoa,0)=1 as stock
            from public.tbldmtaikhoan a where a.mst=book order by a.sohieutk;
    when 'accounts' then open p_result for
        select a.sohieutk as account,a.ten_tk as name,coalesce(a.du_no_dau_ky,0) as debit,coalesce(a.du_co_dau_ky,0) as credit
                from public.tbldmtaikhoan a where a.mst=book
                  and not exists(select from public.tbldmtaikhoan c where c.mst=a.mst and nullif(btrim(c.sohieutk_cha),'')=a.sohieutk)
                order by a.sohieutk;
    when 'details' then open p_result for
        select sohieutk as account,ma_chitiet as code,ten_chitiet as name,coalesce(du_no_dau_ky,0) as debit,coalesce(du_co_dau_ky,0) as credit
                from public.tbldmtaikhoan_chitiet where mst=book order by sohieutk,ma_chitiet limit 5000;
    when 'stock' then open p_result for
        select ma_vattu as code,ten_vattu as name,ma_kho as warehouse,sohieutk as account,dvt as unit,
                       coalesce(luong_dau_ky,0) as quantity,coalesce(gia_tri_dau_ky,0) as amount
                from public.tbldmvattu_hanghoa where mst=book and (nam=fy or nam is null) order by ma_kho,ma_vattu limit 5000;
    when 'assets' then open p_result for
        select ma_taisan as code,ten_taisan as name,sohieutk as account,coalesce(nguyengia,0) as cost,coalesce(haomon_luyke,0) as depreciation
                from public.tbldmtaisan where mst=book order by ma_taisan limit 5000;
    when 'totals' then open p_result for
        select coalesce(sum(coalesce(du_no_dau_ky,0)),0) as d,coalesce(sum(coalesce(du_co_dau_ky,0)),0) as c from public.tbldmtaikhoan a where a.mst=book
              and not exists(select from public.tbldmtaikhoan x where x.mst=a.mst and nullif(btrim(x.sohieutk_cha),'')=a.sohieutk);
    when 'partners' then open p_result for
        select d.sohieutk as account,sum(coalesce(d.du_no_dau_ky,0)) as dd,sum(coalesce(d.du_co_dau_ky,0)) as dc,
                   coalesce(max(a.du_no_dau_ky),0) as ad,coalesce(max(a.du_co_dau_ky),0) as ac
            from public.tbldmtaikhoan_chitiet d left join public.tbldmtaikhoan a on a.mst=d.mst and a.sohieutk=d.sohieutk
            where d.mst=book group by d.sohieutk
            having sum(coalesce(d.du_no_dau_ky,0))<>coalesce(max(a.du_no_dau_ky),0) or sum(coalesce(d.du_co_dau_ky,0))<>coalesce(max(a.du_co_dau_ky),0)
            order by 1;
    when 'inventory' then open p_result for
        select v.sohieutk as account,sum(coalesce(v.gia_tri_dau_ky,0)) as stock,
                   coalesce(max(a.du_no_dau_ky),0)-coalesce(max(a.du_co_dau_ky),0) as book
            from public.tbldmvattu_hanghoa v left join public.tbldmtaikhoan a on a.mst=v.mst and a.sohieutk=v.sohieutk
            where v.mst=book and (v.nam=fy or v.nam is null) group by v.sohieutk
            having sum(coalesce(v.gia_tri_dau_ky,0))<>coalesce(max(a.du_no_dau_ky),0)-coalesce(max(a.du_co_dau_ky),0)
            order by 1;
    when 'equipment' then open p_result for
        select t.sohieutk as account,sum(coalesce(t.nguyengia,0)) as cost,coalesce(max(a.du_no_dau_ky),0) as book
            from public.tbldmtaisan t left join public.tbldmtaikhoan a on a.mst=t.mst and a.sohieutk=t.sohieutk
            where t.mst=book group by t.sohieutk having sum(coalesce(t.nguyengia,0))<>coalesce(max(a.du_no_dau_ky),0) order by 1;
    when 'wear' then open p_result for
        select (select coalesce(sum(coalesce(haomon_luyke,0)),0) from public.tbldmtaisan where mst=book) as assets,
                   (select coalesce(sum(coalesce(du_co_dau_ky,0)-coalesce(du_no_dau_ky,0)),0) from public.tbldmtaikhoan a where a.mst=book and a.sohieutk like '214%'
                      and not exists(select from public.tbldmtaikhoan x where x.mst=a.mst and nullif(btrim(x.sohieutk_cha),'')=a.sohieutk)) as book;
    when 'log' then open p_result for
        select g.action,g.reason,g.at,coalesce(nullif(u.fullname,''),u.email,u.username,g.actor) as actor
            from portal_v2.opening_log g left join public.k_users u on u.u_id=g.actor where g.mst=book order by g.at desc limit 20;
    else raise exception 'Unsupported opening tab';
    end case;
end $$;

create or replace procedure portal_v2.opening_counts_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := (p->>'year')::integer;
    
begin
    if p->>'tab'='stock' then
        open p_result for select ma_vattu as code,ma_kho as warehouse,count(*) as n
            from public.tbldmvattu_hanghoa where mst=book and (nam=fy or nam is null) group by ma_vattu,ma_kho;
    else
        open p_result for select ma_taisan as code,count(*) as n from public.tbldmtaisan where mst=book group by ma_taisan;
    end if;
end $$;

create or replace procedure portal_v2.opening_rollup_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := (p->>'year')::integer;
    
begin
    perform pg_advisory_xact_lock(hashtext('opening:'||book));
    with recursive acc as (
              select sohieutk as code,nullif(btrim(sohieutk_cha),'') as parent,coalesce(du_no_dau_ky,0) as d,coalesce(du_co_dau_ky,0) as c
              from public.tbldmtaikhoan where mst=book
            ), leaf as (select * from acc a where not exists(select from acc b where b.parent=a.code)),
            up(code,anc,d,c,depth) as (
              select code,parent,d,c,1 from leaf where parent is not null
              union all select u.code,a.parent,u.d,u.c,u.depth+1 from up u join acc a on a.code=u.anc where a.parent is not null and u.depth<20
            ), sums as (select anc,sum(d) as d,sum(c) as c from up group by anc)
            update public.tbldmtaikhoan t set du_no_dau_ky=coalesce(s.d,0),du_co_dau_ky=coalesce(s.c,0)
            from acc a left join sums s on s.anc=a.code
            where t.mst=book and t.sohieutk=a.code and exists(select from acc b where b.parent=a.code)
              and (coalesce(t.du_no_dau_ky,0)<>coalesce(s.d,0) or coalesce(t.du_co_dau_ky,0)<>coalesce(s.c,0));
    open p_result for select true as ok;
end $$;

create or replace procedure portal_v2.opening_save_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := (p->>'year')::integer;
    r jsonb; x numeric; y numeric;
begin
    perform pg_advisory_xact_lock(hashtext('opening:'||book));
    if exists(select from portal_v2.opening_lock where mst=book) then
        open p_result for select 'locked' as error; return;
    end if;
    for r in select value from jsonb_array_elements(p->'rows') loop
        x := (r->>'x')::numeric;
        y := (r->>'y')::numeric;
        case p->>'tab'
        when 'accounts' then
            update public.tbldmtaikhoan set du_no_dau_ky=x,du_co_dau_ky=y where mst=book and sohieutk=r->>'account';
        when 'details' then
            insert into public.tbldmtaikhoan_chitiet(mst,sohieutk,ma_chitiet,ten_chitiet,du_no_dau_ky,du_co_dau_ky,su_dung,trang_thai)
            values(book,r->>'account',r->>'code',nullif(r->>'name',''),x,y,true,1)
            on conflict(mst,sohieutk,ma_chitiet) do update set du_no_dau_ky=excluded.du_no_dau_ky,du_co_dau_ky=excluded.du_co_dau_ky,
                ten_chitiet=coalesce(excluded.ten_chitiet,public.tbldmtaikhoan_chitiet.ten_chitiet);
        when 'stock' then
            update public.tbldmvattu_hanghoa set luong_dau_ky=x,gia_tri_dau_ky=y,nam=fy
            where mst=book and ma_vattu=r->>'code' and ma_kho=r->>'warehouse' and (nam=fy or nam is null);
        when 'assets' then
            update public.tbldmtaisan set nguyengia=x,haomon_luyke=y,giatri_conlai=x-y where mst=book and ma_taisan=r->>'code';
        else raise exception 'Unsupported opening tab';
        end case;
    end loop;
    open p_result for select true as ok;
end $$;

create or replace procedure portal_v2.opening_change_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := (p->>'year')::integer;
    
begin
    if not exists(select from portal_v2.unit_access where mst=book and user_id=who and role='manager' for share) then
        raise sqlstate 'V0403' using message='Chỉ quản trị đơn vị thực hiện được thao tác này.';
    end if;
    if (p->>'locked')::boolean then
        insert into portal_v2.opening_lock(mst,locked_by) values(book,who) on conflict do nothing;
        if found then insert into portal_v2.opening_log(mst,action,actor) values(book,'lock',who); end if;
    else
        delete from portal_v2.opening_lock where mst=book;
        if not found then open p_result for select 'open' as error; return; end if;
        insert into portal_v2.opening_log(mst,action,reason,actor) values(book,'unlock',p->>'reason',who);
    end if;
    open p_result for select (p->>'locked')::boolean as locked;
end $$;

revoke execute on procedure portal_v2.opening_state_v1(text,refcursor),
    portal_v2.opening_rows_v1(text,refcursor),
    portal_v2.opening_counts_v1(text,refcursor),
    portal_v2.opening_rollup_v1(text,refcursor),
    portal_v2.opening_save_v1(text,refcursor),
    portal_v2.opening_change_v1(text,refcursor) from public;
commit;
