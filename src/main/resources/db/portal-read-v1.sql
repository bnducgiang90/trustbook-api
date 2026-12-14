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
    when 'PARTNER_BANKS' then
        source_sql := $view$
            select partner,code,name,is_default::text as is_default from (
                select distinct on (partner, code) partner,code,name,is_default
                from scope s cross join lateral (
                    select b.partner_tax_code partner,b.account_number code,b.bank_name name,
                           b.is_default,b.updated_at,1 priority
                    from portal_v2.partner_bank_account b where b.mst=s.mst
                    union all
                    select btrim(c.mst_kh_ncc),btrim(c.tai_khoan),coalesce(btrim(c.ngan_hang),''),true,null,2
                    from public.tbldmkhachhang c where c.mst=s.mst and coalesce(c.trang_thai,1)=1
                    union all
                    select btrim(v.mst_kh_ncc),btrim(v.tai_khoan),coalesce(btrim(v.ngan_hang),''),true,null,3
                    from public.tbldmnhacungcap v where v.mst=s.mst and coalesce(v.trang_thai,1)=1
                ) u
                where nullif(btrim(partner),'') is not null and nullif(btrim(code),'') is not null
                  and (s.ref='' or partner=btrim(s.ref))
                order by partner,code,priority asc,is_default desc,(nullif(name,'') is null) asc,updated_at desc nulls last
            ) chosen
        $view$;
        sort_sql := 'partner, is_default desc, code';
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
              coalesce(nullif(btrim(c.tai_khoan),''),nullif(btrim(v.tai_khoan),''),pb.account_number) bank_account,
              case when nullif(btrim(c.tai_khoan),'') is not null then coalesce(btrim(c.ngan_hang),'')
                   when nullif(btrim(v.tai_khoan),'') is not null then coalesce(btrim(v.ngan_hang),'')
                   else pb.bank_name end bank,
              coalesce(nullif(btrim(c.email),''),nullif(btrim(v.email),'')) email
            from customers c full join suppliers v on c.mst_kh_ncc=v.mst_kh_ncc and nullif(trim(c.mst_kh_ncc),'') is not null
              and c.copies=1 and v.copies=1
            left join lateral (
                select b.account_number,b.bank_name from portal_v2.partner_bank_account b
                where b.mst=coalesce(c.mst,v.mst) and b.partner_tax_code=coalesce(c.mst_kh_ncc,v.mst_kh_ncc)
                order by b.is_default desc,b.updated_at desc,b.account_number limit 1
            ) pb on true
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
