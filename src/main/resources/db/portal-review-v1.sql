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
                   and v.approved_by<>m.uid and v.author<>m.uid as may_sign,v.author=m.uid as mine, m.reviewer and v.author<>m.uid as may_review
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
        raise sqlstate 'V0400' using message='Kỳ đã khóa hoặc ngày chứng từ trước ngày mở sổ.';
    end if;
    if exists(select from portal_v2.period_lock where mst=v_mst and month=date_trunc('month',v_day)::date) then
        raise sqlstate 'V0400' using message='Kỳ đã khóa sổ. Nhờ quản trị đơn vị mở khóa kỳ.';
    end if;
    if rights.reviewer is not true or actor=v.author then raise sqlstate 'V0403' using message='Yêu cầu không hợp lệ.'; end if;
    if op='post' and v.state='posted' then
        open p_result for select v.state,v.version,hdr as header_id,
            coalesce(v.voucher_number,h.kyhieu_ct) as voucher_number,coalesce(v.stt_gs,h.stt_gs) as stt_gs
            from (values (hdr)) as ref(id) left join public.tblchungtu_hdr h on h.mst=v_mst and h.id=ref.id;
        return;
    end if;
    if v.state='approved' and (args->>'version')::int=v.version-1 and v.history->-1->>'action'=op
        and ((op='approve' and v.approved_by=actor) or (op='sign' and v.signing_required and v.signed_by=actor)) then
        open p_result for select v.state,v.version,hdr as header_id,v_num as voucher_number,v_stt as stt_gs;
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
            when unique_violation then raise sqlstate 'V0409' using message='Hóa đơn hoặc mã chứng từ đã có trong sổ.';
            when no_data_found or too_many_rows then raise sqlstate 'V0400' using message='Kiểm tra mã, tài khoản, kho và nhóm trên thẻ tài sản.';
            when data_exception then raise sqlstate 'V0400' using message='Kiểm tra tài khoản, ngày, kho, số tiền và thông tin hóa đơn.';
        end;
        next_state := 'posted';
    else raise sqlstate 'V0400' using message='Kiểm tra trạng thái, thao tác và lý do trả lại.';
    end if;
    if op='sign' or (op='approve' and not v.signing_required) then
        v_num := coalesce(nullif(btrim(v.voucher_number),''),portal_v2.next_voucher_number(
            v_mst,extract(year from v_day)::int,portal_v2.voucher_kind_code(v.kind),'voucher_review',v.id::text));
    end if;
    update portal_v2.voucher_review set state=next_state,version=version+1,header_id=hdr,
        voucher_number=coalesce(v_num,voucher_number),stt_gs=coalesce(v_stt,stt_gs),
        approved_by=case when op='approve' then actor else approved_by end,
        signed_by=case when op='sign' then actor else signed_by end,
        history=history||jsonb_build_object('action',op,'actor',actor,'reason',args->>'reason','at',now())
    where mst=v_mst and id=vid;
    open p_result for select next_state as state,v.version+1 as version,hdr as header_id,v_num as voucher_number,v_stt as stt_gs;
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
    v_kind text := args->>'kind';
    l jsonb; n integer := 0; is_in boolean; item text; wh text; qty numeric;
    v_email text := nullif(btrim(doc#>>'{header,email}'),'');
    v_payment text := nullif(btrim(doc#>>'{header,hinhThucTT}'),'');
    v_side record; v_src text; v_detail text;
    v_tk text; v_grp text; v_resolved_grp text; v_groups integer; v_locked boolean;
    v_has_year_items boolean; v_field text; v_raw text; v_link integer;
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
    if exists(select from jsonb_array_elements(doc->'entries') entry_row cross join lateral (values (entry_row->>'debit'),(entry_row->>'credit')) k(code)
        where not exists(select from public.tbldmtaikhoan a where a.mst=v_mst and a.sohieutk=k.code and a.trang_thai=1))
    then raise sqlstate 'V0400' using message='Có tài khoản chưa mở trong sổ của đơn vị.'; end if;
    if extract(year from v_day)::text<>args->>'year' then
        raise sqlstate 'V0400' using message='Ngày chứng từ thuộc năm khác năm làm việc.';
    end if;
    IF v_kind IN ('phieuthutienmat','phieuchitienmat') THEN
        IF upper(v_payment)<>'TM' AND lower(v_payment)<>'tiền mặt' THEN
            RAISE EXCEPTION 'Phiếu thu/chi tiền mặt bắt buộc hình thức thanh toán là Tiền mặt (TM).' USING ERRCODE='V0400';
        END IF;
        v_payment := 'TM';
    END IF;
    IF length(v_email)>254 OR v_email !~ '^[^\s@]+@[^\s@]+\.[^\s@]+$' THEN
        RAISE EXCEPTION 'Email đối tác không hợp lệ.' USING ERRCODE='V0400';
    END IF;
    IF length(btrim(doc#>>'{header,soTaiKhoan}'))>50 OR length(btrim(doc#>>'{header,nganHang}'))>150 THEN
        RAISE EXCEPTION 'Số tài khoản tối đa 50 ký tự, tên ngân hàng tối đa 150 ký tự.' USING ERRCODE='V0400';
    END IF;
    FOR l IN SELECT jsonb_array_elements(doc->'entries') LOOP
        n := n+1;
        FOR v_side IN SELECT * FROM (VALUES
            (l->>'debit',l->>'chiTietNo','Nợ'), (l->>'credit',l->>'chiTietCo','Có')
        ) AS sides(acct,detail,label) LOOP
            v_src := portal_v2.account_detail_source(v_mst,v_side.acct);
            IF v_src IS NULL THEN CONTINUE; END IF;
            v_detail := nullif(btrim(v_side.detail),'');
            IF v_detail IS NULL OR NOT (CASE v_src
                WHEN 'customer' THEN EXISTS (SELECT FROM public.tbldmkhachhang c
                    WHERE c.mst=v_mst AND coalesce(c.trang_thai,1)=1 AND v_detail IN (c.id::text,c.mst_kh_ncc))
                WHEN 'supplier' THEN EXISTS (SELECT FROM public.tbldmnhacungcap s
                    WHERE s.mst=v_mst AND coalesce(s.trang_thai,1)=1 AND v_detail IN (s.id::text,s.mst_kh_ncc))
                ELSE EXISTS (SELECT FROM public.tbldmtaikhoan_chitiet a
                    WHERE a.mst=v_mst AND a.sohieutk=v_side.acct AND a.ma_chitiet=v_detail AND coalesce(a.trang_thai,1)=1)
            END) THEN
                RAISE EXCEPTION 'Dòng % · Chi tiết % TK % không hợp lệ.',n,v_side.label,v_side.acct USING ERRCODE='V0400';
            END IF;
        END LOOP;
    END LOOP;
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
    PERFORM portal_v2.upsert_partner_bank_account(v_mst,doc#>>'{header,maSoThue}',
        doc#>>'{header,soTaiKhoan}',doc#>>'{header,nganHang}',false);
    open p_result for select id,state,version,header_id,voucher_number,stt_gs from portal_v2.voucher_review where mst=v_mst and id=vid;
end $$;

revoke execute on procedure portal_v2.review_queue_v1(text,refcursor),
    portal_v2.review_assign_v1(text,refcursor),
    portal_v2.review_period_v1(text,refcursor),
    portal_v2.review_enabled_v1(text,refcursor),
    portal_v2.review_decide_v1(text,refcursor),
    portal_v2.review_submit_v1(text,refcursor) from public;
commit;
