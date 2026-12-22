# PLAN · Thêm năm làm việc cho đơn vị (`FEAT-FISCAL-YEAR-01`)

| Thuộc tính | Giá trị |
|---|---|
| Trạng thái | **DRAFT · chờ review thiết kế độc lập và Human Gate 1** |
| Ngày / phụ trách | 22/12/2026 (+07) · SA/TechLead (qn-3) |
| SPEC | [SPEC.md](SPEC.md) cùng commit với file này, đã gồm các bổ sung ở mục 1 |
| Mã nền | BE `d9160255d89d8a25b4301de1866b178a91f2fbdf` · FE `71eb6677b4316413188640273a2f9d99bd99ba3e` |
| Mức rủi ro | Cao: đổi procedure, số dư đầu kỳ và năm mặc định của mọi người dùng |
| Bằng chứng | Đọc mã. DDL đọc trên DB test cô lập. Chưa kiểm trên Aiven. |

Đường dẫn `db/` là `src/main/resources/db/`.

## 1. Bổ sung cho SPEC sau khi rà mã

| Mã | Phát hiện | Quyết định thiết kế |
|---|---|---|
| S1 | SPEC 5.1 lấy năm của ngày nhập số dư làm năm đầu. Ngày này có thể là 31/12/2022 trong khi danh sách năm bắt đầu từ 2023. Khi đó không năm nào sửa được số dư. | Chỉ dùng năm của ngày nhập số dư khi năm đó có trong danh sách. Không thì lấy năm nhỏ nhất. |
| S2 | Bộ số dư dùng chung còn năm đường ghi khác ngoài màn Số dư đầu kỳ: nhập Excel danh mục tài khoản và chi tiết (`db/portal-catalog-v1.sql:152-168`), `POST /api/dm/upsert`, `/api/dm/update`, `/api/dm/taikhoan/update-balance` (`CateService.java:209-248`), và `/api/cate/create\|edit\|update/{bảng}` (`db/portal-metadata-v1.sql:53`, do PO/BA phát hiện). Chỉ khóa một màn thì vẫn nhập đè được. | Kiểm năm ở năm đường đầu, cấm hẳn đường `/api/cate`, xem mục 4. |
| S3 | Khóa số dư đời cũ có `year = 0`, hiệu lực với mọi năm (`db/portal-ba1712-c2-v1.sql:594`, `:815`). Đơn vị chốt số dư trước đợt 22/12 sẽ không khai được tồn đầu cho năm vừa thêm. Bấm Mở lại ở năm mới thì mở luôn số dư năm đầu (`:894`). | Khi thêm năm, tách khóa `0` thành khóa cho từng năm đang có. Năm cũ vẫn khóa, năm mới để mở. |
| S4 | Lời nhắc thiếu năm cần ngày hiện tại. Mỗi màn tự tính thì dễ lệch múi giờ. | Máy chủ tính và trả `remind_year`. |

Giữ nguyên quyền thêm tài sản mới ở danh mục tài sản trong các năm sau, vì đó là nghiệp vụ mua tài sản bình thường. Chỉ tab Tài sản ở màn Số dư đầu kỳ bị khóa.

**Ghi nhận, không sửa trong đợt này**

- `opening_guard` trên `tbldmtaisan` có vẻ chặn cả việc thêm tài sản mới có nguyên giá khi đơn vị đã chốt số dư ở bất kỳ năm nào (`db/product-v4.sql:134`, `db/portal-ba1712-c2-v1.sql:206`). Mới đọc mã, chưa chạy thử. QA kiểm trong đợt này, nếu đúng thì mở việc riêng.
- Đã chốt năm bất kỳ thì số dư dùng chung cũng khóa. Muốn sửa số dư năm đầu phải mở lại cả các năm đã chốt.
- `/api/dm/update` bỏ qua kiểm quyền quản trị với bảng tài khoản (`CateService.java:216`). Procedure phía sau không có trong Git nên chưa rõ ghi được cột nào. Mở việc riêng cùng dòng dưới.
- Đăng nhập nhận `financialYear` do máy khách gửi mà không kiểm danh sách (`AuthService.java:64-67`). Người dùng vẫn chỉ ở trong đơn vị mình có quyền, nên không lộ dữ liệu chéo MST. Mở việc riêng.

## 2. Cơ sở dữ liệu

File mới `db/portal-year-v1.sql`, đặt trong `ORDER` của `deploy/render/apply-migrations.py` **trước** `portal-actions-v1`. Nhờ vậy các procedure sửa tại chỗ không gọi hàm chưa có trong lúc đang chạy migration.

| Đối tượng | Nội dung |
|---|---|
| `portal_v2.year_log` | `id, mst, year, actor, months date[], at`. Unique `(mst, year)`. Role ứng dụng chỉ `SELECT, INSERT`: thêm `REVOKE UPDATE, DELETE` trong `grants.sql`. |
| `portal_v2.vn_today()` | Ngày hiện tại theo `Asia/Ho_Chi_Minh`. |
| `portal_v2.unit_default_year(mst, today)` | SPEC 4.4. |
| `portal_v2.unit_next_year(mst, today)` | SPEC 4.2, `null` khi không còn năm để thêm. |
| `portal_v2.unit_remind_year(mst, today)` | Năm hiện tại nếu thiếu. Từ 01/12 thì năm sau nếu thiếu. Còn lại `null`. |
| `portal_v2.unit_first_year(mst)` | S1. |
| `portal_v2.unit_year_add_v1` | Mục 3. |
| `portal_v2.unit_year_log_v1` | Nhật ký của MST trong phạm vi, tối đa 50 dòng, có tên người. |
| `portal_v2.opening_shared_check_v1` | Mục 4. |

Các hàm nhận `today` làm tham số để test được mốc 31/12 và 01/01 mà không đổi giờ máy.

Bảng năm đã có khóa chính `(namtc, mst)` trên DB test, nên **không thêm khóa mới**. DB test chạy PostgreSQL 18.4 còn Aiven 16.16, nên không dùng cú pháp chỉ có từ bản 17.

Sửa tại chỗ:

| File | Sửa |
|---|---|
| `db/portal-actions-v1.sql` `units_v1` | Thêm `default_year`, `next_year`, `remind_year`. Cột cũ giữ nguyên. |
| `db/portal-auth-v1.sql` `auth_latest_v1` | Dùng `unit_default_year`. |
| `db/portal-ba1712-c2-v1.sql` | `opening_state_v1` thêm `firstYear`. `opening_save_v1` chặn ba tab dùng chung. `opening_rows_v1` nhánh `inventory` không so khi khác năm đầu. |
| `db/portal-catalog-v1.sql` `catalog_write_v1` | Chặn đổi số dư ở năm khác năm đầu. |
| `db/portal-metadata-v1.sql` `metadata_write_v1` | Từ chối `tbldmtaikhoan`, `tbldmtaikhoan_chitiet` bằng `TB403`, như ba bảng đối tác. |

Không sửa dữ liệu có sẵn khi chạy migration. Khóa `0` chỉ được tách khi có người thêm năm.

## 3. Thêm năm

`POST /api/portal/access/years` → `UnitController` → `UnitService.addYear` → `UnitRepository` → `portal_v2.unit_year_add_v1`, trong một giao dịch:

1. `pg_advisory_xact_lock(hashtextextended(mst, 0))`, cùng khóa với `unit_create_v1`.
2. Kiểm `unit_access.role = 'manager'` với `FOR SHARE`. Sai thì `V0403 not_manager`.
3. Năm đã có: `trang_thai = 1` thì trả `created: false` và dừng, khác 1 thì `V0409 year_inactive`.
4. Khác `unit_next_year` thì `V0409 year_not_next`.
5. Thêm dòng năm, tên "Năm N", trạng thái 1.
6. Chỉ khi đã có `purchase.unit` và loại hình khác `household`: thêm kỳ theo SPEC 4.3, bỏ tháng trước tháng mở sổ và tháng có `period_lock`, `ON CONFLICT DO NOTHING`. **Không gọi `review_period_v1`**, vì lệnh đó tự đưa đơn vị vào luồng duyệt.
7. Tách khóa số dư `0` theo S3, giữ nguyên người khóa và thời điểm khóa.
8. Ghi `year_log`.

Trả về `{year, created, years, openedMonths, hasStock}`. MST và người dùng lấy từ phạm vi đã kiểm, bỏ qua MST trong nội dung gửi lên. `SubscriptionAccess` đã chặn sẵn gói hết hạn, chỉ đọc và lưu trữ vì đây là lệnh ghi.

`GET /api/portal/access/years` trả nhật ký. `/auth/years` thêm `data.default_year` cho trang đăng nhập cũ.

## 4. Khóa số dư dùng chung ở năm sau (Q7)

Một quy tắc, một hàm kiểm: ở năm khác `unit_first_year`, không cho thay đổi `du_no_dau_ky`, `du_co_dau_ky` của tài khoản và chi tiết. Gửi lại đúng số cũ vẫn được, vì form sửa tài khoản luôn gửi kèm hai số này.

| Đường ghi | Chỗ chặn |
|---|---|
| Màn Số dư đầu kỳ, sửa và nhập Excel (ba tab) | `opening_save_v1` |
| Nhập Excel danh mục tài khoản, chi tiết | `CatalogTransfer` truyền thêm năm, `catalog_write_v1` kiểm |
| `/api/dm/upsert`, `/api/dm/update`, `/api/dm/taikhoan/update-balance` | `CateService.write` gọi `opening_shared_check_v1` trước khi ghi. Các procedure `public.sp_*` này không có trong Git nên không sửa chúng. |
| `/api/cate/create`, `edit`, `update`, `remove` | `metadata_write_v1` cấm hẳn hai bảng tài khoản ở mọi năm. Hai bảng này đã có màn riêng, có kiểm quyền. |

Mã lỗi chung `opening_first_year_only`, HTTP 409: "Số dư tài khoản chỉ sửa được ở năm đầu ghi sổ {năm}." Phiên không có năm thì dùng năm mặc định.

## 5. Giao diện

| File | Sửa |
|---|---|
| `src/utils/work-unit.js` | Hàm `defaultYear(unit)`: dùng `default_year`, không có thì lấy năm đầu danh sách như cũ. |
| `src/permission.js:29`, `EnterBook.vue:43`, `Units.vue:124,145`, `login/index.vue:234` | Dùng năm mặc định của máy chủ. |
| Component mới `UnitYears.vue` trong màn Đơn vị kế toán | Khối Năm làm việc, nút thêm, kết quả, nhật ký, hướng dẫn tồn kho theo SPEC 8.1. |
| `Navbar.vue` | Dòng "Thêm năm N" cho quản trị, mở khối trên. Giữ `mayLeaveWork`. |
| Tổng quan, Đơn vị kế toán, Sổ thu chi | Lời nhắc theo `remind_year`. |
| `OpeningBalances.vue` | Ba tab chỉ xem khi khác năm đầu, sửa câu "Năm bắt đầu ghi sổ". |
| `AccountForm.vue`, `dm-taikhoan/index.vue` | Hai ô số dư chỉ xem khi khác năm đầu. |

Không hộp thoại. Không hiện nút khi máy chủ chưa trả `next_year`, nên FE lên trước BE vẫn an toàn.

## 6. Kiểm thử

- **BE**: FY01 đến FY30 trừ phần giao diện, thêm S1 đến S3. Bắt buộc có: 10 yêu cầu cùng lúc, lỗi giữa chừng không để lại dữ liệu, đơn vị ngoài luồng duyệt vẫn ở ngoài, sáu đường ghi số dư, mốc 31/12 và 01/01. Kèm `mvn test` và `ArchitectureCheck`.
- **FE**: đơn vị kiểm thử cho năm mặc định và khối Năm làm việc, lint, build.
- **QA**: chạy lại toàn bộ FY trên DB test, thêm một ca từ đầu đến cuối: thêm năm, chuyển năm, lập phiếu, duyệt, ghi sổ, xem báo cáo.
- Chạy migration hai lần liên tiếp phải cho kết quả như nhau.

Bổ sung tiêu chí:

| Mã | Tình huống | Kết quả |
|---|---|---|
| FY33 | Ngày nhập số dư 31/12/2022, danh sách năm từ 2023 | Năm đầu là 2023, số dư sửa được ở 2023, chỉ xem ở 2024. |
| FY34 | Ở năm 2026, đổi số dư TK 111 qua nhập Excel danh mục và ba API `/api/dm` | Cả bốn bị từ chối, số dư không đổi. Ghi hai bảng tài khoản qua `/api/cate` bị từ chối ở mọi năm. Sửa tên tài khoản và thêm tài khoản số dư 0 vẫn được. |
| FY35 | Đơn vị có khóa số dư đời cũ, năm 2023 đến 2025, thêm 2026 | Ba năm cũ vẫn khóa, khai được tồn đầu 2026. Mở lại ở 2026 không mở năm 2023. |
| FY36 | Đã chốt số dư, thêm tài sản mới mua năm 2026 ở danh mục | Ghi nhận kết quả, không chặn phát hành đợt này nếu giống trước. |

## 7. Phát hành

1. Đếm chỉ đọc trên Aiven theo SPEC mục 9, thêm: khóa chính của `tbldmnamtaichinh`, số đơn vị có khóa `year = 0`, số đơn vị có ngày nhập số dư ngoài danh sách năm, `k_metadata` có khai hai bảng tài khoản không. **Cần Human cho phép.**
2. BE một PR, FE một PR vào `feature/trustbook-commerce`. QA kiểm trên hai head đó.
3. **Dừng chờ Human** xem kết quả QA.
4. Sao lưu Aiven, chạy migration, kiểm quyền role ứng dụng. **Cần Human cho phép.**
5. Merge FE rồi cập nhật `PORTAL_REV`, merge BE vào `main`, theo dõi Render. **Dừng trước mỗi lần merge vào `main`.**

Quay lui: triển khai lại bản BE và FE cũ. Procedure mới chỉ thêm cột nên bản cũ vẫn chạy. Năm đã thêm và khóa đã tách giữ nguyên.

## 8. Phân việc

| Task | Vai trò | Phụ thuộc |
|---|---|---|
| `TASK-FISCAL-YEAR-BE` | DEV-BE, một worker | Gate 1 |
| `TASK-FISCAL-YEAR-FE` | DEV-FE, một worker, chạy song song theo hợp đồng ở mục 3 và 4 | Gate 1 |
| `TASK-FISCAL-YEAR-QA` | QA, tối đa hai vòng | BE và FE xong |
| `TASK-FISCAL-YEAR-SEC` | SEC kiểm quyền thêm năm và phạm vi MST | BE xong, Human quyết có chạy hay không |
