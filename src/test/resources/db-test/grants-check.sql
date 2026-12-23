-- Run while connected AS THE APPLICATION ROLE, after grants.sql was applied for it.
-- Every statement below must be refused for lack of privilege. Nothing is changed: a statement
-- that is wrongly allowed is rolled back and reported.
--
--   psql -v ON_ERROR_STOP=1 -h localhost -p 5433 -U <app role> -d trustbook_agent_test \
--        -f src/test/resources/db-test/grants-check.sql
\set ON_ERROR_STOP on
\encoding UTF8

do $$
declare
    statement text;
    wrong text[] := '{}';
    checked integer := 0;
    target text;
begin
    if current_database() not in ('trustbook_test', 'trustbook_agent_test') then
        raise exception 'Chỉ chạy trên DB test, không phải %', current_database();
    end if;
    if exists (select from pg_roles where rolname = current_user and (rolsuper or rolcreaterole or rolcreatedb)) then
        raise exception 'Role % có quyền quản trị, không phải role ứng dụng', current_user;
    end if;
    if exists (select from pg_class c join pg_namespace n on n.oid = c.relnamespace
               where n.nspname in ('public', 'portal_v2', 'purchase', 'commerce') and pg_has_role(current_user, c.relowner, 'member')) then
        raise exception 'Role % sở hữu (hoặc là thành viên của chủ sở hữu) bảng trong DB', current_user;
    end if;

    create temporary table denied_statement(sql text) on commit drop;
    -- Evidence and money records.
    foreach target in array array['commerce.ops_log', 'commerce.invoice_amendment', 'commerce.handover', 'commerce.payment_file',
        'commerce.payment_entry_file', 'commerce.invoice_file', 'portal_v2.access_log', 'portal_v2.year_log', 'portal_v2.period_log',
        'portal_v2.opening_log', 'portal_v2.voucher_history', 'portal_v2.voucher_number_registry'] loop
        insert into denied_statement values ('delete from ' || target || ' where false');
        insert into denied_statement
            select format('update %s set %I = %I where false', target, attname, attname)
            from pg_attribute where attrelid = target::regclass and attnum > 0 and not attisdropped order by attnum limit 1;
    end loop;
    foreach target in array array['commerce.receipt', 'commerce.payment_entry', 'commerce.payment_claim', 'commerce.refund',
        'commerce.bank_account', 'commerce.trial', 'portal_v2.voucher_counter', 'portal_v2.voucher_setting',
        'portal_v2.voucher_kind'] loop
        insert into denied_statement values ('delete from ' || target || ' where false');
    end loop;
    insert into denied_statement values
        ('insert into portal_v2.voucher_kind select * from portal_v2.voucher_kind where false'),
        ('update portal_v2.voucher_kind set ' || (select quote_ident(attname) || ' = ' || quote_ident(attname) from pg_attribute
            where attrelid = 'portal_v2.voucher_kind'::regclass and attnum = 1) || ' where false');
    -- Accounting tables: nothing is ever deleted, and posted money cannot be rewritten.
    insert into denied_statement
        select 'delete from public.' || quote_ident(t) || ' where false'
        from unnest(array['k_orgs', 'k_users', 'tbldmnamtaichinh', 'tblchungtu_hdr', 'tblchungtu_dtl_hachtoan',
            'tblchungtu_dtl_nhapvattu', 'tblchungtu_dtl_hoadon', 'tblchungtu_dtl_hoadon_banra', 'tblgiaodich_taikhoan',
            'tblgiaodich_vattu', 'tblgiaodich_ngoaite', 'tbldmcanbo_141', 'tbldmkhachhang', 'tbldmnhacungcap',
            'tbldmtaikhoan', 'tbldmtaikhoan_chitiet', 'tbldmvattu_hanghoa']) t;
    insert into denied_statement
        select format('update public.tblchungtu_dtl_hoadon_banra set %I = %I where false', c, c)
        from unnest(array['tien_hang', 'thue', 'tongtien', 'ngay_ct', 'mst', 'hdr_id']) c;
    insert into denied_statement
        select format('update public.%I set mst = mst where false', t)
        from unnest(array['tblchungtu_dtl_xuatvattu', 'tblchungtu_dtl_tangtaisan', 'tblchungtu_dtl_giamtaisan',
            'tblchungtu_dtl_khaohao', 'tblgiaodich_ngoaite']) t;
    -- One partner catalogue (FEAT-PARTNER-MERGE-01): the old catalogues are read only, nothing is deleted.
    insert into denied_statement values
        ('insert into public.tbldmkhachhang select * from public.tbldmkhachhang where false'),
        ('update public.tbldmkhachhang set ten_congty = ten_congty where false'),
        ('insert into public.tbldmnhacungcap select * from public.tbldmnhacungcap where false'),
        ('update public.tbldmnhacungcap set ten_congty = ten_congty where false'),
        ('delete from public.tblkhachhang_nhacungcap where false'),
        ('update portal_v2.partner_alias set partner_id = partner_id where false'),
        ('delete from portal_v2.partner_alias where false'),
        ('delete from portal_v2.partner_merge where false');
    -- No schema changes.
    insert into denied_statement values
        ('truncate public.tblchungtu_hdr'),
        ('create table public.grants_probe(i int)'),
        ('create table portal_v2.grants_probe(i int)'),
        ('alter table public.tblchungtu_hdr add column grants_probe int'),
        ('create role grants_probe');

    for statement in select sql from denied_statement loop
        checked := checked + 1;
        begin
            execute statement;
            raise exception 'allowed';
        exception
            when insufficient_privilege then null;
            when others then wrong := wrong || (statement || ' -> ' || sqlerrm);
        end;
    end loop;

    if cardinality(wrong) > 0 then
        raise exception E'% / % lệnh không bị từ chối đúng:\n%', cardinality(wrong), checked, array_to_string(wrong, E'\n');
    end if;
    raise notice '% lệnh đều bị từ chối vì thiếu quyền (role %)', checked, current_user;
end $$;
