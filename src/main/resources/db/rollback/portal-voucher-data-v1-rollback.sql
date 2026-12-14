-- Rollback BE-NV3 (FEAT-VOUCHER-DATA-01). Restores the 5 SQL routines to 46236f57 while preserving additive columns and portal_v2.partner_bank_account data. After running this script, deploy BE 46236f57 and re-run grants.sql from 46236f57.
BEGIN;

create or replace procedure portal_v2.lookup_accounts_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    select sohieutk, ten_tk, sohieutk_cha, trang_thai,
                       du_no_dau_ky::text, du_co_dau_ky::text
                from public.tbldmtaikhoan
                where mst = p->>'mst'
                order by sohieutk;
end $$;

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
             (select count(*) from public.tbldmkhachhang where mst=s.mst) as customers,
             (select count(*) from public.tbldmnhacungcap where mst=s.mst) as suppliers,
             (select count(distinct hdr_id) from public.tblgiaodich_taikhoan where mst=s.mst and ngay_ct>=s.start_date and ngay_ct<s.end_date+1) as linked_documents,
             (select sum(du_co)::text from public.tbldmnhacungcap where mst=s.mst) as supplier_credit,
             (select sum(gia_tri_dau_ky)::text from public.tbldmvattu_hanghoa where mst=s.mst and nam::text=extract(year from s.start_date)::int::text) as stock_opening
             from scope s
        $view$;
        sort_sql := 'documents';
    when 'UNITS' then
        source_sql := $view$
            select tax_code code, k_name name, address, phone, email from public.k_orgs, scope s where tax_code=s.mst
        $view$;
        sort_sql := 'code';
    when 'PARTNERS' then
        source_sql := $view$
            with customers as (
              select p.*,count(*) over(partition by mst_kh_ncc) copies from public.tbldmkhachhang p,scope s where p.mst=s.mst
            ), suppliers as (
              select p.*,count(*) over(partition by mst_kh_ncc) copies from public.tbldmnhacungcap p,scope s where p.mst=s.mst
            )
            select case when c.id is null then 'Nhà cung cấp' when v.id is null then 'Khách hàng' else 'Khách hàng / Nhà cung cấp' end kind,
              coalesce(c.mst_kh_ncc,v.mst_kh_ncc) code,coalesce(c.ten_congty,v.ten_congty) name,
              c.id::text customer_id,v.id::text supplier_id,
              v.ten_congty supplier_name,coalesce(c.dia_chi,v.dia_chi) address,coalesce(c.dien_thoai,v.dien_thoai) phone,
              c.du_no::text customer_debit,c.du_co::text customer_credit,v.du_no::text supplier_debit,v.du_co::text supplier_credit,
              coalesce(nullif(trim(c.tai_khoan),''),v.tai_khoan) bank_account,coalesce(nullif(trim(c.ngan_hang),''),v.ngan_hang) bank
            from customers c full join suppliers v on c.mst_kh_ncc=v.mst_kh_ncc and nullif(trim(c.mst_kh_ncc),'') is not null
              and c.copies=1 and v.copies=1
        $view$;
        sort_sql := 'code';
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
            select d.ngay_ct::date::text date, d.hdr_id::text document_id, h.kyhieu_ct code, h.stt_gs::text book_number, d.dong_ct line,
              d.tk_no debit_account, d.tk_co credit_account, d.doituong_no debit_object,
              d.doituong_co credit_object, d.so_tien::text amount, d.ma_ngoaite currency
             from public.tblchungtu_dtl_hachtoan d
             left join public.tblchungtu_hdr h on h.mst=d.mst and h.id=d.hdr_id
             cross join scope s where d.mst=s.mst and
               ((s.ref='' and d.ngay_ct >= s.start_date and d.ngay_ct < s.end_date + 1) or d.hdr_id::text=s.ref)
        $view$;
        sort_sql := 'date desc,code,book_number,line';
    when 'INVOICES' then
        source_sql := $view$
            select 'Mua vào' kind, ngay_hoadon::date::text date, so_hoadon code, kyhieu_hoadon series, nguoi_muaban partner, mst_nguoi_muaban tax_code, tien_hang::text net, thue::text tax, tongtien::text gross, hdr_id::text document_id
             from public.tblchungtu_dtl_hoadon i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
             union all
             select 'Bán ra', ngay_hoadon::date::text, so_hoadon, kyhieu_hoadon, nguoi_muaban, mst_nguoi_muaban, tien_hang::text, thue::text, tongtien::text, hdr_id::text
             from public.tblchungtu_dtl_hoadon_banra i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
        $view$;
        sort_sql := 'date desc,code';
    when 'LEDGER' then
        source_sql := $view$
            select ngay_ct::date::text date, stt_gs::text book_number, sohieutk account, sohieutk_doiung opposite, doituong object, noi_dung description, so_tien_no::text debit, so_tien_co::text credit, hdr_id::text document_id
             from public.tblgiaodich_taikhoan t, scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1 and (s.ref='' or sohieutk=s.ref or (right(s.ref,1)='*' and starts_with(sohieutk,left(s.ref,-1))))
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
            select kind, count(*) invoices, sum(net)::text net, sum(tax)::text tax, sum(gross)::text gross from (
             select 'Mua vào' kind, tien_hang net, thue tax, tongtien gross from public.tblchungtu_dtl_hoadon i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
             union all
             select 'Bán ra', tien_hang, thue, tongtien from public.tblchungtu_dtl_hoadon_banra i, scope s where i.mst=s.mst and ngay_hoadon >= s.start_date and ngay_hoadon < s.end_date + 1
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
            select sohieutk account,doituong object,sum(so_tien_no)::text debit,sum(so_tien_co)::text credit,
              (coalesce(sum(so_tien_no),0)-coalesce(sum(so_tien_co),0))::text difference
            from public.tblgiaodich_taikhoan t,scope s where t.mst=s.mst and ngay_ct >= s.start_date and ngay_ct < s.end_date + 1
              and left(sohieutk,3) in ('131','331') group by sohieutk,doituong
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
            with movement as (
              select ma_vattu code,tk_no_ma_kho warehouse,ten_vattu name,soluong qty,thanh_tien amount,ngay_ct dt,1 dir
              from public.tblchungtu_dtl_nhapvattu t,scope s where t.mst=s.mst and ngay_ct>=date_trunc('year',s.start_date) and ngay_ct<s.end_date+1
              union all select ma_vattu,tk_co_ma_kho,ten_vattu,soluong,thanh_tien,ngay_ct,-1
              from public.tblchungtu_dtl_xuatvattu t,scope s where t.mst=s.mst and ngay_ct>=date_trunc('year',s.start_date) and ngay_ct<s.end_date+1
            ), flows as (
              select code,warehouse,max(name) name,
                sum(dir*qty) filter(where dt<s.start_date) prior,
                sum(qty) filter(where dt>=s.start_date and dir=1) incoming,
                sum(qty) filter(where dt>=s.start_date and dir=-1) outgoing
              from movement cross join scope s group by code,warehouse
            ), opening as (
              select ma_vattu code,ma_kho warehouse,max(ten_vattu) name,sum(luong_dau_ky) qty
              from public.tbldmvattu_hanghoa t,scope s where t.mst=s.mst and nam::text=extract(year from s.start_date)::int::text group by ma_vattu,ma_kho
            ) select coalesce(o.code,f.code) code,coalesce(o.name,f.name) name,coalesce(o.warehouse,f.warehouse) warehouse,
              (o.qty+coalesce(f.prior,0))::text opening_qty,coalesce(f.incoming,0)::text incoming,coalesce(f.outgoing,0)::text outgoing,
              (o.qty+coalesce(f.prior,0)+coalesce(f.incoming,0)-coalesce(f.outgoing,0))::text closing_qty
              from opening o full join flows f on o.code=f.code and o.warehouse=f.warehouse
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
        with scope(mst,start_date,end_date,ref) as (values ($1,$2,$3,$4)),
        records as (%s),
        filtered as (select r.* from records r where strpos(lower(r::text),lower($5)) > 0),
        batch as (select * from filtered f order by %s, f::text limit $6 offset $7)
        select (select count(*) from filtered) as total, b.*
        from (values(1)) as single(n) left join batch b on true
        order by %s, b::text
    $page$, source_sql, sort_sql, sort_sql)
    using p->>'mst', (p->>'from')::date, (p->>'to')::date, p->>'ref', p->>'search',
          (p->>'size')::integer, (p->>'offset')::bigint;
end $proc$;

create or replace procedure portal_v2.work_save_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    with input(mst,owner_id,category,item_id,title,work_date,details,version) as (
        values (p->>'mst',p->>'owner',p->>'category',(p->>'id')::uuid,p->>'title',
                (p->>'date')::date,p->'details',(p->>'version')::integer)
    ), inserted as (
        insert into portal_v2.work_item(mst,owner_id,category,item_id,title,work_date,details)
        select mst,owner_id,category,item_id,title,work_date,details from input where version=0
        on conflict do nothing returning *
    ), updated as (
        update portal_v2.work_item w set title=i.title,work_date=i.work_date,details=i.details,
            version=w.version+1,updated_at=now() from input i
        where (w.mst,w.owner_id,w.category,w.item_id,w.version)=(i.mst,i.owner_id,i.category,i.item_id,i.version)
        returning w.*
    )
    select item_id::text as id, title, work_date::text as date, details::text as payload, version
    from (select * from inserted union all select * from updated) saved;
end $$;

create or replace procedure portal_v2.review_submit_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    vid uuid := (args->>'id')::uuid;
    rights record;
    v portal_v2.voucher_review%rowtype;
    v_day date := (args->>'day')::date;
    doc jsonb := args->'payload';
    tab text;
    line jsonb;
    num text;
    tax text;
    series text;
    issue_day text;
    queued text;
    posted boolean;
begin
    select m.reviewer,p.is_open,u.opened into rights from purchase.member m join purchase.period p using(mst)
    left join commerce.unit u using(mst) where m.uid=actor and m.mst=v_mst and p.month=date_trunc('month',v_day)::date for share of m,p;
    if not found then raise sqlstate 'V0403' using message='Cần phân công người làm việc và mở kỳ của đơn vị.'; end if;
    if rights.is_open is not true or v_day<rights.opened then
        raise sqlstate 'V0400' using message='Kỳ đã khóa hoặc ngày chứng từ trước ngày mở sổ.';
    end if;
    if exists(select from portal_v2.period_lock where mst=v_mst and month=date_trunc('month',v_day)::date) then
        raise sqlstate 'V0400' using message='Kỳ đã khóa sổ. Nhờ quản trị đơn vị mở khóa kỳ.';
    end if;
    if exists(select from jsonb_array_elements(doc->'entries') l cross join lateral (values (l->>'debit'),(l->>'credit')) k(code)
        where not exists(select from public.tbldmtaikhoan a where a.mst=v_mst and a.sohieutk=k.code and a.trang_thai=1))
    then raise sqlstate 'V0400' using message='Có tài khoản chưa mở trong sổ của đơn vị.'; end if;
    if extract(year from v_day)::text<>args->>'year' then
        raise sqlstate 'V0400' using message='Ngày chứng từ thuộc năm khác năm làm việc.';
    end if;
    foreach tab in array array['invoiceIn','invoiceOut'] loop
        for line in select value from jsonb_array_elements(case when jsonb_typeof(doc->tab)='array' then doc->tab else '[]'::jsonb end) loop
            num := btrim(coalesce(line->>'soHoaDon',''));
            tax := btrim(coalesce(line->>'maSoThue',''));
            if num='' or tax='' then continue; end if;
            series := coalesce(nullif(btrim(line->>'kyHieu'),''),doc#>>'{invoice,series}','');
            issue_day := coalesce(line->>'ngayHoaDon','');
            select exists(select from (
                select mst,mst_nguoi_muaban,kyhieu_hoadon,so_hoadon,ngay_hoadon from public.tblchungtu_dtl_hoadon where tab='invoiceIn'
                union all
                select mst,mst_nguoi_muaban,kyhieu_hoadon,so_hoadon,ngay_hoadon from public.tblchungtu_dtl_hoadon_banra where tab='invoiceOut'
            ) as h where h.mst=v_mst and h.mst_nguoi_muaban=tax and upper(coalesce(h.kyhieu_hoadon,''))=upper(series)
                and h.so_hoadon=num and (portal_v2.voucher_day(issue_day) is null
                or extract(year from h.ngay_hoadon)=extract(year from portal_v2.voucher_day(issue_day)))) into posted;
            if posted then
                raise sqlstate 'V0409' using message='Hóa đơn ký hiệu '||series||' số '||num||' của MST '||tax||' đã có trong sổ.';
            end if;
            select q.title into queued from portal_v2.voucher_review q
                cross join lateral jsonb_array_elements(coalesce(q.payload->tab,'[]'::jsonb)) x
            where q.mst=v_mst and q.id<>vid and q.state in ('pending','approved','returned')
                and x->>'soHoaDon'=num and x->>'maSoThue'=tax
                and upper(coalesce(nullif(x->>'kyHieu',''),q.payload#>>'{invoice,series}',''))=upper(series) limit 1;
            if found then
                raise sqlstate 'V0409' using message='Hóa đơn ký hiệu '||series||' số '||num||' đang nằm trong chứng từ chờ duyệt "'||coalesce(queued,'')||'".';
            end if;
        end loop;
    end loop;
    insert into portal_v2.voucher_review(mst,id,author,day,kind,title,payload,state,version,history,signing_required)
            values(v_mst,vid,actor,v_day,args->>'kind',args->>'title',doc::jsonb,'pending',1,jsonb_build_array(jsonb_build_object('action','submit','actor',actor::text,'at',now())),exists(select from portal_v2.voucher_signer s join purchase.member p using(mst,uid)
                join public.k_users u on u.u_id=s.uid where s.mst=v_mst and p.reviewer
                and (exists(select from portal_v2.unit_access g where g.mst=s.mst and g.user_id=s.uid)
                  or exists(select from public.k_orgs k where k.u_id=u.org_u_id and k.tax_code=s.mst))))
            on conflict(mst,id) do nothing;
    select * into strict v from portal_v2.voucher_review where mst=v_mst and id=vid for update;
    if v.author<>actor then raise sqlstate 'V0409' using message='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.'; end if;
    if v.state='returned' then
        update portal_v2.voucher_review set day=v_day,kind=args->>'kind',title=args->>'title',payload=doc,
            state='pending',version=version+1,history=history||jsonb_build_object('action','resubmit','actor',actor,'at',now())
        where mst=v_mst and id=vid;
    elsif (v.payload,v.day,v.kind,v.title) is distinct from (doc,v_day,args->>'kind',args->>'title') then
        raise sqlstate 'V0409' using message='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.';
    end if;
    open p_result for select id,state,version,header_id,voucher_number,stt_gs from portal_v2.voucher_review where mst=v_mst and id=vid;
end $$;

CREATE OR REPLACE FUNCTION portal_v2.post_voucher(v portal_v2.voucher_review,actor text)
RETURNS text LANGUAGE plpgsql AS $$
DECLARE
 v_year integer := extract(year FROM v.day); v_num text; v_stt integer;
 header text; seq bigint; code text; l jsonb; n integer; value numeric; d date;
 tab text; line_id text; is_in boolean; item text; wh text; qty numeric; price numeric; amount numeric;
 card public.tbldmtaisan; linked jsonb; available numeric; accumulated numeric; cost numeric;
 invno text; series text; taxid text; counter integer; source_invoice jsonb:=v.payload->'invoice';
 cur text:=upper(coalesce(nullif(trim(v.payload->>'currency'),''),'VND')); is_foreign boolean; rate numeric:=1; places integer:=0;
BEGIN
 IF v.state<>'approved' THEN RAISE EXCEPTION 'Chứng từ cần được duyệt'; END IF;
 -- Amounts in a foreign currency are entered in that currency (2 decimals) and booked in VND at the voucher's rate.
 is_foreign:=cur<>'VND';
 IF is_foreign THEN
   rate:=nullif(v.payload->>'rate','')::numeric; places:=2;
   IF cur !~ '^[A-Z]{3}$' OR rate IS NULL OR rate<=0 THEN RAISE EXCEPTION 'Nhập tỷ giá quy đổi % sang VND',cur USING ERRCODE='22023'; END IF;
   IF v.kind IN ('tangtaisan','giamtaisan','khauhaotaisan') THEN RAISE EXCEPTION 'Chứng từ tài sản ghi bằng VND' USING ERRCODE='22023'; END IF;
 END IF;
 code:=portal_v2.voucher_kind_code(v.kind);
 IF code IS NULL OR jsonb_array_length(v.payload->'entries')<1 THEN RAISE EXCEPTION 'Thiếu loại hoặc dòng hạch toán'; END IF;
 seq:=nextval('purchase.header_seq');
 header:='TBV'||seq;
 v_num := coalesce(nullif(btrim(v.voucher_number),''),portal_v2.next_voucher_number(v.mst,v_year,code,'voucher_review',v.id::text));
 v_stt := portal_v2.next_book_stt(v.mst,v_year);
 INSERT INTO public.tblchungtu_hdr(id,mst,kyhieu_ct,stt_gs,loai_chungtu,ngay_ct,noi_dung,ma_dv,ten_nguoi_giao_dich,mst_donvi,ten_donvi,dia_chi,dien_thoai,so_tknh,ngan_hang,hinhthuctt,nsd,ngay_thaydoi,ngoai_te,ma_nguoi_giao_dich)
 VALUES(header,v.mst,v_num,v_stt,code,v.day,v.title,coalesce(nullif(v.payload#>>'{header,khachHang}',''),nullif(v.payload#>>'{header,nhaCungCap}','')),
 v.payload#>>'{header,tenNguoiGiaoDich}',v.payload#>>'{header,maSoThue}',coalesce(nullif(v.payload#>>'{header,tenDonVi}',''),v.payload->>'partner'),
 v.payload#>>'{header,diaChi}',v.payload#>>'{header,dienThoai}',v.payload#>>'{header,soTaiKhoan}',v.payload#>>'{header,nganHang}',v.payload#>>'{header,hinhThucTT}',actor,now(),
 is_foreign,nullif(v.payload#>>'{header,maNguoiGiaoDich}',''));
 n:=0;
 FOR l IN SELECT jsonb_array_elements(v.payload->'entries') LOOP
   n:=n+1; value:=(l->>'amount')::numeric;
   IF value IS NULL OR value<=0 OR value<>round(value,places) OR round(value*rate)<=0 OR
      NOT EXISTS(SELECT FROM public.tbldmtaikhoan WHERE mst=v.mst AND sohieutk=l->>'debit' AND trang_thai=1) OR
      NOT EXISTS(SELECT FROM public.tbldmtaikhoan WHERE mst=v.mst AND sohieutk=l->>'credit' AND trang_thai=1)
   THEN RAISE EXCEPTION 'Kiểm tra tài khoản, số tiền hạch toán dòng %',n USING ERRCODE='22023'; END IF;
   INSERT INTO public.tblchungtu_dtl_hachtoan(id,mst,hdr_id,ngay_ct,dong_ct,tk_no,tk_co,so_tien,doituong_no,doituong_co,kyhieu_so_hoadon,
       thoihan_thanhtoan,thoihan_chietkhau,ma_ngoaite,ty_gia,nguyen_te)
   VALUES(header||'-'||n,v.mst,header,v.day,n,l->>'debit',l->>'credit',round(value*rate),nullif(l->>'chiTietNo',''),nullif(l->>'chiTietCo',''),
       nullif(l->>'kyHieuSoHoaDon',''),portal_v2.voucher_day(l->>'thoiHanThanhToan'),portal_v2.voucher_day(l->>'thoiHanChietKhau'),
       CASE WHEN is_foreign THEN cur END,CASE WHEN is_foreign THEN rate END,CASE WHEN is_foreign THEN value END);
 END LOOP;
 PERFORM purchase.write_ledger(v.mst,header);
 IF is_foreign THEN
   -- Foreign currency book per account, both sides of each line, as tblgiaodich_taikhoan does for VND.
   INSERT INTO public.tblgiaodich_ngoaite(mst,hdr_id,htoan_id,ngay_ct,noi_dung,sohieutk,ma_ngoaite,ngoaite_no,ngoaite_co,tygia,
       so_tien_no,so_tien_co,sohieutk_doiung,ma_chitiet)
   SELECT d.mst,d.hdr_id,d.id,d.ngay_ct,v.title,x.account,d.ma_ngoaite,x.fc_debit,x.fc_credit,d.ty_gia,x.debit,x.credit,x.opposite,x.detail
   FROM public.tblchungtu_dtl_hachtoan d CROSS JOIN LATERAL (VALUES
       (d.tk_no,d.nguyen_te,0::numeric,d.so_tien,0::numeric,d.tk_co,d.doituong_no),
       (d.tk_co,0::numeric,d.nguyen_te,0::numeric,d.so_tien,d.tk_no,d.doituong_co)
   ) x(account,fc_debit,fc_credit,debit,credit,opposite,detail)
   WHERE d.mst=v.mst AND d.hdr_id=header;
 END IF;
 FOREACH tab IN ARRAY ARRAY['stockIn','stockOut'] LOOP
   is_in:=tab='stockIn'; n:=0;
   FOR l IN SELECT jsonb_array_elements(v.payload->tab) LOOP
     n:=n+1; item:=l->>'maVatTu'; wh:=CASE WHEN is_in THEN l->>'maKhoNhap' ELSE l->>'maKhoXuat' END;
     qty:=nullif(l->>'soLuong','')::numeric; price:=nullif(l->>'donGiaBan','')::numeric;
     amount:=coalesce(nullif(l->>'thanhTien','')::numeric,round(qty*price,places));
     IF qty IS NULL OR qty<=0 OR amount IS NULL OR amount<0 OR NOT EXISTS (SELECT FROM public.tbldmvattu_hanghoa
       WHERE mst=v.mst AND ma_vattu=item AND ma_kho=wh AND trang_thai=1)
     THEN RAISE EXCEPTION 'Kiểm tra kho, hàng hóa và giá trị dòng %',n USING ERRCODE='22023'; END IF;
     -- Stock is valued in VND.
     amount:=round(amount*rate); price:=price*rate;
     line_id:=header||CASE WHEN is_in THEN 'N' ELSE 'X' END||n;
     EXECUTE format('insert into public.%I(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_no_ma_kho,tk_co_ma_kho,ma_vattu,ten_vattu,dvt,soluong,soluong_theochungtu,don_gia,thanh_tien,dong_hachtoan)
       values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16)',
       CASE WHEN is_in THEN 'tblchungtu_dtl_nhapvattu' ELSE 'tblchungtu_dtl_xuatvattu' END)
       USING line_id,v.mst,header,v.day,l->>'tkNhap',l->>'tkXuat',CASE WHEN is_in THEN wh END,CASE WHEN NOT is_in THEN wh END,
       item,l->>'tenVatTu',l->>'dvt',qty,nullif(l->>'soLuongTheoChungTu','')::numeric,price,amount,nullif(l->>'dongHachToan','')::int;
     INSERT INTO public.tblgiaodich_vattu(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_no_ma_kho,tk_co_ma_kho,ma_vattu,ten_vattu,dvt,soluong,don_gia,thanh_tien)
     VALUES(line_id,v.mst,header,v.day,l->>'tkNhap',l->>'tkXuat',CASE WHEN is_in THEN wh END,CASE WHEN NOT is_in THEN wh END,
       item,l->>'tenVatTu',l->>'dvt',qty,price,amount);
   END LOOP;
 END LOOP;
 FOREACH tab IN ARRAY ARRAY['invoiceIn','invoiceOut'] LOOP
   n:=0;
   FOR l IN SELECT jsonb_array_elements(v.payload->tab) LOOP
     n:=n+1; is_in:=tab='invoiceIn'; invno:=l->>'soHoaDon'; taxid:=l->>'maSoThue';
     series:=coalesce(nullif(l->>'kyHieu',''),source_invoice->>'series','');
     d:=portal_v2.voucher_day(l->>'ngayHoaDon');
     IF d IS NULL OR nullif(invno,'') IS NULL OR nullif(taxid,'') IS NULL THEN
       RAISE EXCEPTION 'Kiểm tra ngày, số hóa đơn và MST dòng %',n USING ERRCODE='22023'; END IF;
     item:=CASE WHEN is_in THEN 'tblchungtu_dtl_hoadon' ELSE 'tblchungtu_dtl_hoadon_banra' END;
     PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|',v.mst,item,taxid,upper(series),invno,extract(year from d)),0));
     EXECUTE format('select count(*) from public.%I where mst=$1 and mst_nguoi_muaban=$2 and upper(coalesce(kyhieu_hoadon,%L))=upper($3)
       and so_hoadon=$4 and extract(year from ngay_hoadon)=extract(year from $5::date) and hdr_id<>$6',item,'')
       INTO counter USING v.mst,taxid,series,invno,d,header;
     IF counter>0 THEN RAISE EXCEPTION 'Hóa đơn đã có trong sổ' USING ERRCODE='23505'; END IF;
     EXECUTE format('insert into public.%I(id,mst,hdr_id,ngay_ct,tk_no,tk_co,mau_hoadon,kyhieu_hoadon,so_hoadon,ngay_hoadon,nguoi_muaban,mst_nguoi_muaban,tien_hang,thuesuat,thue,tongtien)
       values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16)',item)
       USING header||CASE WHEN is_in THEN 'M' ELSE 'B' END||n,v.mst,header,v.day,l->>'tkThueDauVao',l->>'tkThueDauRa',coalesce(l->>'mauHoaDon',source_invoice->>'form'),series,invno,d,
       l->>'nguoiMuaBan',taxid,round(nullif(l->>'tienHang','')::numeric*rate),nullif(l->>'thueSuat','')::numeric,
       round(nullif(l->>'tienThue','')::numeric*rate),round(nullif(l->>'tongTien','')::numeric*rate);
   END LOOP;
 END LOOP;
 IF v.kind IN ('tangtaisan','giamtaisan','khauhaotaisan') THEN
   IF coalesce(jsonb_array_length(v.payload->'assets'),0)=0 THEN RAISE EXCEPTION 'Chọn thẻ tài sản' USING ERRCODE='22023'; END IF;
   n:=0;
   FOR l IN SELECT jsonb_array_elements(v.payload->'assets') LOOP
     n:=n+1;
     SELECT * INTO STRICT card FROM public.tbldmtaisan WHERE mst=v.mst AND ma_taisan=l->>'code'
       AND sohieutk=l->>'account' AND ma_kho=l->>'warehouse' AND ma_nhom=l->>'group' AND trang_thai=1;
     PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|',v.mst,card.sohieutk,card.ma_kho,card.ma_nhom,card.ma_taisan),0));
     counter:=nullif(l->>'entry','')::int;
     IF counter IS NULL OR counter<1 OR counter>jsonb_array_length(v.payload->'entries') THEN
       RAISE EXCEPTION 'Chọn dòng hạch toán tài sản' USING ERRCODE='22023'; END IF;
     linked:=v.payload->'entries'->(counter-1); qty:=(l->>'quantity')::numeric; amount:=(l->>'value')::numeric;
     IF qty IS NULL OR qty<=0 OR amount IS NULL OR amount<=0 OR amount<>(linked->>'amount')::numeric
       OR (v.kind='tangtaisan' AND linked->>'debit'<>card.sohieutk)
       OR (v.kind='giamtaisan' AND linked->>'credit'<>card.sohieutk)
       OR (SELECT count(*) FROM jsonb_array_elements(v.payload->'assets') x WHERE x->>'entry'=l->>'entry')<>1 THEN
       RAISE EXCEPTION 'Kiểm tra số lượng, giá trị và định khoản tài sản' USING ERRCODE='22023'; END IF;
     SELECT coalesce(card.soluong_dauky,0)+coalesce(sum(q),0),coalesce(card.nguyengia,0)+coalesce(sum(a),0) INTO available,cost
       FROM (SELECT soluong q,thanh_tien a FROM public.tblchungtu_dtl_tangtaisan WHERE mst=v.mst AND ma_taisan=card.ma_taisan AND
          (tk_no,tk_no_ma_kho,tk_no_ma_nhom)=(card.sohieutk,card.ma_kho,card.ma_nhom) AND ngay_ct::date<=v.day
          UNION ALL SELECT -soluong,-thanh_tien FROM public.tblchungtu_dtl_giamtaisan WHERE mst=v.mst AND ma_taisan=card.ma_taisan
          AND (tk_co,tk_co_ma_kho,tk_co_ma_nhom)=(card.sohieutk,card.ma_kho,card.ma_nhom) AND ngay_ct::date<=v.day) changes;
     IF v.kind='khauhaotaisan' THEN
       IF EXISTS(SELECT FROM public.tblchungtu_dtl_khaohao WHERE mst=v.mst AND (ma_taisan,sohieutk,ma_kho,ma_nhom)=
         (card.ma_taisan,card.sohieutk,card.ma_kho,card.ma_nhom) AND date_trunc('month',ngay_ct)=date_trunc('month',v.day::timestamp)) THEN
         RAISE EXCEPTION 'Thẻ đã phân bổ trong tháng' USING ERRCODE='23505'; END IF;
       SELECT coalesce(card.haomon_luyke,0)+coalesce(sum(muctrich),0)+amount INTO accumulated FROM public.tblchungtu_dtl_khaohao
         WHERE mst=v.mst AND (ma_taisan,sohieutk,ma_kho,ma_nhom)=(card.ma_taisan,card.sohieutk,card.ma_kho,card.ma_nhom) AND ngay_ct::date<=v.day;
       IF qty>available OR accumulated>cost THEN RAISE EXCEPTION 'Vượt giá trị phân bổ còn lại' USING ERRCODE='22023'; END IF;
       INSERT INTO public.tblchungtu_dtl_khaohao(id,mst,hdr_id,ngay_ct,sohieutk,ma_kho,ma_nhom,ma_taisan,ten_taisan,soluong,
         sohieutk_khauhao,taikhoan_phanbo,nguyengia,haomon_luyke,giatri_conlai,muctrich)
         VALUES(header||'K'||n,v.mst,header,v.day,card.sohieutk,card.ma_kho,card.ma_nhom,card.ma_taisan,card.ten_taisan,qty,
         linked->>'credit',linked->>'debit',cost,accumulated,cost-accumulated,amount);
     ELSE
       is_in:=v.kind='tangtaisan';
       IF NOT is_in AND (qty>available OR amount>cost) THEN RAISE EXCEPTION 'Vượt tài sản hiện có' USING ERRCODE='22023'; END IF;
       EXECUTE format('insert into public.%I(id,mst,hdr_id,ngay_ct,tk_no,tk_co,tk_no_ma_kho,tk_co_ma_kho,tk_no_ma_nhom,tk_co_ma_nhom,
         ma_taisan,ten_taisan,dvt,soluong,thanh_tien,dong_hachtoan) values($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16)',
         CASE WHEN is_in THEN 'tblchungtu_dtl_tangtaisan' ELSE 'tblchungtu_dtl_giamtaisan' END)
         USING header||'T'||n,v.mst,header,v.day,linked->>'debit',linked->>'credit',CASE WHEN is_in THEN card.ma_kho END,
           CASE WHEN NOT is_in THEN card.ma_kho END,CASE WHEN is_in THEN card.ma_nhom END,CASE WHEN NOT is_in THEN card.ma_nhom END,
           card.ma_taisan,card.ten_taisan,card.dvt,qty,amount,counter;
     END IF;
   END LOOP;
 END IF;
 RETURN header;
END $$;

COMMIT;
