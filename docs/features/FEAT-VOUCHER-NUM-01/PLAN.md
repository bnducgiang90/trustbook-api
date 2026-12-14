# PLAN — FEAT-VOUCHER-NUM-01 (Đợt B2: `BE-NV2` + `FE-NV2` — Cấp Số Chứng từ & STT Ghi sổ)

| Thuộc tính | Giá trị |
|---|---|
| **Feature ID** | `FEAT-VOUCHER-NUM-01` (`BE-NV2` + `FE-NV2`) |
| **Phiên bản** | `Rev 2` *(Đã xử lý 9/9 góp ý `F-01..F-09`, Antigravity Design Review R2/2 `approved`)* |
| **Trạng thái** | `COMPLETED` · BE PR #5 4599515, FE PR #3 264e581, Render PORTAL_REV PR #6 46236f57 đã merge. Local và Aiven UAT đạt (14/12/2026). *(Human Gate 1 phê duyệt 2026-12-14 09:35 +07:00)* |
| **Base BE (`klktaccouting-v2`)** | `feature/trustbook-commerce` @ `22cc2d91b2b799ea7d412963a6be334e5b95452c` |
| **Base FE (`klkt-accouting-web-v2`)** | `feature/trustbook-commerce` @ `93b048992bc325bd2f4704fcbfbcda9b38313adf` |
| **Chiến lược thực thi** | 2 Codex worker song song trên 2 repo tách biệt (Concurrency Cap ≤ 2) sau khi Human duyệt Gate 1 |
| **Quy ước đặt tên thẻ Board** | `[SA/TL] FEAT-VOUCHER-NUM-01 ...`, `[DEV-BE] FEAT-VOUCHER-NUM-01 ...`, `[DEV-FE] FEAT-VOUCHER-NUM-01 ...`, `[QA/TEST] FEAT-VOUCHER-NUM-01 ...` |
| **Reviewer độc lập** | Antigravity (`agy`) dạng **Chat worker riêng (`--mode chat --output artifact`)**, tối đa 2 vòng |
| **Quy tắc SSOT Git** | Commit thẳng `SPEC.md` + `PLAN.md` (`spec_commit`), cập nhật `docs/PLAN-PHASE-B.md` & `docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md` (chốt B1 Hoàn thành & mở tiến độ B2) ngay trong PR |

---

## 1. Bảng Công việc & Sở hữu Phạm vi (Task Breakdown & Owned Paths)

| Task ID | Repo & Nhánh mục tiêu | Worker | Phạm vi file sở hữu (`Owned Paths`) | Deliverables & Ghi chú |
|---|---|---|---|---|
| **TASK-B2-00** | Artifacts Orchestrator | Orchestrator + Antigravity (`[SA/TL]`) | `SPEC-B2-VOUCHER-NUM.md`, `PLAN-B2-VOUCHER-NUM.md`, `DESIGN-REVIEW-B2-R1.md` | Thiết kế + Design Review độc lập (tối đa 2 vòng) → **DỪNG Human Gate 1**. |
| **TASK-B2-BE** | `klktaccouting-v2`<br>`feat/FEAT-VOUCHER-NUM-01-be`<br>(từ `22cc2d91`) | Codex Worker 1<br>(`[DEV-BE]`) | **Commit #1 (`spec_commit` — SSOT Sync + Approved Spec)**:<br>• `docs/features/FEAT-VOUCHER-NUM-01/SPEC.md` *(new)*<br>• `docs/features/FEAT-VOUCHER-NUM-01/PLAN.md` *(new)*<br>• `docs/PLAN-PHASE-B.md` *(cập nhật B1 Hoàn thành `5940578`/`93b0489`/`22cc2d91`, B2 đang triển khai)*<br>• `docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md` *(chốt dòng `L03`, `L04`, `BE-NV1` → Hoàn thành sau UAT + Aiven/Render)*<br><br>**Implementation Commits**:<br>• `src/main/resources/db/portal-voucher-numbering-v1.sql` *(new)*<br>• `src/main/resources/db/rollback/portal-voucher-numbering-v1-rollback.sql` *(new — `F-03`)*<br>• `src/main/resources/db/portal-review-v1.sql`<br>• `src/main/resources/db/purchase-api-v1.sql`<br>• `src/main/resources/db/grants.sql` *(`REVOKE` bảng đặt bên trong `BEGIN..COMMIT` + `GRANT EXECUTE` 3 hàm — `F-05`)*<br>• `deploy/render/apply-migrations.py`<br>• `src/main/java/org/klkt/klktaccouting/controller/voucher/VoucherErrors.java` *(`TBLCK` → 409, `22023` → 400 — `F-01`)*<br>• `src/main/java/org/klkt/klktaccouting/controller/purchase/PurchaseController.java` *(`TBLCK` → 409, `22023` → 400 — `F-01`)*<br>• `src/main/java/org/klkt/klktaccouting/service/portal/VoucherService.java` *(`rollbackFor = Exception.class`)*<br>• `src/main/java/org/klkt/klktaccouting/service/purchase/PurchaseService.java` *(`rollbackFor = Exception.class`)*<br>• `src/main/java/org/klkt/klktaccouting/service/voucher/CoreService.java` *(`rollbackFor = Exception.class` — `F-09`)*<br>• `src/test/java/org/klkt/klktaccouting/portal/VoucherNumberingTests.java` *(new — non-DB unit/MockMvc tests, gồm `TBLCK` → 409 & `22023` → 400 cho cả `VoucherErrors` & `PurchaseController` — `F-01`)*<br>• `src/test/java/org/klkt/klktaccouting/portal/VoucherNumberingDatabaseTests.java` *(new — `@ScratchDatabaseTest` DB integration, lazy seeding `TS+`, concurrency & rollback tests — `F-02`, `F-03`)*<br>• `docs/be-call-paths.md` *(cập nhật bằng `python tools/route_trace.py` nếu thay đổi quan hệ)*<br>• `docs/features/FEAT-VOUCHER-NUM-01/PLAN.md` *(tick `TASK-B2-BE` done trong PR)*<br>• `docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md` *(cập nhật dòng `BE-NV2` sang `BE đã kiểm thử · Chờ FE/UAT` + dòng Nhật ký bàn giao)* | 1. Commit #1 khóa `spec_commit` + đóng B1 trong SSOT docs.<br>2. Implement `portal-voucher-numbering-v1.sql` (`voucher_counter`, `voucher_number_registry`, 3 hàm cấp số dùng khớp literal + double-checked lock + `GREATEST(0, ...)` + `ERRCODE = '22023'`, cập nhật 5 hàm `post_voucher`/`post_receipt`/`change_receipt`/`workspace`/`pay`, 3 trigger `DROP TRIGGER IF EXISTS` + chặn đổi `mst`), script rollback `portal-voucher-numbering-v1-rollback.sql`, `portal-review-v1.sql`, `purchase-api-v1.sql`, `grants.sql`, `apply-migrations.py`, và ánh xạ `TBLCK` → 409 trên `VoucherErrors` & `PurchaseController`.<br>3. Viết test đầy đủ cho AC-NUM-01..08.<br>4. Mở PR vào `feature/trustbook-commerce` của `trustbook-api` (KHÔNG merge). |
| **TASK-B2-FE** | `klkt-accouting-web-v2`<br>`feat/FEAT-VOUCHER-NUM-01-fe`<br>(từ `93b04899`) | Codex Worker 2<br>(`[DEV-FE]`) | **Commit #1 (`spec_commit` — Approved Spec)**:<br>• `docs/features/FEAT-VOUCHER-NUM-01/SPEC.md` *(new)*<br>• `docs/features/FEAT-VOUCHER-NUM-01/PLAN.md` *(new)*<br>• `docs/features/FEAT-PORTAL-L03-L04/PLAN.md` *(cập nhật trạng thái `COMPLETED` sau UAT & merge `93b04899`)*<br><br>**Implementation Commits**:<br>• `src/views/portal/VoucherReviews.vue`<br>• `src/views/portal/Drafts.vue`<br>• `src/views/purchases/index.vue`<br>• `src/views/purchases/ReceiptForm.vue`<br>• `tests/unit/components/VoucherNumbering.spec.js` *(new)*<br>• `tests/unit/components/VoucherDrafts.spec.js` *(mở rộng case xóa số ở `payload`/`payload.header`, tải `reviewMeta` an toàn chống race/lỗi, hiển thị `voucher_number`/`stt_gs` thật & `hienSoChungTu` chỉ điều khiển hiển thị)*<br>• `docs/features/FEAT-VOUCHER-NUM-01/PLAN.md` *(tick `TASK-B2-FE` done trong PR)* | 1. Commit #1 khóa `spec_commit` + chốt `FEAT-PORTAL-L03-L04/PLAN.md` `COMPLETED`.<br>2. Hiển thị `voucher_number` & `stt_gs` thật từ API trên `VoucherReviews.vue` (phòng vệ `$message`), `Drafts.vue` (xóa số cả `payload`/`payload.header`, guard `reviewMeta`, không em-dash), `purchases/index.vue`, `ReceiptForm.vue` (đổi `<h2>` không hiện `PN-1` trên nháp).<br>3. Bảo toàn tuyệt đối `tests/unit/portal-style.spec.js` (`Drafts.vue`, `purchase.scss`) & `tests/unit/components/ProductWave4.spec.js:226`.<br>4. Mở PR vào `feature/trustbook-commerce` của `trustbook-fe` (KHÔNG merge). |
| **TASK-B2-REV** | Cả 2 PR (`trustbook-api` & `trustbook-fe`) | Antigravity (`agy`, Chat worker)<br>(`[QA/TEST]`) | Read-only (không sửa code repo) | Independent Code & Security Review cho cả 2 PR (tối đa 2 vòng) → **DỪNG Human Gate 2** kèm lệnh đồng bộ về `D:\Personal\Projects\2025\qn\` & hướng dẫn áp migration local/Aiven. |

---

## 2. Kế hoạch Kiểm chứng Bắt buộc (Verification Matrix)

### 2.1. Backend (`klktaccouting-v2`) — Bắt buộc dùng **JDK 17** (`C:\Program Files\Java\jdk-17`)
1. `java tools/ArchitectureCheck.java --base 22cc2d91b2b799ea7d412963a6be334e5b95452c` → **0 vi phạm**.
2. `java tools/ArchitectureCheck.java --all` → **0 vi phạm**.
3. `python tools/test_architecture.py` → **PASS (3/3)**.
4. `python tools/route_trace.py` → xác nhận 202 routes/jobs, không trùng tên procedure.
5. `mvn -DskipTests package` → **PASS**.
6. **Non-DB tests**: `-Dtest=RouteContractTests,SchemaValidationFilterCorsTests,ProviderRulesTests,PartnerSearchTests,VoucherNumberingTests` *(lưu ý `PartnerSearchTests` chạy lớp non-DB trong `PartnerSearchTests.java` — `F-08`)* → `Tests run > 0, Failures = 0, Errors = 0, Skipped = 0` (gồm 198 routes và MockMvc/unit xác nhận `SQLSTATE = 'TBLCK'` → **HTTP `409`** & `22023` → **HTTP `400`** kèm `$.message` trên cả `VoucherErrors` và `PurchaseController` — `F-01`).
7. **Isolated DB integration, concurrency & idempotency tests (`VoucherNumberingDatabaseTests.java`)**:
   - CHỈ chạy trên DB test cô lập hợp lệ (`TB_TEST_JDBC_URL` khớp `.+/(trustbook_test|trustbook_agent_test)`, **TUYỆT ĐỐI KHÔNG chạm `qn_acc`**).
   - Xác minh chạy lặp chuỗi **`purchase-ledger.sql` → `uat-workflow.sql` → `portal-voucher-numbering-v1.sql` → `portal-review-v1.sql` → `purchase-api-v1.sql` → `grants.sql` (2 lần liên tiếp — `F-03`)** để chứng minh idempotency và trạng thái cuối cùng đúng bản B2.
   - Kiểm thử đủ AC-NUM-01..08: tách 2 MST / 2 năm / 2 loại phiếu, dùng chung `PN` & `BOOK_STT` giữa luồng chung + mua hàng + thanh toán, ký cấp hai Pro (`signing_required`), đồng thời 2 thread (`ExecutorService` + `CountDownLatch`), hủy nháp không nhảy số, ghi sổ lỗi rollback giữ `voucher_number` & không tiêu thụ `stt_gs`, retry `approve`/`sign`/`post`/`APPROVE`/`POST`/`pay`, nhập lùi ngày, chặn Admin đánh lại số (`TBLCK` → HTTP 409 kể cả đổi `mst`), khởi tạo tiếp sau `MAX` lịch sử bằng so khớp literal cho cả `PC25-12` → `PC25-13` và **`TS+25-3` → `TS+25-4`** (`F-02`), phiếu `APPROVED` lịch sử không hiện số giả `'PN-N'` (`F-04`), và kiểm chứng `portal-voucher-numbering-v1-rollback.sql` cú pháp hợp lệ.
   - **Cổng chống skip ngầm**: bắt buộc `Tests run > 0, Skipped = 0`; nếu worker không có `TB_TEST_JDBC_URL`, ghi minh bạch **`UNVERIFIED`** (tuyệt đối không báo PASS giả và không chạm `qn_acc`).
8. **Lưu ý script baseline lịch sử BE-04 (`F-08`)**:
   - `src/test/review-contract.mjs:45-46` có `assert.deepEqual(..., {state:'approved',version:4})` vốn kiểm hợp đồng cũ trước khi `review_decide_v1` trả thêm `voucher_number`, `header_id`, `stt_gs`.
   - `src/test/purchase-contract.mjs:63` băm SHA-256 toàn bộ phản hồi `workspace` (gồm `docs` và `payments`), nên việc thêm `voucher_number` & `stt_gs` sẽ đổi digest lịch sử (trong khi các assertion nghiệp vụ dòng 41–60 và `purchase.pay_v1` vẫn giữ nguyên tương thích).

### 2.2. Frontend (`klkt-accouting-web-v2`) — `$env:NODE_OPTIONS = '--openssl-legacy-provider'`
1. Ghi nhận baseline `npm.cmd run lint` (bị chặn bởi `.eslintignore` có `src/*`, KHÔNG sửa `.eslintignore`/`package.json`) và chạy **`npx.cmd eslint --no-ignore --max-warnings 0`** trên toàn bộ file `.js`/`.vue` đã thêm/sửa → **0 errors, 0 warnings**.
2. `npm.cmd run test:unit` → **100% PASS**, bắt buộc bao gồm:
   - `VoucherNumbering.spec.js` *(new)*: phủ `VoucherReviews.vue` (cột Số chứng từ & STT ghi sổ, chờ ký cấp hai, reload hiển thị số vừa cấp, an toàn khi không mock `$message`), `purchases/index.vue` & `ReceiptForm.vue` (`Chưa cấp` / `'Phiếu nhập kho (chưa cấp số)'` trước duyệt, `PN26-1` & `stt_gs` sau duyệt/ghi sổ, tìm theo `voucher_number`/`code`, hiển thị `payments.voucher_number`).
   - `VoucherDrafts.spec.js`: bảo toàn toàn bộ ca Phần A + mở rộng ca xóa số ở cả `payload` & `payload.header`, tải `reviewMeta` chỉ cho nháp đã lưu / reset khi `fresh()` / chống race & bỏ qua lỗi, hiển thị `voucher_number`/`stt_gs` thật và `hienSoChungTu` chỉ điều khiển hiển thị.
   - Các bộ kiểm thử tĩnh hiện hữu: `tests/unit/portal-style.spec.js`, `tests/unit/components/ProductWave1.spec.js`, `tests/unit/components/ProductWave4.spec.js` (dòng 226), `PartnerSearch.spec.js`, `UnitsAccess.spec.js`, `request-revoked.spec.js`.
3. `npm.cmd run build:prod` → **PASS (exit 0)**.

---

## 3. Cổng Phê duyệt & Ràng buộc Dừng (Gates)

- **Gate 1 (Design Approval — Điểm dừng hiện tại)**: Antigravity Design Review R2/2 (`[SA/TL]`) đạt `approved` → trình PO phê duyệt trước khi spawn bất kỳ Codex worker nào.
- **Gate 2 (UAT Acceptance & Merge Approval)**: Chỉ trình sau khi cả 2 PR xanh gate & Antigravity Code Review (`[QA/TEST]`, tối đa 2 vòng) đạt `approved` trên đúng commit SHA cuối cùng; kèm sẵn lệnh đồng bộ về `D:\Personal\Projects\2025\qn\` và hướng dẫn áp migration local/Aiven. **Không tự merge PR.**

---

## 4. Theo dõi Tiến độ Thực thi (Cập nhật trực tiếp trong PR để Git là SSOT)

- [x] `TASK-B2-00`: Design Review Antigravity (`approved`) & Human Gate 1 phê duyệt
- [x] `TASK-B2-BE`: `spec_commit` + đóng B1 trong SSOT docs + implement `BE-NV2` + mở PR `trustbook-api`
- [ ] `TASK-B2-FE`: `spec_commit` + chốt `FEAT-PORTAL-L03-L04` `COMPLETED` + implement `FE-NV2` + mở PR `trustbook-fe`
- [ ] `TASK-B2-REV`: Antigravity Independent Code Review (`approved` trên cả 2 PR)
- [ ] `Gate 2`: Human UAT (Đợt 2) & Merge PR BE + FE
