-- C188-C192 and the legacy voucher entry point. Errors abort the service transaction.
begin;

create or replace procedure portal_v2.review_queue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    
begin
    open p_result for select v.id,v.day,v.kind,v.title,v.state,v.version,v.header_id,
                   coalesce(v.voucher_number,h.kyhieu_ct) as voucher_number,coalesce(v.stt_gs,h.stt_gs) as stt_gs,
                   v.payload::text as body,v.history::text as history,
                   v.signing_required,v.signed_by,v.approved_by,exists(select from portal_v2.voucher_signer s where s.mst=v.mst and s.uid=m.uid)
                   and v.approved_by<>m.uid and v.author<>m.uid as may_sign,v.author=m.uid as mine, m.reviewer and v.author<>m.uid as may_review,
                   portal_v2.invoice_status(v.mst,v.header_id) as invoice_status,
                   case when v.header_id is null then '[]'::jsonb else portal_v2.invoice_lines(v.mst,v.header_id) end as invoice_lines
            from portal_v2.voucher_review v join purchase.member m using(mst)
            left join public.tblchungtu_hdr h on h.mst=v.mst and h.id=v.header_id
            where m.mst=v_mst and m.uid=actor and (m.reviewer or v.author=m.uid) and extract(year from v.day)=(args->>'year')::int
            order by v.day desc,v.id;
end $$;

create or replace procedure portal_v2.review_assign_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    login text := args->>'username';
    can_review boolean := (args->>'reviewer')::boolean;
begin
    if not exists(select from portal_v2.unit_access where mst=v_mst and user_id=actor and role='manager' for share)
    then raise sqlstate 'V0403' using message='Yêu cầu không hợp lệ.'; end if;
    insert into purchase.unit(mst,name) select tax_code,k_name from public.k_orgs where tax_code=v_mst on conflict do nothing;
    insert into purchase.member(uid,mst,reviewer)
            select u.u_id,p.mst,can_review from purchase.unit p cross join public.k_users u
            where p.mst=v_mst and u.username=login
              -- Users of the unit itself count as well as people granted access to it.
              and (exists(select from public.k_orgs k where k.u_id=u.org_u_id and k.tax_code=p.mst) or exists(select from portal_v2.unit_access g where g.mst=p.mst and g.user_id=u.u_id))
            on conflict(uid,mst) do update set reviewer=excluded.reviewer;
    if not found then raise sqlstate 'V0400' using message='Chọn người đã được cấp quyền vào sổ doanh nghiệp.'; end if;
    if (args->>'signer')::boolean then
        if not can_review then raise sqlstate 'V0400' using message='Phân công người ký cho sổ Pro.'; end if;
        insert into portal_v2.voucher_signer(mst,uid)
                  select c.mst,u.u_id from commerce.unit c join commerce.workspace w on c.workspace=w.id
                  cross join public.k_users u where c.mst=v_mst and w.plan='Pro' and u.username=login on conflict do nothing;
        if not found and not exists(select from portal_v2.voucher_signer s join public.k_users u on s.uid=u.u_id
            where s.mst=v_mst and u.username=login)
        then raise sqlstate 'V0400' using message='Phân công người ký cho sổ Pro.'; end if;
    else
        delete from portal_v2.voucher_signer s using public.k_users u where u.u_id=s.uid and s.mst=v_mst and u.username=login;
    end if;
    open p_result for select true as ok;
end $$;

create or replace procedure portal_v2.review_period_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    m date := (args->>'month')::date;
    is_opened boolean := (args->>'open')::boolean;
begin
    if not exists(select from portal_v2.unit_access where mst=v_mst and user_id=actor and role='manager' for share)
    then raise sqlstate 'V0403' using message='Yêu cầu không hợp lệ.'; end if;
    insert into purchase.unit(mst,name) select tax_code,k_name from public.k_orgs where tax_code=v_mst on conflict do nothing;
    if m is null or extract(day from m)<>1 then raise sqlstate 'V0400' using message='Chọn tháng kế toán.'; end if;
    insert into purchase.period(mst,month,is_open) select p.mst,m::date,is_opened from purchase.unit p
            join public.tbldmnamtaichinh y on y.mst=p.mst where p.mst=v_mst and y.namtc=extract(year from m)
            on conflict(mst,month) do update set is_open=excluded.is_open;
    if not found then raise sqlstate 'V0400' using message='Chưa mở sổ hoặc năm tài chính.'; end if;
    if not is_opened then
        insert into portal_v2.period_lock(mst,month,locked_by) values(v_mst,m,actor) on conflict do nothing;
        if found then
            insert into portal_v2.period_log(mst,month,action,reason,actor) values(v_mst,m,'lock','',actor);
        end if;
    elsif exists(select from portal_v2.period_lock where mst=v_mst and month=m) then
        raise sqlstate 'V0409' using message='Kỳ này đã khóa sổ. Mở khóa ở màn Khóa sổ theo kỳ, kèm lý do.';
    end if;
    open p_result for select true as ok;
end $$;

create or replace procedure portal_v2.review_enabled_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    
begin
    open p_result for select exists(select from commerce.unit where mst=v_mst)
        or exists(select from purchase.unit where mst=v_mst) as enabled;
end $$;

create or replace procedure portal_v2.review_decide_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    vid uuid := (args->>'id')::uuid;
    rights record;
    v portal_v2.voucher_review%rowtype;
    v_day date;
    op text := args->>'action';
    next_state text;
    hdr text;
    v_num text;
    v_stt integer;
    warnings jsonb := '[]';
begin
    select * into v from portal_v2.voucher_review where mst=v_mst and id=vid for update;
    if not found then raise sqlstate 'V0404' using message='Yêu cầu không hợp lệ.'; end if;
    hdr := v.header_id;
    v_num := v.voucher_number;
    v_stt := v.stt_gs;
    v_day := v.day;
    if extract(year from v_day)::text is distinct from args->>'year' then
        raise sqlstate 'V0400' using message='Chọn đúng năm làm việc.';
    end if;
    select m.reviewer,p.is_open,u.opened into rights from purchase.member m join purchase.period p using(mst)
    left join commerce.unit u using(mst) where m.uid=actor and m.mst=v_mst and p.month=date_trunc('month',v_day)::date for share of m,p;
    if not found then raise sqlstate 'V0403' using message='Cần phân công người làm việc và mở kỳ của đơn vị.'; end if;
    if rights.is_open is not true or v_day<rights.opened then
        perform portal_v2.fail('V0400','period_locked','Kỳ đã khóa hoặc ngày chứng từ trước ngày mở sổ.');
    end if;
    if exists(select from portal_v2.period_lock where mst=v_mst and month=date_trunc('month',v_day)::date) then
        perform portal_v2.fail('V0400','period_locked','Kỳ đã khóa sổ. Nhờ quản trị đơn vị mở khóa kỳ.');
    end if;
    if rights.reviewer is not true or actor=v.author then raise sqlstate 'V0403' using message='Yêu cầu không hợp lệ.'; end if;
    if op='post' and v.state='posted' then
        open p_result for select v.state,v.version,hdr as header_id,
            coalesce(v.voucher_number,h.kyhieu_ct) as voucher_number,coalesce(v.stt_gs,h.stt_gs) as stt_gs,
            coalesce((select e.value->'warnings' from jsonb_array_elements(v.history) e where e.value->>'action'='post' limit 1),'[]'::jsonb) as warnings
            from (values (hdr)) as ref(id) left join public.tblchungtu_hdr h on h.mst=v_mst and h.id=ref.id;
        return;
    end if;
    if v.state='approved' and (args->>'version')::int=v.version-1 and v.history->-1->>'action'=op
        and ((op='approve' and v.approved_by=actor) or (op='sign' and v.signing_required and v.signed_by=actor)) then
        open p_result for select v.state,v.version,hdr as header_id,v_num as voucher_number,v_stt as stt_gs,
            coalesce(v.history->-1->'warnings','[]'::jsonb) as warnings;
        return;
    end if;
    -- A second click on Return gets the first answer (SPEC H3).
    if op='return' and v.state='returned' and (args->>'version')::int=v.version-1
        and v.history->-1->>'action'='return' and v.history->-1->>'actor'=actor then
        open p_result for select v.state,v.version,hdr as header_id,v_num as voucher_number,v_stt as stt_gs,'[]'::jsonb as warnings;
        return;
    end if;
    if (args->>'version')::int is distinct from v.version then
        raise sqlstate 'V0409' using message='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.';
    end if;
    if op='approve' and v.state='pending' then next_state := 'approved';
    elsif op='sign' and v.state='approved' and v.signing_required and v.signed_by is null then
        if actor=v.approved_by or not exists(select from portal_v2.voucher_signer where mst=v_mst and uid=actor) then
            raise sqlstate 'V0403' using message='Cần người ký độc lập.';
        end if;
        next_state := 'approved';
    elsif op='return' and v.state='pending' and (args->>'validReason')::boolean then next_state := 'returned';
    elsif op='post' and v.state='approved' then
        if v.signing_required and v.signed_by is null then raise sqlstate 'V0400' using message='Chứng từ cần chữ ký cấp hai.'; end if;
        begin
            hdr := portal_v2.post_voucher(v,actor);
            select kyhieu_ct,stt_gs into strict v_num,v_stt from public.tblchungtu_hdr where mst=v_mst and id=hdr;
        exception
            when unique_violation then perform portal_v2.fail('V0409','invoice_duplicate','Hóa đơn hoặc mã chứng từ đã có trong sổ.');
            when no_data_found or too_many_rows then raise sqlstate 'V0400' using message='Kiểm tra mã, tài khoản, kho và nhóm trên thẻ tài sản.';
            when data_exception then raise sqlstate 'V0400' using message='Kiểm tra tài khoản, ngày, kho, số tiền và thông tin hóa đơn.';
        end;
        next_state := 'posted';
    else raise sqlstate 'V0400' using message='Kiểm tra trạng thái, thao tác và lý do trả lại.';
    end if;
    -- Posting keeps the stock warnings it computed under the lock; approval shows the current balance to the reviewer.
    if op='post' then
        warnings := coalesce(nullif(current_setting('portal_v2.stock_warnings', true),'')::jsonb,'[]')
            || portal_v2.stock_detail_warnings(v_mst,v.payload);
    elsif op in ('approve','sign') then
        warnings := portal_v2.stock_warnings(v_mst,v_day,v.payload) || portal_v2.stock_detail_warnings(v_mst,v.payload);
    end if;
    if op='sign' or (op='approve' and not v.signing_required) then
        v_num := coalesce(nullif(btrim(v.voucher_number),''),portal_v2.next_voucher_number(
            v_mst,extract(year from v_day)::int,portal_v2.voucher_kind_code(v.kind),'voucher_review',v.id::text));
    end if;
    update portal_v2.voucher_review set state=next_state,version=version+1,header_id=hdr,
        voucher_number=coalesce(v_num,voucher_number),stt_gs=coalesce(v_stt,stt_gs),
        approved_by=case when op='approve' then actor else approved_by end,
        signed_by=case when op='sign' then actor else signed_by end,
        history=history||jsonb_build_object('action',op,'actor',actor,'reason',args->>'reason','at',now(),'warnings',warnings)
    where mst=v_mst and id=vid;
    open p_result for select next_state as state,v.version+1 as version,hdr as header_id,v_num as voucher_number,v_stt as stt_gs,
        warnings as warnings;
end $$;

create or replace function portal_v2.payload_invoice_status(p_payload jsonb, p_pending boolean) returns text
language sql immutable as $$
    select case when p_pending and bool_or(portal_v2.invoice_blank(x)) then 'pending'
                when count(*) > 0 and bool_and(not portal_v2.invoice_blank(x)) then 'issued' end
    from jsonb_array_elements(portal_v2.rows_of(p_payload,'invoiceOut')) x;
$$;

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
    v_kind text := args->>'kind';
    l jsonb; n integer := 0; is_in boolean; item text; wh text; qty numeric;
    v_email text := nullif(btrim(doc#>>'{header,email}'),'');
    v_payment text := nullif(btrim(doc#>>'{header,hinhThucTT}'),'');
    v_side record; v_src text; v_detail text;
    v_tk text; v_grp text; v_resolved_grp text; v_groups integer; v_locked boolean;
    v_has_year_items boolean; v_field text; v_raw text; v_link integer;
    setting portal_v2.voucher_setting;
    v_code text; v_number text; warnings jsonb;
begin
    -- The same request for a voucher already waiting, approved or posted gets the earlier answer (SPEC H1).
    select * into v from portal_v2.voucher_review where mst=v_mst and id=vid for update;
    if found then
        if v.author<>actor then raise sqlstate 'V0409' using message='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.'; end if;
        if v.state<>'returned' then
            if (v.payload,v.day,v.kind,v.title) is distinct from (doc,v_day,args->>'kind',args->>'title') then
                raise sqlstate 'V0409' using message='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.';
            end if;
            open p_result for select v.id,v.state,v.version,v.header_id,v.voucher_number,v.stt_gs,
                case when v.header_id is null
                    then portal_v2.payload_invoice_status(v.payload,(portal_v2.unit_setting(v_mst)).pending_invoice)
                    else portal_v2.invoice_status(v_mst,v.header_id) end as invoice_status,
                coalesce((select e.value->'warnings' from jsonb_array_elements(v.history) with ordinality e(value,n)
                    where e.value->>'action' in ('submit','resubmit') order by e.n desc limit 1),'[]'::jsonb) as warnings;
            return;
        end if;
        -- A late copy of an earlier request must not undo a return (SPEC H2).
        if args ? 'version' and (args->>'version')::int is distinct from v.version then
            raise sqlstate 'V0409' using message='Chứng từ đã bị trả lại sau yêu cầu này. Tải lại trước khi gửi.';
        end if;
    end if;
    select m.reviewer,p.is_open,u.opened into rights from purchase.member m join purchase.period p using(mst)
    left join commerce.unit u using(mst) where m.uid=actor and m.mst=v_mst and p.month=date_trunc('month',v_day)::date for share of m,p;
    if not found then raise sqlstate 'V0403' using message='Cần phân công người làm việc và mở kỳ của đơn vị.'; end if;
    if rights.is_open is not true or v_day<rights.opened then
        perform portal_v2.fail('V0400','period_locked','Kỳ đã khóa hoặc ngày chứng từ trước ngày mở sổ.');
    end if;
    if exists(select from portal_v2.period_lock where mst=v_mst and month=date_trunc('month',v_day)::date) then
        perform portal_v2.fail('V0400','period_locked','Kỳ đã khóa sổ. Nhờ quản trị đơn vị mở khóa kỳ.');
    end if;
    if exists(select from jsonb_array_elements(doc->'entries') entry_row cross join lateral (values (entry_row->>'debit'),(entry_row->>'credit')) k(code)
        where not exists(select from public.tbldmtaikhoan a where a.mst=v_mst and a.sohieutk=k.code and a.trang_thai=1))
    then raise sqlstate 'V0400' using message='Có tài khoản chưa mở trong sổ của đơn vị.'; end if;
    if extract(year from v_day)::text<>args->>'year' then
        raise sqlstate 'V0400' using message='Ngày chứng từ thuộc năm khác năm làm việc.';
    end if;
    IF length(v_email)>254 OR v_email !~ '^[^\s@]+@[^\s@]+\.[^\s@]+$' THEN
        RAISE EXCEPTION 'Email đối tác không hợp lệ.' USING ERRCODE='V0400';
    END IF;
    IF length(btrim(doc#>>'{header,soTaiKhoan}'))>50 OR length(btrim(doc#>>'{header,nganHang}'))>150 THEN
        RAISE EXCEPTION 'Số tài khoản tối đa 50 ký tự, tên ngân hàng tối đa 150 ký tự.' USING ERRCODE='V0400';
    END IF;
    if coalesce(btrim(doc#>>'{header,tenDonVi}'),'')='' and coalesce(btrim(doc#>>'{header,tenNguoiGiaoDich}'),'')='' then
        perform portal_v2.fail('V0400','validation_failed','Nhập Tên đơn vị hoặc Người giao dịch. Khách lẻ thì ghi "Khách lẻ".',
            'header', null, 'tenDonVi');
    end if;
    perform portal_v2.check_account_details(v_mst, doc->'entries', true);
    v_has_year_items := EXISTS (SELECT FROM public.tbldmvattu_hanghoa x
        WHERE x.mst=v_mst AND x.trang_thai=1 AND (x.nam IS NULL OR x.nam=extract(year from v_day)::int));
    FOREACH tab IN ARRAY ARRAY['stockIn','stockOut'] LOOP
        is_in := tab='stockIn';
        n := 0;
        FOR l IN SELECT jsonb_array_elements(CASE WHEN jsonb_typeof(doc->tab)='array' THEN doc->tab ELSE '[]'::jsonb END) LOOP
            n := n+1;
            item := nullif(btrim(l->>'maVatTu'),'');
            wh := nullif(btrim(CASE WHEN is_in THEN l->>'maKhoNhap' ELSE l->>'maKhoXuat' END),'');
            v_tk := nullif(btrim(CASE WHEN is_in THEN l->>'tkNhap' ELSE l->>'tkXuat' END),'');
            v_grp := nullif(btrim(l->>'maNhom'),'');
            WITH matched AS (
                SELECT i.ma_nhom,i.sohieutk FROM public.tbldmvattu_hanghoa i
                WHERE i.mst=v_mst AND i.ma_kho=wh AND i.ma_vattu=item AND i.trang_thai=1
                  AND (v_tk IS NULL OR i.sohieutk = v_tk)
                  AND (NOT v_has_year_items OR i.nam IS NULL OR i.nam=extract(year from v_day)::int)
                  AND (v_grp IS NULL OR i.ma_nhom=v_grp)
            )
            SELECT count(distinct matched.ma_nhom),min(matched.ma_nhom),bool_or(EXISTS (
                SELECT FROM public.tbldmkhohang w WHERE w.mst=v_mst AND w.sohieutk = matched.sohieutk
                  AND w.ma_kho=wh AND coalesce(w.trang_thai,1)=0))
            INTO v_groups,v_resolved_grp,v_locked FROM matched;
            IF v_groups>1 THEN
                RAISE EXCEPTION 'Dòng % · Chọn Nhóm vật tư cho mã %.',n,item USING ERRCODE='V0400';
            ELSIF v_groups=0 OR v_locked THEN
                RAISE EXCEPTION 'Dòng % · Kiểm tra kho, nhóm và mã vật tư.',n USING ERRCODE='V0400';
            END IF;
            BEGIN
                v_raw := nullif(btrim(l->>'dongHachToan'),'');
                v_link := v_raw::integer;
                IF v_raw !~ '^[0-9]+$' OR v_link NOT BETWEEN 1 AND jsonb_array_length(doc->'entries') THEN
                    RAISE EXCEPTION 'Dòng % · Dòng hạch toán không hợp lệ.',n USING ERRCODE='V0400';
                END IF;
                FOREACH v_field IN ARRAY ARRAY['soLuong','soLuongTheoChungTu','donGiaVon','donGiaBan','thanhTien','thanhTienBan'] LOOP
                    v_raw := nullif(btrim(l->>v_field),'');
                    IF (v_field='soLuong' AND (v_raw IS NULL OR v_raw::numeric<=0))
                       OR v_raw::numeric<0 OR v_raw::numeric>='Infinity'::numeric THEN
                        RAISE EXCEPTION 'Dòng % · % không hợp lệ.',n,v_field USING ERRCODE='V0400';
                    END IF;
                END LOOP;
                qty := btrim(l->>'soLuong')::numeric;
                IF is_in AND nullif(btrim(l->>'thanhTien'),'') IS NULL AND nullif(btrim(l->>'donGiaBan'),'') IS NULL THEN
                    RAISE EXCEPTION 'Dòng % · Thiếu giá trị nhập kho.',n USING ERRCODE='V0400';
                END IF;
            EXCEPTION WHEN data_exception THEN
                RAISE EXCEPTION 'Dòng % · Kiểm tra số lượng, đơn giá, thành tiền và dòng hạch toán.',n USING ERRCODE='V0400';
            END;
        END LOOP;
    END LOOP;
    perform portal_v2.check_deduction(doc, case when upper(coalesce(nullif(btrim(doc->>'currency'),''),'VND'))='VND' then 0 else 2 end);
    setting := portal_v2.unit_setting(v_mst);
    if setting.pending_invoice then
        n := 0;
        for l in select jsonb_array_elements(portal_v2.rows_of(doc,'invoiceOut')) loop
            n := n+1;
            if (coalesce(btrim(l->>'soHoaDon'),'')='') <> (coalesce(btrim(l->>'ngayHoaDon'),'')='') then
                perform portal_v2.fail('V0400','validation_failed',format(
                    'Dòng %s · Nhập cả số và ngày hóa đơn, hoặc để trống cả hai nếu chờ phát hành.',n),
                    'invoiceOut', n, case when coalesce(btrim(l->>'soHoaDon'),'')='' then 'soHoaDon' else 'ngayHoaDon' end);
            end if;
        end loop;
    end if;
    foreach tab in array array['invoiceIn','invoiceOut'] loop
        for line in select value from jsonb_array_elements(case when jsonb_typeof(doc->tab)='array' then doc->tab else '[]'::jsonb end) loop
            num := btrim(coalesce(line->>'soHoaDon',''));
            tax := btrim(coalesce(line->>'maSoThue',''));
            -- Sales invoices are unique without the buyer's tax code, which may be empty (SPEC G13).
            if num='' or (tax='' and tab='invoiceIn') then continue; end if;
            series := coalesce(nullif(btrim(line->>'kyHieu'),''),doc#>>'{invoice,series}','');
            issue_day := coalesce(line->>'ngayHoaDon','');
            select exists(select from (
                select mst,mst_nguoi_muaban,kyhieu_hoadon,so_hoadon,ngay_hoadon from public.tblchungtu_dtl_hoadon where tab='invoiceIn'
                union all
                select mst,mst_nguoi_muaban,kyhieu_hoadon,so_hoadon,ngay_hoadon from public.tblchungtu_dtl_hoadon_banra where tab='invoiceOut'
            ) as h where h.mst=v_mst and (tab='invoiceOut' or h.mst_nguoi_muaban=tax) and upper(coalesce(h.kyhieu_hoadon,''))=upper(series)
                and h.so_hoadon=num and (portal_v2.voucher_day(issue_day) is null
                or extract(year from h.ngay_hoadon)=extract(year from portal_v2.voucher_day(issue_day)))) into posted;
            if posted then
                perform portal_v2.fail('V0409','invoice_duplicate','Hóa đơn ký hiệu '||series||' số '||num
                    ||case when tab='invoiceIn' then ' của MST '||tax else '' end||' đã có trong sổ.', tab, null, 'soHoaDon');
            end if;
            select q.title into queued from portal_v2.voucher_review q
                cross join lateral jsonb_array_elements(coalesce(q.payload->tab,'[]'::jsonb)) x
            where q.mst=v_mst and q.id<>vid and q.state in ('pending','approved','returned')
                and x->>'soHoaDon'=num and (tab='invoiceOut' or x->>'maSoThue'=tax)
                and (tab='invoiceIn' or portal_v2.voucher_day(issue_day) is null or portal_v2.voucher_day(x->>'ngayHoaDon') is null
                    or extract(year from portal_v2.voucher_day(x->>'ngayHoaDon'))=extract(year from portal_v2.voucher_day(issue_day)))
                and upper(coalesce(nullif(x->>'kyHieu',''),q.payload#>>'{invoice,series}',''))=upper(series) limit 1;
            if found then
                perform portal_v2.fail('V0409','invoice_duplicate','Hóa đơn ký hiệu '||series||' số '||num
                    ||' đang nằm trong chứng từ chờ duyệt "'||coalesce(queued,'')||'".', tab, null, 'soHoaDon');
            end if;
        end loop;
    end loop;
    v_code := portal_v2.voucher_kind_code(v_kind);
    perform portal_v2.assert_number_scope(v_mst,'voucher_review',vid::text,v_code,extract(year from v_day)::int);
    warnings := portal_v2.stock_warnings(v_mst,v_day,doc) || portal_v2.stock_detail_warnings(v_mst,doc);
    insert into portal_v2.voucher_review(mst,id,author,day,kind,title,payload,state,version,history,signing_required)
            values(v_mst,vid,actor,v_day,args->>'kind',args->>'title',doc::jsonb,'pending',1,jsonb_build_array(jsonb_build_object('action','submit','actor',actor::text,'at',now(),
                'pendingInvoice',setting.pending_invoice,'warnings',warnings)),exists(select from portal_v2.voucher_signer s join purchase.member p using(mst,uid)
                join public.k_users u on u.u_id=s.uid where s.mst=v_mst and p.reviewer
                and (exists(select from portal_v2.unit_access g where g.mst=s.mst and g.user_id=s.uid)
                  or exists(select from public.k_orgs k where k.u_id=u.org_u_id and k.tax_code=s.mst))))
            on conflict(mst,id) do nothing;
    select * into strict v from portal_v2.voucher_review where mst=v_mst and id=vid for update;
    if v.author<>actor then raise sqlstate 'V0409' using message='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.'; end if;
    if v.state='returned' then
        update portal_v2.voucher_review set day=v_day,kind=args->>'kind',title=args->>'title',payload=doc,
            state='pending',version=version+1,history=history||jsonb_build_object('action','resubmit','actor',actor,'at',now(),
                'pendingInvoice',setting.pending_invoice,'warnings',warnings)
        where mst=v_mst and id=vid;
    elsif (v.payload,v.day,v.kind,v.title) is distinct from (doc,v_day,args->>'kind',args->>'title') then
        raise sqlstate 'V0409' using message='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.';
    end if;
    -- Number at submit when the unit numbers on creation, or take the number the draft already has.
    if (select r.voucher_number is null from portal_v2.voucher_review r where r.mst=v_mst and r.id=vid) then
        select n.voucher_number into v_number from portal_v2.voucher_number_registry n
            where n.mst=v_mst and n.source_type='voucher_review' and n.source_id=vid::text;
        if v_number is null and setting.numbering='on_create' then
            v_number := portal_v2.next_voucher_number(v_mst,extract(year from v_day)::int,v_code,'voucher_review',vid::text);
        end if;
        if v_number is not null then
            update portal_v2.voucher_review set voucher_number=v_number where mst=v_mst and id=vid;
        end if;
    end if;
    if coalesce(doc#>>'{header,luuTaiKhoan}','') <> 'false' then
        perform portal_v2.upsert_partner_bank_account(v_mst,doc#>>'{header,maSoThue}',
            doc#>>'{header,soTaiKhoan}',doc#>>'{header,nganHang}',false);
    end if;
    open p_result for select id,state,version,header_id,voucher_number,stt_gs,
        portal_v2.payload_invoice_status(doc,setting.pending_invoice) as invoice_status, warnings as warnings
        from portal_v2.voucher_review where mst=v_mst and id=vid;
end $$;

-- Fill in the number of a sales invoice after posting (SPEC G10 to G12). Money and the voucher date stay as posted.
create or replace procedure portal_v2.review_invoice_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    vid uuid := (args->>'id')::uuid;
    v portal_v2.voucher_review%rowtype;
    old public.tblchungtu_dtl_hoadon_banra%rowtype;
    v_line integer := (args->>'line')::integer;
    v_form text := coalesce(btrim(args->>'mauHoaDon'),'');
    v_series text := coalesce(btrim(args->>'kyHieu'),'');
    v_num text := coalesce(btrim(args->>'soHoaDon'),'');
    v_lookup text := coalesce(btrim(args->>'maTraCuu'),'');
    v_reason text := coalesce(btrim(args->>'reason'),'');
    v_date date := portal_v2.voucher_day(args->>'ngayHoaDon');
    reviewer boolean;
    taken integer;
begin
    select * into v from portal_v2.voucher_review where mst=v_mst and id=vid for update;
    if not found then perform portal_v2.fail('V0404','not_found','Không tìm thấy chứng từ.'); end if;
    select m.reviewer into reviewer from purchase.member m where m.uid=actor and m.mst=v_mst for share;
    if reviewer is null or (v.author<>actor and not reviewer) then
        perform portal_v2.fail('V0404','not_found','Không tìm thấy chứng từ.');
    end if;
    if extract(year from v.day)::text is distinct from args->>'year' then
        perform portal_v2.fail('V0400','validation_failed','Chọn đúng năm làm việc.');
    end if;
    if v.state<>'posted' or v.header_id is null then
        perform portal_v2.fail('V0400','validation_failed','Chứng từ chưa ghi sổ.');
    end if;
    select * into old from public.tblchungtu_dtl_hoadon_banra
        where mst=v_mst and hdr_id=v.header_id and id=v.header_id||'B'||v_line for update;
    if not found then perform portal_v2.fail('V0404','not_found','Không tìm thấy dòng hóa đơn.'); end if;
    if v_num='' or length(v_num)>15 then
        perform portal_v2.fail('V0400','validation_failed','Nhập số hóa đơn, tối đa 15 ký tự.','invoiceOut',v_line,'soHoaDon');
    end if;
    if v_date is null then
        perform portal_v2.fail('V0400','validation_failed','Ngày hóa đơn không hợp lệ.','invoiceOut',v_line,'ngayHoaDon');
    end if;
    if length(v_form)>20 or length(v_series)>20 or length(v_lookup)>50 or length(v_reason)>500 then
        perform portal_v2.fail('V0400','validation_failed','Mẫu số, ký hiệu tối đa 20 ký tự, mã tra cứu 50, lý do 500.','invoiceOut',v_line,'kyHieu');
    end if;
    if old.trang_thai_phat_hanh='issued' and (coalesce(old.mau_hoadon,''),coalesce(old.kyhieu_hoadon,''),old.so_hoadon,
            old.ngay_hoadon::date,coalesce(old.ma_tra_cuu,'')) is not distinct from (v_form,v_series,v_num,v_date,v_lookup) then
        open p_result for select v.state,v.version,portal_v2.invoice_status(v_mst,v.header_id) as invoice_status,
            portal_v2.invoice_lines(v_mst,v.header_id) as invoice_lines;
        return;
    end if;
    if old.trang_thai_phat_hanh='issued' and old.nguon_cap_nhat='manual' then
        if not reviewer or actor=v.author then
            perform portal_v2.fail('V0403','not_allowed','Hóa đơn đã điền chỉ người duyệt được sửa.');
        end if;
        if v_reason='' then
            perform portal_v2.fail('V0400','validation_failed','Nhập lý do sửa hóa đơn.','invoiceOut',v_line,'reason');
        end if;
    elsif old.trang_thai_phat_hanh is distinct from 'pending' then
        perform portal_v2.fail('V0409','invoice_already_issued','Dòng này đã có hóa đơn khi ghi sổ. Lập chứng từ điều chỉnh.');
    end if;
    if (args->>'version')::int is distinct from v.version then
        perform portal_v2.fail('V0409','version_conflict','Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.');
    end if;
    -- No way around a locked month: neither the voucher month nor any invoice month involved (SPEC G11).
    if exists(select from (values (v.day),(v_date),(old.ngay_hoadon::date)) d(day) where d.day is not null and (
            exists(select from portal_v2.period_lock l where l.mst=v_mst and l.month=date_trunc('month',d.day)::date)
            or exists(select from purchase.period p where p.mst=v_mst and p.month=date_trunc('month',d.day)::date and not p.is_open))) then
        perform portal_v2.fail('V0400','period_locked','Kỳ của chứng từ hoặc của ngày hóa đơn đã khóa. Mở khóa kỳ trước.');
    end if;
    perform pg_advisory_xact_lock(hashtextextended(concat_ws('|',v_mst,'tblchungtu_dtl_hoadon_banra',upper(v_series),v_num,extract(year from v_date)),0));
    select count(*) into taken from public.tblchungtu_dtl_hoadon_banra h
        where h.mst=v_mst and upper(coalesce(h.kyhieu_hoadon,''))=upper(v_series) and h.so_hoadon=v_num
          and extract(year from h.ngay_hoadon)=extract(year from v_date) and h.hdr_id<>v.header_id;
    if taken>0 then
        perform portal_v2.fail('V0409','invoice_duplicate',format('Hóa đơn ký hiệu %s số %s đã có trong sổ.',v_series,v_num),
            'invoiceOut',v_line,'soHoaDon');
    end if;
    update public.tblchungtu_dtl_hoadon_banra set mau_hoadon=v_form,kyhieu_hoadon=v_series,so_hoadon=v_num,ngay_hoadon=v_date,
        trang_thai_phat_hanh='issued',nguon_cap_nhat='manual',ma_tra_cuu=nullif(v_lookup,''),nguoi_cap_nhat=actor,thoi_gian_cap_nhat=now()
        where mst=v_mst and hdr_id=v.header_id and id=old.id;
    update portal_v2.voucher_review set version=version+1,history=history||jsonb_build_object(
        'action','invoice','actor',actor,'at',now(),'line',v_line,'reason',v_reason,
        'old',jsonb_build_object('mauHoaDon',old.mau_hoadon,'kyHieu',old.kyhieu_hoadon,'soHoaDon',old.so_hoadon,
            'ngayHoaDon',old.ngay_hoadon::date,'maTraCuu',old.ma_tra_cuu),
        'new',jsonb_build_object('mauHoaDon',v_form,'kyHieu',v_series,'soHoaDon',v_num,'ngayHoaDon',v_date,'maTraCuu',v_lookup))
        where mst=v_mst and id=vid;
    open p_result for select v.state,v.version+1 as version,portal_v2.invoice_status(v_mst,v.header_id) as invoice_status,
        portal_v2.invoice_lines(v_mst,v.header_id) as invoice_lines;
end $$;

revoke execute on procedure portal_v2.review_queue_v1(text,refcursor),
    portal_v2.review_assign_v1(text,refcursor),
    portal_v2.review_period_v1(text,refcursor),
    portal_v2.review_enabled_v1(text,refcursor),
    portal_v2.review_decide_v1(text,refcursor),
    portal_v2.review_submit_v1(text,refcursor),
    portal_v2.review_invoice_v1(text,refcursor) from public;
revoke execute on function portal_v2.payload_invoice_status(jsonb,boolean) from public;
commit;
