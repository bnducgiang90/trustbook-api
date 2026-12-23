-- FEAT-BA-1712 CT03 (Human, 23/12/2026): the purchase invoices of a voucher are compared with its entries from
-- submit on: submit, direct write, approve, sign and post. Saving a draft and returning a voucher are not checked,
-- posted vouchers are not read again. Run after commerce-refund-v1.sql. Rerunnable.
BEGIN;

-- Figures in messages, written the Vietnamese way: 1.000.000 and 99,99.
CREATE OR REPLACE FUNCTION portal_v2.invoice_money_text(p numeric) RETURNS text LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE WHEN p < 0 THEN '-' ELSE '' END
        || regexp_replace(split_part(trim_scale(abs(p))::text, '.', 1), '(\d)(?=(\d{3})+$)', '\1.', 'g')
        || coalesce(',' || nullif(split_part(trim_scale(abs(p))::text, '.', 2), ''), '')
$$;

-- Returns the findings of one voucher: {code, severity, tab, row, field, entryId, currency, expected, actual,
-- delta, message}. "expected" is what the invoices say, "actual" what the entries say.
CREATE OR REPLACE FUNCTION portal_v2.invoice_entry_check(p_kind text, p_payload jsonb, p_currency text, p_places integer)
RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_invoices jsonb := portal_v2.rows_of(p_payload, 'invoiceIn');
    v_entries jsonb := portal_v2.rows_of(p_payload, 'entries');
    v_number constant text := '^\s*-?\d+(\.\d+)?\s*$';
    v_found jsonb;
    r record;
    s record;
    v_tax numeric;
    v_goods numeric;
    v_first integer;
    v_severity text;
    v_message text;
BEGIN
    -- Every number read below, checked before any cast.
    SELECT coalesce(jsonb_agg(jsonb_build_object('code', 'invalid_number', 'severity', 'error', 'tab', f.tab, 'row', f.n,
               'field', f.field, 'entryId', f.line, 'currency', p_currency, 'expected', 'numeric', 'actual', f.value,
               'delta', NULL, 'message', format('TAB %s dòng %s · Số không đọc được.', f.tab, f.n)) ORDER BY f.tab, f.n, f.field), '[]'::jsonb)
    INTO v_found
    FROM (
        SELECT 'invoiceIn' AS tab, x.n, k.field, x.l->>k.field AS value, nullif(btrim(x.l->>'lineId'), '') AS line
        FROM jsonb_array_elements(v_invoices) WITH ORDINALITY x(l, n)
        CROSS JOIN unnest(ARRAY['tienHang', 'tienThue', 'tongTien', 'giamTru', 'chietKhau']) k(field)
        UNION ALL
        SELECT 'entries', x.n, 'amount', x.l->>'amount', nullif(btrim(x.l->>'lineId'), '')
        FROM jsonb_array_elements(v_entries) WITH ORDINALITY x(l, n)
    ) f
    WHERE btrim(coalesce(f.value, '')) <> '' AND f.value !~ v_number;
    IF jsonb_array_length(v_found) > 0 THEN
        RETURN v_found;
    END IF;

    -- The invoice side, over the lines that carry money. khongKhauTru is usually absent: coalesce it.
    WITH line AS (
        SELECT x.n, coalesce(x.l->>'khongKhauTru', '') = 'true' AS blocked,
               nullif(btrim(x.l->>'lineId'), '') AS line_id,
               nullif(btrim(x.l->>'tienHang'), '')::numeric AS goods,
               nullif(btrim(x.l->>'tienThue'), '')::numeric AS tax,
               nullif(btrim(x.l->>'tongTien'), '')::numeric AS total,
               coalesce(nullif(btrim(coalesce(x.l->>'giamTru', x.l->>'chietKhau', '')), '')::numeric, 0) AS discount
        FROM jsonb_array_elements(v_invoices) WITH ORDINALITY x(l, n)
    )
    SELECT count(*) FILTER (WHERE coalesce(goods, tax, total) IS NOT NULL) AS lines,
           round(coalesce(sum(tax) FILTER (WHERE NOT blocked), 0), p_places) AS tax,
           round(coalesce(sum(tax) FILTER (WHERE blocked), 0), p_places) AS blocked_tax,
           round(coalesce(sum(goods - discount), 0), p_places) AS goods,
           coalesce(bool_or(tax < 0 OR total < 0 OR goods - discount < 0), false) AS negative,
           coalesce(bool_or(goods IS NULL AND (coalesce(tax, 0) <> 0 OR coalesce(total, 0) <> 0)), false) AS missing,
           min(n) FILTER (WHERE coalesce(tax, 0) <> 0 AND NOT blocked) AS tax_line,
           min(n) FILTER (WHERE coalesce(goods, tax, total) IS NOT NULL) AS first_line,
           coalesce(jsonb_agg(jsonb_build_object('code', 'invoice_goods_missing', 'severity', 'error', 'tab', 'invoiceIn',
                        'row', n, 'field', 'tienHang', 'entryId', line_id, 'currency', p_currency, 'expected', NULL,
                        'actual', NULL, 'delta', NULL, 'message', 'Nhập tiền hàng trên hóa đơn') ORDER BY n)
                    FILTER (WHERE goods IS NULL AND (coalesce(tax, 0) <> 0 OR coalesce(total, 0) <> 0)), '[]'::jsonb) AS blank
    INTO r
    FROM line;
    IF r.lines = 0 THEN
        RETURN '[]'::jsonb;
    END IF;
    v_found := r.blank;

    -- The entry side. 133 against 3331 is the month-end offset; 133 debit against 3331 is import VAT. Lines that
    -- pay a debt, pay tax or wages, or move value between the unit's own accounts are not purchase cost.
    -- A credit to 3333 is import duty, which the goods amount of an import invoice may already include.
    WITH line AS (
        SELECT x.n, nullif(btrim(x.l->>'lineId'), '') AS line_id,
               btrim(coalesce(x.l->>'debit', '')) AS dr, btrim(coalesce(x.l->>'credit', '')) AS cr,
               coalesce(nullif(btrim(x.l->>'amount'), '')::numeric, 0) AS amount
        FROM jsonb_array_elements(v_entries) WITH ORDINALITY x(l, n)
    ), kind AS (
        SELECT *, dr LIKE '133%' AND cr NOT LIKE '3331%' AS tax_debit,
               cr LIKE '133%' AND dr NOT LIKE '3331%' AS tax_credit,
               dr LIKE '133%' AND cr LIKE '3331%' AS import_tax,
               dr !~ '^(11|133|331|333|334|341)' AND cr !~ '^(15|21|24|333)' AS cost
        FROM line
    )
    SELECT round(coalesce(sum(amount) FILTER (WHERE tax_debit), 0)
                 - coalesce(sum(amount) FILTER (WHERE tax_credit), 0), p_places) AS tax,
           round(coalesce(sum(amount) FILTER (WHERE import_tax), 0), p_places) AS import,
           round(coalesce(sum(amount) FILTER (WHERE cost), 0), p_places) AS cost,
           round(coalesce(sum(amount) FILTER (WHERE cr LIKE '3333%'), 0), p_places) AS duty,
           count(*) FILTER (WHERE cost) AS cost_lines,
           min(n) FILTER (WHERE tax_debit OR tax_credit OR import_tax) AS tax_line,
           min(n) FILTER (WHERE cost) AS cost_line,
           (array_agg(line_id ORDER BY n) FILTER (WHERE tax_debit OR tax_credit OR import_tax))[1] AS tax_id,
           (array_agg(line_id ORDER BY n) FILTER (WHERE cost))[1] AS cost_id,
           coalesce(bool_or(dr LIKE '331%'), false) AS pays
    INTO s
    FROM kind;

    v_tax := r.tax;
    IF v_tax <> s.tax AND v_tax <> s.tax + s.import THEN
        -- An adjustment, or a payment of a debt that carries its invoice, is only pointed out.
        v_severity := CASE WHEN r.negative OR (s.tax_line IS NULL AND s.cost = 0 AND s.pays) THEN 'warning' ELSE 'error' END;
        v_message := CASE WHEN s.tax_line IS NULL THEN
                format('Hóa đơn có thuế %s nhưng chưa có dòng Nợ 133. Thêm dòng thuế hoặc đánh dấu Không khấu trừ.',
                       portal_v2.invoice_money_text(v_tax))
            ELSE format('Thuế trên hóa đơn là %s, hạch toán Nợ 133 là %s, lệch %s.', portal_v2.invoice_money_text(v_tax),
                       portal_v2.invoice_money_text(s.tax), portal_v2.invoice_money_text(abs(s.tax - v_tax))) END;
        v_first := coalesce(r.tax_line, r.first_line);
        v_found := v_found || jsonb_build_object('code', 'invoice_tax_mismatch', 'severity', v_severity,
            'tab', CASE WHEN s.tax_line IS NULL THEN 'invoiceIn' ELSE 'entries' END,
            'row', coalesce(s.tax_line, v_first), 'field', CASE WHEN s.tax_line IS NULL THEN 'tienThue' ELSE 'amount' END,
            'entryId', CASE WHEN s.tax_line IS NULL THEN nullif(btrim(v_invoices->(v_first - 1)->>'lineId'), '') ELSE s.tax_id END,
            'currency', p_currency, 'expected', trim_scale(v_tax)::text, 'actual', trim_scale(s.tax)::text,
            'delta', trim_scale(s.tax - v_tax)::text, 'message', v_message);
    END IF;

    v_goods := r.goods;
    IF NOT r.negative AND NOT r.missing AND v_goods > 0 AND v_goods NOT IN (s.cost, s.cost + s.duty) THEN
        -- A journal voucher books goods that came before the invoice, price differences and accruals.
        v_severity := CASE WHEN s.cost = 0 OR p_kind = 'chungtughiso' OR (s.cost > v_goods AND s.cost_lines > 1)
                           THEN 'warning' ELSE 'error' END;
        -- Posting adds the non-deductible tax to the cost by itself, so booking it too counts it twice.
        v_message := CASE WHEN r.blocked_tax > 0 AND s.cost - v_goods = r.blocked_tax THEN
            format('Thuế không khấu trừ %s được tự cộng khi ghi sổ. Hạch toán chỉ nhập tiền hàng %s, bỏ phần thuế.',
                   portal_v2.invoice_money_text(r.blocked_tax), portal_v2.invoice_money_text(v_goods))
        ELSE format('Tiền hàng trên hóa đơn là %s, ', portal_v2.invoice_money_text(v_goods)) || CASE
            WHEN s.cost = 0 THEN 'hạch toán chưa có dòng tiền hàng.'
            WHEN s.cost < v_goods THEN format('hạch toán mới có %s.', portal_v2.invoice_money_text(s.cost))
            WHEN s.cost_lines = 1 THEN format('hạch toán là %s. Nếu có khoản không có hóa đơn, tách thành dòng riêng.',
                                              portal_v2.invoice_money_text(s.cost))
            ELSE format('hạch toán là %s.', portal_v2.invoice_money_text(s.cost)) END END;
        v_found := v_found || jsonb_build_object('code', 'invoice_goods_mismatch', 'severity', v_severity,
            'tab', CASE WHEN s.cost_line IS NULL THEN 'invoiceIn' ELSE 'entries' END,
            'row', coalesce(s.cost_line, r.first_line), 'field', CASE WHEN s.cost_line IS NULL THEN 'tienHang' ELSE 'amount' END,
            'entryId', CASE WHEN s.cost_line IS NULL THEN nullif(btrim(v_invoices->(r.first_line::integer - 1)->>'lineId'), '') ELSE s.cost_id END,
            'currency', p_currency, 'expected', trim_scale(v_goods)::text, 'actual', trim_scale(s.cost)::text,
            'delta', trim_scale(s.cost - v_goods)::text, 'message', v_message);
    END IF;
    RETURN v_found;
END $$;

-- voucher_check: from portal-ba1712-fixa-v1.sql, calling the check above from submit on.
CREATE OR REPLACE FUNCTION portal_v2.voucher_check(
    p_mst text, p_kind text, p_day date, p_payload jsonb,
    p_mode text DEFAULT 'submit', p_existing jsonb DEFAULT NULL
) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_issues jsonb := '[]'::jsonb;
    v_warnings jsonb := '[]'::jsonb;
    v_currency text := upper(coalesce(nullif(btrim(p_payload->>'currency'), ''), 'VND'));
    v_is_foreign boolean := v_currency <> 'VND';
    v_places integer := CASE WHEN v_is_foreign THEN coalesce(nullif(p_payload->>'currencyScale','')::integer, 2) ELSE 0 END;
    v_rate numeric := 1;
    v_entries jsonb := portal_v2.rows_of(p_payload, 'entries');
    v_entry_count integer := jsonb_array_length(v_entries);
    v_allowed_tabs text[];
    v_tab text;
    v_row jsonb;
    v_idx integer;
    v_alloc jsonb;
    v_eid text;
    v_entry_idx integer;
    v_entry jsonb;
    v_role text;
    v_side text;
    v_acc text;
    v_subj text;
    v_amt numeric;
    v_base_amt numeric;
    v_expected numeric;
    v_actual numeric;
    v_expected_base numeric;
    v_actual_base numeric;
    v_tien_hang numeric;
    v_giam_tru numeric;
    v_tien_thue numeric;
    v_tong_tien numeric;
    v_has_error boolean := false;
    v_entry_ids text[];
    v_dup_id text;
    v_prev_count integer;
    v_curr_count integer;
    v_group record;
    v_entry_map jsonb := '{}'::jsonb;
    v_ambiguous_count integer;
    v_target_acc text;
    v_target_subj text;
    v_non_deduct boolean;
    v_extra numeric;
    v_expected_entry numeric;
    v_expected_entry_base numeric;
    v_entry_row_num integer;
    v_invoice jsonb;
BEGIN
    IF p_payload IS NULL OR jsonb_typeof(p_payload) <> 'object' THEN
        v_issues := v_issues || jsonb_build_object(
            'code', 'invalid_payload', 'severity', 'error', 'tab', 'header', 'row', 1,
            'field', 'payload', 'entryId', NULL, 'currency', v_currency,
            'expected', NULL, 'actual', NULL, 'delta', NULL,
            'message', 'Nội dung chứng từ không hợp lệ.');
        RETURN jsonb_build_object('ok', false, 'issues', v_issues, 'warnings', v_warnings);
    END IF;

    -- Parse exchange rate if foreign currency
    IF v_is_foreign THEN
        IF coalesce(p_payload->>'rate', '') ~ '^\d+(\.\d+)?$' AND (p_payload->>'rate')::numeric > 0 THEN
            v_rate := (p_payload->>'rate')::numeric;
        ELSIF p_mode <> 'draft' THEN
            v_issues := v_issues || jsonb_build_object(
                'code', 'invalid_rate', 'severity', 'error', 'tab', 'header', 'row', 1,
                'field', 'rate', 'entryId', NULL, 'currency', v_currency,
                'expected', '>0', 'actual', p_payload->>'rate', 'delta', NULL,
                'message', 'Tỷ giá quy đổi sang VND không hợp lệ.');
        END IF;
    END IF;

    -- Allowed tabs matrix check (CT01): keep legacy tab data with warning, block adding new rows to disallowed tab on v4+
    -- QA-UAT-79-03: ignore blank placeholder rows (e.g. only key/lineId or empty values) while blocking any real business data.
    IF p_kind IS NOT NULL AND p_kind <> '' THEN
        SELECT k.tabs INTO v_allowed_tabs FROM portal_v2.voucher_kind k WHERE k.kind = p_kind;
        IF FOUND AND v_allowed_tabs IS NOT NULL THEN
            FOREACH v_tab IN ARRAY ARRAY['stockIn','stockOut','invoiceIn','invoiceOut','assets'] LOOP
                SELECT count(*)::integer INTO v_curr_count
                FROM jsonb_array_elements(portal_v2.rows_of(p_payload, v_tab)) AS r(line)
                WHERE jsonb_typeof(r.line) <> 'object'
                   OR EXISTS (
                       SELECT 1
                       FROM jsonb_each(r.line - 'key' - 'lineId') AS kv(k, v)
                       WHERE CASE jsonb_typeof(kv.v)
                           WHEN 'null' THEN false
                           WHEN 'string' THEN btrim(kv.v #>> '{}') <> ''
                           WHEN 'array' THEN jsonb_array_length(kv.v) > 0
                           WHEN 'object' THEN kv.v <> '{}'::jsonb
                           WHEN 'boolean' THEN kv.v::text = 'true'
                           ELSE true
                       END
                   );
                IF p_existing IS NOT NULL THEN
                    SELECT count(*)::integer INTO v_prev_count
                    FROM jsonb_array_elements(portal_v2.rows_of(p_existing, v_tab)) AS r(line)
                    WHERE jsonb_typeof(r.line) <> 'object'
                       OR EXISTS (
                           SELECT 1
                           FROM jsonb_each(r.line - 'key' - 'lineId') AS kv(k, v)
                           WHERE CASE jsonb_typeof(kv.v)
                               WHEN 'null' THEN false
                               WHEN 'string' THEN btrim(kv.v #>> '{}') <> ''
                               WHEN 'array' THEN jsonb_array_length(kv.v) > 0
                               WHEN 'object' THEN kv.v <> '{}'::jsonb
                               WHEN 'boolean' THEN kv.v::text = 'true'
                               ELSE true
                           END
                       );
                ELSE
                    v_prev_count := 0;
                END IF;
                IF v_curr_count > 0 AND NOT (v_tab = ANY(v_allowed_tabs)) THEN
                    IF (p_existing IS NOT NULL AND v_curr_count <= v_prev_count)
                       OR (coalesce(nullif(p_payload->>'schemaVersion','')::integer, 0) < 4
                           AND coalesce(p_payload->>'supportsAllocations','') <> 'true'
                           AND NOT portal_v2.has_allocations(p_payload)) THEN
                        v_warnings := v_warnings || jsonb_build_object(
                            'code', 'legacy_tab_data', 'severity', 'warning', 'tab', v_tab, 'row', 1,
                            'field', v_tab, 'entryId', NULL, 'currency', v_currency,
                            'expected', '0', 'actual', v_curr_count::text, 'delta', v_curr_count::text,
                            'message', format('TAB %s chứa dữ liệu cũ trái loại chứng từ, cần xử lý.', v_tab));
                    ELSE
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'tab_not_allowed', 'severity', 'error', 'tab', v_tab, 'row', 1,
                            'field', v_tab, 'entryId', NULL, 'currency', v_currency,
                            'expected', '0', 'actual', v_curr_count::text, 'delta', v_curr_count::text,
                            'message', format('Không được thêm dữ liệu vào TAB %s cho loại chứng từ %s.', v_tab, p_kind));
                    END IF;
                END IF;
            END LOOP;
        END IF;
    END IF;

    -- CT03: from submit on, the purchase invoices must match the entries (Human, 23/12/2026).
    IF p_mode <> 'draft' AND 'invoiceIn' = ANY(v_allowed_tabs) THEN
        v_invoice := portal_v2.invoice_entry_check(p_kind, p_payload, v_currency, v_places);
        -- A number that cannot be read stops here: the steps below cast these fields.
        IF jsonb_path_exists(v_invoice, '$[*] ? (@.code == "invalid_number")') THEN
            RETURN jsonb_build_object('ok', false, 'issues', v_issues || v_invoice, 'warnings', v_warnings);
        END IF;
    END IF;

    -- Build entry index map by lineId (and fallback 1-based row number)
    v_idx := 0;
    FOR v_row IN SELECT value FROM jsonb_array_elements(v_entries) LOOP
        v_idx := v_idx + 1;
        v_eid := nullif(btrim(coalesce(v_row->>'lineId', '')), '');
        IF v_eid IS NOT NULL THEN
            IF v_entry_map ? v_eid THEN
                v_issues := v_issues || jsonb_build_object(
                    'code', 'duplicate_line_id', 'severity', 'error', 'tab', 'entries', 'row', v_idx,
                    'field', 'lineId', 'entryId', v_eid, 'currency', v_currency,
                    'expected', 'unique', 'actual', v_eid, 'delta', NULL,
                    'message', format('Dòng %s · Trùng mã dòng hạch toán %s.', v_idx, v_eid));
            ELSE
                v_entry_map := v_entry_map || jsonb_build_object(v_eid, v_idx);
            END IF;
        END IF;
    END LOOP;

    -- 1. Check invoiceIn and invoiceOut line arithmetic: (tienHang - giamTru) + tienThue = tongTien
    FOREACH v_tab IN ARRAY ARRAY['invoiceIn', 'invoiceOut'] LOOP
        v_idx := 0;
        FOR v_row IN SELECT value FROM jsonb_array_elements(portal_v2.rows_of(p_payload, v_tab)) LOOP
            v_idx := v_idx + 1;
            IF nullif(btrim(coalesce(v_row->>'tienHang', '')), '') IS NOT NULL
               AND nullif(btrim(coalesce(v_row->>'tongTien', '')), '') IS NOT NULL THEN
                BEGIN
                    v_tien_hang := (btrim(v_row->>'tienHang'))::numeric;
                    v_giam_tru := coalesce(nullif(btrim(coalesce(v_row->>'giamTru', v_row->>'chietKhau', '')), '')::numeric, 0);
                    v_tien_thue := coalesce(nullif(btrim(coalesce(v_row->>'tienThue', '')), '')::numeric, 0);
                    v_tong_tien := (btrim(v_row->>'tongTien'))::numeric;
                    v_expected := round(v_tien_hang - v_giam_tru + v_tien_thue, v_places);
                    v_actual := round(v_tong_tien, v_places);
                    IF v_actual <> v_expected THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'invoice_total_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                            'field', 'tongTien', 'entryId', nullif(btrim(coalesce(v_row->>'lineId','')),''),
                            'currency', v_currency,
                            'expected', trim_scale(v_expected)::text,
                            'actual', trim_scale(v_actual)::text,
                            'delta', trim_scale(v_actual - v_expected)::text,
                            'message', format('TAB %s dòng %s · Tổng thanh toán (%s) khác tiền hàng sau giảm trừ + thuế (%s), lệch %s.',
                                v_tab, v_idx, trim_scale(v_actual), trim_scale(v_expected), trim_scale(v_actual - v_expected)));
                    END IF;
                EXCEPTION WHEN data_exception THEN
                    v_issues := v_issues || jsonb_build_object(
                        'code', 'invalid_number', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                        'field', 'tongTien', 'entryId', NULL, 'currency', v_currency,
                        'expected', 'numeric', 'actual', v_row->>'tongTien', 'delta', NULL,
                        'message', format('TAB %s dòng %s · Số tiền hóa đơn không hợp lệ.', v_tab, v_idx));
                END;
            END IF;
        END LOOP;
    END LOOP;

    -- 2. Check non-deductible tax allocation in draft mode too when both sides are present (P01, CT03, CT04)
    IF portal_v2.has_non_deductible(p_payload) THEN
        DECLARE
            v_marked numeric := 0;
            v_deductible numeric := 0;
            v_alloc_sum numeric := 0;
            v_debit_133 numeric := 0;
            v_has_any_alloc_field boolean := false;
            v_first_inv integer := 1;
        BEGIN
            SELECT coalesce(sum(CASE WHEN coalesce(r.l->>'tienThue','') ~ '^\d+(\.\d+)?$' AND r.l->>'khongKhauTru'='true'
                                     THEN (r.l->>'tienThue')::numeric ELSE 0 END), 0),
                   coalesce(sum(CASE WHEN coalesce(r.l->>'tienThue','') ~ '^\d+(\.\d+)?$' AND coalesce(r.l->>'khongKhauTru','')<>'true'
                                     THEN (r.l->>'tienThue')::numeric ELSE 0 END), 0),
                   coalesce(min(r.n) FILTER (WHERE r.l->>'khongKhauTru'='true'), 1)
            INTO v_marked, v_deductible, v_first_inv
            FROM jsonb_array_elements(portal_v2.rows_of(p_payload, 'invoiceIn')) WITH ORDINALITY r(l, n);

            SELECT coalesce(sum(CASE WHEN coalesce(r.l->>'thueKhongKhauTru','') ~ '^\d+(\.\d+)?$'
                                     THEN (r.l->>'thueKhongKhauTru')::numeric ELSE 0 END), 0),
                   coalesce(bool_or(r.l ? 'thueKhongKhauTru'), false)
            INTO v_alloc_sum, v_has_any_alloc_field
            FROM (
                SELECT l FROM jsonb_array_elements(v_entries) l
                UNION ALL
                SELECT l FROM jsonb_array_elements(portal_v2.rows_of(p_payload, 'stockIn')) l
            ) r;

            SELECT coalesce(sum(CASE WHEN left(e->>'debit', 3) = '133' AND coalesce(e->>'amount','') ~ '^\d+(\.\d+)?$'
                                     THEN (e->>'amount')::numeric ELSE 0 END), 0)
            INTO v_debit_133
            FROM jsonb_array_elements(v_entries) e;

            IF v_debit_133 > v_deductible THEN
                v_issues := v_issues || jsonb_build_object(
                    'code', 'nondeductible_tax_133', 'severity', 'error', 'tab', 'invoiceIn', 'row', v_first_inv,
                    'field', 'khongKhauTru', 'entryId', NULL, 'currency', v_currency,
                    'expected', trim_scale(v_deductible)::text, 'actual', trim_scale(v_debit_133)::text,
                    'delta', trim_scale(v_debit_133 - v_deductible)::text,
                    'message', format('Tổng Nợ TK 133 (%s) lớn hơn thuế được khấu trừ (%s).', trim_scale(v_debit_133), trim_scale(v_deductible)));
            END IF;

            IF (p_mode <> 'draft' OR v_has_any_alloc_field) AND NOT portal_v2.has_allocations(p_payload) AND v_alloc_sum <> v_marked THEN
                v_issues := v_issues || jsonb_build_object(
                    'code', 'nondeductible_tax_mismatch', 'severity', 'error', 'tab', 'invoiceIn', 'row', v_first_inv,
                    'field', 'thueKhongKhauTru', 'entryId', NULL, 'currency', v_currency,
                    'expected', trim_scale(v_marked)::text, 'actual', trim_scale(v_alloc_sum)::text,
                    'delta', trim_scale(v_alloc_sum - v_marked)::text,
                    'message', format('Thuế không khấu trừ đã phân bổ (%s) khác tiền thuế không khấu trừ (%s).', trim_scale(v_alloc_sum), trim_scale(v_marked)));
            END IF;
        END;
    END IF;

    -- 3. Multi-target allocations[] bidirectional reconciliation (P02, CT02, CT04, CT08)
    IF portal_v2.has_allocations(p_payload) THEN
        -- 3a. Per-allocation validity, duplicate check, entry reference check, account/side/subject/baseAmount check
        FOREACH v_tab IN ARRAY ARRAY['invoiceIn','invoiceOut','stockIn','stockOut','assets'] LOOP
            v_idx := 0;
            FOR v_row IN SELECT value FROM jsonb_array_elements(portal_v2.rows_of(p_payload, v_tab)) LOOP
                v_idx := v_idx + 1;
                IF jsonb_typeof(v_row->'allocations') <> 'array' OR jsonb_array_length(v_row->'allocations') = 0 THEN
                    CONTINUE;
                END IF;

                -- Check duplicate (role, entryId) within the same source row
                FOR v_group IN
                    SELECT coalesce(a->>'role','') AS role, coalesce(a->>'entryId','') AS eid, count(*) AS cnt
                    FROM jsonb_array_elements(v_row->'allocations') a
                    GROUP BY 1, 2 HAVING count(*) > 1
                LOOP
                    v_issues := v_issues || jsonb_build_object(
                        'code', 'duplicate_allocation', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                        'field', 'allocations', 'entryId', v_group.eid, 'currency', v_currency,
                        'expected', '1', 'actual', v_group.cnt::text, 'delta', (v_group.cnt - 1)::text,
                        'message', format('TAB %s dòng %s · Trùng phân bổ vai trò %s tới dòng hạch toán %s.', v_tab, v_idx, v_group.role, v_group.eid));
                END LOOP;

                FOR v_alloc IN SELECT value FROM jsonb_array_elements(v_row->'allocations') LOOP
                    v_eid := nullif(btrim(coalesce(v_alloc->>'entryId', '')), '');
                    v_role := nullif(btrim(coalesce(v_alloc->>'role', '')), '');
                    v_side := lower(nullif(btrim(coalesce(v_alloc->>'side', '')), ''));
                    v_acc := nullif(btrim(coalesce(v_alloc->>'account', '')), '');
                    v_subj := nullif(btrim(coalesce(v_alloc->>'subjectId', '')), '');

                    -- QA-06: Enforce the exact 11 canonical ALLOCATION_ROLES (never silently ignore unknown roles!)
                    IF v_role IS NULL OR v_role NOT IN (
                        'goods', 'tax_deductible', 'tax_non_deductible', 'tax_allocated', 'tax_output',
                        'fee', 'payment', 'cogs', 'asset_cost', 'asset_decrease', 'asset_depreciation'
                    ) THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'validation_failed', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                            'field', 'role', 'entryId', v_eid, 'currency', v_currency,
                            'expected', 'goods|tax_deductible|tax_non_deductible|tax_allocated|tax_output|fee|payment|cogs|asset_cost|asset_decrease|asset_depreciation',
                            'actual', coalesce(v_role, ''), 'delta', NULL,
                            'message', format('TAB %s dòng %s · Vai trò phân bổ "%s" không hợp lệ.', v_tab, v_idx, coalesce(v_role, '')));
                        CONTINUE;
                    END IF;

                    -- Resolve entryId -> entry index
                    v_entry_idx := NULL;
                    IF v_eid IS NOT NULL AND v_entry_map ? v_eid THEN
                        v_entry_idx := (v_entry_map->>v_eid)::integer;
                    ELSIF v_eid ~ '^[1-9][0-9]*$' AND v_eid::integer <= v_entry_count THEN
                        v_entry_idx := v_eid::integer;
                    END IF;

                    IF v_entry_idx IS NULL THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'orphan_allocation', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                            'field', 'entryId', 'entryId', v_eid, 'currency', v_currency,
                            'expected', 'existing_entry', 'actual', v_eid, 'delta', NULL,
                            'message', format('TAB %s dòng %s · Liên kết phân bổ trỏ tới dòng hạch toán không tồn tại (%s).', v_tab, v_idx, coalesce(v_eid,'')));
                        CONTINUE;
                    END IF;

                    v_entry := v_entries->(v_entry_idx - 1);

                    -- Default side by (tab, role) when omitted
                    IF v_side IS NULL THEN
                        v_side := CASE
                            WHEN v_role IN ('tax_output', 'asset_decrease') THEN 'credit'
                            WHEN v_role = 'goods' AND v_tab IN ('invoiceOut', 'stockOut') THEN 'credit'
                            WHEN v_role = 'payment' AND v_tab IN ('invoiceIn', 'stockIn') THEN 'credit'
                            ELSE 'debit'
                        END;
                    END IF;

                    v_target_acc := CASE WHEN v_side = 'credit' THEN v_entry->>'credit' ELSE v_entry->>'debit' END;
                    v_target_subj := CASE WHEN v_side = 'credit' THEN nullif(btrim(coalesce(v_entry->>'chiTietCo','')),'')
                                          ELSE nullif(btrim(coalesce(v_entry->>'chiTietNo','')),'') END;

                    IF v_acc IS NOT NULL AND v_target_acc IS NOT NULL AND v_acc <> v_target_acc THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'account_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                            'field', 'account', 'entryId', v_eid, 'currency', v_currency,
                            'expected', v_target_acc, 'actual', v_acc, 'delta', NULL,
                            'message', format('TAB %s dòng %s · Tài khoản phân bổ %s không khớp dòng hạch toán %s (%s).', v_tab, v_idx, v_acc, v_eid, v_target_acc));
                    END IF;

                    IF v_subj IS NOT NULL AND v_target_subj IS NOT NULL AND v_subj <> v_target_subj THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'subject_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                            'field', 'subjectId', 'entryId', v_eid, 'currency', v_currency,
                            'expected', v_target_subj, 'actual', v_subj, 'delta', NULL,
                            'message', format('TAB %s dòng %s · Đối tượng %s không khớp dòng hạch toán %s (%s).', v_tab, v_idx, v_subj, v_eid, v_target_subj));
                    END IF;

                    -- Check amount and foreign currency baseAmount independently (CT04, P02)
                    IF coalesce(v_alloc->>'amount', '') !~ '^-?\d+(\.\d+)?$' THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'invalid_amount', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                            'field', 'amount', 'entryId', v_eid, 'currency', v_currency,
                            'expected', 'numeric', 'actual', v_alloc->>'amount', 'delta', NULL,
                            'message', format('TAB %s dòng %s · Số tiền phân bổ không hợp lệ.', v_tab, v_idx));
                    ELSIF v_is_foreign AND nullif(btrim(coalesce(v_alloc->>'baseAmount', '')), '') IS NOT NULL THEN
                        IF coalesce(v_alloc->>'baseAmount', '') !~ '^-?\d+(\.\d+)?$' THEN
                            v_issues := v_issues || jsonb_build_object(
                                'code', 'invalid_base_amount', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                                'field', 'baseAmount', 'entryId', v_eid, 'currency', 'VND',
                                'expected', 'numeric', 'actual', v_alloc->>'baseAmount', 'delta', NULL,
                                'message', format('TAB %s dòng %s · Số tiền quy đổi phân bổ không hợp lệ.', v_tab, v_idx));
                        END IF;
                    END IF;
                END LOOP;

                -- 3b. Source -> Target sum check per role on this source row
                FOR v_group IN
                    SELECT coalesce(a->>'role', 'goods') AS role,
                           sum(CASE WHEN coalesce(a->>'amount','') ~ '^-?\d+(\.\d+)?$' THEN (a->>'amount')::numeric ELSE 0 END) AS sum_amt,
                           sum(CASE WHEN coalesce(a->>'baseAmount','') ~ '^-?\d+(\.\d+)?$' THEN (a->>'baseAmount')::numeric ELSE NULL END) AS sum_base
                    FROM jsonb_array_elements(v_row->'allocations') a
                    GROUP BY 1
                LOOP
                    v_expected := NULL;
                    IF v_tab = 'invoiceIn' THEN
                        IF v_group.role = 'goods' AND coalesce(v_row->>'tienHang','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'tienHang')::numeric
                                - coalesce(nullif(btrim(coalesce(v_row->>'giamTru', v_row->>'chietKhau', '')), '')::numeric, 0);
                        ELSIF v_group.role IN ('tax_deductible','tax_non_deductible','tax_allocated') AND coalesce(v_row->>'tienThue','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'tienThue')::numeric;
                        ELSIF v_group.role = 'fee' AND coalesce(v_row->>'chiPhi','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'chiPhi')::numeric;
                        ELSIF v_group.role = 'payment' AND coalesce(v_row->>'tongTien','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'tongTien')::numeric;
                        END IF;
                    ELSIF v_tab = 'invoiceOut' THEN
                        IF v_group.role = 'goods' AND coalesce(v_row->>'tienHang','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'tienHang')::numeric
                                - coalesce(nullif(btrim(coalesce(v_row->>'giamTru', v_row->>'chietKhau', '')), '')::numeric, 0);
                        ELSIF v_group.role = 'tax_output' AND coalesce(v_row->>'tienThue','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'tienThue')::numeric;
                        ELSIF v_group.role = 'fee' AND coalesce(v_row->>'chiPhi','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'chiPhi')::numeric;
                        ELSIF v_group.role = 'payment' AND coalesce(v_row->>'tongTien','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'tongTien')::numeric;
                        END IF;
                    ELSIF v_tab = 'stockIn' THEN
                        IF v_group.role = 'goods' AND coalesce(v_row->>'thanhTien','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'thanhTien')::numeric
                                + CASE WHEN EXISTS (SELECT 1 FROM jsonb_array_elements(v_row->'allocations') a WHERE a->>'role' = 'tax_non_deductible')
                                       THEN 0 ELSE coalesce(nullif(btrim(coalesce(v_row->>'thueKhongKhauTru','')), '')::numeric, 0) END
                                + CASE WHEN EXISTS (SELECT 1 FROM jsonb_array_elements(v_row->'allocations') a WHERE a->>'role' = 'fee')
                                       THEN 0 ELSE coalesce(nullif(btrim(coalesce(v_row->>'chiPhi','')), '')::numeric, 0) END;
                        ELSIF v_group.role = 'tax_non_deductible' AND coalesce(v_row->>'thueKhongKhauTru','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'thueKhongKhauTru')::numeric;
                        ELSIF v_group.role = 'fee' AND coalesce(v_row->>'chiPhi','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'chiPhi')::numeric;
                        ELSIF v_group.role = 'payment' AND coalesce(v_row->>'thanhTien','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'thanhTien')::numeric
                                + coalesce(nullif(btrim(coalesce(v_row->>'thueKhongKhauTru','')), '')::numeric, 0)
                                + coalesce(nullif(btrim(coalesce(v_row->>'chiPhi','')), '')::numeric, 0);
                        END IF;
                    ELSIF v_tab = 'stockOut' THEN
                        IF v_group.role IN ('goods','payment') AND coalesce(v_row->>'thanhTienBan','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'thanhTienBan')::numeric;
                        ELSIF v_group.role = 'cogs' THEN
                            IF coalesce(v_row->>'thanhTien','') ~ '^-?\d+(\.\d+)?$' THEN
                                v_expected := (v_row->>'thanhTien')::numeric;
                            ELSE
                                v_warnings := v_warnings || jsonb_build_object(
                                    'code', 'cogs_pending', 'severity', 'warning', 'tab', v_tab, 'row', v_idx,
                                    'field', 'thanhTien', 'entryId', NULL, 'currency', v_currency,
                                    'expected', NULL, 'actual', NULL, 'delta', NULL,
                                    'message', format('TAB %s dòng %s · Chưa có giá vốn chính thức, đánh dấu chờ tính.', v_tab, v_idx));
                            END IF;
                        END IF;
                    ELSIF v_tab = 'assets' THEN
                        IF v_group.role IN ('asset_cost','asset_decrease','asset_depreciation') AND coalesce(v_row->>'value','') ~ '^-?\d+(\.\d+)?$' THEN
                            v_expected := (v_row->>'value')::numeric;
                        END IF;
                    END IF;

                    IF v_expected IS NOT NULL THEN
                        v_expected := round(v_expected, v_places);
                        v_actual := round(v_group.sum_amt, v_places);
                        IF v_actual <> v_expected THEN
                            v_issues := v_issues || jsonb_build_object(
                                'code', 'source_allocation_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                                'field', v_group.role, 'entryId', NULL, 'currency', v_currency,
                                'expected', trim_scale(v_expected)::text,
                                'actual', trim_scale(v_actual)::text,
                                'delta', trim_scale(v_actual - v_expected)::text,
                                'message', format('TAB %s dòng %s · Tổng phân bổ %s (%s) khác số nguồn (%s), lệch %s.',
                                    v_tab, v_idx, v_group.role, trim_scale(v_actual), trim_scale(v_expected), trim_scale(v_actual - v_expected)));
                        END IF;
                        IF v_is_foreign AND v_group.sum_base IS NOT NULL THEN
                            v_expected_base := round(v_expected * v_rate, 0);
                            v_actual_base := round(v_group.sum_base, 0);
                            IF v_actual_base <> v_expected_base THEN
                                v_issues := v_issues || jsonb_build_object(
                                    'code', 'source_base_allocation_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_idx,
                                    'field', v_group.role, 'entryId', NULL, 'currency', 'VND',
                                    'expected', trim_scale(v_expected_base)::text,
                                    'actual', trim_scale(v_actual_base)::text,
                                    'delta', trim_scale(v_actual_base - v_expected_base)::text,
                                    'message', format('TAB %s dòng %s · Tổng quy đổi VND phân bổ %s (%s) khác nguồn (%s), lệch %s.',
                                        v_tab, v_idx, v_group.role, trim_scale(v_actual_base), trim_scale(v_expected_base), trim_scale(v_actual_base - v_expected_base)));
                            END IF;
                        END IF;
                    END IF;
                END LOOP;
            END LOOP;

            -- 3c. Target -> Source sum check independently per TAB, per (entryId, side) (CT02, CT08)
            FOR v_group IN
                WITH raw_alloc AS (
                    SELECT a->>'entryId' AS eid,
                           coalesce(nullif(lower(btrim(coalesce(a->>'side',''))), ''),
                               CASE WHEN coalesce(a->>'role','') IN ('payable','tax_output','asset_decrease','revenue')
                                    THEN 'credit' ELSE 'debit' END) AS side,
                           CASE WHEN coalesce(a->>'amount','') ~ '^-?\d+(\.\d+)?$' THEN (a->>'amount')::numeric ELSE 0 END AS amt,
                           CASE WHEN coalesce(a->>'baseAmount','') ~ '^-?\d+(\.\d+)?$' THEN (a->>'baseAmount')::numeric ELSE NULL END AS base_amt
                    FROM jsonb_array_elements(portal_v2.rows_of(p_payload, v_tab)) r
                    CROSS JOIN LATERAL jsonb_array_elements(
                        CASE WHEN jsonb_typeof(r->'allocations') = 'array' THEN r->'allocations' ELSE '[]'::jsonb END
                    ) a
                )
                SELECT eid, side, sum(amt) AS sum_amt,
                       CASE WHEN count(base_amt) > 0 THEN sum(base_amt) ELSE NULL END AS sum_base
                FROM raw_alloc
                WHERE nullif(btrim(coalesce(eid,'')),'') IS NOT NULL
                GROUP BY eid, side
                ORDER BY eid, side
            LOOP
                v_entry_idx := NULL;
                IF v_entry_map ? v_group.eid THEN
                    v_entry_idx := (v_entry_map->>v_group.eid)::integer;
                ELSIF v_group.eid ~ '^[1-9][0-9]*$' AND v_group.eid::integer <= v_entry_count THEN
                    v_entry_idx := v_group.eid::integer;
                END IF;
                IF v_entry_idx IS NULL THEN CONTINUE; END IF;

                v_entry := v_entries->(v_entry_idx - 1);
                IF coalesce(v_entry->>'amount', '') !~ '^-?\d+(\.\d+)?$' THEN CONTINUE; END IF;

                v_expected_entry := round((v_entry->>'amount')::numeric, v_places);
                v_actual := round(v_group.sum_amt, v_places);
                IF v_actual <> v_expected_entry THEN
                    v_issues := v_issues || jsonb_build_object(
                        'code', 'target_allocation_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_entry_idx,
                        'field', 'amount', 'entryId', v_group.eid, 'currency', v_currency,
                        'expected', trim_scale(v_expected_entry)::text,
                        'actual', trim_scale(v_actual)::text,
                        'delta', trim_scale(v_actual - v_expected_entry)::text,
                        'message', format('TAB %s ↔ Hạch toán dòng %s (%s, vế %s) · Tổng phân bổ (%s) khác số tiền hạch toán (%s), lệch %s.',
                            v_tab, v_entry_idx, v_group.eid, v_group.side, trim_scale(v_actual), trim_scale(v_expected_entry), trim_scale(v_actual - v_expected_entry)));
                END IF;

                IF v_is_foreign AND v_group.sum_base IS NOT NULL THEN
                    v_expected_entry_base := CASE WHEN coalesce(v_entry->>'baseAmount','') ~ '^-?\d+(\.\d+)?$'
                                                  THEN round((v_entry->>'baseAmount')::numeric, 0)
                                                  ELSE round(v_expected_entry * v_rate, 0) END;
                    v_actual_base := round(v_group.sum_base, 0);
                    IF v_actual_base <> v_expected_entry_base THEN
                        v_issues := v_issues || jsonb_build_object(
                            'code', 'target_base_allocation_mismatch', 'severity', 'error', 'tab', v_tab, 'row', v_entry_idx,
                            'field', 'baseAmount', 'entryId', v_group.eid, 'currency', 'VND',
                            'expected', trim_scale(v_expected_entry_base)::text,
                            'actual', trim_scale(v_actual_base)::text,
                            'delta', trim_scale(v_actual_base - v_expected_entry_base)::text,
                            'message', format('TAB %s ↔ Hạch toán dòng %s (%s) · Tổng quy đổi VND (%s) khác hạch toán (%s), lệch %s.',
                                v_tab, v_entry_idx, v_group.eid, trim_scale(v_actual_base), trim_scale(v_expected_entry_base), trim_scale(v_actual_base - v_expected_entry_base)));
                    END IF;
                END IF;
            END LOOP;
        END LOOP;
    END IF;

    -- 4. Legacy stockIn <-> entries reconciliation when both sides are completely populated without allocations[]
    IF NOT portal_v2.has_allocations(p_payload) AND jsonb_array_length(portal_v2.rows_of(p_payload, 'stockIn')) > 0 THEN
        FOR v_group IN
            SELECT btrim(s->>'dongHachToan') AS link_idx,
                   sum(CASE WHEN coalesce(s->>'thanhTien','') ~ '^-?\d+(\.\d+)?$' THEN (s->>'thanhTien')::numeric ELSE NULL END) AS sum_stock,
                   count(*) AS total_rows,
                   count(*) FILTER (WHERE coalesce(s->>'thanhTien','') ~ '^-?\d+(\.\d+)?$') AS filled_rows
            FROM jsonb_array_elements(portal_v2.rows_of(p_payload, 'stockIn')) s
            WHERE btrim(coalesce(s->>'dongHachToan','')) ~ '^[1-9][0-9]*$'
            GROUP BY 1
            ORDER BY 1
        LOOP
            v_entry_idx := v_group.link_idx::integer;
            IF v_entry_idx < 1 OR v_entry_idx > v_entry_count THEN
                v_issues := v_issues || jsonb_build_object(
                    'code', 'orphan_allocation', 'severity', 'error', 'tab', 'stockIn', 'row', 1,
                    'field', 'dongHachToan', 'entryId', v_group.link_idx, 'currency', v_currency,
                    'expected', '1..' || v_entry_count::text, 'actual', v_group.link_idx, 'delta', NULL,
                    'message', format('TAB stockIn · Dòng hạch toán liên kết %s không tồn tại.', v_group.link_idx));
                CONTINUE;
            END IF;
            v_entry := v_entries->(v_entry_idx - 1);
            IF v_group.filled_rows = v_group.total_rows AND coalesce(v_entry->>'amount','') ~ '^-?\d+(\.\d+)?$' THEN
                v_expected := round((v_entry->>'amount')::numeric, v_places);
                v_actual := round(v_group.sum_stock, v_places);
                IF v_actual <> v_expected THEN
                    v_issues := v_issues || jsonb_build_object(
                        'code', 'stock_entry_mismatch', 'severity', 'error', 'tab', 'stockIn', 'row', v_entry_idx,
                        'field', 'thanhTien', 'entryId', v_group.link_idx, 'currency', v_currency,
                        'expected', trim_scale(v_expected)::text,
                        'actual', trim_scale(v_actual)::text,
                        'delta', trim_scale(v_actual - v_expected)::text,
                        'message', format('TAB stockIn ↔ Hạch toán dòng %s · Tổng tiền nhập kho (%s) khác hạch toán (%s), lệch %s.',
                            v_entry_idx, trim_scale(v_actual), trim_scale(v_expected), trim_scale(v_actual - v_expected)));
                END IF;
            END IF;
        END LOOP;
    END IF;

    -- 5. GV02: the purchase fee goes into the stock value only through allocations, which say which entry carries
    -- it. A chiPhi on a stock line without any allocation is refused.
    v_idx := 0;
    FOR v_row IN SELECT value FROM jsonb_array_elements(portal_v2.rows_of(p_payload, 'stockIn')) LOOP
        v_idx := v_idx + 1;
        IF btrim(coalesce(v_row->>'chiPhi', '')) ~ '^\d+(\.\d+)?$'
           AND (CASE WHEN jsonb_typeof(v_row->'allocations') = 'array' THEN jsonb_array_length(v_row->'allocations') ELSE 0 END) = 0
        THEN
            IF btrim(v_row->>'chiPhi')::numeric > 0 THEN
                v_issues := v_issues || jsonb_build_object(
                    'code', 'fee_allocation_required', 'severity', 'error', 'tab', 'stockIn', 'row', v_idx,
                    'field', 'chiPhi', 'entryId', NULL, 'currency', v_currency,
                    'expected', 'allocations', 'actual', btrim(v_row->>'chiPhi'), 'delta', NULL,
                    'message', format('TAB stockIn dòng %s · Phí thu mua chưa gắn với dòng hạch toán. Dùng "Phí phân bổ" để phân bổ phí vào dòng nhập kho.', v_idx));
            END IF;
        END IF;
    END LOOP;

    -- Preserve E2 warnings when mst is provided
    IF nullif(btrim(coalesce(p_mst,'')), '') IS NOT NULL THEN
        v_warnings := v_warnings || portal_v2.stock_detail_warnings(p_mst, p_payload);
        IF p_day IS NOT NULL AND jsonb_array_length(portal_v2.rows_of(p_payload, 'stockOut')) > 0 THEN
            BEGIN
                v_warnings := v_warnings || portal_v2.stock_warnings(p_mst, p_day, p_payload);
            EXCEPTION WHEN others THEN NULL;
            END;
        END IF;
    END IF;

    IF v_invoice IS NOT NULL THEN
        SELECT v_issues || coalesce(jsonb_agg(f.item ORDER BY f.n) FILTER (WHERE f.item->>'severity' = 'error'), '[]'::jsonb),
               v_warnings || coalesce(jsonb_agg(f.item ORDER BY f.n) FILTER (WHERE f.item->>'severity' = 'warning'), '[]'::jsonb)
        INTO v_issues, v_warnings
        FROM jsonb_array_elements(v_invoice) WITH ORDINALITY f(item, n);
    END IF;

    v_has_error := jsonb_array_length(v_issues) > 0;
    RETURN jsonb_build_object('ok', NOT v_has_error, 'issues', v_issues, 'warnings', v_warnings);
END $$;

REVOKE EXECUTE ON FUNCTION portal_v2.invoice_money_text(numeric),
    portal_v2.invoice_entry_check(text,jsonb,text,integer) FROM PUBLIC;

COMMIT;
