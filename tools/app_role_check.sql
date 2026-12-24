-- FEAT-PARTNER-MERGE-01. Kiểm quyền của role ứng dụng trên một DB đã áp migration và grants.sql. CHỈ ĐỌC: không đổi
-- dữ liệu, không đổi quyền, không tạo gì. Chạy bằng tài khoản chủ DB (không phải role ứng dụng).
--
-- 1. Sửa tên role ở MỘT dòng duy nhất: dòng khai app_role trong khối cfg bên dưới (giá trị APP_ROLE trong file env).
-- 2. Chạy:
--      DBeaver: mở file, chạy cả script (Alt+X). Không cần psql.
--      psql:    psql -X -v ON_ERROR_STOP=1 -h <host> -p <port> -U <chủ DB> -d <database> -f tools/app_role_check.sql
-- 3. Đọc kết quả: dòng LỖI nằm trên cùng, dòng cuối là TỔNG KẾT. Còn dòng LỖI thì chưa được lên production.
--    LƯU Ý là điều đã biết và cố ý (xem cột ghi chú), không tính là lỗi. ĐẠT là quyền đúng như mong đợi.
--
-- Nội dung kiểm, theo src/main/resources/db/grants.sql:
--   Role      tồn tại, không phải superuser, không tạo được role hay DB, không sở hữu bảng hay routine nào
--             (chủ sở hữu có mọi quyền nên mọi dòng bên dưới sẽ đạt giả; vì vậy chỉ báo lỗi role rồi dừng).
--   Schema    USAGE trên public, portal_v2, purchase, commerce; không CREATE trong schema, không CREATE trong DB.
--   Routine   EXECUTE mọi hàm và thủ tục trong bốn schema (routine chạy bằng quyền người gọi nên hàm con
--             cũng cần quyền), trừ danh sách cố ý không cấp bên dưới. Hàm trigger và hàm của extension không tính.
--   Bảng      portal_v2, purchase, commerce: SELECT, INSERT, UPDATE, DELETE, trừ các bảng bị thu bớt theo grants.sql
--             (nhật ký, tiền, danh mục cố định, partner_alias, partner_merge). public: SELECT mọi bảng; INSERT, UPDATE
--             đúng các bảng danh sách bên dưới; không DELETE, không TRUNCATE; hai danh mục cũ tbldmkhachhang và
--             tbldmnhacungcap chỉ đọc.
--   Sequence  USAGE trên sequence của ba schema ứng dụng và hai sequence của public mà bảng k_orgs, k_users dùng.
--   k_metadata  mọi bảng danh mục đang bật phải ghi được (INSERT, UPDATE), để màn danh mục chung không lỗi giữa chừng.
BEGIN TRANSACTION READ ONLY;
WITH cfg AS (
    SELECT 'trustbook_uat_app'::text AS app_role   -- SỬA Ở ĐÂY: tên role ứng dụng (APP_ROLE), đây là chỗ khai duy nhất
), who AS (
    SELECT c.app_role, r.oid AS rid, r.rolsuper, r.rolcreaterole, r.rolcreatedb,
        (SELECT count(*) FROM pg_class k JOIN pg_namespace n ON n.oid = k.relnamespace
          WHERE n.nspname IN ('public', 'portal_v2', 'purchase', 'commerce') AND k.relkind IN ('r', 'p', 'v', 'm', 'S')
            AND pg_has_role(r.oid, k.relowner, 'member'))
        + (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
          WHERE n.nspname IN ('public', 'portal_v2', 'purchase', 'commerce') AND pg_has_role(r.oid, p.proowner, 'member')) AS owned
    FROM cfg c LEFT JOIN pg_roles r ON r.rolname = c.app_role
), ok AS (
    -- Chỉ khi role đúng là role ứng dụng thường mới kiểm các phần còn lại.
    SELECT rid FROM who WHERE rid IS NOT NULL AND NOT rolsuper AND owned = 0
), skipped(nsp, name, why) AS (
    -- (c) Routine cố ý KHÔNG cấp cho ứng dụng.
    VALUES ('portal_v2', 'partner_migrate_v1',
            'Chuyển đổi dữ liệu một lần, do chủ DB chạy khi áp portal-partner-v1.sql. Ứng dụng không gọi.')
), restricted AS (
    -- (b) Quyền ghi bị thu trong grants.sql trên bảng của ba schema ứng dụng.
    SELECT t.tbl, p.priv, g.why FROM (VALUES
        (ARRAY['commerce.ops_log', 'commerce.invoice_amendment', 'commerce.handover', 'commerce.payment_file',
               'commerce.payment_entry_file', 'commerce.invoice_file', 'commerce.payment_event_log',
               'portal_v2.access_log', 'portal_v2.period_log', 'portal_v2.opening_log',
               'portal_v2.voucher_history', 'portal_v2.voucher_number_registry',
               'portal_v2.voucher_reopen_snapshot', 'portal_v2.item_legacy_map', 'portal_v2.cost_posting',
               'portal_v2.year_log'],
         ARRAY['UPDATE', 'DELETE'], 'Bằng chứng: chỉ thêm và đọc'),
        (ARRAY['commerce.receipt', 'commerce.payment_entry', 'commerce.payment_claim', 'commerce.refund',
               'commerce.bank_account', 'commerce.trial', 'commerce.trial_identity_claim',
               'commerce.trial_extension_request', 'commerce.activation_queue',
               'portal_v2.voucher_counter', 'portal_v2.voucher_setting'],
         ARRAY['DELETE'], 'Bản ghi tiền, trial và bộ đếm: đổi trạng thái, không xóa'),
        (ARRAY['portal_v2.voucher_kind'], ARRAY['INSERT', 'UPDATE', 'DELETE'], 'Danh mục loại chứng từ do migration cố định'),
        (ARRAY['portal_v2.renumber_active_tx'], ARRAY['INSERT', 'UPDATE', 'DELETE'], 'Ngữ cảnh giao dịch đánh số lại (F-03): chỉ renumber_apply_v1 SECURITY DEFINER ghi'),
        (ARRAY['portal_v2.partner_alias'], ARRAY['UPDATE', 'DELETE'], 'Mã cũ chỉ được thêm'),
        (ARRAY['portal_v2.partner_merge'], ARRAY['DELETE'], 'Lịch sử ghép không bao giờ xóa')
    ) g(tables, privs, why), unnest(g.tables) t(tbl), unnest(g.privs) p(priv)
), routine AS (
    SELECT p.oid, n.nspname, p.proname, p.oid::regprocedure::text AS sig
    FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname IN ('public', 'portal_v2', 'purchase', 'commerce') AND p.prokind IN ('f', 'p')
      AND p.prorettype <> 'trigger'::regtype
      AND NOT EXISTS (SELECT FROM pg_depend d WHERE d.objid = p.oid AND d.deptype = 'e')
), apptab AS (
    SELECT c.oid, n.nspname, format('%s.%s', n.nspname, c.relname) AS q
    FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname IN ('portal_v2', 'purchase', 'commerce') AND c.relkind IN ('r', 'p')
), pubtab AS (
    SELECT c.oid, c.relname, format('public.%s', c.relname) AS q
    FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p', 'v', 'm')
      AND NOT EXISTS (SELECT FROM pg_depend d WHERE d.objid = c.oid AND d.deptype = 'e')
), pubwrite(tbl, ins, upd) AS (
    -- Bảng public mà ứng dụng được ghi: (INSERT, UPDATE). Bảng ngoài danh sách không được kiểm INSERT, UPDATE.
    SELECT t.tbl, g.ins, g.upd FROM (VALUES
        (ARRAY['k_orgs', 'k_users', 'tbldmnamtaichinh', 'tblchungtu_hdr', 'tblchungtu_dtl_hachtoan', 'tblchungtu_dtl_nhapvattu',
               'tblchungtu_dtl_hoadon', 'tblgiaodich_taikhoan', 'tblgiaodich_vattu', 'tbldmcanbo_141', 'tbldmtaisan',
               'tbldmchiphi_tratruoc', 'tbldmvattu_hanghoa', 'tbldmkhohang', 'tbldmnhomhang', 'tbldmtaikhoan',
               'tbldmtaikhoan_chitiet', 'tblkhachhang_nhacungcap'], true, true),
        (ARRAY['tblgiaodich_ngoaite', 'tblchungtu_dtl_xuatvattu', 'tblchungtu_dtl_hoadon_banra', 'tblchungtu_dtl_tangtaisan',
               'tblchungtu_dtl_giamtaisan', 'tblchungtu_dtl_khaohao'], true, false),
        (ARRAY['tbldmkhachhang', 'tbldmnhacungcap'], false, false)
    ) g(tables, ins, upd), unnest(g.tables) t(tbl)
), banra(col, allowed) AS (
    -- Hóa đơn bán ra: chỉ các cột điền thông tin phát hành sau khi ghi sổ được sửa, không cột tiền.
    VALUES ('mau_hoadon', true), ('kyhieu_hoadon', true), ('so_hoadon', true), ('ngay_hoadon', true),
           ('trang_thai_phat_hanh', true), ('nguon_cap_nhat', true), ('ma_tra_cuu', true), ('nguoi_cap_nhat', true),
           ('thoi_gian_cap_nhat', true), ('tien_hang', false), ('thue', false), ('tongtien', false),
           ('ngay_ct', false), ('mst', false), ('hdr_id', false)
), meta AS (
    -- Bảng danh mục mà màn danh mục chung được ghi (public.k_metadata, status = 1). Bỏ qua nếu bảng này chưa có.
    SELECT unnest(xpath('//table_name/text()', x))::text AS tbl
    FROM (SELECT CASE WHEN to_regclass('public.k_metadata') IS NOT NULL
                      THEN query_to_xml('SELECT table_name FROM public.k_metadata WHERE status = 1', false, false, '') END AS x) q
    WHERE x IS NOT NULL
), probe(loai, obj, quyen, mong, thuc, extra, info, forced, note) AS (
    -- Mỗi nhánh trả: loại, đối tượng, quyền, mong đợi (true: có quyền), thực tế, ghi chú số lượng, chỉ-lưu-ý, kết quả ép, ghi chú.
    SELECT 'Role', w.app_role, 'tồn tại', true, w.rid IS NOT NULL, NULL, false, NULL,
           CASE WHEN w.rid IS NULL THEN 'Không có role này trên máy chủ. Sửa tên ở đầu file; các mục còn lại chưa kiểm.' END
    FROM who w
    UNION ALL
    SELECT 'Role', w.app_role, 'là superuser', false, w.rolsuper, NULL, false, NULL,
           CASE WHEN w.rolsuper THEN 'Superuser qua mọi kiểm tra quyền. Kiểm bằng role ứng dụng thật; các mục còn lại chưa kiểm.' END
    FROM who w WHERE w.rid IS NOT NULL
    UNION ALL
    SELECT 'Role', w.app_role, 'tạo được role hoặc DB', false, w.rolcreaterole OR w.rolcreatedb, NULL, false, NULL, NULL
    FROM who w WHERE w.rid IS NOT NULL
    UNION ALL
    SELECT 'Role', w.app_role, 'sở hữu bảng, sequence hoặc routine (hoặc là thành viên của chủ sở hữu)', false, w.owned > 0,
           w.owned::text || ' đối tượng', false, NULL,
           CASE WHEN w.owned > 0 THEN 'Chủ sở hữu có mọi quyền nên các dòng bên dưới sẽ đạt giả. Dùng role ứng dụng riêng, không phải chủ DB; các mục còn lại chưa kiểm.' END
    FROM who w WHERE w.rid IS NOT NULL
    UNION ALL
    SELECT 'Schema', s.n, 'USAGE', true, has_schema_privilege(o.rid, s.n, 'USAGE'), NULL, false, NULL, NULL
    FROM ok o CROSS JOIN (VALUES ('public'), ('portal_v2'), ('purchase'), ('commerce')) s(n)
    UNION ALL
    SELECT 'Schema', s.n, 'CREATE', false, has_schema_privilege(o.rid, s.n, 'CREATE'), NULL, false, NULL,
           'Quyền này không đến từ grants.sql mà từ PUBLIC hoặc cấp riêng. PostgreSQL 14 trở xuống cho PUBLIC tạo trong schema public: REVOKE CREATE ON SCHEMA public FROM PUBLIC.'
    FROM ok o CROSS JOIN (VALUES ('public'), ('portal_v2'), ('purchase'), ('commerce')) s(n)
    UNION ALL
    SELECT 'Database', current_database(), 'CREATE', false, has_database_privilege(o.rid, current_database(), 'CREATE'), NULL, false, NULL,
           'Quyền tạo schema trong database này không đến từ grants.sql. Kiểm ACL của database.'
    FROM ok o
    UNION ALL
    -- Routine: một dòng tổng mỗi schema, và từng routine thiếu quyền.
    SELECT 'Routine', r.nspname || ': ' || count(*) || ' hàm và thủ tục', 'EXECUTE', true,
           bool_and(has_function_privilege(o.rid, r.oid, 'EXECUTE')),
           count(*) FILTER (WHERE has_function_privilege(o.rid, r.oid, 'EXECUTE')) || '/' || count(*), false, NULL, NULL
    FROM routine r CROSS JOIN ok o
    WHERE NOT EXISTS (SELECT FROM skipped s WHERE s.nsp = r.nspname AND s.name = r.proname)
    GROUP BY r.nspname
    UNION ALL
    SELECT 'Routine', r.sig, 'EXECUTE', true, false, NULL, false, NULL,
           'Ứng dụng gọi routine này (trực tiếp hoặc lồng bên trong) nhưng chưa được cấp. Thêm vào grants.sql rồi chạy lại.'
    FROM routine r CROSS JOIN ok o
    WHERE NOT has_function_privilege(o.rid, r.oid, 'EXECUTE')
      AND NOT EXISTS (SELECT FROM skipped s WHERE s.nsp = r.nspname AND s.name = r.proname)
    UNION ALL
    SELECT 'Routine cố ý không cấp', r.sig, 'EXECUTE', false, has_function_privilege(o.rid, r.oid, 'EXECUTE'), NULL, false, NULL, s.why
    FROM routine r JOIN skipped s ON s.nsp = r.nspname AND s.name = r.proname CROSS JOIN ok o
    UNION ALL
    -- Bảng của portal_v2, purchase, commerce: ghi theo grants.sql.
    SELECT 'Bảng ' || a.nspname, count(DISTINCT a.q) || ' bảng', 'SELECT, INSERT, UPDATE, DELETE (trừ bảng bị thu bớt)', true,
           bool_and(has_table_privilege(o.rid, a.oid, p.priv)),
           count(*) FILTER (WHERE has_table_privilege(o.rid, a.oid, p.priv)) || '/' || count(*), false, NULL, NULL
    FROM apptab a CROSS JOIN ok o CROSS JOIN (VALUES ('SELECT'), ('INSERT'), ('UPDATE'), ('DELETE')) p(priv)
    WHERE NOT EXISTS (SELECT FROM restricted r WHERE r.tbl = a.q AND r.priv = p.priv)
    GROUP BY a.nspname
    UNION ALL
    SELECT 'Bảng ' || a.nspname, a.q, p.priv, true, false, NULL, false, NULL, 'Ứng dụng cần quyền này nhưng chưa được cấp. Chạy lại grants.sql.'
    FROM apptab a CROSS JOIN ok o CROSS JOIN (VALUES ('SELECT'), ('INSERT'), ('UPDATE'), ('DELETE')) p(priv)
    WHERE NOT EXISTS (SELECT FROM restricted r WHERE r.tbl = a.q AND r.priv = p.priv)
      AND NOT has_table_privilege(o.rid, a.oid, p.priv)
    UNION ALL
    SELECT 'Bảng ' || a.nspname || ' (cấm)', a.q, r.priv, false, has_table_privilege(o.rid, a.oid, r.priv), NULL, false, NULL, r.why
    FROM restricted r JOIN apptab a ON a.q = r.tbl CROSS JOIN ok o
    UNION ALL
    SELECT 'Bảng ' || a.nspname || ' (cấm)', a.nspname || ': ' || count(DISTINCT a.q) || ' bảng', 'TRUNCATE, REFERENCES, TRIGGER', false,
           bool_or(has_table_privilege(o.rid, a.oid, 'TRUNCATE') OR has_table_privilege(o.rid, a.oid, 'REFERENCES')
                   OR has_table_privilege(o.rid, a.oid, 'TRIGGER')), NULL, false, NULL, NULL
    FROM apptab a CROSS JOIN ok o GROUP BY a.nspname
    UNION ALL
    -- Bảng public: đọc mọi bảng, ghi đúng danh sách.
    SELECT 'Bảng public', count(*) || ' bảng', 'SELECT', true, bool_and(has_table_privilege(o.rid, t.oid, 'SELECT')),
           count(*) FILTER (WHERE has_table_privilege(o.rid, t.oid, 'SELECT')) || '/' || count(*), false, NULL, NULL
    FROM pubtab t CROSS JOIN ok o HAVING count(*) > 0
    UNION ALL
    SELECT 'Bảng public', t.q, 'SELECT', true, false, NULL, false, NULL, 'Ứng dụng đọc được mọi bảng public. Chạy lại grants.sql.'
    FROM pubtab t CROSS JOIN ok o WHERE NOT has_table_privilege(o.rid, t.oid, 'SELECT')
    UNION ALL
    SELECT 'Bảng public', t.q, p.priv, CASE p.priv WHEN 'INSERT' THEN w.ins ELSE w.upd END,
           has_table_privilege(o.rid, t.oid, p.priv), NULL, false, NULL,
           CASE WHEN t.relname IN ('tbldmkhachhang', 'tbldmnhacungcap') THEN 'Danh mục cũ chỉ đọc: đã gộp vào tblkhachhang_nhacungcap (SPEC 4.5)'
                WHEN p.priv = 'UPDATE' AND NOT w.upd THEN 'Chỉ thêm, không sửa'
                ELSE 'Bảng sổ và danh mục mà ứng dụng ghi' END
    FROM pubwrite w JOIN pubtab t ON t.relname = w.tbl CROSS JOIN ok o CROSS JOIN (VALUES ('INSERT'), ('UPDATE')) p(priv)
    UNION ALL
    SELECT 'Bảng public (cấm)', count(*) || ' bảng', 'DELETE, TRUNCATE', false,
           bool_or(has_table_privilege(o.rid, t.oid, 'DELETE') OR has_table_privilege(o.rid, t.oid, 'TRUNCATE')), NULL, false, NULL,
           'Sổ và danh mục không bao giờ bị xóa'
    FROM pubtab t CROSS JOIN ok o HAVING count(*) > 0
    UNION ALL
    SELECT 'Bảng public (cấm)', t.q, 'DELETE hoặc TRUNCATE', false, true, NULL, false, NULL, 'Sổ và danh mục không bao giờ bị xóa'
    FROM pubtab t CROSS JOIN ok o
    WHERE has_table_privilege(o.rid, t.oid, 'DELETE') OR has_table_privilege(o.rid, t.oid, 'TRUNCATE')
    UNION ALL
    SELECT 'Cột public.tblchungtu_dtl_hoadon_banra', b.col, 'UPDATE', b.allowed,
           has_column_privilege(o.rid, 'public.tblchungtu_dtl_hoadon_banra', b.col, 'UPDATE'), NULL, false, NULL,
           CASE WHEN b.allowed THEN 'Điền thông tin phát hành sau khi ghi sổ' ELSE 'Cột tiền và khóa: không sửa sau khi ghi sổ' END
    FROM banra b CROSS JOIN ok o
    WHERE EXISTS (SELECT FROM pubtab t WHERE t.relname = 'tblchungtu_dtl_hoadon_banra')
    UNION ALL
    -- Dòng xuất kho: tính giá vốn chỉ sửa đơn giá và thành tiền; mọi cột khác vẫn cấm sửa.
    SELECT 'Cột public.tblchungtu_dtl_xuatvattu', c.attname::text, 'UPDATE', c.attname IN ('don_gia', 'thanh_tien'),
           has_column_privilege(o.rid, t.oid, c.attnum, 'UPDATE'), NULL, false, NULL,
           CASE WHEN c.attname IN ('don_gia', 'thanh_tien') THEN 'Áp dụng giá vốn' ELSE 'Cột chỉ ghi lúc ghi sổ' END
    FROM pubtab t JOIN pg_attribute c ON c.attrelid = t.oid AND c.attnum > 0 AND NOT c.attisdropped CROSS JOIN ok o
    WHERE t.relname = 'tblchungtu_dtl_xuatvattu'
    UNION ALL
    -- Sequence.
    SELECT 'Sequence ' || n.nspname, count(*) || ' sequence', 'USAGE, SELECT', true,
           bool_and(has_sequence_privilege(o.rid, c.oid, 'USAGE') AND has_sequence_privilege(o.rid, c.oid, 'SELECT')),
           count(*) FILTER (WHERE has_sequence_privilege(o.rid, c.oid, 'USAGE') AND has_sequence_privilege(o.rid, c.oid, 'SELECT'))
               || '/' || count(*), false, NULL, NULL
    FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace CROSS JOIN ok o
    WHERE n.nspname IN ('portal_v2', 'purchase', 'commerce') AND c.relkind = 'S'
    GROUP BY n.nspname
    UNION ALL
    SELECT 'Sequence public', format('public.%s', c.relname), 'USAGE', true, has_sequence_privilege(o.rid, c.oid, 'USAGE'), NULL, false, NULL,
           'Cột id của bảng ' || replace(c.relname, '_id_seq1', '') || ' lấy số từ sequence này khi ứng dụng thêm dòng'
    FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace CROSS JOIN ok o
    WHERE n.nspname = 'public' AND c.relname IN ('k_orgs_id_seq1', 'k_users_id_seq1')
    UNION ALL
    -- Bảng danh mục chung đang bật trong k_metadata (INSERT, UPDATE).
    SELECT 'Danh mục k_metadata', 'public.' || m.tbl, p.priv, true, has_table_privilege(o.rid, t.oid, p.priv), NULL, true, NULL,
           'Màn danh mục chung ghi bảng này nhưng role chưa có quyền. Nếu bảng này chỉ để tra cứu thì bỏ qua; nếu không, thêm vào grants.sql.'
    FROM meta m JOIN pubtab t ON t.relname = m.tbl CROSS JOIN ok o CROSS JOIN (VALUES ('INSERT'), ('UPDATE')) p(priv)
    WHERE m.tbl NOT IN ('tblkhachhang_nhacungcap', 'tbldmkhachhang', 'tbldmnhacungcap')
    UNION ALL
    SELECT 'Danh mục k_metadata', 'public.' || m.tbl, 'có trong k_metadata nhưng không có bảng', true, false, NULL, true, NULL,
           'Dòng danh mục trỏ tới bảng không tồn tại trong public.'
    FROM meta m CROSS JOIN ok o WHERE NOT EXISTS (SELECT FROM pubtab t WHERE t.relname = m.tbl)
    UNION ALL
    -- Điều đã biết, không phải lỗi của đợt này.
    SELECT 'Lưu ý đường cũ', 'POST /api/core/upsert-tax-doc (public.sp_core_insert_tax_docs_by_user_output)',
           'DELETE bảng tblchungtu_dtl_*, USAGE sequence seq_tblchungtu_dtl_*', false,
           (SELECT has_table_privilege(o.rid, 'public.tblchungtu_dtl_hachtoan', 'DELETE')
                OR has_sequence_privilege(o.rid, 'public.seq_tblchungtu_dtl_hoadon_id', 'USAGE')), NULL, false, 'LƯU Ý',
           'Đường nhập chứng từ cũ, chỉ chạy khi đơn vị chưa bật nhập chứng từ mới. Cần xóa dòng chứng từ nên sẽ bị từ chối với role ứng dụng; cố ý không cấp DELETE.'
    FROM ok o WHERE to_regclass('public.tblchungtu_dtl_hachtoan') IS NOT NULL AND to_regclass('public.seq_tblchungtu_dtl_hoadon_id') IS NOT NULL
    UNION ALL
    SELECT 'Lưu ý đường cũ', 'portal_v2.metadata_write_v1, thao tác op = delete', 'DELETE bảng danh mục public', false,
           (SELECT bool_or(has_table_privilege(o.rid, t.oid, 'DELETE')) FROM pubtab t), NULL, false, 'LƯU Ý',
           'Màn danh mục chung xóa dòng sẽ bị từ chối với role ứng dụng; cố ý không cấp DELETE.'
    FROM ok o
), result AS (
    SELECT loai, obj, quyen, CASE WHEN mong THEN 'có' ELSE 'không' END AS mong,
           (CASE WHEN thuc THEN 'có' ELSE 'không' END || coalesce(' (' || extra || ')', '')) AS thuc,
           coalesce(forced, CASE WHEN mong IS NOT DISTINCT FROM thuc THEN 'ĐẠT' WHEN info THEN 'LƯU Ý' ELSE 'LỖI' END) AS ket, note
    FROM probe
), tally AS (
    SELECT count(*) FILTER (WHERE ket = 'LỖI') AS bad, count(*) FILTER (WHERE ket = 'LƯU Ý') AS notes,
           count(*) FILTER (WHERE ket = 'ĐẠT') AS good FROM result
)
SELECT loai AS "loại", obj AS "đối tượng", quyen AS "quyền", mong AS "mong đợi", thuc AS "thực tế", ket AS "kết quả", note AS "ghi chú"
FROM (
    SELECT 1 AS rk, * FROM result WHERE ket = 'LỖI'
    UNION ALL SELECT 2, * FROM result WHERE ket = 'LƯU Ý'
    UNION ALL SELECT 3, * FROM result WHERE ket = 'ĐẠT'
    UNION ALL
    SELECT 4, 'TỔNG KẾT', (SELECT app_role FROM cfg), 'kiểm quyền role ứng dụng', 'không có dòng LỖI', bad || ' LỖI, ' || notes || ' LƯU Ý, ' || good || ' ĐẠT',
           CASE WHEN bad = 0 AND EXISTS (SELECT FROM ok) THEN 'ĐẠT' ELSE 'LỖI' END,
           CASE WHEN bad = 0 AND EXISTS (SELECT FROM ok) THEN 'Quyền đúng như grants.sql. Các dòng LƯU Ý là điều đã biết.'
                ELSE 'Còn LỖI: sửa rồi chạy lại. Chưa được lên production.' END
    FROM tally
) z
ORDER BY rk, loai, obj, quyen;
ROLLBACK;
