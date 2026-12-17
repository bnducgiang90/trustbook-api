-- FEAT-VOUCHER-ENTRY-01. Apply after portal-voucher-data-v1, then grants.sql. Safe to run more than once.
-- Functions below are late bound where they use objects created by later files.
BEGIN;

-- The employee table comes from the legacy schema. Stop before changing anything when it differs.
DO $$
DECLARE
    v_missing text;
BEGIN
    SELECT string_agg(c, ', ') INTO v_missing
    FROM unnest(ARRAY['mst','sohieutk','ma_kho','ma_nhom','ma_vattu','ten_vattu','du_no_dauky','chuc_vu']) c
    WHERE NOT EXISTS (SELECT FROM information_schema.columns
                      WHERE table_schema='public' AND table_name='tbldmcanbo_141' AND column_name=c);
    IF v_missing IS NOT NULL THEN
        RAISE EXCEPTION 'public.tbldmcanbo_141 khác cấu trúc đã biết, thiếu cột: %', v_missing;
    END IF;
    IF EXISTS (SELECT FROM public.tbldmcanbo_141 GROUP BY mst, ma_vattu HAVING count(*) > 1) THEN
        RAISE EXCEPTION 'public.tbldmcanbo_141 có mã nhân viên trùng trong một đơn vị. Chạy tools/voucher_number_audit.sql và xử lý trước.';
    END IF;
END $$;

-- portal_v2.voucher_rows below reads the voucher number and book number columns and the number registry. portal-voucher-numbering-v1
-- makes them and runs after this file, so a database without the numbering step needs them here to create the function.
-- Same definitions as portal-voucher-numbering-v1, which stays the owner of the data work and the constraints.
CREATE TABLE IF NOT EXISTS portal_v2.voucher_number_registry (
  mst text NOT NULL,
  year integer NOT NULL CHECK (year BETWEEN 1900 AND 2200),
  voucher_number text NOT NULL,
  kind_code text NOT NULL,
  source_type text NOT NULL CHECK (source_type IN ('voucher_review', 'purchase_receipt', 'purchase_payment')),
  source_id text NOT NULL,
  issued_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (mst, year, voucher_number),
  UNIQUE (mst, source_type, source_id)
);
ALTER TABLE portal_v2.voucher_review
    ADD COLUMN IF NOT EXISTS voucher_number varchar(20),
    ADD COLUMN IF NOT EXISTS stt_gs integer;
ALTER TABLE purchase.receipt
    ADD COLUMN IF NOT EXISTS voucher_number varchar(20),
    ADD COLUMN IF NOT EXISTS stt_gs integer;

CREATE TABLE IF NOT EXISTS portal_v2.voucher_kind (
    kind text PRIMARY KEY,
    code text NOT NULL,
    name text NOT NULL,
    menu_name text NOT NULL,
    tabs text[] NOT NULL DEFAULT '{}',
    partner_role text NOT NULL CHECK (partner_role IN ('customer','supplier','both','none')),
    default_payment text,
    menu_order integer NOT NULL UNIQUE,
    entry_path text NOT NULL,
    active boolean NOT NULL DEFAULT true
);

-- name is the value already stored in drafts; menu_name is only for display (SPEC B5).
INSERT INTO portal_v2.voucher_kind AS k (kind,code,name,menu_name,tabs,partner_role,default_payment,menu_order,entry_path)
VALUES
    ('phieuthutienmat','PT','Phiếu thu tiền mặt','Phiếu thu tiền mặt','{stockOut,invoiceOut}','customer','TM',1,'/nhap/phieuthutienmat'),
    ('phieuchitienmat','PC','Phiếu chi tiền mặt','Phiếu chi tiền mặt','{stockIn,invoiceIn}','supplier','TM',2,'/nhap/phieuchitienmat'),
    ('chungtunganhang','NH','Chứng từ ngân hàng','Chứng từ ngân hàng','{invoiceIn}','both','CK',3,'/nhap/chungtunganhang'),
    ('purchase.receipt','PN','Mua hàng chưa thanh toán','Mua hàng chưa thanh toán','{}','supplier',NULL,4,'/mua-hang/nhap-kho'),
    ('banhangthutiensau','BH','Bán hàng thu tiền sau','Bán hàng thu tiền sau','{stockOut,invoiceOut}','customer','CK',5,'/nhap/banhangthutiensau'),
    ('phieunhapvattucongcu','PN','Nhập vật tư - công cụ','Phiếu nhập vật tư - công cụ','{stockIn,invoiceIn}','supplier','CK',6,'/nhap/phieunhapvattucongcu'),
    ('chungtuluuchuyennoibo','LC','Lưu chuyển nội bộ','Chứng từ lưu chuyển nội bộ','{stockIn,stockOut}','none',NULL,7,'/nhap/chungtuluuchuyennoibo'),
    ('tangtaisan','TT','Tăng tài sản','Tăng tài sản - CP trả trước','{assets,invoiceIn}','both','CK',8,'/nhap/tangtaisan'),
    ('giamtaisan','GT','Giảm tài sản','Giảm tài sản - CP trả trước','{assets,invoiceOut}','both','CK',9,'/nhap/giamtaisan'),
    ('chungtughiso','GS','Chứng từ ghi sổ','Chứng từ ghi sổ','{invoiceIn}','both','CK',10,'/nhap/chungtughiso'),
    ('phieuxuatvattucongcu','PX','Phiếu xuất kho','Phiếu xuất kho','{stockOut,invoiceOut}','both',NULL,11,'/nhap/phieuxuatvattucongcu'),
    ('khauhaotaisan','KH','Khấu hao tài sản','Khấu hao & phân bổ tháng','{assets}','none',NULL,12,'/nhap/khauhaotaisan')
ON CONFLICT (kind) DO UPDATE SET code=excluded.code, name=excluded.name, menu_name=excluded.menu_name, tabs=excluded.tabs,
    partner_role=excluded.partner_role, default_payment=excluded.default_payment, menu_order=excluded.menu_order,
    entry_path=excluded.entry_path;

CREATE TABLE IF NOT EXISTS portal_v2.voucher_setting (
    mst text PRIMARY KEY,
    numbering text NOT NULL DEFAULT 'on_approve' CHECK (numbering IN ('on_approve','on_create')),
    overstock text NOT NULL DEFAULT 'warn' CHECK (overstock IN ('warn','block')),
    pending_invoice boolean NOT NULL DEFAULT false,
    version integer NOT NULL DEFAULT 0 CHECK (version >= 0),
    updated_by text,
    updated_at timestamptz NOT NULL DEFAULT now(),
    history jsonb NOT NULL DEFAULT '[]'
);

ALTER TABLE portal_v2.partner_bank_account ADD COLUMN IF NOT EXISTS active boolean NOT NULL DEFAULT true;

-- Accounts that only exist on the partner cards can now be deactivated. Existing rows are never overwritten.
INSERT INTO portal_v2.partner_bank_account (mst, partner_tax_code, account_number, bank_name)
SELECT DISTINCT ON (mst, tax, account) mst, tax, account, bank FROM (
    SELECT mst, btrim(mst_kh_ncc) AS tax, btrim(tai_khoan) AS account, coalesce(btrim(ngan_hang),'') AS bank
    FROM public.tbldmkhachhang WHERE coalesce(trang_thai,1)=1
    UNION ALL
    SELECT mst, btrim(mst_kh_ncc), btrim(tai_khoan), coalesce(btrim(ngan_hang),'')
    FROM public.tbldmnhacungcap WHERE coalesce(trang_thai,1)=1
) card
WHERE btrim(mst) <> '' AND tax <> '' AND account <> ''
ORDER BY mst, tax, account, (bank = ''), bank
ON CONFLICT (mst, partner_tax_code, account_number) DO NOTHING;

UPDATE portal_v2.partner_bank_account b SET is_default = true
FROM (
    SELECT DISTINCT ON (mst, partner_tax_code) mst, partner_tax_code, account_number
    FROM portal_v2.partner_bank_account x
    WHERE active AND NOT EXISTS (SELECT FROM portal_v2.partner_bank_account d
          WHERE d.mst=x.mst AND d.partner_tax_code=x.partner_tax_code AND d.is_default AND d.active)
    ORDER BY mst, partner_tax_code, updated_at DESC, account_number
) pick
WHERE (b.mst, b.partner_tax_code, b.account_number) = (pick.mst, pick.partner_tax_code, pick.account_number);

ALTER TABLE public.tbldmcanbo_141
    ADD COLUMN IF NOT EXISTS bo_phan varchar(100),
    ADD COLUMN IF NOT EXISTS trang_thai smallint NOT NULL DEFAULT 1;
CREATE UNIQUE INDEX IF NOT EXISTS tbldmcanbo_141_ma_uq ON public.tbldmcanbo_141 (mst, ma_vattu);

ALTER TABLE public.tblchungtu_dtl_hoadon
    ADD COLUMN IF NOT EXISTS khong_khau_tru boolean,
    ADD COLUMN IF NOT EXISTS ma_loai_thuesuat varchar(20);

ALTER TABLE public.tblchungtu_dtl_hoadon_banra
    ADD COLUMN IF NOT EXISTS ma_loai_thuesuat varchar(20),
    ADD COLUMN IF NOT EXISTS trang_thai_phat_hanh varchar(10),
    ADD COLUMN IF NOT EXISTS nguon_cap_nhat varchar(10),
    ADD COLUMN IF NOT EXISTS ma_tra_cuu varchar(50),
    ADD COLUMN IF NOT EXISTS nguoi_cap_nhat text,
    ADD COLUMN IF NOT EXISTS thoi_gian_cap_nhat timestamptz;

-- Temporary code for 8%. The tax owner confirms the HTKK code before any declaration file uses it.
INSERT INTO public.tbldmthue_suat_banra (ma_loai, ten_loai, thuesuat)
SELECT '32.8', 'Thuế suất 8%', 8
WHERE NOT EXISTS (SELECT FROM public.tbldmthue_suat_banra WHERE thuesuat = 8 OR ma_loai = '32.8');

-- Errors carry a machine code and field positions in DETAIL; Java only forwards them.
CREATE OR REPLACE FUNCTION portal_v2.fail(p_state text, p_code text, p_message text,
    p_tab text DEFAULT NULL, p_line integer DEFAULT NULL, p_field text DEFAULT NULL, p_link text DEFAULT NULL)
RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION USING ERRCODE = p_state, MESSAGE = p_message, DETAIL = jsonb_strip_nulls(jsonb_build_object(
        'code', p_code,
        'errors', CASE WHEN p_tab IS NOT NULL THEN jsonb_build_array(jsonb_strip_nulls(jsonb_build_object(
            'tab', p_tab, 'line', p_line, 'field', p_field, 'link', p_link))) END))::text;
END $$;

CREATE OR REPLACE FUNCTION portal_v2.rows_of(p_payload jsonb, p_tab text) RETURNS jsonb
LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE WHEN jsonb_typeof(p_payload->p_tab) = 'array' THEN p_payload->p_tab ELSE '[]'::jsonb END;
$$;

CREATE OR REPLACE FUNCTION portal_v2.unit_setting(p_mst text) RETURNS portal_v2.voucher_setting
LANGUAGE sql STABLE AS $$
    SELECT p_mst, coalesce(s.numbering,'on_approve'), coalesce(s.overstock,'warn'), coalesce(s.pending_invoice,false),
           coalesce(s.version,0), s.updated_by, coalesce(s.updated_at, now()), coalesce(s.history,'[]'::jsonb)
    FROM (SELECT 1) one LEFT JOIN portal_v2.voucher_setting s ON s.mst = p_mst;
$$;

-- Old drafts store a percentage label, new ones the catalog code. Unknown values are not stored.
CREATE OR REPLACE FUNCTION portal_v2.tax_type_code(p_value text) RETURNS text
LANGUAGE sql STABLE AS $$
    SELECT coalesce(
        CASE upper(btrim(p_value)) WHEN '0%' THEN '29' WHEN '5%' THEN '30' WHEN '8%' THEN '32.8' WHEN '10%' THEN '32'
            WHEN 'KCT' THEN '26' WHEN 'KKKNT' THEN '32a' END,
        (SELECT t.ma_loai FROM public.tbldmthue_suat_banra t WHERE t.ma_loai = btrim(p_value)));
$$;

CREATE OR REPLACE FUNCTION portal_v2.invoice_blank(p_line jsonb) RETURNS boolean
LANGUAGE sql IMMUTABLE AS $$
    SELECT nullif(btrim(p_line->>'soHoaDon'),'') IS NULL AND nullif(btrim(p_line->>'ngayHoaDon'),'') IS NULL;
$$;

CREATE OR REPLACE FUNCTION portal_v2.invoice_lines(p_mst text, p_header text) RETURNS jsonb
LANGUAGE sql STABLE AS $$
    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'line', substring(i.id FROM length(p_header) + 2)::integer,
        'mauHoaDon', i.mau_hoadon, 'kyHieu', i.kyhieu_hoadon, 'soHoaDon', i.so_hoadon,
        'ngayHoaDon', to_char(i.ngay_hoadon,'YYYY-MM-DD'), 'maTraCuu', i.ma_tra_cuu, 'status', i.trang_thai_phat_hanh,
        'source', i.nguon_cap_nhat, 'nguoiMuaBan', i.nguoi_muaban, 'maSoThue', i.mst_nguoi_muaban,
        'tienHang', i.tien_hang::text, 'tienThue', i.thue::text)
        ORDER BY substring(i.id FROM length(p_header) + 2)::integer), '[]'::jsonb)
    FROM public.tblchungtu_dtl_hoadon_banra i
    WHERE i.mst = p_mst AND i.hdr_id = p_header AND i.id ~ ('^' || p_header || 'B[0-9]+$');
$$;

CREATE OR REPLACE FUNCTION portal_v2.invoice_status(p_mst text, p_header text) RETURNS text
LANGUAGE sql STABLE AS $$
    SELECT CASE WHEN bool_or(i.trang_thai_phat_hanh = 'pending') THEN 'pending'
                WHEN bool_or(i.trang_thai_phat_hanh = 'issued') THEN 'issued' END
    FROM public.tblchungtu_dtl_hoadon_banra i WHERE i.mst = p_mst AND i.hdr_id = p_header;
$$;

-- One calculation for the inventory report and the stock shown or checked on a voucher.
-- on_hand is the closing quantity, counting an undeclared opening balance as zero.
CREATE OR REPLACE FUNCTION portal_v2.inventory_rows(p_mst text, p_from date, p_to date)
RETURNS TABLE(code text, name text, warehouse text, opening_qty numeric, incoming numeric, outgoing numeric,
              closing_qty numeric, on_hand numeric)
LANGUAGE sql STABLE AS $$
    WITH movement AS (
        SELECT t.ma_vattu code, t.tk_no_ma_kho warehouse, t.ten_vattu name, t.soluong qty, t.ngay_ct dt, 1 dir
        FROM public.tblchungtu_dtl_nhapvattu t
        WHERE t.mst = p_mst AND t.ngay_ct >= date_trunc('year', p_from) AND t.ngay_ct < p_to + 1
        UNION ALL
        SELECT t.ma_vattu, t.tk_co_ma_kho, t.ten_vattu, t.soluong, t.ngay_ct, -1
        FROM public.tblchungtu_dtl_xuatvattu t
        WHERE t.mst = p_mst AND t.ngay_ct >= date_trunc('year', p_from) AND t.ngay_ct < p_to + 1
    ), flows AS (
        SELECT m.code, m.warehouse, max(m.name) name,
            sum(m.dir * m.qty) FILTER (WHERE m.dt < p_from) prior,
            sum(m.qty) FILTER (WHERE m.dt >= p_from AND m.dir = 1) incoming,
            sum(m.qty) FILTER (WHERE m.dt >= p_from AND m.dir = -1) outgoing
        FROM movement m GROUP BY m.code, m.warehouse
    ), opening AS (
        SELECT t.ma_vattu code, t.ma_kho warehouse, max(t.ten_vattu) name, sum(t.luong_dau_ky) qty
        FROM public.tbldmvattu_hanghoa t
        WHERE t.mst = p_mst AND t.nam::text = extract(year FROM p_from)::int::text
        GROUP BY t.ma_vattu, t.ma_kho
    )
    SELECT coalesce(o.code, f.code)::text, coalesce(o.name, f.name)::text, coalesce(o.warehouse, f.warehouse)::text,
        o.qty + coalesce(f.prior, 0), coalesce(f.incoming, 0), coalesce(f.outgoing, 0),
        o.qty + coalesce(f.prior, 0) + coalesce(f.incoming, 0) - coalesce(f.outgoing, 0),
        coalesce(o.qty, 0) + coalesce(f.prior, 0) + coalesce(f.incoming, 0) - coalesce(f.outgoing, 0)
    FROM opening o FULL JOIN flows f ON o.code = f.code AND o.warehouse = f.warehouse;
$$;

-- Quantities are validated by the caller. Lines of the same warehouse and item are added up (SPEC F4).
CREATE OR REPLACE FUNCTION portal_v2.stock_warnings(p_mst text, p_day date, p_payload jsonb) RETURNS jsonb
LANGUAGE plpgsql AS $$
DECLARE
    result jsonb;
BEGIN
    WITH issued AS (
        SELECT btrim(x.l->>'maKhoXuat') wh, btrim(x.l->>'maVatTu') item, min(x.n)::integer line,
               sum(nullif(btrim(x.l->>'soLuong'),'')::numeric) qty
        FROM jsonb_array_elements(portal_v2.rows_of(p_payload,'stockOut')) WITH ORDINALITY x(l,n)
        GROUP BY 1, 2
    ), received AS (
        SELECT btrim(x->>'maKhoNhap') wh, btrim(x->>'maVatTu') item,
               sum(nullif(btrim(x->>'soLuong'),'')::numeric) qty
        FROM jsonb_array_elements(portal_v2.rows_of(p_payload,'stockIn')) x
        GROUP BY 1, 2
    ), stock AS (
        SELECT * FROM portal_v2.inventory_rows(p_mst, p_day, p_day) WHERE EXISTS (SELECT FROM issued)
    ), short AS (
        SELECT i.line, i.item, i.wh, i.qty, coalesce(s.on_hand, 0) + coalesce(r.qty, 0) AS available
        FROM issued i
        LEFT JOIN stock s ON s.code = i.item AND s.warehouse = i.wh
        LEFT JOIN received r ON r.item = i.item AND r.wh = i.wh
    )
    SELECT coalesce(jsonb_agg(jsonb_build_object('code','stock_short','tab','stockOut','line',line,'message',
        format('Dòng %s · Vật tư %s kho %s: tồn %s, xuất %s, thiếu %s.', line, item, wh,
               trim_scale(available), trim_scale(qty), trim_scale(qty - available))) ORDER BY line), '[]'::jsonb)
    INTO result FROM short WHERE qty > available;
    RETURN result;
END $$;

-- 152 and 1561 with the material flag but no linked stock line: a warning at every kind, never a block.
CREATE OR REPLACE FUNCTION portal_v2.stock_detail_warnings(p_mst text, p_payload jsonb) RETURNS jsonb
LANGUAGE sql STABLE AS $$
    SELECT coalesce(jsonb_agg(jsonb_build_object('code','stock_detail_missing','tab','entries','line',w.n,'message',
        format('Dòng %s · %s TK %s chưa có dòng %s vật tư nối tới.', w.n, w.label, w.account, w.movement))
        ORDER BY w.n, w.label DESC), '[]'::jsonb)
    FROM (
        SELECT x.n::integer n, side.label, side.account, side.movement, side.tab
        FROM jsonb_array_elements(portal_v2.rows_of(p_payload,'entries')) WITH ORDINALITY x(l,n)
        CROSS JOIN LATERAL (VALUES
            ('Nợ', x.l->>'debit', 'nhập', 'stockIn'),
            ('Có', x.l->>'credit', 'xuất', 'stockOut')) side(label, account, movement, tab)
        WHERE (side.account LIKE '152%' OR side.account LIKE '1561%')
          AND EXISTS (SELECT FROM public.tbldmtaikhoan a
                      WHERE a.mst = p_mst AND a.sohieutk = side.account AND coalesce(a.tk_vattu_hanghoa,0) = 1)
          AND NOT EXISTS (SELECT FROM jsonb_array_elements(portal_v2.rows_of(p_payload, side.tab)) s
                          WHERE btrim(s->>'dongHachToan') = x.n::text)
    ) w;
$$;

-- Tax of the lines marked as not deductible. Zero when nothing is marked, whatever the allocation fields hold.
CREATE OR REPLACE FUNCTION portal_v2.non_deductible_tax(p_payload jsonb) RETURNS numeric
LANGUAGE sql IMMUTABLE AS $$
    SELECT coalesce(sum(CASE WHEN x->>'tienThue' ~ '^\d+(\.\d+)?$' THEN (x->>'tienThue')::numeric ELSE 0 END), 0)
    FROM jsonb_array_elements(portal_v2.rows_of(p_payload,'invoiceIn')) x WHERE x->>'khongKhauTru' = 'true';
$$;

CREATE OR REPLACE FUNCTION portal_v2.has_non_deductible(p_payload jsonb) RETURNS boolean
LANGUAGE sql IMMUTABLE AS $$
    SELECT EXISTS (SELECT FROM jsonb_array_elements(portal_v2.rows_of(p_payload,'invoiceIn')) x
                   WHERE x->>'khongKhauTru' = 'true');
$$;

-- SPEC G6. thueKhongKhauTru on a stock line is tax added to that line; on an accounting line it is tax of goods
-- that do not pass through stock. The two are separate and together must equal the marked tax.
CREATE OR REPLACE FUNCTION portal_v2.check_deduction(p_payload jsonb, p_places integer) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE
    r record;
    marked numeric;
    deductible numeric := 0;
    allocated numeric := 0;
    debit_133 numeric := 0;
    part numeric;
    first_line integer;
BEGIN
    IF NOT portal_v2.has_non_deductible(p_payload) THEN RETURN; END IF;
    FOR r IN SELECT x.l, x.n::integer n FROM jsonb_array_elements(portal_v2.rows_of(p_payload,'invoiceIn')) WITH ORDINALITY x(l,n) LOOP
        IF coalesce(nullif(btrim(r.l->>'tienThue'),''),'0') !~ '^\d+(\.\d+)?$' THEN
            PERFORM portal_v2.fail('V0400','validation_failed',format('Dòng %s · Tiền thuế không hợp lệ.',r.n),'invoiceIn',r.n,'tienThue');
        END IF;
        IF r.l->>'khongKhauTru' = 'true' THEN
            first_line := coalesce(first_line, r.n);
        ELSE
            deductible := deductible + coalesce(nullif(btrim(r.l->>'tienThue'),''),'0')::numeric;
        END IF;
    END LOOP;
    marked := portal_v2.non_deductible_tax(p_payload);
    FOR r IN
        SELECT t.tab, x.l, x.n::integer n FROM (VALUES ('entries'),('stockIn')) t(tab)
        CROSS JOIN LATERAL jsonb_array_elements(portal_v2.rows_of(p_payload, t.tab)) WITH ORDINALITY x(l,n)
    LOOP
        IF coalesce(nullif(btrim(r.l->>'thueKhongKhauTru'),''),'0') !~ '^\d+(\.\d+)?$' THEN
            PERFORM portal_v2.fail('V0400','validation_failed',format('Dòng %s · Thuế không khấu trừ không hợp lệ.',r.n),r.tab,r.n,'thueKhongKhauTru');
        END IF;
        part := coalesce(nullif(btrim(r.l->>'thueKhongKhauTru'),''),'0')::numeric;
        IF part <> round(part, p_places) THEN
            PERFORM portal_v2.fail('V0400','validation_failed',format('Dòng %s · Thuế không khấu trừ có quá nhiều chữ số thập phân.',r.n),r.tab,r.n,'thueKhongKhauTru');
        END IF;
        allocated := allocated + part;
        IF r.tab = 'entries' AND left(r.l->>'debit',3) = '133' THEN
            IF part > 0 THEN
                PERFORM portal_v2.fail('V0400','validation_failed',format('Dòng %s · Không cộng thuế không khấu trừ vào TK 133.',r.n),'entries',r.n,'thueKhongKhauTru');
            END IF;
            debit_133 := debit_133 + coalesce(nullif(btrim(r.l->>'amount'),''),'0')::numeric;
        END IF;
        IF r.tab = 'stockIn' AND part > 0 AND coalesce(btrim(r.l->>'dongHachToan'),'') !~ '^[1-9][0-9]{0,3}$' THEN
            PERFORM portal_v2.fail('V0400','validation_failed',format('Dòng %s · Chọn dòng hạch toán để cộng thuế không khấu trừ.',r.n),'stockIn',r.n,'dongHachToan');
        END IF;
    END LOOP;
    IF debit_133 > deductible THEN
        PERFORM portal_v2.fail('V0400','validation_failed',
            format('Tổng Nợ TK 133 (%s) lớn hơn thuế được khấu trừ (%s).', trim_scale(debit_133), trim_scale(deductible)),
            'invoiceIn', first_line, 'khongKhauTru');
    END IF;
    IF allocated <> marked THEN
        PERFORM portal_v2.fail('V0400','validation_failed',
            format('Thuế không khấu trừ đã phân bổ (%s) khác tiền thuế không khấu trừ (%s).', trim_scale(allocated), trim_scale(marked)),
            'invoiceIn', first_line, 'khongKhauTru');
    END IF;
END $$;

-- Kind of a saved draft: the new key when present, otherwise the stored display name.
-- Both run once per draft in the list and in the menu counts, so they are plpgsql to reuse their plans.
CREATE OR REPLACE FUNCTION portal_v2.draft_kind(p_details jsonb) RETURNS text
LANGUAGE plpgsql STABLE AS $$
DECLARE
    result text;
BEGIN
    SELECT k.kind INTO result FROM portal_v2.voucher_kind k WHERE k.kind = p_details->>'kindKey';
    IF result IS NULL THEN
        SELECT k.kind INTO result FROM portal_v2.voucher_kind k
        WHERE replace(p_details->>'kind', U&'\2013', '-') IN (k.name, k.menu_name) ORDER BY k.menu_order LIMIT 1;
    END IF;
    RETURN result;
END $$;

-- Draft amounts in VND, or null while the accounting lines are incomplete. The rate may be typed Vietnamese style.
CREATE OR REPLACE FUNCTION portal_v2.draft_amount(p_details jsonb) RETURNS numeric
LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    line jsonb;
    amount text;
    total numeric;
    rate text := p_details->>'rate';
    factor numeric := 1;
BEGIN
    IF jsonb_typeof(p_details->'entries') IS DISTINCT FROM 'array' THEN RETURN NULL; END IF;
    FOR line IN SELECT value FROM jsonb_array_elements(p_details->'entries') LOOP
        amount := coalesce(line->>'amount','');
        IF coalesce(line->>'debit','') = '' AND coalesce(line->>'credit','') = '' AND amount = '' THEN CONTINUE; END IF;
        IF amount !~ '^\d+(\.\d+)?$' THEN RETURN NULL; END IF;
        total := coalesce(total, 0) + amount::numeric;
    END LOOP;
    IF upper(coalesce(nullif(p_details->>'currency',''),'VND')) <> 'VND' THEN
        factor := CASE
            WHEN rate ~ '^\d{1,3}(\.\d{3})+(,\d+)?$' THEN replace(replace(rate,'.',''),',','.')::numeric
            WHEN rate ~ '^\d+([.,]\d+)?$' THEN replace(rate,',','.')::numeric
        END;
    END IF;
    RETURN round(total * factor);
END $$;

-- Every voucher the user may see, one row each, at its furthest state (SPEC A7, A8).
-- voucher_list_v1 and voucher_counts_v1 both read this, so menu numbers always match the list.
CREATE OR REPLACE FUNCTION portal_v2.voucher_rows(p_mst text, p_uid text, p_from date, p_to date)
RETURNS TABLE(id text, source text, kind text, number text, book_number text, date text, title text, partner text,
              amount text, approval text, posting text, invoice_status text, mine boolean, review_id text, document_id text)
LANGUAGE sql STABLE AS $$
    WITH rights AS (
        SELECT count(*) > 0 AS member, coalesce(bool_or(m.reviewer), false) AS reviewer
        FROM purchase.member m WHERE m.uid = p_uid AND m.mst = p_mst
    ), headers AS (
        SELECT h.id, h.kyhieu_ct, h.stt_gs, h.loai_chungtu, h.ngay_ct::date AS day, h.noi_dung, h.ten_donvi,
               h.ten_nguoi_giao_dich
        FROM public.tblchungtu_hdr h
        WHERE h.mst = p_mst AND (p_from IS NULL OR h.ngay_ct >= p_from) AND (p_to IS NULL OR h.ngay_ct < p_to + 1)
    ), amounts AS (
        SELECT d.hdr_id, sum(d.so_tien) AS total FROM public.tblchungtu_dtl_hachtoan d
        WHERE d.mst = p_mst AND (p_from IS NULL OR d.ngay_ct >= p_from) AND (p_to IS NULL OR d.ngay_ct < p_to + 1)
        GROUP BY d.hdr_id
    ), issued AS (
        SELECT i.hdr_id, CASE WHEN bool_or(i.trang_thai_phat_hanh = 'pending') THEN 'pending'
                              WHEN bool_or(i.trang_thai_phat_hanh = 'issued') THEN 'issued' END AS status
        FROM public.tblchungtu_dtl_hoadon_banra i
        WHERE i.mst = p_mst AND i.trang_thai_phat_hanh IS NOT NULL
        GROUP BY i.hdr_id
    ), reviews AS (
        SELECT v.id::text AS id, 'review' AS source, v.kind, coalesce(v.voucher_number, h.kyhieu_ct)::text AS number,
            coalesce(v.stt_gs, h.stt_gs)::text AS book_number, v.day::text AS date, v.title,
            coalesce(nullif(v.payload#>>'{header,tenDonVi}',''), nullif(v.payload->>'partner',''),
                     v.payload#>>'{header,tenNguoiGiaoDich}') AS partner,
            coalesce(a.total, round((SELECT sum(CASE WHEN e->>'amount' ~ '^\d+(\.\d+)?$' THEN (e->>'amount')::numeric END)
                        FROM jsonb_array_elements(portal_v2.rows_of(v.payload,'entries')) e) * r.rate)
                     + round(portal_v2.non_deductible_tax(v.payload) * r.rate))::text AS amount,
            CASE v.state WHEN 'posted' THEN 'approved' ELSE v.state END AS approval,
            CASE v.state WHEN 'posted' THEN 'posted' ELSE 'unposted' END AS posting,
            i.status AS invoice_status, v.author = p_uid AS mine, v.id::text AS review_id, v.header_id::text AS document_id
        FROM portal_v2.voucher_review v
        CROSS JOIN rights
        CROSS JOIN LATERAL (SELECT CASE WHEN upper(coalesce(nullif(v.payload->>'currency',''),'VND')) <> 'VND'
                AND v.payload->>'rate' ~ '^\d+(\.\d+)?$' THEN (v.payload->>'rate')::numeric ELSE 1 END AS rate) r
        LEFT JOIN headers h ON h.id = v.header_id
        LEFT JOIN amounts a ON a.hdr_id = v.header_id
        LEFT JOIN issued i ON i.hdr_id = v.header_id
        WHERE v.mst = p_mst AND (p_from IS NULL OR v.day >= p_from) AND (p_to IS NULL OR v.day <= p_to)
          AND (v.state = 'posted' OR v.author = p_uid OR rights.reviewer)
    ), drafts AS (
        SELECT w.item_id::text, 'work', portal_v2.draft_kind(w.details), n.voucher_number, NULL, w.work_date::text, w.title,
            coalesce(nullif(w.details#>>'{header,tenDonVi}',''), nullif(w.details->>'partner',''),
                     w.details#>>'{header,tenNguoiGiaoDich}'),
            portal_v2.draft_amount(w.details)::text, 'draft', 'unposted', NULL, true, NULL, NULL
        FROM portal_v2.work_item w
        LEFT JOIN portal_v2.voucher_number_registry n
            ON n.mst = w.mst AND n.source_type = 'voucher_review' AND n.source_id = w.item_id::text
        WHERE w.mst = p_mst AND w.owner_id = p_uid AND w.category = 'vouchers'
          AND (p_from IS NULL OR w.work_date >= p_from) AND (p_to IS NULL OR w.work_date <= p_to)
          AND NOT EXISTS (SELECT FROM portal_v2.voucher_review v WHERE v.mst = w.mst AND v.id = w.item_id)
    ), receipts AS (
        SELECT c.id::text, 'receipt', 'purchase.receipt', coalesce(c.voucher_number, h.kyhieu_ct)::text,
            coalesce(c.stt_gs, h.stt_gs)::text, d.day::text, c.body->>'note',
            (SELECT k.ten_congty::text FROM public.tblkhachhang_nhacungcap k WHERE k.mst = c.mst
                AND k.id = portal_v2.partner_resolve(c.mst, 'customer', c.body->>'supplier')),
            coalesce(a.total, (SELECT sum(round((l->>'qty')::numeric * (l->>'price')::numeric)
                        + round(round((l->>'qty')::numeric * (l->>'price')::numeric) * (l->>'vat')::numeric / 100))
                    FROM jsonb_array_elements(portal_v2.rows_of(c.body,'lines')) l))::text,
            CASE c.status WHEN 'DRAFT' THEN CASE WHEN c.history->-1->>'action' = 'RETURN' THEN 'returned' ELSE 'draft' END
                 WHEN 'PENDING' THEN 'pending' ELSE 'approved' END,
            CASE c.status WHEN 'POSTED' THEN 'posted' ELSE 'unposted' END,
            NULL, c.owner_uid = p_uid, NULL, c.header_id::text
        FROM purchase.receipt c
        CROSS JOIN rights
        CROSS JOIN LATERAL (SELECT coalesce(portal_v2.voucher_day(c.body->>'date'), c.month) AS day) d
        LEFT JOIN headers h ON h.id = c.header_id
        LEFT JOIN amounts a ON a.hdr_id = c.header_id
        WHERE c.mst = p_mst AND rights.member
          AND (p_from IS NULL OR d.day >= p_from) AND (p_to IS NULL OR d.day <= p_to)
    ), ledger AS (
        SELECT h.id::text, 'ledger',
            CASE h.loai_chungtu WHEN 'PT' THEN 'phieuthutienmat' WHEN 'PC' THEN 'phieuchitienmat'
                WHEN 'NH' THEN 'chungtunganhang' WHEN 'UNC' THEN 'chungtunganhang' WHEN 'BH' THEN 'banhangthutiensau'
                WHEN 'PN' THEN 'phieunhapvattucongcu' WHEN 'LC' THEN 'chungtuluuchuyennoibo'
                WHEN 'TT' THEN 'tangtaisan' WHEN 'TS+' THEN 'tangtaisan' WHEN 'GT' THEN 'giamtaisan'
                WHEN 'TS-' THEN 'giamtaisan' WHEN 'GS' THEN 'chungtughiso' WHEN 'PX' THEN 'phieuxuatvattucongcu'
                WHEN 'KH' THEN 'khauhaotaisan' END,
            h.kyhieu_ct::text, h.stt_gs::text, h.day::text, h.noi_dung::text,
            coalesce(nullif(h.ten_donvi,''), h.ten_nguoi_giao_dich)::text, a.total::text, NULL, 'posted',
            i.status, false, NULL, h.id::text
        FROM headers h
        LEFT JOIN amounts a ON a.hdr_id = h.id
        LEFT JOIN issued i ON i.hdr_id = h.id
        WHERE NOT EXISTS (SELECT FROM portal_v2.voucher_review v WHERE v.mst = p_mst AND v.header_id = h.id)
          AND NOT EXISTS (SELECT FROM purchase.receipt c WHERE c.header_id = h.id AND c.mst = p_mst)
    )
    SELECT * FROM reviews
    UNION ALL SELECT * FROM drafts
    UNION ALL SELECT * FROM receipts
    UNION ALL SELECT * FROM ledger;
$$;

-- Parameters are read into typed variables once: an expression on jsonb would be evaluated again for every row.
-- Plans are always built for the actual unit and dates; a generic plan of this union takes many seconds.
CREATE OR REPLACE PROCEDURE portal_v2.voucher_list_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql SET plan_cache_mode = force_custom_plan AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_uid text := p->>'uid';
    v_ref text := coalesce(p->>'ref','');
    -- A link to one voucher finds it whatever period is selected.
    v_from date := CASE WHEN coalesce(p->>'ref','') = '' THEN (p->>'from')::date END;
    v_to date := CASE WHEN coalesce(p->>'ref','') = '' THEN (p->>'to')::date END;
    v_kind text := coalesce(p->>'kind','');
    v_approval text := coalesce(p->>'approval','');
    v_posting text := coalesce(p->>'posting','');
    v_invoice text := coalesce(p->>'invoice','');
    v_search text := lower(coalesce(p->>'search',''));
    v_size integer := (p->>'size')::integer;
    v_offset bigint := (p->>'offset')::bigint;
BEGIN
    OPEN p_result FOR
    WITH found AS (
        SELECT r.* FROM portal_v2.voucher_rows(v_mst, v_uid, v_from, v_to) r
        WHERE (v_ref = '' OR v_ref IN (r.id, r.document_id, r.review_id))
          AND (v_kind = '' OR r.kind = v_kind)
          AND (v_approval = '' OR r.approval = v_approval)
          AND (v_posting = '' OR r.posting = v_posting)
          AND (v_invoice = '' OR r.invoice_status = v_invoice)
          AND (v_search = '' OR
               strpos(lower(concat_ws(' ', r.number, r.book_number, r.title, r.partner, r.date, r.amount)), v_search) > 0)
    ), batch AS (
        SELECT * FROM found f ORDER BY f.date DESC, f.number DESC NULLS LAST, f.id
        LIMIT v_size OFFSET v_offset
    )
    SELECT (SELECT count(*) FROM found) AS total, b.*
    FROM (VALUES (1)) single(n) LEFT JOIN batch b ON true
    ORDER BY b.date DESC, b.number DESC NULLS LAST, b.id;
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.voucher_counts_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql SET plan_cache_mode = force_custom_plan AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_uid text := p->>'uid';
    v_from date := (p->>'from')::date;
    v_to date := (p->>'to')::date;
    v_approval text := coalesce(p->>'approval','');
    v_posting text := coalesce(p->>'posting','');
    v_invoice text := coalesce(p->>'invoice','');
    v_search text := lower(coalesce(p->>'search',''));
BEGIN
    OPEN p_result FOR
    WITH found AS (
        SELECT r.kind, r.approval, r.posting
        FROM portal_v2.voucher_rows(v_mst, v_uid, v_from, v_to) r
        WHERE (v_approval = '' OR r.approval = v_approval)
          AND (v_posting = '' OR r.posting = v_posting)
          AND (v_invoice = '' OR r.invoice_status = v_invoice)
          AND (v_search = '' OR
               strpos(lower(concat_ws(' ', r.number, r.book_number, r.title, r.partner, r.date, r.amount)), v_search) > 0)
    ), grouped AS (
        SELECT grouping(f.kind) = 1 AS everything, f.kind, count(*) AS total,
            count(*) FILTER (WHERE f.approval = 'draft') AS draft,
            count(*) FILTER (WHERE f.approval = 'pending') AS pending,
            count(*) FILTER (WHERE f.approval = 'approved' AND f.posting = 'unposted') AS approved,
            count(*) FILTER (WHERE f.posting = 'posted') AS posted
        FROM found f GROUP BY GROUPING SETS ((f.kind), ())
    )
    SELECT k.kind, coalesce(g.total,0) AS total, coalesce(g.draft,0) AS draft, coalesce(g.pending,0) AS pending,
        coalesce(g.approved,0) AS approved, coalesce(g.posted,0) AS posted
    FROM (SELECT kind, menu_order, false AS everything FROM portal_v2.voucher_kind WHERE active
          UNION ALL SELECT 'all', 0, true) k
    LEFT JOIN grouped g ON g.everything = k.everything AND (k.everything OR g.kind = k.kind)
    ORDER BY k.menu_order;
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.voucher_kinds_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
BEGIN
    OPEN p_result FOR SELECT kind, code, name, menu_name, to_jsonb(tabs) AS tabs, partner_role, default_payment,
        menu_order, entry_path FROM portal_v2.voucher_kind WHERE active ORDER BY menu_order;
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.taxable_goods_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
BEGIN
    OPEN p_result FOR SELECT ma_loai AS code, ten_loai AS name,
        CASE WHEN thuesuat >= 0 THEN trim_scale(thuesuat)::text END AS rate
        FROM public.tbldmthue_suat_banra ORDER BY thuesuat NULLS LAST, ma_loai;
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.voucher_setting_get_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE p jsonb := p_params::jsonb;
BEGIN
    OPEN p_result FOR SELECT s.numbering, s.overstock, s.pending_invoice, s.version,
        EXISTS (SELECT FROM portal_v2.unit_access a
                WHERE a.mst = p->>'mst' AND a.user_id = p->>'uid' AND a.role = 'manager') AS may_edit
        FROM portal_v2.unit_setting(p->>'mst') s;
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.voucher_setting_save_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    current portal_v2.voucher_setting;
    v_numbering text := p->>'numbering';
    v_overstock text := p->>'overstock';
    v_pending boolean;
BEGIN
    PERFORM 1 FROM portal_v2.unit_access WHERE mst = v_mst AND user_id = p->>'uid' AND role = 'manager' FOR SHARE;
    IF NOT FOUND THEN
        PERFORM portal_v2.fail('V0403','not_allowed','Chỉ quản trị đơn vị được sửa thiết lập chứng từ.');
    END IF;
    IF v_numbering IS NULL OR v_numbering NOT IN ('on_approve','on_create')
       OR v_overstock IS NULL OR v_overstock NOT IN ('warn','block')
       OR coalesce(jsonb_typeof(p->'pending_invoice'),'') <> 'boolean' THEN
        PERFORM portal_v2.fail('V0400','validation_failed','Thiết lập chứng từ không hợp lệ.');
    END IF;
    v_pending := (p->>'pending_invoice')::boolean;
    PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|','vset',v_mst),0));
    current := portal_v2.unit_setting(v_mst);
    IF (current.numbering, current.overstock, current.pending_invoice) IS DISTINCT FROM (v_numbering, v_overstock, v_pending) THEN
        IF (p->>'version')::integer IS DISTINCT FROM current.version THEN
            PERFORM portal_v2.fail('V0409','version_conflict','Thiết lập đã được người khác sửa. Tải lại trước khi lưu.');
        END IF;
        INSERT INTO portal_v2.voucher_setting AS s (mst,numbering,overstock,pending_invoice,version,updated_by,updated_at,history)
        VALUES (v_mst, v_numbering, v_overstock, v_pending, current.version + 1, p->>'uid', now(),
            current.history || jsonb_build_object('actor', p->>'uid', 'at', now(),
                'from', jsonb_build_object('numbering',current.numbering,'overstock',current.overstock,'pending_invoice',current.pending_invoice),
                'to', jsonb_build_object('numbering',v_numbering,'overstock',v_overstock,'pending_invoice',v_pending)))
        ON CONFLICT (mst) DO UPDATE SET numbering=excluded.numbering, overstock=excluded.overstock,
            pending_invoice=excluded.pending_invoice, version=excluded.version, updated_by=excluded.updated_by,
            updated_at=excluded.updated_at, history=excluded.history;
    END IF;
    CALL portal_v2.voucher_setting_get_v1(p_params, p_result);
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.employee_search_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_term text := coalesce(nullif(btrim(p->>'keyword'),''), nullif(btrim(p->>'search'),''), '');
    v_page integer := 1;
    v_size integer := 10;
    v_raw text := coalesce(nullif(btrim(p->>'pageSize'),''), btrim(p->>'size'), '');
BEGIN
    IF btrim(coalesce(p->>'page','')) ~ '^\d{1,9}$' THEN v_page := greatest(1, btrim(p->>'page')::integer); END IF;
    IF v_raw ~ '^\d{1,5}$' THEN v_size := greatest(1, least(v_raw::integer, 500)); END IF;
    OPEN p_result FOR
    SELECT c.ma_vattu AS ma, c.ten_vattu AS ten, c.bo_phan, c.chuc_vu, c.trang_thai::integer AS trang_thai,
           count(*) OVER()::integer AS total
    FROM public.tbldmcanbo_141 c
    WHERE c.mst = p#>>'{user,tax_code}'
      AND (btrim(coalesce(p->>'trang_thai','')) NOT IN ('0','1') OR c.trang_thai = btrim(p->>'trang_thai')::integer)
      AND (v_term = '' OR strpos(lower(concat_ws(' ', c.ma_vattu, c.ten_vattu, c.bo_phan, c.chuc_vu)), lower(v_term)) > 0)
    ORDER BY c.ma_vattu
    LIMIT v_size OFFSET (v_page - 1)::bigint * v_size;
END $$;

-- The code identifies the person in posted lines, so it never changes after creation.
CREATE OR REPLACE PROCEDURE portal_v2.employee_save_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(p#>>'{user,tax_code}','');
    v_code text := btrim(coalesce(p->>'ma',''));
    v_name text := btrim(coalesce(p->>'ten',''));
    v_department text := nullif(btrim(coalesce(p->>'bo_phan','')),'');
    v_position text := nullif(btrim(coalesce(p->>'chuc_vu','')),'');
    v_status text := coalesce(nullif(btrim(p->>'trang_thai'),''),'1');
    outcome text := 'ok';
BEGIN
    IF v_mst IS NULL THEN PERFORM portal_v2.fail('V0403','not_allowed','Chọn đơn vị làm việc.'); END IF;
    IF v_code !~ '^[0-9A-Za-z._-]{1,20}$' OR length(v_name) NOT BETWEEN 1 AND 100
       OR length(v_department) > 100 OR length(v_position) > 100 OR v_status NOT IN ('0','1') THEN
        PERFORM portal_v2.fail('V0400','validation_failed',
            'Kiểm tra mã (tối đa 20 ký tự, không dấu cách), tên, bộ phận, chức vụ và trạng thái.');
    END IF;
    IF coalesce((p->>'is_new')::boolean, false) THEN
        INSERT INTO public.tbldmcanbo_141 (mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,bo_phan,chuc_vu,trang_thai)
        VALUES (v_mst,'141','-','-',v_code,v_name,v_department,v_position,v_status::smallint)
        ON CONFLICT DO NOTHING;
        IF NOT FOUND THEN outcome := 'duplicate'; END IF;
    ELSE
        UPDATE public.tbldmcanbo_141 SET ten_vattu=v_name, bo_phan=v_department, chuc_vu=v_position, trang_thai=v_status::smallint
        WHERE mst = v_mst AND ma_vattu = v_code;
        IF NOT FOUND THEN outcome := 'missing'; END IF;
    END IF;
    OPEN p_result FOR SELECT outcome AS outcome;
END $$;

REVOKE EXECUTE ON FUNCTION portal_v2.fail(text,text,text,text,integer,text,text), portal_v2.rows_of(jsonb,text),
    portal_v2.unit_setting(text), portal_v2.tax_type_code(text), portal_v2.invoice_blank(jsonb),
    portal_v2.invoice_lines(text,text), portal_v2.invoice_status(text,text), portal_v2.inventory_rows(text,date,date),
    portal_v2.stock_warnings(text,date,jsonb), portal_v2.stock_detail_warnings(text,jsonb),
    portal_v2.non_deductible_tax(jsonb), portal_v2.has_non_deductible(jsonb), portal_v2.check_deduction(jsonb,integer),
    portal_v2.draft_kind(jsonb), portal_v2.draft_amount(jsonb), portal_v2.voucher_rows(text,text,date,date) FROM PUBLIC;
REVOKE EXECUTE ON PROCEDURE portal_v2.voucher_list_v1(text,refcursor), portal_v2.voucher_counts_v1(text,refcursor),
    portal_v2.voucher_kinds_v1(text,refcursor), portal_v2.taxable_goods_v1(text,refcursor),
    portal_v2.voucher_setting_get_v1(text,refcursor), portal_v2.voucher_setting_save_v1(text,refcursor),
    portal_v2.employee_search_v1(text,refcursor), portal_v2.employee_save_v1(text,refcursor) FROM PUBLIC;

COMMIT;
