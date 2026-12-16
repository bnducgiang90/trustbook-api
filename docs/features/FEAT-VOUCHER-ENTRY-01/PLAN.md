# PLAN · Sửa nhập chứng từ, phần làm trước (`FEAT-VOUCHER-ENTRY-01`)

| Thuộc tính | Giá trị |
|---|---|
| Trạng thái | **Rev 2 · APPROVED tại Human Gate 1** · PO duyệt 15/12/2026 |
| SPEC | `SPEC.md` Rev 2, cùng thư mục |
| Mã nền | BE `8ff2e27b5302000f8bedeafc616d341cb3de27c7` · FE `805ce395f7cbea802d7e08ed16aa795e057180cf` |
| Cách chạy | Chế độ 4 Pha: 1 worker BE → 1 worker FE → 1 reviewer. Mỗi repo một PR vào `feature/trustbook-commerce`, không tự merge |
| Tiến độ | BE đã viết mã, chờ review (16/12/2026, mục 9). Chưa nghiệm thu, chưa triển khai. FE chưa bắt đầu |

---

## 1. Thứ tự

```
Human Gate 1 → TASK-B4-BE → PR BE mở, test DB xanh → TASK-B4-FE → TASK-B4-REV (tối đa 2 vòng) → Human Gate 2
```

FE bắt đầu **sau khi PR BE mở**, không chạy song song. Lý do: FE cần API thật để kiểm số lượng menu, cấp số và gửi lại; và tránh hai worker cùng dùng hạn mức tuần của Codex, vốn đã gần hết ở đợt trước. Kiểm hạn mức trước khi mở từng worker.

---

## 2. `TASK-B4-BE` · một worker `[DEV-BE]`

Nhánh `feat/FEAT-VOUCHER-ENTRY-01-be`, repo `klktaccouting-v2`.

| Bước | Việc | Xong khi |
|---|---|---|
| 0 | Nhận nhánh đã có sẵn commit SPEC, PLAN (`spec_commit`). Kiểm đúng SHA, đúng mã nền | Báo orchestrator nếu lệch |
| 1 | **Trả nợ kiểm thử B1 đến B3:** chạy các test DB đã có (`VoucherNumberingDatabaseTests`, `VoucherDataDatabaseTests`, `AccountLookupTests`, `PortalTests`, `PartnerSearchDatabaseTests`) trên mã nền, DB cô lập `localhost:5433/trustbook_agent_test`, role `trustbook_agent` | Có kết quả từng lớp. Lỗi của mã nền thì báo trước khi làm tiếp. Không nối được DB thì dừng và báo |
| 2 | Migration, hàm chung, quyền, rollback, kiểm kê số cũ (SPEC 3) | AC-23. Migration chạy hai lần |
| 3 | Danh mục loại, thiết lập, cấp số khi lập, mã `TT`, `GT` (mục B, C) | AC-01 đến AC-05 |
| 4 | Kiểm tên, tài khoản ngân hàng, chi tiết tài khoản, nhân viên (mục D, E) | AC-06 đến AC-08, AC-18, AC-19 |
| 5 | Tồn kho (mục F) | AC-09, AC-10, có test hai giao dịch đồng thời |
| 6 | Hàng chịu thuế, không khấu trừ, chờ phát hành (mục G) | AC-11 đến AC-14 |
| 7 | Danh sách và số lượng, gửi lại an toàn, khung lỗi (mục A, H, 4.3) | AC-15, AC-16, AC-20, AC-22 |
| 8 | Cập nhật tài liệu, mở PR | Cổng kiểm chứng mục 5 đạt |

**Phạm vi file được sửa**

- `docs/features/FEAT-VOUCHER-ENTRY-01/*`, `docs/PLAN-PHASE-B.md`, `docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md`, `docs/be-routes.md`, `docs/be-call-paths.md`
- `src/main/resources/db/portal-voucher-entry-v1.sql` (mới), `rollback/portal-voucher-entry-v1-rollback.sql` (mới), và các file ở SPEC 3.1 cùng `commerce-book-v1.sql`, `grants.sql`
- `deploy/render/apply-migrations.py` (chỉ `ORDER`), `tools/voucher_number_audit.sql`, `tools/voucher_stt_backfill.sql` (mới), `tools/route_trace.py` (số route)
- Java: `PortalView`, `PortalController`, `PortalReadService`, `PortalReadRepository`, `VoucherReview`, `VoucherErrors`, `VoucherService`, `VoucherRepository`, `WorkspaceController`, `WorkspaceService`, `CateController`, `CateService`, `CateRepository`, `ExportService`, và một bộ Controller, Service, Repository mới cho thiết lập chứng từ
- Test: `VoucherEntryTests`, `VoucherEntryDatabaseTests` (mới); cập nhật `RouteContractTests`, `VoucherNumberingTests`, `VoucherNumberingDatabaseTests`, `VoucherDataTests`, `VoucherDataDatabaseTests` khi quy tắc cũ đã được thay ở SPEC 1.4

Route: `RouteContractTests` từ 198 thành **201**, `route_trace.py` từ 202 thành **205**. Khác số này thì có route ngoài hợp đồng.

---

## 3. `TASK-B4-FE` · một worker `[DEV-FE]`

Nhánh `feat/FEAT-VOUCHER-ENTRY-01-fe`, repo `klkt-accouting-web-v2`.

| Bước | Việc | Xong khi |
|---|---|---|
| 0 | Commit bản sao SPEC và PLAN, ghi `spec_commit` của BE | Có SHA |
| 1 | Store danh mục loại, menu con, số lượng, màn Sổ chứng từ (mục A) | AC-15 đến AC-17 |
| 2 | Màn nhập theo danh mục, Phiếu xuất kho, trạng thái số, màn thiết lập (mục B, C) | AC-04, AC-18 phần giao diện |
| 3 | Tên đối tác, tài khoản ngân hàng, chi tiết tài khoản, danh mục Nhân viên (mục D, E) | AC-06, AC-07, AC-19 |
| 4 | Số tồn, hàng chịu thuế, không khấu trừ (mục F, G) | AC-09, AC-11, AC-12, AC-24 |
| 5 | Chờ phát hành trên danh sách và màn duyệt (mục G) | AC-13, AC-14 |
| 6 | Xử lý `code` lỗi, gửi lại, trợ giúp trong `help/topics.js`, mở PR | AC-20, cổng mục 5 đạt |

**Phạm vi file được sửa:** các file ở SPEC mục 5, `router/index.js`, `help/topics.js`, `DocumentFilter.vue` nếu cần, test liên quan, `docs/features/FEAT-VOUCHER-ENTRY-01/*`. Không sửa `.eslintignore`, `package.json`.

---

## 4. `TASK-B4-REV` · một worker `[QA/TEST]` (Antigravity, gộp bảo mật)

- Soát hai PR trên đúng commit cuối, tối đa 2 vòng. Yêu cầu sửa gửi về đúng worker cũ. Vòng 2 vẫn chưa đạt thì dừng và trình PO.
- Tự chạy lại cổng kiểm chứng và các test DB. Thử trên trình duyệt: AC-04, AC-11, AC-13, AC-15, AC-17.
- Trọng tâm: ranh giới giữa hai đơn vị, quyền nháp và số lượng, hai giao dịch đồng thời, khóa sổ, gửi lại, FE cũ với BE mới (AC-21), và chữ trên giao diện.

Không mở thêm reviewer thiết kế riêng. Theo quy trình 4 Pha, bước này chỉ chạy khi PO yêu cầu.

---

## 5. Cổng kiểm chứng

**BE** (JDK 17): `java tools/ArchitectureCheck.java --base 8ff2e27b...` và `--all` 0 vi phạm; `python tools/test_architecture.py`; `python tools/route_trace.py` 205; `mvn -DskipTests package`; toàn bộ test không DB; **toàn bộ test DB chạy thật trên DB cô lập**. Đợt này không chấp nhận "DB chưa kiểm chứng" khi trình Gate 2, vì cấp số, tồn kho và ghi sổ chỉ chứng minh được trên PostgreSQL.

**FE** (Node 22): `eslint --no-ignore --max-warnings 0` trên file đã sửa; `npm.cmd run test:unit -- --runInBand`; `npm.cmd run build:prod`.

**Ghép hai bên** trên DB cô lập: AC-13, AC-15, AC-20, AC-21.

---

## 6. Triển khai sau Gate 2

1. PO merge PR BE và FE vào `feature/trustbook-commerce`, kéo về thư mục gốc, chạy thử tại máy.
2. Chạy `voucher_number_audit.sql` trên UAT. **Số phiếu đã duyệt chưa ghi sổ bị vướng quy tắc mới phải bằng 0**, nếu còn thì ghi sổ trước khi áp migration.
3. Sao lưu, áp migration, chạy `grants.sql`, kiểm số lượng bảng và quyền.
4. Triển khai BE, rồi cập nhật `PORTAL_REV` sang commit FE mới. Render UAT đang theo nhánh `main` nên cần PR phát hành `feature/trustbook-commerce` → `main` do PO merge.
5. PO xem kết quả kiểm kê rồi mới quyết định chạy `voucher_stt_backfill.sql`.
6. `pending_invoice` để tắt cho tới khi người phụ trách thuế trả lời.

**Quay lui:** đưa `PORTAL_REV` và BE về bản trước, chạy file rollback. Cột và bảng mới giữ lại, mã cũ bỏ qua. Phiếu `TT`, `GT` và phiếu chờ phát hành đã tạo vẫn nằm trong sổ; bản BE cũ đọc được nhưng không điền được hóa đơn.

---

## 7. Rủi ro

| Rủi ro | Cách giảm |
|---|---|
| PR BE lớn, chạm `post_voucher` | Chia commit theo bước 2 đến 7, mỗi bước có test. Reviewer soát theo từng commit |
| Test DB của B1 đến B3 chưa có bằng chứng đã chạy | Bước 1 chạy trên mã nền trước khi sửa, để tách lỗi cũ và lỗi mới |
| Số lượng menu lệch danh sách | Hai API dùng chung một hàm, có test so sánh |
| Đơn vị bị chặn vì chưa khai chi tiết 1388, 3388 | Lỗi kèm liên kết. Kiểm kê cho biết trước đơn vị nào đang dùng hai tài khoản này |
| Danh sách chậm với đơn vị nhiều phiếu | AC-22. Bảng sổ cũ không có chỉ mục theo `(mst, ngay_ct)`, thêm chỉ mục nếu đo thấy cần |
| `tbldmcanbo_141` trên UAT khác bản cấu trúc 25/11/2026 | Migration kiểm cột và số dòng trước, khác thì dừng |
| PR tài liệu #10 đang sửa `PLAN-PHASE-B.md` và bảng tiến độ | Commit SPEC không đụng hai file này. Worker BE cập nhật ở bước 8, sau khi PR #10 được merge thì lấy bản mới trước |
| Anh Chung trả lời khác với điểm suy luận | Dừng phần liên quan, cập nhật SPEC, PO duyệt lại. Các giá trị trong danh mục loại và thiết lập đổi được không cần viết lại mã |
| Prototype thiếu file đi kèm | Mục menu lấy từ `VOUCHER_TABS` trong file HTML. Nếu `voucher-scope.js` được bổ sung và có thêm loại thì cập nhật SPEC trước khi FE làm bước 1 |

---

## 8. Human Gate

- **Gate 1:** PO đã duyệt ngày 15/12/2026, kèm 6 quyết định ở SPEC mục 9.
- **Gate 2:** trình khi reviewer `approved` trên commit cuối, cổng mục 5 đạt, hai PR còn mở. Kèm báo cáo tiến độ.

---

## 9. Tiến độ BE (`TASK-B4-BE`)

16/12/2026 · DEV-BE (phiên qn-26) · **Đã viết mã, chờ review.** Chưa nghiệm thu, chưa deploy, chưa áp migration lên Aiven.

**Đã xong:** bước 1 đến 7 ở mục 2, mỗi bước một commit trên `feat/FEAT-VOUCHER-ENTRY-01-be`; bước 8 phần `be-routes.md` và `be-call-paths.md`.

**Bằng chứng** (DB cô lập `localhost:5433/trustbook_agent_test`, role `trustbook_agent`):

| Lệnh | Kết quả |
|---|---|
| `java tools/ArchitectureCheck.java --base 8ff2e27…` và `--all` | 0 vi phạm |
| `python tools/test_architecture.py` | 3/3 đạt |
| `python tools/route_trace.py` | 205 tuyến và job. `RouteContractTests` có 201 tuyến HTTP |
| `mvn -DskipTests package` | Đạt |
| `mvn test -Dreview.month=2026-01 -Dreview.mst=9800000001` | 215 test: 215 đạt, 0 lỗi, 0 bỏ qua |
| `api-smoke.py` (BE chạy trên DB test, **role owner**) | 26/26 bước đạt |

**Dữ liệu test** (`src/test/resources/db-test/`, cách dùng ở `README.md`):

- `seed-test-data.sql`: dữ liệu giả, chạy lại được, chỉ chạy trên DB test; đơn vị MST `9800000001`. Không nằm trong `ORDER`.
- Trước khi có dữ liệu này: 200 đạt, 12 lỗi (`BookTests` 2, `SignupTests` 8, `StaffDataTests` 2), 3 bỏ qua.
- `BookTests` được thêm một dòng ở phần chuẩn bị (mở năm 2026 cho đơn vị mà test tự tạo). Không sửa assertion nào. Con số 28 tệp xuất đã đạt trong lần chạy thật.

**Nền DB test** (Orchestrator chấp nhận làm nền kiểm chứng ngày 16/12/2026):

- Tệp: `%LOCALAPPDATA%/tb-63ff61a/schema-real.sql`, xuất bằng `pg_dump` 18.4 (máy chủ 18.4).
- sha256: `741307b81f563f101d0fabfccb489edb40729dcecfd88200496570aa5258c52c`.
- Nội dung: chỉ cấu trúc, 50 `CREATE TABLE public`, không có `COPY`; các `INSERT` đều nằm trong thân procedure.
- Tệp nằm ngoài Git và không được commit. Git chưa có baseline cấu trúc cho các bảng `public`; đó là việc riêng, chờ Human quyết.
- DB được một phiên trước dựng từ tệp này; phiên viết mã không nạp lại.
- Đích đã kiểm: host `localhost`, port `5433`, database `trustbook_agent_test`, role `trustbook_agent`.
- Migration đã áp đúng thứ tự `ORDER` trong `deploy/render/apply-migrations.py` (55 tệp ở `src/main/resources/db/`), bằng `psql -v ON_ERROR_STOP=1`:
  `portal-v2`, `commerce`, `purchase-workflow`, `purchase-ledger`, `uat-workflow`, `commerce-v2`, `commerce-v3`, `product-v1`, `catalog-template-tt99`, `product-v2`, `product-v3`, `product-v4`, `product-v5`, `portal-voucher-data-v1`, `portal-voucher-entry-v1`, `portal-voucher-numbering-v1`, `purchase-api-v1`, `portal-read-v1`, `portal-work-v1`, `portal-actions-v1`, `portal-access-v1`, `portal-invoice-v1`, `portal-units-v1`, `portal-user-v1`, `portal-period-v1`, `portal-notices-v1`, `portal-onboarding-v1`, `portal-review-v1`, `portal-catalog-access-v1`, `portal-membership-v1`, `portal-account-v1`, `portal-opening-v1`, `portal-catalog-v1`, `portal-auth-v1`, `portal-lookup-v1`, `portal-metadata-v1`, `commerce-mail-v1`, `commerce-payment-v1`, `commerce-queue-v1`, `commerce-staff-v1`, `commerce-book-v1`, `commerce-approval-v1`, `commerce-billing-v1`, `commerce-order-v1`, `commerce-settlement-v1`, `commerce-signup-v1`, `commerce-invitation-v1`, `commerce-enrollment-v1`, `commerce-opsmail-v1`, `commerce-provider-v1`, `commerce-proposal-v1`, `commerce-registration-v1`, `commerce-console-v1`, `commerce-cashdesk-v1`, `portal-partner-search-v1`.

**Tiêu chí:** AC-01 đến AC-16, AC-18 đến AC-20, AC-22, AC-23 đạt bằng test BE. AC-17 thuộc FE. AC-21 mới thử bằng dữ liệu đúng dạng FE cũ gửi, chưa chạy FE thật. AC-24 BE trả đủ số `[24]`, `[25]`; tờ khai do FE lập.

**Chưa kiểm chứng:** **Phân quyền bằng role ứng dụng đang chờ**: `trustbook_agent` không có `CREATEROLE`, cần Human tạo role `trustbook_agent_app`. `grants.sql` mới thử trong transaction rồi rollback; kịch bản kiểm chiều cấm `grants-check.sql` đã viết nhưng chưa chạy bằng role ứng dụng. Chưa thử trên bản cấu trúc UAT. Chưa đối soát số liệu thật.

**Còn lại của bước 8:** `docs/PLAN-PHASE-B.md` và bảng tiến độ FE/BE chờ PR #10 merge (đang mở ngày 16/12/2026), rồi cập nhật trên bản mới.

**Lưu ý cho FE** (nằm trong hợp đồng SPEC, ghi rõ cách BE hiểu):

- Thuế không khấu trừ: hàng qua kho gửi `stockIn[].thueKhongKhauTru` kèm `dongHachToan`; chi phí không qua kho gửi `entries[].thueKhongKhauTru`. Hai phần không trùng nhau và tổng bằng tiền thuế của các hóa đơn đã đánh dấu.
- Gửi lại đúng `id` và nội dung thì nhận kết quả cũ, không kiểm lại. Sửa nội dung sau khi bị trả lại thì gửi kèm `version`.
- Lỗi có thể kèm `errors[].link` (tài khoản chi tiết 1388, 3388 chưa khai).
- `GET /portal/voucher-reviews` trả thêm `invoice_status`, `invoice_lines`. `GET /portal/work/vouchers` trả thêm `voucher_number`.
- Dòng bán ra chờ phát hành được để trống MST người mua.

**Trước khi deploy:** chạy `tools/voucher_number_audit.sql` (chỉ đọc), xử lý các dòng nó liệt kê, chạy migration, rồi `tools/voucher_stt_backfill.sql` ở chế độ xem trước, chỉ thêm `-v apply=1` sau khi kế toán đồng ý.
