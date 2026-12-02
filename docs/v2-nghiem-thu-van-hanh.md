# TrustBook Cloud v2 | Nghiệm thu một kỳ và vận hành đại lý

## Phạm vi và tiêu chí nghiệm thu

| Người dùng | Công việc | Điều kiện đạt |
|---|---|---|
| Kế toán tổng hợp | Đối chiếu một MST, một tháng đã chốt | Kiểm tra từng chứng từ và tài khoản. So số dư đầu, phát sinh, số dư cuối theo tài khoản, phát sinh công nợ theo đối tượng, số lượng tồn theo vật tư và kho, tiền hàng và thuế GTGT mua/bán với sổ được duyệt. Ghi riêng số liệu thiếu và chênh lệch. |
| Kế toán nhập liệu | Nhập liên tục 10 phiếu chi, mỗi phiếu 3 dòng | Lưu đủ 10 phiếu với đúng tài khoản và số tiền. Đo thời gian hoàn thành, số lần sửa và thao tác chuột trên cùng bộ phiếu ở v2 và phần mềm đang dùng. |
| Kế toán tra sổ | Từ số phát sinh của một tài khoản lần về chứng từ | Mở đúng tài khoản và khoảng ngày, chọn số phát sinh trên sổ để mở hạch toán, xem chứng từ gốc. Khi quay lại, khôi phục bộ lọc, trang và dòng đang xem. |
| Nhân viên đại lý | Chọn tháng và mở việc cần xử lý từ danh sách khách hàng | Chỉ thấy đơn vị được phân công hoặc đơn vị gốc có năm tài chính tương ứng. Từng con số mở đúng MST, tháng và danh sách nguồn. |
| Người vận hành | Khôi phục PostgreSQL và kiểm tra việc thu hồi quyền | Khôi phục bản sao lưu vào cụm riêng. Kiểm tra dữ liệu sau khôi phục, đo thời gian, kiểm tra người dùng mất quyền đơn vị được phân công ngay trong phiên đang dùng. |

## Quy ước số liệu

- **Hóa đơn chưa có trong bảng kê** là hóa đơn trong hộp thư của tháng chưa tìm thấy ở bảng kê tương ứng theo MST, chiều mua/bán, MST đối tác, mẫu, ký hiệu và số hóa đơn. Kỳ tính theo ngày hóa đơn. Chứng từ nháp và bảng kê có vòng đời riêng.
- **Nháp của tôi** đếm phiếu theo người lập, đơn vị và ngày chứng từ trong tháng. **Tài khoản lệch** dùng cùng phép so phát sinh Nợ/Có với màn Đối chiếu sổ và chứng từ.
- Kế toán phụ trách chọn MST và kỳ đối chiếu. Lưu kết quả chi tiết trong thư mục nghiệm thu nội bộ.

## Kế hoạch thực hiện

1. Chạy kiểm tra chỉ đọc trên bản sao local. Lập bảng kết quả cho từng nguồn và chỉ rõ dữ liệu cần kế toán bổ sung.
2. Nối các màn sổ theo tài khoản, chứng từ và kỳ. Chạy lại bài nhập 10 phiếu và kiểm tra thao tác quay lại bằng Chrome.
3. Thêm bảng công việc trong Đơn vị kế toán và đường mở từ Tổng quan. Kiểm thử số đếm, kỳ, danh sách nguồn và chuyển MST.
4. Diễn tập sao lưu và khôi phục PostgreSQL trên máy local, kiểm tra quyền trước và sau thu hồi trên dữ liệu thử. Ghi kết quả thực đo và các điều kiện nghiệm thu còn mở.

Việc cấp số, duyệt, ghi sổ chính thức và khóa kỳ thuộc backlog nghiệp vụ.

## Đối chiếu trên bản sao kế toán

Các tệp đối chiếu theo MST và kỳ nằm trong thư mục local `target/period-review/<MST>/<năm-tháng>/`. Hồ sơ nghiệm thu nội bộ gồm cân đối tài khoản, công nợ, kho, GTGT và các dòng cần kế toán xác nhận.

Theo quyết định của người dùng, bỏ qua bước so với sổ đã duyệt do chưa có bộ sổ độc lập. Kết quả trên là kiểm tra nội bộ dữ liệu v2.

Để xuất lại một kỳ, chạy lệnh sau từ backend với Java 17. Đặt các biến môi trường `REVIEW_MST` và `REVIEW_MONTH` (YYYY-MM) cho đơn vị và kỳ được chọn.

```powershell
mvn.cmd "-Dtest=PeriodReviewTests" "-Dreview.mst=$env:REVIEW_MST" "-Dreview.month=$env:REVIEW_MONTH" test
```

Nếu sau này có số đã duyệt, chuẩn hóa thành bốn tệp cùng tên và cùng tiêu đề cột với bản xuất v2. Giữ nguyên mã đối tượng, mã tài khoản và số 0 đầu mã. Số dùng dấu chấm thập phân, ô thiếu để trống. Chạy `python tools/compare-period.py <thư-mục-v2> <thư-mục-sổ-đã-duyệt> <tệp-chênh-lệch-mới.csv>`. Công cụ ghép theo khóa nghiệp vụ, so từng chỉ tiêu và liệt kê cả các dòng chỉ có ở một bên.

## Diễn tập khôi phục

Từ frontend, chạy `python tests/e2e/restore-drill.py` với PostgreSQL 18 CLI, Python, PyYAML, bcrypt và psycopg. Công cụ lấy snapshot chỉ đọc của `qn_acc`, tạo bản sao lưu định dạng custom và khôi phục vào cụm PostgreSQL tạm trên loopback. Nó so danh sách bảng, số dòng và tổng dấu vân tay của nội dung từng dòng trên cùng snapshot. Cụm thử và tệp sao lưu tạm được dọn sau khi chạy.

Lần chạy local ngày 01/12/2026 khớp 53 bảng, 35.498 dòng. Thời gian tạo bản sao là 0,88 giây. Thời gian chạy `pg_restore` là 2,34 giây. Phép thử dùng tài khoản riêng của cụm thử, bỏ qua owner và ACL của PostgreSQL. Thời gian phát hiện sự cố, cấp máy chủ, phục hồi tài khoản hạ tầng và chuyển kết nối trên cloud cần đo trong môi trường triển khai thực tế.

## Bài nhập liệu và thao tác tra sổ

Hai lượt chạy Chrome nhập liên tục 10 phiếu chi bằng bàn phím trong 8,7 và 5,5 giây trên dữ liệu giả, mỗi phiếu có 3 dòng. Cả 30 dòng ở mỗi lượt lưu đúng tài khoản Nợ, tài khoản Có và số tiền. Trên phiếu 100 dòng, độ trễ chuyển ô ở phân vị 95 là 113 và 69 ms. Với danh mục 10.000 tài khoản, độ trễ lọc ở phân vị 95 là 35 và 34 ms. Mỗi phép đo độ trễ có 30 mẫu tại kích thước cửa sổ 1366 × 768.

Để đo với người dùng, dùng cùng bộ 10 phiếu và cùng một kế toán trên hai ứng dụng. Bắt đầu khi đặt con trỏ ở ngày chứng từ đầu tiên, kết thúc khi lưu phiếu thứ mười. Ghi thời gian, số lần sửa sai, số lần cần chuột và bước làm người nhập dừng lại tìm mã. Phần so với WinForms cần buổi nhập thử thực tế.

Đường tra sổ bắt đầu từ số phát sinh Nợ/Có có giá trị trên Bảng cân đối tài khoản, Bảng tổng hợp phát sinh hoặc Đối chiếu sổ và chứng từ. Chọn số để mở Sổ tài khoản theo kỳ, chọn tiếp số trên dòng để mở Chi tiết hạch toán, sau đó chọn **Xem chứng từ gốc**. Với chỉ tiêu báo cáo đã lấy từ một tài khoản bằng **Lấy từ sổ**, tên nguồn **TK …** mở số liệu của tài khoản trong kỳ lập báo cáo.

Chrome đã kiểm tra đường đi từ TK 111 đến chứng từ và quay lại dòng trên sổ. Với báo cáo B02-DNN đang soạn, đã thử gán chỉ tiêu doanh thu với phát sinh Có của TK 511, mở tài khoản nguồn và quay lại. Giá trị và lựa chọn nguồn vẫn còn trước khi bấm lưu báo cáo.

## Bảng công việc và kiểm tra quyền

Từ **Tổng quan**, mở **Công việc theo đơn vị** hoặc **Đơn vị phụ trách**. Trong **Đơn vị kế toán**, chọn tháng ở bảng **Công việc theo đơn vị**. Nút số đếm chuyển ngữ cảnh sang đúng khách hàng, năm và danh sách chi tiết của tháng. Cột hóa đơn đối chiếu với bảng kê ở mọi kỳ để hóa đơn đã kê ở tháng khác không tiếp tục xuất hiện như hóa đơn chưa kê.

Bài thử Chrome trên PostgreSQL riêng đã kiểm tra cả ba lối mở. Trong hai hóa đơn hộp thư, sau khi ghi bảng kê trùng khóa với một hóa đơn, danh sách còn một. Một dòng cùng số nhưng khác mẫu vẫn là hóa đơn cần xử lý. Bài thử cũng tạo một chênh lệch TK 111, mở danh sách có đúng một tài khoản và kiểm tra danh sách nháp của người đang làm việc.

Đã thử cấp quyền cho nhân viên ở đơn vị thứ hai rồi thu hồi trong lúc phiên đăng nhập còn hiệu lực. Trước thu hồi, nhân viên mở được dữ liệu đơn vị. Sau thu hồi, đơn vị biến mất khỏi bảng công việc và API đọc chứng từ trả HTTP 403 cho cùng phiên. Đơn vị gốc vẫn hiện trong danh sách theo quy tắc tài khoản hiện hành.

## Mở lại bản nghiệm thu local

Bản chạy tại [localhost:9530](http://localhost:9530/#/portal/units) dùng frontend production và backend ở cổng 8083 kết nối cấu hình local. Khi cần mở lại sau khi tắt máy, chạy từ hai cửa sổ PowerShell.

Chạy backend trong `klktaccouting-v2` với Java 17.

```powershell
$env:KLKT_V2_WEB_ORIGIN='http://localhost:9530'
java -jar target/cloud-acceptance/klktaccouting-v2-2.0.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=8083
```

Chạy frontend trong `klkt-accouting-web-v2`.

```powershell
node tests/e2e/serve-portal.cjs 8083 9530
```
