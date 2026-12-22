# PLAN · Thêm năm làm việc cho đơn vị (`FEAT-FISCAL-YEAR-01`)

| Thuộc tính | Giá trị |
|---|---|
| Trạng thái | **APPROVED tại Human Gate 1, 22/12/2026 (+07)**, theo cả bảy đề xuất Q1 đến Q7 ([SPEC mục 10](SPEC.md#10-quyết-định-của-human-tại-gate-1)). Đã sửa theo review vòng 1 (10 phát hiện) và vòng 2 (4 phát hiện). Chưa triển khai, chưa nghiệm thu. Bốn sửa của vòng 2 chưa được review lại, vì đã đủ hai vòng. |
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

Ở các năm sau vẫn thêm được tài sản mới và sửa phần mô tả. Không đổi được `nguyengia`, `haomon_luyke`, `soluong_dauky` của tài sản **đã có**, vì khấu hao cộng dồn từ các số này (`db/portal-voucher-numbering-v1.sql:412-424`) nên sửa sẽ tính trùng.

### Sửa theo review vòng 1

| Mã | Quyết định |
|---|---|
| F-01 | Ở năm khác năm đầu, chốt số dư chỉ chốt tồn kho của năm đó: không gọi `opening_rollup_v1`, bỏ các phép đối chiếu `totals`, `partners`, `equipment`, `wear`, `inventory`. Nếu giữ rollup, chốt năm 2026 có thể ghi đè số dư năm đầu của tài khoản cha về 0. |
| F-02 | Chặn đổi ba số của tài sản đã có, như trên. |
| F-03 | Quy tắc tách khóa `0` viết lại ở mục 3 bước 7. |
| F-04 | Gom mọi thay đổi SQL vào một file ở cuối `ORDER`, một giao dịch. Bổ sung quyền thực thi và cách quay lui. |
| F-05 | Gắn `@VoucherRuleErrors` cho `UnitController`, `CatalogTransfer`. `CateController.write` trả 409 kèm `code`. |
| F-06 | Chuẩn hóa `table_code` bằng `trim` và chữ thường trước mọi phép kiểm. |
| F-07 | Quy tắc năm viết lại ở mục 2. Bỏ `LocalDate.now()` ở `OpeningService.java:29`, đổi `AuthService.java:66` sang giờ Việt Nam. |
| F-08 | So loại hình bằng `IS DISTINCT FROM 'household'`. Sửa câu báo ở `BookService.java:104`. |
| F-09 | Thêm `TaiKhoanChiTietForm.vue`. Chỉ gọi nhật ký khi vào được sổ. Bỏ kiểm `X-Portal-Year` cho riêng `/api/portal/access/years`, vẫn kiểm `X-Portal-Unit`. |
| F-10 | Bỏ dòng "Thêm năm" trong ô chọn năm trên thanh trên. Đã có lời nhắc và liên kết tới màn Đơn vị kế toán. |

### Sửa theo review vòng 2

| Mã | Quyết định |
|---|---|
| R2-01 | Khi tách khóa `0`, chỉ lấy năm từ 1900 trở lên ở cả ba nguồn. Nếu không, dòng vật tư cũ không ghi năm làm lệnh thêm năm lỗi 500, hoặc khóa `0` bị ghi lại. |
| R2-02 | `unit_default_year` trả `null` khi đơn vị chưa có năm. Chỉ `AuthService` lấy năm hiện tại giờ Việt Nam. Nếu không, FE gửi năm chưa có và mọi API trả 400. |
| R2-03 | BE mới luôn gửi khóa `year`, có thể là `null`, khi đó kiểm theo năm mặc định. `catalog_write_v1` chỉ bỏ kiểm khi hoàn toàn không có khóa `year`, tức là BE cũ. |
| R2-04 | `OpeningService` đọc `firstYear` bằng `path`, thiếu thì coi như chưa chặn. Bỏ các phép đối chiếu ở cả `state()` và `change()` khi khác năm đầu. Chạy lại migration phải trong lúc ngừng nhập liệu. |

**Ghi nhận, không sửa trong đợt này**

- `opening_guard` trên `tbldmtaisan` có vẻ chặn cả việc thêm tài sản mới có nguyên giá khi đơn vị đã chốt số dư ở bất kỳ năm nào (`db/product-v4.sql:134`, `db/portal-ba1712-c2-v1.sql:206`). Mới đọc mã, chưa chạy thử. QA kiểm trong đợt này, nếu đúng thì mở việc riêng.
- Lỗi có từ trước, ở chính năm đầu: thêm tài khoản con dưới tài khoản đang có số dư rồi lưu số dư thì tài khoản cha bị ghi về 0 (`OpeningService.java:198`). Mở việc riêng.
- Đã chốt năm bất kỳ thì số dư dùng chung cũng khóa. Muốn sửa số dư năm đầu phải mở lại cả các năm đã chốt.
- `/api/dm/update` bỏ qua kiểm quyền quản trị với bảng tài khoản (`CateService.java:216`). Procedure phía sau không có trong Git nên chưa rõ ghi được cột nào. Mở việc riêng cùng dòng dưới.
- Đăng nhập nhận `financialYear` do máy khách gửi mà không kiểm danh sách (`AuthService.java:64-67`). Người dùng vẫn chỉ ở trong đơn vị mình có quyền, nên không lộ dữ liệu chéo MST. Mở việc riêng.

## 2. Cơ sở dữ liệu

File mới `db/portal-year-v1.sql`, đặt **cuối** `ORDER` của `deploy/render/apply-migrations.py`, toàn bộ trong một giao dịch, theo cách làm của các file `portal-ba1712-*`. File này tạo đối tượng mới và định nghĩa lại các procedure cần sửa. Không sửa file cũ.

| Đối tượng | Nội dung |
|---|---|
| `portal_v2.year_log` | `id, mst, year, actor, months date[], at`. Unique `(mst, year)`. Role ứng dụng chỉ `SELECT, INSERT`: `REVOKE UPDATE, DELETE` đặt sau dòng 9 của `grants.sql`, và thêm bảng vào `grants-check.sql`. |
| `portal_v2.vn_today()` | Ngày hiện tại theo `Asia/Ho_Chi_Minh`. |
| `portal_v2.unit_default_year(mst, today)` | SPEC 4.4. |
| `portal_v2.unit_next_year(mst, today)` | SPEC 4.2, `null` khi không còn năm để thêm. |
| `portal_v2.unit_remind_year(mst, today)` | Năm hiện tại nếu thiếu. Từ 01/12 thì năm sau nếu thiếu. Còn lại `null`. |
| `portal_v2.unit_first_year(mst)` | S1. |
| `portal_v2.unit_year_add_v1` | Mục 3. |
| `portal_v2.unit_year_log_v1` | Nhật ký của MST trong phạm vi, tối đa 50 dòng, có tên người. |
| `portal_v2.opening_shared_check_v1` | Mục 4. |

Các hàm nhận `today` làm tham số để test được mốc 31/12 và 01/01 mà không đổi giờ máy. Mọi hàm và procedure mới `REVOKE EXECUTE FROM PUBLIC` rồi cấp lại cho role ứng dụng trong `grants.sql`.

Quy tắc chung cho bốn hàm năm:

- Tính mọi dòng, không lọc `trang_thai`, giống danh sách năm hiện nay. Năm ngừng dùng ở giữa dãy không làm kẹt việc thêm năm sau.
- Cả bốn hàm bỏ qua `namtc` nhỏ hơn 1900. Riêng khi tìm năm kế tiếp còn bỏ qua năm lớn hơn năm hiện tại cộng 1. Dùng `LEAD`, không dùng `generate_series`.
- `unit_remind_year` trả `null` khi không còn năm để thêm, khi năm cần nhắc nhỏ hơn năm nhỏ nhất, hoặc khi sổ không ở trạng thái `active`. Nếu dãy năm thiếu ở giữa, lời nhắc nêu năm trên nút.
- Đơn vị chưa có năm nào thì chưa cho lưu số dư đầu kỳ, báo "Thêm năm làm việc trước khi nhập số dư."


Bảng năm đã có khóa chính `(namtc, mst)` trên DB test, nên **không thêm khóa mới**. DB test chạy PostgreSQL 18.4 còn Aiven 16.16, nên không dùng cú pháp chỉ có từ bản 17.

Định nghĩa lại trong file mới:

| Bản hiện tại ở | Thay đổi |
|---|---|
| `db/portal-actions-v1.sql` `units_v1` | Thêm `default_year`, `next_year`, `remind_year`. Cột cũ giữ nguyên. |
| `db/portal-auth-v1.sql` `auth_latest_v1` | Dùng `unit_default_year`. |
| `db/portal-ba1712-c2-v1.sql` | `opening_state_v1` thêm `firstYear`. `opening_save_v1` chặn ba tab dùng chung. `OpeningService` bỏ rollup và các phép đối chiếu theo F-01 khi khác năm đầu. |
| `db/portal-catalog-v1.sql` `catalog_write_v1` | Chặn đổi số dư tài khoản, chi tiết và ba số của tài sản đã có ở năm khác năm đầu. Bỏ kiểm chỉ khi không có khóa `year` (`p ? 'year'` là sai), để BE cũ vẫn chạy khi quay lui. |
| `db/portal-metadata-v1.sql` `metadata_write_v1` | Từ chối `tbldmtaikhoan`, `tbldmtaikhoan_chitiet`, `tbldmtaisan` bằng `TB403`, như ba bảng đối tác. |

Không sửa dữ liệu có sẵn khi chạy migration. Khóa `0` chỉ được tách khi có người thêm năm.

## 3. Thêm năm

`POST /api/portal/access/years` → `UnitController` → `UnitService.addYear` → `UnitRepository` → `portal_v2.unit_year_add_v1`, trong một giao dịch:

1. `pg_advisory_xact_lock(hashtextextended(mst, 0))`, cùng khóa với `unit_create_v1`.
2. Kiểm `unit_access.role = 'manager'` với `FOR SHARE`. Sai thì `V0403 not_manager`.
3. Năm đã có: `trang_thai = 1` thì trả `created: false` và dừng, khác 1 thì `V0409 year_inactive`.
4. Khác `unit_next_year` thì `V0409 year_not_next`.
5. Thêm dòng năm, tên "Năm N", trạng thái 1.
6. Chỉ khi đã có `purchase.unit` và loại hình khác `household`: thêm kỳ theo SPEC 4.3, với `coalesce(mode, '')`, bỏ tháng trước tháng mở sổ và tháng có `period_lock`, `ON CONFLICT DO NOTHING`. **Không gọi `review_period_v1`**, vì lệnh đó tự đưa đơn vị vào luồng duyệt.
7. Tách khóa số dư `0` theo S3. Tập năm nhận khóa là hợp của danh sách năm, `item_opening.year` và `tbldmvattu_hanghoa.nam`, chỉ lấy năm từ 1900, trừ năm vừa thêm. Tập rỗng thì giữ nguyên khóa `0`. Thứ tự: `DELETE ... year = 0 RETURNING` trước, có dòng thì mới `INSERT` theo năm tăng dần, giữ người khóa và thời điểm khóa. Thứ tự này trùng `opening_change_v1` nên không khóa chéo và không khóa lại nhầm.
8. Ghi `year_log`.

Trả về `{year, created, years, openedMonths, hasStock}`, `openedMonths` rỗng khi `created` là `false`. `year` phải là số nguyên JSON, không ép kiểu từ chuỗi. MST và người dùng lấy từ phạm vi đã kiểm, bỏ qua MST trong nội dung gửi lên. `SubscriptionAccess` đã chặn sẵn gói hết hạn, chỉ đọc và lưu trữ vì đây là lệnh ghi.

`GET /api/portal/access/years` trả nhật ký. `/auth/years` thêm `data.default_year` cho trang đăng nhập cũ.

## 4. Khóa số dư dùng chung ở năm sau (Q7)

Một quy tắc, một hàm kiểm: ở năm khác `unit_first_year`, không cho thay đổi `du_no_dau_ky`, `du_co_dau_ky` của tài khoản và chi tiết. Gửi lại đúng số cũ vẫn được, vì form sửa tài khoản luôn gửi kèm hai số này. Dòng mới phải có số dư 0. Tài sản đã có áp cùng quy tắc cho ba số ở mục 1. Hàm kiểm tra dòng cũ theo `id` nếu có, không thì theo mã, và khóa dòng bằng `FOR UPDATE`. Riêng `update-balance` luôn kiểm bảng tài khoản, bất kể `table_code` gửi lên.

| Đường ghi | Chỗ chặn |
|---|---|
| Màn Số dư đầu kỳ, sửa và nhập Excel (ba tab) | `opening_save_v1` |
| Nhập Excel danh mục tài khoản, chi tiết | `CatalogTransfer` truyền thêm năm, `catalog_write_v1` kiểm |
| `/api/dm/upsert`, `/api/dm/update`, `/api/dm/taikhoan/update-balance` | `CateService.write` gọi `opening_shared_check_v1` trước khi ghi. Các procedure `public.sp_*` này không có trong Git nên không sửa chúng. |
| `/api/cate/create`, `edit`, `update`, `remove` | `metadata_write_v1` cấm hẳn hai bảng tài khoản và bảng tài sản ở mọi năm. Ba bảng này đã có màn riêng. |

Mã lỗi chung `opening_first_year_only`, HTTP 409: "Số dư tài khoản chỉ sửa được ở năm đầu ghi sổ {năm}." Phiên không có năm thì dùng năm mặc định.

## 5. Giao diện

| File | Sửa |
|---|---|
| `src/utils/work-unit.js` | Hàm `defaultYear(unit)`: dùng `default_year`, không có thì lấy năm đầu danh sách như cũ. |
| `src/permission.js:29`, `EnterBook.vue:43`, `Units.vue:124,145`, `login/index.vue:234` | Dùng năm mặc định của máy chủ. |
| Component mới `UnitYears.vue` trong màn Đơn vị kế toán | Khối Năm làm việc, nút thêm, kết quả, nhật ký, hướng dẫn tồn kho theo SPEC 8.1. |
| Tổng quan, Đơn vị kế toán, Sổ thu chi | Lời nhắc theo `remind_year`. |
| `OpeningBalances.vue` | Ba tab chỉ xem khi khác năm đầu, sửa câu "Năm bắt đầu ghi sổ". |
| `AccountForm.vue`, `dm-taikhoan/index.vue`, `TaiKhoanChiTietForm.vue` | Hai ô số dư chỉ xem khi khác năm đầu. |
| `AssetForm.vue`, `dm-khohang/NhomHangList.vue` | Ba ô nguyên giá, hao mòn, số lượng đầu kỳ của tài sản đã có chỉ xem khi khác năm đầu. |
| `CashBook.vue` | Lấy `remind_year` từ `/portal/access/units`. |

Không hộp thoại. Không hiện nút khi máy chủ chưa trả `next_year`, nên FE lên trước BE vẫn an toàn.

## 6. Kiểm thử

- **BE**: FY01 đến FY30 trừ phần giao diện, thêm S1 đến S3. Bắt buộc có: 10 yêu cầu cùng lúc, lỗi giữa chừng không để lại dữ liệu, đơn vị ngoài luồng duyệt vẫn ở ngoài, sáu đường ghi số dư, mốc 31/12 và 01/01. Kèm `mvn test` và `ArchitectureCheck`.
- **FE**: đơn vị kiểm thử cho năm mặc định và khối Năm làm việc, lint, build.
- **QA**: chạy lại toàn bộ FY trên DB test, thêm một ca từ đầu đến cuối: thêm năm, chuyển năm, lập phiếu, duyệt, ghi sổ, xem báo cáo.
- Chạy migration hai lần liên tiếp phải cho kết quả như nhau. Chạy cả `ORDER` từ đầu trên cụm PostgreSQL tạm, và chạy BE cũ `d916025` trên DB mới.
- Kiểm mã HTTP qua API thật, vì V0403 và V0409 trước đây có chỗ ra 500.

Bổ sung tiêu chí:

| Mã | Tình huống | Kết quả |
|---|---|---|
| FY33 | Ngày nhập số dư 31/12/2022, danh sách năm từ 2023 | Năm đầu là 2023, số dư sửa được ở 2023, chỉ xem ở 2024. |
| FY34 | Ở năm 2026, đổi số dư TK 111 qua nhập Excel danh mục và ba API `/api/dm` | Cả bốn bị từ chối, số dư không đổi. Ghi hai bảng tài khoản qua `/api/cate` bị từ chối ở mọi năm. Sửa tên tài khoản và thêm tài khoản số dư 0 vẫn được. |
| FY35 | Đơn vị có khóa số dư đời cũ, năm 2023 đến 2025, thêm 2026 | Ba năm cũ vẫn khóa, khai được tồn đầu 2026. Mở lại ở 2026 không mở năm 2023. |
| FY37 | Năm đầu 2023 có TK 111 dư Nợ 100.000.000. Ở 2026 thêm TK con 1111 số dư 0 rồi chốt tồn đầu 2026 | Chốt được, TK 111 năm đầu vẫn 100.000.000. |
| FY38 | Ở 2026 sửa hao mòn của tài sản có từ 2023, qua màn danh mục, Excel và API | Bị từ chối 409. Sửa tên và thêm tài sản mới vẫn được. |
| FY39 | Đơn vị chưa có năm nào nhưng có khóa số dư đời cũ, thêm năm đầu tiên | Khóa cũ còn nguyên. |
| FY40 | Gửi `table_code` viết hoa hoặc có dấu cách, hoặc bỏ trống ở `update-balance` | Vẫn bị kiểm như thường. |
| FY41 | Đơn vị có khóa số dư đời cũ và vật tư cũ không ghi năm, thêm 2026 | Thêm được, không lỗi 500, khóa `0` không xuất hiện lại. |
| FY42 | Đơn vị chưa có năm nào, vào Tổng quan rồi thêm năm | Không API nào trả 400 vì năm. Thêm được năm đầu tiên. |
| FY36 | Đã chốt số dư, thêm tài sản mới mua năm 2026 ở danh mục | Ghi nhận kết quả, không chặn phát hành đợt này nếu giống trước. |

## 7. Phát hành

1. Đếm chỉ đọc trên Aiven theo SPEC mục 9, thêm: khóa chính của `tbldmnamtaichinh`, số đơn vị có khóa `year = 0`, số đơn vị có ngày nhập số dư ngoài danh sách năm, `k_metadata` có khai `tbldmtaikhoan`, `tbldmtaikhoan_chitiet`, `tbldmtaisan` không. **Human đã cho phép ngày 22/12/2026 (+07), chỉ đọc.**
2. BE một PR, FE một PR vào `feature/trustbook-commerce`. QA kiểm trên hai head đó.
3. **Dừng chờ Human** xem kết quả QA.
4. Sao lưu Aiven, chạy migration, kiểm quyền role ứng dụng. **Cần Human cho phép.**
5. Merge FE rồi cập nhật `PORTAL_REV`, merge BE vào `main`, theo dõi Render. **Dừng trước mỗi lần merge vào `main`.**

Quay lui: triển khai lại bản BE và FE cũ. Bản cũ chạy được trên DB mới, vì cột mới chỉ thêm và `catalog_write_v1` bỏ qua phép kiểm khi không có khóa `year`. Năm đã thêm và khóa đã tách giữ nguyên.

## 8. Phân việc

| Task | Vai trò | Phụ thuộc |
|---|---|---|
| `TASK-FISCAL-YEAR-BE` | DEV-BE, một worker | Gate 1 |
| `TASK-FISCAL-YEAR-FE` | DEV-FE, một worker, chạy song song theo hợp đồng ở mục 3 và 4 | Gate 1 |
| `TASK-FISCAL-YEAR-QA` | QA, tối đa hai vòng | BE và FE xong |
| `TASK-FISCAL-YEAR-SEC` | SEC kiểm quyền thêm năm và phạm vi MST | BE xong, Human quyết có chạy hay không |
