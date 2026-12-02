# TrustBook Cloud UAT trên Render Free

Render build một ứng dụng từ `render.yaml` ở thư mục gốc. Spring Boot phục vụ cả giao diện Vue và API. Dockerfile trong thư mục này chọn phiên bản frontend bằng mã commit `PORTAL_REV`. Khi phát hành giao diện mới, cập nhật mã commit đó trong repo backend.

## Dữ liệu và cấu hình

Dùng database PostgreSQL `trustbook_uat` và role ứng dụng `trustbook_uat_app`. Khôi phục bộ dữ liệu giả vào database UAT trống, gồm bảng và procedure kế toán trong `public`, các bảng trong `portal_v2` và tài khoản thử. Quyền của ứng dụng gồm truy cập schema, đọc ghi bảng, sử dụng sequence và chạy routine. Kiểm tra role này chỉ có quyền truy cập dữ liệu UAT trên dịch vụ Aiven.

Trong Render Dashboard, tạo Blueprint từ repo backend và nhập các giá trị sau.

| Biến | Giá trị |
|---|---|
| `UAT_DB_HOST`, `UAT_DB_PORT` | Host và port trong phần Connection information của Aiven |
| `UAT_DB_NAME` | Tên database test vừa restore, ví dụ `trustbook_uat` |
| `KLKT_V2_DB_USER`, `KLKT_V2_DB_PASSWORD` | Tên và mật khẩu role ứng dụng được cấp quyền trên database test |

Blueprint tạo khóa JWT và chọn gói Free. Mặc định JDBC dùng `sslmode=require` để mã hóa kết nối. Chế độ này không xác minh danh tính máy chủ. Nếu cần xác minh cả chứng chỉ và tên máy chủ, thêm biến tùy chọn `UAT_DB_CA_PEM` với nội dung PEM do Aiven cung cấp. Ứng dụng sẽ dùng `sslmode=verify-full`.

## Kiểm tra sau triển khai

1. Mở URL HTTPS trong Render Dashboard. Lần đầu mở sau thời gian nghỉ có thể mất khoảng một phút.
2. Đăng nhập bằng tài khoản thử, chọn MST `9900000001`, năm 2026 và mở danh mục tài khoản.
3. Tạo bản nháp, tải lại trang rồi mở lại để đối chiếu số tiền. Kiểm tra một cửa sổ ẩn danh yêu cầu đăng nhập trước khi đọc dữ liệu.

Render tính thời gian chạy của các dịch vụ Free theo hạn mức chung của workspace. [Điều kiện Render Free](https://render.com/docs/free)
