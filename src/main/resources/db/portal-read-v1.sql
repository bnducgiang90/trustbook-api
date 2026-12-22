-- BE-02a. Only server-defined query and sort fragments. All values are bound with USING.
begin;
create or replace procedure portal_v2.read_view_v1(in p_params text, inout p_result refcursor)
language plpgsql as $proc$
declare
    p jsonb := p_params::jsonb;
    source_sql text;
    sort_sql text;
begin
    case p->>'view'
    when 'DASHBOARD' then
        source_sql := $view$
            select (select count(*) from public.tblchungtu_hdr where mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1) as documents,
             (select count(*) from public.tbldmtaikhoan where mst=s.mst) as accounts,
             (select count(*) from public.tblkhachhang_nhacungcap where mst=s.mst and gop_vao is null and khach_hang) as customers,
             (select count(*) from public.tblkhachhang_nhacungcap where mst=s.mst and gop_vao is null and nha_cungcap) as suppliers,
             (select count(distinct hdr_id) from public.tblgiaodich_taikhoan where mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1) as linked_documents,
             (select sum(du_co_ncc)::text from public.tblkhachhang_nhacungcap where mst=s.mst and gop_vao is null) as supplier_credit,
             (select sum(amount)::text from (
                  select o.amount from portal_v2.item_opening o
                  where o.mst=s.mst and o.year=extract(year from s.start_date)::int and o.confirmed
                  union all
                  select x.gia_tri_dau_ky from public.tbldmvattu_hanghoa x
                  where x.mst=s.mst and x.nam=extract(year from s.start_date)::int
                    and not exists (select from portal_v2.item_legacy_map m
                        where m.mst=x.mst and m.legacy_warehouse=x.ma_kho and m.legacy_code=x.ma_vattu
                          and m.legacy_group=coalesce(x.ma_nhom,'') and m.legacy_account=btrim(x.sohieutk)
                          and m.legacy_year=x.nam)) opening) as stock_opening
             from scope s
        $view$;
        sort_sql := 'documents';
    when 'UNITS' then
        source_sql := $view$
            select tax_code code, k_name name, address, phone, email from public.k_orgs, scope s where tax_code=s.mst
        $view$;
        sort_sql := 'code';
    when 'PARTNER_BANKS' then
        source_sql := $view$
            select partner,code,name,is_default::text as is_default,active::text as active from (
                select distinct on (partner, code) partner,code,name,is_default,active
                from scope s cross join lateral (
                    select b.partner_tax_code partner,b.account_number code,b.bank_name name,
                           b.is_default,b.updated_at,1 priority,b.active
                    from portal_v2.partner_bank_account b where b.mst=s.mst
                    union all
                    select btrim(c.mst_kh_ncc),btrim(c.tai_khoan),coalesce(btrim(c.ngan_hang),''),true,null,2,true
                    from public.tblkhachhang_nhacungcap c where c.mst=s.mst and coalesce(c.trang_thai,1)=1
                ) u
                where nullif(btrim(partner),'') is not null and nullif(btrim(code),'') is not null
                  and (s.ref='' or partner=btrim(s.ref))
                order by partner,code,priority asc,is_default desc,(nullif(name,'') is null) asc,updated_at desc nulls last
            ) chosen cross join scope f where chosen.active or f.status='all'
        $view$;
        sort_sql := 'partner, is_default desc, code';
    when 'PARTNERS' then
        source_sql := $view$
            with partner as (
              select p.* from public.tblkhachhang_nhacungcap p, scope s where p.mst=s.mst and p.gop_vao is null
            ), earlier as (
              -- Old codes of the two old catalogues and codes of merged partners, so a search still finds them.
              select k.partner, string_agg(distinct k.code, ', ' order by k.code) as codes from (
                select coalesce(m.gop_vao,m.id) as partner, a.old_id as code from scope s
                  join portal_v2.partner_alias a on a.mst=s.mst
                  join public.tblkhachhang_nhacungcap m on m.mst=a.mst and m.id=a.partner_id
                union all
                select m.gop_vao, m.id from public.tblkhachhang_nhacungcap m, scope s where m.mst=s.mst and m.gop_vao is not null
              ) k where k.code<>k.partner group by k.partner
            )
            select case when p.khach_hang and p.nha_cungcap then 'Khách hàng / Nhà cung cấp'
                when p.nha_cungcap then 'Nhà cung cấp' else 'Khách hàng' end kind,
              p.mst_kh_ncc code, p.ten_congty name,
              case when p.khach_hang then p.id::text end customer_id, case when p.nha_cungcap then p.id::text end supplier_id,
              case when p.nha_cungcap then p.ten_congty end supplier_name, p.dia_chi address, p.dien_thoai phone,
              case when p.khach_hang then p.du_no::text end customer_debit,
              case when p.khach_hang then p.du_co::text end customer_credit,
              case when p.nha_cungcap then p.du_no_ncc::text end supplier_debit,
              case when p.nha_cungcap then p.du_co_ncc::text end supplier_credit,
              coalesce(card.account,pb.account_number) bank_account,
              case when card.account is not null then coalesce(btrim(p.ngan_hang),'') else pb.bank_name end bank,
              nullif(btrim(p.email),'') email,
              p.id::text partner_code, coalesce(p.khach_hang,false) is_customer, coalesce(p.nha_cungcap,false) is_supplier,
              coalesce(p.trang_thai,1)=1 active, e.codes old_codes
            from partner p cross join scope s
            left join earlier e on e.partner=p.id
            cross join lateral (
                -- A deactivated account stays on the old card columns but is no longer suggested.
                select case when not exists(select from portal_v2.partner_bank_account x where x.mst=p.mst
                            and x.partner_tax_code=btrim(p.mst_kh_ncc) and x.account_number=btrim(p.tai_khoan) and not x.active)
                        then nullif(btrim(p.tai_khoan),'') end as account
            ) card
            left join lateral (
                select b.account_number,b.bank_name from portal_v2.partner_bank_account b
                where b.mst=p.mst and b.partner_tax_code=p.mst_kh_ncc and b.active
                order by b.is_default desc,b.updated_at desc,b.account_number limit 1
            ) pb on true
            where (s.role='' or (s.role='customer' and p.khach_hang) or (s.role='supplier' and p.nha_cungcap))
              and (s.status<>'active' or coalesce(p.trang_thai,1)=1)
        $view$;
        sort_sql := 'code,partner_code';
    when 'ASSETS' then
        source_sql := $view$
            select 'Tài sản cố định' kind, ma_taisan code, ten_taisan name, sohieutk account, ma_kho warehouse, nguyengia::text cost, haomon_luyke::text accumulated, giatri_conlai::text residual
             from public.tbldmtaisan a, scope s where a.mst=s.mst
             union all
             select 'Chi phí trả trước', ma_taisan, ten_taisan, sohieutk, ma_kho, nguyengia::text, haomon_luyke::text, giatri_conlai::text
             from public.tbldmchiphi_tratruoc a, scope s where a.mst=s.mst
        $view$;
        sort_sql := 'code';
    when 'WAREHOUSES' then
        source_sql := $view$
            select ma_kho code, ten_kho name, sohieutk account from public.tbldmkhohang w, scope s where w.mst=s.mst
        $view$;
        sort_sql := 'code';
    when 'ITEMS' then
        source_sql := $view$
            select ma_vattu code, ten_vattu name, ma_kho warehouse, ma_nhom category, dvt unit, sohieutk account, nam as year, luong_dau_ky::text quantity, gia_tri_dau_ky::text amount
             from public.tbldmvattu_hanghoa i, scope s where i.mst=s.mst
        $view$;
        sort_sql := 'code';
    when 'STOCK' then
        source_sql := $view$
            select ngay_ct::date::text date, hdr_id::text document_id, ma_vattu code, ten_vattu name, tk_no_ma_kho warehouse_debit, tk_co_ma_kho warehouse_credit, dvt unit, soluong::text quantity, thanh_tien::text amount
             from public.tblgiaodich_vattu v, scope s where v.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
        $view$;
        sort_sql := 'date desc, code';
    when 'DOCUMENTS' then
        source_sql := $view$
            select h.ngay_ct::date::text date, h.kyhieu_ct code, h.stt_gs::text book_number, h.loai_chungtu kind, h.noi_dung description, h.ten_donvi partner, h.id::text document_id
             from public.tblchungtu_hdr h, scope s where h.mst=s.mst and
               ((s.ref='' and h.ngay_ct >= s.start_date and h.ngay_ct < s.end_date + 1) or h.id::text=s.ref)
        $view$;
        sort_sql := 'date desc,book_number,document_id';
    when 'ENTRIES' then
        source_sql := $view$
            with header as (
              select portal_v2.purchase_headers(s.mst) as id from scope s
            ), entry as (
              select d.ngay_ct::date::text date, d.hdr_id::text document_id, h.kyhieu_ct code, h.stt_gs::text book_number, d.dong_ct line,
                d.tk_no debit_account, d.tk_co credit_account, d.doituong_no debit_object,
                d.doituong_co credit_object, d.so_tien::text amount, d.ma_ngoaite currency,
                coalesce(portal_v2.partner_source(d.tk_no,p.id is not null),'') debit_source,
                coalesce(portal_v2.partner_source(d.tk_co,p.id is not null),'') credit_source
               from public.tblchungtu_dtl_hachtoan d
               left join public.tblchungtu_hdr h on h.mst=d.mst and h.id=d.hdr_id
               left join header p on p.id=d.hdr_id
               cross join scope s where d.mst=s.mst and
                 ((s.ref='' and d.ngay_ct >= s.start_date and d.ngay_ct < s.end_date + 1) or d.hdr_id::text=s.ref)
            ), wanted as (
              select distinct x.account, x.source, x.object from entry e cross join lateral (values
                (e.debit_account::text,e.debit_source,e.debit_object::text),
                (e.credit_account::text,e.credit_source,e.credit_object::text)) x(account,source,object) where x.object<>''
            ), named as (
              select n.* from scope s cross join (select array_agg(account) a, array_agg(source) s, array_agg(object) c from wanted) w
              cross join lateral portal_v2.object_names(s.mst,w.a,w.s,w.c) n
            )
            select e.date, e.document_id, e.code, e.book_number, e.line, e.debit_account, e.credit_account, e.debit_object,
              e.credit_object, e.amount, e.currency, dn.name debit_object_name, cn.name credit_object_name
            from entry e
            left join named dn on dn.account=e.debit_account and dn.source=e.debit_source and dn.code=e.debit_object
            left join named cn on cn.account=e.credit_account and cn.source=e.credit_source and cn.code=e.credit_object
        $view$;
        sort_sql := 'date desc,code,book_number,line';
    when 'INVOICES' then
        source_sql := $view$
            select 'Mua vào' kind, ngay_hoadon::date::text date, so_hoadon code, kyhieu_hoadon series, nguoi_muaban partner, mst_nguoi_muaban tax_code, tien_hang::text net, thue::text tax, tongtien::text gross, hdr_id::text document_id, (not coalesce(khong_khau_tru,false))::text deductible
             from public.tblchungtu_dtl_hoadon i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
             union all
             select 'Bán ra', ngay_hoadon::date::text, so_hoadon, kyhieu_hoadon, nguoi_muaban, mst_nguoi_muaban, tien_hang::text, thue::text, tongtien::text, hdr_id::text, null::text
             from public.tblchungtu_dtl_hoadon_banra i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
        $view$;
        sort_sql := 'date desc,code';
    when 'LEDGER' then
        source_sql := $view$
            with header as (
              select portal_v2.purchase_headers(s.mst) as id from scope s
            ), line as (
              select ngay_ct::date::text date, stt_gs::text book_number, sohieutk account, sohieutk_doiung opposite, doituong object,
                noi_dung description, so_tien_no::text debit, so_tien_co::text credit, hdr_id::text document_id,
                coalesce(portal_v2.partner_source(t.sohieutk,h.id is not null),'') source
               from public.tblgiaodich_taikhoan t cross join scope s left join header h on h.id=t.hdr_id
               where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
                 and (s.ref='' or sohieutk=s.ref or (right(s.ref,1)='*' and starts_with(sohieutk,left(s.ref,-1))))
            ), wanted as (
              select distinct account::text account, source, object::text object from line where object<>''
            ), named as (
              select n.* from scope s cross join (select array_agg(account) a, array_agg(source) s, array_agg(object) c from wanted) w
              cross join lateral portal_v2.object_names(s.mst,w.a,w.s,w.c) n
            )
            select l.date, l.book_number, l.account, l.opposite, l.object, l.description, l.debit, l.credit, l.document_id,
              n.name object_name
            from line l left join named n on n.account=l.account and n.source=l.source and n.code=l.object
        $view$;
        sort_sql := 'date,book_number';
    when 'BALANCE' then
        source_sql := $view$
            select sohieutk account, sum(so_tien_no)::text debit, sum(so_tien_co)::text credit,
             (coalesce(sum(so_tien_no),0)-coalesce(sum(so_tien_co),0))::text difference
             from public.tblgiaodich_taikhoan t, scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 group by sohieutk
        $view$;
        sort_sql := 'account';
    when 'VAT' then
        source_sql := $view$
            select kind, count(*) invoices, sum(net)::text net, sum(tax)::text tax, sum(gross)::text gross,
              sum(deductible)::text deductible_tax from (
             select 'Mua vào' kind, tien_hang net, thue tax, tongtien gross,
              case when coalesce(khong_khau_tru,false) then 0 else thue end deductible from public.tblchungtu_dtl_hoadon i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
             union all
             select 'Bán ra', tien_hang, thue, tongtien, null from public.tblchungtu_dtl_hoadon_banra i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
             ) invoices group by kind
        $view$;
        sort_sql := 'kind';
    when 'RATES' then
        source_sql := $view$
            select ngay_ct::date::text date, ma_ngoaite currency, tygia::text rate, sohieutk account, noi_dung description, hdr_id::text document_id
             from public.tblgiaodich_ngoaite t, scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
        $view$;
        sort_sql := 'date desc,currency';
    when 'RECONCILIATION' then
        source_sql := $view$
            select coalesce(g.account,d.account) account, coalesce(g.debit,0)::text debit, coalesce(d.debit,0)::text entry_debit, coalesce(g.credit,0)::text credit, coalesce(d.credit,0)::text entry_credit,
             case when coalesce(g.debit,0)=coalesce(d.debit,0) and coalesce(g.credit,0)=coalesce(d.credit,0) then 'Khớp' else 'Chênh lệch' end status
             from (select sohieutk account, sum(so_tien_no) debit, sum(so_tien_co) credit from public.tblgiaodich_taikhoan t, scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 group by sohieutk) g
             full join (select account,sum(debit) debit,sum(credit) credit from public.tblchungtu_dtl_hachtoan d cross join scope s cross join lateral (values(d.tk_no,d.so_tien,0),(d.tk_co,0,d.so_tien)) l(account,debit,credit) where d.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 and nullif(account,'') is not null group by account) d on d.account=g.account
        $view$;
        sort_sql := 'account';
    when 'PERFORMANCE' then
        source_sql := $view$
            select to_char(date_trunc('month',ngay_ct),'YYYY-MM') as month,
              sum(case when left(sohieutk,3)='511' then coalesce(so_tien_co,0)-coalesce(so_tien_no,0) else 0 end)::text revenue,
              sum(case when left(sohieutk,3)='632' then coalesce(so_tien_no,0)-coalesce(so_tien_co,0) else 0 end)::text cost
            from public.tblgiaodich_taikhoan t,scope s where t.mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1
              and left(sohieutk,3) in ('511','632') and coalesce(left(sohieutk_doiung,3),'')<>'911'
            group by date_trunc('month',ngay_ct)
        $view$;
        sort_sql := 'month';
    when 'INCOME' then
        source_sql := $view$
            select left(sohieutk,3) account, sum(coalesce(so_tien_no,0))::text debit, sum(coalesce(so_tien_co,0))::text credit
            from public.tblgiaodich_taikhoan t,scope s
            where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
              and left(sohieutk,3) in ('511','515','521','632','635','641','642','711','811','821')
              and coalesce(left(sohieutk_doiung,3),'')<>'911'
            group by left(sohieutk,3)
        $view$;
        sort_sql := 'account';
    when 'CASHFLOW' then
        source_sql := $view$
            select left(sohieutk_doiung,3) opposite, sum(coalesce(so_tien_no,0))::text debit, sum(coalesce(so_tien_co,0))::text credit
            from public.tblgiaodich_taikhoan t,scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
              and left(sohieutk,3) in ('111','112') and coalesce(left(sohieutk_doiung,3),'') not in ('111','112')
            group by left(sohieutk_doiung,3)
        $view$;
        sort_sql := 'opposite';
    when 'OPENINGCHECK' then
        source_sql := $view$
            with accounts as (
              select sohieutk code,nullif(btrim(sohieutk_cha),'') parent,ten_tk name,
                coalesce(du_no_dau_ky,0)-coalesce(du_co_dau_ky,0) opening
              from public.tbldmtaikhoan t,scope s where t.mst=s.mst
            ), children as (select parent,sum(opening) amount from accounts where parent is not null group by parent),
            lines as (select a.code account,a.name,a.opening,c.amount as detail,a.opening-c.amount as difference
              from accounts a join children c on c.parent=a.code where a.opening<>c.amount
              union all select 'Σ','Tổng Nợ trừ Có các tài khoản chi tiết',sum(a.opening),0,sum(a.opening)
              from accounts a where not exists(select from children c where c.parent=a.code) having sum(a.opening)<>0
              union all select a.code,'Tài khoản thiếu tên',a.opening,null,null from accounts a where nullif(btrim(a.name),'') is null)
            select account,name,opening::text,detail::text,difference::text from lines
        $view$;
        sort_sql := 'account';
    when 'TRIAL' then
        source_sql := $view$
            with anchor as (
              select case when count(distinct ngay_nhap_so_du::date)=1 then min(ngay_nhap_so_du)::date end as opening_date
              from public.tblthongtindoanhnghiep o,scope s where o.mst=s.mst
            ), flows as (
              select sohieutk account,
                sum(coalesce(so_tien_no,0)-coalesce(so_tien_co,0)) filter (where ngay_ct>=a.opening_date and ngay_ct<s.start_date) prior,
                sum(so_tien_no) filter (where ngay_ct>=s.start_date) debit,
                sum(so_tien_co) filter (where ngay_ct>=s.start_date) credit
              from public.tblgiaodich_taikhoan t cross join scope s cross join anchor a
              where t.mst=s.mst and ngay_ct<s.end_date + 1 group by sohieutk
            ), catalogue as (
              select sohieutk account,sohieutk_cha parent,ten_tk name,du_no_dau_ky,du_co_dau_ky
              from public.tbldmtaikhoan t,scope s where t.mst=s.mst
            ), totals as (
              select coalesce(c.account,f.account) account,c.parent,c.name,
                case when a.opening_date<=s.start_date and c.account is not null and (c.du_no_dau_ky is not null or c.du_co_dau_ky is not null)
                  then coalesce(c.du_no_dau_ky,0)-coalesce(c.du_co_dau_ky,0)+coalesce(f.prior,0) end opening,
                coalesce(f.debit,0) debit,coalesce(f.credit,0) credit
              from catalogue c full join flows f using(account) cross join scope s cross join anchor a
            )
            select account,parent,name,opening::text,debit::text,credit::text,(opening+debit-credit)::text closing from totals,scope s
              where s.ref='' or account=s.ref
        $view$;
        sort_sql := 'account';
    when 'DEBTS' then
        source_sql := $view$
            select d.account, d.object, d.debit::text debit, d.credit::text credit,
              (coalesce(d.debit,0)-coalesce(d.credit,0))::text difference,
              d.partner_code, d.partner_name, d.partner_tax_code, d.resolved
            from scope s cross join lateral portal_v2.partner_debt_rows(s.mst,s.start_date,s.end_date) d
        $view$;
        sort_sql := 'account,object';
    when 'INBOX' then
        source_sql := $view$
            select case when i.seller=s.mst then 'Bán ra' else 'Mua vào' end kind, invoice_date::text date,number code,series,partner,
              seller,buyer,form,currency,net::text,tax::text,gross::text,imported_at::date::text imported,lines::text invoice_lines,
              case when net is null or tax is null then 'Thiếu tiền hàng hoặc tiền thuế'
                   when net+tax<>gross then 'Chênh lệch tiền hàng + thuế so với tổng'
                   when jsonb_array_length(lines)=0 then 'Thiếu chi tiết hàng hóa'
                   else 'Khớp tổng tiền' end check_result
            from portal_v2.invoice_inbox i,scope s where i.mst=s.mst and invoice_date >= s.start_date and invoice_date < s.end_date + 1
        $view$;
        sort_sql := 'date desc,series,code';
    when 'UNLISTED' then
        source_sql := $view$
            select case when i.seller=s.mst then 'Bán ra' else 'Mua vào' end kind, invoice_date::text date,number code,series,partner,
              seller,buyer,form,currency,net::text,tax::text,gross::text,imported_at::date::text imported,lines::text invoice_lines,
              case when net is null or tax is null then 'Thiếu tiền hàng hoặc tiền thuế'
                   when net+tax<>gross then 'Chênh lệch tiền hàng + thuế so với tổng'
                   when jsonb_array_length(lines)=0 then 'Thiếu chi tiết hàng hóa'
                   else 'Khớp tổng tiền' end check_result
            from portal_v2.invoice_inbox i,scope s where i.mst=s.mst and invoice_date >= s.start_date and invoice_date < s.end_date + 1
            and not exists (
              select 1 from public.tblchungtu_dtl_hoadon p
               where i.seller<>s.mst and p.mst=s.mst and p.mst_nguoi_muaban=i.seller
                 and p.mau_hoadon=i.form and p.kyhieu_hoadon=i.series and p.so_hoadon=i.number
              union all
              select 1 from public.tblchungtu_dtl_hoadon_banra p
               where i.seller=s.mst and p.mst=s.mst and coalesce(p.mst_nguoi_muaban,'')=i.buyer
                 and p.mau_hoadon=i.form and p.kyhieu_hoadon=i.series and p.so_hoadon=i.number
            )
        $view$;
        sort_sql := 'date desc,series,code';
    when 'INVENTORY' then
        source_sql := $view$
            select r.code,r.name,r.warehouse,r.opening_qty::text opening_qty,r.incoming::text incoming,
              r.outgoing::text outgoing,r.closing_qty::text closing_qty,r.on_hand::text on_hand,
              r.opening_amount::text opening_amount,r.incoming_amount::text incoming_amount,
              r.outgoing_amount::text outgoing_amount,r.closing_amount::text closing_amount,
              r.unit_cost::text unit_cost,r.cost_status,r.provisional
              from scope s cross join lateral portal_v2.inventory_rows_v2(s.mst,s.start_date,s.end_date) r
        $view$;
        sort_sql := 'code,warehouse';
    when 'ASSETMOVES' then
        source_sql := $view$
            select ngay_ct::date::text date,'Tăng tài sản' kind,ma_taisan code,ten_taisan name,soluong::text quantity,thanh_tien::text amount,hdr_id::text document_id
            from public.tblchungtu_dtl_tangtaisan t,scope s where t.mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1
            union all
            select ngay_ct::date::text,'Giảm tài sản',ma_taisan,ten_taisan,soluong::text,thanh_tien::text,hdr_id::text
            from public.tblchungtu_dtl_giamtaisan t,scope s where t.mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1
        $view$;
        sort_sql := 'date desc,code';
    when 'ALLOCATIONS' then
        source_sql := $view$
            select ngay_ct::date::text date,ma_taisan code,ten_taisan name,sohieutk account,taikhoan_phanbo opposite,
              nguyengia::text cost,haomon_luyke::text accumulated,giatri_conlai::text residual,muctrich::text amount,hdr_id::text document_id
            from public.tblchungtu_dtl_khaohao t,scope s where t.mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1
        $view$;
        sort_sql := 'date desc,code';
    when 'BANKS' then
        source_sql := $view$
            select ten_nh name, so_tk_nh code from public.tbldm_taikhoan_nganhang_donvi_sudung b, scope s where b.mst=s.mst
        $view$;
        sort_sql := 'code';
    when 'CONTACTS' then
        source_sql := $view$
            select ma_nguoi_gd code, ten_nguoi_gd name, mst_kh partner from public.tbldmnguoi_giaodich g, scope s where g.mst=s.mst
        $view$;
        sort_sql := 'name,code';
    when 'PAYMENT_METHODS' then
        source_sql := $view$
            select ma_httt code, trim(ten_httt) name, stt from public.tbldmhinhthuctt
        $view$;
        sort_sql := 'stt,code';
    when 'CURRENCIES' then
        source_sql := $view$
            select ma_ngoaite code, ten_ngoaite name from public.tbldmngoaite c, scope s where c.mst=s.mst
        $view$;
        sort_sql := 'code';
    else raise exception 'Unknown portal view' using errcode='P0002';
    end case;
    open p_result for execute format($page$
        with scope(mst,start_date,end_date,ref,status,role) as (values ($1,$2,$3,$4,$8,$9)),
        records as (%s),
        filtered as (select r.* from records r where strpos(lower(r::text),lower($5)) > 0),
        batch as (select * from filtered f order by %s, f::text limit $6 offset $7)
        select (select count(*) from filtered) as total, b.*
        from (values(1)) as single(n) left join batch b on true
        order by %s, b::text
    $page$, source_sql, sort_sql, sort_sql)
    using p->>'mst', (p->>'from')::date, (p->>'to')::date, p->>'ref', p->>'search',
          (p->>'size')::integer, (p->>'offset')::bigint, coalesce(p->>'status',''), coalesce(p->>'role','');
end $proc$;

create or replace procedure portal_v2.workload_v1(in p_params text,inout p_result refcursor)
language plpgsql as $proc$
declare p_input jsonb := p_params::jsonb;
begin
    open p_result for
    with input(home,uid,start_date,end_date) as (values (p_input->>'mst',p_input->>'uid',(p_input->>'first')::date,(p_input->>'last')::date)),
    permitted as (
      select distinct k.tax_code mst,k.k_name name,i.uid,i.start_date,i.end_date
      from public.k_orgs k cross join input i
      where (k.tax_code=i.home or exists(select 1 from portal_v2.unit_access a where a.mst=k.tax_code and a.user_id=i.uid))
        and exists(select 1 from public.tbldmnamtaichinh y where y.mst=k.tax_code and y.namtc=extract(year from i.start_date))
    )
    select p.mst,p.name,
      (select count(*) from portal_v2.work_item w where w.mst=p.mst and w.owner_id=p.uid
         and w.category='vouchers' and w.work_date between p.start_date and p.end_date
         and coalesce(nullif(w.details->>'year',''),extract(year from p.start_date)::int::text)=extract(year from p.start_date)::int::text) drafts,
      (with scope as (select p.mst,p.start_date,p.end_date) select count(*) from (
            select case when i.seller=s.mst then 'Bán ra' else 'Mua vào' end kind, invoice_date::text date,number code,series,partner,
              seller,buyer,form,currency,net::text,tax::text,gross::text,imported_at::date::text imported,lines::text invoice_lines,
              case when net is null or tax is null then 'Thiếu tiền hàng hoặc tiền thuế'
                   when net+tax<>gross then 'Chênh lệch tiền hàng + thuế so với tổng'
                   when jsonb_array_length(lines)=0 then 'Thiếu chi tiết hàng hóa'
                   else 'Khớp tổng tiền' end check_result
            from portal_v2.invoice_inbox i,scope s where i.mst=s.mst and invoice_date >= s.start_date and invoice_date < s.end_date + 1
            and not exists (
              select 1 from public.tblchungtu_dtl_hoadon p
               where i.seller<>s.mst and p.mst=s.mst and p.mst_nguoi_muaban=i.seller
                 and p.mau_hoadon=i.form and p.kyhieu_hoadon=i.series and p.so_hoadon=i.number
              union all
              select 1 from public.tblchungtu_dtl_hoadon_banra p
               where i.seller=s.mst and p.mst=s.mst and coalesce(p.mst_nguoi_muaban,'')=i.buyer
                 and p.mau_hoadon=i.form and p.kyhieu_hoadon=i.series and p.so_hoadon=i.number
            )
        ) invoices) unlisted,
      (with scope as (select p.mst,p.start_date,p.end_date) select count(*) from (
            select coalesce(g.account,d.account) account, coalesce(g.debit,0)::text debit, coalesce(d.debit,0)::text entry_debit, coalesce(g.credit,0)::text credit, coalesce(d.credit,0)::text entry_credit,
             case when coalesce(g.debit,0)=coalesce(d.debit,0) and coalesce(g.credit,0)=coalesce(d.credit,0) then 'Khớp' else 'Chênh lệch' end status
             from (select sohieutk account, sum(so_tien_no) debit, sum(so_tien_co) credit from public.tblgiaodich_taikhoan t, scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 group by sohieutk) g
             full join (select account,sum(debit) debit,sum(credit) credit from public.tblchungtu_dtl_hachtoan d cross join scope s cross join lateral (values(d.tk_no,d.so_tien,0),(d.tk_co,0,d.so_tien)) l(account,debit,credit) where d.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 and nullif(account,'') is not null group by account) d on d.account=g.account
        ) accounts where status='Chênh lệch') differences
    from permitted p order by p.name,p.mst;
end $proc$;
revoke execute on procedure portal_v2.read_view_v1(text,refcursor), portal_v2.workload_v1(text,refcursor) from public;
commit;
