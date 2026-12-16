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

- **BE:** `ArchitectureCheck` 0 vi phạm; `test_architecture.py`; `route_trace.py` 209; `RouteContractTests` 205; `mvn test` chạy thật trên DB cô lập, không lỗi; thử bằng tài khoản ứng dụng `trustbook_agent_app`.
- **FE:** eslint, unit test, `build:prod`.
- **Ghép hai bên:** AC-05, AC-07, AC-10, AC-11, AC-16 trên trình duyệt.

### 3.5 Triển khai sau Human Gate 2

1. Chạy `partner_audit.sql` trên UAT, PO xem số cặp tự ghép và số mã trùng.
2. Sao lưu. Lưu kết quả `partner_balance_compare.sql` trước khi chuyển.
3. Áp migration, `grants.sql`, lên BE, chạy lại migration một lần, rồi lên FE.
4. Chạy lại `partner_balance_compare.sql`. **Chênh lệch theo tài khoản phải bằng 0**, khác 0 thì quay lui.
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

Người làm: worker `[DEV-BE]`, nhánh `feat/FEAT-PARTNER-MERGE-01-be`, mã nền `f1a23c7`, spec `33961b8`.

### 4.1 Mã nền (bước 0, 16/12/2026)

DB test `localhost:5433/trustbook_agent_test`, role `trustbook_agent`, dữ liệu giả. Đã áp mọi migration trong `ORDER` (trừ `purchase-workflow` chỉ chạy một lần).

| Lệnh | Kết quả trên mã nền |
|---|---|
| `mvn test` | 215 test, 0 lỗi, 0 bỏ qua |
| `ArchitectureCheck --all`, `--base f1a23c7` | 0 vi phạm |
| `python tools/test_architecture.py` | 3 test đạt |
| `python tools/route_trace.py` | 205 route và job, 402 procedure |

Role `trustbook_agent_app` chưa có trên máy chủ test lúc bắt đầu.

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

### 4.4 Lưu ý hợp đồng cho FE (`TASK-C1-FE`)

**4 route mới.** Lỗi trả `{message, code, errors}`.

| Route | Trả |
|---|---|
| `GET /portal/partner-merges?tab=suggested\|done&search=&page=1&size=25` (`size` tối đa 100) | `{total, page, size, may_merge, rows}`. `suggested`: `{key, reason: "tax_code"\|"name", needs_check, partners[]}`. `done`: `{id, at, actor, kept, merged[], values{}, result, undone_at, undone_by, undo_reason, can_undo}`; `kept`, `merged` là thẻ trước khi ghép, `actor = "migration"` là lần tự ghép |
| `POST /portal/partner-merges/preview` `{keep, merge[]}` | `{keep, partners[], conflicts[{field, values[{id, value}]}], after, versions{}, may_merge}`. Mỗi `partners[]` và `after` có thêm `du_no, du_co, du_no_ncc, du_co_ncc, turnover{"131": {lines, debit, credit}, "331": {…}}` (mọi kỳ) |
| `POST /portal/partner-merges` `{id (UUID), keep, merge[], values{}, versions{}}` | `{id, partner}`. `versions` là bắt buộc, lấy từ preview |
| `POST /portal/partner-merges/{id}/undo` `{reason}` (tối đa 500 ký tự) | `{id, partners[]}` |

Thẻ đối tác: `id, name, tax_code, address, district, province, phone, email, director, accountant, business, roles[], active, version`.

- `values` chỉ nhận 10 trường của SPEC 5.2 (`name, tax_code, address, district, province, phone, email, director, accountant, business`); không gửi trường thì giữ giá trị của `after`, gửi `null` hoặc rỗng là xóa (riêng `name` không được rỗng).
- Người không phải quản trị đơn vị vẫn xem danh sách và xem trước; ghép và hoàn tác trả 403 `not_allowed`.
- Ghép giữ nguyên trạng thái dùng/ngừng của đối tác giữ lại. Màn ghép nên hiện `active` của từng bên.
- `/dm/*` lỗi đối tác trả thêm `errorCode`, `errorMessage` như cũ: 409 `partner_exists` (kèm `partners`), 409 `partner_merged` (`errors[0].kept_code`), 409 `version_conflict`, 404 `not_found`, 400 `validation_failed`.
- `/dm/upsert` thành công **không trả mã mới cấp** (`data: null` như cũ). `table_code` mới chỉ ghi các trường được gửi; `is_new: true` với mã đã có trả 400.
- Kết quả `/dm/search` bằng `table_code` cũ giữ dạng cũ, không có `version`. Đổi trạng thái đối tác áp dụng cho cả hai vai trò.
- `POST /dm/update` (`update_type=KH-NCC`) và `POST /core/get-list-data` với hai `table_code` cũ đã chuyển sang danh mục mới (SPEC 5.1 không liệt kê, FE Đợt 1 đang gọi). `get-list-data` chỉ trả đối tác đang dùng.
- `GET /portal/partners` có thêm `old_codes`.
- Màn `/cate/*` không còn ghi được ba bảng đối tác (403).

### 4.5 Kiểm chứng và phần chưa kiểm chứng

| AC | Kết quả | Bằng chứng |
|---|---|---|
| 01, 02, 03, 17 | Đạt | `PartnerMigrationDatabaseTests` |
| 04, 14, 18 | Đạt | `PartnerReportDatabaseTests`, `PartnerMergeDatabaseTests` |
| 05, 07, 08, 09, 15 | Đạt | `PartnerMergeDatabaseTests` |
| 06 | Đạt | So sổ và chứng từ trước/sau ở test chuyển đổi, ghi sổ, ghép |
| 10, 11 | Đạt phần BE | `PartnerPostingDatabaseTests`; giao diện chờ FE |
| 12, 13, 19 | Đạt | `PartnerCatalogDatabaseTests` |
| 16 | **Đạt một phần** | FE Đợt 1 thêm, sửa, ngừng dùng: đạt. **Role ứng dụng bị từ chối ghi bảng cũ: chưa kiểm chứng** |
| 20 | Chưa | Thuộc FE |

Chưa kiểm chứng:

- Quyền bằng role ứng dụng (`trustbook_agent_app` chưa có): `grants.sql` thật, `grants-check.sql`, `api-smoke.py`, AC-16. Mọi test đã chạy bằng role owner.
- FE Đợt 1 (`01c8956`) chưa chạy thật với BE này; mới kiểm bằng test BE gửi đúng dạng dữ liệu của FE.
- Dữ liệu thật: chưa chạy `tools/partner_audit.sql`, `tools/partner_balance_compare.sql` trên UAT. Cần chạy trước và sau khi áp migration.
- `AC-18` đo trên máy test, không phải máy chủ triển khai. Bảng sổ không có chỉ mục theo `mst`, `doituong`.
- Thủ tục ghi sổ cũ chỉ có trong DB (đơn vị chưa bật duyệt) lưu mã như được gửi: báo cáo quy đổi đúng nhưng không tự thêm vai trò.
- Thẻ đã chuyển mà BE cũ sửa trong khoảng giữa migration và deploy không được chép lại khi chạy migration lần hai; chỉ thẻ mới thêm được chép.
- File rollback không chép lại dư đầu vào bảng cũ cho các đối tác có tham gia ghép.
