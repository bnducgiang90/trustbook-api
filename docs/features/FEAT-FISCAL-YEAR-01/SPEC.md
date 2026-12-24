# SPEC · Thêm năm làm việc cho đơn vị (`FEAT-FISCAL-YEAR-01`)

| Thuộc tính | Giá trị |
|---|---|
| Feature / Task | `FEAT-FISCAL-YEAR-01` · `TASK-FISCAL-YEAR-SPEC` |
| Trạng thái đặc tả | **APPROVED tại Human Gate 1, 22/12/2026 (+07)**, theo cả bảy đề xuất ở mục 10. Đã sửa theo review vòng 1 và vòng 2. Bốn sửa của vòng 2 chưa được review lại. |
| Kế hoạch / triển khai / nghiệm thu | [PLAN](PLAN.md) APPROVED tại Human Gate 1, 22/12/2026 (+07) · chưa triển khai · chưa nghiệm thu |
| Sửa đổi 23/12/2026 | Mục 5.1, Q7, FY20, FY36, FY38 sửa theo mục 2 của [bản duyệt Đợt B](../FEAT-BA-1712/PLAN-DOT-B.md). Người duyệt: Human, 23/12/2026 (+07). |
| Cập nhật / phụ trách | 23/12/2026 (+07) · DEV-BE (qn-43), phần sửa đổi 23/12. 22/12/2026 (+07) · PO/BA (qn-41), sau hai vòng review thiết kế (qn-42, 10 và 4 phát hiện) |
| Nguồn yêu cầu | Human, 22/12/2026: cần chức năng thêm năm làm việc cho các công ty vì hiện phải cấu hình trực tiếp trong database. Ảnh UAT ngày 22/12/2026: một đơn vị đang dùng chỉ chọn được 2025, 2024, 2023. |
| Mã nền đã khảo sát | BE `d9160255d89d8a25b4301de1866b178a91f2fbdf` · FE `71eb6677b4316413188640273a2f9d99bd99ba3e` (`origin/main`) |
| Bằng chứng | Đọc mã tại hai mốc trên. DDL bảng năm do SA đọc trên DB test cô lập. Chưa chạy ứng dụng, chưa kiểm trên Aiven. |
| Bước tiếp theo | Triển khai BE và FE sau đợt sửa lỗi A của `FEAT-BA-1712`. Không merge khi Human chưa xem kết quả QA. |

Đường dẫn `db/` là `klktaccouting-v2/src/main/resources/db/`, `java/` là `klktaccouting-v2/src/main/java/org/klkt/klktaccouting/`, `fe/` là `klkt-accouting-web-v2/src/`. Số dòng theo mã nền.

## 1. Tóm tắt

Quản trị đơn vị bấm một nút **Thêm năm 2026** ở màn **Đơn vị kế toán** là làm việc được với năm đó. Không nhập số năm, không cần can thiệp database.

Đợt này gồm sáu việc:

1. Thêm năm kế tiếp cho đơn vị đang chọn.
2. Mở sẵn các tháng ghi sổ của năm mới, với đơn vị đã dùng luồng duyệt.
3. Đổi cách chọn năm mặc định, để thêm sớm năm 2027 không kéo mọi người sang 2027.
4. Nhắc khi đơn vị thiếu năm.
5. Chặn sửa số dư ban đầu của tài khoản và của tài sản đã có ở các năm sau năm đầu.
6. Ghi nhật ký thêm năm.

Hai điều cần biết trước khi duyệt:

- **Số dư tài khoản tự sang năm mới, tồn kho thì không.** Bảng cân đối cộng dồn từ số dư ban đầu. Tồn kho lưu riêng từng năm nên năm mới phải khai tồn đầu.
- **Chỉ thêm năm là chưa đủ.** Đơn vị dùng luồng duyệt còn phải mở từng tháng thì mới gửi được phiếu. Vì vậy có việc số 2.

## 2. Hiện trạng

### 2.1 Bảng năm và ý nghĩa các cột

`public.tbldmnamtaichinh` có các cột mã đang dùng: `mst`, `namtc` (số năm), `ten_namtc` (tên hiển thị, ví dụ "Năm 2026"), `trang_thai`. Không nơi nào trong mã đọc ngày bắt đầu hoặc ngày kết thúc năm.

DDL gốc của bảng không có trong Git (`src/test/resources/db-test/README.md` cũng ghi thiếu baseline). SA đã đọc trên DB test cô lập: bảng có khóa chính `(namtc, mst)`, 0 dòng trùng. **Aiven chưa kiểm**, xem mục 9.

`trang_thai = 1` là đang dùng, nhưng chỉ hai thủ tục kiểm tra (`db/commerce-book-v1.sql:75` và `:146`). Danh sách năm, đăng nhập, đổi năm và mở kỳ đều bỏ qua cột này. Đặt năm về 0 hiện không ẩn được năm.

### 2.2 Nơi ghi

| Nơi ghi | Khi nào |
|---|---|
| `db/portal-units-v1.sql:26` | Tạo đơn vị ở portal, một năm do người tạo nhập |
| `db/commerce-enrollment-v1.sql:168` (gọi từ `java/service/commerce/EnrollmentService.java:179-182`) | Mở sổ theo gói, lấy năm của ngày mở sổ |

Không có nơi nào thêm năm thứ hai, sửa hoặc xóa năm. Role ứng dụng đã có quyền `INSERT, UPDATE` trên bảng (`db/grants.sql:47`), không có `DELETE`.

### 2.3 Nơi đọc

| Nơi đọc | Tác dụng | Khi thiếu năm |
|---|---|---|
| `db/portal-access-v1.sql:15`, gọi từ `java/security/PortalUnitInterceptor.java:49-58` | Kiểm `X-Portal-Year` ở mọi API `/api/portal/**` và `/api/dm/**` | Lỗi 400, không có câu giải thích |
| `db/portal-actions-v1.sql:11` | Danh sách năm ở thanh trên và màn Đơn vị kế toán | Không có năm để chọn |
| `db/portal-auth-v1.sql:17`, `java/service/auth/AuthService.java:64-67` | Năm mặc định khi đăng nhập là năm lớn nhất | Không có năm nào thì lấy năm hiện tại |
| `AuthService.java:83-85` (`sp_cate_search`) | Danh sách năm ở trang đăng nhập cũ | Không có năm để chọn |
| `db/portal-ba1712-c3-v1.sql:1545-1548` (thay `db/portal-review-v1.sql:71-74`) | Mở hoặc khóa kỳ ghi sổ | "Chưa mở sổ hoặc năm tài chính." |
| `db/commerce-book-v1.sql:73-75` | Phân công và kỳ ở trang Gói dịch vụ | Từ chối truy cập (403) |
| `db/commerce-book-v1.sql:146`, `java/service/commerce/BookService.java:104-105` | Ghi thu chi và công nợ của hộ kinh doanh | "Năm tài chính chưa mở." |
| `db/commerce-order-v1.sql:99` | Gắn sổ có sẵn vào gói, theo năm của ngày mở sổ | "Chọn đơn vị đang quản trị và năm tài chính đã mở." |
| `db/portal-read-v1.sql:405` | Công việc theo đơn vị trong tháng | Đơn vị biến mất khỏi danh sách tháng đó |
| `db/portal-ba1712-c2-v1.sql:684` và `:884` | Số dư đầu kỳ, lấy năm nhỏ nhất khi phiên không có năm | Lấy năm hiện tại |

### 2.4 Đơn vị nào bị chặn khi sang năm mới

Ví dụ với ngày 01/01/2027 mà đơn vị chưa có năm 2027:

| Nhóm | Điều xảy ra |
|---|---|
| Doanh nghiệp, đại lý | Không chọn được 2027. Phiếu ngày 2027 bị chặn vì "Ngày chứng từ thuộc năm khác năm làm việc." (`db/portal-ba1712-b4r3-v1.sql:994-996`). |
| Đơn vị dùng luồng duyệt | Thêm vào đó không mở được tháng 1/2027. Mua hàng nhập kho cũng cần kỳ này (`db/portal-ba1712-b4r3-v1.sql:1573-1574`). |
| Hộ kinh doanh gói Mini | Không ghi được phiếu thu, phiếu chi và công nợ có ngày năm 2027. |

Mọi đơn vị không có đúng năm đang cần đều bị chặn. Đơn vị trong ảnh UAT đang bị chặn với toàn bộ năm 2026. **Danh sách đơn vị cụ thể trên Aiven chưa đếm**, xem mục 9.

## 3. Phạm vi

### 3.1 Làm trong đợt này

Sáu việc ở mục 1, cho mọi loại đơn vị và mọi gói.

### 3.2 Tách sau

| Việc | Vì sao tách | Tạm thời làm thế nào |
|---|---|---|
| Tự lấy tồn cuối năm trước làm tồn đầu năm mới | Cần chốt giá vốn, so khớp với sổ cái và kiểm thử riêng. Đề xuất mã `FEAT-STOCK-YEAR-CARRY-01`. | Nhập ở màn Số dư đầu kỳ, xem mục 5.2 |
| Thêm năm trước năm đầu | Phải dời cả ngày nhập số dư, số dư tài khoản và ngày mở sổ | Báo rõ và hướng dẫn liên hệ TrustBook |
| Ngừng dùng, đổi tên, xóa năm | Chỉ thêm được đúng năm kế tiếp nên không gõ nhầm được. Thêm thừa một năm không gây hại nhờ quy tắc năm mặc định ở mục 4.4 | Khóa sổ 12 tháng để ngừng ghi |
| Năm tài chính lệch năm dương lịch | Xem mục 7 | Chưa hỗ trợ |
| Thêm năm cho nhiều đơn vị một lần, nhân viên TrustBook thêm hộ | Đợt này làm từng đơn vị là đủ dùng | Đại lý chọn từng khách rồi thêm |

## 4. Quy tắc nghiệp vụ

### 4.1 Ai được thêm

- Người có quyền **Quản trị đơn vị** của đúng MST đang làm việc. Máy chủ kiểm lại trong bảng quyền ngay lúc ghi, không tin nút ẩn hiện trên màn.
- MST và người thực hiện lấy từ phiên và phạm vi đã kiểm tra. MST nằm trong nội dung gửi lên bị bỏ qua.
- Kế toán chỉ xem. Đơn vị chưa có quản trị thì theo quy trình cấp quyền hiện có.
- Đơn vị hết hạn, chỉ đọc hoặc đã lưu trữ thì không thêm được, theo bộ kiểm tra gói hiện có (`java/security/SubscriptionAccess.java`). Gia hạn xong thì thêm được.

### 4.2 Năm nào được thêm

Máy chủ tính ra **năm kế tiếp** và chỉ nhận đúng năm đó:

1. Nếu dãy năm bị thiếu ở giữa, năm kế tiếp là năm thiếu nhỏ nhất. Ví dụ có 2023 và 2025 thì là 2024.
2. Nếu dãy liền nhau, năm kế tiếp là năm lớn nhất cộng 1.
3. Nếu chưa có năm nào, lấy năm của ngày mở sổ. Không có ngày mở sổ thì lấy năm hiện tại.
4. Không vượt quá năm hiện tại cộng 1, tính theo giờ Việt Nam. Vượt thì không hiện nút.
5. Năm ngừng dùng (`trang_thai` khác 1) vẫn tính là đã có, giống danh sách năm hiện nay. Ví dụ có 2023, 2024 (ngừng dùng), 2025 thì năm kế tiếp là 2026. Nếu bỏ qua năm ngừng dùng thì nút luôn là 2024, bấm luôn lỗi và không bao giờ thêm được 2026.
6. Bỏ qua số năm bất thường trong dữ liệu cũ. Số nhỏ hơn 1900 bị bỏ qua ở cả bốn phép tính: năm kế tiếp, năm mặc định, năm cần nhắc và năm đầu ghi sổ. Riêng năm kế tiếp còn bỏ qua số lớn hơn năm hiện tại cộng 1.

Đơn vị thiếu nhiều năm thì bấm nhiều lần, ví dụ 2024 rồi 2025 rồi 2026. Cách này giữ dãy năm liền nhau, cần cho quy tắc chuyển tồn từ năm N sang N+1.

Thêm năm không phụ thuộc năm trước đã khóa sổ hay chưa. Tháng và số dư đã khóa của các năm khác vẫn khóa, kể cả khóa số dư đời cũ ở mục 5.3. Hệ thống không tự tạo năm mới vào ngày 01/01.

### 4.3 Thêm năm thì ghi những gì

Trong một giao dịch, lỗi ở bước nào cũng không để lại dữ liệu:

1. Một dòng năm: tên "Năm 2026", trạng thái đang dùng.
2. Các tháng ghi sổ, **chỉ với đơn vị đã có trong luồng duyệt** (đã có `purchase.unit`) và không phải hộ kinh doanh. Đơn vị cũ chưa khai loại hình được coi là không phải hộ:
   - Năm mới là năm hiện tại: mở từ tháng 1 đến tháng hiện tại.
   - Năm mới là năm đã qua: mở đủ 12 tháng.
   - Năm mới là năm sau: chỉ mở tháng 1.
   - Bỏ qua tháng trước tháng mở sổ, tháng đã có dòng kỳ và tháng đang khóa sổ. Không đổi trạng thái tháng nào đã có.
3. Nếu đơn vị còn khóa số dư đời cũ: tách thành khóa riêng theo năm, xem mục 5.3.
4. Một dòng nhật ký.

Các tháng còn lại quản trị mở ở mục **Kỳ ghi sổ** như hiện nay.

**Không được** đưa đơn vị vào luồng duyệt. Lệnh mở kỳ hiện có tự thêm đơn vị vào luồng duyệt (`db/portal-ba1712-c3-v1.sql:1535`), khi đó mọi phiếu phải qua người được phân công. Việc thêm năm không được gọi lại lệnh này cho đơn vị chưa dùng luồng duyệt.

**Không được** tạo dòng tồn đầu bằng 0, sửa số dư tài khoản hay tạo bộ đếm số chứng từ. Lý do ở mục 5.

### 4.4 Năm mặc định

Hiện nay cả máy chủ và giao diện lấy năm lớn nhất: `db/portal-auth-v1.sql:17`, `fe/permission.js:29`, `fe/views/portal/EnterBook.vue:43`, `fe/views/portal/Units.vue:124` và `:145`, `fe/views/login/index.vue:234-235`. Nếu tháng 12/2026 đơn vị thêm sẵn 2027 thì lần đăng nhập sau ai cũng vào 2027.

Quy tắc mới, dùng chung cho mọi nơi trên: lấy năm hiện tại theo giờ Việt Nam nếu đơn vị có năm đó. Không có thì lấy năm gần nhất trước đó. Vẫn không có thì lấy năm nhỏ nhất. Đơn vị chưa có năm nào thì năm mặc định là **rỗng** (`null`), giao diện không gửi năm lên máy chủ. Nếu trả năm hiện tại, giao diện gửi một năm chưa có và mọi API báo lỗi 400 (`java/security/PortalUnitInterceptor.java:52-58`). Riêng lúc đăng nhập, phiên của đơn vị này vẫn ghi năm hiện tại theo giờ Việt Nam như đang làm (`AuthService.java:66`). Năm ngừng dùng vẫn được tính, số năm nhỏ hơn 1900 bị bỏ qua, như mục 4.2.

Với đơn vị chỉ có các năm đến năm hiện tại, kết quả giống hệt hôm nay. Máy chủ tính và trả kèm danh sách đơn vị để các màn không tự tính khác nhau. Màn Số dư đầu kỳ cũng dùng quy tắc này khi phiên không có năm, thay cho ngày của máy chủ như hiện nay (`java/service/portal/OpeningService.java:29`). Người dùng tự đổi năm thì năm đã chọn giữ trong phiên như hiện nay.

## 5. Số dư và tồn đầu năm mới

### 5.1 Số dư tài khoản, công nợ chi tiết, tài sản

- Mỗi đơn vị chỉ có **một** bộ số dư ban đầu, không theo năm (`tbldmtaikhoan.du_no_dau_ky`, `du_co_dau_ky`). Đầu kỳ trên bảng cân đối bằng số dư ban đầu cộng phát sinh từ ngày nhập số dư đến trước ngày bắt đầu (`db/portal-read-v1.sql:269-293`). Thêm năm 2026 là có ngay đầu kỳ 2026, **không cần kết chuyển và không nhập lại**.
- Phát sinh ghi thêm vào năm cũ tự đi vào đầu kỳ năm mới.
- Đơn vị không có ngày nhập số dư, hoặc có nhiều ngày khác nhau, thì đầu kỳ để trống. Lỗi này có từ trước, không do thêm năm. Trong Git không có nơi nào ghi `ngay_nhap_so_du`.
- Tài khoản doanh thu, chi phí còn dư sang năm mới nếu kế toán chưa lập phiếu kết chuyển cuối năm. Đợt này không tự lập phiếu đó.
- Màn phát sinh công nợ đối tác vẫn chỉ tính trong khoảng ngày, không có số đầu kỳ, theo `FEAT-PARTNER-MERGE-01` mục 1.2.

**Rủi ro phải chặn.** Màn Số dư đầu kỳ ghi "Năm bắt đầu ghi sổ {năm đang chọn}" (`fe/views/portal/OpeningBalances.vue:5`) và cho sửa bộ số dư chung ở bất kỳ năm nào nếu chưa chốt. Kế toán đang ở 2026 dễ nhập số dư đầu 2026 đè lên số dư ban đầu. Khi đó phát sinh các năm trước bị cộng hai lần và mọi báo cáo sai.

Quy tắc mới:

- **Năm đầu ghi sổ** là năm của ngày nhập số dư, khi đơn vị có đúng một ngày **và năm đó có trong danh sách năm**. Không thì là năm nhỏ nhất trong danh sách, không tính số nhỏ hơn 1900. Ví dụ ngày nhập số dư 31/12/2022 mà danh sách bắt đầu từ 2023 thì năm đầu là 2023. Nếu lấy 2022 thì không năm nào sửa được số dư.
- Ở năm khác năm đầu: ba tab Tài khoản, Công nợ chi tiết, Tài sản của màn Số dư đầu kỳ chỉ xem. Máy chủ từ chối lưu và nhập Excel vào ba tab này.
- Ở năm khác năm đầu, máy chủ không cho **thay đổi** số dư Nợ, Có ban đầu của tài khoản và chi tiết tài khoản, dù ghi bằng đường nào. Bảng dưới liệt kê các đường ghi.
- Gửi lại đúng số cũ vẫn được, vì form sửa tài khoản luôn gửi kèm hai số này. Sửa tên vẫn được. Thêm tài khoản hoặc chi tiết mới vẫn được, nhưng số dư phải bằng 0.
- Với **tài sản đã có**, ở năm khác năm đầu không cho đổi nguyên giá, hao mòn lũy kế và số lượng đầu kỳ (`nguyengia`, `haomon_luyke`, `soluong_dauky`). Khấu hao và ghi giảm cộng dồn phát sinh các năm lên trên ba số này (`db/portal-voucher-numbering-v1.sql:411-424`). Ví dụ năm 2026 sửa hao mòn thành tổng đến cuối 2025 thì khấu hao 2023 đến 2025 bị cộng hai lần.
- Sửa tên và phần mô tả của tài sản vẫn được.
- **Tài sản mua mới** (sửa đổi 23/12/2026). Nguyên giá, hao mòn lũy kế, số lượng đầu kỳ và giá trị còn lại trên thẻ chỉ dành cho tài sản có trước khi bắt đầu ghi sổ, nhập ở năm đầu, lúc chưa chốt số dư. Chứng từ Tăng tài sản cộng thêm lên trên các số này, nên nhập cả trên thẻ lẫn trên chứng từ là tính hai lần.
  - Tài sản mua mới: thẻ để trống các số này, giá trị vào sổ bằng chứng từ Tăng tài sản. Thêm thẻ như vậy được ở mọi năm, kể cả đã chốt số dư.
  - Đã chốt số dư năm đầu, hoặc đang ở năm sau năm đầu: thêm thẻ **mới** có số khác 0 bị từ chối 409 kèm câu hướng dẫn. Trống và 0 coi như nhau. Phép chặn trên thẻ tài sản chỉ xét việc chốt của năm đầu, nên mở lại năm đầu là nhập được tài sản bỏ sót.
  - Năm đầu, chưa chốt: vẫn cho nhập. Chỉ cảnh báo khi ngày lập thẻ sau ngày bắt đầu ghi sổ.
  - Thẻ cũ còn trống số lượng vẫn điền được.
  - Đã ghi mua tài sản bằng loại chứng từ khác thì thay chứng từ đó bằng Tăng tài sản; kỳ đã khóa thì mở kỳ.
  - Giới hạn đã biết, chưa hỗ trợ: tài sản nhận về đã có hao mòn (điều chuyển, sáp nhập).
- Thêm tài sản trùng khóa với một tài sản đã ngừng dùng bị từ chối 409: "Mã này thuộc tài sản đã ngừng dùng. Chọn mã khác hoặc mở lại tài sản cũ." Dòng cũ không đổi.
- Danh sách tài sản có thứ tự sắp xếp ổn định giữa các trang.
- Quy tắc trên nằm ở tầng dữ liệu và áp cho mọi đường ghi tài sản: form, nhập Excel, `/api/dm/update`, màn Số dư đầu kỳ.
- Màn Tài sản & chi phí trả trước đổi tên cột thành "Nguyên giá đầu kỳ", "Hao mòn đầu kỳ". Cộng thêm phát sinh vào các cột này là việc riêng.
- Máy chủ nhận đúng bảng và đúng dòng dù mã bảng viết hoa, có dấu cách, bỏ trống ở `update-balance`, hoặc gửi `id` thay cho số hiệu.
- Đơn vị chưa có năm nào thì chưa lưu được số dư đầu kỳ. Báo "Thêm năm làm việc trước khi nhập số dư."
- Tab Tồn kho vẫn nhập theo từng năm.
- Ở năm khác năm đầu, **chốt số dư chỉ chốt tồn kho của năm đó**:
  - Không cộng lại số dư tài khoản cha từ tài khoản con. Hiện nay lệnh chốt luôn làm việc này (`java/service/portal/OpeningService.java:207`, `db/portal-opening-v1.sql:103-126`). Ví dụ năm 2026 thêm TK 1111 số dư 0 dưới TK 111 đang dư 100.000.000, rồi chốt tồn đầu 2026, thì TK 111 của năm đầu bị ghi về 0.
  - Không đối chiếu tổng Nợ Có, công nợ chi tiết, nguyên giá, hao mòn và tồn kho với số dư ban đầu, vì các số thuộc hai năm khác nhau (`OpeningService.java:58-74`). Bỏ ở cả lúc xem màn lẫn lúc chốt, vì nút Chốt bị khóa khi danh sách lỗi đối chiếu còn dòng (`fe/views/portal/OpeningBalances.vue:17`). Nếu giữ, đơn vị gần như không bao giờ chốt được tồn đầu năm sau.
  - Ở năm đầu, việc cộng lại và các phép đối chiếu giữ như hiện nay.

Có **năm đường kiểm năm và một đường cấm hẳn**:

| # | Đường ghi | Quy tắc |
|---|---|---|
| 1 | Màn Số dư đầu kỳ, sửa và nhập Excel (`db/portal-ba1712-c2-v1.sql`, `opening_save_v1`) | Kiểm năm |
| 2 | Nhập Excel danh mục tài khoản, chi tiết và tài sản (`db/portal-catalog-v1.sql:152-168`, `:201-208`) | Kiểm năm |
| 3 | `POST /api/dm/upsert` (`java/service/catalog/CateService.java:209-248`) | Kiểm năm |
| 4 | `POST /api/dm/update` | Kiểm năm |
| 5 | `POST /api/dm/taikhoan/update-balance` | Kiểm năm, luôn coi là bảng tài khoản |
| 6 | `/api/cate/*` với `tbldmtaikhoan`, `tbldmtaikhoan_chitiet`, `tbldmtaisan` (`db/portal-metadata-v1.sql:53`) | Cấm thêm, sửa, xóa ở **mọi năm**, kể cả năm đầu. Trả `TB403` (HTTP 403), như ba bảng đối tác. |

Đường số 6 ghi được mọi bảng đang bật trong `k_metadata` và không kiểm quyền quản trị. Ba bảng này đã có màn riêng nên không cần đường này. Các bảng khác của màn Danh mục khác giữ nguyên.

Sao chép danh mục từ đơn vị khác và thêm tài khoản còn thiếu theo mẫu chỉ thêm dòng có số dư 0 (`db/portal-catalog-v1.sql:237-251` và `:319-323`), nên không cần chặn.

### 5.2 Tồn kho

Tồn đầu lưu theo MST, năm, kho, vật tư, tài khoản (`portal_v2.item_opening`). Năm mới chưa có dòng nào thì:

- Báo cáo Nhập xuất tồn để trống tồn đầu.
- Phiếu xuất tính tồn đầu là 0 và báo thiếu hàng. Đơn vị đặt "chặn khi xuất quá tồn" thì **không ghi sổ được** (`db/portal-voucher-numbering-v1.sql:208-213`).
- Tính giá vốn năm mới dừng ở lỗi "Chưa xác nhận tồn đầu kỳ" (`db/portal-ba1712-c3-v1.sql:424-433`).

Quy tắc chuyển tồn vừa phát hành (`portal_v2.next_year_carry`, `db/portal-ba1712-c3-v1.sql:824-962`) áp dụng khi tính lại giá vốn năm N:

| Tồn đầu năm N+1 | Kết quả |
|---|---|
| Chưa có dòng nào | Không chặn, không tự tạo |
| Bằng số tồn cuối đang có của năm N | Tự cập nhật theo số mới, cần tính đến 31/12 |
| Khác số tồn cuối | Chặn áp dụng giá vốn năm N, mã `next_year_opening_conflict` |
| Năm N+1 đã có tháng khóa hoặc đã chốt số dư | Chặn, mã `next_year_locked` |

Vì vậy thêm năm **không tạo dòng tồn đầu bằng 0**. Số 0 sẽ bị coi là số nhập tay khác tồn cuối và chặn giá vốn năm trước.

Cách làm trong đợt này, hiển thị sau khi thêm năm cho đơn vị có kho:

1. Tính giá vốn năm trước đến 31/12 và áp dụng.
2. Vào Số dư đầu kỳ của năm mới, tab Tồn kho, nhập hoặc tải Excel theo tồn cuối năm trước.
3. Chưa khóa tháng nào và chưa chốt số dư của năm mới khi năm trước còn tính lại giá vốn.

Đơn vị cần lập phiếu ngay thì vẫn lập được trước khi khai tồn, trừ khi đang bật chặn xuất quá tồn. Giá vốn chính thức của năm mới chờ khai tồn đầu.

Vật tư cũ chưa chuyển sang danh mục mới gắn theo năm (`tbldmvattu_hanghoa.nam`). Danh sách vật tư ở màn mua hàng chỉ lấy đúng năm (`db/portal-ba1712-c2-v1.sql:117-140`) và ghi sổ phiếu mua cũng kiểm đúng năm (`:1015-1016`). Đơn vị còn vật tư loại này sẽ không mua được chúng ở năm mới. Cần đếm trước phát hành, xem mục 9.

### 5.3 Khóa số dư đời cũ

Trước đợt 22/12/2026, chốt số dư không theo năm. Các khóa đó nay mang `year = 0` và có hiệu lực với **mọi năm** (`db/portal-ba1712-c2-v1.sql:594`, `:815`). Nếu để nguyên khi thêm năm:

- Không khai được tồn đầu năm mới, và giá vốn năm trước bị chặn với mã `next_year_locked`.
- Bấm Mở lại ở năm mới thì xóa luôn khóa `0`, tức là mở cả số dư các năm cũ (`:894`).

Quy tắc khi thêm năm:

- Tách khóa `0` thành khóa riêng cho từng năm đang có dữ liệu: năm trong danh sách năm (kể cả năm ngừng dùng), năm có tồn đầu ở `item_opening`, và năm có vật tư cũ ở `tbldmvattu_hanghoa.nam`. Ở cả ba nguồn **chỉ lấy năm từ 1900**, bỏ qua dòng không ghi năm. Nếu không lọc, vật tư cũ không ghi năm làm lệnh thêm năm lỗi, còn dòng năm 0 làm khóa `0` bị ghi lại. Nếu chỉ tách theo danh sách năm thì tồn đầu của năm nằm ngoài danh sách bị mở nhầm.
- Năm vừa thêm để mở. Giữ người khóa và thời điểm khóa. Năm đã có khóa riêng thì giữ khóa đó.
- Không có năm nào để tách thì **giữ nguyên khóa `0`**. Khi đó năm đầu tiên vừa thêm vẫn đang chốt, quản trị bấm Mở lại để nhập.
- Người khác mở lại số dư cùng lúc thì không bị khóa lại ngoài ý muốn.
- Việc tách nằm trong cùng giao dịch thêm năm. Migration không tự tách.

Số dư tài khoản dùng chung vẫn khóa khi còn bất kỳ năm nào đang chốt (`db/portal-ba1712-c2-v1.sql:206`). Muốn sửa số dư năm đầu thì phải mở lại tất cả các năm đã chốt.

## 6. Ảnh hưởng tới phần khác

| Phần | Kết luận |
|---|---|
| Số chứng từ | Không đổi. Bộ đếm theo MST, năm của ngày chứng từ, loại phiếu. Năm chưa có phiếu bắt đầu từ 1, ví dụ `PT26-1`. Đã có phiếu 2026 trong dữ liệu cũ thì nối tiếp số lớn nhất (`db/portal-voucher-numbering-v1.sql:64-107`). |
| STT ghi sổ | Không đổi. Theo MST và năm, dùng chung các loại phiếu (`:131-149`). |
| Khóa sổ theo kỳ | Không đổi. Màn này cho khóa cả tháng của năm chưa thêm (`db/portal-ba1712-c3-v1.sql:1490` trở đi không kiểm bảng năm), nên khi thêm năm phải giữ khóa đã có. |
| Chốt số dư đầu kỳ | Ở năm sau năm đầu chỉ chốt tồn kho, xem mục 5.1. Đơn vị có khóa đời cũ thì khóa được tách theo năm khi thêm năm, xem mục 5.3. |
| Danh mục tài khoản, chi tiết tài khoản | Ở năm sau năm đầu, hai ô số dư ban đầu chỉ xem. Các ô khác vẫn sửa được. |
| Danh mục tài sản, gồm cả form tài sản trong màn Kho hàng (`fe/views/danhmucchung/dm-khohang/NhomHangList.vue:559-566`) | Ở năm sau năm đầu, ba ô số lượng đầu kỳ, nguyên giá, hao mòn của tài sản đã có chỉ xem. Các ô khác vẫn sửa được. |
| Báo cáo | Mặc định 01/01 đến 31/12 của năm đang chọn (`java/service/portal/PortalReadService.java:44-47`). Năm mới chưa có phiếu thì phát sinh bằng 0, đầu kỳ theo mục 5. |
| Gói dùng thử và trả phí | Thêm năm không tính vào hạn mức đơn vị, người dùng hay chứng từ, không tính mốc trải nghiệm, không thu tiền, không đổi hạn gói. Không gian mẫu không có nút này và không ghi vào MST thật. |
| Ngày mở sổ | Không đổi. Phiếu trước ngày mở sổ vẫn bị chặn (`db/portal-ba1712-b4r3-v1.sql:985`). |
| Đổi năm hoặc MST khi đang nhập dở | Dùng câu hỏi chưa lưu hiện có (`mayLeaveWork`, `fe/layout/components/Navbar.vue:93`). Thêm năm không tự đổi năm và không tải lại trang đang nhập dở. Người dùng chọn Chuyển sang năm mới thì mới hỏi. Bản nháp giữ nguyên năm của nó. |
| Tab khác đang mở | Năm nằm trong phiên của từng tab nên không bị đổi. Tab đó thấy năm mới sau khi tải lại trang. |

## 7. Năm tài chính lệch năm dương lịch

**Hiện chưa hỗ trợ.** Hệ thống chỉ lưu số năm và coi năm là 01/01 đến 31/12 ở mọi chỗ đã khảo sát: khoảng ngày mặc định của báo cáo, 12 tháng của kỳ ghi sổ (`db/portal-period-v1.sql:13`), bộ đếm số chứng từ (`extract(year ...)`), tồn đầu và giá vốn (`make_date(năm, 1, 1)`), kiểm ngày phiếu với năm làm việc.

Đợt này giữ nguyên và ghi rõ ở màn: "Năm làm việc tính từ 01/01 đến 31/12". Không thêm ô ngày bắt đầu, ngày kết thúc vì nhập vào cũng không có tác dụng. Nếu có khách cần, phải làm một đợt riêng.

## 8. Giao diện, API, nhật ký

### 8.1 Màn hình

Theo quy ước đã chốt: không dùng hộp thoại cho form nhập, câu ngắn, không gạch ngang dài.

**Đơn vị kế toán**, thêm khối **Năm làm việc** cho đơn vị đang chọn:

- Hiện các năm đang có, ví dụ `2025  2024  2023`, và dòng "Năm làm việc tính từ 01/01 đến 31/12."
- Quản trị thấy nút **Thêm năm 2026**. Bấm là thêm, không hỏi lại, vì thao tác không làm thay đổi số liệu.
- Sổ đã lưu trữ thì không tải nhật ký thêm năm và không hiện nút, vì máy chủ từ chối mọi yêu cầu vào sổ này.
- Khi đang gửi, nút khóa lại và ghi "Đang thêm...".
- Thêm xong, hiện ngay trong khối: thông báo, các tháng đã mở, nút **Chuyển sang năm 2026**, liên kết **Mở kỳ ghi sổ** nếu dùng luồng duyệt, liên kết **Khai tồn kho đầu năm** kèm ba bước ở mục 5.2 nếu đơn vị có kho.

**Ô Năm làm việc trên thanh trên**: giữ như hiện nay, chỉ để đổi năm, **không** có dòng "Thêm năm". Trên Windows, dùng phím mũi tên trong ô này sẽ chọn luôn từng dòng nên người dùng bị chuyển màn ngoài ý muốn. Lối vào là lời nhắc dưới đây và liên kết mã số thuế ngay bên cạnh ô năm.

**Nhắc thiếu năm** ở Tổng quan và đầu màn Đơn vị kế toán, khi thiếu năm hiện tại, hoặc từ 01/12 khi thiếu năm sau. Lời nhắc có liên kết tới khối Năm làm việc và nêu đúng năm trên nút. Dãy năm thiếu ở giữa thì nhắc năm thiếu trước, ví dụ có 2023 và 2025 thì nhắc 2024. Không nhắc khi không còn năm để thêm, khi năm cần nhắc nằm trước năm đầu, hoặc khi sổ hết hạn, chỉ đọc hay đã lưu trữ. Màn chỉ hiện theo `remind_year` của máy chủ, không tự lấy ngày trên máy người dùng. Sổ thu chi của hộ hiện cùng lời nhắc.

| Tình huống | Nội dung |
|---|---|
| Nhắc, người xem là quản trị | Đơn vị chưa có năm 2026. Thêm năm để nhập chứng từ năm 2026. |
| Nhắc, người xem là kế toán | Đơn vị chưa có năm 2026. Nhờ quản trị đơn vị thêm năm. |
| Thêm xong | Đã thêm năm 2026. |
| Năm đã có người thêm trước | Năm 2026 đã có. |
| Đã đủ năm | Đơn vị đã có đến năm 2027. Năm 2028 thêm được từ 01/01/2027. |
| Chưa có năm nào | Đơn vị chưa có năm làm việc. Thêm năm 2026 để bắt đầu. |
| Không phải quản trị | Chỉ quản trị đơn vị thêm được năm làm việc. |
| Danh sách trên màn đã cũ | Danh sách năm vừa thay đổi. Tải lại rồi thử lại. |
| Cần năm trước năm đầu | Chưa thêm được năm trước 2023. Liên hệ TrustBook để được hỗ trợ. |
| Năm đang ngừng dùng | Năm 2026 đang ngừng dùng. Liên hệ TrustBook để mở lại. |
| Lỗi khác | Chưa thêm được năm. Thử lại sau ít phút. |
| Số dư đầu kỳ, năm sau năm đầu | Số dư tài khoản năm 2026 được tính từ số dư ban đầu năm 2023 và phát sinh các năm trước. Chỉ cần khai tồn kho cho năm 2026. |
| Đổi số dư tài khoản, hoặc ba số đầu kỳ của tài sản đã có, ở năm sau năm đầu | Số dư tài khoản chỉ sửa được ở năm đầu ghi sổ 2023. |
| Lưu số dư đầu kỳ khi đơn vị chưa có năm nào | Thêm năm làm việc trước khi nhập số dư. |
| Hộ ghi phiếu vào năm chưa có | Sổ chưa có năm 2027. Thêm năm ở màn Đơn vị kế toán. |

### 8.2 API

- `POST /api/portal/access/years`, nội dung `{"year": 2026}`. Số năm là năm ghi trên nút, dùng để máy chủ đối chiếu, không phải để chọn tùy ý. Phải là số nguyên JSON, chuỗi `"2026"` bị từ chối.
- Trả về: `year`, `created`, `years` (giảm dần), `openedMonths`, `hasStock` (đơn vị có kho, để hiện hướng dẫn khai tồn). `openedMonths` rỗng khi `created` là `false`.
- `GET /api/portal/access/years` trả nhật ký thêm năm của đơn vị đang chọn, tối đa 50 dòng, xem mục 8.4. Sổ đã lưu trữ thì bị từ chối như các API khác.
- Riêng đường `/api/portal/access/years` không kiểm `X-Portal-Year`, để đơn vị chưa có năm hoặc trình duyệt đang giữ năm cũ vẫn thêm được năm. Vẫn kiểm `X-Portal-Unit`.
- `GET /api/portal/access/units` thêm ba trường, các trường cũ giữ nguyên:
  - `default_year`: năm mặc định theo mục 4.4, `null` khi đơn vị chưa có năm nào.
  - `next_year`: năm thêm được, `null` khi không còn năm để thêm.
  - `remind_year`: năm cần nhắc. Là năm hiện tại nếu đơn vị thiếu năm đó. Từ 01/12 là năm sau nếu thiếu. Là `null` khi `next_year` là `null`, khi năm cần nhắc nhỏ hơn năm nhỏ nhất, khi sổ không ở trạng thái `active`, và khi không thiếu năm. Tính theo giờ Việt Nam. Trường này quyết định có nhắc hay không, còn số năm trong câu nhắc lấy từ `next_year`.
- `/auth/years` thêm `data.default_year` cho trang đăng nhập cũ.
- Mã lỗi: `not_manager` 403, `validation_failed` 400, `year_not_next` 409, `year_inactive` 409. Lỗi gói dịch vụ giữ mã hiện có. Năm đường kiểm năm ở mục 5.1 dùng chung `opening_first_year_only` 409. Phiên không có năm thì **vẫn kiểm**, theo năm mặc định. Đơn vị chưa có năm nào thì từ chối theo mục 5.1. Khi nhập Excel danh mục, máy chủ mới luôn truyền khóa `year` xuống procedure, kể cả khi giá trị là `null`. Procedure chỉ bỏ qua phép kiểm khi hoàn toàn không có khóa này, tức là bản máy chủ cũ đang chạy sau khi quay lui. Đường cấm hẳn trả 403. Các mã 400, 403, 409 này phải ra đúng mã HTTP, không thành lỗi 500.
- Theo `AGENTS.md`: Controller, Service, Repository, procedure; `JsonNode` vào và ra; không SQL trong Java.

### 8.3 Đồng thời và gọi lặp

- Khóa theo MST trong giao dịch, kiểm lại quyền và danh sách năm sau khi có khóa.
- Gửi lại năm đã có trả thành công với `created: false`, không thêm dòng năm, tháng hay nhật ký. Bấm hai lần nút "Thêm năm 2026" không bao giờ tạo 2027.
- DB test đã có khóa chính `(namtc, mst)`, 0 dòng trùng, nên không thêm khóa mới. Aiven chưa kiểm. Nếu Aiven thiếu khóa thì dừng, đếm dòng trùng và hỏi Human, không tự xóa dòng trùng.

### 8.4 Nhật ký

Lưu MST, năm, người thêm, thời điểm, các tháng đã mở. Hiện ở khối Năm làm việc: "22/12/2026 16:30: Nguyễn Văn A thêm năm 2026". Người trong đơn vị xem được, không sửa hay xóa được. Năm có từ trước không có nhật ký và không bịa ra. `portal_v2.access_log` chỉ nhận các thao tác về quyền (`db/product-v2.sql:25-34`), nên dùng bảng riêng, xem PLAN mục 2.

## 9. Kiểm tra trước phát hành và rủi ro

Đếm **chỉ đọc** trên UAT trước khi viết migration. **Human đã cho phép ngày 22/12/2026 (+07), chỉ đọc.** Chạy theo quy trình SQL UAT đã thống nhất:

1. Dòng trùng `(mst, namtc)`, dòng có `trang_thai` khác 1 hoặc rỗng, dãy năm bị thiếu ở giữa.
2. Đơn vị chưa có năm 2026, đơn vị chưa có năm 2027.
3. Đơn vị không có hoặc có nhiều ngày nhập số dư.
4. Đơn vị còn vật tư chưa chuyển sang danh mục mới, theo năm.
5. Đơn vị bật chặn xuất quá tồn.
6. Bảng `tbldmnamtaichinh` có khóa chính `(namtc, mst)` không.
7. Số đơn vị có khóa số dư `year = 0`.
8. Số đơn vị có ngày nhập số dư nằm ngoài danh sách năm.
9. `k_metadata` có khai `tbldmtaikhoan`, `tbldmtaikhoan_chitiet` hoặc `tbldmtaisan` không, và có đang bật không. Kết quả không đổi thiết kế, chỉ cho biết đường ghi này đã từng mở hay chưa.
10. Dòng có `namtc` bất thường: nhỏ hơn 2000 hoặc lớn hơn năm hiện tại cộng 1.

| Rủi ro | Mức | Xử lý |
|---|---|---|
| Nhập lại số dư tài khoản ở năm sau làm sai mọi báo cáo | Cao | Mục 5.1, FY16, FY33, FY34, FY40 |
| Sửa nguyên giá, hao mòn, số lượng đầu kỳ của tài sản đã có ở năm sau làm khấu hao tính trùng | Cao | Chặn trong đợt này, mục 5.1, FY38 |
| Chốt tồn đầu năm sau ghi đè số dư năm đầu của tài khoản cha | Cao | Năm sau chỉ chốt tồn kho, mục 5.1, FY20, FY37 |
| Năm mới chưa có tồn đầu nên không xuất được kho hoặc không tính được giá vốn | Cao | Hướng dẫn mục 5.2, làm tiếp `FEAT-STOCK-YEAR-CARRY-01` |
| Nhập tồn đầu khác tồn cuối làm chặn giá vốn năm trước | Trung bình | Hướng dẫn đúng thứ tự, giữ quy tắc Human đã duyệt ngày 22/12/2026 |
| Đổi năm mặc định ảnh hưởng mọi người dùng | Trung bình | FY12 đến FY14 |
| Vô tình đưa đơn vị vào luồng duyệt | Trung bình | FY08 |
| Khóa số dư đời cũ chặn khai tồn đầu năm mới, hoặc bị mở nhầm cho cả năm cũ | Trung bình | Mục 5.3, FY35, FY39, FY41 |
| Đơn vị chưa có năm nào không vào được màn nào vì giao diện gửi năm chưa có | Cao | Năm mặc định là `null`, mục 4.4, FY42 |
| Trong lúc chạy lại migration, các phép chặn số dư tạm mất khoảng 1 đến 2 phút | Trung bình | Chỉ chạy khi đã ngừng nhập liệu, xem PLAN mục 1 (R2-04) |
| Đã chốt số dư thì có thể không thêm được tài sản mới có nguyên giá ở danh mục (`db/product-v4.sql:134`, `db/portal-ba1712-c2-v1.sql:206`). Mới đọc mã, chưa chạy thử | Trung bình, có từ trước | Đã thử ngày 23/12/2026: thẻ để trống số đầu kỳ thêm được. Xử lý theo mục 5.1 và FY36 (sửa đổi 23/12/2026). |
| Thêm TK con dưới TK đang có số dư ban đầu, rồi lưu số dư tài khoản **ở năm đầu**: TK cha được cộng lại từ TK con nên số dư cũ của TK cha về 0 (`java/service/portal/OpeningService.java:198`, `db/portal-opening-v1.sql:103-126`) | Trung bình, có từ trước | Ghi nhận, SA mở việc riêng. Đợt này chỉ chặn ở năm sau. |
| `POST /api/dm/update` bỏ qua kiểm quyền quản trị với bảng tài khoản (`CateService.java:216`). Procedure phía sau không có trong Git nên chưa rõ ghi được cột nào | Trung bình, có từ trước | Đợt này chỉ thêm kiểm năm. Phần kiểm quyền mở việc riêng. |
| Đăng nhập nhận số năm do máy khách gửi mà không kiểm danh sách (`AuthService.java:64-67`), API không gửi `X-Portal-Year` sẽ dùng số này | Trung bình, có từ trước | Ngoài phạm vi. Đề nghị SA đánh giá và mở việc riêng. |

Quay lui: gỡ nút và API. Các năm đã thêm giữ nguyên vì bản cũ đọc được. Lưu ý bản cũ lấy năm lớn nhất làm mặc định.

## 10. Quyết định của Human tại Gate 1

Human duyệt cả bảy đề xuất ngày 22/12/2026 (+07), không đổi dòng nào.

| Mã | Câu hỏi | Quyết định đã duyệt | Lý do |
|---|---|---|---|
| Q1 | Ai được thêm năm? | Chỉ quản trị của đơn vị đó. TrustBook chưa thêm hộ. | Cùng người đang mở và khóa kỳ. Không phải mở thêm quyền vào sổ khách. |
| Q2 | Có cho thêm năm trước năm đầu không? | Chưa. Chỉ thêm năm kế tiếp và bù năm thiếu ở giữa. | Số dư ban đầu gắn với năm đầu. Thêm năm trước mà không dời số dư thì báo cáo năm đó trống hoặc sai. |
| Q3 | Tự tạo năm mới vào 01/01, hay nhắc để người dùng bấm? | Nhắc từ 01/12 và bấm một lần. | Đơn giản, có người chịu trách nhiệm, không tạo năm cho đơn vị đã ngừng dùng. |
| Q4 | Khi thêm năm, có mở sẵn tháng ghi sổ không? | Có, từ tháng 1 đến tháng hiện tại, chỉ với đơn vị đã dùng luồng duyệt. | Không mở thì thêm năm xong vẫn không gửi được phiếu. Với năm 2026 phải bấm tay 12 lần. |
| Q5 | Tồn kho đầu năm: làm tự động ngay, hay nhập tay trước? | Nhập tay hoặc tải Excel trong đợt này, tự động ở đợt kế tiếp. | Công ty có năm 2026 sớm hơn. Phần tự động cần đối chiếu giá vốn và sổ cái. |
| Q6 | Đổi năm mặc định từ năm lớn nhất sang năm hiện tại? | Đồng ý đổi. | Thêm sớm 2027 trong tháng 12/2026 sẽ không kéo mọi người sang 2027. |
| Q7 | Khóa sửa số dư tài khoản, công nợ chi tiết, tài sản ở các năm sau năm đầu? | Khóa trong đợt này. Muốn sửa thì chuyển về năm đầu. Với số dư tài khoản và chi tiết: kiểm năm ở cả năm đường ghi, cấm hẳn đường `/api/cate` ở mọi năm (bảng ở mục 5.1). Với tài sản đã có: không đổi được nguyên giá, hao mòn, số lượng đầu kỳ, cũng qua các đường đó. Vẫn sửa được tên và thêm được thẻ tài sản mới để trống số đầu kỳ; giá trị tài sản mua mới vào bằng chứng từ Tăng tài sản (sửa đổi 23/12/2026, mục 5.1). Chốt số dư ở năm sau chỉ chốt tồn kho. | Thêm năm làm lỗi nhập đè dễ xảy ra hơn, và lỗi này làm sai mọi báo cáo. Chỉ khóa một màn thì vẫn nhập đè được bằng đường khác. |

Muốn đổi một trong bảy quyết định này thì phải trình Human duyệt lại.

## 11. Tiêu chí nghiệm thu

Dữ liệu giả, DB test cô lập. Ngày máy chủ là 22/12/2026 giờ Việt Nam, trừ khi ghi khác.

- **A**, MST `9900000001`: doanh nghiệp, năm 2023, 2024, 2025, mở sổ 01/01/2023, dùng luồng duyệt, có kho. Quản trị `ql.a`, kế toán `kt.a`, cả hai đã được phân công (`kt.a` lập, `ql.a` duyệt và ghi sổ).
- **B**, MST `9900000002`: doanh nghiệp, năm 2026, chưa dùng luồng duyệt. Quản trị `ql.b`.
- **H**, MST `9900000003`: hộ gói Mini, năm 2026. Quản trị `chu.h`.

| Mã | Tình huống | Kết quả mong đợi |
|---|---|---|
| FY01 | `ql.a` bấm Thêm năm 2026 | Thêm đúng 1 dòng: năm 2026, "Năm 2026", đang dùng. Danh sách là 2026, 2025, 2024, 2023. Năm đang làm việc chưa đổi. |
| FY02 | Tiếp FY01, chuyển sang 2026, `kt.a` gửi phiếu thu 1.000.000 ngày 15/12/2026 rồi được duyệt và ghi sổ | Thành công, không cần sửa database hay mở kỳ bằng tay. |
| FY03 | Phiếu ở FY02 là phiếu 2026 đầu tiên | Số `PT26-1`, STT ghi sổ 1. Số và STT năm 2025 không đổi. |
| FY04 | A đã có phiếu cũ `PT26-7` trước khi thêm năm 2026 | Phiếu thu kế tiếp là `PT26-8`. |
| FY05 | Thêm tiếp ở A | Nút là Thêm năm 2027. Thêm xong chỉ mở tháng 1/2027. Sau đó không còn nút, hiện câu đã đủ năm. |
| FY06 | FY01, xem kỳ ghi sổ 2026 | Đủ 12 tháng đang mở. Nếu ngày máy chủ là 10/03/2026 thì chỉ tháng 1, 2, 3 mở. |
| FY07 | Trước khi thêm 2026, tháng 2/2026 của A đã khóa sổ | Thêm được năm. Tháng 2/2026 vẫn khóa, 11 tháng còn lại mở. |
| FY08 | `ql.b` thêm năm 2027 | Có năm 2027. B vẫn chưa ở luồng duyệt, 0 dòng `purchase.unit` và 0 dòng kỳ được tạo. |
| FY09 | Đơn vị có 2023 và 2025. Ca khác: có 2023, 2024 ngừng dùng, 2025 | Ca đầu: nút là Thêm năm 2024, gửi 2026 trả `year_not_next`, 0 thay đổi. Ca khác: nút là Thêm năm 2026 và thêm được. Gửi thẳng 2024 trả `year_inactive`. |
| FY10 | Gửi thẳng 2022, 2028, `"abc"`, `"2026"`, rỗng cho A | Bị từ chối, 0 dòng thêm. Mã `year_not_next` 409 với hai số năm, `validation_failed` 400 với ba giá trị còn lại. |
| FY11 | Ngày 02/01/2027, `chu.h` ghi thu 500.000, sau đó thêm năm 2027 và ghi lại | Lần đầu báo sổ chưa có năm 2027, 0 phiếu. Lần sau ghi đúng 1 phiếu 500.000. Không tạo kỳ mua hàng. |
| FY12 | A có 2023 đến 2027, đăng nhập mới ngày 22/12/2026 | Vào năm 2026 ở cả bốn đường: đăng nhập, tự vào đơn vị duy nhất, mở sổ từ liên kết, đổi đơn vị. |
| FY13 | A có 2023 đến 2025, đăng nhập mới ngày 22/12/2026 | Vào năm 2025, giống trước khi sửa. |
| FY14 | Năm 2023 đến 2027, máy chủ ở 31/12/2026 23:59 rồi 01/01/2027 00:01 giờ Việt Nam | Mặc định 2026, rồi 2027. Kết quả không phụ thuộc múi giờ máy chủ. |
| FY15 | TK 111 của A: số dư ban đầu 100.000.000 ngày 01/01/2023; đến hết 2025 thu 50.000.000, chi 30.000.000. Thêm năm 2026 | Đầu kỳ TK 111 trên bảng cân đối 2026 là 120.000.000. Thêm phiếu thu 5.000.000 ngày 31/12/2025 thì thành 125.000.000. |
| FY16 | Đang ở năm 2026, sửa trên màn, nhập Excel và gửi thẳng số dư TK 111 thành 120.000.000 | Cả ba bị từ chối, số dư ban đầu vẫn 100.000.000. Công nợ chi tiết và tài sản cũng vậy. Năm 2023 vẫn sửa được nếu chưa chốt. |
| FY17 | Tồn cuối 2025 của VT01 là 20 cái, 2.300.000. Vừa thêm năm 2026 | 0 dòng tồn đầu 2026. Tồn đầu 2026 trên báo cáo để trống. Xuất 5 báo thiếu 5, và bị chặn nếu đơn vị bật chặn xuất quá tồn. Tính giá vốn 2025 không bị chặn vì năm 2026. |
| FY18 | Khai tồn đầu 2026 là 20 cái, 2.300.000, xuất 5, tính giá vốn 2026 | Giá vốn 575.000, còn 15 cái, 1.725.000. |
| FY19 | Tiếp FY18, tính lại 2025 đến 31/12 ra 20 cái, 2.400.000. Ca khác: tồn đầu 2026 đã khai 19 cái, 2.185.000 | Ca đầu: tồn đầu 2026 thành 2.400.000. Ca sau: chặn `next_year_opening_conflict`, 0 thay đổi. |
| FY20 | Chốt tồn đầu 2026 ở A khi giá trị tồn khác số dư ban đầu năm 2023 của TK 152, và đã thêm thẻ một tài sản mua năm 2026 để trống số đầu kỳ, giá trị ghi bằng chứng từ Tăng tài sản | Chốt được, không bị chặn vì các phép đối chiếu với số dư ban đầu. Ở năm 2023 các phép đối chiếu vẫn chạy. |
| FY21 | `kt.a` mở màn và gửi thẳng yêu cầu thêm 2026 | Không có nút. Máy chủ trả 403 `not_manager`, 0 thay đổi. |
| FY22 | `ql.b` gửi yêu cầu với đơn vị A, và gửi ở B kèm MST của A trong nội dung | Lần đầu bị từ chối 403. Lần sau MST trong nội dung bị bỏ qua. A không có thay đổi nào ở cả hai lần. |
| FY23 | Quyền quản trị của `ql.a` bị thu hồi khi màn đang mở, rồi bấm nút | Bị từ chối, 0 thay đổi. |
| FY24 | Gói của A hết hạn, chỉ đọc hoặc đã lưu trữ | Bị từ chối theo mã hiện có. Gia hạn xong thêm được. Hạn mức và hạn gói không đổi vì thêm năm. |
| FY25 | 10 yêu cầu thêm 2026 cùng lúc từ hai quản trị của A, rồi gửi lại lần nữa | Đúng 1 dòng 2026, 1 nhật ký, 12 kỳ. Đúng 1 lần `created: true`. Không có năm 2027. |
| FY26 | Gây lỗi khi mở tháng thứ 6 | 0 năm, 0 kỳ, 0 nhật ký. Thử lại thành công. |
| FY27 | Có phiếu chưa lưu ở năm 2025, bấm liên kết trong lời nhắc hoặc đổi sang năm 2026 ở thanh trên, rồi bấm ở lại | Còn nguyên phiếu, vẫn năm 2025 và MST A. Chọn rời đi thì mới chuyển. |
| FY28 | Đang xem không gian mẫu | Không có nút. Gửi thẳng không ghi vào MST thật nào. |
| FY29 | Nhắc thiếu năm: A ngày 22/12/2026 khi chưa có 2026; B ngày 30/11/2026 và 01/12/2026 khi chưa có 2027 | A có nhắc. B không nhắc ngày 30/11, có nhắc ngày 01/12. Quản trị và kế toán thấy đúng câu của mình. Ngày 22/12/2026: đơn vị chỉ có năm 2027 không bị nhắc 2026, đơn vị hết hạn không bị nhắc, đơn vị có 2023 và 2025 được nhắc năm 2024. |
| FY30 | Nhật ký sau FY01 | Đúng MST, năm, người, giờ Việt Nam, 12 tháng đã mở. Người của B không xem được. Với sổ đã lưu trữ, màn không gọi nhật ký và không báo lỗi. |
| FY31 | Giao diện ở 1366 px và 375 px, sáng và tối, dùng bàn phím | Không tràn, không hộp thoại, nút và thông báo đọc được bằng trình đọc màn hình. Ô năm trên thanh trên chỉ có các năm đang có, dùng phím mũi tên không bị chuyển màn. Nội dung đúng bảng 8.1. |
| FY32 | Hồi quy trên đơn vị không thêm năm | Đăng nhập, danh sách đơn vị, báo cáo, cấp số, khóa kỳ và giá vốn cho kết quả như trước. |
| FY33 | Ngày nhập số dư 31/12/2022, danh sách năm từ 2023. Ca khác: danh sách có thêm một dòng `namtc` bằng 0 | Cả hai ca, năm đầu là 2023. Số dư sửa được ở 2023. Ở 2024, ba tab Tài khoản, Công nợ chi tiết, Tài sản chỉ xem, tab Tồn kho vẫn nhập được. |
| FY34 | Ở năm 2026, đổi số dư TK 111 qua nhập Excel danh mục, `/api/dm/upsert`, `/api/dm/update`, `/api/dm/taikhoan/update-balance`. Bật hai bảng tài khoản và bảng tài sản trong `k_metadata` rồi thêm, sửa, xóa qua `/api/cate`, ở cả năm 2023 và 2026 | Bốn đường đầu bị từ chối 409 với `opening_first_year_only`. `/api/cate` bị từ chối 403 ở cả hai năm. Số dư không đổi. Sửa tên tài khoản kèm đúng số dư cũ và thêm tài khoản số dư 0 qua màn danh mục tài khoản vẫn được. Thêm tài khoản mới có số dư khác 0 bị từ chối. Bảng ngoại tệ vẫn ghi được qua `/api/cate`. |
| FY35 | Đơn vị có khóa số dư đời cũ, năm 2023 đến 2025, còn tồn đầu của năm 2022 không có trong danh sách. Thêm 2026 | Ba năm cũ và tồn đầu 2022 vẫn khóa, giữ người khóa và thời điểm khóa. Khai được tồn đầu 2026. Chốt rồi mở lại ở 2026 không mở năm 2023. |
| FY36 | Đã chốt số dư năm đầu, thêm tài sản mới mua năm 2026: (a) thẻ để trống nguyên giá, hao mòn, số lượng đầu kỳ, giá trị còn lại, rồi lập chứng từ Tăng tài sản và khấu hao; (b) thẻ có một trong các số khác 0, ở form, nhập Excel, `/api/dm` và màn Số dư đầu kỳ | (a) Được. Khấu hao tối đa bằng giá trị trên chứng từ tăng. (b) Bị từ chối 409 kèm câu hướng dẫn, không thẻ nào được ghi. Sửa đổi 23/12/2026. |
| FY37 | Năm đầu 2023, chưa chốt, TK 111 dư Nợ 100.000.000. Ở 2026 thêm TK con 1111 số dư 0 rồi chốt tồn đầu 2026 | Chốt được. TK 111 của năm đầu vẫn 100.000.000. |
| FY38 | Đơn vị chưa chốt năm nào. Ở 2026 sửa hao mòn, nguyên giá, số lượng đầu kỳ của tài sản có từ 2023, qua hai form tài sản, nhập Excel và gửi thẳng API | Hai form chỉ cho xem ba ô này và giá trị còn lại. Excel và API bị từ chối 409, các số không đổi. Sửa tên vẫn được. Thêm thẻ mới để trống số đầu kỳ được; thêm thẻ mới có số khác 0 bị từ chối 409 (sửa đổi 23/12/2026). Thêm mã trùng tài sản đã ngừng dùng bị từ chối 409, dòng cũ không đổi. |
| FY39 | Đơn vị chưa có năm nào, không có dữ liệu tồn đầu, có khóa số dư đời cũ. Lưu số dư đầu kỳ, rồi thêm năm đầu tiên | Lưu số dư bị từ chối với câu "Thêm năm làm việc trước khi nhập số dư." Thêm năm được, khóa cũ còn nguyên. |
| FY40 | Ở 2026 đổi số dư TK 111 qua `/api/dm` với `table_code` viết hoa hoặc có dấu cách, bỏ trống `table_code` ở `update-balance`, hoặc gửi `id` thay cho số hiệu | Vẫn bị kiểm và từ chối 409, số dư không đổi. |
| FY41 | Đơn vị có khóa số dư đời cũ và vật tư cũ không ghi năm. Ca khác: có thêm dòng `namtc` bằng 0. Thêm 2026 | Cả hai ca thêm được, không lỗi 500, khóa `0` không xuất hiện lại. Các năm cũ vẫn khóa, năm 2026 mở. |
| FY42 | Đơn vị chưa có năm nào, đăng nhập, vào Tổng quan rồi thêm năm | `default_year` là `null`. Không API nào trả 400 vì năm. Thêm được năm đầu tiên. |

## 12. Theo dõi

| Mốc | Trạng thái | Ngày · người | Bằng chứng / việc tiếp |
|---|---|---|---|
| SPEC | APPROVED | 22/12/2026 (+07) · PO/BA (qn-41) | File này. Vòng 2 đã đối chiếu và nhận bốn bổ sung S1 đến S4 của PLAN, thêm đường ghi `/api/cate` và FY33 đến FY36. |
| PLAN | APPROVED | 22/12/2026 (+07) · SA/TechLead (qn-3) | [PLAN.md](PLAN.md), cùng commit với SPEC này |
| Review thiết kế vòng 1 | `changes_requested` | 22/12/2026 (+07) · qn-42 | Review tại `cadab3e`, 10 phát hiện (6 cao, 3 trung bình, 1 thấp). SA nhận cả 10, danh sách ở PLAN mục 1. SPEC và PLAN đã sửa ở vòng 3. |
| Review thiết kế vòng 2 (vòng cuối) | `changes_requested` | 22/12/2026 (+07) · qn-42 | Review tại `51218ba`, 4 phát hiện (2 cao, 2 trung bình). SA nhận cả 4, SPEC và PLAN đã sửa. Bốn sửa này **chưa được review lại** vì đã đủ hai vòng. |
| Human Gate 1 | **APPROVED** | 22/12/2026 (+07) · Human, ghi lại qua SA/TechLead (qn-3) | Duyệt thiết kế theo cả bảy đề xuất Q1 đến Q7, biết rằng bốn sửa của vòng 2 chưa được review lại. |
| Sửa đổi tài sản mua mới | **APPROVED** | 23/12/2026 (+07) · Human, qua SA/TechLead (qn-3) | Theo đề xuất T1 đến T3 của [bản duyệt Đợt B](../FEAT-BA-1712/PLAN-DOT-B.md). Mã làm ở Đợt B, `TASK-BA-1712-FIX-B`. |
| Triển khai BE, FE | Chưa bắt đầu | | Chờ xong đợt sửa lỗi A của `FEAT-BA-1712`. |
| QA, UAT | Chưa bắt đầu | | |
