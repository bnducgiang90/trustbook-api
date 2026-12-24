-- FINAL / TASK-FINAL-BE: the reviewer sees the CT03 warnings in history[].warnings, as for stock.
-- Both procedures copied from portal-ba1712-fixa-v1.sql with that addition only. No new rule;
-- signatures, and therefore grants, are unchanged.
BEGIN;

CREATE OR REPLACE PROCEDURE portal_v2.review_decide_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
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
    v_check jsonb;
    v_row jsonb;
BEGIN
    -- Only the working year is locked, once: taking the voucher's own year afterwards could go against the
    -- ascending order of year locks. A voucher that has left the working year is refused below.
    PERFORM portal_v2.period_write_lock(v_mst,
        CASE WHEN args->>'year' ~ '^[1-9][0-9]{3}$' THEN make_date((args->>'year')::integer, 1, 1) END);
    SELECT * INTO v FROM portal_v2.voucher_review WHERE mst=v_mst AND id=vid FOR UPDATE;
    IF NOT FOUND THEN RAISE SQLSTATE 'V0404' USING MESSAGE='Yêu cầu không hợp lệ.'; END IF;
    hdr := v.header_id;
    v_num := v.voucher_number;
    v_stt := v.stt_gs;
    v_day := v.day;
    IF extract(year FROM v_day)::text IS DISTINCT FROM args->>'year' THEN
        RAISE SQLSTATE 'V0400' USING MESSAGE='Chọn đúng năm làm việc.';
    END IF;
    SELECT m.reviewer,p.is_open,u.opened INTO rights FROM purchase.member m JOIN purchase.period p USING(mst)
    LEFT JOIN commerce.unit u USING(mst) WHERE m.uid=actor AND m.mst=v_mst AND p.month=date_trunc('month',v_day)::date FOR SHARE OF m,p;
    IF NOT FOUND THEN RAISE SQLSTATE 'V0403' USING MESSAGE='Cần phân công người làm việc và mở kỳ của đơn vị.'; END IF;
    IF rights.is_open IS NOT TRUE OR v_day < rights.opened THEN
        PERFORM portal_v2.fail('V0400','period_locked','Kỳ đã khóa hoặc ngày chứng từ trước ngày mở sổ.');
    END IF;
    IF EXISTS(SELECT FROM portal_v2.period_lock WHERE mst=v_mst AND month=date_trunc('month',v_day)::date) THEN
        PERFORM portal_v2.fail('V0400','period_locked','Kỳ đã khóa sổ. Nhờ quản trị đơn vị mở khóa kỳ.');
    END IF;
    IF rights.reviewer IS NOT TRUE OR actor = v.author THEN RAISE SQLSTATE 'V0403' USING MESSAGE='Yêu cầu không hợp lệ.'; END IF;
    IF op = 'post' AND v.state = 'posted' THEN
        OPEN p_result FOR SELECT v.state,v.version,hdr AS header_id,
            coalesce(v.voucher_number,h.kyhieu_ct) AS voucher_number,coalesce(v.stt_gs,h.stt_gs) AS stt_gs,
            coalesce((SELECT e.value->'warnings' FROM jsonb_array_elements(v.history) e WHERE e.value->>'action'='post' LIMIT 1),'[]'::jsonb) AS warnings
            FROM (VALUES (hdr)) AS ref(id) LEFT JOIN public.tblchungtu_hdr h ON h.mst=v_mst AND h.id=ref.id;
        RETURN;
    END IF;
    IF v.state = 'approved' AND (args->>'version')::int = v.version-1 AND v.history->-1->>'action' = op
        AND ((op='approve' AND v.approved_by=actor) OR (op='sign' AND v.signing_required AND v.signed_by=actor)) THEN
        OPEN p_result FOR SELECT v.state,v.version,hdr AS header_id,v_num AS voucher_number,v_stt AS stt_gs,
            coalesce(v.history->-1->'warnings','[]'::jsonb) AS warnings;
        RETURN;
    END IF;
    IF op = 'return' AND v.state = 'returned' AND (args->>'version')::int = v.version-1
        AND v.history->-1->>'action' = 'return' AND v.history->-1->>'actor' = actor THEN
        OPEN p_result FOR SELECT v.state,v.version,hdr AS header_id,v_num AS voucher_number,v_stt AS stt_gs,'[]'::jsonb AS warnings;
        RETURN;
    END IF;
    IF (args->>'version')::int IS DISTINCT FROM v.version THEN
        RAISE SQLSTATE 'V0409' USING MESSAGE='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.';
    END IF;

    -- Re-verify under lock before approve / sign / post (P01–P02)
    IF op IN ('approve','sign','post') THEN
        v_check := portal_v2.voucher_check(v_mst, v.kind, v_day, v.payload, 'transition', v.payload);
        IF NOT (v_check->>'ok')::boolean THEN
            PERFORM portal_v2.fail_issues('V0400', 'validation_failed',
                coalesce(v_check#>>'{issues,0,message}', 'Chứng từ có số liệu đối chiếu chưa khớp.'),
                v_check->'issues');
        END IF;
    END IF;

    IF op='approve' AND v.state='pending' THEN next_state := 'approved';
    ELSIF op='sign' AND v.state='approved' AND v.signing_required AND v.signed_by IS NULL THEN
        IF actor = v.approved_by OR NOT EXISTS(SELECT FROM portal_v2.voucher_signer WHERE mst=v_mst AND uid=actor) THEN
            RAISE SQLSTATE 'V0403' USING MESSAGE='Cần người ký độc lập.';
        END IF;
        next_state := 'approved';
    ELSIF op='return' AND v.state='pending' AND (args->>'validReason')::boolean THEN next_state := 'returned';
    ELSIF op='post' AND v.state='approved' THEN
        IF v.signing_required AND v.signed_by IS NULL THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Chứng từ cần chữ ký cấp hai.'; END IF;
        BEGIN
            hdr := portal_v2.post_voucher(v,actor);
            SELECT kyhieu_ct,stt_gs INTO STRICT v_num,v_stt FROM public.tblchungtu_hdr WHERE mst=v_mst AND id=hdr;
        EXCEPTION
            WHEN unique_violation THEN PERFORM portal_v2.fail('V0409','invoice_duplicate','Hóa đơn hoặc mã chứng từ đã có trong sổ.');
            WHEN no_data_found OR too_many_rows THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Kiểm tra mã, tài khoản, kho và nhóm trên thẻ tài sản.';
            WHEN data_exception THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Kiểm tra tài khoản, ngày, kho, số tiền và thông tin hóa đơn.';
        END;
        -- Mark cost_dirty in the same transaction for stock movements
        FOR v_row IN SELECT value FROM jsonb_array_elements(portal_v2.rows_of(v.payload, 'stockIn')) LOOP
            PERFORM portal_v2.mark_cost_dirty(v_mst, v_day, v_row->>'maKhoNhap', v_row->>'maVatTu', v_row->>'tkNhap', 'voucher_post', hdr, actor);
        END LOOP;
        FOR v_row IN SELECT value FROM jsonb_array_elements(portal_v2.rows_of(v.payload, 'stockOut')) LOOP
            PERFORM portal_v2.mark_cost_dirty(v_mst, v_day, v_row->>'maKhoXuat', v_row->>'maVatTu', v_row->>'tkXuat', 'voucher_post', hdr, actor);
        END LOOP;
        next_state := 'posted';
    ELSE RAISE SQLSTATE 'V0400' USING MESSAGE='Kiểm tra trạng thái, thao tác và lý do trả lại.';
    END IF;
    IF op='post' THEN
        warnings := coalesce(nullif(current_setting('portal_v2.stock_warnings', true),'')::jsonb,'[]')
            || portal_v2.stock_detail_warnings(v_mst,v.payload);
    ELSIF op IN ('approve','sign') THEN
        warnings := portal_v2.stock_warnings(v_mst,v_day,v.payload) || portal_v2.stock_detail_warnings(v_mst,v.payload);
    END IF;
    -- CT03 warnings of this approval, signature or posting (the screen shows the newest event only).
    IF op IN ('approve','sign','post') THEN
        warnings := warnings || coalesce((SELECT jsonb_agg(w.item ORDER BY w.n) FROM jsonb_array_elements(v_check->'warnings') WITH ORDINALITY w(item, n)
            WHERE w.item->>'code' IN ('invoice_tax_mismatch','invoice_goods_mismatch')), '[]'::jsonb);
    END IF;
    IF op='sign' OR (op='approve' AND NOT v.signing_required) THEN
        v_num := coalesce(nullif(btrim(v.voucher_number),''),portal_v2.next_voucher_number(
            v_mst,extract(year FROM v_day)::int,portal_v2.voucher_kind_code(v.kind),'voucher_review',v.id::text));
    END IF;
    UPDATE portal_v2.voucher_review SET state=next_state,version=version+1,header_id=hdr,
        voucher_number=coalesce(v_num,voucher_number),stt_gs=coalesce(v_stt,stt_gs),
        approved_by=CASE WHEN op='approve' THEN actor ELSE approved_by END,
        signed_by=CASE WHEN op='sign' THEN actor ELSE signed_by END,
        history=history||jsonb_build_object('action',op,'actor',actor,'reason',args->>'reason','at',now(),'warnings',warnings)
    WHERE mst=v_mst AND id=vid;
    OPEN p_result FOR SELECT next_state AS state,v.version+1 AS version,hdr AS header_id,v_num AS voucher_number,v_stt AS stt_gs,
        warnings AS warnings;
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.review_submit_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    vid uuid := (args->>'id')::uuid;
    rights record;
    v portal_v2.voucher_review%rowtype;
    v_found boolean := false;
    v_day date := (args->>'day')::date;
    doc jsonb := args->'payload';
    tab text; line jsonb; num text; tax text; series text; issue_day text; queued text; posted boolean;
    v_kind text := args->>'kind';
    l jsonb; n integer := 0; is_in boolean; item text; wh text; qty numeric;
    v_email text := nullif(btrim(doc#>>'{header,email}'),'');
    v_tk text; v_grp text; v_resolved_grp text; v_groups integer; v_locked boolean;
    v_field text; v_raw text; v_link integer;
    setting portal_v2.voucher_setting;
    v_code text; v_number text; warnings jsonb; v_check jsonb;
BEGIN
    PERFORM portal_v2.period_write_lock(v_mst, v_day,
        (SELECT day FROM portal_v2.voucher_review WHERE mst=v_mst AND id=vid));
    SELECT * INTO v FROM portal_v2.voucher_review WHERE mst=v_mst AND id=vid FOR UPDATE;
    v_found := FOUND;
    IF v_found THEN
        IF v.author <> actor THEN RAISE SQLSTATE 'V0409' USING MESSAGE='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.'; END IF;
        IF v.state <> 'returned' THEN
            IF (v.payload,v.day,v.kind,v.title) IS DISTINCT FROM (doc,v_day,args->>'kind',args->>'title') THEN
                RAISE SQLSTATE 'V0409' USING MESSAGE='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.';
            END IF;
            OPEN p_result FOR SELECT v.id,v.state,v.version,v.header_id,v.voucher_number,v.stt_gs,
                CASE WHEN v.header_id IS NULL
                    THEN portal_v2.payload_invoice_status(v.payload,(portal_v2.unit_setting(v_mst)).pending_invoice)
                    ELSE portal_v2.invoice_status(v_mst,v.header_id) END AS invoice_status,
                coalesce((SELECT e.value->'warnings' FROM jsonb_array_elements(v.history) WITH ORDINALITY e(value,n)
                    WHERE e.value->>'action' IN ('submit','resubmit') ORDER BY e.n DESC LIMIT 1),'[]'::jsonb) AS warnings;
            RETURN;
        END IF;
        IF args ? 'version' AND (args->>'version')::int IS DISTINCT FROM v.version THEN
            RAISE SQLSTATE 'V0409' USING MESSAGE='Chứng từ đã bị trả lại sau yêu cầu này. Tải lại trước khi gửi.';
        END IF;
        IF portal_v2.has_allocations(v.payload) AND NOT portal_v2.has_allocations(doc)
           AND coalesce((doc->>'schemaVersion')::integer, 0) < 4
           AND coalesce(doc->>'supportsAllocations', '') <> 'true' THEN
            PERFORM portal_v2.fail('V0409', 'client_upgrade_required',
                'Phiên bản giao diện cũ không hỗ trợ phân bổ nhiều đích. Tải lại ứng dụng trước khi gửi.');
        END IF;
    END IF;
    SELECT m.reviewer,p.is_open,u.opened INTO rights FROM purchase.member m JOIN purchase.period p USING(mst)
    LEFT JOIN commerce.unit u USING(mst) WHERE m.uid=actor AND m.mst=v_mst AND p.month=date_trunc('month',v_day)::date FOR SHARE OF m,p;
    IF NOT FOUND THEN RAISE SQLSTATE 'V0403' USING MESSAGE='Cần phân công người làm việc và mở kỳ của đơn vị.'; END IF;
    IF rights.is_open IS NOT TRUE OR v_day < rights.opened THEN
        PERFORM portal_v2.fail('V0400','period_locked','Kỳ đã khóa hoặc ngày chứng từ trước ngày mở sổ.');
    END IF;
    IF EXISTS(SELECT FROM portal_v2.period_lock WHERE mst=v_mst AND month=date_trunc('month',v_day)::date) THEN
        PERFORM portal_v2.fail('V0400','period_locked','Kỳ đã khóa sổ. Nhờ quản trị đơn vị mở khóa kỳ.');
    END IF;
    IF EXISTS(SELECT FROM jsonb_array_elements(doc->'entries') entry_row CROSS JOIN LATERAL (VALUES (entry_row->>'debit'),(entry_row->>'credit')) k(code)
        WHERE NOT EXISTS(SELECT FROM public.tbldmtaikhoan a WHERE a.mst=v_mst AND a.sohieutk=k.code AND a.trang_thai=1))
    THEN RAISE SQLSTATE 'V0400' USING MESSAGE='Có tài khoản chưa mở trong sổ của đơn vị.'; END IF;
    IF extract(year FROM v_day)::text <> args->>'year' THEN
        RAISE SQLSTATE 'V0400' USING MESSAGE='Ngày chứng từ thuộc năm khác năm làm việc.';
    END IF;
    IF length(v_email) > 254 OR v_email !~ '^[^\s@]+@[^\s@]+\.[^\s@]+$' THEN
        RAISE EXCEPTION 'Email đối tác không hợp lệ.' USING ERRCODE='V0400';
    END IF;
    IF length(btrim(doc#>>'{header,soTaiKhoan}')) > 50 OR length(btrim(doc#>>'{header,nganHang}')) > 150 THEN
        RAISE EXCEPTION 'Số tài khoản tối đa 50 ký tự, tên ngân hàng tối đa 150 ký tự.' USING ERRCODE='V0400';
    END IF;
    IF coalesce(btrim(doc#>>'{header,tenDonVi}'),'') = '' AND coalesce(btrim(doc#>>'{header,tenNguoiGiaoDich}'),'') = '' THEN
        PERFORM portal_v2.fail('V0400','validation_failed','Nhập Tên đơn vị hoặc Người giao dịch. Khách lẻ thì ghi "Khách lẻ".',
            'header', NULL, 'tenDonVi');
    END IF;
    PERFORM portal_v2.check_account_details(v_mst, doc->'entries', true);

    -- Shared reconciliation check under lock (P01–P02)
    v_check := portal_v2.voucher_check(v_mst, v_kind, v_day, doc, 'submit', CASE WHEN v_found THEN v.payload ELSE NULL END);
    IF NOT (v_check->>'ok')::boolean THEN
        PERFORM portal_v2.fail_issues('V0400', 'validation_failed',
            coalesce(v_check#>>'{issues,0,message}', 'Chứng từ có số liệu đối chiếu chưa khớp.'),
            v_check->'issues');
    END IF;

    FOREACH tab IN ARRAY ARRAY['stockIn','stockOut'] LOOP
        is_in := tab='stockIn';
        n := 0;
        FOR l IN SELECT jsonb_array_elements(CASE WHEN jsonb_typeof(doc->tab)='array' THEN doc->tab ELSE '[]'::jsonb END) LOOP
            n := n+1;
            item := nullif(btrim(l->>'maVatTu'),'');
            wh := nullif(btrim(CASE WHEN is_in THEN l->>'maKhoNhap' ELSE l->>'maKhoXuat' END),'');
            v_tk := nullif(btrim(CASE WHEN is_in THEN l->>'tkNhap' ELSE l->>'tkXuat' END),'');
            v_grp := nullif(btrim(l->>'maNhom'),'');
            SELECT count(DISTINCT m.group_code),min(m.group_code),bool_or(m.locked)
            INTO v_groups,v_resolved_grp,v_locked
            FROM portal_v2.stock_item_match(v_mst, extract(year FROM v_day)::int, wh, item, v_tk, v_grp) m;
            IF v_groups > 1 THEN
                RAISE EXCEPTION 'Dòng % · Chọn Nhóm vật tư cho mã %.',n,item USING ERRCODE='V0400';
            ELSIF v_groups = 0 OR v_locked THEN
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
                    IF (v_field='soLuong' AND (v_raw IS NULL OR v_raw::numeric <= 0))
                       OR v_raw::numeric < 0 OR v_raw::numeric >= 'Infinity'::numeric THEN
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
    PERFORM portal_v2.check_deduction(doc, CASE WHEN upper(coalesce(nullif(btrim(doc->>'currency'),''),'VND'))='VND' THEN 0 ELSE 2 END);
    setting := portal_v2.unit_setting(v_mst);
    IF setting.pending_invoice THEN
        n := 0;
        FOR l IN SELECT jsonb_array_elements(portal_v2.rows_of(doc,'invoiceOut')) LOOP
            n := n+1;
            IF (coalesce(btrim(l->>'soHoaDon'),'')='') <> (coalesce(btrim(l->>'ngayHoaDon'),'')='') THEN
                PERFORM portal_v2.fail('V0400','validation_failed',format(
                    'Dòng %s · Nhập cả số và ngày hóa đơn, hoặc để trống cả hai nếu chờ phát hành.',n),
                    'invoiceOut', n, CASE WHEN coalesce(btrim(l->>'soHoaDon'),'')='' THEN 'soHoaDon' ELSE 'ngayHoaDon' END);
            END IF;
        END LOOP;
    END IF;
    FOREACH tab IN ARRAY ARRAY['invoiceIn','invoiceOut'] LOOP
        FOR line IN SELECT value FROM jsonb_array_elements(CASE WHEN jsonb_typeof(doc->tab)='array' THEN doc->tab ELSE '[]'::jsonb END) LOOP
            num := btrim(coalesce(line->>'soHoaDon',''));
            tax := btrim(coalesce(line->>'maSoThue',''));
            IF num='' OR (tax='' AND tab='invoiceIn') THEN CONTINUE; END IF;
            series := coalesce(nullif(btrim(line->>'kyHieu'),''),doc#>>'{invoice,series}','');
            issue_day := coalesce(line->>'ngayHoaDon','');
            SELECT EXISTS(SELECT FROM (
                SELECT mst,mst_nguoi_muaban,kyhieu_hoadon,so_hoadon,ngay_hoadon FROM public.tblchungtu_dtl_hoadon WHERE tab='invoiceIn'
                UNION ALL
                SELECT mst,mst_nguoi_muaban,kyhieu_hoadon,so_hoadon,ngay_hoadon FROM public.tblchungtu_dtl_hoadon_banra WHERE tab='invoiceOut'
            ) AS h WHERE h.mst=v_mst AND (tab='invoiceOut' OR h.mst_nguoi_muaban=tax) AND upper(coalesce(h.kyhieu_hoadon,''))=upper(series)
                AND h.so_hoadon=num AND (portal_v2.voucher_day(issue_day) IS NULL
                OR extract(year FROM h.ngay_hoadon)=extract(year FROM portal_v2.voucher_day(issue_day)))) INTO posted;
            IF posted THEN
                PERFORM portal_v2.fail('V0409','invoice_duplicate','Hóa đơn ký hiệu '||series||' số '||num
                    ||CASE WHEN tab='invoiceIn' THEN ' của MST '||tax ELSE '' END||' đã có trong sổ.', tab, NULL, 'soHoaDon');
            END IF;
            SELECT q.title INTO queued FROM portal_v2.voucher_review q
                CROSS JOIN LATERAL jsonb_array_elements(coalesce(q.payload->tab,'[]'::jsonb)) x
            WHERE q.mst=v_mst AND q.id<>vid AND q.state IN ('pending','approved','returned')
                AND x->>'soHoaDon'=num AND (tab='invoiceOut' OR x->>'maSoThue'=tax)
                AND (tab='invoiceIn' OR portal_v2.voucher_day(issue_day) IS NULL OR portal_v2.voucher_day(x->>'ngayHoaDon') IS NULL
                    OR extract(year FROM portal_v2.voucher_day(x->>'ngayHoaDon'))=extract(year FROM portal_v2.voucher_day(issue_day)))
                AND upper(coalesce(nullif(x->>'kyHieu',''),q.payload#>>'{invoice,series}',''))=upper(series) LIMIT 1;
            IF FOUND THEN
                PERFORM portal_v2.fail('V0409','invoice_duplicate','Hóa đơn ký hiệu '||series||' số '||num
                    ||' đang nằm trong chứng từ chờ duyệt "'||coalesce(queued,'')||'".', tab, NULL, 'soHoaDon');
            END IF;
        END LOOP;
    END LOOP;
    v_code := portal_v2.voucher_kind_code(v_kind);
    PERFORM portal_v2.assert_number_scope(v_mst,'voucher_review',vid::text,v_code,extract(year FROM v_day)::int);
    -- The CT03 warnings of the check above go with the stock ones: the reviewer reads them from the history.
    warnings := portal_v2.stock_warnings(v_mst,v_day,doc) || portal_v2.stock_detail_warnings(v_mst,doc)
        || coalesce((SELECT jsonb_agg(w.item ORDER BY w.n) FROM jsonb_array_elements(v_check->'warnings') WITH ORDINALITY w(item, n)
            WHERE w.item->>'code' IN ('invoice_tax_mismatch','invoice_goods_mismatch')), '[]'::jsonb);
    INSERT INTO portal_v2.voucher_review(mst,id,author,day,kind,title,payload,state,version,history,signing_required)
            VALUES(v_mst,vid,actor,v_day,args->>'kind',args->>'title',doc::jsonb,'pending',1,jsonb_build_array(jsonb_build_object('action','submit','actor',actor::text,'at',now(),
                'pendingInvoice',setting.pending_invoice,'warnings',warnings)),EXISTS(SELECT FROM portal_v2.voucher_signer s JOIN purchase.member p USING(mst,uid)
                JOIN public.k_users u ON u.u_id=s.uid WHERE s.mst=v_mst AND p.reviewer
                AND (EXISTS(SELECT FROM portal_v2.unit_access g WHERE g.mst=s.mst AND g.user_id=s.uid)
                  OR EXISTS(SELECT FROM public.k_orgs k WHERE k.u_id=u.org_u_id AND k.tax_code=s.mst))))
            ON CONFLICT(mst,id) DO NOTHING;
    SELECT * INTO STRICT v FROM portal_v2.voucher_review WHERE mst=v_mst AND id=vid FOR UPDATE;
    IF v.author <> actor THEN RAISE SQLSTATE 'V0409' USING MESSAGE='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.'; END IF;
    IF v.state = 'returned' THEN
        -- Resubmitting never restores prior approval or signature (P03/F-09)
        UPDATE portal_v2.voucher_review SET day=v_day,kind=args->>'kind',title=args->>'title',payload=doc,
            state='pending',version=version+1,approved_by=NULL,signed_by=NULL,
            history=history||jsonb_build_object('action','resubmit','actor',actor,'at',now(),
                'pendingInvoice',setting.pending_invoice,'warnings',warnings)
        WHERE mst=v_mst AND id=vid;
    ELSIF (v.payload,v.day,v.kind,v.title) IS DISTINCT FROM (doc,v_day,args->>'kind',args->>'title') THEN
        RAISE SQLSTATE 'V0409' USING MESSAGE='Chứng từ đã thay đổi. Tải lại trước khi tiếp tục.';
    END IF;
    IF (SELECT r.voucher_number IS NULL FROM portal_v2.voucher_review r WHERE r.mst=v_mst AND r.id=vid) THEN
        SELECT n.voucher_number INTO v_number FROM portal_v2.voucher_number_registry n
            WHERE n.mst=v_mst AND n.source_type='voucher_review' AND n.source_id=vid::text;
        IF v_number IS NULL AND setting.numbering='on_create' THEN
            v_number := portal_v2.next_voucher_number(v_mst,extract(year FROM v_day)::int,v_code,'voucher_review',vid::text);
        END IF;
        IF v_number IS NOT NULL THEN
            UPDATE portal_v2.voucher_review SET voucher_number=v_number WHERE mst=v_mst AND id=vid;
        END IF;
    END IF;
    IF coalesce(doc#>>'{header,luuTaiKhoan}','') <> 'false' THEN
        PERFORM portal_v2.upsert_partner_bank_account(v_mst,doc#>>'{header,maSoThue}',
            doc#>>'{header,soTaiKhoan}',doc#>>'{header,nganHang}',false);
    END IF;
    OPEN p_result FOR SELECT id,state,version,header_id,voucher_number,stt_gs,
        portal_v2.payload_invoice_status(doc,setting.pending_invoice) AS invoice_status, warnings AS warnings
        FROM portal_v2.voucher_review WHERE mst=v_mst AND id=vid;
END $$;

COMMIT;
