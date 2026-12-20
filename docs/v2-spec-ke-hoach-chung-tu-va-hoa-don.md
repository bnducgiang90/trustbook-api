# TrustBook Cloud v2 — Đặc tả và kế hoạch nghiệm thu chứng từ, hóa đơn và bốn lỗi portal

## Tiến độ và bàn giao

**Cập nhật 15/12/2026 · B1, B2 và B3 hoàn thành sau UAT, đã áp migration lên Aiven và merge lên `main` (BE PR #9 `fe1b13db`, FE PR #5 `80a2bbe6`, PORTAL_REV `805ce395`).** Đợt tiếp theo là B4 `FEAT-INVOICE-TAX-01`. Còn chờ: test tích hợp DB của B1–B3 trên DB cô lập và xác nhận bản deploy trên Render. Chưa nghiệm thu toàn hệ thống.

**Cập nhật 16/12/2026 · Đợt sửa theo yêu cầu mới (`docs/input`).** Đợt 1 `FEAT-VOUCHER-ENTRY-01`: BE [PR #11](https://github.com/bnducgiang90/trustbook-api/pull/11) (`f1a23c7`) và FE PR #7 (`01c8956`) đã merge vào `feature/trustbook-commerce` ngày 16/12/2026. **Chưa review độc lập, chưa thử quyền bằng role ứng dụng, chưa nghiệm thu, chưa áp migration lên Aiven, chưa vào `main`.** Lần kiểm của Đợt 1 có chạy toàn bộ test DB trên DB test cô lập (215 test, 0 lỗi). Đợt 2 `FEAT-PARTNER-MERGE-01` (gộp khách hàng và nhà cung cấp): BE đã viết mã và kiểm trên DB test bằng role owner, chờ review; xem dòng tương ứng dưới đây.

**Điểm bắt đầu cho ca tiếp theo**

1. **B4 (`FEAT-INVOICE-TAX-01`, `BE-NV4` + `FE-NV4`)**: viết SPEC và PLAN theo mục 5 và [PLAN-PHASE-B](PLAN-PHASE-B.md), trình Human Gate 1 trước khi triển khai. Nguồn dòng và giá bán từ `BE-NV3` đã có. Mốc nền BE `8ff2e27b`, FE `805ce395`.
2. **Nợ kiểm thử DB của B1–B3**: chạy `PartnerSearchDatabaseTests`, `PortalAccessTests`, `VoucherNumberingDatabaseTests`, `VoucherDataDatabaseTests`, `AccountLookupTests`, `PortalTests` trên `localhost:5433/trustbook_agent_test` qua `TB_TEST_JDBC_URL`. Chưa có bằng chứng các test DB này đã chạy ở ba đợt. Nên xong trước khi thêm migration của B4.
3. **B5 (`FEAT-EINV-PENDING-01`)** chờ **Kế toán trưởng** cung cấp hai đầu vào ở cuối mục 7.

| Mã | Trạng thái | Người phụ trách | Bằng chứng hiện có hoặc việc cần làm tiếp |
|---|---|---|---|
| SPEC | Đã rà soát, còn hai đầu vào đợt 5 | Codex | Đã đối chiếu 5 nhóm góp ý trong DOCX, bốn quyết định nghiệp vụ và L01–L04. Xem mục 1–6. |
| TASK-BA-1712-SPEC | SPEC và PLAN R3 APPROVED tại Human Gate 1 · chờ chỉ định triển khai | PO · 20/12/2026 (+07) | TASK-BA-1712-GATE1-R3: “Duyệt Gate 1 bản R3”. [SPEC R3](features/FEAT-BA-1712/SPEC.md) nguồn `94d24067ebc071f7b8975ef9f68b89db37d9f30b`; [PLAN R3](features/FEAT-BA-1712/PLAN.md) và SPEC được PO duyệt trên snapshot `35c940987b2b56d4a1b446e817d6b0a0312b1952`, được Gemini Neon (High) Antigravity qn-35 review `approved`, F-01–F-10 đã đóng. P01–P10 duyệt theo nội dung trình, giữ Q06 gia hạn sớm. BE `195a7312`, FE `276fad67` chỉ đọc. `impl_commit`: N/A. Chưa triển khai, chưa chạy 79 AC, chưa UAT hoặc Gate 2; thiếu 9 assets prototype và 2 workbook Z18/Z20. |
| PLAN | Đã lập | Codex | Mục 7 có 5 đợt nghiệp vụ, mục 9 có 5 bước BE và tiêu chí kết thúc. Cập nhật tiến độ từng dòng dưới đây. |
| HARNESS | Đạt local | Codex | Đã duyệt bộ quy tắc mục 8. [Bộ kiểm tra](../tools/ArchitectureCheck.java) đạt 3/3 nhóm [kiểm thử](../tools/test_architecture.py). |
| CI | Hoàn thành · [trustbook-api PR #1](https://github.com/bnducgiang90/trustbook-api/pull/1) · mergeCommit 9a43b640 | Codex · 13/12/2026 | [Workflow](../.github/workflows/backend-architecture.yml). |
| L01 · Đợt 1 | Đã triển khai & nghiệm thu UAT (FE) | Codex (`qn-5`) · Antigravity (`qn-6`) · PO · 13/12/2026 | `FEAT-VOUCHER-UX-01` (`TASK-01`), PR #1 đã merge `598821dc` (`spec_commit` `2a8f5811`, `impl_commit` `a7211079`). Tính lại công thức BCTC (`B02-DNN/DN/HN`, `B03` trực tiếp/gián tiếp, `B01`) & `01/GTGT`, cảnh báo bản lưu cũ lệch công thức bằng `Big.eq()`. Kiểm chứng độc lập PASS: `test:unit` 471/471, `build:prod`, `eslint --no-ignore` 12/12 file (0 lỗi); E2E Playwright chưa chạy live. |
| L02 · Đợt 1 | Đã triển khai & nghiệm thu UAT (FE) | Codex (`qn-5`) · Antigravity (`qn-6`) · PO · 13/12/2026 | `FEAT-VOUCHER-UX-01` (`TASK-01`), PR #1 đã merge `598821dc` (`a7211079`). Bảo vệ dữ liệu chưa lưu trên `Reports.vue` (`:value`+`@change` 4 bộ lọc, hộp thoại 3 nút Ở lại / Lưu rồi chuyển / Bỏ thay đổi, reset `baseline` khi bỏ, giữ `dirty` qua `sourceReturn`, xác minh `voucherContext()`). |
| L03 · Đợt 1 | Hoàn thành | Codex · 14/12/2026 | Hoàn thành sau UAT và triển khai Aiven/Render (BE `5940578`, FE `93b0489`, PORTAL_REV `22cc2d91`). [B1](features/FEAT-PORTAL-L03-L04/PLAN.md) |
| L04 · Đợt 1 | Hoàn thành | Codex · 14/12/2026 | Hoàn thành sau UAT và triển khai Aiven/Render (BE `5940578`, FE `93b0489`, PORTAL_REV `22cc2d91`). [B1](features/FEAT-PORTAL-L03-L04/PLAN.md) |
| Đợt 2 | Hoàn thành | Codex · Antigravity · PO · 14/12/2026 | `FEAT-VOUCHER-NUM-01`: BE PR #5 `45995154`, FE PR #3 `264e581d`, PORTAL_REV PR #6 `46236f57`. Local và Aiven UAT đạt. `VoucherNumberingDatabaseTests` chưa chạy trên DB cô lập. [B2](features/FEAT-VOUCHER-NUM-01/PLAN.md) |
| Đợt 3 | Hoàn thành Phần A và Phần B sau UAT. Test tích hợp DB chưa chạy | Codex (`qn-5`, `qn-22`, `qn-23`) · Antigravity (`qn-6`, `qn-24`) · PO · 14/12/2026 | **Phần A:** PR #1 đã merge `598821dc` (`a7211079`) hoàn tất A1–A5: đầu phiếu + chuyển đối tác xuống Thông tin giao dịch (lọc KH/NCC, thêm `email`, khóa `TM`/mặc định `CK`, nhảy nhanh `Enter`), Chi tiết Nợ/Có tự động (`131`/`331` & `/dm/accounts/details`), Kho → Nhóm → Vật tư (lọc năm), Hóa đơn (Mẫu/Ký hiệu trước Số HĐ, `HALF_UP`, chuẩn hóa `thueSuat::numeric`, đồng bộ thuế `1331`/`33311`), báo lỗi trỏ đúng ô. **Phần B** (`FEAT-VOUCHER-DATA-01`: nhiều TK ngân hàng/MST, `email`, cờ `requires_detail`, kiểm soát server, tách giá bán khỏi giá vốn): BE PR #7 `d2b00a28`, FE PR #4 `805ce395`. Bằng chứng ở dòng BE-NV3 mục 10.3. [B3](features/FEAT-VOUCHER-DATA-01/PLAN.md) |
| Đợt 4 | Chưa bắt đầu, đã đủ điều kiện mở | Chưa phân công | `FEAT-INVOICE-TAX-01`. Giá bán tách giá vốn đã có từ đợt 3. Cần viết SPEC phân bổ N:N, danh mục hàng hóa chịu thuế và các phép thử thuế ở mục 5, rồi trình Human Gate 1. |
| Đợt 5 | Chờ kế toán trưởng | Chưa phân công | Ghi quyết định về căn cứ và hạn ở mục 7, sau đó hoàn thiện luồng mục 6 và nghiệm thu mua/bán. |
| Đợt 1 theo yêu cầu mới | Đã merge, chưa review độc lập và chưa nghiệm thu | DEV-BE (qn-26) · DEV-FE · 16/12/2026 | `FEAT-VOUCHER-ENTRY-01`: BE [PR #11](https://github.com/bnducgiang90/trustbook-api/pull/11) (`f1a23c7`) và FE PR #7 (`01c8956`) đã merge vào `feature/trustbook-commerce` ngày 16/12/2026. **Chưa review độc lập, chưa thử quyền bằng role ứng dụng, chưa nghiệm thu, chưa áp migration lên Aiven, chưa vào `main`.** Bằng chứng và phần chưa kiểm chứng ở [PLAN mục 9](features/FEAT-VOUCHER-ENTRY-01/PLAN.md). Việc tiếp: review, thử role ứng dụng, UAT, rồi mới áp Aiven. |
| Đợt 2 theo yêu cầu mới | BE chờ review · FE chưa bàn giao | DEV-BE (qn-28) · 16/12/2026 | `FEAT-PARTNER-MERGE-01`, spec `32484c5` (Rev 1.1), nhánh `feat/FEAT-PARTNER-MERGE-01-be`, mốc nền `f1a23c7`. Một danh mục đối tác, chuyển dữ liệu, ghép và hoàn tác, 4 route mới. `mvn test` 258 test, 0 lỗi (DB test, role owner). Chưa thử role ứng dụng (chuyển sang UAT: `tools/app_role_check.sql`, [runbook](features/FEAT-PARTNER-MERGE-01/UAT-RUNBOOK.md)), chưa nghiệm thu, chưa áp Aiven, chưa đối soát số liệu thật. [PLAN mục 4](features/FEAT-PARTNER-MERGE-01/PLAN.md). |
| BE-00 | Hoàn thành · [trustbook-api PR #1](https://github.com/bnducgiang90/trustbook-api/pull/1) · mergeCommit 9a43b640 | Codex · 12/12/2026 | [Kiểm kê](be-routes.md) 198 route và 4 job. [Truy vết tĩnh 202 đường gọi](be-call-paths.md). Còn rà thủ công và kiểm tra nhánh động. |
| BE-00a | Đã kiểm thử | Codex · 12/12/2026 | Lưu base.jar, A đạt 90/90 sau sửa fixture PortalAccessTests. Chrome account-lookup đạt với procedure giả. |
| BE-00b | Đã kiểm thử cursor | Codex · 12/12/2026 | PostgresExecutor.java và JsonCursorTests.java đạt 2/2, đã tái hiện execute=false. PurchaseRollbackTests đạt cả lỗi checked và kết quả JSON sai sau ghi. |
| BE-01 | Hoàn thành · [trustbook-api PR #1](https://github.com/bnducgiang90/trustbook-api/pull/1) · mergeCommit 9a43b640 | Codex · 12/12/2026 | C001–004 qua PurchaseService và PurchaseRepository, purchase-api-v1.sql + grants.sql. A/B1/B2 khớp 11 phản hồi và sổ, B3 ghi tiếp PN-4/5. Rollback Service đạt. Chưa đối chiếu mọi kiểu bind sai. |
| BE-02 | Hoàn thành · [trustbook-api PR #1](https://github.com/bnducgiang90/trustbook-api/pull/1) · mergeCommit 9a43b640 | Codex · 12/12/2026 | Chuyển từng luồng portal, kể cả đường gọi cũ. Ghi riêng hành vi L01–L04. |
| BE-02a | Đã kiểm thử một phần | Codex · 12/12/2026 | C163, C197 qua PortalReadService/Repository, portal-read-v1.sql. 70 phản hồi khớp trên B trước và sau. Chrome truy về PN-3 đạt. |
| BE-02b | Đã kiểm thử một phần | Codex · 12/12/2026 | C194–196 qua WorkspaceService/Repository, portal-work-v1.sql. 64 phản hồi khớp, gồm phiên bản cũ và sai người. Chờ kiểm tra thêm các màn. |
| BE-02c | Đã kiểm thử một phần | Codex · 12/12/2026 | PortalActionController/Service/Repository, portal-actions-v1.sql. 23 phản hồi khớp với cùng vai trò và lần gửi lại. Đã thử thu hồi và truy cập sai người. |
| BE-02d | Đang kiểm thử | Codex · 12/12/2026 | PortalUnitInterceptor, SubscriptionAccess → BookAccessService, InvoiceConnections → InvoiceReceiptService. portal-access-v1.sql, portal-invoice-v1.sql. Bản cũ đạt 13 ca API. |
| BE-00c | Đang đối chiếu | Codex · 12/12/2026 | Xác minh qn_acc cổng 5433 PostgreSQL 18 chỉ đọc. Dựng tb_template từ toàn bộ DDL, 16 procedure gốc, 0 người dùng. compatibility.sql tự bỏ qua bản giả khi có procedure gốc. Chạy lại ma trận với dữ liệu giả. |
| BE-02e | Đã kiểm thử một phần | Codex · 12/12/2026 | UnitController → UnitService → UnitRepository, portal-units-v1.sql. unit-contract.mjs khớp 15 phản hồi, unit-rollback.sql đạt hai ca lỗi seed và audit. |
| BE-02f | Đã kiểm thử một phần | Codex · 12/12/2026 | PortalUserAdmin → PortalUserService → UnitRepository, portal-user-v1.sql. user-contract.mjs đạt 7 phản hồi và 2 đăng nhập trên B1/B2, RouteContractTests đạt 198 route. |
| BE-02g | Đã kiểm thử một phần | Codex · 12/12/2026 | PeriodRepository và portal-period-v1.sql đã thử với tb_app. BookPeriods → PeriodService, 15 phản hồi khớp B2/B3 trên cùng dữ liệu. PostgresExecutor giữ Timestamp ISO. |
| BE-02h | Đã kiểm thử một phần | Codex · 12/12/2026 | CustomerNotices → NoticeService → NoticeRepository, portal-notices-v1.sql. 9 phản hồi đạt, digest danh sách cuối khớp. |
| BE-02i | Đã kiểm thử một phần | Codex · 12/12/2026 | PortalOnboarding → OnboardingService → OnboardingRepository, portal-onboarding-v1.sql. 16 phản hồi đạt, onboarding-seed.sql kiểm tra nạp và từ chối lặp. Đã thử thiếu mẫu, không tạo hồ sơ dở dang. |
| BE-02j | Đã kiểm thử một phần | Codex · 12/12/2026 | VoucherReview và CoreController qua VoucherService/CoreService, portal-review-v1.sql. review-contract.mjs đạt 23 ca, core-contract.mjs đạt 5 ca cả trước/sau. Còn nhánh đơn vị không dùng duyệt, ký độc lập và lỗi SQL. |
| BE-02k | Đã kiểm thử một phần | Codex · 12/12/2026 | CatalogGuard → CatalogAccessRepository, portal-catalog-access-v1.sql. Đã kiểm tra phân quyền manager/accountant bằng tb_app. catalog-contract.mjs đạt 10 ca. Còn chuyển CatalogTransfer. |
| BE-00d | Đã đối chiếu một phần | Codex · 12/12/2026 | compatibility-round.ps1 và round-reconcile.sql, DDL 16 procedure gốc khớp fingerprint, 13 migration. A/B1/B2 có 4 chứng từ, B3 có 7. Còn các API và job chưa phủ. |
| BE-02l | Đã kiểm thử một phần | Codex · 12/12/2026 | UnitAccessChanges → MembershipService → MembershipRepository, portal-membership-v1.sql. access-contract.mjs đạt 18 ca trước và sau, kiểm tra mã sai, chuyển và trả quyền. |
| BE-02m | Đã kiểm thử một phần | Codex · 12/12/2026 | AccountProfile, SessionGuard qua AccountService, SessionService, AccountRepository và portal-account-v1.sql. profile-contract.mjs đạt 9 ca và avatar-contract.mjs đạt. Chưa chạy E2E đổi mật khẩu. |
| BE-02n | Đã kiểm thử một phần | Codex · 12/12/2026 | OpeningBalances → OpeningService → OpeningRepository, portal-opening-v1.sql. 30 phản hồi khớp, đã thử rollup, khóa qua SQL trong rollback. Còn khóa thành công qua HTTP. |
| BE-02o | Đã kiểm thử một phần | Codex · 12/12/2026 | CatalogTransfer, portal-catalog-v1.sql. TransferService → TransferRepository, catalog-columns.json, catalog-import.mjs đạt 38 ca trước/sau. Thử SQL sao chép ba nhóm trong rollback. |
| BE-03 | Hoàn thành · [trustbook-api PR #1](https://github.com/bnducgiang90/trustbook-api/pull/1) · mergeCommit 9a43b640 | Codex · 12/12/2026 | Đối chiếu commerce, xác thực, danh mục, quyền, tích hợp và job. |
| BE-03a | Đã kiểm thử một phần | Codex · 12/12/2026 | AuthController, LoginService, LoginGuard, SessionService, SpringUserDetailsAdapter, AuthRepository, portal-auth-v1.sql. Chưa nghiệm thu refresh và đổi mật khẩu riêng. |
| BE-03b | Đã kiểm thử một phần | Codex · 12/12/2026 | CateController, AccountLookupController, CateService, CateRepository, portal-lookup-v1.sql, AccountLookupTests. Còn xác minh từng lệnh ghi cũ. |
| BE-03c | Đã kiểm thử một phần | Codex · 12/12/2026 | /api/cate, portal-metadata-v1.sql. MetadataService → MetadataRepository, MetadataTests đạt 5 ca. Còn đối chiếu dữ liệu danh mục nhiều kiểu. |
| BE-03d | Đã kiểm thử một phần | Codex · 12/12/2026 | SchemaValidationFilter, OpenAPI, CompanyService, MailDataService, RateService, MailRepository, RateRepository và commerce-mail-v1.sql. Chưa chuyển hết lớp gọi và job gửi. |
| BE-03e | Đã kiểm thử một phần | Codex · 12/12/2026 | Đơn hàng phía người mua, tệp và báo chuyển khoản. Payments, PaymentFiles, PaymentService, PaymentRepository, commerce-payment-v1.sql. Còn đối chiếu HTTP và khóa đồng thời. |
| BE-03f | Đã kiểm thử một phần | Codex · 12/12/2026 | MailQueueJob → QueueService → QueueRepository, commerce-queue-v1.sql. QueueTests thử 8 kết quả bằng transport mô phỏng. Còn kiểm tra 2 worker đồng thời. |
| BE-03g | Đã kiểm thử một phần | Codex · 12/12/2026 | OpsAccess, StaffDesk → StaffService → StaffRepository. commerce-staff-v1.sql. StaffDataTests đạt 3 ca. Chưa kiểm thử E2E xác minh nội bộ. |
| BE-03h | Đã kiểm thử một phần | Codex · 12/12/2026 | Phân công, kỳ, sổ thu chi và xuất ZIP, commerce-book-v1.sql. 4 ca BookTests đạt, còn kiểm tra phân công sổ doanh nghiệp. |
| BE-03i | Đã kiểm thử một phần | Codex · 12/12/2026 | BankAccounts và PlanCopy → ApprovalService → ApprovalRepository, commerce-approval-v1.sql, ApprovalTests 3 ca. |
| BE-03j | Đã kiểm thử một phần | Codex · 12/12/2026 | BillingController → BillingService → BillingRepository, commerce-billing-v1.sql. BillingTests kiểm tra owner, member và ngoài workspace. |
| BE-03k | Đã kiểm thử một phần | Codex · 12/12/2026 | Đặt đơn, liên kết sổ, đối soát, kích hoạt và job cấp dịch vụ. commerce-order-v1, commerce-settlement-v1. Còn test cạnh tranh. |
| BE-03l | Đã kiểm thử một phần | Codex · 12/12/2026 | Đăng ký gói, dùng thử, tích hợp và mời người dùng. SignupService, InvitationService, CommerceGateway, migration 30–31. |
| BE-03m | Đã kiểm thử một phần | Codex · 12/12/2026 | BookEnrollment, Provisioning, OpsConsole → EnrollmentService → EnrollmentRepository → commerce.enrollment_*_v1. Khóa workspace, quyền owner, MST, năm mở sổ, rollback và chờ duyệt. Migration 32. |
| BE-03n | Đã kiểm thử một phần | Codex · 12/12/2026 | OpsMail → OperationsMailService → OperationsMailRepository → commerce.opsmail_*_v1. Quyền staff, nhật ký, chống trùng và hàng đợi. Migration 33. |
| BE-03o | Đã kiểm thử một phần | Codex · 12/12/2026 | CommercialOperations → ProviderService → ProviderRepository → commerce.provider_*_v1. Owner/billing, khóa yêu cầu và hóa đơn, kiểm tra X-Invoice-Key. Migration 34. |
| BE-03p | Đã kiểm thử một phần | Codex · 12/12/2026 | Quotes → ProposalService → ProposalRepository → commerce.proposal_*_v1. Tách sales/sales_approver, khóa workspace, tính tiền và nhận báo giá. Migration 35. |
| BE-03q | Đã kiểm thử một phần | Codex · 12/12/2026 | Registration → RegistrationService, RegistrationTransactions → RegistrationRepository → commerce.registration_*_v1. Giao dịch riêng cho hạn mức, xác nhận và ghi tài khoản. Migration 36. |
| BE-03r | Đã kiểm thử một phần | Codex · 12/12/2026 | OpsConsole → ConsoleService → ConsoleRepository → commerce.console_*_v1. Phân quyền staff, duyệt hai người, hồ sơ, hóa đơn và log. Migration 37. |
| BE-03s | Đã kiểm thử một phần | Codex · 12/12/2026 | OpsPayments, digest → CashDeskService → CashDeskRepository → commerce.cashdesk_*_v1. File, duyệt tiền, tách hoàn, CSV và kích hoạt sau commit. Migration 38. |
| BE-04 | Hoàn thành · [trustbook-api PR #1](https://github.com/bnducgiang90/trustbook-api/pull/1) · mergeCommit 9a43b640 | Codex · 13/12/2026 | BE-00..BE-04 trên nhánh refactor/be-00-04-layered-procedures. Đã merge, chưa nghiệm thu toàn hệ thống. |
| BE-04a | Hoàn thành · [trustbook-api PR #1](https://github.com/bnducgiang90/trustbook-api/pull/1) · mergeCommit 9a43b640 | Codex · 12/12/2026 | Chrome 4 pha, L01–L04 tái hiện. Xem [bằng chứng](be-compatibility.md). Tiếp tục BE-04b kiểm tra giao dịch và quyền. |
| BE-04b | Hoàn thành · [trustbook-api PR #1](https://github.com/bnducgiang90/trustbook-api/pull/1) · mergeCommit 9a43b640 | Codex · 12/12/2026 | SettlementService, OrderService, CashDeskService, MailModels, StaffRulesTests và SettlementConcurrencyTests. Maven 143/143, JDK 17. A/B1/B2/B3 v38r đã qua đối soát. Chưa có đủ bằng chứng cho mọi nhánh. |
| BE-04c | Hoàn thành · [trustbook-api PR #1](https://github.com/bnducgiang90/trustbook-api/pull/1) · mergeCommit 9a43b640 | Codex · 12/12/2026 | Người dùng xác nhận qn_acc:5433 là DB thử được phép ghi. Áp dụng 38 migration mới, FE 19528 và BE 8081. Chưa nghiệm thu đăng nhập bằng tài khoản của người dùng. |
| BE-04d | Hoàn thành · [trustbook-api PR #1](https://github.com/bnducgiang90/trustbook-api/pull/1) · mergeCommit 9a43b640 | Codex · 13/12/2026 | PO xác nhận trên http://localhost:9528. Đã sửa CORS cho phản hồi 400 của SchemaValidationFilter và bổ sung SchemaValidationFilterCorsTests. |
| BE-NV1–5 | BE-NV1, BE-NV2, BE-NV3 hoàn thành · BE-NV4–5 chưa triển khai | Agent BE · 14/12/2026 | Thực hiện phần BE của năm đợt nghiệp vụ theo mục 10.3. Cập nhật từng mã con khi nhận. |
| Bàn giao FE | Phần A và FE-NV1, FE-NV2, FE-NV3 đã nghiệm thu & merge · FE-NV4–5 chưa triển khai | Orchestrator · Codex · Antigravity · PO · 14/12/2026 | Xem đặc tả chốt tại `klkt-accouting-web-v2/docs/features/FEAT-VOUCHER-UX-01/SPEC.md` & `PLAN.md` (`spec_commit` `2a8f5811`, `impl_commit` `a7211079`, merge PR #1 `598821dc`). Phần B đã merge: B1 `93b04899`, B2 `264e581d`, B3 `805ce395`. Còn `FE-NV4` (phân bổ N:N, thuế) và `FE-NV5` (chờ phát hành HĐ, cần 2 đầu vào từ Kế toán trưởng). |

**Quy ước cập nhật.** Khi nhận việc, ghi tên người hoặc agent, ngày và trạng thái **Đang làm** vào đúng dòng. Khi dừng giữa chừng, chuyển giao hoặc hoàn tất, cập nhật dòng đó, ngày và điểm bắt đầu ở đầu tài liệu. Ghi phần đã làm, liên kết PR/commit hoặc file, kết quả test, phần còn thiếu và bước tiếp theo. Nếu chỉ xong một phần, tách dòng theo mã con. Khi nhiều người làm song song, giữ cập nhật của các thành viên khác.

Chỉ ghi **Hoàn thành** khi đạt tiêu chí tương ứng ở mục 1, 7 hoặc 9 và có bằng chứng. Dùng **Chờ kiểm thử**, **Chờ UAT** hoặc **Chờ quyết định** kèm người cần phản hồi khi còn thiếu xác nhận. Khi UAT, ghi ngày, người xác nhận, bản FE/BE, dữ liệu giả và kết quả đối chiếu. Nếu lỗi tái diễn, mở lại đúng mã và giữ lịch sử lần nghiệm thu trước.

### Nhật ký bàn giao

| Ngày | Người thực hiện | Phạm vi và kết quả |
|---|---|---|
| 20/12/2026 (+07) | PO / Human | TASK-BA-1712-GATE1-R3 · “Duyệt Gate 1 bản R3”. APPROVED Human Gate 1 cho SPEC/PLAN R3 trên snapshot `35c940987b2b56d4a1b446e817d6b0a0312b1952`; SPEC nguồn `94d24067ebc071f7b8975ef9f68b89db37d9f30b`. Review qn-35 `approved`, đóng F-01–F-10. Duyệt P01–P10 theo nội dung đã trình; giữ Q06 gia hạn sớm gói trả phí. Chờ chỉ định triển khai; `impl_commit` N/A. Chưa chạy 79 AC, chưa triển khai, UAT hoặc Gate 2; còn thiếu 9 assets prototype và 2 workbook Z18/Z20. |
| 20/12/2026 | Gemini Neon (High) Antigravity · qn-35 | TASK-BA-1712-DR-R3 · review độc lập đạt (`approved`) trên snapshot `35c940987b2b56d4a1b446e817d6b0a0312b1952`, SPEC `94d24067ebc071f7b8975ef9f68b89db37d9f30b`. Đóng F-01–F-10, không còn lỗi thiết kế chặn trình Gate 1. Đã đối chiếu 79 AC trên tài liệu, chưa chạy build, ArchitectureCheck, test hoặc DB; thiếu 9 assets prototype và 2 workbook Z18/Z20. Cặp SPEC/PLAN vẫn DRAFT. Tiếp: trình PO chốt P01–P10 tại Gate 1; Q06 đã chốt giữ gia hạn sớm gói trả phí. |
| 20/12/2026 | SA/TL (thiết kế), Codex (tích hợp Git) | TASK-BA-1712-PLAN-R3 · [PLAN R3](features/FEAT-BA-1712/PLAN.md) tham chiếu SPEC `94d24067ebc071f7b8975ef9f68b89db37d9f30b`; đối chiếu Git nền, phân bổ đủ 79 AC, gắn R3-01–R3-22 với F-01–F-10 và giữ Q06 theo Human. Cặp R3 DRAFT chờ rà soát độc lập cùng snapshot và Gate 1; chưa triển khai, kiểm thử hay nghiệm thu. |
| 20/12/2026 | Codex (PO/BA) | TASK-BA-1712-SPEC-R3 · cập nhật SPEC DRAFT theo F-01–F-10 của Neon qn-35, gồm quyết định Human giữ gia hạn sớm paid (F-10). Giữ 57 AC gốc, thêm R3-01–R3-22. PLAN sẽ tham chiếu SHA SPEC R3 và được rà cùng snapshot khi trình Gate 1. Chưa triển khai, chưa chạy test hoặc DB. |
| 20/12/2026 | SA/TL (tác giả PLAN), Codex (tích hợp Git) | TASK-BA-1712-PLAN · bàn giao nguyên văn [PLAN](features/FEAT-BA-1712/PLAN.md) trên `docs/ba-1712-spec`, tham chiếu SPEC `8734d9dc5bb0edd57f097fd05d6e6d8f8952b77f`. SHA-256 PLAN `7B74298B1039DC8D1764F80D83DA4381389179F360B32F6D172EF4A23B2CE621`. Cả hai DRAFT, chờ rà soát và Gate 1, chưa triển khai hay nghiệm thu. |
| 20/12/2026 | Codex (PO/BA) | TASK-BA-1712-SPEC · ghi SPEC DRAFT trên `docs/ba-1712-spec`; truy vết B4 Rev 3, #11, #19, #20/#21b, #5 và Z01–Z20. Đối chiếu sáu nhóm phát hiện vòng 1 của R2.1; thiếu 9 assets và hai workbook UAT để xác minh prototype/Z18/Z20. Không chạy code/test/DB; không sửa trạng thái APPROVED. Tiếp: PLAN riêng và Gate 1. |
| 16/12/2026 | DEV-BE (qn-28) | FEAT-PARTNER-MERGE-01/TASK-C1-BE · `feat/FEAT-PARTNER-MERGE-01-be` · spec `32484c5` (Rev 1.1). Gộp danh mục khách hàng và nhà cung cấp, ghép và hoàn tác. JDK 17 package đạt, ArchitectureCheck --base/--all 0 vi phạm, Python 3/3, `route_trace.py` 209, `mvn test` 254/0 lỗi trên DB test. Điểm tiếp theo: review, thử quyền role ứng dụng, FE, rồi `tools/partner_audit.sql` trên dữ liệu thật trước khi áp migration. Ghi thêm cho Đợt 1: BE [PR #11](https://github.com/bnducgiang90/trustbook-api/pull/11) (`f1a23c7`) và FE PR #7 (`01c8956`) đã merge vào `feature/trustbook-commerce` ngày 16/12/2026. **Chưa review độc lập, chưa thử quyền bằng role ứng dụng, chưa nghiệm thu, chưa áp migration lên Aiven, chưa vào `main`.** |
| 17/12/2026 | DEV-BE (qn-28) | FEAT-PARTNER-MERGE-01/TASK-C1-BE · `feat/FEAT-PARTNER-MERGE-01-be` · PR #12 mở lại cho một lỗi thứ tự migration (qn-29). `portal-voucher-entry-v1.sql` tạo trước cột `voucher_number`, `stt_gs` (hai bảng) và bảng `voucher_number_registry` bằng `IF NOT EXISTS`, cùng định nghĩa với `portal-voucher-numbering-v1.sql`; thêm `tools/check_migration_order.py` chứng minh trên cụm PostgreSQL tạm: DB trắng áp ORDER hai lần và DB ở `fe1b13d` rồi ORDER hiện tại hai lần đều đạt, không dùng `check_function_bodies=off`. Chưa kiểm chứng: UAT thật (không đổi vì đã có cột từ B2). |
| 17/12/2026 | DEV-BE (qn-28) | FEAT-PARTNER-MERGE-01/TASK-C1-BE · `feat/FEAT-PARTNER-MERGE-01-be` · spec `32484c5` (Rev 1.1). Theo quyết định PO 17/12/2026 (không tạo role ứng dụng trên DB test): thêm `tools/app_role_check.sql` (chỉ đọc) và [UAT-RUNBOOK.md](features/FEAT-PARTNER-MERGE-01/UAT-RUNBOOK.md) cho Đợt 1 và gộp đối tác. `grants.sql` không thiếu quyền nào cho luồng v2, không đổi. `mvn test` 258/0 lỗi (thêm 4 test). Runbook sửa theo bản UAT thật (`main` = `fe1b13d`, FE `805ce39`, chưa có Đợt 1): xác nhận bản trên Render, thử BE cũ với DB mới, quay lui về `fe1b13d`, thứ tự FE PR #8 → `PORTAL_REV` → BE PR #12 → `main`. Đã diễn tập trên DB test: BE `fe1b13d` với DB đã migrate, quay lui về `fe1b13d` và `f1a23c7` rồi áp lại, các khối PowerShell; sửa 7 lỗi tìm được (xem PLAN mục 4.3, dòng 12). Chưa thử trên UAT, với role ứng dụng, hay máy PO. Điểm tiếp theo: review PR #12, PO chạy runbook trên UAT. **Phần role ứng dụng của AC-16 chưa đạt, chờ kết quả `app_role_check` trên UAT; script chưa chạy với role ứng dụng thật hay trong DBeaver.** |
| 15/12/2026 | Orchestrator (Claude Code) | Đồng bộ trạng thái B2, B3 sau UAT, chỉ sửa tài liệu. B3 đã merge (BE PR #7, #8; FE PR #4) và lên `main` (BE PR #9 lúc 16:32, FE PR #5 lúc 16:34 ngày 14/12/2026 +07:00). Ghi chú review chưa xử lý, không chặn: `REV-BE-01` (test DB gắn cứng tên `trustbook_agent_test`), `REV-FE-01` (đối tác cũ chưa có `mst_kh_ncc` phải lưu MST rồi mở lại mới thấy mục TK ngân hàng bổ sung). Test tích hợp DB của B1–B3 chưa có bằng chứng đã chạy. Chưa xác minh bản deploy trên Render. Tiếp tục: SPEC và PLAN B4. |
| 14/12/2026 | Codex BE | FEAT-VOUCHER-DATA-01/TASK-B3-BE · `feat/FEAT-VOUCHER-DATA-01-be` · spec `0ad304ff`. Đã triển khai đồng bộ đối tác, kiểm tra chi tiết và kho, tách giá bán và giá vốn. JDK 17 package đạt, ArchitectureCheck base/all 0 lỗi, Python 3/3, 202 routes/jobs, 25/25 test không DB. DB UNVERIFIED · chờ kiểm thử trên DB cô lập, review và nghiệm thu. |
| 14/12/2026 | Codex | FEAT-VOUCHER-NUM-01/TASK-B2-BE · `feat/FEAT-VOUCHER-NUM-01-be` · spec `4262f0b`. Cấp số khi hoàn tất duyệt, STT khi ghi sổ và thanh toán. JDK 17 package đạt, ArchitectureCheck --base/--all 0 vi phạm, Python 3/3, 202 route/job, 17/17 test không dùng DB (198 route, bỏ qua 0). DB UNVERIFIED vì thiếu TB_TEST_JDBC_URL. Cần chạy VoucherNumberingDatabaseTests trên DB cô lập, đối chiếu FE và UAT trước Gate 2. |
| 13/12/2026 | Codex | FEAT-PORTAL-L03-L04/TASK-B1-BE · `feat/FEAT-PORTAL-L03-L04-be` · spec `c9fc4fc4`. Tìm đối tác theo MST hoặc tên, trạng thái sổ và mã 403. JDK 17 package đạt, ArchitectureCheck --base/--all 0 vi phạm, Python 3/3, test không dùng DB 14/14 (198 route, bỏ qua 0). DB UNVERIFIED do thiếu TB_TEST_JDBC_URL. Cần chạy migration hai lần, PartnerSearchDatabaseTests và PortalAccessTests trên DB cô lập, sau đó đối chiếu FE/UAT. |
| 11/12/2026 | Codex | Ghi nhận L01–L04 và góp ý của khách, lập đặc tả nghiệp vụ và kế hoạch nghiệm thu. |
| 12/12/2026 | Codex | Bổ sung kiến trúc, lộ trình chuyển sang procedure và harness local. Đối chiếu lại DOCX, mã nguồn và mốc Git, lập bảng trạng thái. Chạy lại `python tools/test_architecture.py` với JDK 17, đạt 3/3 nhóm. Chưa chạy lại UAT nghiệp vụ trong lượt rà soát này. |
| 12/12/2026 | Codex · Tech Lead | Theo yêu cầu chủ dự án, ưu tiên BE xuyên suốt, FE chờ bàn giao. Bổ sung mục 10 về kiểm chứng tương thích, phân tách nghiệp vụ và diễn tập quay lui. Điểm tiếp nhận là BE-00. |
| 12/12/2026 | Codex | BE-00a/b · PostgreSQL 18 cô lập A/B, dùng schema-only và fixture giả. Bản đầu lỗi 4 ca email, sau sửa 90/90. Cursor 2/2. Chrome PN-3 đã thanh toán. Tiếp tục C001–C004 và truy vết bên gọi. |
| 12/12/2026 | Codex | BE-01 · Chrome và API mua hàng qua A/B1/B2/B3, đối soát purchase-reconcile.sql. Maven 92/92. Harness thay đổi 0 lỗi, toàn bộ còn 2.374. BE-02a bắt đầu từ 70 ca portal-contract.mjs. |
| 12/12/2026 | Codex | BE-02a/b · Maven 93/93, đối soát 6 chứng từ không lệch, đã chạy migration mới trên tb_fresh. Tiếp tục kiểm tra quay lui, phân quyền và chia sẻ. |
| 12/12/2026 | Codex | BE-02c/d · 23 ca portal-actions, thử quyền manager riêng. Cập nhật apply-migrations.py và grants.sql. Kiểm tra rollback hóa đơn, phạm vi MST và năm, sau đó chạy lại Chrome. |
| 12/12/2026 | Codex | BE-00c, BE-02e–g · DDL qn_acc chỉ đọc, dữ liệu thử, 16 procedure gốc. 9 migration thêm 35 procedure. A/B1/B2 khớp 11 phản hồi purchase. B3 mở và ghi nháp B2, Chrome truy về PN-3. Maven 95 đạt, 0 lỗi, 0 bỏ qua. Harness 34 file thay đổi sạch, --all còn 2.112 vi phạm. Tiếp tục BE-02h, voucher và các màn còn lại. |
| 12/12/2026 | Codex | BE-02h/i · 11 migration, 41 procedure mới. Maven 95 đạt, 0 lỗi, 0 bỏ qua. Harness 40 file thay đổi sạch, --all 2.062 vi phạm, Python 3/3. Chrome tra tài khoản đạt. Xem be-compatibility.md. |
| 12/12/2026 | Codex | BE-02j/k · 13 migration, 49 procedure mới trên tb_real_b2. Bỏ đường CoreController gọi VoucherReview trực tiếp. Maven mốc j đạt 95/95 sau sửa tham chiếu logger CateService. Harness 52 file thay đổi sạch, --all còn 1.948 vi phạm. Chưa nghiệm thu BE-02. |
| 12/12/2026 | Codex | BE-00d · Sửa purchase-demo.sql để không bọc truy vấn năm khi có procedure thật. Phiên chỉ đọc qn_acc, xác minh 16 định nghĩa trên ba bản thử. Round 13 đối soát B2/B3 khớp lịch sử và portal, ghi tiếp PN-4, tạo PN-5 thanh toán PC7. Xem bằng chứng và ngoại lệ ở be-compatibility.md. |
| 12/12/2026 | Codex | BE-02l/m · 15 migration mới. Maven 95 đạt, 0 lỗi, 0 bỏ qua. ArchitectureCheck 63 file thay đổi sạch, --all 1.837 vi phạm. Python 3/3. Chrome đọc 5 tài khoản và truy PN-3. Kiểm tra tự động chặn tạo bài thử đổi mật khẩu, chưa nghiệm thu nhánh này. |
| 12/12/2026 | Codex | BE-02n/o · round17.jar đạt 95/95, kiểm tra thay đổi 0 vi phạm, toàn bộ còn 1.655. 30 phản hồi mở sổ khớp, nhập danh mục 38 ca đạt. Sau khi thay nhầm file new.jar đang chạy gây NoClassDefFoundError, đã dùng JAR riêng theo mốc và chạy lại. Tiếp tục đối chiếu hợp đồng và BE-03a. |
| 12/12/2026 | Codex | BE-03a/b · round18 và round19 đạt 95/95. Mốc 19 không lỗi trên 81 file thay đổi, --all còn 1.565. Chrome tra 5 tài khoản, 1 chi tiết và truy báo cáo về PN-3. Đạt 30 ca mở sổ, 10 danh mục, 9 hồ sơ, 70 portal. Tiếp theo kiểm tra metadata, commerce và chạy lại ma trận. |
| 12/12/2026 | Codex | BE-03c · Maven 100 đạt, 0 lỗi, 0 bỏ qua. Migration 20 đã chạy trên 4 DB thử B. Chưa đối chiếu HTTP đầy đủ. Sang BE-03d. |
| 12/12/2026 | Codex | BE-03d · round21 đạt 103/103, 98 file thay đổi sạch. MailDataTests đạt 3 ca. Chrome và bốn tập HTTP lặp kết quả mốc 19. Chuyển BE-03e, kiểm tra ghi và rollback tệp. |
| 12/12/2026 | Codex | BE-03e · round22 đạt 107/107. BuyerPaymentTests kiểm tra phạm vi, viewer, tệp và không tự tất toán sau báo chuyển khoản. Tiếp theo kiểm tra job và ma trận trên clone mới. |
| 12/12/2026 | Codex | BE-03f · round23 đạt 108/108. Kiểm tra 111 file thay đổi sạch, --all còn 1.364, Python 3/3. A/B1/B2/B3 qua trên tb_v23_{a,b1,b2}, 16/135/135 procedure. B3 dùng JAR gốc trên B2, 7 header và 7 mã. Chi tiết trong be-compatibility.md. Tiếp tục đối chiếu danh mục và BE-03g. |
| 12/12/2026 | Codex | BE-03g · round24 đạt 111/111. Mốc 23 đối chiếu trên cùng DB sau B3, 10 phản hồi danh mục chỉ khác thứ tự khóa JSON. Tiếp theo kiểm tra phân công, sổ thu chi và xuất nhiều trang. |
| 12/12/2026 | Codex | BE-03h · round25 đạt 115/115. Đổi 121 file Java không lỗi mới, --all còn 1.183, Python 3/3. Xuất đủ 26 mục ZIP, 501 dòng riêng. Tiếp theo kiểm tra duyệt cấu hình. |
| 12/12/2026 | Codex | BE-03i · round26 đạt 118/118. Kiểm tra tách người duyệt/người lập và rút đề xuất. Còn nghiệm thu publish mô tả gói. Tiếp tục billing. |
| 12/12/2026 | Codex | BE-03j · lượt đầu BillingTests thiếu offer trên DB giả, bổ sung giá thử trong rollback. round27 đạt 120/120. Sang BE-03k. |
| 12/12/2026 | Codex | BE-03k · round28 đạt 121/121, round29 đạt 124/124. Kiểm tra kiến trúc phát hiện SQL còn lại trong SignupOrders và kiểu List của PlanCopyRules. Đang chuyển BE-03l. |
| 12/12/2026 | Codex | BE-03l · round31.jar 128/128, 0 bỏ qua. SignupTests kiểm tra đơn lặp, chặn email/MST đã thử, lời mời lặp, nhận và giới hạn ghế. Architecture mặc định/base 0, toàn bộ còn 697, Python 3/3. Chưa thử tích hợp ngoài. Sang BE-03m. |
| 12/12/2026 | Codex | BE-03m · round32.jar 132/132, 0 bỏ qua. SignupTests kiểm năm, quyền, rollback lỗi gói sau tạo tổ chức, hàng chờ lặp, nháp và lịch sử. Chưa thử bàn giao, tệp và khôi phục. Hai clone v32 B đã chạy apply-migrations.py với cấu hình trong bộ nhớ, 275 procedure mỗi DB. Đang chạy ma trận. |
| 12/12/2026 | Codex | BE-03n · Maven 133/133. MailDataTests kiểm mẫu, hàng đợi và nhật ký trong rollback, chưa thử gửi lại có dữ liệu. B1 lần đầu dừng trước HTTP vì product-v5 (SEC SP-1) bỏ 4 procedure không dùng. Đã kiểm riêng hash 12 procedure còn lại, chạy lại B1 đạt. Sang BE-03o. |
| 12/12/2026 | Codex | Ma trận v32 A/B1/B2/B3 đạt, đối soát 4/4, 4/4, 4/4 và 7/7. Xem be-compatibility.md. Bản sau 32 chưa được kiểm tra lại bằng Chrome. Bộ duyệt tự động chặn lệnh bổ sung test tích hợp hóa đơn dịch vụ. ProviderRulesTests dùng mock kiểm lặp và URL, Maven 135/135. Architecture mặc định/base 0, --all 442, Python 3/3. Sang BE-03p. |
| 12/12/2026 | Codex | BE-03p · BuyerPaymentTests kiểm người lập không tự duyệt, tiền và thuế với dòng giảm, nhận một lần. Maven 137/137. Chưa thử đồng thời. Sang BE-03q. |
| 12/12/2026 | Codex | BE-03q · Maven 137/137, gồm RegistrationCodeTests. Chưa thử toàn tuyến nhận mã, tạo tài khoản và đặt lại mật khẩu. Sang BE-03r. |
| 12/12/2026 | Codex | BE-03r · Maven 139/139. BuyerPaymentTests kiểm 6 hàng chờ, thông báo và không cho người đề xuất tự duyệt. Còn thiếu kiểm chứng từng thao tác staff, tệp và cạnh tranh. Sang BE-03s. |
| 12/12/2026 | Codex | BE-03s/BE-04 · lỗi alias trong commerce-cashdesk-v1 đã sửa. Maven 140/140, kiến trúc 0 trên 188 file, Python 3/3. Ma trận v38 đạt 4 pha, DB mới 395 procedure, 16 trigger, chạy lặp đạt. Xem be-compatibility.md. Tiếp tục Chrome mở rộng và rà các nhánh chưa kiểm chứng, chưa mở BE-NV. |
| 12/12/2026 | Codex | BE-04a · purchase-browser.cjs, extended-fixture.sql, compatibility-round.ps1. 4/4 pha đạt tổng quan, khóa/mở, phân trang, xuất và nhập xem trước, Gói dịch vụ. L01 dùng biến thể chưa mở lại. L02–L04 tái hiện. Không có migration mới. Chưa mở BE-NV. |
| 12/12/2026 | Codex | BE-04b · v38r giữ migration 38. Kiểm soát giá trị tiền theo hợp đồng long cũ tại biên, so sánh BigDecimal. Kiểm tra 2 giao dịch đồng thời, retry, sai kiểu, ngày sai, vượt miền, callback commit/rollback. Bảng HTTP ghi 51 tuyến Node. JAR và snapshot độc lập lưu trong lab. Chrome mở rộng 4/4, gồm 403 nội bộ. Units 15 phản hồi khớp sau chuẩn hóa khóa. Tiếp tục đối chiếu Notices, Periods, Portal và các nhánh thiếu bằng chứng trong be-compatibility.md. |
| 12/12/2026 | Codex | BE-04c · Windows qn_acc:5433. Sao lưu ngoài repo tại %LOCALAPPDATA%/tb-63ff61a/qn_acc-before-38-20261212.dump. Chạy thử rollback rồi commit 38 file từ purchase-api-v1 đến commerce-cashdesk-v1 theo apply-migrations.py, không chạy lại 13 file nền hoặc grants.sql vì kết nối local là chủ sở hữu tạo procedure. Kiểm tra 383 procedure mới có EXECUTE và 16 public cũ, 3580 header, 7 tài khoản. FE dev 127.0.0.1:19528, round38r.jar 8081 kết nối đúng DB. Chrome thấy form, /auth/years 200, CORS và catalog 200. Chờ người dùng thử với tài khoản local. |
| 12/12/2026 | Codex | BE-04d · localhost:19528 bị từ chối CORS 403 do origin cấu hình là 127.0.0.1:19528. Khởi động lại bằng cấu hình runtime mặc định localhost:9528 và API localhost:8081, không sửa source. Preflight 200, Chrome tải năm 200 và đọc được 403 JSON cho tài khoản giả không tồn tại. Chưa thử tài khoản người dùng. Body trống bị filter trả 400 thiếu header CORS. |
| 13/12/2026 | Orchestrator · Codex · Antigravity · PO | `FEAT-VOUCHER-UX-01` (Phần A thuần FE, PR #1 `trustbook-fe` đã merge `598821dc` lúc 17:57 +07:00, `spec_commit` `2a8f5811`, `impl_commit` `a7211079`) · Hoàn tất `TASK-01` (sửa L01/L02 trong `Reports.vue`, `report-values.js`) và `TASK-02` (A1–A5 UX nhập chứng từ trong `Drafts.vue`, `voucher-*.js`, `VoucherLookup.vue`, đồng bộ E2E). Antigravity duyệt Design Review R2 (`approved`) và Independent Code Review R2 (`approved` sau khi đóng 3 lỗi vòng 1 bằng 6 regression tests): `test:unit` 471/471 PASS, `build:prod` PASS, `eslint --no-ignore` 12/12 file 0 lỗi (E2E Playwright live chưa chạy do chưa mở BE/DB test cô lập). Phần B (L03/L04 & `BE-NV2..5`) giữ tách bạch chờ BE bàn giao. |
| 13/12/2026 | Codex | BE-04d · PO xác nhận 4/4 tại localhost:9528 (đăng nhập và ngữ cảnh, chứng từ nháp, B02-DNN L01/L02, quyền và API). Đã đăng ký CORS trước SchemaValidationFilter. JDK 17, ArchitectureCheck --base 63ff61a và --all đều 0 vi phạm, harness 3/3, package đạt, 83/83 test không cần DB đạt (5 ca CORS, đối chiếu 198 route). Chưa chạy lại kiểm thử tích hợp DB, kể cả QueueTests, do chưa xác minh DB thử cô lập. Chờ review PR và Gate 2. |

### Căn cứ và phạm vi

Tài liệu dùng cho kỹ sư tiếp quản và kế toán nghiệm thu. Phạm vi gồm bốn lỗi đã tái hiện trên trình duyệt và các yêu cầu nhập chứng từ, danh mục trong phản hồi của khách. Khi có khác biệt với góp ý ban đầu, áp dụng các quyết định nghiệp vụ ngày 11/12 về đánh số, thanh toán, phân bổ thuế và bán hàng chờ phát hành. [Góp ý của khách trong workspace](../../2026.12.11-Chung-Sua%20nhap%20chung%20tu.docx) · [Đặc tả nhập liệu trước đây](v2-ux-nhap-lieu.md)

**Tiêu chí xuyên suốt của khách hàng — “Đơn giản, dễ nhìn, trực quan, dễ hiểu”.** Khi nghiệm thu, yêu cầu kế toán tự nhận biết đơn vị, năm, trạng thái lưu và hành động tiếp theo. Thử một phiếu mua và một phiếu bán bằng bàn phím. Kiểm tra chỉ hiện trường phù hợp nghiệp vụ, nhãn còn đọc được sau khi nhập, số tiền căn phải và thông báo lỗi đưa con trỏ về đúng ô. Ghi lại bước cần trợ giúp để sửa trước khi đóng đợt.

## 1. Bốn lỗi đã xác nhận

| Mã và mức ảnh hưởng | Màn hình và cách tái hiện trên bản đã review | Hành vi cần đạt và ca nghiệm thu |
|---|---|---|
| L01 · Cao | **Báo cáo tài chính → B02-DNN**, kỳ 05/2026. Mã 01 = 1.000, 02 = 0, 10 = 1.000. Ở mã 01 chọn **Lấy từ sổ → TK 111 → Phát sinh Có**. Mã 01 về 0, mã 10 vẫn là 1.000 sau khi lưu và mở lại. | Mỗi lần đổi dữ liệu hoặc nguồn của một chỉ tiêu, tính lại toàn bộ chỉ tiêu phụ thuộc theo công thức đúng của biểu mẫu. Mã 10 = 01 − 02 phải về 0. Số trên màn hình, bản lưu và bản in khớp nhau. Khi mở bản cũ sai công thức, chỉ rõ mã lệch, giá trị đã lưu và kết quả tính lại để kế toán kiểm tra trước khi lưu phiên bản mới. |
| L02 · Cao | **Bản làm việc báo cáo.** Nhập 987654 vào chi phí lãi vay trên B02-DNN rồi đổi ngày bắt đầu. Bảng biến mất, lập lại thì ô trống. | Bảo vệ phần sửa chưa lưu trên báo cáo tài chính và báo cáo thuế khi đổi ngày, biểu mẫu, phương pháp hoặc lập lại. **Ở lại** giữ nguyên dữ liệu và bộ lọc. **Lưu rồi chuyển** chỉ chuyển sau khi lưu thành công. **Bỏ thay đổi** mới bỏ phần sửa. Thử cả tình huống lưu lỗi và mở lại bản đã lưu có số 987654. |
| L03 · Trung bình | **Danh mục nhà cung cấp.** Tìm “Nhà cung cấp thử 7” trả 0 kết quả. Tìm MST 9900000007 trả đúng nhà cung cấp có tên đó. | Cùng một từ khóa tìm theo MST đối tác **hoặc** tên công ty trong đơn vị hiện hành. Tên đầy đủ, một phần tên và MST đều tìm được. Từ trang 2 tìm mới phải trở về trang 1. Tổng kết quả và các trang dùng cùng bộ lọc. Thử thêm một đối tác trùng tên ở đơn vị khác. |
| L04 · Trung bình | **Đơn vị kế toán → Áp dụng.** Từ MST 9900000001 chọn 9900001011. Dòng hiện “Quản trị đơn vị” nhưng sổ đã hết hạn. Tổng quan báo lỗi tải chung. | Hiển thị riêng vai trò và tình trạng truy cập sổ. Đơn vị hết hạn hiện lý do ngay trên danh sách. Nếu quyền hết sau khi tải danh sách, BE trả lý do và FE giữ nguyên đơn vị, năm đang làm việc. Chọn đơn vị còn quyền 9900001014 phải thành công và hiện đúng ngữ cảnh. |

## 2. Đầu phiếu, phê duyệt và cấp số

Giữ màn nhập chung theo loại phiếu. Đầu phiếu hiển thị đơn vị, MST, năm tài chính, loại phiếu, ngày chứng từ, nội dung, trạng thái, số chứng từ và STT ghi sổ. Đưa đối tác xuống khối **Thông tin giao dịch**. [Màn nhập chung](../../klkt-accouting-web-v2/src/views/portal/Drafts.vue) · [Cấu hình trường và tab](../../klkt-accouting-web-v2/src/views/portal/voucher-fields.js)

| Sự kiện | Số chứng từ | STT ghi sổ |
|---|---|---|
| Lưu nháp, gửi duyệt, hủy nháp | Chưa cấp. Hủy nháp không ảnh hưởng dãy số. | Chưa cấp. |
| Hoàn tất phê duyệt | Cấp một số chính thức theo **MST + năm tài chính + loại phiếu**. Dạng hiển thị gồm ký hiệu loại, hai số của năm tài chính và số thứ tự, ví dụ `PC26-2`. | Chưa cấp. |
| Ghi sổ thành công | Giữ số đã cấp khi duyệt. | Cấp theo **MST + năm tài chính**, dùng chung cho các loại phiếu. |
| Ghi sổ lỗi rồi thử lại | Phiếu đã duyệt giữ số chính thức. | Chỉ lần ghi sổ thành công mới cấp STT. |

- BE cấp số trong cùng giao dịch với chuyển trạng thái tương ứng. Hai người cùng duyệt hoặc cùng ghi hai phiếu phải nhận số riêng. Gửi lại cùng yêu cầu sau mất kết nối phải trả cùng kết quả, kể cả khi lần trước đã ghi thành công.
- Không tái sử dụng số đã cấp. Không đánh lại số chứng từ đã ghi sổ hoặc thuộc kỳ đã khóa, kể cả Admin. Phiếu nhập lùi ngày trong kỳ còn mở nhận STT theo lần ghi sổ thành công. Kế toán có thể sắp xếp sổ theo ngày để tra cứu.
- ID của đầu phiếu ổn định. Các dòng hạch toán, vật tư, hóa đơn và các liên kết truy chứng từ dùng ID đầu phiếu và `HDR_ID`. Tùy chọn “Hiện số chứng từ”, nếu còn trên màn hình, chỉ điều khiển hiển thị.
- Trước khi chuyển đổi, kiểm kê số đã sử dụng theo từng đơn vị, năm và loại phiếu, kể cả phiếu nhập kho qua luồng mua hàng riêng. Đối chiếu chứng từ thiếu số, trùng số hoặc dùng định dạng cũ trước khi khởi tạo bộ đếm. Giữ nguyên số lịch sử và đường dẫn truy chứng từ. [Luồng ghi sổ chung](../src/main/resources/db/uat-workflow.sql) · [Luồng mua hàng](../src/main/resources/db/purchase-ledger.sql)

## 3. Đối tác, phương thức thanh toán và hạch toán

| Nghiệp vụ | Phương thức thanh toán |
|---|---|
| Phiếu thu tiền mặt, phiếu chi tiền mặt | **Tiền mặt**, khóa trường trên FE và kiểm tra ở BE. |
| Nghiệp vụ qua ngân hàng | Mặc định **Chuyển khoản**. |
| Mua hoặc bán hàng thông thường | Mặc định **Chuyển khoản**, cho phép đổi. |

Phương thức thanh toán và trạng thái thanh toán là hai thông tin độc lập. Chọn chuyển khoản không tự ghi nhận đã thanh toán hoặc tất toán công nợ.

**Đối tác.** Mua chọn nhà cung cấp, bán chọn khách hàng. Điền mã, MST, tên, địa chỉ, điện thoại và email từ hồ sơ. Người giao dịch là tùy chọn. Lưu và cho chọn lại nhiều cặp số tài khoản – ngân hàng theo MST đối tác trong phạm vi đơn vị đang làm việc. Đối tác vừa mua vừa bán dùng lại được các cặp đã lưu. Chứng từ đã ghi giữ thông tin tại thời điểm giao dịch.

**Chi tiết Nợ/Có.** Thứ tự nhập là **TK Nợ → Chi tiết Nợ → TK Có → Chi tiết Có → Số tiền**. Ngay khi chọn TK, tra cấu hình danh mục của đơn vị. Với TK cần theo dõi chi tiết, hiện trường tương ứng cạnh tài khoản và chuyển focus vào đó. Với TK còn lại, chuyển sang trường kế tiếp. Tự điền mã khách hàng vào chi tiết TK 131 hoặc mã nhà cung cấp vào chi tiết TK 331 ở đúng bên phát sinh. Khi đổi TK hoặc đối tác, kiểm tra lại chi tiết. Hạn thanh toán và hạn chiết khấu là tùy chọn.

**Lưu và mở lại.** Cho lưu nháp còn thiếu thông tin. Khi gửi duyệt và trước khi ghi sổ, kiểm tra điều kiện của bước tương ứng, chỉ rõ dòng, bên Nợ/Có và trường phải bổ sung. Giữ thao tác F2 tra cứu, Enter sang ô kế, Esc quay về, Ctrl+S lưu nháp. Khi đổi nguồn, các ô tự điền cập nhật theo nguồn mới. Với giá trị kế toán đã sửa tay, hiển thị chênh lệch để kế toán chọn trước khi thay.

## 4. Nhập, xuất vật tư và nguồn giá bán

Mua hàng nhập kho dùng **phiếu nhập vật tư**. Bán hàng dùng **phiếu xuất vật tư**. Cho nhập theo TK → kho → nhóm → vật tư, hoặc tra trực tiếp mã vật tư. Danh mục kho thuộc MST của đơn vị, danh mục nhóm thuộc kho của MST đó. Nếu kết quả duy nhất, điền kho, nhóm, mã, tên vật tư và đơn vị tính. Nếu cùng mã xuất hiện ở nhiều kho hoặc nhóm, trình bày các kết quả để kế toán chọn.

Lưu số lượng, đơn giá, thành tiền và liên kết với dòng hạch toán. BE kiểm tra tổ hợp kho, nhóm, vật tư đúng đơn vị trước khi ghi sổ. Nháp mở lại và phiếu đã ghi phải giữ đúng lựa chọn. Chi tiết bán hàng lưu **đơn giá bán, thành tiền bán** và liên kết dòng xuất kho. Giá vốn xuất kho phục vụ hạch toán giá vốn và không được dùng để tính tiền hàng trên hóa đơn bán.

## 5. Hóa đơn, phân bổ nhiều phiếu – nhiều hóa đơn và thuế

**Hóa đơn mua.** Đặt Mẫu – Ký hiệu trước Số hóa đơn. Lấy người bán từ Thông tin giao dịch và tiền hàng từ tab **Nhập vật tư** cho hàng nhập kho. Đối với khoản mua nhập trực tiếp theo góp ý của khách, cho nhập tiền hàng trên hóa đơn. Tự tính thuế khi nhập thuế suất và cập nhật tổng thanh toán bằng tiền hàng cộng tiền thuế khi một trong hai giá trị thay đổi. Khi có hóa đơn mua hợp pháp đã phát hành, dùng tiền hàng và tiền thuế trên hóa đơn nhà cung cấp làm số chính thức. Nếu phép tính nội bộ khác số trên hóa đơn, hiển thị chênh lệch để rà soát. Thuế đã xác nhận cập nhật vào dòng **Nợ 1331** tương ứng.

**Hóa đơn bán.** Lấy người mua từ Thông tin giao dịch và tiền hàng từ **chi tiết bán hàng liên kết với tab Xuất vật tư**. Chọn và lưu mã hàng hóa chịu thuế từ danh mục, điền thuế suất tương ứng. Tiền thuế cập nhật vào **Có 33311**. Khi sửa tiền hàng hoặc thuế suất, tính lại tiền thuế và tổng thanh toán của hóa đơn liên quan.

**Phân bổ N:N.** Liên kết ở cấp dòng nguồn và dòng hóa đơn. Một hóa đơn có thể nhận hàng từ nhiều phiếu, một phiếu có thể phân cho nhiều hóa đơn. Hiện số lượng, tiền hàng và thuế đã phân bổ, còn có thể phân bổ. BE kiểm tra phần còn lại khi lưu, kể cả khi hai kế toán đang phân cùng dòng. Lưu lại hoặc gửi lại cùng yêu cầu không nhân đôi phân bổ hay dòng thuế. Truy được theo cả hai chiều giữa hóa đơn và từng phiếu nguồn.

**Làm tròn.** Gom từng nhóm thuế suất bên trong từng hóa đơn. Tính thuế của nhóm, làm tròn đến đơn vị đồng theo HALF_UP rồi phân bổ xuống dòng theo phần dư lớn nhất. Tổng các dòng phải bằng số thuế của nhóm. Với hóa đơn mua đã phát hành, phân bổ theo số thuế chính thức của hóa đơn hợp pháp. Đề xuất dùng thứ tự dòng ổn định để phá hòa khi phần dư bằng nhau.

| Phép thử | Kết quả phải đạt |
|---|---|
| Hóa đơn mua 925.926 đồng, thuế suất 8% | Thuế 74.074, tổng 1.000.000. Hóa đơn, dòng Nợ 1331 và sổ khớp nhau. |
| Hai dòng 10.006 và 10.004 đồng, cùng thuế suất 8% | Thuế nhóm 1.600,8 → 1.601. Phân lần lượt 801 và 800. Mở lại cho cùng kết quả. |
| Tiền hàng nhóm 105 đồng, thuế suất 10% | Thuế 10,5 → 11 đồng theo HALF_UP. |
| Hai thuế suất trên một hóa đơn, hoặc hai hóa đơn cùng thuế suất | Làm tròn riêng theo từng cặp hóa đơn – thuế suất. Sửa một dòng chỉ cập nhật nhóm liên quan. |
| Giá vốn xuất và giá bán khác nhau | Hóa đơn lấy thành tiền bán. Dòng Có 33311 khớp thuế trên hóa đơn bán. |

## 6. Bán hàng chờ phát hành và kỳ đã khóa

Theo dõi riêng **trạng thái ghi sổ kế toán** và **trạng thái phát hành hóa đơn**. Đối với bán hàng chờ phát hành, cho lưu nháp, gửi duyệt, phê duyệt và ghi sổ có điều kiện khi chưa có số hoặc ngày hóa đơn. Khi ghi sổ, nghiệp vụ phải thực tế phát sinh và có đủ căn cứ ghi nhận. Lưu căn cứ hoặc tham chiếu để người duyệt kiểm tra. Nếu thiếu, nêu rõ điều kiện còn thiếu. Ca UAT phải có cả trường hợp đủ và thiếu căn cứ.

Sau ghi sổ, màn theo dõi hiện đồng thời **Đã ghi sổ** và **Chờ phát hành hóa đơn**. Cho lọc theo đơn vị, khách hàng, ngày nghiệp vụ và hạn lập hóa đơn. Bắt buộc theo dõi chứng từ đã ghi sổ chưa phát hành, cảnh báo sắp đến hạn và quá hạn, mở được chứng từ ngay từ danh sách.

Sau phát hành, kế toán thuế hoặc kế toán trưởng có quyền bổ sung mẫu, ký hiệu, số và ngày hóa đơn. Ghi nhật ký người thực hiện, thời điểm, chứng từ và giá trị trước/sau. Cập nhật trạng thái hóa đơn và kết thúc cảnh báo tương ứng. Với kỳ đã khóa, chỉ nhận thay đổi tham chiếu khi số liệu kế toán và thuế đã chốt được giữ nguyên. Nếu thay đổi tiền hàng, tiền thuế hoặc định khoản, thực hiện nghiệp vụ điều chỉnh có liên kết về chứng từ gốc.

## 7. Kế hoạch triển khai và nghiệm thu

Thực hiện refactor BE-00 đến BE-04 ở mục 9 trước. Sau khi đạt kiểm tra tương thích ở mục 10, triển khai phần BE của các đợt dưới đây. Tách kết quả BE khỏi kết quả tích hợp FE và UAT của kế toán. Chỉ đóng cả đợt khi đủ tiêu chí ở cột cuối.

| Đợt | Công việc | Tiêu chí kết thúc |
|---|---|---|
| 1. Bốn lỗi portal | Tạo ca tái hiện trước khi sửa. Ưu tiên B02-DNN và bảo vệ phần nhập tay, sau đó đến tìm NCC và chuyển đơn vị. | L01–L04 đều đạt. Đường bảng cân đối → sổ TK → dòng hạch toán → chứng từ gốc vẫn giữ đúng MST và kỳ khi quay lại. |
| 2. Định danh và cấp số | Kiểm kê các đường phê duyệt, ghi sổ, dữ liệu cũ và kỳ đã khóa. Thực hiện bộ đếm và quy tắc thử lại. | Kiểm thử tách dãy giữa hai MST, hai năm và hai loại phiếu. Thử duyệt đồng thời, hủy nháp, ghi lỗi rồi thử lại, nhập lùi ngày và đánh lại số bằng tài khoản Admin. Đối chiếu số cũ, STT và HDR_ID trước/sau. |
| 3. Nhập liệu và danh mục | Hoàn thiện chọn đối tác, thanh toán, chi tiết 131/331, kho/nhóm và luồng bàn phím trên màn chung. | Kế toán lưu và mở lại được phiếu tiền mặt, ngân hàng, mua nhập kho và bán xuất kho. Thử đối tác hai vai trò, hai tài khoản ngân hàng, vật tư trùng mã và nháp phiên bản cũ. |
| 4. Hóa đơn và thuế | Triển khai nguồn giá bán, phân bổ N:N, tính thuế theo nhóm và cập nhật 1331/33311. | Các phép thử ở mục 5 đều đạt. Kiểm tra nhiều phiếu gộp một hóa đơn, một phiếu chia nhiều hóa đơn, hai người phân cùng dòng và hóa đơn mua hợp pháp lệch phép tính nội bộ. |
| 5. Chờ phát hành và nghiệm thu kế toán | Hoàn thiện điều kiện ghi sổ, phân quyền, theo dõi hạn, nhật ký và xử lý sau khóa kỳ. | Kế toán chạy trọn một vòng mua và một vòng bán. Đối chiếu nháp → duyệt → ghi sổ → báo cáo → phiếu gốc. Thử phát hành sau khóa kỳ bằng tài khoản đúng quyền và sai quyền, kiểm tra số dư, thuế và nhật ký. Thay đổi số liệu phải đi qua điều chỉnh. |

**Môi trường kiểm thử.** Dùng PostgreSQL test riêng có dữ liệu giả. Xác nhận tên DB, host và cổng của tiến trình trước khi chạy migration hoặc suite có ghi. Kiểm tra cả trên trình duyệt và trên dữ liệu đã ghi theo HDR_ID. Lưu bằng chứng UAT gồm phiếu, hóa đơn, dòng hạch toán và số tiền đối chiếu.

**Hai đầu vào nghiệp vụ cần kế toán trưởng cung cấp trước đợt 5**

1. Bộ căn cứ tối thiểu theo từng tình huống bán hàng chờ phát hành và cách ghi nhận tham chiếu để người duyệt kiểm tra.
2. Quy tắc xác định hạn lập hóa đơn theo tình huống và ngưỡng bắt đầu cảnh báo. Các ca UAT phải dùng ngày nghiệp vụ, hạn và kết quả cảnh báo đã được kế toán xác nhận.

## 8. Kiến trúc backend bắt buộc

**Controller → Service → Repository → IDatabaseExecutor → PostgreSQL procedure.** Dữ liệu nghiệp vụ truyền vào và trả về giữa các tầng Java dùng Jackson `JsonNode`. Mọi thao tác đọc và ghi dữ liệu nghiệp vụ đều đi qua procedure, kể cả tra cứu, báo cáo, phân trang, kiểm tra quyền, import, export và tác vụ chạy nền. Quy tắc áp dụng cho toàn bộ BE v2, gồm cả `commerce` và các API cũ.

### 8.1. Tổ chức package và trách nhiệm

Giữ ba package gốc `controller`, `service`, `repository` dưới `org.klkt.klktaccouting`. Trong từng tầng, nhóm theo nghiệp vụ như `purchase`, `portal`, `voucher`, `invoice`, `commerce`. Ví dụ một luồng mua hàng đi qua `controller.purchase.PurchaseController`, `service.purchase.PurchaseService`, `repository.purchase.PurchaseRepository`.

| Thành phần | Trách nhiệm và giới hạn |
|---|---|
| Controller | Nhận HTTP, đọc tham số đường dẫn và JSON, chuyển ngữ cảnh đã xác thực cho Service, trả đúng hợp đồng HTTP hiện hành. Không gọi Controller khác, Repository, JDBC hay executor. |
| Service | Kiểm tra cấu trúc và quy tắc nghiệp vụ, quyền và ngữ cảnh đơn vị/năm, điều phối các bước, quản lý transaction và chuyển lỗi thành kết quả nghiệp vụ. Không chứa SQL, không phụ thuộc Controller hoặc đối tượng HTTP. |
| Repository | Nhận `JsonNode`, chọn tên procedure cố định có schema, truyền tham số qua executor và trả `JsonNode`. Không nhận tên procedure hoặc câu truy vấn từ client. Không phụ thuộc kiểu khai báo trong Controller. |
| Core database | Quản lý kết nối, tạo lệnh `CALL`, bind tham số JDBC, đọc cursor, chuyển kết quả thành JSON. Chỉ tầng này xử lý chi tiết giao tiếp JDBC. |
| PostgreSQL procedure | Truy xuất và cập nhật dữ liệu, thực thi kiểm tra cần khóa dòng hoặc nhìn thấy dữ liệu mới nhất, bảo đảm các ràng buộc toàn vẹn. Định nghĩa procedure và quyền thực thi nằm trong migration có quản lý phiên bản. |

- Không thêm DTO, lớp Request/Response hoặc Java record để bọc dữ liệu nghiệp vụ. Chuyển các hợp đồng kiểu `PurchaseController.Command` và `PurchaseController.Payment` sang JSON khi tách tầng. Dùng `ObjectNode` và `ArrayNode` khi cần tạo hoặc sửa cây JSON.
- Không viết SQL nghiệp vụ trong mã Java, kể cả Repository, enum chứa chuỗi truy vấn, interceptor hay scheduler. Không dùng `JdbcTemplate`, `executeQuery*`, `executeNonQuery` hoặc `SELECT ten_function(...)` làm đường truy cập dữ liệu của ứng dụng. Các tác vụ nền gọi Service. Các kiểm tra cần dữ liệu của interceptor đi qua Service và Repository.
- Procedure là điểm vào duy nhất từ ứng dụng. Với function PostgreSQL đang sử dụng, có thể tái sử dụng nội bộ trong procedure khi chuyển đổi để bảo toàn nghiệp vụ. Việc đổi tên phương thức Java nhưng vẫn gửi SQL trực tiếp không đạt nghiệm thu.

### 8.2. Hợp đồng JSON và procedure

Hiện [IDatabaseExecutor](../src/main/java/org/klkt/klktaccouting/core/database/rdbms/IDatabaseExecutor.java) đã có `executeProcedureToJson`. [CoreRepository](../src/main/java/org/klkt/klktaccouting/repository/CoreRepository.java) đang truyền JSON qua `p_params` và nhận một số kết quả dạng Map. [PostgresExecutor](../src/main/java/org/klkt/klktaccouting/core/database/impl/PostgresExecutor.java) đăng ký cursor ở vị trí cuối. Cần kiểm chứng đường trả JSON trên PostgreSQL test trước khi dùng làm mẫu.

**Đề xuất tương thích với executor hiện tại.** Với procedure mới trả dữ liệu, truyền một tham số `IN p_params text` chứa JSON đã serialize và `INOUT p_result refcursor` ở cuối. PostgreSQL đọc JSON thành `jsonb` để xử lý. Nếu executor cần `Map<String, Object>` để bind tham số, giới hạn Map đó trong phần giao tiếp với executor. Hợp đồng Service và Repository vẫn là `JsonNode` vào, `JsonNode` ra. Với các procedure cũ có output riêng, kiểm thử chuyển đổi kiểu tại biên Repository trước khi thay đường gọi.

Mỗi procedure phải có mô tả đầu vào, đầu ra, trường bắt buộc, kiểu dữ liệu, ý nghĩa của giá trị rỗng, ví dụ hợp lệ và ca lỗi. Phân biệt thiếu trường, JSON null, chuỗi rỗng và số 0. Không tự chuyển dữ liệu tiền thiếu hoặc sai thành 0. Dùng số thập phân chính xác khi tính tiền. Bảo toàn kiểu và độ chính xác mà FE đang nhận, bao gồm số tiền dạng chuỗi, MST và mã có số 0 đầu.

Ngữ cảnh người dùng, MST, năm tài chính và quyền được xác định từ phiên và phạm vi làm việc đã kiểm tra. Service xử lý riêng các trường này trước khi gọi Repository để giá trị client gửi lên không ghi đè phạm vi đã xác thực. Mỗi API giữ đường dẫn, phương thức HTTP, mã trạng thái, mã lỗi, tên trường, cấu trúc object/mảng và cách phân trang đã công bố, trừ thay đổi nghiệp vụ đã chốt.

### 8.3. Transaction và toàn vẹn số liệu

Service mở transaction cho một thao tác nghiệp vụ, bao gồm các lần gọi Repository cùng tham gia. Quy định rollback cho cả lỗi SQL dạng checked exception. Procedure không tự commit giữa chừng. Executor đọc hết cursor trong cùng transaction. Nếu procedure báo lỗi nghiệp vụ qua JSON sau khi đã ghi dữ liệu, Service phải bảo đảm rollback trước khi trả lỗi.

Kiểm tra đồng thời và khóa dữ liệu trong DB đối với cấp số, duyệt, ghi sổ, phân bổ hóa đơn và khóa kỳ. Thử lại cùng yêu cầu sau mất kết nối phải cho đúng một kết quả. Thử gây lỗi giữa các bước tạo đơn vị và nạp danh mục, giữa cập nhật quyền và ghi nhật ký, giữa cấp STT và ghi bút toán. Đối chiếu cả kết quả API và dữ liệu sau rollback.

## 9. Kế hoạch chuyển SQL trong Java sang procedure

| Bước | Phạm vi | Điều kiện nghiệm thu |
|---|---|---|
| BE-00 · Chốt hợp đồng | Lập bảng đối chiếu API hoặc tác vụ → Service → Repository → procedure → dữ liệu đọc/ghi. Ghi rõ phạm vi MST, năm, transaction, mã lỗi và các bên đang gọi. Kiểm chứng `executeProcedureToJson` trên PostgreSQL test bằng procedure có cursor. | Đọc đúng 0, 1 và nhiều dòng, JSON lồng, null, ngày, tiền có độ chính xác cao và lỗi SQL. Kiểm tra riêng cursor trả dữ liệu qua OUT khi JDBC không trả ResultSet trực tiếp. Ghi và rollback được trong transaction của Service. |
| BE-01 · Purchase | Tách PurchaseService, bỏ phụ thuộc Repository vào kiểu của Controller. Chuyển tra phân công, tải màn mua hàng và danh sách thanh toán, lưu, gửi, trả lại, duyệt, ghi sổ, thanh toán sang procedure. | Gọi từ màn mua hàng hiện có. So sánh kết quả cũ/mới, quyền, phiên bản, công nợ 331, thuế 1331, tồn kho, nhật ký và thử lại yêu cầu. |
| BE-02 · Portal | Chuyển lần lượt truy vấn sổ và báo cáo trong PortalController/PortalView, bản làm việc và nháp, đơn vị, quyền, danh mục, số dư, kỳ kế toán, duyệt và ghi sổ, hóa đơn. Bao gồm đường gọi chứng từ cũ từ CoreController. | Tìm kiếm, tổng dòng, thứ tự phân trang, quyền từng MST và năm, truy về chứng từ gốc, kiểm tra xung đột phiên bản và khóa kỳ đều đạt. Đối chiếu số dư và phát sinh trước/sau. |
| BE-03 · Commerce và phần còn lại | Chuyển đơn hàng, thanh toán, cấp gói, vận hành, hàng đợi mail, job, các truy vấn ở Auth, danh mục, bộ kiểm tra phiên và quyền. Thay các chỗ Controller gọi nhau bằng Service dùng chung. | Giữ đúng quyền, phản hồi lỗi, trạng thái và hành vi thử lại. Kiểm tra tác vụ chạy nền bằng dữ liệu giả và dịch vụ tích hợp thử. |
| BE-04 · Kiểm tra toàn bộ | Kiểm tra phụ thuộc giữa các tầng và rà mọi đường thực thi SQL trong mã Java của ứng dụng, bao gồm chuỗi truy vấn tạo động. Đối chiếu danh sách BE-00 với migration, quyền gọi procedure và test của từng luồng. | Mọi truy cập DB nghiệp vụ đều qua procedure. Không còn DTO truyền dữ liệu nghiệp vụ, Controller gọi Controller/Repository, SQL nghiệp vụ trong Java hoặc Repository phụ thuộc tầng trên. |

**Chuyển đổi từng luồng.** Tạo và kiểm thử procedure trước khi chuyển bên gọi. Chạy đối chiếu trên hai bộ dữ liệu giả cùng trạng thái ban đầu để tránh ghi hai lần. Thử nâng cấp từ bản DB cũ và khôi phục phiên bản ứng dụng trước. Chỉ loại bỏ đường cũ sau khi xác nhận các bên sử dụng đã chuyển và có phương án quay lui. Phần SQL định nghĩa procedure, migration và kiểm chứng dữ liệu test nằm ngoài mã Java nghiệp vụ.

## 10. Nhiệm vụ BE từ refactor đến bàn giao

**Kết quả bắt buộc.** FE đang dùng chạy được với BE mới, dữ liệu cũ đọc và ghi tiếp được, có thể khởi động lại BE cũ trên DB đã nâng cấp mà vẫn giữ các giao dịch vừa phát sinh. Agent BE chịu trách nhiệm từ mã nguồn, procedure, migration, kiểm thử đến đối soát và bàn giao local. Giữ nguyên repo FE, kể cả cấu hình và test. Không commit, push, deploy hoặc chạy trên DB thật trong nhiệm vụ này.

### 10.1. Ghi nhận bản gốc trước khi thay đổi

- Kiểm tra Git của cả hai repo, lưu SHA và mô tả phần chưa commit ảnh hưởng tới hành vi. Giữ bản BE cũ chạy lại được bằng JAR hoặc checkout riêng. Kiểm tra các quy tắc và spec đang có ở workspace vì chúng có thể chưa nằm trong commit. Không reset thay đổi của đồng đội.
- Dùng JDK 17. Dựng hai môi trường PostgreSQL cô lập A và B từ cùng dữ liệu giả, có ít nhất hai MST, hai năm, nhiều vai trò, kỳ mở/khóa và dữ liệu nháp cũ. Dùng hai instance hoặc phục hồi tuần tự trên DB test riêng nếu ca thử yêu cầu đúng tên DB. Tách mail, thanh toán và tác vụ nền khỏi dịch vụ thật. Không gửi cùng một nghiệp vụ ghi hai lần vào chung DB.
- Xác minh host, cổng, tên DB thực tế của Spring, các kết nối test và trình duyệt trước khi chạy. Kiểm tra riêng `KLKT_V2_DB_*`, `TB_TEST_*` và `PG*` của E2E. [ScratchDatabaseTest](../src/test/java/org/klkt/klktaccouting/portal/ScratchDatabaseTest.java) chỉ bật khi `TB_TEST_JDBC_URL` kết thúc bằng `/trustbook_test`. Ghi cả số test bị bỏ qua và lý do. Các test Spring khác có thể dùng cấu hình ứng dụng. Không lưu mật khẩu, cookie, token hoặc dữ liệu thật vào bằng chứng.
- Chạy BE gốc với FE gốc trên A. Ghi từng API, job và tích hợp vào bảng BE-00. Mỗi dòng cần có bên gọi, method/path, quyền và ngữ cảnh, request hợp lệ/lỗi, response, tác động DB và tác vụ ngoài, Service → Repository → procedure đích, migration, mã test và kết quả trước/sau. Ghi cả API ít dùng, import/export, webhook, kiểm tra phiên và quyền. Chỉ rõ luồng có sẵn lỗi hoặc chưa chạy được.
- Dùng test có thể chạy lại để so sánh HTTP status, mã nghiệp vụ, header, cookie, JSON, dữ liệu tải xuống, phân trang và thứ tự. Giữ chính xác null, trường vắng, kiểu tiền, ngày, MST và mã có số 0 đầu. Với ID hoặc thời gian sinh tự động, ghi rõ quy tắc đối chiếu và kiểm tra liên kết tương ứng. Dựa vào [request.js](../../klkt-accouting-web-v2/src/utils/request.js) để kiểm tra phiên HttpOnly, `X-TrustBook-Session`, `X-Portal-Unit`, `X-Portal-Year` và phản hồi `403 unit_access_revoked`.

### 10.2. Điều kiện chuyển bước và quay lui

1. Với từng luồng ở mục 9, tạo test trước khi thay. Tạo migration theo hướng bổ sung, giữ chữ ký và dữ liệu mà BE cũ cần. Đăng ký đúng thứ tự trong [danh sách migration](../deploy/render/apply-migrations.py) và [quyền thực thi](../src/main/resources/db/grants.sql) khi áp dụng. Thử tạo DB mới, nâng cấp DB cũ và chạy lại theo quy trình dự án bằng tài khoản ứng dụng có đúng quyền. Giữ nguyên các đối tượng DB cũ cần cho quay lui.
2. Chuyển từng luồng sang kiến trúc mục 8. So sánh cùng kịch bản trên A và B. Đối chiếu cả phản hồi lẫn trạng thái sau giao dịch bằng kết nối độc lập, gồm số chứng từ, STT, HDR_ID, Nợ/Có, công nợ, tồn kho, thuế, quyền, phiên bản, audit và số lần phát sinh tác vụ. Thử gửi lại, ghi đồng thời, lỗi giữa chừng và mất phản hồi sau commit. Sai khác chưa giải thích phải được xử lý trước khi đóng luồng.
3. Sau mỗi nhóm, chạy test liên quan và `java tools/ArchitectureCheck.java --base <SHA_BE_gốc>` tại BE. Đến BE-04 chạy thêm `java tools/ArchitectureCheck.java --all`, `python tools/test_architecture.py`, `mvn package` trên môi trường test và rà tay toàn bộ bảng BE-00. Ghi kết quả từng lệnh. Không bỏ test, nới quy tắc hoặc đổi mốc so sánh để lấy kết quả đạt.
4. Chạy **cùng bản FE** qua bốn tình huống dưới đây. Chuyển đích bằng tiến trình local hoặc cùng địa chỉ BE ở các lượt chạy nối tiếp. Giữ nguyên source FE. Dùng [E2E tài khoản](../../klkt-accouting-web-v2/tests/e2e/account-lookup.cjs) và kiểm thử trình duyệt các luồng còn lại. Ghi phiên bản, dữ liệu, bước thử và kết quả thực tế.

| Lượt | Cấu hình local | Bằng chứng cần có |
|---|---|---|
| A | BE gốc + DB trước nâng cấp | Kết quả chuẩn và các lỗi đã có, gồm L01–L04 nếu tái hiện được. |
| B1 | BE gốc + DB đã nâng cấp | BE gốc khởi động, đọc được dữ liệu và tiếp tục ghi. Dùng bản sao riêng cho phép thử ghi để giữ cùng điểm xuất phát cho B2. |
| B2 | BE refactor + DB đã nâng cấp | Hợp đồng và số liệu tương đương A. Không thêm lỗi giao diện, lỗi quyền, timeout hoặc giao dịch trùng. |
| B3 | Dừng BE mới, chạy lại BE gốc trên chính DB của B2 | Giữ nguyên dữ liệu B2. Mở lại nháp, tìm chứng từ đã ghi, đối chiếu sổ và tạo giao dịch kế tiếp. Kiểm tra số không trùng, quyền và nhật ký. |

**Luồng bắt buộc trên trình duyệt.** Đăng nhập → chọn đơn vị/năm → tổng quan → tra danh mục, tìm kiếm và phân trang → lưu/mở nháp → gửi/trả/duyệt/ghi sổ → báo cáo → sổ tài khoản → chứng từ gốc. Thử mua nhập kho và thanh toán, chuyển đơn vị hết quyền, kỳ khóa, import/export và các màn commerce có đường gọi thay đổi. Dùng dịch vụ giả cho thư và thanh toán. Với chức năng không có giao diện, kiểm tra qua API hoặc job và đối chiếu DB.

**Kết thúc BE-04** khi đã kiểm đủ đường gọi, không còn vi phạm kiến trúc nghiệp vụ hoặc sai khác ngoài dự kiến, có kết quả B1–B3 và bản BE refactor có thể chạy lại độc lập. Lưu mốc này trước khi thêm nghiệp vụ. Nếu có sai lệch, dừng chuyển luồng bị ảnh hưởng, khôi phục bản ứng dụng an toàn trên môi trường thử, sửa nguyên nhân và chạy lại. Không phục hồi đè dữ liệu mới để chứng minh quay lui.

### 10.3. Phần BE của đặc tả nghiệp vụ

Sau khi BE-04 đạt, tiếp tục các mã bên dưới. Viết test cho hành vi mới riêng với test tương thích. Duy trì API cũ cho FE hiện tại. Khi thay đổi có thể phá hợp đồng, dùng API có phiên bản hoặc cơ chế kích hoạt phía server mặc định tắt, kiểm tra cả chế độ cũ và mới. Với quy tắc dùng chung như cấp số, kiểm tra cả trường hợp hai đường gọi cùng ghi. Nếu chưa bảo đảm tính toàn vẹn khi cùng chạy, giữ chức năng mới chưa kích hoạt và ghi điều kiện chuyển đổi. Không cho client bỏ qua kiểm tra quyền hoặc kỳ khóa.

| Mã | Trạng thái | Đầu ra cần bàn giao |
|---|---|---|
| BE-NV1 | Hoàn thành sau UAT và triển khai Aiven/Render (BE `5940578`, FE `93b0489`, PORTAL_REV `22cc2d91`) | Truy nguyên L01–L04 đến API. Sửa phần lỗi thuộc BE bằng test riêng. Với lỗi thuần giao diện, cung cấp request/response tối thiểu và bước tái hiện cho FE. |
| BE-NV2 | Hoàn thành | [B2](features/FEAT-VOUCHER-NUM-01/PLAN.md) · BE PR #5 4599515, FE PR #3 264e581, Render PORTAL_REV PR #6 46236f57 đã merge. Local và Aiven UAT đạt (14/12/2026). Bộ đếm và ràng buộc mục 2 cho hai đường duyệt/ghi sổ. Kiểm kê và bảo toàn số lịch sử, thử cạnh tranh và thử lại. |
| BE-NV3 | Hoàn thành sau UAT, đã áp Aiven · test tích hợp DB chưa chạy | [B3](features/FEAT-VOUCHER-DATA-01/PLAN.md) · BE PR #7 `d2b00a28` (`impl_commit` `4588f0fc`), FE PR #4 `805ce395` (`b7311683`), PORTAL_REV PR #8 `8ff2e27b`. Antigravity review vòng 1 `approved` cho cả hai PR. BE: ArchitectureCheck 0 vi phạm, 25/25 test không cần DB. FE: 526/526 test, build đạt. PO xác nhận UAT local, Aiven đã áp migration và kiểm tra bảng, cột, quyền (14/12/2026). Còn `VoucherDataDatabaseTests` chưa chạy trên DB cô lập. Hợp đồng nháp, đối tác, thanh toán, chi tiết tài khoản, kho/nhóm, giá bán và kiểm tra khi chuyển trạng thái theo mục 3–4. Đọc lại được nháp cũ. |
| BE-NV4 | Chưa bắt đầu · nguồn dòng BE-NV3 đã có | Liên kết N:N, kiểm soát phần còn lại, thuế theo nhóm, cập nhật 1331/33311, chạy các phép thử mục 5 và đối chiếu sổ. |
| BE-NV5 | Chờ hai đầu vào mục 7 cho phần điều kiện và hạn | Thực hiện phần đã chốt ở mục 6 về trạng thái độc lập, phân quyền, audit, kỳ khóa và điều chỉnh. Ghi rõ phần chờ kế toán trưởng. Không tự đặt căn cứ, ngày hạn hoặc ngưỡng cảnh báo. |

Sau các thay đổi nghiệp vụ, chạy lại kiểm thử hợp đồng cũ, trình duyệt và quay lui trên trạng thái DB cuối. Với dữ liệu chỉ luồng mới tạo được, ghi rõ khả năng đọc lại và xử lý tiếp khi quay lui. Chưa kích hoạt luồng có nguy cơ mất dữ liệu, sai sổ hoặc cấp trùng số.

### 10.4. Bàn giao và trạng thái

Sau mỗi mốc, cập nhật bảng đầu tài liệu, trạng thái mã con và nhật ký. Đính kèm đường dẫn tới bảng hợp đồng, test, migration theo thứ tự, kết quả đối soát, cách chạy lại local và các bước quay lui đã thử. Với FE, cung cấp ví dụ JSON thành công/lỗi bằng dữ liệu giả, API nào được dùng ngay, phần nào cần đổi giao diện và phần nào đang chờ xác nhận.

Tự tiếp tục phần độc lập nếu có vướng mắc. Khi thiếu bằng chứng, ghi **Chờ kiểm thử** và nêu cách tái hiện. Khi chỉ còn phần giao diện hoặc nghiệm thu kế toán, ghi **BE đã kiểm thử · Chờ FE/UAT** cho đúng mã. Chỉ đóng toàn bộ spec khi đạt các tiêu chí nghiệp vụ ở mục 7.
