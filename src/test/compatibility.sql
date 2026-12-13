-- Local schema-only fixture. Never install in application migrations.
\set ON_ERROR_STOP on
\getenv pw PURCHASE_TEST_PASSWORD
do $$ begin
 if current_database() not in ('trustbook_test','tb_fresh','tb_template') or inet_server_addr() is distinct from '127.0.0.1'::inet
    or inet_server_port() not in (56431,56432) or exists(select from public.k_users)
 then raise exception 'Expected an empty disposable local database'; end if;
end $$;
select to_regprocedure('public.sp_users_get_by_username(text,refcursor)') is null as use_stub \gset
\if :use_stub
create procedure public.sp_users_get_by_username(in p_params text,inout result refcursor)
language plpgsql as $$ begin
 open result for select u.u_id,u.username,u.email,u.fullname,u.hash_password,u.org_u_id,g.tax_code
 from k_users u join k_orgs g on g.u_id=u.org_u_id where u.username=p_params::jsonb->>'username';
end $$;
create procedure public.sp_cate_search(in p_params text,inout result refcursor)
language plpgsql as $$ begin raise exception 'No legacy catalog implementation in schema dump'; end $$;
\endif
\ir purchase-demo.sql
begin;
insert into tbldmnamtaichinh(mst,namtc,trang_thai) select mst,y,1 from purchase.unit cross join (values(2025),(2026)) v(y);
insert into purchase.period select mst,'2025-11-01',false from purchase.unit;
insert into tbldmtaikhoan(mst,sohieutk,sohieutk_cha,ten_tk,du_no_dau_ky,du_co_dau_ky,trang_thai)
select mst,code,parent,title,1000,0,1 from purchase.unit cross join
(values ('112',null,'Ngân hàng'),('1121','112','Tiền gửi'),('331',null,'Phải trả'),('152',null,'Vật tư'),('1331',null,'Thuế đầu vào')) v(code,parent,title);
insert into tbldmtaikhoan_chitiet(mst,sohieutk,ma_chitiet,ten_chitiet,du_no_dau_ky,du_co_dau_ky)
select mst,'1121','0001','Chi tiết thử',1000,0 from purchase.unit;
update tbldmvattu_hanghoa set trang_thai=1;
update tbldmkhachhang set trang_thai=1;
select setval('k_users_id_seq1',2),setval('k_orgs_id_seq1',1);
commit;
\if :use_stub
\ir compatibility-catalog.sql
\endif
