# Báo cáo Review Độc lập — Refactor Backend TrustBook Cloud v2

- **Người thực hiện:** Antigravity (Principal Backend Engineer & Software Architect — Review độc lập)
- **Ngày thực hiện:** 12/12/2026
- **Workspace:** `D:\Personal\Projects\2025\qn`
- **Nhánh đối chiếu:** `feature/trustbook-commerce`
- **Mốc gốc (Baseline):**
  - BE (`klktaccouting-v2`): `63ff61a95f2189a2bce24e2bad76c8ae7ff41b23` (toàn bộ thay đổi refactor hiện chưa commit)
  - FE (`klkt-accouting-web-v2`): `a63d80b9a3d34d8b14fe0319de3e14b9eb326700` (nguyên bản, chỉ thêm `AGENTS.md` và `CLAUDE.md` untracked)
- **Phạm vi & phương pháp:** Kiểm toán độc lập chỉ đọc 100% mã nguồn Java (188 file production, 38 file test Java, 31 file test/fixture Node/SQL/PS1), toàn bộ 38 migration SQL mới (383 procedure), `grants.sql`, `deploy/render/*`, đối chiếu từng luồng với baseline `63ff61a`, kiểm tra chỉ đọc PostgreSQL local `localhost:5433/qn_acc` (`default_transaction_read_only=on`), chạy kiểm chứng tĩnh `ArchitectureCheck` và `test_architecture.py`, đối chiếu hợp đồng gọi API từ FE `klkt-accouting-web-v2`. Không sửa mã nguồn, không ghi DB, không đọc báo cáo của agent review khác.

---

## Tóm tắt Điều hành (Executive Summary)

### Kết luận nhanh

| Hạng mục quyết định | Phán quyết |
|---|---|
| **Chấp nhận kết quả refactor hiện tại để merge/đóng?** | **KHÔNG — Chấp nhận có điều kiện (Conditional Hold).** Kiến trúc đích và quy mô chuyển đổi 383 procedure là ấn tượng, nhất quán và thậm chí cải thiện tính nguyên tử ở một số luồng so với baseline. Tuy nhiên, còn **2 lỗi Critical** và **9 lỗi High** phát sinh/trầm trọng hóa bởi refactor cùng khoảng trống kiểm thử lớn chưa đạt tiêu chí nghiệm thu. |
| **BE-04 có được phép đóng không?** | **KHÔNG.** Chưa đạt cổng tương thích mục 9 và mục 10.2: còn các hồi quy nghiêm trọng (`TBLCK` → HTTP 500, `V0403` → HTTP 500, vòng lặp poison-pill hàng đợi mail, cắt vi giây `workspace.ends`, deadlock AB-BA phân quyền, `metadata_write_v1` lỗi `42501` dưới `app_role`), 26 procedure mới (2 migration) chưa từng chạy trên DB thật, chỉ 51/198 tuyến có bằng chứng HTTP B2 và 10/198 tuyến ở B3. |
| **Có thể chuyển sang BE-NV1 không?** | **CHƯA.** Phải khắc phục nhóm lỗi P0/P1 và bổ sung bằng chứng bắt buộc của BE-04 trước khi mở BE-NV1 để không xây nghiệp vụ mới trên nền xử lý lỗi `TBLCK`, `PostgresExecutor` và `grants.sql` còn khuyết tật. |

### Bảng kiểm chứng độc lập các chỉ số định lượng

| Chỉ số | Báo cáo của Codex | Kiểm chứng độc lập của Antigravity | Nhận xét |
|---|---|---|---|
| `ArchitectureCheck` mặc định / `--base 63ff61a` | 172 file, 0 vi phạm | **Khớp:** 172 file, 0 vi phạm (exit 0) | Đạt kiểm tra cú pháp, nhưng có điểm lách tĩnh (xem `AG-14`). |
| `ArchitectureCheck --all` | 188 file, 0 vi phạm | **Khớp:** 188 file, 0 vi phạm (exit 0) | Không còn package phẳng cũ (`portal/`, `commerce/`, `purchase/`). |
| `python tools/test_architecture.py` | 3/3 đạt | **Khớp:** 3/3 đạt (exit 0) | Bộ harness hoạt động ổn định. |
| Số tuyến HTTP (`RouteContractTests`) | 198 route khớp `63ff61a` | **Khớp:** 198/198 route + 4 `@Scheduled` job khớp cấu trúc | Đường dẫn & selector giữ nguyên; khác biệt nằm ở lỗi runtime/status/payload. |
| Số migration mới & procedure mới | 38 file, 383 procedure mới | **Khớp:** 38 `*-v1.sql` trong `apply-migrations.py`, **383/383** `CREATE OR REPLACE PROCEDURE`, **383/383** `REVOKE FROM PUBLIC`, **383/383** có trong `grants.sql` và Java repo | Tuy nhiên `grants.sql` có `COMMIT;` ở dòng 69 khiến 344/383 `GRANT` chạy ngoài transaction (`AG-17`), và `app_role` thiếu `DELETE` trên `public.*` (`AG-06`). |
| Kiểm tra chỉ đọc `qn_acc:5433` | 383 procedure mới + 16 public | **Khớp:** PostgreSQL 18.4 (`ro=on`), `commerce`: 295, `portal_v2`: 84, `purchase`: 4, `public`: 16 (tổng 399; `product-v5` chưa chạy trên `qn_acc`), 23 trigger, tất cả 383 proc có chữ ký chuẩn `(IN p_params text, INOUT p_result refcursor)`, `SECURITY INVOKER`, không có `SET search_path` | Lưu ý `qn_acc` vẫn còn 4 procedure `public` mà `product-v5.sql` (SEC SP-1) quy định xóa. |
| Thay đổi trên bộ test cũ (`git diff -- src/test/`) | Không nêu làm yếu test | **Khớp (tích cực):** 0 `@Test` bị xóa/vô hiệu hóa; 5 file di chuyển giữ nguyên số test/assert; 3 file tăng số assert | Chất lượng giữ test cũ tốt; vấn đề nằm ở độ phủ test mới và quyền chạy DB owner (`AG-02`, `AG-10`). |
| Độ phủ HTTP `be-http-evidence.md` | 51/198 tuyến ở B2 | **Khớp và đáng lo ngại:** B2 chỉ **51/198 (25,8%)**, **0/105 tuyến Commerce**, B3 chỉ **10/198 (5,1%)**, **26 procedure mới (2 migration) chưa từng chạy DB thật** | Không đủ điều kiện đóng BE-04. |

---

## Phần 1 — Đánh giá Tổng thể theo 6 Trục Kiến trúc & Nghiệp vụ

### 1.1. Kiến trúc (`Controller → Service → Repository → IDatabaseExecutor → PostgreSQL Procedure`)
- **Điểm mạnh:**
  - Phân tách package theo tầng (`controller.*`, `service.*`, `repository.*`) nhất quán trên toàn bộ 188 file production; loại bỏ hoàn toàn các package phẳng cũ (`commerce/`, `portal/`, `purchase/`) và mọi truy vấn `JdbcTemplate` / SQL trực tiếp trong Java.
  - Hạ tầng transaction qua `BusinessDatabaseConfiguration` (`TransactionAwareDataSourceProxy`) kết nối chính xác `PostgresExecutor.executeProcedureToJson` với `@Transactional(rollbackFor = SQLException.class)` tại tầng Service, đảm bảo các khóa `FOR UPDATE`/`FOR SHARE` và `pg_advisory_xact_lock` giữ nguyên trên cùng kết nối vật lý qua nhiều lời gọi Repository.
  - Không phát hiện lỗi self-invocation `@Transactional` trong các Service có annotation mức method (`CashDeskService`, `ConsoleService`, `ExportService`, `OperationsMailService`, `SignupService`, `RegistrationService → RegistrationTransactions`, `OpeningService → EnrollmentService`).
- **Điểm yếu & lách quy tắc kiểm tra tĩnh:**
  - **Tiêm lỗi HTTP bằng `SQLException` giả tại Service** (`MetadataService`, `VoucherService`, `PaymentService`, `ApprovalService`, `InvitationService`, `StaffService`, `ExportService`, `RegistrationTransactions`) để tránh vi phạm rule `HTTP` của `ArchitectureCheck`, sau đó bắt tại `@ExceptionHandler(SQLException.class)` cục bộ (`VoucherErrors`, `KLKTCateController`, `CommerceErrors`). Chính thiết kế này gây ra **chuỗi hồi quy Critical/High** khi re-throw `SQLException` khác (như `TBLCK`) làm gãy fallback về `GlobalExceptionHandler` (`AG-01`, `AG-03`, `AG-12`).
  - **Lách rule `JSON` của `ArchitectureCheck`:** `AuthController.login`, `CateController`, `CoreController.list` dùng kiểu trả về `ResponseEntity<?>` để trả `Map.of(...)` mà không bị regex của `ArchitectureCheck` bắt (`AG-14`).
  - **Rò rỉ ngữ cảnh Web vào Service:** `ExportService` tiêm trực tiếp `@RequestScope BookArchive` (gói `web.export`) nắm giữ `ZipOutputStream` của `HttpServletResponse`, trộn luồng HTTP I/O vào bên trong transaction `REPEATABLE READ` (`AG-05`).
  - **Khuyết tật tại `PostgresExecutor.readCursor`:** `new StdDateFormat().format(timestamp)` cắt mất vi giây của `timestamptz` và `AbstractDatabaseExecutor.objectMapper` lược bỏ số `0` sau dấu thập phân của `BigDecimal`, buộc nhiều procedure phải viết workaround `to_char(..., 'US')` không đồng đều (`AG-07`, `AG-08`).

### 1.2. Bảo toàn nghiệp vụ & Hợp đồng FE
- Cấu trúc 198 route, cơ chế cookie `HttpOnly` + `X-TrustBook-Session: 1`, `Cache-Control: no-store`, header `X-Portal-Unit` / `X-Portal-Year`, khóa tích hợp `X-Invoice-Key` / `X-Settlement-Key` / `X-Enrollment-Key`, và các mã lỗi đặc thù FE (`unit_access_revoked`, `staff_code`, `Session ended`) đều được bảo toàn.
- `Purchase` (C001–C004), `AccountLookup` (C134–C135), `Workspace` (C194–C196), `PortalRead` (C163, C197), `PortalActions` (C154, C156, C160, C167, C184–C187) có độ tương thích cao với baseline.
- Tuy nhiên có **hồi quy hành vi rõ rệt** ở: xử lý lỗi khóa kỳ `TBLCK` (`AG-01`), lỗi `V0403` mở/khóa số dư đầu kỳ (`AG-03`), lỗi JSON `/api/cate/**` (`AG-12`), cắt vi giây `workspace.ends` làm sinh thông báo/mail gia hạn trùng (`AG-07`), sắp xếp `NULLS FIRST` và ghép chuỗi `NULL` ở `notice_list_v1` (`AG-11`), từ chối số thập phân có số 0 cuối như `15000000.000` ở `OpeningService` (`AG-08`), đảo thứ tự kiểm tra file trước kiểm tra quyền ở 4 endpoint upload (`AG-09`), và `ClassCastException` khi gửi JSON không phải object vào `/api/dm/*`, `/api/core/*` (`AG-16`).

### 1.3. Toàn vẹn dữ liệu, Transaction, Concurrency & Kế toán
- **Cải thiện tích cực so với baseline:** `unit_create_v1`, `onboarding_seed_v1`, `unit_role_v1`, `membership_transfer_v1` đã gom nhiều thao tác ghi rời rạc trước đây về cùng một transaction có khóa; `InvoiceReceiptService.receiveFromConnection` giữ đúng tính nguyên tử giữa chèn hộp thư và tăng bộ đếm.
- **Lỗ hổng toàn vẹn dữ liệu & đồng thời mới/nghiêm trọng:**
  - **Poison-pill hàng đợi mail (`AG-02`):** Một dòng lỗi UUID trong `commerce.mail_outbox` làm abort transaction PostgreSQL (`25P02`) + Spring đánh dấu `rollbackOnly` khi `MailModels.row` nuốt ngoại lệ, khiến toàn bộ hàng đợi mail bị kẹt vĩnh viễn.
  - **Deadlock AB-BA phân quyền đơn vị (`AG-04`):** `unit_role_v1` khóa `pg_advisory_xact_lock` rồi khóa actor `FOR SHARE` → target `FOR UPDATE`, trong khi `membership_leave_v1` và `membership_transfer_v1` không lấy advisory lock và khóa toàn bộ `unit_access ORDER BY user_id FOR UPDATE`.
  - **Thiếu kiểm tra lại điều kiện bất biến dưới khóa (`AG-13`):** `membership_transfer_v1` không kiểm tra lại `dest` còn là `accountant` hay `who` là `owner`/`home` dưới `FOR UPDATE` (có thể cấp lại quyền `manager` cho người vừa bị thu hồi); `CashDeskService.record` đọc `orders` trước khi gọi `lockid` (`FOR UPDATE`).
  - **Rollback bộ đếm rate-limit (`AG-15`):** `RateService.hit` dùng `Propagation.REQUIRED` thay vì `REQUIRES_NEW`, làm các lần đếm `code-ip` hoặc `claim` bị rollback mỗi khi bước kiểm tra sau ném lỗi `TB429`/`TB400`/`TB409`.
  - **Kế toán & làm tròn `BigDecimal`:** Luồng Purchase hiện giữ nguyên hành vi cũ (làm tròn thuế theo dòng, cấp số khi lưu nháp, `stt_gs` trống) đúng yêu cầu bảo toàn BE-01..04; tuy nhiên `JsonNodeConfiguration` (`STRIP_TRAILING_BIGDECIMAL_ZEROES = false`) tương tác sai với `OpeningService` (`x.scale() > 2` không gọi `stripTrailingZeros()`) và `PostgresExecutor` (`STRIP_TRAILING_BIGDECIMAL_ZEROES = true`).

### 1.4. PostgreSQL (38 Migration, 383 Procedure, Quyền, Hiệu năng, Nâng cấp & Quay lui)
- **Tích cực:** 100% 38 file mới mang tính bổ sung thuần túy (chỉ `CREATE OR REPLACE PROCEDURE` + `REVOKE EXECUTE ... FROM PUBLIC`), không sửa cấu trúc bảng/cột/trigger/constraint hiện hữu, chạy lặp idempotent và an toàn cho kịch bản quay lui ứng dụng (B1/B3). Kiểm tra tĩnh 74 bảng trên `portal_v2`/`purchase`/`commerce` cho thấy 0 sai tên cột ở `INSERT`/`UPDATE`, 0 vi phạm quy tắc bảng append-only/no-delete. Không phát hiện lỗ hổng SQL Injection trong các procedure dùng `EXECUTE format(...)` (`portal-read-v1.sql`, `portal-metadata-v1.sql`, `commerce-book-v1.sql`).
- **Khuyết tật cần sửa:**
  - `portal_v2.metadata_write_v1` chạy `SECURITY INVOKER` nhưng `grants.sql` không cấp `DELETE` trên bất kỳ bảng `public.*` nào và chỉ cấp `INSERT, UPDATE` trên 18 bảng (`AG-06`).
  - `grants.sql` có `COMMIT;` ở dòng 69 bỏ rơi 344/383 `GRANT EXECUTE` ngoài transaction (`AG-17`).
  - `commerce.book_export_v1` dùng phân trang `ctid > after_row ORDER BY ctid LIMIT 500` không có index (độ phức tạp $O(N^2/500)$) bên trong transaction `REPEATABLE READ` mở suốt quá trình truyền ZIP qua mạng (`AG-05`).
  - Không có `SET search_path` trên toàn bộ 383 procedure và chưa có script `db/rollback/` để gỡ sạch 38 migration khi cần (`AG-19`).
  - Lỗi PL/pgSQL ở `portal-notices-v1.sql` (`NULLS FIRST` & `NULL` concat), `portal-metadata-v1.sql` (`column_searchs`/`column_primarys` rỗng hoặc ngoài `columns`), `portal-review-v1.sql` (`jsonb_array_elements` vỡ khi `invoiceIn`/`invoiceOut` là JSON `null`).

### 1.5. Chất lượng Kiểm thử & Ma trận A / B1 / B2 / B3
- Bộ test Java cũ được giữ trung thực (không bỏ test, không nới assertion).
- **Tuy nhiên bằng chứng hiện tại còn khoảng trống nghiêm trọng không cho phép đóng BE-04:**
  1. **Tất cả 14 lớp `@ScratchDatabaseTest` (58 test tích hợp DB thật) đều chạy bằng quyền DB owner**, không chạy dưới `app_role` (`tb_app`), che khuất lỗi phân quyền như `AG-06` (`AG-10`).
  2. **2 migration mới hoàn toàn chưa có bất kỳ kiểm thử DB thật nào (26 procedure):** `commerce-registration-v1.sql` (13 procedure) và `commerce-provider-v1.sql` (13 procedure — chỉ mock 2 test ở `ProviderRulesTests`).
  3. **Độ phủ HTTP thấp:** B2 chỉ đo **51/198 tuyến (25,8%)** qua Node (0/105 tuyến Commerce, 0/11 `/api/cate/*`, 0/7 `/api/account/*`, 0/6 `/api/portal/opening/*`); B3 quay lui chỉ đo **10/198 tuyến (5,1%)**; **5 script `.mjs` đã viết (`access`, `avatar`, `catalog-import`, `opening`, `profile`) chưa được nối vào `compatibility-round.ps1`**.
  4. **Các nhánh xác thực & phiên cốt lõi chưa được chứng minh E2E:** `C008` đổi mật khẩu, `C011` kết thúc phiên, `C013` đăng xuất, `C014` refresh token, `C132/C133` đường ghi trực tiếp không qua duyệt, `C140/C142–C146` đường ghi danh mục cũ, và chưa kiểm tra cạnh tranh đa worker cho 4 job `@Scheduled`.
  5. **Chênh lệch digest thô giữa các clone độc lập** ở `Notices`, `Periods`, `Portal`, `Units` vẫn chưa được cô lập hoàn toàn theo ghi nhận tại `be-compatibility.md:239`.

### 1.6. Mức độ sẵn sàng cho BE-NV1 – BE-NV5
*(Tuân thủ ràng buộc: không tự quyết định hai vấn đề nghiệp vụ đang chờ kế toán trưởng tại mục 7.)*

| Mã | Mức độ sẵn sàng | Đánh giá kỹ thuật & điều kiện tiên quyết |
|---|---|---|
| **BE-NV1** (L01–L04) | **Chờ đóng BE-04; nguyên nhân gốc đã rõ** | • **L01 (thuần FE):** `Reports.vue:19,124-125` và `report-values.js:38-53` không tính lại chỉ tiêu tổng hợp sau `mapLine()` / `@input` và không kiểm tra lệch công thức khi `open()`. BE chỉ lưu JSON `details`.<br>• **L02 (thuần FE):** `Reports.vue:5-7,132` gắn `@change="newSheet"` xóa trắng `this.sheet = null`, bỏ qua `confirmLeave()` và chưa có 3 lựa chọn (Ở lại / Lưu rồi chuyển / Bỏ thay đổi).<br>• **L03 (FE + BE `public.sp_cate_search`):** FE `dm-nha-cungcap/index.vue:146-154` gửi cùng từ khóa vào `mst`, `mst_kh_ncc`, `ten_congty`, nhưng nhánh đối tác của `public.sp_cate_search` gốc chỉ lọc MST. BE cần procedure phiên bản hóa lọc `mst_kh_ncc OR ten_congty` + đếm tổng đồng nhất; FE cần reset `page=1`.<br>• **L04 (BE + FE):** `portal_v2.units_v1` (`portal-actions-v1.sql:3-17`) chưa join `commerce.workspace` để trả trạng thái `expired/archived/read_only/reason`; `SubscriptionAccess.java:28` trả 403 trơn chưa có mã lỗi cấu trúc để FE `Units.vue`/`request.js` giữ nguyên đơn vị đang làm việc. |
| **BE-NV2** (Định danh & cấp số) | **Chặn bởi BE-04 + kiểm kê dữ liệu cũ** | Hai luồng ghi sổ hiện dùng hai cơ chế tách rời: `purchase.receipt` (`purchase-workflow.sql:25,43,63`) cấp số ngay khi lưu nháp (`PN-n`, `PN||header_seq`) và `portal_v2.post_voucher` (`uat-workflow.sql:84-87`) dùng `purchase.header_seq` chung (`TBV{seq}`), cả hai đều để `stt_gs` trống. Cần kiểm kê dữ liệu `tblchungtu_hdr` hiện hữu, thiết kế bảng bộ đếm tách `(mst, nam, loai_phieu)` lúc duyệt và `(mst, nam)` lúc ghi sổ có khóa cạnh tranh & idempotency. |
| **BE-NV3** (Đối tác, thanh toán, 131/331, kho/giá bán) | **Chặn bởi BE-04** | `portal_v2.post_voucher` hiện thiếu: (a) bảng lưu nhiều cặp STK–ngân hàng theo `(mst, partner_mst)` dùng chung mua/bán, (b) khóa phương thức thanh toán `Tiền mặt` phía BE cho phiếu thu/chi tiền mặt, (c) kiểm tra bắt buộc chi tiết 131/331 và tổ hợp kho–nhóm–vật tư đúng đơn vị trước khi ghi sổ, (d) trường `don_gia_ban`/`thanh_tien_ban` độc lập giá vốn xuất kho. |
| **BE-NV4** (Phân bổ N:N & thuế HALF_UP theo nhóm) | **Chặn bởi BE-NV3** | `purchase-workflow.sql:70-71` đang làm tròn thuế **từng dòng** và liên kết 1:1 với 1 hóa đơn trong `purchase.receipt.body`. Cần bảng liên kết dòng phiếu–dòng hóa đơn N:N, khóa dòng chống phân bổ vượt phần còn lại khi đồng thời, và bộ tính thuế gom nhóm `(hoa_don, thue_suat)` làm tròn `HALF_UP` phân bổ theo phần dư lớn nhất. |
| **BE-NV5** (Bán hàng chờ phát hành & kỳ khóa) | **Chặn bởi BE-04 + 2 quyết định Kế toán trưởng (mục 7)** | `product-v4.sql` `period_guard` đang chặn toàn bộ cập nhật `tblchungtu_hdr` trong kỳ khóa. Cần tách `accounting_state` và `invoice_state`, bổ sung audit cập nhật tham chiếu hóa đơn sau khóa kỳ không đổi số liệu kế toán. **Không tự ấn định** (1) bộ căn cứ tối thiểu theo từng tình huống và (2) quy tắc hạn lập hóa đơn & ngưỡng cảnh báo — tiếp tục chờ Kế toán trưởng xác nhận. |

---

## Phần 2 — Danh mục Phát hiện Chi tiết

### Nhóm A — Lỗi Phát sinh / Trầm trọng hóa do Codex Refactor

---

#### `AG-01` · Mức độ: **Critical** · Phân loại: **Lỗi phát sinh do Codex refactor**
**`VoucherErrors` (`@Order(0)`) và `KLKTCateController` ném lại `SQLException` (`TBLCK`), bỏ qua `GlobalExceptionHandler` và biến lỗi khóa kỳ/đầu kỳ HTTP 409 thành HTTP 500**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/controller/voucher/VoucherErrors.java:13-32`
  - `src/main/java/org/klkt/klktaccouting/controller/catalog/KLKTCateController.java:36-46`
  - `src/main/java/org/klkt/klktaccouting/controller/voucher/CoreController.java:34-38`
  - `src/main/java/org/klkt/klktaccouting/controller/voucher/VoucherReview.java:55-59`
  - `src/main/java/org/klkt/klktaccouting/exception/GlobalExceptionHandler.java:51-72`
  - `src/main/resources/db/product-v4.sql:25-45,107-123`
- **Bằng chứng:**
  ```java
  // VoucherErrors.java:21-29
  @ExceptionHandler(SQLException.class)
  public ResponseEntity<JsonNode> database(SQLException error) throws SQLException {
      int status = switch (java.util.Objects.toString(error.getSQLState(),"")) {
          case "V0400" -> 400; case "V0403" -> 403; case "V0404" -> 404; case "V0409" -> 409;
          default -> throw error;
      };
  ```
  Tương tự tại `KLKTCateController.java:39-44` (`default -> throw error;`). Trong Spring MVC (`ExceptionHandlerExceptionResolver.doResolveHandlerMethodException`), khi một `@ExceptionHandler` đã khớp và ném ngoại lệ ra ngoài, Spring **không chuyển tiếp** sang `@RestControllerAdvice` khác (`GlobalExceptionHandler`) mà hủy phân giải và đẩy thẳng ra container `/error` (**HTTP 500**).
- **Hành vi trước và sau refactor:**
  - *Trước (`63ff61a`):* `CoreController`, `VoucherReview` và `KLKTCateController` không có `@ExceptionHandler(SQLException.class)` cục bộ. Khi trigger `period_guard` hoặc `opening_guard` ném `SQLSTATE = 'TBLCK'`, `GlobalExceptionHandler.handleGlobalException` bắt qua `guardMessage(ex)` và trả **HTTP 409 Conflict** `{"message": "Kỳ MM/YYYY đã khóa sổ..."}`.
  - *Sau refactor:* `VoucherErrors` (`@Order(0)`) và `KLKTCateController.handleError` chặn trước mọi `SQLException` rồi ném lại `TBLCK`, khiến hệ thống trả **HTTP 500** (FE hiển thị `'Lỗi máy chủ nội bộ'`).
- **Ảnh hưởng nghiệp vụ:** Phá vỡ hợp đồng bảo vệ khóa kỳ và khóa số dư đầu kỳ trên toàn bộ đường ghi chứng từ trực tiếp (`POST /api/core/upsert-tax-doc`), đường ghi sổ chứng từ (`POST /api/portal/voucher-reviews/{id}` nếu kỳ bị khóa đồng thời trước `post_voucher`), và các màn danh mục `/api/cate/{create,edit,update,delete,remove}/*`.
- **Cách tái hiện:** Khóa tháng `2026-03` bằng `POST /api/portal/periods/lock`. Trên đơn vị không bật duyệt (`uses_review=false`), gọi `POST /api/core/upsert-tax-doc` với chứng từ ngày `2026-03-15` (hoặc sửa `tbldmtaikhoan` qua `PUT /api/cate/edit/tbldmtaikhoan` khi số dư đầu kỳ đang khóa) → nhận HTTP 500 thay vì 409.
- **Đề xuất khắc phục:** Không ném lại `SQLException` ra khỏi `@ExceptionHandler`. Chuyển ánh xạ `V04xx`/`TB4xx` + `TBLCK` thống nhất vào `GlobalExceptionHandler`, hoặc xử lý tường minh `TBLCK` (`GlobalExceptionHandler.guardMessage(error)` → 409) và nhánh fallback 500 JSON ngay trong `VoucherErrors` / `KLKTCateController`.
- **Test cần bổ sung:** Test tích hợp `@ScratchDatabaseTest` + MockMvc gọi `POST /api/core/upsert-tax-doc` (đơn vị không duyệt) vào kỳ đã khóa và `PUT /api/cate/edit/tbldmtaikhoan` khi khóa đầu kỳ, xác nhận trả HTTP **409** cùng thông điệp tiếng Việt của trigger.

---

#### `AG-02` · Mức độ: **Critical** · Phân loại: **Lỗi tồn tại từ trước, bị trầm trọng hóa bởi Codex refactor**
**Vòng lặp poison-pill làm treo hàng đợi gửi mail (`QueueService` + `MailDataService` + `MailModels`)**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/service/commerce/QueueService.java:17,39-48`
  - `src/main/java/org/klkt/klktaccouting/service/commerce/MailDataService.java:13,17-23`
  - `src/main/java/org/klkt/klktaccouting/integration/mail/MailModels.java:471-479`
  - `src/main/java/org/klkt/klktaccouting/scheduler/MailQueueJob.java:56-65`
  - `src/main/resources/db/commerce-mail-v1.sql:15,22,29,65,91,98,112,122`
- **Bằng chứng:**
  `QueueService.deliver()` mở transaction `@Transactional(rollbackFor = SQLException.class)`. Bên trong gọi `sender.deliverOne()` → `MailModels.row()` → `MailDataService.lookup()` (cũng `@Transactional(Propagation.REQUIRED)`). Khi `commerce-mail-v1.sql` cast `(p_params::jsonb->>'key')::uuid` gặp chuỗi không phải UUID (`22P02`):
  1. PostgreSQL chuyển transaction sang trạng thái `ABORTED` (`25P02`).
  2. `MailDataService.lookup()` bọc `SQLException` thành `IllegalStateException` → Spring `TransactionInterceptor` đánh dấu transaction dùng chung là **`rollbackOnly = true`**.
  3. `MailModels.row()` dòng 476 nuốt `IllegalStateException` và trả `null` để đánh dấu mail là `obsolete`.
  4. `QueueService.deliver()` gọi tiếp `repository.finish(result)` trên transaction đã abort → ném `PSQLException (25P02)` (và kể cả không lỗi PG, commit vẫn ném `UnexpectedRollbackException`) → rollback toàn bộ.
  5. `MailQueueJob.deliver()` dòng 63 bắt `RuntimeException` **bên ngoài** vòng `for (i < 20)`, hủy cả lượt chạy; bản ghi hỏng vẫn ở `state='queued', attempts=0`.
- **Hành vi trước và sau refactor:**
  - *Trước (`63ff61a`):* Đã tiềm ẩn lỗi PG `25P02` nếu SQL trong `MailModels` lỗi trong transaction `tx.execute`.
  - *Sau refactor:* `MailDataService` là bean `@Transactional(REQUIRED)` riêng ném `RuntimeException`, nên **mọi** lỗi tại `MailDataService.lookup()` (kể cả lỗi Java trước SQL) đều đánh dấu `rollbackOnly = true` trên transaction của `QueueService.deliver()`, đảm bảo `queue_finish_v1` không bao giờ commit được trạng thái `obsolete`/`failed`.
- **Ảnh hưởng nghiệp vụ:** Chỉ 1 dòng `commerce.mail_outbox` có khóa tham chiếu hỏng ở mức ưu tiên cao (`priority=1..2`) sẽ **khóa chết toàn bộ luồng gửi mã OTP đăng ký/xác minh nhân viên (`E01`, `E02`, `E22`)** lặp lại vô hạn mỗi 2 giây.
- **Cách tái hiện:** Chèn 1 bản ghi vào `commerce.mail_outbox` với `template='E12'`, `priority=1`, `data='{"eventKey":"book-request-invalid-uuid"}'` và chạy `QueueService.deliver` / `MailQueueJob.urgent`.
- **Đề xuất khắc phục:** Kiểm tra định dạng UUID ở Java/PLpgSQL (trả 0 dòng thay vì cast lỗi `22P02`) hoặc chạy `MailDataService.lookup()` ở `Propagation.NOT_SUPPORTED` (chỉ đọc ngoài transaction giao nhận); đồng thời đưa `try/catch` vào **bên trong** vòng `for` của `MailQueueJob.deliver`.
- **Test cần bổ sung:** `@ScratchDatabaseTest` chèn 1 dòng `mail_outbox` hỏng UUID cùng 1 dòng hợp lệ ưu tiên thấp hơn, chạy `MailQueueJob.deliver()`, xác nhận dòng hỏng bị đánh dấu `obsolete`/`failed` và dòng hợp lệ vẫn được gửi thành công.

---

#### `AG-03` · Mức độ: **High** · Phân loại: **Lỗi phát sinh do Codex refactor**
**`portal_v2.opening_change_v1` ném `SQLSTATE 'V0403'` không được ánh xạ tại `controller.portal` → HTTP 500 thay vì HTTP 403**

- **File và dòng code:**
  - `src/main/resources/db/portal-opening-v1.sql:172-174`
  - `src/main/java/org/klkt/klktaccouting/service/portal/OpeningService.java:186-200`
  - `src/main/java/org/klkt/klktaccouting/controller/portal/OpeningBalances.java:1,59-72`
  - `src/main/java/org/klkt/klktaccouting/controller/voucher/VoucherErrors.java:14`
- **Bằng chứng:** `opening_change_v1` thực hiện kiểm tra lại quyền dưới `FOR SHARE` và gọi `raise sqlstate 'V0403' using message='Chỉ quản trị đơn vị thực hiện được thao tác này.';`. Nhưng `OpeningBalances` thuộc package `controller.portal` (ngoài phạm vi `controller.voucher` của `VoucherErrors`) và `GlobalExceptionHandler` không ánh xạ `V0403`.
- **Hành vi trước và sau refactor:**
  - *Trước (`63ff61a`):* Kiểm tra quyền trả HTTP **403**.
  - *Sau refactor:* Nếu quyền `manager` bị thu hồi đồng thời giữa `OpeningService.info()` (dòng 189) và `repository.change()` (dòng 199), `V0403` rơi vào `GlobalExceptionHandler.handleGlobalException` và trả **HTTP 500** lộ thông điệp lỗi PostgreSQL thô.
- **Ảnh hưởng nghiệp vụ:** Trả sai mã lỗi HTTP (500 thay vì 403) và rò rỉ chi tiết PL/pgSQL khi tranh chấp quyền chốt/mở số dư đầu kỳ.
- **Cách tái hiện:** Gọi `opening_change_v1` qua `POST /api/portal/opening/lock` khi quyền `manager` bị gỡ ngay sau bước `opening_state_v1` (hoặc test trực tiếp `OpeningBalances.lock` với mock `info()` qua mặt còn DB trả `V0403`).
- **Đề xuất khắc phục:** Trả lỗi nghiệp vụ `select 'manager' as error;` giống `portal-period-v1.sql:39` (và để `OpeningService` ánh xạ sang 403), hoặc ánh xạ `V0403` tập trung trong `GlobalExceptionHandler`.
- **Test cần bổ sung:** Test tích hợp xác nhận thu hồi quyền `manager` đồng thời khi chốt/mở số dư đầu kỳ trả đúng HTTP 403.

---

#### `AG-04` · Mức độ: **High** · Phân loại: **Lỗi phát sinh do Codex refactor**
**Nguy cơ Deadlock AB-BA đồng thời giữa `unit_role_v1` và `membership_leave_v1` / `membership_transfer_v1`**

- **File và dòng code:**
  - `src/main/resources/db/portal-units-v1.sql:70-78` (`portal_v2.unit_role_v1`)
  - `src/main/resources/db/portal-membership-v1.sql:99,123` (`portal_v2.membership_leave_v1`, `portal_v2.membership_transfer_v1`)
- **Bằng chứng:**
  - `unit_role_v1`: gọi `pg_advisory_xact_lock(hashtextextended(v_mst,1))` → khóa dòng `actor` bằng `FOR SHARE` (dòng 71) → khóa dòng `target` bằng `FOR UPDATE` (dòng 78) — theo thứ tự `actor` trước, `target` sau (không theo thứ tự `user_id`).
  - `membership_leave_v1` (dòng 99) và `membership_transfer_v1` (dòng 123): **không lấy** `pg_advisory_xact_lock(hashtextextended(book,1))`, mà khóa trực tiếp `portal_v2.unit_access where mst=book order by user_id for update`.
- **Hành vi trước và sau refactor:**
  - *Trước (`63ff61a`):* `PortalUnits.grant/revoke` không giữ khóa hàng `FOR SHARE`/`FOR UPDATE` trên `unit_access`.
  - *Sau refactor:* Hai cơ chế khóa không cùng thứ tự và không dùng chung khóa tư vấn tạo ra chu trình khóa chéo AB-BA.
- **Ảnh hưởng nghiệp vụ:** Hai thao tác quản trị phân quyền xảy ra song song trên cùng MST (ví dụ Quản trị B cập nhật quyền Kế toán A trong lúc Quản trị C rời đơn vị hoặc chuyển quyền) sẽ gây PostgreSQL deadlock (`40P01`) → HTTP 500.
- **Cách tái hiện:** Trên đơn vị có `user_id` `'A' < 'B'`, chạy song song Tx1 `PUT /api/portal/access/people` (actor `'B'`, target `'A'` — giữ `FOR SHARE` trên `'B'`, chờ `FOR UPDATE` trên `'A'`) và Tx2 `POST /api/portal/access/leave` (giữ `FOR UPDATE` trên `'A'` trước theo `ORDER BY user_id`, chờ `FOR UPDATE` trên `'B'`).
- **Đề xuất khắc phục:** Lấy cùng khóa `perform pg_advisory_xact_lock(hashtextextended(book, 1));` ở đầu `membership_leave_v1` và `membership_transfer_v1` (và khóa các dòng theo `ORDER BY user_id` trong `unit_role_v1`).
- **Test cần bổ sung:** Test concurrency 2 luồng chạy song song `unit_role_v1` và `membership_leave_v1` trên cùng MST, xác nhận 0 deadlock (`40P01`).

---

#### `AG-05` · Mức độ: **High** · Phân loại: **Lỗi phát sinh do Codex refactor**
**`ExportService` / `commerce.book_export_v1`: phân trang `ctid` không có index ($O(N^2/500)$) và giữ transaction `REPEATABLE READ` suốt luồng HTTP ZIP**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/service/commerce/ExportService.java:41-56`
  - `src/main/resources/db/commerce-book-v1.sql:12-60`
  - `src/main/java/org/klkt/klktaccouting/controller/commerce/BookExport.java:20-34`
  - `src/main/java/org/klkt/klktaccouting/web/export/BookArchive.java:16-36`
- **Bằng chứng:**
  - `commerce-book-v1.sql:54`: `select t.ctid::text as position,row_to_json(t)::text as line from %I.%I t where mst=$1 and t.ctid>$3 order by t.ctid limit $2`. PostgreSQL không có B-tree index trên cột hệ thống `ctid`; mỗi lô 500 dòng buộc quét và sắp xếp lại toàn bộ phần còn lại của đơn vị (với 50.000 dòng sổ cái = 100 lời gọi × quét/sort ~2,5 triệu lượt so sánh).
  - `ExportService.export` gắn `@Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)` và ghi trực tiếp vào `BookArchive` (`@RequestScope`, bọc `HttpServletResponse.getOutputStream()`) qua 26 bảng; một client tải chậm giữ kết nối HikariCP và ghim mốc `xmin` snapshot (chặn `VACUUM` toàn DB) suốt thời gian tải mạng.
  - Ngoài ra `BookExport.java:31-33` gọi `archive.close()` trong `finally` kể cả khi `export` ném lỗi giữa chừng, ghi hoàn chỉnh ZIP central directory cho một bản sao lưu kế toán bị thiếu bảng/dòng.
- **Hành vi trước và sau refactor:**
  - *Trước (`63ff61a`):* Dùng 1 câu query streaming (`fetchSize=500`, `RowCallbackHandler`) mỗi bảng trong `READ COMMITTED` — tuyến tính $O(N)$.
  - *Sau refactor:* Chuyển thành vòng lặp gọi procedure 500 dòng/lần bằng `ctid` + `REPEATABLE READ` + tiêm `@RequestScope` web component vào Service.
- **Ảnh hưởng nghiệp vụ:** Quá tải CPU PostgreSQL, chậm/timeout khi khách hàng doanh nghiệp có sổ lớn xuất ZIP sao lưu, cạn kiệt connection pool và nguy cơ giao file ZIP thiếu dữ liệu nhưng vẫn giải nén hợp lệ.
- **Cách tái hiện:** Xuất ZIP (`GET /api/commerce/workspaces/{wid}/units/{mst}/export`) cho đơn vị có >20.000 dòng trong `tblgiaodich_taikhoan` với client giới hạn băng thông; kiểm tra `EXPLAIN` của `book_export_v1` và `pg_stat_activity`.
- **Đề xuất khắc phục:** Dùng streaming cursor qua hạ tầng `core.database` (đọc tuần tự 1 lần mỗi bảng trong `READ COMMITTED` hoặc xuất ra file tạm ngoài DB transaction rồi mới stream HTTP), và chỉ `zip.close()` khi ghi hoàn tất (không đóng ZIP sạch trong `finally` khi đã xảy ra exception).
- **Test cần bổ sung:** Test hiệu năng với >10.000 dòng trên 1 bảng, kiểm tra `EXPLAIN` không quét bậc hai, và test ngắt lỗi ở bảng thứ 10 xác nhận phản hồi không đóng gói thành ZIP hợp lệ giả mạo.

---

#### `AG-06` · Mức độ: **High** · Phân loại: **Lỗi phát sinh do Codex refactor (lộ ra do `grants.sql` hiện có)**
**`portal_v2.metadata_write_v1` chạy `DELETE`/`INSERT`/`UPDATE` trên `public.%I` với `SECURITY INVOKER` sẽ thất bại `42501 permission denied` dưới `app_role`**

- **File và dòng code:**
  - `src/main/resources/db/portal-metadata-v1.sql:94-111`
  - `src/main/resources/db/grants.sql:23-35`
  - `src/main/java/org/klkt/klktaccouting/controller/catalog/KLKTCateController.java:59-93`
  - Bên gọi FE: `klkt-accouting-web-v2/src/views/categories/index.vue:380,415,417`
- **Bằng chứng:** Toàn bộ 383 procedure là `SECURITY INVOKER`. `grants.sql:23-34` chỉ cấp `SELECT` trên `public.*`, cấp `INSERT, UPDATE` trên đúng 18 bảng cụ thể, và **không cấp `DELETE` trên bất kỳ bảng `public.*` nào**. Trong khi đó `metadata_write_v1` thực thi `DELETE FROM public.%I` cho `DELETE /api/cate/delete/{tableName}/{id}` và `DELETE /api/cate/remove/{tableName}` (được FE `views/categories/index.vue:380` gọi trực tiếp).
- **Hành vi trước và sau refactor:**
  - *Trước (`63ff61a`):* `KLKTCateService` chạy SQL trực tiếp cũng dưới quyền kết nối ứng dụng (nhưng chưa có test dưới `app_role`).
  - *Sau refactor:* Codex viết `MetadataTests.java` để nghiệm thu BE-03c nhưng chạy bằng DB owner (`CREATE TABLE public.lab_catalog`), nên hoàn toàn bỏ lọt lỗi `42501` dưới `app_role` thật.
- **Ảnh hưởng nghiệp vụ:** Thao tác xóa bản ghi trên màn Quản lý danh mục (`/api/cate/remove/{tableName}`) hoặc thêm/sửa bảng `k_metadata` nằm ngoài danh sách 18 bảng trong `grants.sql` sẽ lỗi **HTTP 500 (`42501`)** trên môi trường UAT/Prod dùng `app_role`.
- **Cách tái hiện:** Kết nối bằng role `tb_app` (đã chạy `grants.sql`) và gọi `DELETE /api/cate/remove/{tableName}` cho bất kỳ bảng nào khai báo trong `k_metadata`.
- **Đề xuất khắc phục:** Rà soát danh sách bảng `k_metadata` được phép sửa/xóa, cấp quyền tối thiểu tường minh trong `grants.sql` (hoặc khóa hẳn `DELETE` vật lý nếu chính sách kế toán chỉ cho xóa mềm) và đồng bộ kiểm thử dưới `app_role`.
- **Test cần bổ sung:** Test tích hợp chạy bằng `tb_app` phủ đủ `create`/`edit`/`update`/`delete`/`remove` của `/api/cate/*` trên các bảng `k_metadata` thực tế.

---

#### `AG-07` · Mức độ: **High** · Phân loại: **Lỗi phát sinh do Codex refactor**
**`PostgresExecutor.readCursor` cắt vi giây `Timestamp` về mili giây, làm sai lệch `workspace.ends` trong `SettlementService.activateLocked` và sinh trùng thông báo/mail gia hạn**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/core/database/impl/PostgresExecutor.java:71-72`
  - `src/main/java/org/klkt/klktaccouting/service/commerce/SettlementService.java:142-162`
  - `src/main/resources/db/commerce-settlement-v1.sql:34-40,104-112,126`
  - `src/main/resources/db/commerce-billing-v1.sql:67-68`
- **Bằng chứng:**
  - `PostgresExecutor.java:72`: `row.put(name, new StdDateFormat().format(timestamp));` chỉ xuất độ chính xác mili giây (`SSS+00:00`), làm mất 3 chữ số vi giây của PostgreSQL `timestamptz`.
  - Chính Codex phải tự bổ sung workaround `to_char(..., 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')` ở `commerce-provider-v1.sql`, `commerce-proposal-v1.sql`, `commerce-cashdesk-v1.sql`, nhưng **bỏ sót `SettlementService`**.
  - Tại `SettlementService.java:144,151,160`: khi kích hoạt đơn đổi gói/bổ sung `months == 0`, service đọc `previous = instant(space.get("ends"))` (đã bị cắt cụt vi giây) rồi ghi đè lại `commerce.workspace.ends = ends_at`. Sau đó `commerce-billing-v1.sql:68` so sánh bằng tuyệt đối `n.expected_end = w.ends` và `commerce-settlement-v1.sql:126` tạo khóa thông báo `'renew-'||extract(epoch from ends)||'-'||days`.
- **Hành vi trước và sau refactor:**
  - *Trước (`63ff61a`):* `CommerceService` giữ nguyên `java.sql.Timestamp` đủ độ chính xác vi giây từ JDBC.
  - *Sau refactor:* `workspace.ends` bị lùi tối đa 999 µs sau mỗi lần đổi gói/addon `months == 0`; thông báo gia hạn cũ biến mất khỏi màn hình billing và job `Provisioning` tạo **thông báo + email gia hạn `E15` trùng lặp**. Tương tự, `order.effective_at` bị cắt cụt tối đa 999 µs.
- **Ảnh hưởng nghiệp vụ:** Mất lịch sử thông báo hạn gói đang hiển thị và gửi trùng email nhắc gia hạn cho khách hàng đã đổi gói/mua thêm gói bổ sung.
- **Cách tái hiện:** Tạo workspace có `ends = 2026-12-20T10:00:00.123456Z` và 1 notice `expected_end = ends`. Kích hoạt 1 đơn `addon` với `months = 0`. Kiểm tra `workspace.ends` bị đổi thành `.123000Z`, notice cũ biến mất và lần chạy `settlement_notices_v1` kế tiếp sinh thêm notice + mail `E15`.
- **Đề xuất khắc phục:** Sửa tận gốc tại `PostgresExecutor.readCursor` (dùng `timestamp.toInstant().toString()` giữ đủ microsecond/nanosecond hoặc format ISO-8601 bảo toàn vi giây nếu hợp đồng FE cho phép — chú ý kiểm tra digest FE hiện hữu), đồng thời trong `settlement_activate_v1` giữ nguyên `w.ends` trực tiếp phía DB khi `change && months = 0`.
- **Test cần bổ sung:** `@ScratchDatabaseTest` cho `SettlementService.activate` với `workspace.ends` có vi giây khác 0 (`.123456Z`) và đơn `addon` `months=0`, khẳng định `workspace.ends` bất biến và không sinh trùng notice `E15`.

---

#### `AG-08` · Mức độ: **High** · Phân loại: **Lỗi phát sinh do Codex refactor**
**`OpeningService` từ chối sai số thập phân hợp lệ có số 0 ở cuối (ví dụ `15000000.000`) do `JsonNodeConfiguration` + thiếu chuẩn hóa `stripTrailingZeros()` và thiếu chặn ký hiệu khoa học**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/config/JsonNodeConfiguration.java:21-25`
  - `src/main/java/org/klkt/klktaccouting/service/portal/OpeningService.java:44-47,132-139`
  - `src/main/java/org/klkt/klktaccouting/core/text/SheetNumbers.java:21-32`
  - `src/main/java/org/klkt/klktaccouting/core/database/rdbms/AbstractDatabaseExecutor.java:20`
- **Bằng chứng:**
  - `JsonNodeConfiguration.java:23` bật `USE_BIG_DECIMAL_FOR_FLOATS` và tắt `STRIP_TRAILING_BIGDECIMAL_ZEROES` (`false`), nên JSON `15000000.000` được đọc thành `BigDecimal("15000000.000")` có `scale() == 3`.
  - `OpeningService.java:136`: `if (x.scale() > 2 || y.scale() > 2 || x.precision() > 20 || y.precision() > 20) problems.add("Số quá dài.");` — **không** gọi `stripTrailingZeros()` (khác với `VoucherService.java:71` có gọi `stripTrailingZeros().scale()`).
  - Ngược lại, số dạng ký hiệu khoa học như `1e100` có `precision() == 1 <= 20` và `scale() == -100 <= 2` nên lọt qua kiểm tra Java rồi làm vỡ cột `numeric` trong PostgreSQL (`22003`) → HTTP 500.
  - Ở chiều ngược lại (DB → JSON), `AbstractDatabaseExecutor.objectMapper` là `new ObjectMapper()` mặc định (`STRIP_TRAILING_BIGDECIMAL_ZEROES = true`), nên giá trị `numeric(18,2)` `100.00` đọc từ cursor bị rút gọn thành `100`.
- **Hành vi trước và sau refactor:**
  - *Trước (`63ff61a`):* `OpeningBalances` nhận `List<Map<String, Object>>`, JSON `15000000.000` thành `Double(15000000.0)` (`scale == 1 <= 2`) nên được chấp nhận bình thường.
  - *Sau refactor:* Bị từ chối với HTTP **422** `"Số quá dài."`.
- **Ảnh hưởng nghiệp vụ:** Import số dư đầu kỳ hoặc gọi API mang định dạng thập phân từ Excel/phần mềm kế toán (`.000`) bị chặn sai.
- **Cách tái hiện:** Gửi `POST /api/portal/opening/accounts/import` với `{"rows":[{"account":"1111","debit":15000000.000,"credit":0}]}` → nhận HTTP 422 `"Số quá dài."`.
- **Đề xuất khắc phục:** Chuẩn hóa `BigDecimal normalized = x.stripTrailingZeros();` trước khi kiểm tra `normalized.scale() > 2` và kiểm tra số chữ số phần nguyên (`normalized.precision() - normalized.scale() > 18` thay vì chỉ `precision() > 20`) để chặn cả `1e100`. Đồng bộ cấu hình `JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES` nhất quán giữa request và cursor.
- **Test cần bổ sung:** Unit + integration test cho `OpeningService` với `15000000.000` (hợp lệ), `15000000.005` (422), và `1e100` (422, không 500).

---

#### `AG-09` · Mức độ: **High** · Phân loại: **Lỗi phát sinh do Codex refactor**
**Khuếch đại bộ nhớ Base64-trong-JSONB gây nguy cơ OOM trên container 512MB Render + Đảo thứ tự đọc/kiểm tra file trước khi kiểm tra quyền ở 4 endpoint upload**

- **File và dòng code:**
  - `deploy/render/start.sh:34` (`-XX:MaxRAMPercentage=48 -Xss512k`) và `render.yaml:5` (`plan: free` — 512MB RAM, max heap ~245MB)
  - `src/main/java/org/klkt/klktaccouting/web/multipart/EvidenceUpload.java:43-61`
  - `src/main/java/org/klkt/klktaccouting/controller/commerce/BookEnrollment.java:59-63`
  - `src/main/java/org/klkt/klktaccouting/controller/commerce/OpsPayments.java:50-62` + `service/commerce/CashDeskService.java:122-127`
  - `src/main/java/org/klkt/klktaccouting/controller/commerce/OpsConsole.java:86-95`
  - `src/main/java/org/klkt/klktaccouting/controller/commerce/Payments.java:59-67`
  - `src/main/resources/db/commerce-payment-v1.sql:45-53`, `commerce-console-v1.sql:127-133`
- **Bằng chứng:**
  1. **Khuếch đại bộ nhớ RAM:** `OpsPayments.record` nhận tối đa **5 file × 10MB = 50MB** nhị phân. `EvidenceUpload.prepare` đọc toàn bộ vào `byte[]` (50MB) → đặt vào `JsonNode` → `CashDeskService` gọi `file.deepCopy()` (+10MB) → `PaymentRepository.store` gọi `params.toString()` mã hóa Base64 (+13,3–26,6MB chuỗi cho mỗi file) → gửi qua `p_params text` vào PostgreSQL phân tích `p_params::jsonb` rồi `decode(..., 'base64')` (+10MB `bytea`). Một request đơn lẻ có thể chiếm **125–150MB heap** trên container có tổng heap chỉ **~245MB** (`MaxRAMPercentage=48` của 512MB).
  2. **Đảo thứ tự kiểm tra quyền và dữ liệu:**
     - `BookEnrollment.attach:62` chạy `EvidenceUpload.prepare(file, ...)` ngay trong Controller **trước** `books.attach` (kiểm tra quyền chủ workspace 404, trạng thái hồ sơ 409, giới hạn 3 file 409). Người dùng bất kỳ gọi vào `wid`/`id` lạ với file `.txt` nay nhận **400** thay vì **404**, đồng thời ép server cấp phát 5MB RAM + tính SHA-256 trước khi kiểm tra quyền.
     - `OpsPayments.record:53-61` kiểm tra `paidAt` và toàn bộ file trước khi kiểm tra trạng thái đơn/trùng chứng từ (409 `duplicate_file`).
     - `OpsConsole.issueInvoice:86-94` kiểm tra file PDF trước khi kiểm tra hóa đơn tồn tại (404) và khung 24 giờ chỉnh sửa (409).
- **Hành vi trước và sau refactor:**
  - *Trước (`63ff61a`):* Kiểm tra quyền, tồn tại, trạng thái nghiệp vụ xong mới đọc file và bind thẳng `byte[]` vào JDBC `bytea` không qua Base64/JSONB.
  - *Sau refactor:* Đọc toàn bộ file vào RAM ngay ở Controller và tuần tự hóa nhị phân qua JSONB/Base64.
- **Ảnh hưởng nghiệp vụ:** Nguy cơ crash `OutOfMemoryError` trên Render chỉ với 2 request tải chứng từ đồng thời; sai hợp đồng HTTP status (400 thay vì 404/409); lộ bề mặt DoS tiêu thụ RAM/CPU trên endpoint upload của khách hàng.
- **Cách tái hiện:** Đăng nhập bằng tài khoản B không thuộc workspace W, gửi `POST /api/commerce/workspaces/{W}/book-requests/{randomUUID}/files` kèm file `.txt` → trả 400 thay vì 404. Gửi 2 request `POST /api/commerce/ops/payments` đồng thời mỗi request 5 file PDF 9MB trên JVM `-Xmx256m`.
- **Đề xuất khắc phục:** Tách bước kiểm tra quyền/trạng thái thực hiện trước khi đọc byte từ `MultipartFile`; với lưu trữ `bytea` dung lượng lớn (>1MB), hỗ trợ tham số `bytea` riêng ở tầng `core.database` (ví dụ procedure nhận `(IN p_params text, IN p_data bytea, INOUT p_result refcursor)`) thay vì nhúng Base64 vào `jsonb`.
- **Test cần bổ sung:** Test quyền trước khi đọc file ở `BookEnrollment.attach`, `OpsPayments.record`, `OpsConsole.issueInvoice` (xác nhận trả 404/409 đúng thứ tự), và test giới hạn heap cho upload nhiều file.

---

#### `AG-10` · Mức độ: **High** · Phân loại: **Rủi ro chưa đủ bằng chứng / Lỗ hổng quy trình kiểm thử refactor**
**Toàn bộ 14 lớp `@ScratchDatabaseTest` (58 test) chạy dưới quyền DB owner thay vì `app_role`, và 2 migration mới (26 procedure) chưa từng được thực thi trên DB thật**

- **File và dòng code:**
  - `src/test/java/org/klkt/klktaccouting/portal/ScratchDatabaseTest.java:9-13`
  - `src/test/java/org/klkt/klktaccouting/portal/MetadataTests.java:25`
  - `src/test/java/org/klkt/klktaccouting/commerce/ProviderRulesTests.java` (chỉ 2 mock test)
  - `src/main/resources/db/commerce-registration-v1.sql` (13 procedure — 0 test DB thật)
  - `src/main/resources/db/commerce-provider-v1.sql` (13 procedure — 0 test DB thật)
  - `docs/be-http-evidence.md:1-204`, `docs/be-compatibility.md:11,238-240`
  - `src/test/compatibility-round.ps1:42-71`
- **Bằng chứng:**
  - `be-compatibility.md:11`: *"Tài khoản dựng schema chạy Maven vì các test cần DDL. JAR dùng tb_app."* Do đó Maven 143/143 không hề phát hiện lỗi `app_role` ở `AG-06`.
  - Độ phủ HTTP Node (`be-http-evidence.md`): **51/198 tuyến (25,8%)** ở B2, **0/105 tuyến Commerce**, **10/198 tuyến (5,1%)** ở B3. Có **122/198 tuyến (61,6%)** không xuất hiện URL ở bất kỳ file test nào (`.java`, `.mjs`, `.cjs`).
  - 5 script `.mjs` đã có sẵn (`access-contract.mjs`, `avatar-contract.mjs`, `catalog-import.mjs`, `opening-contract.mjs`, `profile-contract.mjs`) không được gọi trong `compatibility-round.ps1`.
  - Các luồng nhạy cảm hoàn toàn thiếu kiểm chứng DB/HTTP thật: `C008` đổi mật khẩu, `C011` kết thúc phiên, `C013` logout, `C014` refresh-token, `C100–C102` đăng ký/đặt lại mật khẩu qua mã, `C037/C040–C042/C124–C125` hóa đơn dịch vụ & yêu cầu hỗ trợ, `C132/C133` ghi trực tiếp không qua duyệt, `C140/C142–C146` ghi danh mục cũ, toàn bộ màn hình Ops nội bộ sau xác minh mã nhân viên.
- **Hành vi trước và sau refactor:** Refactor đã thay toàn bộ 383 câu truy vấn SQL Java sang 383 procedure mới, nhưng một phần lớn nhánh mới (đặc biệt Commerce & Auth/Session) chỉ được kiểm tra tĩnh hoặc mock.
- **Ảnh hưởng nghiệp vụ:** Nguy cơ cao phát sinh lỗi runtime SQL/kiểu dữ liệu/phân quyền trên các luồng đăng ký tài khoản, xuất hóa đơn dịch vụ, vận hành nội bộ và đổi mật khẩu khi đưa vào sử dụng thực tế.
- **Cách tái hiện:** Kiểm tra `docs/be-http-evidence.md` và quét tham chiếu `RegistrationService`/`ProviderService`/`commerce-registration-v1.sql`/`commerce-provider-v1.sql` trong `src/test/`.
- **Đề xuất khắc phục:** (1) Tách kết nối fixture owner khỏi `businessDataSource` chạy bằng `tb_app` trong `@ScratchDatabaseTest`; (2) Nối 5 script `.mjs` đang bỏ rơi vào `compatibility-round.ps1`; (3) Bổ sung test DB thật + HTTP cho `commerce-registration-v1`, `commerce-provider-v1`, `C008/C011/C013/C014`, `C132/C133` direct write, `/api/dm/*` write và nhóm Commerce Ops/Workspace cốt lõi; (4) Mở rộng B3 vượt khỏi 10 route hiện tại.
- **Test cần bổ sung:** Chính là bộ test nêu ở mục đề xuất khắc phục trên.

---

#### `AG-11` · Mức độ: **High** · Phân loại: **Lỗi phát sinh do Codex refactor**
**`portal-notices-v1.sql`: thiếu `NULLS LAST` khi `ORDER BY at DESC`, `unread` thành `NULL` khi `at IS NULL`, và ghép chuỗi `NULL` làm trắng tiêu đề chứng từ bị trả lại**

- **File và dòng code:**
  - `src/main/resources/db/portal-notices-v1.sql:40,42,45,49`
  - `src/main/java/org/klkt/klktaccouting/service/portal/NoticeService.java:29-47`
- **Bằng chứng:**
  ```sql
  -- portal-notices-v1.sql:40-49
  select 4,'vouchers',unit||': chứng từ '||title||' bị trả lại',at,'/portal/voucher-reviews?unit='||mst from returned
  ), latest as (
      select * from notices order by at desc,priority limit 50
  )
  select ..., n.at>coalesce(s.read_until,'epoch'::timestamptz) as unread
  ... order by n.at desc,n.priority;
  ```
  1. Trong PostgreSQL, `ORDER BY at DESC` mặc định là **`NULLS FIRST`**, đẩy các dòng `at IS NULL` lên đầu chuông thông báo và loại bỏ các thông báo mới hơn khỏi giới hạn `LIMIT 50`.
  2. `n.at > coalesce(...)` trả về SQL `NULL` (JSON `"unread": null`) thay vì `false` khi `n.at IS NULL`.
  3. `unit||': chứng từ '||title||' bị trả lại'` trả về `NULL` nếu `v.title IS NULL` (trái ngược dòng 25 có dùng `coalesce(title,'')`).
- **Hành vi trước và sau refactor:**
  - *Trước (`63ff61a`, `CustomerNotices.java:46-54,81-83,100-103`):* `instant(null)` quy về `Instant.EPOCH` nên luôn xếp cuối và `unread = false`; ghép chuỗi Java `+` không bao giờ trả `null`.
  - *Sau refactor:* Sai thứ tự hiển thị, trả `"unread": null` và `"title": null`.
- **Ảnh hưởng nghiệp vụ:** Chuông thông báo của khách hàng hiển thị dòng trống/lỗi ưu tiên, có thể che mất các cảnh báo thanh toán/hạn gói mới.
- **Cách tái hiện:** Tạo 1 bản ghi `portal_v2.voucher_review` trạng thái `returned` có `title = NULL` hoặc `history = '[]'` & `day = NULL`, gọi `GET /api/portal/notices`.
- **Đề xuất khắc phục:** Dùng `coalesce(title, '')`, `order by at desc nulls last, priority`, và `coalesce(n.at > coalesce(s.read_until, 'epoch'::timestamptz), false) as unread`.
- **Test cần bổ sung:** Test `GET /api/portal/notices` với dữ liệu có `title IS NULL` và `at IS NULL`, kiểm tra thứ tự, chuỗi `title` không null và `unread === false`.

---

#### `AG-12` · Mức độ: **Medium-High** · Phân loại: **Lỗi phát sinh do Codex refactor**
**`CommerceErrors` thiếu `@Order(0)`, lộ stack trace PL/pgSQL qua `error.getMessage()`, ném lại `SQLException` ngoài `TB4xx`; `KLKTCateController` đổi cấu trúc lỗi 400/403/404 sang `response.sendError`**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/controller/commerce/CommerceErrors.java:10-41`
  - `src/main/java/org/klkt/klktaccouting/controller/catalog/KLKTCateController.java:36-46`
  - `src/main/java/org/klkt/klktaccouting/exception/GlobalExceptionHandler.java:13-20,65-72`
  - `src/main/resources/db/commerce-book-v1.sql:57`
- **Bằng chứng:**
  1. `CommerceErrors` không có `@Order` (cùng `LOWEST_PRECEDENCE` với `GlobalExceptionHandler`); thứ tự ưu tiên phụ thuộc ngẫu nhiên vào thứ tự nạp bean Spring.
  2. `CommerceErrors.database` dòng 30, 34 dùng `error.getMessage()` thay vì `PostgresErrors.message(...)`. Khi `commerce-book-v1.sql:57` ném `raise sqlstate 'TB400'`, phản hồi HTTP lộ nguyên chuỗi `"ERROR: TB400\n  Where: PL/pgSQL procedure commerce.book_export_v1..."`.
  3. `CommerceErrors.database` dòng 31 ném lại mọi `SQLException` ngoài `TB4xx` (tương tự `AG-01`, làm mất `GlobalExceptionHandler.guardMessage` cho `TBLCK` nếu phát sinh trong luồng commerce/enrollment).
  4. `KLKTCateController.handleError` dòng 45 gọi `response.sendError(status)` thay vì trả JSON `{"message": "..."}` như `GlobalExceptionHandler.httpStatus` trước đây.
- **Hành vi trước và sau refactor:**
  - *Trước (`63ff61a`):* Lỗi 400/403/404 của `/api/cate/*` trả JSON chuẩn `{"message": "..."}`; Commerce không ném `SQLException` chứa stack PL/pgSQL ra HTTP.
  - *Sau refactor:* Sai hợp đồng body lỗi `/api/cate/*`, rò rỉ tên/dòng procedure nội bộ, và thứ tự advice mong manh.
- **Ảnh hưởng nghiệp vụ:** Lộ thông tin cấu trúc DB nội bộ ra client; FE hiển thị thông báo lỗi sai/chung chung.
- **Cách tái hiện:** Gọi `GET /api/cate/metadata/khong_ton_tai` (so sánh body trả về với `{"message":"Yêu cầu không hợp lệ."}` ở baseline), hoặc gọi `commerce.book_export_v1` với `relation` lạ để kích hoạt `raise sqlstate 'TB400'`.
- **Đề xuất khắc phục:** Gắn `@Order(Ordered.HIGHEST_PRECEDENCE)` cho `CommerceErrors`, dùng `PostgresErrors.message(...)`, xử lý tường minh `TBLCK` và fallback JSON; thay `response.sendError(status)` ở `KLKTCateController` bằng `ResponseEntity<JsonNode>` trả `{"message": "..."}`.
- **Test cần bổ sung:** MockMvc test kiểm tra HTTP status & JSON `message` (không chứa `"PL/pgSQL"` / `"Where:"`) cho `/api/cate/*` 400/403/404 và `CommerceErrors` với `PSQLException`.

---

#### `AG-13` · Mức độ: **High** · Phân loại: **Tồn tại một phần từ trước, chưa hoàn thiện khi refactor**
**`membership_transfer_v1` và `membership_leave_v1` thiếu kiểm tra lại điều kiện bất biến (`target` còn là `accountant`, `owner`/`home`) sau khi lấy khóa `FOR UPDATE`**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/service/portal/MembershipService.java:43-56,75-97`
  - `src/main/resources/db/portal-membership-v1.sql:91-110,112-156`
- **Bằng chứng:** `MembershipService` gọi `membership_scope_v1` không có khóa. Khi vào `membership_transfer_v1`, dòng 124 chỉ kiểm tra lại `who` còn là `manager` dưới `FOR UPDATE`, **không** kiểm tra lại `dest` còn là `accountant` trong `portal_v2.unit_access` và **không** kiểm tra lại `who` có phải `owner` workspace hay user `home` khi `departing = true` (tương tự trong `membership_leave_v1`).
- **Hành vi trước và sau refactor:** Refactor đã cải thiện lớn bằng cách gộp xóa `action_code` và đổi quyền vào cùng transaction, nhưng bỏ sót re-check các bất biến của `dest` và `owner`/`home` dưới khóa.
- **Ảnh hưởng nghiệp vụ:** Một tài khoản vừa bị thu hồi quyền đồng thời vẫn có thể được `membership_transfer_v1` chèn lại với vai trò `manager` kèm dòng nhật ký `access_log` sai sự thật (`old_role='accountant'`); chủ workspace có thể rời khỏi đơn vị sai quy tắc `OWNER_STAYS`.
- **Cách tái hiện:** Tx1 gọi `POST /api/portal/access/transfer` (A chuyển cho B); sau `membership_scope_v1` và trước `membership_transfer_v1`, Tx2 thu hồi quyền B; Tx1 chạy tiếp và tự `INSERT ... ON CONFLICT` khôi phục B thành `manager`.
- **Đề xuất khắc phục:** Kiểm tra lại ngay sau `FOR UPDATE` trong `membership_transfer_v1` rằng `dest` đang có `role='accountant'`, và trong cả `membership_transfer_v1` (khi `departing`) lẫn `membership_leave_v1` rằng `who` không phải `owner` workspace hay user `home` của MST.
- **Test cần bổ sung:** Test đồng thời thu hồi `dest` ngay trước bước `transfer` xác nhận từ chối và không cấp lại `manager`.

---

#### `AG-14` · Mức độ: **Medium** · Phân loại: **Nợ kỹ thuật / Lách `ArchitectureCheck` phát sinh do refactor**
**Các điểm lách kiểm tra tĩnh của `ArchitectureCheck` (`ResponseEntity<?>` trả `Map.of`, `SQLException` giả trong Service, `BookArchive` web trong Service)**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/controller/auth/AuthController.java:35,42,52,57,62,67`
  - `src/main/java/org/klkt/klktaccouting/controller/catalog/CateController.java:20,32,48-82`
  - `src/main/java/org/klkt/klktaccouting/controller/voucher/CoreController.java:25`
  - `src/main/java/org/klkt/klktaccouting/service/catalog/MetadataService.java:42,62` và nhiều Service commerce ném `new SQLException(..., "TB4xx")`
  - `src/main/java/org/klkt/klktaccouting/service/commerce/ExportService.java:8,22` (phụ thuộc `web.export.BookArchive`)
- **Bằng chứng:** `ArchitectureCheck.java:208` kiểm tra `result.toString().matches(".*\\b(Map|List|Object|...)\\b.*")`, nên `ResponseEntity<?>` trả `Map.of(...)` lọt qua kiểm tra với 0 vi phạm. Tương tự, `ArchitectureCheck` chỉ chặn các lớp trong `HTTP` (`HttpServletResponse`...), nên tiêm `@RequestScope BookArchive` (bọc `HttpServletResponse.getOutputStream()`) vào `ExportService` không bị báo lỗi.
- **Hành vi trước và sau refactor:** Giảm độ tin cậy của kết quả "0 vi phạm" từ `ArchitectureCheck` và trực tiếp tạo ra thiết kế `SQLException` giả gây lỗi `AG-01` và `AG-12`.
- **Ảnh hưởng nghiệp vụ:** Khó bảo trì, dễ tạo tiền lệ lách quy tắc kiến trúc trong các đợt BE-NV sắp tới.
- **Cách tái hiện:** Kiểm tra trực tiếp các dòng code liệt kê ở trên và đối chiếu `ArchitectureCheck.java:116-117,207-210`.
- **Đề xuất khắc phục:** Chuyển `AuthController`, `CateController`, `CoreController` sang `ResponseEntity<JsonNode>` với `ObjectNode`; dùng exception nghiệp vụ riêng (tương tự `CommerceProblem`) thay vì `new SQLException` giả trong Service; tách streaming output ra khỏi `ExportService`.
- **Test cần bổ sung:** Giữ nguyên harness theo ràng buộc hiện tại; sau khi chốt chỉnh sửa harness (nếu được phép về sau), bổ sung test chặn `ResponseEntity<?>` và phụ thuộc `service -> web.*`.

---

#### `AG-15` · Mức độ: **Medium** · Phân loại: **Tồn tại từ trước, giữ nguyên trong refactor**
**Bộ đếm rate-limit bị rollback khi yêu cầu bị từ chối (`RegistrationTransactions.throttle` và `PaymentService.claim`)**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/service/commerce/RateService.java:13,17-23`
  - `src/main/java/org/klkt/klktaccouting/service/commerce/RegistrationTransactions.java:23,34-45`
  - `src/main/java/org/klkt/klktaccouting/service/commerce/PaymentService.java:17,92-113`
- **Bằng chứng:** `RateService` dùng `@Transactional(rollbackFor = SQLException.class)` (`Propagation.REQUIRED`). Khi `RegistrationTransactions.throttle()` gọi liên tiếp `code-ip` → `code-email` → `code-all` trong cùng transaction, nếu `code-email` vượt ngưỡng 5 lần/giờ và ném `TB429`, dòng `code-ip` vừa ghi bị rollback theo. Tương tự, mọi lỗi validate 400/409 trong `PaymentService.claim()` rollback lượt đếm `claim` vừa chèn.
- **Hành vi trước và sau refactor:** Hành vi rollback giống baseline, nhưng dễ thấy rõ hơn sau khi tập trung về `RateService`.
- **Ảnh hưởng nghiệp vụ:** Kẻ tấn công gửi spam vào một email đã chạm ngưỡng hoặc spam báo chuyển khoản sai định dạng (kèm file 5MB) không bị tăng bộ đếm chặn theo IP/đơn hàng.
- **Cách tái hiện:** Gọi `POST /api/commerce/registration/code` 25 lần từ cùng IP vào 1 email (sau lần 5 đều 429 do `code-email`), sau đó đổi sang email khác — bộ đếm `code-ip` vẫn chỉ dừng ở 5 thay vì 25.
- **Đề xuất khắc phục:** Đổi `RateService.hit()` sang `@Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = SQLException.class)`.
- **Test cần bổ sung:** `@ScratchDatabaseTest` gọi `throttle()` vượt ngưỡng `code-email` và xác nhận số đếm `code-ip` vẫn tiếp tục tăng trong DB.

---

#### `AG-16` · Mức độ: **Medium** · Phân loại: **Lỗi phát sinh do Codex refactor**
**Hồi quy xử lý đầu vào & hợp đồng lỗi biên (`portal-metadata-v1.sql`, ép kiểu `ObjectNode` ở `CateService`/`CoreService`, `AccountProfile.invalid`, `OpenApiConfig`, `CoreController.list`, `AuthController.years`, `EnrollmentService.save`)**

- **File và dòng code:**
  - `src/main/resources/db/portal-metadata-v1.sql:35-40,83`: `column_searchs::jsonb` / `column_primarys::jsonb` vỡ `22P02`/`22023` (HTTP 500) nếu cột metadata là chuỗi rỗng `""` hoặc `'null'`; dòng 36 chặn `column_searchs` không nằm trong `meta.columns` (baseline không chặn).
  - `src/main/java/org/klkt/klktaccouting/service/catalog/CateService.java:32-35` và `service/voucher/CoreService.java:27,38`: `ObjectNode params = input.deepCopy();` không kiểm tra `input.isObject()`, gây `ClassCastException` (HTTP 500 hoặc 404 thay vì 400) khi client gửi `[]` hoặc `"abc"`.
  - `src/main/java/org/klkt/klktaccouting/controller/portal/AccountProfile.java:55-58` + `service/portal/AccountService.java:40,44,54,69`: `.required(0)` ném `IllegalArgumentException("No value for property '0' of ArrayNode")`, bị `AccountProfile.invalid` bắt trả HTTP 400 lộ thông điệp nội bộ Jackson thay vì 404/500.
  - `src/main/java/org/klkt/klktaccouting/config/OpenApiConfig.java:90` (`api.get("schema") != null` gặp `NullNode` → NPE) và `service/validation/ApiSchemaLoader.java:27` (`entry.required("schema")` vỡ khi route không có schema).
  - `src/main/java/org/klkt/klktaccouting/controller/voucher/CoreController.java:29-31` (gom `RuntimeException` trả 404 thay vì 500) và `controller/auth/AuthController.java:79-84` (chỉ bắt `SQLException`, `RuntimeException` mất cấu trúc `{error_code, error_message, data}`).
  - `src/main/java/org/klkt/klktaccouting/service/commerce/EnrollmentService.java:74`: `input.path("version").asInt(0)` ép chuỗi `"abc"` thành `0` khớp bản nháp đầu thay vì trả 400 như `record Draft(int version)` ở baseline.
  - `src/main/java/org/klkt/klktaccouting/service/portal/TransferService.java:73-74,197`: `LocalDate` dựa ngầm vào cấu hình Jackson, `cell.asText(null)` bỏ qua object/array thành null; `UnitService.java:61-63` ép object `username` thành rỗng trả 404 thay vì 400.
- **Hành vi trước và sau refactor:** Các payload biên hoặc metadata cũ bị đổi HTTP status (400→500/404, 404→400, 200→400/500) hoặc lộ thông điệp kỹ thuật Jackson.
- **Ảnh hưởng nghiệp vụ:** Gây cảnh báo lỗi 500 giả hoặc phá vỡ tính năng tìm kiếm trên các bảng danh mục khai báo trong `k_metadata`.
- **Cách tái hiện:** Gửi `[]` tới `POST /api/dm/get-list` hoặc `POST /api/core/upsert-tax-doc`; gửi `{"version":"abc"}` tới `PUT /api/commerce/workspaces/{wid}/setup-draft`; tìm kiếm trên bảng `k_metadata` có `column_searchs = ''`.
- **Đề xuất khắc phục:** Kiểm tra `input != null && input.isObject()` tại biên Service; kiểm tra `isIntegralNumber()` cho `version`; xử lý `nullif(btrim(meta.column_searchs), '')` trong `portal-metadata-v1.sql`; kiểm tra `isEmpty()` trước `.required(0)` ở `AccountService`; dùng `api.hasNonNull("schema")` ở `OpenApiConfig`.
- **Test cần bổ sung:** Bộ negative/boundary tests (JSON array/primitive/null/sai kiểu/trống) cho các endpoint trên.

---

#### `AG-17` · Mức độ: **Medium** · Phân loại: **Lỗi phát sinh do Codex refactor**
**`grants.sql` đóng `COMMIT;` ở dòng 69 khiến 344/383 `GRANT EXECUTE` (dòng 71–443) chạy ngoài transaction**

- **File và dòng code:** `src/main/resources/db/grants.sql:4,69,71-443`
- **Bằng chứng:** Dòng 4 mở `BEGIN;`, dòng 69 đóng `COMMIT;`, toàn bộ 31 nhóm `GRANT EXECUTE` thêm mới sau đó (từ `portal_v2.notice_list_v1` đến `commerce.cashdesk_export_v1`) nằm ngoài transaction.
- **Hành vi trước và sau refactor:** Baseline bọc toàn bộ `grants.sql` trong một transaction duy nhất; refactor chèn thêm quyền vào sau `COMMIT;`.
- **Ảnh hưởng nghiệp vụ:** Nếu triển khai cấp quyền lỗi giữa chừng (mất kết nối hoặc thiếu migration), DB rơi vào trạng thái cấp quyền nửa vời không được rollback.
- **Cách tái hiện:** Kiểm tra `src/main/resources/db/grants.sql` dòng 4–75.
- **Đề xuất khắc phục:** Xóa `COMMIT;` ở dòng 69 và đặt một `COMMIT;` duy nhất ở cuối file.
- **Test cần bổ sung:** Kiểm tra tự động trong script CI/migration xác nhận `grants.sql` có đúng 1 cặp `BEGIN;` ... `COMMIT;` bọc toàn bộ lệnh.

---

#### `AG-18` · Mức độ: **Medium** · Phân loại: **Lỗi phát sinh do refactor (`AfterCommit`) & tồn tại từ trước (`afterReceipt`)**
**`AfterCommit.run` thiếu kiểm tra `isSynchronizationActive()` và lỗi sau commit tại `ProvisioningService.afterReceipt` trả HTTP 500 cho khoản thu đã duyệt thành công**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/core/transaction/AfterCommit.java:10-14`
  - `src/main/java/org/klkt/klktaccouting/service/commerce/CashDeskService.java:188`
  - `src/main/java/org/klkt/klktaccouting/service/commerce/ProvisioningService.java:35-41`
- **Bằng chứng:** `AfterCommit.run` gọi thẳng `TransactionSynchronizationManager.registerSynchronization(...)` không kiểm tra `isSynchronizationActive()`. Trong `CashDeskService.decide` dòng 188, callback gọi `provisioning.afterReceipt(allocation)` không bọc `try/catch`; còn `ProvisioningService.afterReceipt` dòng 39 gọi `commerce.allocated(params)` ngoài `try/catch`. Nếu xảy ra lỗi DB thoáng qua ngay sau commit, Spring ném exception ra khỏi pha `afterCommit`, trả **HTTP 500** dù khoản thu/phân bổ/hoàn tiền và `ops_log` đã commit xong.
- **Hành vi trước và sau refactor:** Tiện ích `AfterCommit` là code mới do refactor tạo; hành vi thiếu `try/catch` ở `afterReceipt` có từ baseline.
- **Ảnh hưởng nghiệp vụ:** Nhân viên kế toán/vận hành nhận lỗi 500 sau khi duyệt tiền thành công, dễ thao tác nhầm hoặc nghi ngờ mất dữ liệu.
- **Cách tái hiện:** Mô phỏng `commerce.allocated(params)` ném `IllegalStateException` trong callback `AfterCommit` của `CashDeskService.decide`.
- **Đề xuất khắc phục:** Kiểm tra `isSynchronizationActive()` trong `AfterCommit.run` (nếu không active thì ném lỗi rõ ngữ cảnh hoặc thực thi phù hợp); bọc `try/catch` + ghi log cảnh báo toàn bộ thân `ProvisioningService.afterReceipt` (job `Provisioning.retry` định kỳ sẽ tự kích hoạt lại).
- **Test cần bổ sung:** Test `CashDeskService.decide` khi `afterReceipt` gặp lỗi kết nối, xác nhận giao dịch duyệt vẫn trả 200 và dữ liệu DB đã commit nhất quán.

---

#### `AG-19` · Mức độ: **Medium** · Phân loại: **Nợ kỹ thuật phát sinh do Codex refactor**
**Toàn bộ 383 procedure mới không đặt `SET search_path` và thiếu script `db/rollback/` cho 38 migration; lỗi mã hóa UTF-8 (mojibake) tại tài liệu tiến độ**

- **File và dòng code:**
  - Tất cả 38 file `src/main/resources/db/*-v1.sql` (0/383 có `SET search_path`; xác minh cả trên `qn_acc:5433` cột `pg_proc.proconfig IS NULL`)
  - `src/main/resources/db/rollback/` (chỉ có 7 file cũ cho `commerce-v2`..`product-v5`, 0 file cho 38 migration mới)
  - `docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md:72,118` (ký tự tiếng Việt bị hỏng thành `?` trong mục `BE-04c`)
- **Bằng chứng:** Các procedure gọi hàm không gắn schema như `gen_random_uuid()` (`portal-account-v1.sql`, `portal-membership-v1.sql`, `portal-units-v1.sql`) và `product-v1.sql:46` từng đặt chuẩn `SET search_path`. Trên `qn_acc:5433`, `product-v5.sql` chưa được áp dụng khi Codex chạy 38 file mới ở BE-04c nên 4 procedure cũ (`get_categories_by_id`, `sp_user_create_item`, `sp_users_insert`, `update_item`) vẫn tồn tại.
- **Ảnh hưởng nghiệp vụ:** Dễ lỗi khi role kết nối có `search_path` tùy chỉnh; thiếu quy trình chuẩn để gỡ sạch procedure nếu cần dọn môi trường.
- **Cách tái hiện:** Kết nối DB đặt `SET search_path = ''` và gọi `portal_v2.unit_create_v1` hoặc `portal_v2.account_end_v1`; kiểm tra dòng 72, 118 của `v2-spec-ke-hoach-chung-tu-va-hoa-don.md`.
- **Đề xuất khắc phục:** Chuẩn hóa `SET search_path = pg_catalog, public` (hoặc gọi `pg_catalog.` / `public.gen_random_uuid()`), bổ sung script rollback/cleanup cho 38 file, và sửa lại dòng mojibake trong tài liệu tiến độ ở lần cập nhật kế tiếp.
- **Test cần bổ sung:** Chạy một vòng smoke test với `SET search_path = ''` trên role `tb_app`.

---

### Nhóm B — Lỗi Đã Tồn Tại Từ Trước (Pre-existing, Kế thừa trong Bản Refactor)

---

#### `AG-20` · Mức độ: **High** · Phân loại: **Lỗi đã tồn tại từ trước**
**Lỗ hổng bỏ qua kiểm tra quyền tại `OpeningService.save` (kế toán thường vẫn ghi đè được số dư đầu kỳ) và `CateService` (`POST /api/dm/update` bỏ qua `mayEditChart`)**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/service/portal/OpeningService.java:96-184` + `src/main/resources/db/portal-opening-v1.sql:128-161,179`
  - `src/main/java/org/klkt/klktaccouting/service/portal/CatalogGuard.java:15`
  - `src/main/java/org/klkt/klktaccouting/service/catalog/CateService.java:64-68`
- **Bằng chứng:**
  1. `CatalogGuard.CHART_REFUSED` quy định chỉ `manager` được sửa hệ thống tài khoản và số dư đầu kỳ, nhưng `OpeningService.save` và `opening_save_v1` không hề kiểm tra vai trò `manager` (`accountant` vẫn gọi được `POST /api/portal/opening/{tab}/import` ghi đè số dư đầu kỳ khi chưa chốt). Ngoài ra `opening_change_v1` nhánh `unlock` (dòng 179) không lấy `pg_advisory_xact_lock(hashtext('opening:'||book))` như `save`/`rollup`.
  2. `CateService.java:64` miễn kiểm tra `guard.mayEditChart` khi `"update".equals(action)` (`POST /api/dm/update`).
- **Ảnh hưởng nghiệp vụ:** Leo thang đặc quyền trên số liệu đầu kỳ và hệ thống tài khoản kế toán.
- **Cách tái hiện:** Đăng nhập bằng tài khoản `accountant` trên MST đang mở số dư đầu kỳ, gọi `POST /api/portal/opening/accounts/import` → thành công HTTP 200.
- **Đề xuất khắc phục:** Xác nhận với chủ sản phẩm/kế toán trưởng quy tắc phân quyền sửa số dư đầu kỳ; nếu chỉ dành cho `manager`, bổ sung kiểm tra `FOR SHARE` vai trò `manager` vào `opening_save_v1`, khóa advisory ở `unlock`, và áp dụng `mayEditChart` cho cả `/api/dm/update`.
- **Test cần bổ sung:** Test `accountant` gọi `POST /api/portal/opening/{tab}/import` và `POST /api/dm/update` trên `tbldmtaikhoan` xác nhận bị chặn 403.

---

#### `AG-21` · Mức độ: **High** · Phân loại: **Lỗi đã tồn tại từ trước**
**Bỏ qua lớp chặn tài khoản `TBUSR-` bằng header `X-Portal-Unit` rỗng, và `/api/core/**`, `/api/cate/**` không đi qua `PortalUnitInterceptor`**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/security/JwtAuthFilter.java:117-126`
  - `src/main/java/org/klkt/klktaccouting/security/PortalUnitInterceptor.java:27-30`
  - `src/main/java/org/klkt/klktaccouting/security/PortalUnitConfiguration.java:21`
- **Bằng chứng:**
  1. `JwtAuthFilter` dòng 123 cho qua khi `request.getHeader("X-Portal-Unit") != null && scopedPath`, trong khi `PortalUnitInterceptor` dòng 29–30 bỏ qua kiểm tra khi header đó rỗng/khoảng trắng (`!hasUnit && year == null -> return true`). Tài khoản mua hàng chưa có sổ (`TBUSR-...`) chỉ cần gửi `X-Portal-Unit: ` là vượt rào truy cập `/api/portal/**`, `/api/dm/**`.
  2. `PortalUnitConfiguration` dòng 21 chỉ gắn `PortalUnitInterceptor` cho `/api/portal/**` và `/api/dm/**`, bỏ qua `/api/core/**` và `/api/cate/**`. Kế toán đại lý thuế đang chọn MST khách hàng qua `X-Portal-Unit` nếu gọi `/api/core/**` hoặc `/api/cate/**` sẽ ghi/đọc nhầm vào MST gốc (`home_mst`).
- **Ảnh hưởng nghiệp vụ:** Nguy cơ ghi nhầm chứng từ/danh mục giữa các MST khách hàng trong mô hình đại lý thuế và rò rỉ truy cập tài khoản chưa mở sổ.
- **Cách tái hiện:** Gửi `GET /api/dm/accounts` với JWT có `tax_code = TBUSR-...` và header `X-Portal-Unit:   `.
- **Đề xuất khắc phục:** Kiểm tra `selected != null && !selected.isBlank()` trong `JwtAuthFilter`; xem xét bổ sung `/api/core/**`, `/api/cate/**` vào `PortalUnitConfiguration` (kèm đối chiếu hợp đồng FE hiện tại).
- **Test cần bổ sung:** MockMvc test cho `TBUSR-` gửi `X-Portal-Unit: ""` / `"   "` phải nhận 403, và test chọn đơn vị trên `/api/core/*`, `/api/cate/*`.

---

#### `AG-22` · Mức độ: **High** · Phân loại: **Lỗi đã tồn tại từ trước**
**Lỗ hổng bảo mật JWT/Auth/RateLimit: Access token dùng được như Refresh token, lỗi refresh trả 500, LoginGuard chia đôi hạn mức username/email, IP giả mạo ngoài Cloudflare**

- **File và dòng code:**
  - `src/main/java/org/klkt/klktaccouting/security/JwtUtils.java:78-97,114-122`
  - `src/main/java/org/klkt/klktaccouting/service/auth/AuthService.java:74-81`
  - `src/main/java/org/klkt/klktaccouting/controller/auth/AuthController.java:36-43,87-96`
  - `src/main/java/org/klkt/klktaccouting/web/security/RateLimit.java:32-39`
  - `src/main/java/org/klkt/klktaccouting/controller/commerce/CommercialOperations.java:25-28` (`POST /api/commerce/consultation` không có rate limit)
- **Bằng chứng:**
  1. Access token và refresh token ký chung khóa, không có claim `typ`/`token_use`; `AuthService.refreshToken` chấp nhận access token để sinh cặp token mới.
  2. `AuthService.refreshToken:76` ném `new Exception("Invalid refresh token")` → HTTP 500 thay vì 401/403 (dù `GlobalExceptionHandler` đã có handler cho `TokenRefreshException`).
  3. `AuthController.login` gọi `LoginGuard` bằng chuỗi `username` thô trước khi phân giải email → username, cho phép thử sai gấp đôi ngưỡng bằng cách luân phiên username và email.
  4. `RateLimit.ip` tin tưởng vô điều kiện `CF-Connecting-IP` và phần tử đầu `X-Forwarded-For` nếu chạy sau proxy không phải Cloudflare; `POST /api/commerce/consultation` là `permitAll()` không có rate limit.
- **Ảnh hưởng nghiệp vụ:** Làm yếu khả năng chống brute-force đăng nhập, spam hộp thư vận hành và quản lý vòng đời phiên JWT.
- **Cách tái hiện:** Gửi access token hiện hành vào `POST /api/auth/refresh-token` → nhận cặp token mới 200; gửi token rác → nhận 500.
- **Đề xuất khắc phục:** Gắn claim `typ=access|refresh` và kiểm tra bắt buộc khi refresh; ném `TokenRefreshException`; chuẩn hóa khóa tài khoản về `uid`/`username` (hoặc khóa song song) cho `LoginGuard`; thêm rate limit cho `/api/commerce/consultation` và cấu hình tin cậy proxy rõ ràng theo môi trường.
- **Test cần bổ sung:** Test từ chối dùng access token để refresh, test refresh token lỗi trả 401/403, test brute-force luân phiên email/username.

---

#### `AG-23` · Mức độ: **Medium** · Phân loại: **Lỗi đã tồn tại từ trước**
**Các khiếm khuyết toàn vẹn dữ liệu & nghiệp vụ mang sang từ baseline (`portal-review-v1.sql`, `portal-read-v1.sql`, `commerce-provider-v1.sql`, `CashDeskService`, `SchemaValidationFilter`)**

- **File và dòng code & Bằng chứng:**
  1. **`portal-review-v1.sql:208` (`review_submit_v1`):** `jsonb_array_elements(coalesce(q.payload->tab,'[]'::jsonb))` vỡ với `22023` (HTTP 500) cho toàn đơn vị nếu bất kỳ chứng từ chờ duyệt nào có `"invoiceIn": null` hoặc `"invoiceOut": null` (JSON `null`, khác SQL `NULL`); đồng thời không có khóa/chỉ mục chống hai người gửi trùng số hóa đơn đồng thời. Dòng 13–14 trả `may_sign = null` khi `approved_by IS NULL`; dòng 70–74 (`review_period_v1`) cho khóa cả tháng tương lai (lách kiểm tra ở `PeriodService`).
  2. **`portal-read-v1.sql:258-261` (view `INVENTORY`):** `(o.qty+coalesce(f.prior,0))::text` thiếu `coalesce(o.qty, 0)` → vật tư phát sinh trong kỳ nhưng không có dòng đầu kỳ bị `opening_qty`/`closing_qty = NULL` (khớp ghi nhận "4 trường null trong inventory" tại `be-compatibility.md:52`).
  3. **`commerce-provider-v1.sql:39` (`provider_transition_v1`):** Cho phép khách hàng chuyển `service_request` sang `'resolved'` khi `kind <> 'retention'`, quên loại trừ `'handover'` (trái với `commerce-console-v1.sql:177` loại cả `'retention','handover'`).
  4. **`CashDeskService.java:91-103`:** Đọc `state`/`left_amount` của `orders` trước khi gọi `db.lockid(p)` (`FOR UPDATE`), có thể đề xuất phân bổ trên đơn vừa tất toán đồng thời.
  5. **`SchemaValidationFilter.java:26,64-81`:** `@Order(Ordered.HIGHEST_PRECEDENCE)` chạy trước `CorsFilter` nên lỗi 400 validation thiếu header CORS (như log `BE-04d` đã gặp) và trả `{"error": ...}` trong khi FE `request.js:83` đọc `data.message`.
  6. **`AbstractDatabaseExecutor.java:72-94`:** `executeProcedureWithOutputParams` ghi log `stmt` (chứa dữ liệu tài chính/người dùng) ở mức `INFO`/`WARN` và ném `IllegalArgumentException` nếu `out_data == null`.
  7. **`SignupService.create` (trial):** Khóa advisory theo `uid` nên 2 user khác nhau đăng ký dùng thử cùng 1 MST đồng thời đụng `trial_once_per_mst` (`23505`) trả HTTP 500 thay vì 409.
- **Đề xuất khắc phục:** Xử lý dần theo mức độ ưu tiên — riêng mục (1) `jsonb_typeof` tại `portal-review-v1.sql:208` và mục (3) chặn `'handover'` ở `provider_transition_v1` nhỏ gọn nên sửa ngay trong đợt khắc phục trước khi đóng BE-04; các mục (2), (5), (6), (7) đưa vào kế hoạch xử lý rõ ràng ở BE-NV hoặc backlog kỹ thuật.
- **Test cần bổ sung:** Test gửi chứng từ khi đơn vị có bản nháp chờ duyệt chứa `"invoiceIn": null`; test khách hàng không thể tự `resolved` ticket `handover`; test lỗi 400 của `SchemaValidationFilter` có đủ header CORS.

---

### Nhóm C — Nợ Kỹ thuật & Đề xuất Cải tiến

1. **Tách quyền DB cho bộ test tích hợp:** Cấu hình 2 tài khoản trong test harness (`owner` chỉ cho DDL/fixture setup, `app_role` cho `businessDataSource`) để mọi kiểm thử JUnit phản ánh chính xác quyền chạy thực tế.
2. **Không giữ kết nối DB xuyên suốt I/O mạng ngoài:** `QueueService.deliver` đang giữ khóa `SKIP LOCKED` và kết nối HikariCP trong suốt thời gian gọi Brevo HTTP (timeout 20s) / SMTP — dài hạn nên chuyển sang mẫu `claim (processing + lease_until)` → gửi ngoài transaction → `finish`.
3. **Đóng gói chuẩn hóa cài mới DB sạch (`apply-migrations.py`):** Hiện không thể cài sạch từ DB trống nếu thiếu dump `public` kế toán cũ, và `purchase-workflow.sql` bị bỏ qua hoàn toàn khi `purchase.unit` đã tồn tại (sẽ bỏ lọt sửa đổi function nếu BE-NV2/BE-NV4 sửa file này — cần tách DDL bảng khỏi `CREATE OR REPLACE FUNCTION` hoặc dùng migration mới).
4. **Dọn dẹp nhỏ:** Xóa dòng `.csrf(csrf -> csrf.disable())` trùng tại `SecurityConfig.java:63-64`; loại bỏ cấp phát `new StdDateFormat()` trên từng ô cursor trong `PostgresExecutor.java:72`; cân nhắc bổ sung `FOR SHARE` kiểm tra quyền ở lớp DB cho `catalog_write_v1`, `catalog_copy_v1`, `catalog_add_v1` (`portal-catalog-v1.sql`, hiện khai báo biến `who` nhưng không dùng).

---

## Phần 3 — Kết luận Cuối cùng & Danh sách Bắt buộc Trước khi Tiếp tục

### 3.1. Trả lời 4 câu hỏi chốt

1. **Có chấp nhận kết quả refactor không?**
   **Chưa chấp nhận để đóng/merge nguyên trạng (Conditional Hold).** Công sức chuyển đổi kiến trúc toàn hệ thống sang `Controller → Service → Repository → IDatabaseExecutor → PostgreSQL Procedure` với `JsonNode` và 383 procedure chuẩn hóa đạt mức độ hoàn thiện cao về cấu trúc, không phá vỡ route, bảo toàn tốt luồng mua hàng/portal cốt lõi và nâng cao tính nguyên tử ở nhiều thao tác quản trị. Tuy nhiên, các lỗi hồi quy mức **Critical/High** (`AG-01`, `AG-02`, `AG-03`, `AG-04`, `AG-05`, `AG-06`, `AG-07`, `AG-08`, `AG-09`, `AG-11`) và khoảng trống kiểm thử thực tế (`AG-10`) là rủi ro trực tiếp cho vận hành sản xuất và phải được khắc phục trước khi nghiệm thu.
2. **BE-04 có được phép đóng không?**
   **KHÔNG.** Còn vi phạm trực tiếp tiêu chí kết thúc BE-04 tại mục 9 và mục 10.2: còn lỗi hồi quy ngoài dự kiến (như `TBLCK` → 500), 2 migration mới (26 procedure) chưa chạy DB thật, bộ test tích hợp chưa chạy dưới `app_role`, độ phủ HTTP B2 mới đạt 51/198 tuyến (0% Commerce) và B3 mới đạt 10/198 tuyến, và chưa cô lập hết sai khác digest giữa các clone ở `Notices`/`Periods`/`Portal`.
3. **Có thể chuyển sang BE-NV1 không?**
   **CHƯA.** Phải hoàn tất danh sách sửa bắt buộc và đóng BE-04 trước, sau đó mới chốt mốc sạch và bắt đầu BE-NV1 (L01–L04). Riêng BE-NV5 vẫn giữ trạng thái chờ 2 quyết định của Kế toán trưởng tại mục 7.
4. **Những việc bắt buộc phải sửa trước khi đóng BE-04 và chuyển sang BE-NV1:**

### 3.2. Danh mục việc bắt buộc (Mandatory Gate trước khi đóng BE-04)

| Ưu tiên | Mã lỗi | Việc bắt buộc phải làm | Tiêu chí xác nhận đạt |
|---|---|---|---|
| **P0** | `AG-01`, `AG-03`, `AG-12` | Sửa xử lý ngoại lệ `VoucherErrors`, `KLKTCateController`, `CommerceErrors` và `opening_change_v1` (`V0403`): không re-throw `SQLException` làm gãy `GlobalExceptionHandler`; ánh xạ chuẩn `TBLCK` → 409, `V0403` → 403, gắn `@Order`, dùng `PostgresErrors.message(...)`, giữ JSON `{"message":...}` cho `/api/cate/*`. | Test tích hợp `TBLCK` trên `/api/core/upsert-tax-doc`, `/api/portal/voucher-reviews/{id}`, `/api/cate/edit/*` trả 409 đúng thông điệp; `opening_change_v1` trả 403; không lộ stack PL/pgSQL. |
| **P0** | `AG-02` | Sửa poison-pill hàng đợi mail (`QueueService`/`MailDataService`/`MailModels`/`MailQueueJob`): không để lỗi lookup làm abort/rollbackOnly transaction của `QueueService.deliver`, và bọc `try/catch` từng phần tử trong vòng lặp `MailQueueJob`. | Test DB thật với 1 bản ghi `mail_outbox` sai UUID đứng trước 1 bản ghi hợp lệ: dòng sai chuyển `obsolete`/`failed`, dòng hợp lệ gửi thành công. |
| **P0** | `AG-06`, `AG-17` | Sửa `grants.sql` (đưa `COMMIT;` duy nhất xuống cuối file); giải quyết dứt điểm quyền `app_role` cho `portal_v2.metadata_write_v1` (và chạy kiểm tra trên `app_role`). | `grants.sql` nguyên tử 1 transaction; test `/api/cate/*` chạy dưới `tb_app` đạt đúng chính sách quyền. |
| **P1** | `AG-04`, `AG-13` | Đồng bộ khóa `pg_advisory_xact_lock(hashtextextended(book,1))` và thứ tự khóa giữa `unit_role_v1`, `membership_leave_v1`, `membership_transfer_v1`; bổ sung re-check `target_role = 'accountant'`, `owner`, `home` dưới `FOR UPDATE`. | Test concurrency 2 luồng không deadlock (`40P01`) và không khôi phục được người vừa bị thu hồi quyền. |
| **P1** | `AG-07`, `AG-08`, `AG-11` | Bảo toàn vi giây `workspace.ends` trong `SettlementService` (và rà soát `PostgresExecutor.readCursor`); chuẩn hóa `stripTrailingZeros()` + chặn số quá lớn/khoa học trong `OpeningService`; sửa `NULLS LAST`, `coalesce(title,'')` và `unread` boolean trong `portal-notices-v1.sql`. | Test `addon` `months=0` giữ nguyên vi giây `workspace.ends` & không trùng `E15`; test `15000000.000` được chấp nhận và `1e100` trả 422; test `notices` với `null` đạt chuẩn. |
| **P1** | `AG-05`, `AG-09` | Xử lý rủi ro hiệu năng/OOM trước khi triển khai thật: kiểm tra quyền/trạng thái trước khi đọc `MultipartFile` ở 4 endpoint upload và loại bỏ khuếch đại Base64-in-JSONB cho file lớn trên container 512MB; loại bỏ phân trang `ctid` bậc hai giữ `REPEATABLE READ` qua HTTP ở `ExportService` + không đóng ZIP hợp lệ giả khi lỗi giữa chừng. | Test upload sai quyền trả 404/409 không cấp phát RAM file; test tải nhiều file trong `-Xmx256m` không OOM; test export sổ lớn không tăng tuyến tính bậc hai và ngắt lỗi không sinh ZIP lành giả. |
| **P1** | `AG-15`, `AG-16`, `AG-18` | Đặt `REQUIRES_NEW` cho `RateService.hit`; sửa kiểm tra `input.isObject()`, `column_searchs`/`column_primarys` rỗng ở `portal-metadata-v1.sql`, `.required(0)` ở `AccountService`, `version` số nguyên ở `EnrollmentService`, `OpenApiConfig` `hasNonNull`, và bọc `try/catch` trong `ProvisioningService.afterReceipt` + guard `AfterCommit`. | Toàn bộ negative/boundary test và test lỗi sau commit đều đạt. |
| **P1** | `AG-10` | Hoàn thiện cổng bằng chứng BE-04: (1) chạy kiểm thử tích hợp dưới `tb_app` (tách khỏi owner DDL), (2) nối 5 script `.mjs` còn lại vào `compatibility-round.ps1`, (3) bổ sung test DB thật + HTTP cho `commerce-registration-v1` (13 proc), `commerce-provider-v1` (13 proc), `C008/C011/C013/C014`, `C132/C133` direct write, `/api/dm/*` write, nhóm Commerce Ops/Workspace cốt lõi, (4) mở rộng kiểm thử quay lui B3 và chạy lại trọn vòng A/B1/B2/B3 + `ArchitectureCheck --all`. | 0 procedure mới chưa chạy DB thật; `tb_app` kiểm chứng đầy đủ; tỷ lệ phủ tuyến HTTP B2 & B3 đạt ngưỡng nghiệm thu của chủ dự án; chạy lại `qn_acc`/DB thử đồng bộ cả `product-v5.sql`. |

*(Các lỗ hổng pre-existing `AG-20`, `AG-21`, `AG-22`, `AG-23` nên được chốt phạm vi sửa ngay cùng vòng dọn kỹ thuật hoặc tách mã việc ưu tiên ngay đầu BE-NV1 sau khi xác nhận tác động hợp đồng với FE.)*
