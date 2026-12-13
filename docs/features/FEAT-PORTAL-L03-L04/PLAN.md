# PLAN — FEAT-PORTAL-L03-L04 (Đợt B1: `BE-NV1` + `FE-NV1` + Đồng bộ SSOT Git)

| Thuộc tính | Giá trị |
|---|---|
| **Feature ID** | `FEAT-PORTAL-L03-L04` (`BE-NV1` + `FE-NV1`) |
| **Phiên bản** | `Rev 2` *(Đã xử lý 7/7 góp ý `F-01..F-07`, Antigravity Design Review R2/2 `approved`)* |
| **Trạng thái** | `APPROVED` *(Human Gate 1 phê duyệt 2026-12-13 21:28 +07:00)* |
| **Base BE (`klktaccouting-v2`)** | `feature/trustbook-commerce` @ `9a43b640b51d0efcedb2801895671253f0daab30` |
| **Base FE (`klkt-accouting-web-v2`)** | `feature/trustbook-commerce` @ `598821dcdbe2fd2495eb8247c3d747dfad557032` |
| **Chiến lược thực thi** | 2 Codex worker song song trên 2 repo tách biệt (tuân thủ Concurrency Cap ≤ 2) sau khi Human duyệt Gate 1 |
| **Quy ước đặt tên thẻ Board** | `[DEV-BE] FEAT-PORTAL-L03-L04 ...`, `[DEV-FE] FEAT-PORTAL-L03-L04 ...`, `[QA/TEST] FEAT-PORTAL-L03-L04 ...` (theo `.agents/roles/orchestrator.md`) |
| **Reviewer độc lập** | Antigravity (`agy`) chạy dạng **Chat worker riêng (`--mode chat --output artifact`)**, tối đa 2 vòng |
| **Quy tắc SSOT Git** | Mọi `SPEC.md` / `PLAN.md` và cập nhật trạng thái (`PLAN-PHASE-B.md`, `FEAT-VOUCHER-UX-01/PLAN.md`, bảng tiến độ chung) được commit thẳng lên Git trong đúng PR của đợt B1 |

---

## 1. Bảng Công việc & Sở hữu Phạm vi (Task Breakdown & Owned Paths)

| Task ID | Repo & Nhánh mục tiêu | Worker | Phạm vi file sở hữu (`Owned Paths`) | Deliverables & Ghi chú |
|---|---|---|---|---|
| **TASK-B1-00** | Artifacts Orchestrator | Orchestrator + Antigravity (`agy`) | `SPEC-B1-L03-L04.md`, `PLAN-B1-L03-L04.md`, `DESIGN-REVIEW-B1-R1.md` | Thiết kế + Design Review độc lập (tối đa 2 vòng) → **DỪNG Human Gate 1**. |
| **TASK-B1-BE** | `klktaccouting-v2`<br>`feat/FEAT-PORTAL-L03-L04-be`<br>(từ `9a43b640`) | Codex Worker 1<br>(`[DEV-BE]`) | **Commit #1 (`spec_commit` — SSOT Sync + Approved Spec)**:<br>• `docs/features/FEAT-PORTAL-L03-L04/SPEC.md` *(new)*<br>• `docs/features/FEAT-PORTAL-L03-L04/PLAN.md` *(new)*<br>• `docs/PLAN-PHASE-B.md` *(new — đồng bộ từ artifact `qn-3/PLAN-PHASE-B.md`, `F-04`)*<br>• `docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md` *(đánh dấu `BE-00..BE-04`, `BE-04a..d`, `CI` → Hoàn thành `9a43b640`)*<br><br>**Implementation Commits**:<br>• `src/main/resources/db/portal-partner-search-v1.sql` *(new)*<br>• `src/main/resources/db/portal-actions-v1.sql`<br>• `src/main/resources/db/grants.sql`<br>• `deploy/render/apply-migrations.py`<br>• `src/main/java/org/klkt/klktaccouting/repository/catalog/CateRepository.java`<br>• `src/main/java/org/klkt/klktaccouting/service/catalog/CateService.java`<br>• `src/main/java/org/klkt/klktaccouting/service/portal/PortalActionService.java`<br>• `src/main/java/org/klkt/klktaccouting/service/portal/BookAccessService.java`<br>• `src/main/java/org/klkt/klktaccouting/security/SubscriptionAccess.java`<br>• `src/test/java/org/klkt/klktaccouting/portal/ScratchDatabaseTest.java` *(mở rộng regex `.+/(trustbook_test\|trustbook_agent_test)` & giữ `public` để test gói khác dùng được — `F-02`)*<br>• `src/test/java/org/klkt/klktaccouting/catalog/PartnerSearchTests.java` *(new)*<br>• `src/test/java/org/klkt/klktaccouting/portal/PortalAccessTests.java` *(mở rộng test L04 `units_v1` & `SubscriptionAccess`)*<br>• `docs/be-call-paths.md` *(nếu `python tools/route_trace.py` cập nhật đường gọi mới)*<br>• `docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md` *(cập nhật dòng `L03`, `L04`, `BE-NV1` sang `BE đã kiểm thử · Chờ FE/UAT` & thêm dòng Nhật ký bàn giao theo `klktaccouting-v2/AGENTS.md` — `F-04`)* | 1. Commit #1 khóa `spec_commit` + tạo `docs/PLAN-PHASE-B.md` + chốt `BE-04` trong bảng tiến độ.<br>2. Implement L03 (`portal_v2.partner_search_v1`) + L04 (`portal_v2.units_v1`, `BookAccessService` check `archived` trước `expired`, `SubscriptionAccess`, `PortalActionService.units` dùng `deepCopy`).<br>3. Viết test hồi quy đầy đủ (unit + DB cô lập `trustbook_test`/`trustbook_agent_test`, kiểm `Tests run > 0, Skipped = 0`, KHÔNG đụng `qn_acc`).<br>4. Cập nhật `docs/features/FEAT-PORTAL-L03-L04/PLAN.md` và dòng `L03`/`L04`/`BE-NV1` + nhật ký bàn giao trong cùng PR trước khi mở PR (không merge). |
| **TASK-B1-FE** | `klkt-accouting-web-v2`<br>`feat/FEAT-PORTAL-L03-L04-fe`<br>(từ `598821dc`) | Codex Worker 2<br>(`[DEV-FE]`) | **Commit #1 (`spec_commit` — SSOT Sync + Approved Spec)**:<br>• `docs/features/FEAT-PORTAL-L03-L04/SPEC.md` *(new)*<br>• `docs/features/FEAT-PORTAL-L03-L04/PLAN.md` *(new)*<br>• `docs/features/FEAT-VOUCHER-UX-01/PLAN.md` *(cập nhật `COMPLETED`, PR #1 merge `598821dc` & `TASK-04`)*<br><br>**Implementation Commits**:<br>• `src/views/danhmucchung/dm-nha-cungcap/index.vue`<br>• `src/views/danhmucchung/dm-khachhang/index.vue`<br>• `src/utils/unit-switch.js` *(new)*<br>• `src/views/portal/Units.vue`<br>• `src/views/portal/EnterBook.vue`<br>• `src/views/portal/UnitWorkload.vue`<br>• `src/views/portal/Dashboard.vue`<br>• `src/views/commerce/Service.vue`<br>• `src/utils/request.js`<br>• `src/permission.js`<br>• `tests/unit/components/PartnerSearch.spec.js` *(new)*<br>• `tests/unit/components/UnitsAccess.spec.js` *(new)*<br>• `tests/unit/utils/request-revoked.spec.js` *(mở rộng 3 case `book_access_archived` với `jest.resetModules()` — `F-03`)* | 1. Commit #1 khóa `spec_commit` + đồng bộ `FEAT-VOUCHER-UX-01/PLAN.md` (`COMPLETED`).<br>2. Implement L03 (Nhà cung cấp + Khách hàng với `requestSeq` ở `try`/`catch`/`finally` & hồi phục trang vượt biên) + L04 (`unit-switch.js`, `Units.vue` với `<row-action>` icon khóa + chỉ mount `<unit-workload>` khi vào được sổ, `EnterBook`, `UnitWorkload`, `Dashboard`, `Service.vue` `async openBook`, `request.js` hash regex, `permission.js`).<br>3. Viết Jest unit tests đầy đủ; bảo toàn `ProductWave1.spec.js`, `ProductWave4.spec.js`, `portal-style.spec.js`, `request-revoked.spec.js`, `request-scope.spec.js`.<br>4. Cập nhật `docs/features/FEAT-PORTAL-L03-L04/PLAN.md` ngay trong PR trước khi mở PR (không merge). |
| **TASK-B1-REV** | Cả 2 PR (`trustbook-api` & `trustbook-fe`) | Antigravity (`agy`, Chat worker)<br>(`[QA/TEST]`) | Read-only (không sửa code repo) | Independent Code & Security Review cho cả 2 PR (tối đa 2 vòng) → **DỪNG Human Gate 2** kèm lệnh đồng bộ về `D:\Personal\Projects\2025\qn\`. |

---

## 2. Kế hoạch Kiểm chứng Bắt buộc (Verification Matrix)

### 2.1. Backend (`klktaccouting-v2`) — Bắt buộc dùng **JDK 17** (`C:\Program Files\Java\jdk-17`)
1. `java tools/ArchitectureCheck.java --base 9a43b640b51d0efcedb2801895671253f0daab30` → **0 vi phạm**.
2. `java tools/ArchitectureCheck.java --all` → **0 vi phạm**.
3. `python tools/test_architecture.py` → **PASS (3/3)**.
4. `mvn -DskipTests package` → **PASS**.
5. Non-DB unit/contract tests: `RouteContractTests` (198 routes không đổi), unit/mock test cho `CateService` / `BookAccessService` / `SubscriptionAccess` / `PortalActionService`, `SchemaValidationFilterCorsTests`, `ProviderRulesTests` → **PASS** (`Tests run > 0, Skipped = 0`).
6. **Isolated DB integration tests (`F-02` — Chống skip ngầm)**:
   - Chỉ chạy trên DB test cô lập hợp lệ được phép trong `ScratchDatabaseTest` (`.+/(trustbook_test|trustbook_agent_test)`, dùng biến môi trường `TB_TEST_JDBC_URL`, `TB_TEST_DB_USER`, `TB_TEST_DB_PASSWORD`; **TUYỆT ĐỐI KHÔNG chạm `qn_acc`**).
   - Trước khi chạy test DB, xác minh các migration liên quan (`portal-v2`, `commerce`, `commerce-v2`, `portal-access-v1`, `portal-actions-v1`, `portal-partner-search-v1`, `grants.sql`) và bảng danh mục `tbldmnhacungcap` / `tbldmkhachhang` đã tồn tại trên DB test cô lập; chạy `portal-partner-search-v1.sql` + `portal-actions-v1.sql` + `grants.sql` **2 lần liên tiếp** để xác nhận idempotency.
   - Chạy `PartnerSearchTests` (tên đầy đủ, một phần tên không phân biệt hoa thường, MST đối tác, `%`/`_`/`\`, `trang_thai` rỗng/sai kiểu, `page`/`size` sai kiểu, payload cũ `mst_kh_ncc == ten_congty`, phân trang & `total`, cô lập 2 MST trùng tên, bỏ qua `mst` giả trong body) và `PortalAccessTests` (4 trạng thái `active`, `read_only`, `expired`, `archived` trên `units_v1`, đơn vị legacy không nằm trong `commerce.unit`, và `SubscriptionAccess` trả 403 kèm `code: "book_access_archived"` cho **cả Đọc lẫn Ghi** trên đơn vị `archived`, `"book_subscription_expired"` và `"book_read_only"` cho thao tác Ghi).
   - **Cổng kiểm chứng chống skip ngầm**: bắt buộc xác nhận `Tests run > 0, Failures = 0, Errors = 0, Skipped = 0` trong báo cáo Maven cho cả `PartnerSearchTests` và `PortalAccessTests`. Nếu môi trường worker không có DB test cô lập hợp lệ khiến các test DB bị skip, bắt buộc báo **`UNVERIFIED`** rõ ràng (tuyệt đối không báo PASS và không chạm `qn_acc`).
7. **Lưu ý script baseline cũ (`F-07`)**: Sau khi hoàn tất L04, 2 script đối chiếu lịch sử của BE-04 là `src/test/purchase-browser.cjs --portal-baseline` (vốn dùng để tái hiện lỗi cũ L01/L02/L04) và digest SHA-256 ở cuối `src/test/portal-actions.mjs` (thay đổi do thêm 6 trường mới vào `/portal/access/units`) không còn khớp hash cũ — đây là thay đổi có chủ đích, đã ghi nhận trước để tránh nhầm lẫn khi UAT.

### 2.2. Frontend (`klkt-accouting-web-v2`) — `$env:NODE_OPTIONS = '--openssl-legacy-provider'`
1. `npx.cmd eslint --no-ignore <tất cả file .js/.vue đã thêm/sửa>` → **0 errors, 0 warnings** *(ghi kèm kết quả baseline `npm.cmd run lint` bị chặn bởi `.eslintignore` có `src/*`, không sửa `.eslintignore`/`package.json`)*.
2. `npm.cmd run test:unit` → **100% PASS**, bắt buộc bao gồm:
   - Các bộ kiểm thử tĩnh/quy ước hiện hữu (`F-06`): `tests/unit/portal-style.spec.js` (quét `Service.vue`), `tests/unit/components/ProductWave1.spec.js` (quét `EnterBook.vue`), `tests/unit/components/ProductWave4.spec.js` (quét `Units.vue` — giữ `<row-action>` icon), `tests/unit/utils/request-scope.spec.js`.
   - `tests/unit/utils/request-revoked.spec.js` (`F-03`): cô lập trạng thái module bằng `jest.resetModules()`, reset `window.location.hash` & `sessionStorage`, phủ đủ 3 ca `book_access_archived` (delegated → `setUnit('')` + redirect; home ở `#/dashboard` → không `setUnit('')` + redirect; đang ở `#/portal/units?...` → không reload lặp).
   - 2 bộ test mới: `PartnerSearch.spec.js` (L03 NCC/KH: `keyword`, reset `page=1`, `requestSeq` ở `try`/`catch`/`finally`, hồi phục trang vượt biên) và `UnitsAccess.spec.js` (L04: hiển thị tách cột Vai trò & Tình trạng sổ + lý do ngay trên dòng, chặn chuyển `9900001011` kể cả race condition sau khi tải danh sách và giữ nguyên `active`/`activeYear`, chuyển thành công `9900001014`, không mount `UnitWorkload` khi đơn vị hiện tại `archived`, `EnterBook`/`Service.openBook`/`UnitWorkload`/`permission.enterOnlyUnit`).
3. `npm.cmd run build:prod` → **PASS (exit 0)**.

---

## 3. Cổng Phê duyệt & Ràng buộc Dừng (Gates)

- **Gate 1 (Design Approval — Điểm dừng hiện tại)**:
  - Hoàn tất Antigravity Design Review R2/2 (`approved` trên Rev 2).
  - Trình PO duyệt trước khi spawn bất kỳ Codex worker nào.
- **Gate 2 (UAT Acceptance & Merge Approval)**:
  - Chỉ trình sau khi cả 2 PR (BE & FE) xanh đầy đủ verification gates và Antigravity Code Review (Chat worker `[QA/TEST]`) trả về **`approved`** trên đúng commit SHA cuối cùng của cả 2 PR.
  - Kèm sẵn lệnh Git đồng bộ về thư mục gốc `D:\Personal\Projects\2025\qn\klktaccouting-v2` và `D:\Personal\Projects\2025\qn\klkt-accouting-web-v2` để PO chạy UAT tổng thể trên `9900001011`, `9900001014`, và tìm kiếm `"Nhà cung cấp thử 7"` / `"9900000007"` trước khi tự merge.
  - **Không tự merge PR** trong mọi trường hợp.

---

## 4. Theo dõi Tiến độ Thực thi (Sẽ cập nhật trực tiếp trong PR để Git là SSOT)

- [x] `TASK-B1-00`: Design Review Antigravity (`approved`) & Human Gate 1 phê duyệt
- [ ] `TASK-B1-BE`: `spec_commit` + đồng bộ `PLAN-PHASE-B.md` & bảng `BE-04`/`L03`/`L04`/`BE-NV1` + implement L03/L04 BE + mở PR `trustbook-api`
- [ ] `TASK-B1-FE`: `spec_commit` + đồng bộ `FEAT-VOUCHER-UX-01/PLAN.md` (`COMPLETED`) + implement L03/L04 FE + mở PR `trustbook-fe`
- [ ] `TASK-B1-REV`: Antigravity Independent Code Review (`approved` trên cả 2 PR)
- [ ] `Gate 2`: Human UAT (L03 + L04 trên local `D:\Personal\Projects\2025\qn\`) & Merge PR BE + FE
