# PLAN · Đợt 2 sửa nhập chứng từ

| Thuộc tính | Giá trị |
|---|---|
| Trạng thái | **Rev 1 · APPROVED tại Human Gate 1** · PO duyệt 16/12/2026. Việc 1 đang lập trình |
| Nguồn | `docs/input/Phân rã scope 15-12-2026.md`, mục 4, 5, 6 |
| Điều kiện bắt đầu lập trình | Đợt 1 (`FEAT-VOUCHER-ENTRY-01`) đã merge vào `feature/trustbook-commerce`. **PO quyết ngày 16/12/2026:** không chờ review Đợt 1, lập trình việc 1 trước rồi review và test một lượt cho cả hai |
| Cách chạy | 4 Pha cho **từng việc**. Mỗi việc phát hành riêng, chạy ổn rồi mới sang việc sau |

---

## 1. Bốn việc của Đợt 2

| Thứ tự | Feature | Nội dung | Phụ thuộc | Trạng thái |
|---|---|---|---|---|
| 1 | `FEAT-PARTNER-MERGE-01` | Gộp khách hàng và nhà cung cấp | Đợt 1 đã merge | SPEC đã duyệt 16/12/2026, đang lập trình |
| 2 | `FEAT-ITEM-WAREHOUSE-01` | Một vật tư ở nhiều kho, thêm nhanh vật tư trên phiếu. Đề xuất làm kèm ô "Không khấu trừ" và câu nhắc cấp số ở màn Mua hàng | Việc 1 đã phát hành | Chưa viết SPEC |
| 3 | `FEAT-STOCK-COST-01` | Tính giá vốn bình quân sau mỗi lần nhập, giá vốn tham khảo khi xuất | Việc 2, và đã đủ tồn đầu kỳ | Chưa viết SPEC |
| 4 | `FEAT-VOUCHER-RENUMBER-01` | Đánh số lại chứng từ, xem trước, lịch sử | Đợt 1 đã merge. Không phụ thuộc việc 1 đến 3 | Chưa viết SPEC |

- Không phát hành việc 1 và việc 2 cùng lúc. Nếu số dư lệch sẽ khó tìm nguyên nhân.
- Việc 4 xen được vào bất kỳ lúc nào. Nếu làm song song với việc 1 thì cả hai cùng sửa `portal-voucher-numbering-v1.sql`, nên chỉ chạy song song khi đã chia rõ phần sửa.
- SPEC của việc 2 đến 4 viết khi tới lượt, vì phụ thuộc cấu trúc dữ liệu của việc trước.

## 2. Quyết định của PO (16/12/2026)

PO chọn làm theo đề xuất, không chờ anh Chung trả lời.

| Câu hỏi | Quyết định | Dùng ở |
|---|---|---|
| Danh sách đối tác dài thì chọn thế nào | Lọc theo chiều mua, bán, có nút "Xem tất cả" | Việc 1 |
| Giá bình quân tính theo kho hay cả đơn vị | Theo từng kho | Việc 3 |
| Phương pháp giá xuất làm trước | Bình quân sau mỗi lần nhập. Đổi phương pháp chỉ từ đầu năm | Việc 3 |
| Thêm nhanh vật tư trên phiếu | Có, cho người có quyền sửa danh mục | Việc 2 |
| Mã kho `1` và `01` là một hay hai kho | Không tự gộp. Liệt kê để kế toán từng đơn vị chọn | Việc 2 |

Dòng cuối về mã kho là đề xuất mới, PO đã xác nhận khi duyệt PLAN này.

Các quyết định này cần ghi vào `DIEM-SUY-LUAN-GUI-ANH-CHUNG.md` để anh Chung biết. Anh Chung trả lời khác thì cập nhật SPEC và trình PO lại.

---

## 3. Việc 1: `FEAT-PARTNER-MERGE-01`

SPEC: `SPEC.md`, cùng thư mục. Trong Git, hai file nằm ở `klktaccouting-v2/docs/features/FEAT-PARTNER-MERGE-01/` với tên `SPEC.md` và `PLAN.md`.

```
Đợt 1 merge → TASK-C1-BE → PR BE mở, test DB xanh → TASK-C1-FE
→ TASK-C1-REV gộp cả Đợt 1 (tối đa 2 vòng) → Human Gate 2 → kiểm kê UAT → triển khai
```

### 3.1 `TASK-C1-BE`, một worker `[DEV-BE]`

| Bước | Việc | Xong khi |
|---|---|---|
| 0 | Nhận nhánh có SPEC, kiểm SHA và mã nền. Chạy lại toàn bộ test trên mã nền | Báo nếu lệch |
| 1 | `partner_audit.sql`, `partner_balance_compare.sql`. Dữ liệu giả có đủ các ca ở H1 đến H3 | Chạy được trên DB test, kết quả đúng với dữ liệu dựng sẵn |
| 2 | Bảng, ánh xạ, chuyển dữ liệu, tự ghép, hàm tra mã, rollback | AC-01, AC-02, AC-03, AC-13, AC-17 |
| 3 | Báo cáo công nợ, sổ, màn Đối tác, Dashboard | AC-04, AC-14, AC-18 |
| 4 | Danh mục: tìm, lưu, ngừng dùng, CSV, sao chép. Thu quyền hai bảng cũ | AC-12, AC-16, AC-19 |
| 5 | Ghi sổ, mua hàng, thanh toán mua hàng, phiếu đang dở | AC-06, AC-10, AC-11 |
| 6 | Ghép, xem trước, hoàn tác, có test hai giao dịch đồng thời | AC-05, AC-07, AC-08, AC-09, AC-15 |
| 7 | Tài liệu, cổng kiểm chứng, mở PR | Mục 3.4 đạt |

Phạm vi file chính: `portal-partner-v1.sql` và rollback (mới), `portal-read-v1.sql`, `portal-partner-search-v1.sql`, `portal-catalog-v1.sql`, `portal-voucher-data-v1.sql`, `portal-voucher-entry-v1.sql`, `portal-voucher-numbering-v1.sql`, `portal-onboarding-v1.sql`, `commerce-book-v1.sql`, `grants.sql`, `ORDER`; `CateService`, `CateRepository`, `ExportService`, `PortalReadService`, `PortalReadRepository`, và một bộ Controller, Service, Repository mới cho ghép đối tác.

Trước khi sửa, worker phải liệt kê **mọi** đường đọc, ghi hai bảng cũ, gồm cả các procedure `sp_cate_*` và `sp_core_get_list_data_by_user` không nằm trong `src/main/resources/db`.

### 3.2 `TASK-C1-FE`, một worker `[DEV-FE]`

| Bước | Việc | Xong khi |
|---|---|---|
| 1 | Màn Đối tác, chuyển hướng hai đường dẫn cũ, menu | AC-12, AC-20 |
| 2 | Màn nhập: lọc theo vai trò, "Xem tất cả", mã chung | AC-10, AC-11 phần giao diện |
| 3 | Màn Ghép, so sánh, hoàn tác, lịch sử | AC-05, AC-07, AC-15 phần giao diện |
| 4 | Sổ, công nợ, trợ giúp, hướng dẫn bắt đầu, mở PR | AC-14, mục 3.4 đạt |

### 3.3 `TASK-C1-REV`, một worker `[QA/TEST]` gộp bảo mật

Trọng tâm: mã trùng giữa hai bảng, tổng 131 và 331 trước và sau, ranh giới giữa hai đơn vị, ghép đồng thời, hoàn tác nhiều lớp, FE Đợt 1 với BE mới. Tối đa 2 vòng.

Lượt này **gộp cả `TASK-B4-REV` của Đợt 1**: soát phần Đợt 1 theo PLAN của `FEAT-VOUCHER-ENTRY-01` mục 4, và hai thao tác FE chưa thử trên trình duyệt (sửa hóa đơn kèm lý do, chọn dòng tra cứu bằng mũi tên và Enter). Hai PR của việc 1 để mở, không merge trước khi review xong, để Đợt 1 vẫn phát hành riêng được.

### 3.4 Cổng kiểm chứng

- **BE:** `ArchitectureCheck` 0 vi phạm; `test_architecture.py`; `route_trace.py` 209; `RouteContractTests` 205; `mvn test` chạy thật trên DB cô lập, không lỗi; kiểm quyền role ứng dụng bằng `tools/app_role_check.sql` trên UAT, do PO chạy theo [UAT-RUNBOOK.md](UAT-RUNBOOK.md) (quyết định PO 17/12/2026: DB test không có role ứng dụng).
- **FE:** eslint, unit test, `build:prod`.
- **Ghép hai bên:** AC-05, AC-07, AC-10, AC-11, AC-16 trên trình duyệt.

### 3.5 Triển khai sau Human Gate 2

1. Chạy `partner_audit.sql` trên UAT, PO xem số cặp tự ghép và số mã trùng.
2. Sao lưu. Lưu kết quả `partner_balance_compare.sql` trước khi chuyển.
3. Xác nhận bản UAT đang chạy là `fe1b13d`. Áp migration, `grants.sql`, thử BE cũ với DB mới, rồi lên BE và FE cùng lúc (ảnh Render gồm cả hai, FE lấy theo `PORTAL_REV`: merge FE PR #8, đặt `PORTAL_REV`, merge BE PR #12, đưa lên `main`), chạy lại migration một lần.
4. Chạy lại `partner_balance_compare.sql`. **Chênh lệch theo tài khoản phải bằng 0**, khác 0 thì quay lui về `fe1b13d` (gỡ cả Đợt 1), xem `UAT-RUNBOOK.md`.
5. Kế toán xử lý danh sách gợi ý ghép. Không bắt buộc xong ngay, phần mềm vẫn dùng bình thường.

### 3.6 Rủi ro

| Rủi ro | Cách giảm |
|---|---|
| Ghép nhầm hai công ty | Chỉ tự ghép khi trùng cả MST và tên, có xem trước, hoàn tác được |
| Công nợ từng đối tác khác báo cáo cũ | Kiểm kê trước, gửi kế toán danh sách mã bị ảnh hưởng. Tổng tài khoản không đổi |
| Còn đường ghi vào bảng cũ bị bỏ sót | Thu quyền ghi, nên đường bị sót báo lỗi ngay khi test thay vì ghi âm thầm |
| Báo cáo chậm vì tra mã từng dòng | Tra theo tập dòng, có chỉ mục, đo ở AC-18 |
| `tblkhachhang_nhacungcap` trên UAT đã có dữ liệu lạ | Migration dừng và báo |
| Review gộp tìm ra lỗi ở Đợt 1 sau khi đã viết việc 1 | Sửa lỗi Đợt 1 ở PR riêng vào `feature/trustbook-commerce`, rồi cập nhật hai nhánh của việc 1. SPEC lệch thì trình lại |

---

## 4. Tiến độ BE (`TASK-C1-BE`)

Người làm: worker `[DEV-BE]`, nhánh `feat/FEAT-PARTNER-MERGE-01-be`, mã nền `f1a23c7`, spec `32484c5` (Rev 1.1; bắt đầu
bằng `33961b8`, Rev 1.0).

### 4.1 Mã nền (bước 0, 16/12/2026)

DB test `localhost:5433/trustbook_agent_test`, role `trustbook_agent`, dữ liệu giả. Đã áp mọi migration trong `ORDER` (trừ `purchase-workflow` chỉ chạy một lần).

| Lệnh | Kết quả trên mã nền |
|---|---|
| `mvn test` | 215 test, 0 lỗi, 0 bỏ qua |
| `ArchitectureCheck --all`, `--base f1a23c7` | 0 vi phạm |
| `python tools/test_architecture.py` | 3 test đạt |
| `python tools/route_trace.py` | 205 route và job, 402 procedure |

Role ứng dụng không có trên máy chủ test và sẽ không tạo (quyết định PO 17/12/2026). Phần kiểm quyền role ứng dụng chuyển sang UAT, xem Bước 5 của [UAT-RUNBOOK.md](UAT-RUNBOOK.md).

### 4.2 Mọi đường đọc, ghi `tbldmkhachhang` và `tbldmnhacungcap` tại mã nền

**Đường ghi** (sau migration không còn đường nào được ghi):

| Đường ghi | Được gọi từ |
|---|---|
| `public.sp_cate_upsert` (procedure chỉ có trong DB, ghi đè mọi cột) | `POST /dm/upsert` |
| `public.sp_cate_update` (vai trò, `update_type=KH-NCC`, chỉ bảng khách hàng) | `POST /dm/update`, FE Đợt 1 đang gọi, **không có trong SPEC 5.1** |
| `public.sp_cate_update_status` | `POST /dm/update-status` |
| `portal_v2.partner_profile_sync_v1` (email), `portal-voucher-data-v1.sql` | `CateService` sau khi upsert |
| `portal_v2.catalog_write_v1`, `portal-catalog-v1.sql` | `POST /dm/{customers,suppliers}/import` |
| `portal_v2.catalog_copy_v1` mục `partners` | Sao chép danh mục giữa hai đơn vị |
| `portal_v2.metadata_write_v1` (ghi bảng public khai trong `k_metadata`) | `/cate/*`. `k_metadata` của DB test đang rỗng, thu quyền vẫn chặn được |
| `purchase.post_receipt`, `change_receipt`, `pay` | Không ghi hai bảng, nhưng kiểm mã theo bảng cũ |
| `grants.sql` | Cấp `INSERT, UPDATE` cho role ứng dụng |

**Đường đọc:**

| Đường đọc | Dùng cho |
|---|---|
| `public.sp_core_get_list_data_by_user` | `POST /core/get-list-data`, màn nhập chứng từ của FE Đợt 1, **không có trong SPEC 5.1** |
| `public.sp_cate_search`, `sp_cate_get_list_data` | Nhánh đối tác không còn được gọi từ Java (`/dm/search` đi qua `partner_search_v1`) |
| `portal_v2.partner_search_v1` | `POST /dm/search` |
| `portal_v2.read_view_v1`: `DASHBOARD`, `PARTNERS`, `PARTNER_BANKS` | `GET /portal/{view}` |
| `portal_v2.account_detail_valid` (`portal-voucher-data-v1.sql`) | Kiểm đối tượng khi gửi, duyệt, ghi sổ |
| `portal_v2.voucher_rows` (`portal-voucher-entry-v1.sql`) | Tên đối tác trên danh sách phiếu |
| Phần nạp `partner_bank_account` từ cột `tai_khoan` (`portal-voucher-entry-v1.sql`) | Chạy khi áp migration |
| `purchase.post_receipt`, `change_receipt`, `workspace`, `pay` (`portal-voucher-numbering-v1.sql`) | Màn Mua hàng |
| `portal_v2.catalog_export_v1`, `catalog_existing_v1` | Xuất, nhập CSV |
| `portal_v2.onboarding_state_v1` | Hướng dẫn bắt đầu |
| `portal_v2.book_export_v1` và danh sách `RELATIONS` của `ExportService` | Xuất toàn bộ dữ liệu đơn vị |

Không có view, trigger, khóa ngoại hay function `SECURITY DEFINER` nào khác ghi hai bảng này. `purchase-workflow.sql`, `purchase-ledger.sql` và các file trong `db/rollback/` chứa bản cũ của routine đã bị file sau ghi đè.

### 4.3 Nhật ký theo bước

| Bước | Ngày | Kết quả |
|---|---|---|
| 0 | 16/12/2026 | Đúng mã nền và spec. Số liệu ở 4.1, danh sách ở 4.2 |
| 1 | 16/12/2026 | `tools/partner_audit.sql`, `tools/partner_balance_compare.sql`, `db-test/seed-partner-data.sql`. `PartnerToolsDatabaseTests` 2/2 đạt |
| 2 | 16/12/2026 | `portal-partner-v1.sql` (cột mới, `partner_alias`, `partner_merge`, chuyển dữ liệu, tự ghép, `partner_resolve`), `rollback/portal-partner-v1-rollback.sql`, thêm vào `ORDER`. AC-01, 02, 03, 13 (hàm kiểm mã), 17: `PartnerMigrationDatabaseTests` 8/8. `mvn test` 225 test, 0 lỗi. `VoucherDataTests` sửa danh sách `ORDER` mong đợi vì có thêm file mới |
| 3 | 16/12/2026 | `DEBTS`, `LEDGER`, `ENTRIES`, `PARTNERS` (`role`, `status`), `PARTNER_BANKS`, `DASHBOARD` đọc bảng chung. AC-04, AC-14, AC-18 (phần công nợ: 200.000 dòng, 5.000 đối tác, một trang dưới 1 giây trên máy test): `PartnerReportDatabaseTests` 5/5. `mvn test` 230 test, 0 lỗi. Test cũ đổi theo SPEC: hai test hồ sơ ngân hàng tạo thẻ đối tác ở bảng chung thay vì bảng cũ (kỳ vọng giữ nguyên); các lời gọi `PortalController.read` thêm tham số `role` |
| 4 | 16/12/2026 | `/dm/search`, `/dm/upsert`, `/dm/update-status`, `/dm/update`, `/core/get-list-data`, CSV (`customers`, `suppliers`, `partners` mới), sao chép danh mục, hướng dẫn bắt đầu, xuất dữ liệu đơn vị, `grants.sql`, `grants-check.sql`. AC-12, AC-13, AC-19 và phần "FE Đợt 1 vẫn thêm, sửa, ngừng dùng" của AC-16: `PartnerCatalogDatabaseTests` 5/5. **Phần "role ứng dụng bị từ chối ghi bảng cũ" của AC-16 chưa kiểm chứng.** `mvn test` 235 test, 0 lỗi. Test cũ đổi theo SPEC: `PartnerSearchDatabaseTests` tạo dữ liệu ở bảng chung; `VoucherDataTests`, `VoucherEntryTests` mock `partnerSave` thay `upsert`; `BookTests` 28 → 31 quan hệ xuất |
| 5 | 16/12/2026 | Phiếu ghi sổ, phiếu nhập mua, thanh toán mua hàng và phiếu đang dở mang mã cũ được ghi theo đối tác chung; chọn đối tác chưa có vai trò thì thêm vai trò và ghi vào `lich_su`. AC-06 (phần ghi sổ), AC-10, AC-11 (phần BE): `PartnerPostingDatabaseTests` 3/3. `mvn test` 238 test, 0 lỗi. Fixture cũ đổi theo SPEC: `VoucherNumberingDatabaseTests`, `VoucherEntryDatabaseTests`, `seed-test-data.sql` tạo đối tác ở bảng chung. Thủ tục ghi sổ cũ chỉ có trong DB (đơn vị chưa bật duyệt) vẫn lưu mã như được gửi: báo cáo quy đổi đúng nhưng không tự thêm vai trò |
| 6 | 16/12/2026 | 4 route `/portal/partner-merges` (controller, service, repository, 4 procedure). Xem trước là POST chỉ đọc, đơn vị chỉ xem vẫn dùng được. AC-04, 05, 06, 07, 08, 09 (hai giao dịch thật), 15, 18 (gợi ý ghép 5.000 đối tác khoảng 150 ms): `PartnerMergeDatabaseTests` 9/9. `mvn test` 247 test, 0 lỗi. `RouteContractTests` 201 → 205, `route_trace.py` 205 → 209 theo SPEC 5.2 |
| 7 | 16/12/2026 | Tài liệu, cổng kiểm chứng, PR. Chặn `/cate/*` ghi bảng đối tác (4.4). Thử trên BE chạy thật bằng DB test, role owner: `api-smoke.py` 26/26, kịch bản đối tác 16/16. Cổng cuối: `mvn test` 248/0 lỗi, `mvn -DskipTests package` đạt, ArchitectureCheck `--base f1a23c7` và `--all` 0 vi phạm, `test_architecture.py` 3/3, `route_trace.py` 209 |
| 8 | 16/12/2026 | Áp SPEC Rev 1.1. MST lưu trên sổ tính mọi thẻ mang MST đó, kể cả thẻ đã ghép, và MST cũ của đối tác giữ lại trong lần ghép chưa hoàn tác; chỉ nhận khi ra đúng một đối tác (`partner_resolve`, `partner_resolve_set`). Bỏ `partner_match` (còn chọn theo vai trò khi trùng MST). `updated_by` NOT NULL sau bước kiểm dữ liệu lạ; script rollback bỏ NOT NULL. `partner`, `partners[]` trả `is_customer`, `is_supplier` thay `roles[]`. Thêm 3 test AC-14 và ví dụ JSON ở 4.4 |
| 9 | 16/12/2026 | Siết gửi duyệt theo SPEC 4.5: dòng TK 131, 331 ghi MST của nhiều đối tác bị `validation_failed` (`check_account_details` thêm tham số `p_one_partner`, gửi duyệt đặt `true`). Ghi sổ giữ hành vi cũ để phiếu đã gửi, đã duyệt không kẹt. Tài khoản nhóm 131, 331 không bắt chọn chi tiết chỉ từ chối MST trùng, chuỗi khác vẫn nhận như trước. `grants.sql`, REVOKE, rollback đã cập nhật. `PartnerPostingDatabaseTests` 6/6; `mvn test` 254 test, 0 lỗi; live `api-smoke.py` 26/26, kịch bản đối tác 18/18 |
| 10 | 17/12/2026 | PO quyết định không tạo role ứng dụng trên DB test; phần role ứng dụng của AC-16 chuyển sang kiểm trên UAT. Thêm `tools/app_role_check.sql` (chỉ đọc, chạy được trong DBeaver, tên role khai một chỗ) và `docs/features/FEAT-PARTNER-MERGE-01/UAT-RUNBOOK.md` cho PO. Rà `grants.sql` với mọi hàm, thủ tục và bảng mà luồng v2 chạm tới: không thiếu quyền nào (chỉ `portal_v2.partner_migrate_v1` cố ý không cấp). Thử script trên DB test với chủ DB (báo LỖI đúng), role không tồn tại, `postgres` (superuser) và hai role có sẵn chưa được cấp gì (843 LỖI, mọi dòng cấm ĐẠT). Thêm 3 test (`PartnerToolsDatabaseTests`). Thử BE nền `f1a23c7` với DB đã migrate: `api-smoke.py` 26/26. **Chưa thử đường ĐẠT với role ứng dụng thật, chưa chạy script trong DBeaver, chưa chạy gì trên UAT.** `mvn test` 257 test, 0 lỗi (sau diễn tập ở dòng 12: 258) |
| 11 | 17/12/2026 | Sửa theo dữ kiện từ orchestrator: Render triển khai từ `main`, đang ở `fe1b13d` (nội dung bằng `8ff2e27`, chưa có Đợt 1) với FE `805ce39`, nên "BE cũ" trên UAT là `fe1b13d`, không phải `f1a23c7`. Viết lại `UAT-RUNBOOK.md`: Bước 4.1 xác nhận bản đang chạy trên Render, 4.3 bắt buộc thử BE cũ với DB mới, quay lui về `fe1b13d` gỡ cả gộp đối tác và Đợt 1, Bước 7 theo thứ tự FE PR #8, `PORTAL_REV`, BE PR #12, `main`; Bước 9 thêm thử ghép, xem trước, hoàn tác. `portal-partner-v1-rollback.sql` và `portal-voucher-entry-v1-rollback.sql` thêm phần gỡ hàm, thủ tục, trigger và quyền mà bản nền không có, nhận `-v app_role`. Diễn tập ở dòng 12. Không đổi `PORTAL_REV` |
| 12 | 17/12/2026 | Diễn tập trên DB test cô lập (role chủ DB, không chạy `grants.sql`, không có role ứng dụng). (1) BE `fe1b13d` với DB đã migrate: 13 bước chạy (đăng nhập, danh sách, phiếu chi và phiếu bán hàng đến ghi sổ, mua hàng, công nợ, tìm danh mục, ghi sổ bằng mã `DT` mới), thêm khách hàng ở màn cũ rồi chạy lại migration chép đúng 1 thẻ. (2) Quay lui về `fe1b13d` (ba file rollback, rồi áp bản `fe1b13d`): gỡ đúng 64 hàm, sổ cái giữ nguyên (số dòng, tổng, mã băm), `partner_balance_compare` mục 1 và 2 giống hệt, BE `fe1b13d` chạy được và tìm đúng tên, công nợ cho phiếu ghi sổ bằng mã `DT` mới và đối tác đã ghép; áp lại bản mới thì hàm và trigger về như trước. Quay lui về `f1a23c7`: gỡ đúng 35 hàm, `api-smoke.py` của `f1a23c7` 26/26, áp lại đạt. (3) Chạy thật các khối PowerShell của runbook (file env tạm ngoài repo, đã xóa). **Lỗi tìm ra và đã sửa:** a) áp lại migration sau rollback nhân đôi thẻ đối tác (167 thành 211) và tự ghép thêm cặp; rollback nay ghi `partner_alias` cho thẻ chép về, thêm kiểm tra vào `PartnerMigrationDatabaseTests`; b) `tools/partner_audit.sql` lỗi khi chưa có bảng đối tác chung (đúng tình trạng UAT trước migration), thêm `auditRunsBeforeTheCommonTableExists`; c) runbook Bước 0 chọn nhầm thư mục `psqlODBC` thay cho PostgreSQL; d) khối quay lui chạy tiếp khi `psql` lỗi, nay bọc `& { }` và dừng ở lệnh đầu tiên lỗi; e) Bước 6 báo khác vì dòng `ROLLBACK` ở cuối file, và không tính phiếu ghi sau Bước 3; f) Bước 8 không hiện dòng `cards`; g) điền STT phải sau Bước 4.2. `VoucherEntryDatabaseTests` đổi để chạy được file rollback có `-v app_role`. `mvn test` 258 test, 0 lỗi. **Chưa thử:** role ứng dụng, `grants.sql`, UAT, máy của PO |
| 13 | 17/12/2026 | Sửa thứ tự phụ thuộc trong ORDER, qn-29 tìm ra khi áp lên DB trắng: hàm SQL `portal_v2.voucher_rows` trong `portal-voucher-entry-v1.sql` đọc `voucher_review.voucher_number`, `voucher_review.stt_gs`, `purchase.receipt.voucher_number`, `purchase.receipt.stt_gs` và bảng `voucher_number_registry`, nhưng `portal-voucher-numbering-v1.sql` chạy sau mới tạo, nên `apply-migrations.py` dừng trên DB chưa có Đợt B2 (UAT không bị vì đã có từ B2). Sửa ít nhất: `portal-voucher-entry-v1.sql` tạo trước (`CREATE TABLE IF NOT EXISTS` và `ADD COLUMN IF NOT EXISTS`, cùng kiểu và ràng buộc khóa với numbering-v1; ràng buộc CHECK và dữ liệu vẫn do numbering-v1 làm), không đổi hành vi. Thêm `tools/check_migration_order.py`: dựng cụm PostgreSQL tạm (initdb, 127.0.0.1, xóa sau khi chạy, không đụng DB nào khác) từ dump schema `public` cũ, áp đúng ORDER với `check_function_bodies` mặc định (bật), rồi áp lần hai; rồi áp ORDER của `fe1b13d` (54 file) trước, ORDER hiện tại hai lần. Trước khi sửa: dừng ở `portal-voucher-entry-v1.sql` (`column v.voucher_number does not exist`). Sau khi sửa: 56/56 file, cả ba kịch bản đạt. Soát toàn bộ ORDER bằng cách chạy này: không còn phụ thuộc phía trước nào khác trong hàm SQL (hàm plpgsql không kiểm tra khi tạo, ghi "late bound" ở đầu entry-v1). |

### 4.4 Lưu ý hợp đồng cho FE (`TASK-C1-FE`)

**4 route mới.** Lỗi trả `{message, code, errors}`.

| Route | Trả |
|---|---|
| `GET /portal/partner-merges?tab=suggested\|done&search=&page=1&size=25` (`size` tối đa 100) | `{total, page, size, may_merge, rows}`. `suggested`: `{key, reason: "tax_code"\|"name", needs_check, partners[]}`. `done`: `{id, at, actor, kept, merged[], values{}, result, undone_at, undone_by, undo_reason, can_undo}`; `kept`, `merged` là thẻ trước khi ghép, `actor = "migration"` là lần tự ghép |
| `POST /portal/partner-merges/preview` `{keep, merge[]}` | `{keep, partners[], conflicts[{field, values[{id, value}]}], after, versions{}, may_merge}`. Mỗi `partners[]` và `after` có thêm `du_no, du_co, du_no_ncc, du_co_ncc, turnover{"131": {lines, debit, credit}, "331": {…}}` (mọi kỳ) |
| `POST /portal/partner-merges` `{id (UUID), keep, merge[], values{}, versions{}}` | `{id, partner}`. `versions` là bắt buộc, lấy từ preview |
| `POST /portal/partner-merges/{id}/undo` `{reason}` (tối đa 500 ký tự) | `{id, partners[]}` |

Thẻ đối tác: `id, name, tax_code, address, district, province, phone, email, director, accountant, business, is_customer,
is_supplier, active, version`. Thẻ trong `partners` của lỗi `/dm/upsert` `partner_exists` vẫn là `{id, name, address, roles}`
theo SPEC 5.1.

- `values` chỉ nhận 10 trường của SPEC 5.2 (`name, tax_code, address, district, province, phone, email, director, accountant, business`); không gửi trường thì giữ giá trị của `after`, gửi `null` hoặc rỗng là xóa (riêng `name` không được rỗng).
- Người không phải quản trị đơn vị vẫn xem danh sách và xem trước; ghép và hoàn tác trả 403 `not_allowed`.
- Ghép giữ nguyên trạng thái dùng/ngừng của đối tác giữ lại. Màn ghép nên hiện `active` của từng bên.
- `/dm/*` lỗi đối tác trả thêm `errorCode`, `errorMessage` như cũ: 409 `partner_exists` (kèm `partners`), 409 `partner_merged` (`errors[0].kept_code`), 409 `version_conflict`, 404 `not_found`, 400 `validation_failed`.
- `/dm/upsert` thành công **không trả mã mới cấp** (`data: null` như cũ). `table_code` mới chỉ ghi các trường được gửi; `is_new: true` với mã đã có trả 400.
- Kết quả `/dm/search` bằng `table_code` cũ giữ dạng cũ, không có `version`. Đổi trạng thái đối tác áp dụng cho cả hai vai trò.
- `POST /dm/update` (`update_type=KH-NCC`) và `POST /core/get-list-data` với hai `table_code` cũ đã chuyển sang danh mục mới (SPEC 5.1 không liệt kê, FE Đợt 1 đang gọi). `get-list-data` chỉ trả đối tác đang dùng.
- `GET /portal/partners` có thêm `old_codes`.
- Màn `/cate/*` không còn ghi được ba bảng đối tác (403).
- Gửi duyệt từ chối MST mà nhiều đối tác cùng mang trên dòng TK 131, 331 (ví dụ lỗi ở cuối mục này); hệ thống không
  tự chọn theo vai trò. FE gửi mã đối tác.
- `preview.after.version` là số phiên bản hiện tại của đối tác giữ lại; `versions` gửi khi ghép lấy từ `preview.versions`.

#### Lỗi mới khi gửi duyệt: mã số thuế của nhiều đối tác

Gửi duyệt (và gửi lại phiếu bị trả) từ chối dòng TK 131, 331 ghi mã số thuế mà nhiều đối tác cùng mang. FE đánh
dấu đúng ô theo `errors[]` và cho người dùng chọn lại đối tác (gửi mã đối tác, không gửi MST). Mã đối tác, mã cũ và
MST chỉ của một đối tác vẫn gửi được. Phiếu đã gửi hoặc đã duyệt từ trước vẫn duyệt, ghi sổ như cũ.

```http
POST /api/portal/voucher-reviews
```

Body gửi:

```json
{
  "id": "817ff5b0-d945-442f-97e1-d2072634ea7e",
  "day": "2026-02-10",
  "kind": "chungtughiso",
  "title": "Ví dụ MST trùng",
  "payload": {
    "currency": "VND",
    "header": {
      "tenDonVi": "Công ty TNHH Ví Dụ"
    },
    "entries": [
      {
        "debit": "131",
        "credit": "511",
        "amount": 1000,
        "chiTietNo": "9724389536"
      }
    ]
  }
}
```

Trả 400:

```json
{
  "message": "Dòng 1 · Chi tiết Nợ TK 131: mã số thuế 9724389536 có nhiều đối tác. Chọn lại đối tác ở dòng này.",
  "code": "validation_failed",
  "errors": [
    {
      "tab": "entries",
      "line": 1,
      "field": "chiTietNo"
    }
  ]
}
```

#### Ví dụ JSON của bốn route (SPEC 5.2)

Ghi lại từ BE chạy thật trên DB test với hai đối tác giả cùng MST, khác địa chỉ. Mã, MST, id lần ghép, giờ và
người làm là của lần chạy đó. Không lược trường nào.

**1a. Gợi ý ghép**

```http
GET /api/portal/partner-merges?tab=suggested&search=9714714809&page=1&size=20
```

Trả 200:

```json
{
  "total": 1,
  "page": 1,
  "size": 20,
  "may_merge": true,
  "rows": [
    {
      "key": "tax:9714714809",
      "reason": "tax_code",
      "partners": [
        {
          "id": "DT00005", "name": "Công ty TNHH Ví Dụ", "email": null, "phone": null, "active": true,
          "address": "1 Lê Lợi, Đà Nẵng", "version": 1, "business": null, "director": null, "district": null,
          "province": null, "tax_code": "9714714809", "accountant": null, "is_customer": true,
          "is_supplier": false
        },
        {
          "id": "DT00006", "name": "Công ty TNHH Ví Dụ", "email": null, "phone": null, "active": true,
          "address": "25 Trần Phú, Đà Nẵng", "version": 1, "business": null, "director": null, "district": null,
          "province": null, "tax_code": "9714714809", "accountant": null, "is_customer": false,
          "is_supplier": true
        }
      ],
      "needs_check": false
    }
  ]
}
```

**1b. Lịch sử đã ghép (sau bước 3)**

```http
GET /api/portal/partner-merges?tab=done&search=9714714809
```

Trả 200:

```json
{
  "total": 1,
  "page": 1,
  "size": 25,
  "may_merge": true,
  "rows": [
    {
      "at": "2026-12-16T21:51:27.11776+07:00",
      "id": "0f921585-2013-415c-adf6-1645909a4cd0",
      "kept": {
        "id": "DT00005", "name": "Công ty TNHH Ví Dụ", "email": null, "phone": null, "active": true,
        "address": "1 Lê Lợi, Đà Nẵng", "version": 1, "business": null, "director": null, "district": null,
        "province": null, "tax_code": "9714714809", "accountant": null, "is_customer": true, "is_supplier": false
      },
      "actor": "98000000-0000-4000-8000-000000000001",
      "merged": [
        {
          "id": "DT00006", "name": "Công ty TNHH Ví Dụ", "email": null, "phone": null, "active": true,
          "address": "25 Trần Phú, Đà Nẵng", "version": 1, "business": null, "director": null, "district": null,
          "province": null, "tax_code": "9714714809", "accountant": null, "is_customer": false,
          "is_supplier": true
        }
      ],
      "result": {
        "id": "DT00005", "name": "Công ty TNHH Ví Dụ", "email": null, "phone": null, "active": true,
        "address": "1 Lê Lợi, Đà Nẵng", "version": 2, "business": null, "director": null, "district": null,
        "province": null, "tax_code": "9714714809", "accountant": null, "is_customer": true, "is_supplier": true
      },
      "values": {"address": "1 Lê Lợi, Đà Nẵng"},
      "can_undo": true,
      "undone_at": null,
      "undone_by": null,
      "undo_reason": null
    }
  ]
}
```

**2. Xem trước**

```http
POST /api/portal/partner-merges/preview
```

Body gửi:

```json
{"keep": "DT00005", "merge": ["DT00006"]}
```

Trả 200:

```json
{
  "keep": "DT00005",
  "partners": [
    {
      "id": "DT00005",
      "name": "Công ty TNHH Ví Dụ",
      "du_co": null,
      "du_no": 1500000,
      "email": null,
      "phone": null,
      "active": true,
      "address": "1 Lê Lợi, Đà Nẵng",
      "version": 1,
      "business": null,
      "director": null,
      "district": null,
      "province": null,
      "tax_code": "9714714809",
      "turnover": {"131": {"debit": 0, "lines": 0, "credit": 0}, "331": {"debit": 0, "lines": 0, "credit": 0}},
      "du_co_ncc": null,
      "du_no_ncc": null,
      "accountant": null,
      "is_customer": true,
      "is_supplier": false
    },
    {
      "id": "DT00006",
      "name": "Công ty TNHH Ví Dụ",
      "du_co": null,
      "du_no": null,
      "email": null,
      "phone": null,
      "active": true,
      "address": "25 Trần Phú, Đà Nẵng",
      "version": 1,
      "business": null,
      "director": null,
      "district": null,
      "province": null,
      "tax_code": "9714714809",
      "turnover": {"131": {"debit": 0, "lines": 0, "credit": 0}, "331": {"debit": 0, "lines": 0, "credit": 0}},
      "du_co_ncc": null,
      "du_no_ncc": null,
      "accountant": null,
      "is_customer": false,
      "is_supplier": true
    }
  ],
  "conflicts": [
    {
      "field": "address",
      "values": [{"id": "DT00005", "value": "1 Lê Lợi, Đà Nẵng"}, {"id": "DT00006", "value": "25 Trần Phú, Đà Nẵng"}]
    }
  ],
  "after": {
    "id": "DT00005",
    "name": "Công ty TNHH Ví Dụ",
    "du_co": null,
    "du_no": 1500000,
    "email": null,
    "phone": null,
    "active": true,
    "address": "1 Lê Lợi, Đà Nẵng",
    "version": 1,
    "business": null,
    "director": null,
    "district": null,
    "province": null,
    "tax_code": "9714714809",
    "turnover": {"131": {"debit": 0, "lines": 0, "credit": 0}, "331": {"debit": 0, "lines": 0, "credit": 0}},
    "du_co_ncc": null,
    "du_no_ncc": null,
    "accountant": null,
    "is_customer": true,
    "is_supplier": true
  },
  "versions": {"DT00005": 1, "DT00006": 1},
  "may_merge": true
}
```

**3. Ghép**

```http
POST /api/portal/partner-merges
```

Body gửi:

```json
{
  "keep": "DT00005",
  "merge": ["DT00006"],
  "id": "0f921585-2013-415c-adf6-1645909a4cd0",
  "versions": {"DT00005": 1, "DT00006": 1},
  "values": {"address": "1 Lê Lợi, Đà Nẵng"}
}
```

Trả 200:

```json
{
  "id": "0f921585-2013-415c-adf6-1645909a4cd0",
  "partner": {
    "id": "DT00005", "name": "Công ty TNHH Ví Dụ", "email": null, "phone": null, "active": true,
    "address": "1 Lê Lợi, Đà Nẵng", "version": 2, "business": null, "director": null, "district": null,
    "province": null, "tax_code": "9714714809", "accountant": null, "is_customer": true, "is_supplier": true
  }
}
```

**4. Hoàn tác**

```http
POST /api/portal/partner-merges/0f921585-2013-415c-adf6-1645909a4cd0/undo
```

Body gửi:

```json
{"reason": "Ghép nhầm"}
```

Trả 200:

```json
{
  "id": "0f921585-2013-415c-adf6-1645909a4cd0",
  "partners": [
    {
      "id": "DT00005", "name": "Công ty TNHH Ví Dụ", "email": null, "phone": null, "active": true,
      "address": "1 Lê Lợi, Đà Nẵng", "version": 3, "business": null, "director": null, "district": null,
      "province": null, "tax_code": "9714714809", "accountant": null, "is_customer": true, "is_supplier": false
    },
    {
      "id": "DT00006", "name": "Công ty TNHH Ví Dụ", "email": null, "phone": null, "active": true,
      "address": "25 Trần Phú, Đà Nẵng", "version": 3, "business": null, "director": null, "district": null,
      "province": null, "tax_code": "9714714809", "accountant": null, "is_customer": false, "is_supplier": true
    }
  ]
}
```

### 4.5 Kiểm chứng và phần chưa kiểm chứng

| AC | Kết quả | Bằng chứng |
|---|---|---|
| 01, 02, 03, 17 | Đạt | `PartnerMigrationDatabaseTests` |
| 04, 18 | Đạt | `PartnerReportDatabaseTests`, `PartnerMergeDatabaseTests` |
| 14 | Đạt | `PartnerReportDatabaseTests`; `PartnerMergeDatabaseTests`: trước ghép, sau ghép, sau hoàn tác, có và không có đối tác khác cùng MST, MST bên giữ lại đã đổi |
| 05, 07, 08, 09, 15 | Đạt | `PartnerMergeDatabaseTests` |
| 06 | Đạt | So sổ và chứng từ trước/sau ở test chuyển đổi, ghi sổ, ghép |
| 10, 11 | Đạt phần BE | `PartnerPostingDatabaseTests` (gồm chặn MST của nhiều đối tác khi gửi duyệt); giao diện chờ FE |
| 12, 13, 19 | Đạt | `PartnerCatalogDatabaseTests` |
| 16 | **Đạt một phần** | FE Đợt 1 thêm, sửa, ngừng dùng: đạt. **Role ứng dụng bị từ chối ghi bảng cũ: CHƯA đạt, chuyển sang kiểm trên UAT** bằng `tools/app_role_check.sql` (Bước 5 của UAT-RUNBOOK). Chỉ ghi đạt khi script báo 0 LỖI trên UAT |
| 20 | Chưa | Thuộc FE |

Chưa kiểm chứng:

- Quyền bằng role ứng dụng (không có trên DB test, PO không cho tạo): `grants.sql` thật, `grants-check.sql`, `api-smoke.py`, AC-16. Mọi test đã chạy bằng role owner. Việc kiểm chuyển sang UAT: PO chạy `tools/app_role_check.sql` theo [UAT-RUNBOOK.md](UAT-RUNBOOK.md). Đường ĐẠT của script chưa từng chạy với role ứng dụng thật; script cũng chưa chạy trong DBeaver.
- BE cũ trên UAT là `fe1b13d` (chưa có Đợt 1): đã chạy với DB test đã migrate và đã diễn tập quay lui về `fe1b13d` và `f1a23c7` (dòng 12, role chủ DB, không `grants.sql`). Chưa thử trên UAT, chưa thử với role ứng dụng, chưa chạy các khối PowerShell trên máy PO. Ảnh hưởng lên BE cũ giữa lúc áp migration và lúc BE mới lên đã thử với BE nền `f1a23c7` và `fe1b13d` bằng role owner (smoke 26/26, thêm khách hàng ở màn cũ vào bảng cũ rồi chạy lại migration thì chép đúng 1 thẻ, chạy lần hai không thêm). Không biết UAT đang chạy đúng bản nào. Việc role ứng dụng bị từ chối ghi bảng cũ chỉ suy ra từ SQL.
- FE Đợt 1 (`01c8956`) chưa chạy thật với BE này; mới kiểm bằng test BE gửi đúng dạng dữ liệu của FE.
- Dữ liệu thật: chưa chạy `tools/partner_audit.sql`, `tools/partner_balance_compare.sql` trên UAT. Cần chạy trước và sau khi áp migration.
- `AC-18` đo trên máy test, không phải máy chủ triển khai. Bảng sổ không có chỉ mục theo `mst`, `doituong`.
- Thủ tục ghi sổ cũ chỉ có trong DB (đơn vị chưa bật duyệt) lưu mã như được gửi: báo cáo quy đổi đúng nhưng không tự thêm vai trò.
- Thẻ đã chuyển mà BE cũ sửa trong khoảng giữa migration và deploy không được chép lại khi chạy migration lần hai; chỉ thẻ mới thêm được chép.
- File rollback không chép lại dư đầu vào bảng cũ cho các đối tác có tham gia ghép.
