# Thử luồng mua hàng nhập kho

Phiếu nhập hàng chưa thanh toán dùng VND, tính VAT được khấu trừ theo từng dòng, ghi Nợ tài khoản vật tư, Nợ 1331 và Có 331. Tiền hàng và VAT làm tròn đến đồng. Các tab sổ cái, kho và công nợ hiển thị phát sinh mua hàng của mô-đun theo đơn vị và tháng.

## Cơ sở dữ liệu thử

Dùng một PostgreSQL cục bộ rỗng với cấu trúc của businessdb. Với bản dump tháng 8/2025 trong workspace, tạo extension `uuid-ossp` trước khi phục hồi *schema only* và `pgcrypto` để sinh mật khẩu cho fixture. Không cần phục hồi bản ghi khách hàng. Kiểm tra các bảng `tblchungtu_hdr`, `tblchungtu_dtl_hachtoan`, `tblchungtu_dtl_nhapvattu`, `tblchungtu_dtl_hoadon`, hai danh mục vật tư và khách hàng cùng các bảng, procedure phục vụ đăng nhập.

Từ thư mục BE, trỏ các biến kết nối của psql tới database thử rồi chạy:

```powershell
psql -X -v ON_ERROR_STOP=1 -f src/main/resources/db/purchase-workflow.sql
psql -X -v ON_ERROR_STOP=1 -v "pw=$env:PURCHASE_TEST_PASSWORD" -f src/test/purchase-demo.sql
```

Migration tạo schema `purchase` một lần trong một transaction. Fixture dành cho bản phục hồi cấu trúc rỗng, có hai tài khoản `nguoilap`, `nguoiduyet`, hai đơn vị và kỳ 11/2026. Fixture bổ sung tra cứu năm cho trang đăng nhập vì bản dump cũ hơn FE.

## Chạy thử

Chạy BE Java 17 với pool `businessdb` trỏ tới PostgreSQL thử, bật `autoCommit` cho pool này. Cấu hình JWT dùng khóa riêng của môi trường thử. FE dùng lệnh `npm run dev`, hai biến `VUE_APP_BASE_API` và `VUE_APP_KLKT_APP_BASE_API` cùng trỏ tới API này. Với Node 22 và Webpack 4, đặt `NODE_OPTIONS=--openssl-legacy-provider`.

Mở `/#/mua-hang/nhap-kho` và nhập MST `9900000001` tại màn đăng nhập. Tài khoản người lập có thể lưu và gửi. Đăng nhập người duyệt ở cửa sổ riêng để duyệt, trả lại hoặc ghi sổ. Bấm số phiếu trong sổ để xem chứng từ và lịch sử xử lý. Có thể chạy kiểm thử API từ thư mục BE bằng `node src/test/purchase-workflow.mjs` với biến mật khẩu trên. Kịch bản tạo một chứng từ mới trong database thử tại localhost:8081.

## Khi đối chiếu với hệ thống thật

Quyền đơn vị nằm tại `purchase.member`, liên kết với `k_users.u_id`. Cờ `reviewer` cho phép duyệt và ghi sổ phiếu của người khác. Tháng được phép thao tác nằm tại `purchase.period`. Chốt kỳ bằng `is_open=false`. Phiếu nháp, lịch sử duyệt và phiên bản nằm tại `purchase.receipt`. Khi ghi sổ, khóa bản ghi và kiểm tra phiên bản diễn ra trong cùng giao dịch với các dòng kế toán. Mã liên kết sang bảng hiện hữu nằm ở `header_id`.

Trước khi mở trên môi trường có khách hàng thật, đối chiếu schema, quy tắc đánh số, khóa kỳ và báo cáo hiện hành với DBA và kế toán phụ trách. Kỳ khóa của pilot hiện được quản lý trong schema riêng. Các API CRUD danh mục tổng quát của hệ thống cũ đang có đường dẫn công khai; cần giới hạn quyền truy cập của các API đó trước khi dùng chung dữ liệu thật.

