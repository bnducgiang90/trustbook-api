# BE-00–04 · Đối chiếu tương thích

**12/12/2026 · Codex · Đang triển khai, chưa nghiệm thu toàn hệ thống.** [Tiến độ chung](v2-spec-ke-hoach-chung-tu-va-hoa-don.md#tiến-độ-và-bàn-giao) · [Kiểm kê gốc](be-routes.md). Nhánh feature/trustbook-commerce, BE 63ff61a95f2189a2bce24e2bad76c8ae7ff41b23, FE a63d80b9a3d34d8b14fe0319de3e14b9eb326700. Bản gốc lưu ở %LOCALAPPDATA%/tb-63ff61a/base.zip và base.jar. README sửa sẵn, AGENTS, CLAUDE, spec, workflow và harness chưa commit. FE có AGENTS và CLAUDE chưa theo dõi. Không có thay đổi Java sẵn ở BE.

[Bằng chứng gần nhất](#be-04b) · [Đường gọi và procedure](be-call-paths.md) · [Phản hồi HTTP đã quan sát](be-http-evidence.md)

## Môi trường và cách chạy lại

Dùng JDK 17.0.12, Maven và hai cụm PostgreSQL 18 riêng chỉ nghe trên 127.0.0.1. A ở 56431/trustbook_test. B1 ở 56432/tb_b1, bản sao tạo từ B trước các bài ghi. B2 và B3 cùng 56432/trustbook_test. Thư mục dữ liệu riêng theo cổng bên dưới thư mục lưu bản gốc. Kiểm tra inet_server_addr(), inet_server_port(), current_database(), current_setting('data_directory') trước mỗi đợt, kiểm tra pg_stat_activity có tb_app khi chạy JAR. Không dùng thiết lập DB hay mail trong application-local.properties. Tắt TRUSTBOOK_SERVICE_MAIL, ép SMTP và Brevo về loopback cổng 1. Không gọi dịch vụ thanh toán.

1. Khởi tạo cụm trống bằng initdb với SCRAM, mật khẩu ngẫu nhiên riêng. Tạo database trustbook_test, extension uuid-ossp và pgcrypto. Chỉ lấy schema bằng pg_restore --schema-only -O -x từ acc_qn_20261125.dmp. Không nhập nội dung bảng. Tạo role tb_app đăng nhập riêng, không cấp quyền quản trị. Tài khoản dựng schema chạy Maven vì các test cần DDL. JAR dùng tb_app.
2. Thứ tự cũ theo deploy/render/apply-migrations.py tại 63ff61a là portal-v2, commerce, purchase-workflow (chỉ lần đầu), purchase-ledger, uat-workflow, commerce-v2, commerce-v3, product-v1, catalog-template-tt99, product-v2, product-v3, product-v4, product-v5, grants. Khi tạo mới theo code hiện tại thêm **purchase-api-v1 → portal-read-v1 → portal-work-v1 → portal-actions-v1 → portal-access-v1 → portal-invoice-v1 → portal-units-v1 → portal-user-v1 → portal-period-v1 → portal-notices-v1 → portal-onboarding-v1 → portal-review-v1 → portal-catalog-access-v1 → portal-membership-v1 → portal-account-v1 → portal-opening-v1 → portal-catalog-v1** trước grants. Từ DB cũ đã có product-v5 chỉ chạy 17 file mới rồi grants.sql với biến psql app_role. Mọi file nằm trong src/main/resources/db. Không rollback schema khi đổi JAR.
3. Chạy psql -X -v ON_ERROR_STOP=1 -f src/test/compatibility.sql trên bản trống trước khi nhân bản. Cấp PURCHASE_TEST_PASSWORD ngẫu nhiên qua môi trường. Fixture dùng purchase-demo.sql, compatibility-catalog.sql, hai MST, năm 2025 khóa và 2026 mở, hai người dùng. Dump không có procedure nghiệp vụ cũ. sp_users_get_by_username và sp_cate_search trong fixture chỉ phục vụ đăng nhập, năm và đọc tài khoản. Không dùng để kết luận tương thích thủ tục thật hay triển khai ngoài DB thử.
4. Đặt KLKT_V2_DB_URL, KLKT_V2_DB_USER, KLKT_V2_DB_PASSWORD, KLKT_V2_JWT_SECRET và TB_TEST_JDBC_URL, TB_TEST_DB_USER, TB_TEST_DB_PASSWORD cho đúng cụm. Dùng mvn package -Dreview.month=2026-11 -Dreview.mst=9900000001. Không dùng chung thư mục target giữa hai lần build đang chạy. Chạy JAR từ thư mục riêng với SERVER_ADDRESS=127.0.0.1, SERVER_PORT=8081. Build bản git archive của FE bằng Vue CLI production ở thư mục ngoài repo. Phục vụ dist trên 127.0.0.1:19528 và proxy /api đến 127.0.0.1:8081. Đặt E2E_BASE_URL, KLKT_V2_WEB_ORIGIN cùng origin này, NODE_PATH trỏ đến node_modules có playwright-core. E2E_USERNAME=nguoilap, E2E_PASSWORD lấy từ mật khẩu thử, E2E_MST=9900000001, E2E_OTHER_MST=9900000002. Đặt PGHOST/PGPORT/PGDATABASE/PGUSER/PGPASSWORD của psql trùng DB đích.
5. Trên mỗi bản riêng cùng điểm xuất phát chạy node src/test/purchase-workflow.mjs, node tests/e2e/account-lookup.cjs từ bản FE, node src/test/purchase-browser.cjs, node src/test/purchase-browser.cjs --trace. Đọc src/test/purchase-reconcile.sql bằng psql độc lập. Chạy node src/test/purchase-contract.mjs để lưu nháp. Các ca giả định số đầu tiên là 1, không chạy lại bài tạo phiếu trên cùng dữ liệu để so A/B. B3 dừng JAR mới, giữ nguyên DB, khởi động base.jar rồi chạy node src/test/purchase-contract.mjs --resume, Chrome tài khoản, --trace và mua tiếp. Chạy node src/test/portal-contract.mjs trước và sau chuyển báo cáo trên cùng dữ liệu B3. Dùng node src/test/workspace-contract.mjs cho bảy loại bản làm việc.

## Hợp đồng đã truy vết

Các procedure nhận IN p_params text chứa object JSON, INOUT p_result refcursor cuối. Repository truyền một bind, Service sở hữu transaction và rollback SQLException. Tất cả chạy quyền người gọi. Chỉ lấy định danh từ phiên, không nhập scope từ body. Các đường dẫn dưới đây có tiền tố /api. Giữ X-TrustBook-Session=1 và cookie HttpOnly. FE gửi X-Portal-Unit và X-Portal-Year cho portal/dm theo utils/request.js, ngoại trừ hai API khám phá đơn vị. Mua hàng dùng MST và tháng trên path, procedure kiểm tra phân công.

| Mã và bên gọi | Controller → Service → Repository | Procedure và kết quả | Lỗi và dữ liệu |
|---|---|---|---|
| C001 views/purchases/index.vue | PurchaseController → PurchaseService → PurchaseRepository, assignments | purchase.assignments_v1 nhận uid, trả mảng mst, name, reviewer, month, is_open | Thiếu uid 400. Đọc member, unit, period, quyền đơn vị. |
| C002 cùng màn | cùng ba lớp, workspace | purchase.workspace_v1 thêm mst và month ngày đầu tháng, trả data gồm docs, partners, items, entries, stock, payments | Sai phân công 403. Dùng purchase.workspace và payment. |
| C003 ReceiptForm.vue | cùng ba lớp, change | purchase.change_v1 thêm username, id UUID, action, version nguyên không âm, draft khi SAVE, reason khi RETURN. Trả version, HTTP trả id và version. | 400 nhập sai, 403 sai người, 404 thiếu phiếu, 409 khóa kỳ, trùng hoặc xung đột. Gọi change_receipt, ghi receipt/history, HDR, bút toán, VAT, kho và sổ. |
| C004 index.vue | cùng ba lớp, pay | purchase.pay_v1 gồm uid, mst, month, id phiếu, paymentId, date ISO, amount nguyên dương, bank. Trả mảng header. | 403 sai vai trò, 409 vượt công nợ hoặc dùng lại mã khác nội dung. Gọi pay, ghi payment, phiếu chi và sổ. |
| C163 Units.vue | PortalController → PortalReadService → PortalReadRepository, workload | portal_v2.workload_v1 nhận mst gốc, uid, first, last ISO, trả mảng thống kê đơn vị | 403 thiếu scope. Đọc quyền, năm, nháp, hóa đơn và chênh lệch. |
| C197 PortalTable.vue | cùng ba lớp, read | portal_v2.read_view_v1 nhận mst, view thuộc 30 mã, from, to ISO, ref và search có thể rỗng, size 1–500, offset từ page. Trả tổng và từng dòng. | 400 khoảng sai, 403 thiếu MST, 404 view lạ. Giữ tổng khi trang trống, thứ tự và chuỗi tiền. |
| C194–196 views/portal/work.js | WorkspaceController → WorkspaceService → WorkspaceRepository | portal_v2.work_list_v1, work_remove_v1, work_save_v1 theo mst, owner, category, id UUID và version khi ghi. | Đọc theo ngày giảm dần. PUT yêu cầu title, date, details object, version 0 tạo mới. Trả payload kiểu chuỗi JSON. DELETE thành công body rỗng. 400 sai dữ liệu, 403 thiếu scope, 404 sai loại, 409 sai phiên bản. |

Ví dụ POST /api/purchases/9900000001/2026-11/da1afefd-dcaa-474d-850d-bbfa1889f040. Các mã và số hóa đơn giữ số 0 đầu. Thiếu qty, price, vat hoặc null không được thay bằng 0. note và reason ngoài RETURN có thể null.

~~~json
{"action":"SAVE","version":0,"draft":{"date":"2026-11-20","invoiceDate":"2026-11-19","supplier":"NCC01","series":"TEST","invoice":"00001","lines":[{"sku":"VT01","warehouse":"K01","group":"VL","account":"152","qty":"1.125","price":"102.25","vat":"8"}]}}
~~~

~~~json
{"id":"da1afefd-dcaa-474d-850d-bbfa1889f040","version":1}
~~~

Ví dụ lỗi HTTP 400 do lines rỗng.

~~~json
{"message":"Chứng từ cần từ 1 đến 100 dòng."}
~~~

Chưa có API nghiệp vụ mới cho FE. Xem các request hợp lệ, lỗi và kiểm tra kiểu trong src/test/*-contract.mjs. Ngoài các dòng trên, bảng kiểm kê chỉ xác định tuyến, handler và các bên gọi tiềm năng. Chưa xác nhận hết quyền, tác động ngoài, đường dẫn ghép động, import/export, interceptor, báo cáo cũ, job và webhook.

## Kết quả đã đo

- PostgreSQL 18 trả false từ execute nhưng OUT có dòng. JsonCursorTests tái hiện lỗi cũ, sau sửa 2/2 đạt với 0, 1, 3 dòng, null, ngày, numeric chính xác, jsonb lồng và lỗi P0001. PurchaseRollbackTests thay Repository bằng điểm tiêm lỗi có ghi thật, kiểm tra Service rollback cả SQLException và JSON không có version.
- Lần Maven đầu 86 đạt, 4 lỗi, 0 bỏ qua vì fixture PortalAccessTests thiếu email bắt buộc. Sửa danh sách cột và email giả, giữ nguyên kiểm tra. BE gốc 90/90. Sau chuyển purchase 92/92. Sau chuyển đọc portal và bản làm việc 93/93, 0 lỗi, 0 bỏ qua. PeriodReviewTests kỳ 11/2026 trên B sau B3 có 6 chứng từ, 0 thiếu sổ, 0 mất cân đối, 0 lệch chứng từ–TK. Dữ liệu giả thiếu một số dư đầu, còn 10 trường null trong trial và 4 trong inventory.
- A, B1, B2 mua hàng đều đạt purchase-workflow, account-lookup, Chrome tạo nháp → mở lại → gửi → trả → gửi lại → duyệt → ghi → thanh toán, và Chrome bảng cân đối → 152 → PN2 → PN-3 trong tháng 11. SHA-256 của 11 phản hồi sau chuẩn hóa bằng purchase-contract.mjs đều là 70b07ecd8063f867402ff929b8d88327e122ba32852c57f77e6d67ae2f02505b. Sắp key object, giữ thứ tự mảng, thay UUID bằng mã phiếu qua liên kết, thay giờ hợp lệ và số hóa đơn phát sinh ngẫu nhiên. Kiểm tra riêng cookie HttpOnly và no-store.
- B3 trên 56432/trustbook_test giữ nguyên PN1, PN2, PC3. BE cũ đọc nháp PN-4 của B2, gửi, duyệt và ghi thành PN4. Chrome theo lại PN-3 rồi tạo PN-5 và PC6. Cả hai lần ghi mới không trùng header. Luồng cũ cấp số ngay khi lưu, retry SAVE làm nhảy PN-2, stt_gs trống. Giữ hiện trạng cho đợt chuyển đổi.
- BE-02a, portal-contract.mjs trên cùng DB B sau B3, bản cũ trước và sau migration và bản mới khớp 70 yêu cầu, SHA-256 ad185b187f148934f71b77ffe9e8cbe2ce75454721e0022d4572d8e2a6bc2f46. Kiểm tra trang 2, 30 view, tìm kiếm, ref, sai phạm vi và lỗi 400/403/404. Digest lỗi portal chỉ kiểm tra status và content-type. BE-02b, workspace-contract.mjs khớp 64 yêu cầu, SHA-256 7d4d73f1b5629c786e10d3119ed80fed15aaf4c5d942a92eb9d0d5fc50f510e0. Bỏ timestamp và thay UUID sinh ngẫu nhiên. Không gửi thư.
- Đã chạy chuỗi đến portal-work-v1 trên tb_fresh (56432) từ schema cũ trống. Sau đó nâng cấp tiếp từng mốc qua portal-invoice-v1. Sáu migration có 27 procedure. Đã chạy lại purchase-api-v1 trên B. Chưa chứng minh tương thích toàn hệ thống với bộ procedure gốc bị thiếu.

| Đối soát độc lập A/B1/B2 | Tiền hàng | VAT 1331 | Có 331 | Đã trả | Còn nợ | Nhập kho | Nợ = Có |
|---|---:|---:|---:|---:|---:|---:|---:|
| PN-1, HDR PN1, version 6 | 520.000 | 48.800 | 568.800 | 0 | 568.800 | 5 | 568.800 |
| PN-3, HDR PN2, version 6 | 925.926 | 74.074 | 1.000.000 | 1.000.000 | 0 | 1 | 1.000.000 |

PC3 hạch toán Nợ 331 / Có 112, 1.000.000, chênh lệch 0. Hai phiếu có cùng chuỗi SAVE, SUBMIT, RETURN, SUBMIT, APPROVE, POST. Hai yêu cầu POST song song chỉ sinh một lần ghi sổ. Trả lại mã thanh toán cũ cho lần gửi lại giống hệt, từ chối khác tiền.

## BE-02c/d · Bổ sung hợp đồng và kiểm thử

Mỗi procedure dưới đây nằm trong portal_v2, nhận cùng chữ ký text và INOUT refcursor. Các giá trị UID, MST và MST gốc lấy từ phiên. Đường đọc trả mảng rỗng khi không có dòng. Dữ liệu ngoài phạm vi không được dùng làm đầu vào truy vấn tiếp.

| Mã | Đường gọi và procedure | Tham số, kết quả, lỗi |
|---|---|---|
| C154, C156, C160 | Units.vue → PortalActionController → PortalActionService → PortalActionRepository → people_v1, periods_v1, units_v1 | uid, mst, home cho khám phá, year 1900–2200 khi tra kỳ. Danh sách người dùng, kỳ và đơn vị giữ kiểu boolean, null và years dạng chuỗi. 400 năm sai, 403 thiếu quyền. |
| C167 | PortalTable.vue → cùng các lớp → invoice_draft_v1 | seller, series, form, number là chuỗi bắt buộc. Dùng UUID ổn định từ MST, uid và bốn trường, trả id. 400 thiếu dữ liệu, 404 không có hóa đơn. Thử lại không nhân đôi nháp. |
| C184–187 | Share.vue → cùng các lớp → share_create_v1, share_list_v1, share_revoke_v1, share_read_v1 | reportId UUID, validUntil từ hôm nay đến 90 ngày, recipientEmail tùy chọn. Sao chép snapshot, trả id, title, valid_until. Đọc payload chuỗi. 400 ngày sai, 404 sai báo cáo, người nhận hoặc đã thu hồi. DELETE không trả body. |
| Chọn phạm vi | security.PortalUnitInterceptor, SubscriptionAccess → BookAccessService → BookAccessRepository → access_unit_v1, access_year_v1, access_purchase_v1, access_book_v1 | MST, uid, year hoặc exportDays theo tác vụ. Trả role, năm, denied hoặc expired, archived, read_only. Giữ 403 unit_access_revoked và 400 sai năm. Không thay tập đường dẫn interceptor. |
| C164–166 | Connections.vue → InvoiceConnections → InvoiceReceiptService → InvoiceReceiptRepository → connection_create_v1, connection_revoke_v1, connection_list_v1 | title bắt buộc, days 1–365. Tạo và thu hồi cần manager, chỉ lưu digest, trả khóa một lần. 400 sai giới hạn, 403 thiếu quyền. |
| C150, C168 | API tích hợp và InvoiceImport.vue → cùng các lớp → connection_lock_v1, access_book_v1, invoice_receive_v1, connection_count_v1 | Nhập tay chỉ gọi invoice_receive_v1. seller hoặc buyer khớp MST, seller, form, series, number, date, gross và currency bắt buộc. net và tax có thể null, lines thiếu thành mảng rỗng. Trả created boolean. 401 khóa sai, 403 quyền ghi, 400 thiếu trường, 409 trùng khóa khác nội dung. |

Trên tb_fresh, node src/test/portal-actions.mjs kiểm tra 23 phản hồi. Lần nhập lại trên hai bản cùng trạng thái không có manager cho digest 9b4766727b931dc3efc1cf27df8a149eb836c6eddc624983921a7dbc3c76edcb. Ngày validUntil sinh theo ngày chạy. Thêm phân quyền manager cho pilot-2 tại MST 9900000001 riêng trên tb_fresh trước khi chạy node src/test/invoice-contract.mjs. Khi có manager, has_manager thay đổi đúng như dự kiến.

## BE-00c và BE-02e–g · 12/12/2026 · Codex · Kiểm thử từng phần

Đợt sau dùng qn_acc tại 127.0.0.1 cổng 5433, xác nhận PostgreSQL 18 và transaction_read_only=on. Chỉ đọc DDL bằng pg_dump --schema-only --no-owner --no-privileges toàn bộ schema vì trigger public phụ thuộc portal_v2. Không nạp bản ghi nguồn. Trong cụm B khôi phục vào tb_template, xác nhận 0 người dùng và 16 procedure, tạo pgcrypto, chạy catalog-template-tt99.sql, compatibility.sql và grants.sql tại 63ff61a. Lượt tb_real_* dùng procedure thật cho tài khoản và đăng nhập, riêng truy vấn năm bị purchase-demo.sql bọc lại. Đã sửa fixture và kiểm tra định nghĩa trong lượt tb_round_* bên dưới. Chép template chứa dữ liệu giả sang tb_real_a ở A và nhân bản thành tb_real_b1, tb_real_b2 trên B. Chạy 9 migration mới rồi grants trên hai bản B, 51 procedure ứng dụng và một wrapper thử.

Trên mỗi DB chạy purchase-workflow, Chrome account-lookup, purchase-browser, --trace và purchase-contract. Sau đó cấp manager có may_create_unit cho pilot-2, accountant cho pilot-1 ở 9900000001 rồi mới chạy period-contract. Trước khi cấp manager, ca này thất bại ở điều kiện tiên quyết. B1/B2 chạy tiếp portal-contract, portal-actions, workspace-contract, invoice-contract, unit-contract với TEST_NEW_MST=9900007001, user-contract. Chạy các bài tạo dữ liệu trên bản mới cho mỗi lượt. Dùng nguoiduyet cho Chrome tra tài khoản sau khi phân quyền vì màn quản trị bị ẩn với nguoilap trên cả hai JAR.

| Route | Controller → Service → Repository → procedure trong portal_v2 | Bằng chứng |
|---|---|---|
| C153, C155, C157, C161 | UnitController → UnitService → UnitRepository → unit_role_v1, unit_profile_v1, unit_create_v1 | 15 phản hồi khớp. Thử lỗi seed và audit bằng unit-rollback.sql trên tb_fresh. |
| C015, C162 | PortalUserAdmin → PortalUserService → UnitRepository → user_create_v1 | 7 phản hồi và 2 đăng nhập. Register yêu cầu org_id và org_u_id theo api-schemas.json, thiếu trả 400, thành công trả chuỗi 201. MST lấy từ phiên. |
| C181–183, C193 | BookPeriods → PeriodService → PeriodRepository → period_months_v1, period_log_v1, period_change_v1, voucher_history_v1 | 15 phản hồi. Hai lượt khóa đồng thời chỉ thêm một log. Mở lại cần lý do. Kiểm tra phiên bản hiện tại và 404. |

A/B1/B2 cùng digest 70b07ecd8063f867402ff929b8d88327e122ba32852c57f77e6d67ae2f02505b cho purchase. B1/B2 khớp 23 phản hồi actions, 64 workspace và 15 unit. Cả hai đạt 13 ca hóa đơn. Dữ liệu phát sinh trên các bản độc lập làm digest lịch sử và portal khác nhau. Đổi JAR trên cùng tb_real_b2 trước khi ghi tiếp cho kết quả khớp cả 15 ca kỳ (06970b003f81ed515ef6ebc396f46cafc5c2d098d0d60d58fd864572f687b1fe) và 70 ca portal (999ea39bd5078be9e698c5d046321d00f1ef53d8caf7985489cde0b94b82ad54). B3 chạy purchase-contract --resume, Chrome tra tài khoản và truy từ báo cáo qua 152, PN2 đến PN-3 thành công. Chưa kiểm chứng mọi nhánh của 16 procedure gốc. Chưa thêm API nghiệp vụ mới.

## BE-02h/i · 12/12/2026 · Codex · Kiểm thử từng phần

| Route | Controller → Service → Repository → procedure trong portal_v2 | Bằng chứng |
|---|---|---|
| C169–171 | CustomerNotices → NoticeService → NoticeRepository → notice_list_v1, notice_read_v1, notice_mute_v1 | notices-contract.mjs kiểm tra 9 phản hồi, nhãn, phạm vi, thời gian, đọc, tắt và mở nhóm. Digest cuối 3d054b1c33e9f3d7f0c6a6605ae946708f9d2bdd5d5d8a47b39708eb6603ed90. |
| C172–174 | PortalOnboarding → OnboardingService → OnboardingRepository → onboarding_state_v1, onboarding_mark_v1, onboarding_seed_v1 | onboarding-contract.mjs kiểm tra 16 phản hồi, quyền, lặp thao tác, 409 khi đã có danh mục, digest cuối e4e941b0fe57c885addfd8e9f4ae62c921096635e94790327fc3118080f978c0. onboarding-seed.sql thử nạp trên đơn vị trống bằng tb_app trong rollback. |

Trước BE-02j dùng TEST_REVIEW_ID=da1afefd-dcaa-474d-850d-bbfa1889f041 và node src/test/review-contract.mjs trên tb_real_b2. 23 yêu cầu đạt, gồm gửi lại, trả, duyệt, ghi, retry. Mỗi lần chạy mới thay chữ số cuối bằng 2–9 chưa dùng.

## BE-02j/k · 12/12/2026 · Codex · Đang kiểm thử

| Route | Đường gọi | Bằng chứng và giới hạn |
|---|---|---|
| C188–192 | VoucherReview → VoucherService → VoucherRepository → portal_v2.review_queue_v1, review_submit_v1, review_assign_v1, review_period_v1, review_decide_v1 | 23 ca đạt trước và sau, gồm tác giả tự duyệt, phiên bản cũ, retry POST và kiểm tra lịch sử. Còn ký cấp hai, ngoại tệ và lỗi ghi từng loại chứng từ. |
| C132, C133 | CoreController → CoreService → CoreRepository → public.sp_core_get_list_data_by_user, sp_core_insert_tax_docs_by_user_output. Nhánh duyệt đi qua VoucherService → VoucherRepository → review_enabled_v1 và review_submit_v1 | core-contract.mjs đạt 5 ca của C133 cho đơn vị có duyệt. Bản trước dùng UUID đuôi 042, bản mới 044. Chưa chứng minh đường ghi trực tiếp của sổ cũ. |
| Quyền danh mục | CateController, CatalogTransfer → CatalogGuard → CatalogAccessRepository → portal_v2.chart_access_v1, asset_taken_v1 | tb_app đọc đúng false/true cho pilot-1/2. catalog-contract.mjs bản trước đạt 10 ca. Còn chuyển hai bên gọi và các thao tác nhập, xuất, copy. |

Sau nâng cấp tới portal-catalog-access-v1, tb_real_b2 có 65 procedure ứng dụng và một wrapper thử. Chưa chạy lại đủ A/B1/B2/B3 với tất cả 13 migration. Chưa dùng kết quả từng luồng để kết luận toàn hệ thống.

## BE-00d · 12/12/2026 · Codex · Ma trận mốc 13 migration

Phát hiện purchase-demo.sql vẫn bọc truy vấn năm bằng archived_cate_search dù compatibility.sql đã bỏ stub. Đã tách nhánh này. Trên các DB tb_round_* đã gỡ đúng wrapper thử và khôi phục tên procedure gốc trước khi chạy. Trên qn_acc kết nối chỉ đọc và trên cả ba bản thử, 16 định nghĩa public sắp xếp theo tên có cùng MD5 e4ceceb783c0557b51e643ec2637b195. MD5 chỉ để đối chiếu DDL. B1 và B2 có 49 procedure mới, tổng 65. Giữ round13.jar, base.jar và round-A.txt, round-B1.txt, round-B2.txt, round-B3.txt trong thư mục lab. JAR round13 đạt 95/95, 0 lỗi, 0 bỏ qua. Không ghi dữ liệu vào nguồn.

Dùng bản sao mới của tb_template cho từng pha độc lập. A trên 56431/tb_round_a, B1 và B2 trên 56432/tb_round_b1 và tb_round_b2. Chỉ áp dụng đến portal-catalog-access-v1 và grants cùng mốc trên B. Chạy src/test/compatibility-round.ps1 -Phase A, B1, B2 hoặc B3 sau khi xác nhận JAR được khởi động bằng tb_app và PID đã lưu. Dùng base.jar cho A/B1/B3, round13.jar cho B2. B3 dùng nguyên DB sau B2. Đối soát sau từng pha bằng psql -X -v ON_ERROR_STOP=1 -f src/test/round-reconcile.sql. Bản B đã được nâng cấp thêm sau mốc này, không chạy lại bài ghi trên dữ liệu đã dùng.

| Pha | Kết quả quan sát | Đối soát độc lập |
|---|---|---|
| A, B1, B2 | Chrome tra 5 tài khoản, 1 chi tiết, đi qua nháp, gửi trả, duyệt, ghi sổ, thanh toán và truy báo cáo về PN-3. 11 ca purchase cùng SHA 70b07ecd8063f867402ff929b8d88327e122ba32852c57f77e6d67ae2f02505b. | Mỗi bản có 4 mã riêng, 4 header. PN-1 tồn 520000, thuế 48800, phải trả 568800. PN-3 giá 925926, thuế 74074, đã trả 1000000 qua PC3. TBV4 giá trị 123456. |
| B3 | Khớp B2 trên cùng dữ liệu cho 15 ca kỳ (8311615ccffe5fa3056dd0c4c88fae724547ef5fb8a1710fdd924f6806468fa8) và 70 ca portal (9b8aea847cad135cc8762879c8e5263b56944df5cb86b677353871d3fd25b352). Ghi tiếp PN-4, tạo PN-5 và PC7 trên Chrome. | 7 mã riêng, đủ tham chiếu, không lệch sổ và thanh toán, lịch sử POST không lặp. |

Trên cả A/B1/B2 đạt các assertion của actions 23, workspace 64, hóa đơn 13, đơn vị 15, tạo user 7 và hai lần đăng nhập, thông báo 9, onboarding 16, danh mục 10, duyệt 23 và nhập cũ 5. Một số digest trên DB độc lập khác nhau, gồm thời điểm, khóa phát sinh và thứ tự thuộc tính. Chưa cô lập hết nguyên nhân từng trường. Không coi các assertion là bằng chứng đồng nhất từng byte. B3 chỉ lặp phần ghi và đọc nêu trên. Chưa đạt BE-04.

## BE-02l/m · 12/12/2026 · Codex · Kiểm thử từng phần

- C151, C152, C158, C159 đi qua UnitAccessChanges → MembershipService → MembershipRepository → membership_scope_v1, membership_history_v1, membership_issue_v1, membership_attempt_v1, membership_transfer_v1, membership_leave_v1. access-contract.mjs đạt 18 ca trên B3 cũ và bản mới dùng bản sao B1. Không gửi thư. Bài thử chỉ đọc mã từ hàng đợi giả và chuyển trả quyền. Đã thử từ chối quản trị cuối trong rollback. Việc tiêu thụ mã đúng và đổi quyền nay cùng transaction, cần thử lỗi giữa hai bước.
- C005–011 đi qua AccountProfile → AccountService, SessionGuard → SessionService → AccountRepository. portal-account-v1.sql thêm account_profile_v1, account_update_v1, account_avatar_v1, account_picture_v1, account_attempt_v1, account_change_v1, account_end_v1 và account_revoked_v1. Dùng public.sp_users_get_by_username để lấy thông tin phiên. Trước và sau đều đạt profile-contract.mjs 9 phản hồi và avatar-contract.mjs ảnh PNG 256x256, cache private, xóa và 404. Kiểm tra phê duyệt tự động chặn tạo bài thử đổi mật khẩu, chưa có bằng chứng E2E C008. Hai migration sau mốc 13 đã chạy trên hai bản B, trustbook_test cổng 56432 và tb_fresh.

## BE-02n/o · 12/12/2026 · Codex · Kiểm thử từng phần

- OpeningBalances → OpeningService → OpeningRepository → opening_state_v1, opening_rows_v1, opening_counts_v1, opening_save_v1, opening_rollup_v1, opening_change_v1. opening-contract.mjs khớp 30 phản hồi SHA 587b658a0ef6cc3452822315b4a4d042c16a73dc639c4c78a9003b3c53147b42, gồm nhập thử, số âm, trùng, tài khoản cha, 422 và lỗi khóa khi chưa cân. Thử khóa SQL trong rollback. Còn kiểm tra ghi đầy đủ từng tab và HTTP khóa thành công.
- CatalogTransfer → TransferService → TransferRepository → catalog_export_v1, catalog_existing_v1, catalog_references_v1, catalog_write_v1, catalog_sources_v1, catalog_copy_v1, catalog_template_v1, catalog_missing_v1, catalog_add_v1. catalog-columns.json mô tả 7 loại. catalog-import.mjs đạt 38 ca trước và sau, dùng TEST_CATALOG_CODE=LAB001 và LAB002. Đã thử sao chép 3 nhóm dưới quyền tb_app trong rollback. Chưa nghiệm thu nhập file thật mọi loại.
- Không ghi đè JAR đang chạy. Một lần thử gặp NoClassDefFoundError khi ghi lại new.jar, đã chạy lại bằng round16.jar và round17.jar. Cả hai bản lưu ngoài repo. Trước khi thêm bài HTTP xác thực, kiểm tra phê duyệt tự động từ chối lệnh tạo bài thử. Dùng các ca có sẵn và kiểm thử mô phỏng.

## BE-03a/b · 12/12/2026 · Codex · Kiểm thử từng phần

18. portal-auth-v1.sql — AuthController → AuthService, LoginService, LoginGuard, SessionService → AuthRepository → auth_identifier_v1, auth_latest_v1, auth_failures_v1, auth_failed_v1, auth_succeeded_v1. Dùng lại sp_users_get_by_username, sp_cate_search và access_unit_v1.
19. portal-lookup-v1.sql — AccountLookupController → CateService → CateRepository → lookup_accounts_v1, lookup_details_v1. CateController dùng cùng hai tầng và các procedure cũ sp_cate_search, sp_cate_get_list_data, sp_tbldmtaikhoan_chitiet_get_balance, sp_cate_upsert, sp_cate_update_status, sp_tbldmtaikhoan_update_balance, sp_cate_update. Giữ data null khi ghi thành công theo hợp đồng cũ.

round19.jar trên tb_round_b2 có 97 procedure ở public và portal_v2. Maven 95 đạt, 0 lỗi, 0 bỏ qua. Chrome tra 5 tài khoản và 1 chi tiết, trial → 152 → PN2 → PN-3. Mở sổ 30 khớp mốc 17, danh mục 10 SHA ea65eca16eba2a7834c970025d6f65c289974ec913b0619cee1334c07b3aece3, hồ sơ 9, portal 70 SHA 14cc1e0500aa3879bc82e4e0a7d331c9b793635fe009ae6f70fd6ebb0cf898db. Ma trận mốc 13 chưa bao phủ các thay đổi sau đó. Còn kiểm chứng refresh, đổi mật khẩu và các đường ghi danh mục.

20. portal-metadata-v1.sql — KLKTCateController → MetadataService → MetadataRepository → metadata_tables_v1, metadata_read_v1, metadata_write_v1. Giữ hai phản hồi tĩnh user và update2. Chỉ định danh lấy từ metadata hoạt động, giá trị truyền qua USING. Từ chối ghi khi thiếu khóa phân biệt bản ghi ngoài MST để tránh sửa cả sổ. MetadataTests kiểm tra hai MST, dropdown, tìm kiếm, CRUD, HTTP 400/403/404 trong transaction hoàn tác. Cần đối chiếu thêm kiểu thời gian, metadata sai và danh mục thực tế.

21. commerce-mail-v1.sql — /api/commerce/company → CompanyService (cấu hình), MailModels và MailOutbox → MailDataService → MailRepository → commerce.mail_{recipient,order,claim,entry,ready,receipt,books,rejection,unit,invoice,workspace,invite,quote,organization,request,applicant,claimed,enqueue}_v1. RateLimit → RateService → RateRepository → commerce.rate_hit_v1. Chưa chuyển hết adapter cũ. MailDataTests chạy đủ 17 truy vấn với khóa không có dữ liệu, kiểm tra chống trùng và bỏ qua địa chỉ bị trả thư trong rollback. Hai transaction tranh suất cuối cho 200 và 429, chỉ ghi một dòng. Không gửi thư. Kiểm tra phê duyệt tự động từ chối lệnh kết hợp có lưu phản hồi company, chưa có đối chiếu HTTP riêng cho đường này. Round21 lặp lại kết quả Chrome và bốn tập HTTP mốc 19. Chưa kiểm chứng toàn bộ mẫu với dữ liệu có bản ghi.

22. commerce-payment-v1.sql — /api/commerce/workspaces/{wid}/orders/{id} (qr.png, print, claims) và /api/commerce/files/{id} → PaymentService → PaymentRepository → commerce.payment_{scope,order,buyer,receipts,store,claim,download,audit}_v1. Mốc 22 chạy 107 đạt, 0 lỗi, 0 bỏ qua. BuyerPaymentTests kiểm tra in hợp đồng, quyền viewer, từ chối workspace lạ, số tiền vượt giới hạn, báo chuyển khoản và tải lại tệp giả. Chưa kiểm tra đầy đủ cùng FE, staff pass và tranh chấp khóa.

23. commerce-queue-v1.sql — MailQueueJob.urgent/rest → QueueService → QueueRepository → commerce.queue_{next,finish,quota,cleanup}_v1. MailSender chỉ thực hiện transport và dựng kết quả. QueueTests dùng mock, không giao thư, kiểm tra 8 kết quả, quota, cleanup và rollback. Còn kiểm tra lịch chạy thực, hai worker và SMTP giả.

### Ma trận mốc 23 · 12/12/2026 · Codex · Đạt các bài đã chạy, chưa nghiệm thu đầy đủ

Dùng JDK 17. Tạo bản sao cấu trúc và dữ liệu giả từ tb_template. A chạy base.jar trên tb_v23_a (56431, 16 procedure). B1 và B2 áp dụng 23 migration bổ sung theo ORDER rồi grants.sql, mỗi DB có 135 procedure. B1 dùng base.jar trên tb_v23_b1, B2 dùng round23.jar trên tb_v23_b2. B3 chạy lại base.jar trên chính tb_v23_b2. Các DB B dùng 56432. Chạy src/test/compatibility-round.ps1 -Snapshot v23 -Phase A, B1, B2, B3 lần lượt sau khi chuyển đúng JAR và DB, rồi src/test/round-reconcile.sql từng lượt. Tệp v23-{A,B1,B2,B3}.txt lưu trong lab. Không chạy lại bài tạo phiếu trên DB đã chạy.

- A, B1, B2 đều qua thử Chrome bằng FE gốc, 5 tài khoản, 1 chi tiết, PN-3 và truy ngược báo cáo. Contract 11 cùng SHA 70b07ecd8063f867402ff929b8d88327e122ba32852c57f77e6d67ae2f02505b. SQL đối soát 4 header và 4 mã từng DB.
- B2 cuối và B3 đầu khớp portal 70 SHA 10e02645c30a593aeefb6a1298ef381af4df7c7b197d5f7b39fbb0447016a0d2. B3 ghi sổ bản nháp, tra tài khoản, truy PN-3 và tạo PN-5. SQL độc lập xác nhận số dư bút toán, tham chiếu, thanh toán, số lần ghi sổ, 7 header và 7 mã. Các SHA khác nhau giữa DB độc lập cần giải thích trước nghiệm thu. Các thay đổi sau mốc 23 không nằm trong lượt này.

Kiểm tra bổ sung sau B3 trên chính tb_v23_b2 với base.jar và round23.jar. Catalog 10 khác SHA thô. Khi chỉ sắp xếp khóa object, giữ nguyên kiểu và mảng, từng phản hồi và toàn tập cùng SHA 6d08951a038dfecd2b54c4e82fadd64b19d753f239657dd0f9fa0fa3f1727678. Kỳ 15 trước và sau đổi JAR ở ranh giới B2/B3 cùng SHA aaf9f90a76ca1337c7a88e6bf395ce51b28b6cc36cd0e884a9ee9c57b00cd214.

24. commerce-staff-v1.sql — /api/commerce/ops/{me,verify/code,verify,staff,staff/{target},customers} và OpsAccess → StaffService → StaffRepository → commerce.staff_{identity,verified,log,list,people,prior,others,save,remove,actor,customers,orders,units,requests,issue,attempt,clear,enter}_v1. StaffDataTests kiểm tra thêm, lặp, xóa, giới hạn quản trị cuối cùng, nhật ký và hàng đợi, tìm kiếm kèm các nhóm con. 111 đạt, 0 lỗi, 0 bỏ qua. Chưa nghiệm thu xác minh qua thư. Hai chẩn đoán toàn bộ ở filter là chuỗi tiếng Anh và tên wrapper servlet. Tách thông báo vào auth-errors.properties và đặt tên ReplayableBodyWrapper theo chức năng.

25. commerce-book-v1.sql — BookAssignments và HouseholdCash → BookService → BookRepository → commerce.book_{manage,target,assign,period,access,list,dues,lock,remaining,entry,due}_v1. BookExport → ExportService → BookRepository → book_manager_v1, book_export_v1 và BookAccessService. BookTests kiểm tra lặp công nợ/thu, vượt dư, năm chưa mở, tháng khóa, ZIP 26 mục với 501 dòng riêng. Ghi ZIP theo lô 500 trong snapshot repeatable read, dùng ctid nội bộ từng bảng để chuyển trang. Chưa đối chiếu thứ tự toàn bộ ZIP gốc và phân công sổ doanh nghiệp. 115 đạt, 0 lỗi, 0 bỏ qua.

26. commerce-approval-v1.sql — BankAccounts, PlanCopy → ApprovalService → ApprovalRepository → commerce.approval_{active,pending,banks,published,current,proposed,versions,lockbank,lockplan,newbank,newplan,decidebank,decideplan}_v1. Ghi log qua StaffService. ApprovalTests gồm duyệt bằng người khác, cấm tự duyệt, rút đề xuất, dùng dữ liệu giả hoàn tác. Maven 118 đạt, 0 lỗi, 0 bỏ qua. Còn kiểm tra publish và tranh chấp đồng thời.

27. commerce-billing-v1.sql — BillingController → BillingService → BillingRepository → commerce.billing_{member,units,orders,payments,requests,amendments,cases,notices,seen,claims,mails,catalog,spaces,profile,usage,pending,status,terms,quotes,expire,mark,create,cancel}_v1, dùng lại payment_scope_v1. BillingTests kiểm tra tạo workspace, phân quyền, đánh dấu đã đọc, bảng giá và điều khoản. Bổ sung fixture offer trong transaction sau khi phát hiện test trống bảng giá. Maven 120 đạt, 0 lỗi, 0 bỏ qua.

28. commerce-order-v1.sql — BillingController.place/unit → OrderService → OrderRepository → commerce.order_{scope,prior,recovery,offer,pending,insertorder,stamp,finish,parent,books,count,setup}_v1. Dùng BigDecimal tính số đồng. Thử đặt lặp, thay tổng tiền và dữ liệu thanh toán. Maven 121 đạt.
29. commerce-settlement-v1.sql — /api/commerce/settlements, cấp dịch vụ và phân bổ → SettlementService → SettlementRepository → commerce.settlement_{register,held,link,workspace,order,review,apply,clock,activate,notices,pending,books,allocated}_v1. BuyerPaymentTests gồm nhận một phần, lặp, vượt tiền, nhận đủ, hóa đơn, kích hoạt lại, chuyển khoản nhiều mã, phân bổ thủ công, nội dung thay đổi cùng tham chiếu. 124 đạt, 0 lỗi, 0 bỏ qua. Chưa chạy nhiều worker cấp dịch vụ hoặc tích hợp thật.

### Đăng ký và lời mời · 12/12/2026 · Codex

30. `commerce-signup-v1.sql` — CommercePartners và signup/trial → SignupService → SignupRepository → commerce.signup_*_v1. Khóa theo uid trước khi xác định workspace, đơn và yêu cầu mở sổ. Tra cứu trước transaction, lookup có thể null.
31. `commerce-invitation-v1.sql` — CommerceInvites → InvitationService → InvitationRepository → commerce.invitation_*_v1. Khóa workspace, đối chiếu chủ, email, quyền manager theo MST khi mời member và hạn mức ghế. Hàng đợi email dùng MailDataService.

round31.jar đạt 128/128 trên trustbook_test, gồm bốn ca SignupTests trong transaction rollback. Chưa chạy ma trận mới cho các mốc sau 23.

32. `commerce-enrollment-v1.sql` — BookEnrollment, OpsConsole và Provisioning → OpeningService, EnrollmentService → EnrollmentRepository → commerce.enrollment_*_v1. Dùng scope do server tạo với uid, wid, id, actor. Khi tự mở, lỗi trả về sau khi transaction duyệt đã rollback rồi mới chuyển pending. Không lưu chi tiết lỗi SQL vào hồ sơ. Với tệp, controller đọc và kiểm định dạng trước khi service kiểm tra quyền và trạng thái. Cần đối chiếu thứ tự báo lỗi khi cả tệp lẫn quyền đều sai.

### Diễn tập mốc 32 · Codex · 12/12/2026

Chạy `src/test/compatibility-round.ps1 -Snapshot v32` và `src/test/round-reconcile.sql`. Log cục bộ `%LOCALAPPDATA%/tb-63ff61a/v32-{A,B1,B2,B3}.txt`. FE a63d80b, Chrome, Java 17, PostgreSQL 18, tài khoản runtime tb_app. Cả 4 pha đạt trong phạm vi suite.

| Pha | DB | JAR | Đối soát số header / số mã khác nhau |
|---|---|---|---|
| A | tb_v32_a | 63ff61a | 4/4 |
| B1 | tb_v32_b1 | 63ff61a | 4/4 |
| B2 | tb_v32_b2 | round32 | 4/4 |
| B3 | giữ nguyên tb_v32_b2 sau B2 | 63ff61a | 7/7 |

B1/B2 chạy main của apply-migrations.py trên bản sao đã có purchase.unit, truyền cấu hình qua bộ nhớ, bỏ qua bước đọc file môi trường. Lần đầu B1 bị dừng trước khi thử HTTP. Qua kiểm tra DDL, product-v5.sql có sẵn tại 63ff61a thực thi SEC SP-1, bỏ đúng sp_users_insert, sp_user_create_item, update_item và get_categories_by_id. A giữ 16 thủ tục public. B1/B2/B3 kiểm tra đúng 12 thủ tục public còn lại, MD5 857202e8b9c8cdd9c4c36bf8b360a0eb và 275 thủ tục tổng cộng. Không khôi phục các thủ tục bị loại vì lý do bảo mật.

A/B1/B2 khớp 11 phản hồi purchase (70b07ecd8063f867402ff929b8d88327e122ba32852c57f77e6d67ae2f02505b) và 10 phản hồi danh mục sau chuẩn hóa thứ tự khóa (6d08951a038dfecd2b54c4e82fadd64b19d753f239657dd0f9fa0fa3f1727678). Chrome tra 5 tài khoản, 1 chi tiết, tạo PN-3 và truy ngược bảng cân đối → 152 → PN2 → PN-3. Ngay trước/sau đổi JAR, Periods 15 và Portal 70 trùng hash. B3 ghi sổ nháp cũ, giữ phiếu đã ghi và tạo PN-5 trên Chrome. Chưa bao phủ migration 33 trở đi hay toàn bộ màn hình vận hành.

33. `commerce-opsmail-v1.sql` — OpsMail → OperationsMailService → OperationsMailRepository → commerce.opsmail_*_v1. Phân quyền staff, lịch sử theo order và đếm lần gửi lại, audit cùng transaction.
34. `commerce-provider-v1.sql` — CommercialOperations → ProviderService → ProviderRepository → commerce.provider_*_v1. Phân biệt consultation và yêu cầu của owner/billing. X-Invoice-Key cho feed. Khóa hồ sơ, so sánh ngày phát hành tới microsecond khi thay thế.

35. `commerce-proposal-v1.sql` — Quotes → ProposalService → ProposalRepository → commerce.proposal_*_v1. Khóa workspace, duyệt khác người lập. BigDecimal giữ quy tắc Math.round cũ kể cả dòng âm, chỉ dành cho báo giá dịch vụ.
36. `commerce-registration-v1.sql` — Registration → RegistrationService → RegistrationTransactions → RegistrationRepository → commerce.registration_*_v1. Lưu hạn mức, giữ số lần nhập sai trước khi trả lỗi. Tạo hoặc đổi thông tin tài khoản, kết thúc phiên và đưa mail vào hàng đợi cùng giao dịch. Chưa kiểm chứng đầy đủ các nhánh này.

37. `commerce-console-v1.sql` — OpsConsole → ConsoleService → ConsoleRepository → commerce.console_*_v1. Duyệt giao dịch, nhận hồ sơ, hóa đơn dịch vụ, thông báo, nhật ký và hạn xử lý.
38. `commerce-cashdesk-v1.sql` — OpsPayments, OperationsDigest → CashDeskService → CashDeskRepository → commerce.cashdesk_*_v1. Khóa bản ghi, workspace và đơn, người lập khác người duyệt. Giữ trường duplicate_file, tách hoàn và kích hoạt sau commit.

### BE-03s và rà soát BE-04 · Codex · 12/12/2026

- Đã tách ProvisioningService, OperationsDigest, WorkingHours và AfterCommit. Chuyển adapter sang web.security, integration.payment, integration.mail. Mẫu email và tệp đính kèm đi qua JsonNode. Còn chuyển đổi biến nội bộ cho Thymeleaf, cần rà lại cùng mã gửi thư và trường hợp tệp lớn.
- Maven JDK 17, DB trustbook_test. Lần đầu thêm ca thu 110 cho đơn 100 gặp lỗi biến p trùng alias bảng trong cashdesk_prior_v1. Đổi biến PL/pgSQL thành payload trong migration 38 và cài lại trên B trước khi thử thanh toán. BuyerPaymentTests 12/12, toàn suite 140/140, 0 lỗi, 0 bỏ qua. Kiểm tra khoản hoàn 10, hàng chờ và dữ liệu CSV, rollback ở cuối test nên chưa kiểm lần kích hoạt sau commit của chính ca này.
- ArchitectureCheck mặc định và --base 63ff61a đều 172 file, 0 vi phạm. --all 188 file, 0 vi phạm. Python 3/3. Không sửa harness. Bảng [202 đường gọi](be-call-paths.md) do tools/RouteTrace.java và tools/route_trace.py sinh, tìm được 391 tên procedure, 10 thuộc schema public ngoài migration bổ sung. Chín tuyến không truy cập trực tiếp procedure gồm xóa cookie, hai stub cũ /api/cate, cấu hình/tích hợp và mô tả cột.
- Cài mới trên tb_v38_clean từ template0, uuid-ossp, pgcrypto và DDL public kế toán chỉ chứa cấu trúc. Hai lần đầu khôi phục vướng trigger tham chiếu portal_v2 trước khi schema tồn tại. Hoãn 16 trigger opening_guard, period_guard và voucher_history cho product-v4, nạp đủ 3 FK của mẫu, chạy main apply-migrations.py như đợt 32. Kiểm lại 16 trigger, tb_app có EXECUTE 395/395 procedure. Lặp toàn bộ thành công, giữ 395. Không thay đổi product-v5. Đây là cài từ schema kế toán tiên quyết, chưa hỗ trợ PostgreSQL thiếu bảng kế toán.
- A/B1/B2/B3 v38 chạy trên tb_v38_a, tb_v38_b1, tb_v38_b2 và lại tb_v38_b2, JAR gốc → gốc → round38 → gốc. Cả bốn pha thành công. A 16 procedure, B 395. Log v38-{A,B1,B2,B3}.txt. A/B1/B2 đều 4 header/4 mã, cùng digest purchase và catalog canonical như v32. B2/B3 khớp 15 phản hồi kỳ và 70 phản hồi portal tại thời điểm đổi JAR. B3 giữ dữ liệu, ghi sổ tiếp, Chrome mở PN-3 rồi tạo PN-5, kết thúc 7/7. Hash toàn bộ sau các thao tác tạo UUID và thời gian độc lập có thể khác giữa DB, không kết luận mọi payload bằng nhau.
- Chưa nghiệm thu mọi thao tác nội bộ, provider, mã xác thực, phân quyền hết hạn, kiểm tra sai kiểu và cạnh tranh cho từng nhánh. Không chạy test UAT trong FE vì các script đó sử dụng cấu hình UAT riêng. Không gửi mail, gọi thanh toán thật hoặc ghi qn_acc.

### BE-04a · 12/12/2026 · Codex · Chrome mở rộng, chưa nghiệm thu

Sau đối soát, giữ nguyên DB B2 cho B3. Với biến môi trường và tiến trình của đúng pha, chạy riêng `src/test/compatibility-round.ps1 -Phase A -Snapshot v38 -ExtendedOnly` (thay A bằng B1/B2/B3). Tham số mới gom các lệnh đã chạy riêng, không chạy lại luồng tạo phiếu. Dùng `src/test/extended-fixture.sql` trên clone dùng một lần. Bằng chứng trong `%LOCALAPPDATA%/tb-63ff61a/v38-extra-{A,B1,B2,B3}.txt` và `v38-portal-{A,B1,B2,B3}.txt`.

Cả bốn pha đã kiểm tổng quan, khóa/mở tháng 9/2026, phân trang 15 nhà cung cấp, tải XLSX, nhập lại ở chế độ xem trước HTTP 200 và 5 phản hồi màn Gói dịch vụ khi cổng thanh toán tắt. Chưa ghi nhập chính thức. Cùng FE và dữ liệu giả tái hiện các hiện tượng sau trên cả bốn pha.

| Mã | Kết quả thực tế |
|---|---|
| L01 | Biến thể B02-DNN tháng 11/2026. Gán phát sinh Nợ 152 cho 01, 01 tăng từ 0 nhưng 10 không đổi. Chưa kiểm lưu và mở lại. |
| L02 | Nhập 987654 vào lãi vay rồi đổi ngày, giá trị biến mất. |
| L03 | Tìm “Nhà cung cấp thử 7” được 0, MST 9900000007 được 1. FE gửi cả tên và MST, nhánh đối tác của public.sp_cate_search gốc chỉ lọc MST. |
| L04 | MST 9900001011 có vai trò manager, gói hết hạn hơn một năm. Vẫn chọn được, tổng quan trả 403, FE báo lỗi chung. |

Đây là bằng chứng hành vi gốc. Chưa sửa nghiệp vụ. Tiếp tục rà quyền, giao dịch và màn hình nội bộ. Không có API mới cho FE trong đợt refactor.

## BE-04b

**12/12/2026 · Codex · Đã kiểm thử một phần, chờ kiểm tra các nhánh còn thiếu.**

- Giữ nguyên 38 migration. SettlementService và OrderService giữ cách Jackson đọc số nguyên VND trong hợp đồng cũ và dùng BigDecimal khi so tiền. CashDeskService nhận JsonNode từ MailModels.item/task. StaffRulesTests gọi SignupService.prepare qua gateway giả, kiểm ký tự đặc biệt, địa chỉ null, bỏ taxCode khỏi lookup và ngăn ghi đè uid/trial ở phạm vi đã xác thực.
- SettlementConcurrencyTests dùng hai giao dịch thật trên DB giả và truy vấn kiểm tra sau commit. Cùng một tham chiếu chưa khớp đơn, hai yêu cầu đồng thời và lần gửi lại chỉ để lại một dòng, giữ đúng 9007199254740993. Kiểm tra dữ liệu khác cùng mã, thiếu tiền, boolean, vượt miền và ngày sai. Callback không chạy sau rollback, chạy một lần sau commit với tham chiếu chưa phân bổ. Chưa chứng minh mở sổ thành công sau sự cố tiến trình.
- `mvn package -Dreview.month=2026-11 -Dreview.mst=9900000001` với JDK 17.0.12, PostgreSQL 18 cổng 56432/trustbook_test. verified.log ghi 143 đạt, 0 thất bại, 0 lỗi và 0 bỏ qua. Cả 382 mục BOOT-INF/classes/ của verified.jar và round38r.jar giống nhau từng byte. JAR chạy B2 có SHA-256 `2f68ebf6e2b9685d67861fa0d4da402861ff38a6ea0b23bdb8e77ad9e9ab2c8c`. Snapshot refactor-38r-source.zip lưu cây Java, SQL và tệp hỗ trợ tại thời điểm kiểm thử trong thư mục lab. Khi khôi phục, thay cây Java của bản 63ff61a trong một thư mục mới để không giữ các lớp cũ đã xóa.
- ArchitectureCheck mặc định và --base 63ff61a đều 172 file, 0 vi phạm. --all 188 file, 0 vi phạm. Python 3/3. `python tools/route_trace.py` lập 202 dòng cho 198 API và 4 job, tìm 391 procedure, 10 thuộc DDL public bên ngoài repo. Chín đường không thấy procedure trực tiếp gồm C013, C026, C027, C035, C036, C100, C106, C147, C178. Xem riêng phiên, stub cũ, cấu hình, metadata và tích hợp.
- Lượt v38r dùng ba clone mới tb_v38r_a, tb_v38r_b1 và tb_v38r_b2, gốc → gốc → round38r → gốc. B3 giữ nguyên tb_v38r_b2. Cả bốn pha đạt, số header/mã lần lượt 4/4, 4/4, 4/4, 7/7. B3 mở nháp, ghi tiếp và tạo PN-5. `python tools/compare_round.py "$env:LOCALAPPDATA/tb-63ff61a"` kiểm bốn log v38r-*.txt. A/B1/B2 trùng digest purchase 11, portal actions 23, workspace 64, onboarding 16, catalog 10 sau chuẩn hóa khóa. B2 cuối và B3 đầu cùng digest Periods 15 và Portal 70. Đây là kết quả theo quy tắc chuẩn hóa của từng test.
- Bảng HTTP được tạo qua `NODE_OPTIONS=--require=./src/test/route-observer.cjs` khi chạy script Node từ gốc BE. Đặt TB_ROUTE_LOG trỏ đến TSV mới bên ngoài repo cho từng pha. Chạy `python tools/route_evidence.py <tsv-B2> <tsv-B3>`. Chỉ lưu tên test, route mẫu và HTTP status. 51/198 tuyến có ít nhất một phản hồi từ các test Node đã đo. Không suy ra 147 tuyến còn lại đều chưa kiểm hoặc đã kiểm qua JUnit và Chrome.
- Còn khác digest thô giữa các clone ở Notices, Periods, Portal, Units và Catalog. Catalog khớp sau khi chỉ sắp xếp khóa object. Notices có thời điểm, các bản ghi portal có ID do từng DB cấp. Chưa quy mọi sai khác cho thời gian và ID. Cần đối chiếu từng trường và quan hệ ID trên fixture đồng nhất.
- Công cụ xét duyệt tự động đã từ chối các lệnh tạo thử nghiệm HTTP riêng về đổi/khôi phục mật khẩu và phiên, lệnh kết hợp lưu phản hồi company và lệnh thêm thử nghiệm tích hợp phát hành/thay thế hóa đơn dịch vụ kèm kiểm quyền, với lý do “blocked by policy”. Đã kiểm màn dịch vụ trực tiếp trong Chrome và các quy tắc provider bằng mock. Chưa kiểm đầy đủ đường ghi provider, đăng ký qua mã, phiên và thao tác nội bộ sau xác minh. Không gửi mail, gọi thanh toán thật hoặc kích hoạt NV.

- Chạy bổ sung `-ExtendedOnly` trên v38r sau đối soát, lần lượt B3, B2, A, B1. Cả bốn log v38r-extra-*.txt ghi nhận các kết quả BE-04a và tài khoản khách hàng bị từ chối tại GET /api/commerce/ops/me (403), màn /noi-bo hiển thị staff-denied, không hiển thị form mã nhân viên. B2 mở rộng dùng lại dữ liệu sau B3, không dùng để so sánh trạng thái xuất phát.
- Chạy riêng unit-contract.mjs cho MST thử mới 9900007002 trên B1, B2, A. Cả 15 phản hồi mỗi lượt trùng SHA-256 `53c195d748fed9ca854622b0e85fd99f524682f350b91782007f2a91e400c85d` sau thay MST thử bằng cùng ký hiệu và sắp xếp khóa object. Hai digest thô 48eda06c và 85cda07e đều tái hiện, khác thứ tự khóa. Vẫn giữ thứ tự mảng, null và kiểu. Log v38r-unit-*.txt. Cần đối chiếu chi tiết Notices, Periods và Portal giữa DB độc lập.
