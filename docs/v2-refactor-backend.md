# TrustBook Cloud v2 | Đặc tả và kế hoạch refactor backend

## Hành vi cần bảo toàn

- Các endpoint, trường JSON, mã HTTP và quy tắc cấp quyền hiện hành là hợp đồng với FE. Hai đường tạo người dùng dùng cùng quy tắc kiểm tra, mã hóa mật khẩu và kiểm tra quyền quản lý.
- Portal và danh mục tài khoản tiếp tục xác định đơn vị và năm từ phiên, quyền truy cập và các header hiện hành. Khi chuyển đơn vị phải giữ được MST gốc. Áp dụng đúng danh sách đường dẫn đang đăng ký interceptor.
- Import thủ công và nhận hóa đơn qua khóa tích hợp dùng cùng kiểm tra và khóa duy nhất hiện có của hộp thư. Lần thêm mới trả `created=true`. Gửi trùng trả `created=false`. Mỗi lần nhận hợp lệ qua tích hợp cập nhật thời điểm nhận, chỉ hóa đơn mới làm tăng bộ đếm. Lỗi ghi nhận phải hoàn tác toàn bộ lần tiếp nhận đó.
- Cấu hình kết nối `businessdb` tiếp tục sử dụng các thuộc tính Hikari hiện tại. Spring quản lý pool, executor và giao dịch. Procedure trả refcursor phải được đọc hết trước khi kết thúc giao dịch.

## Trình tự thực hiện và nghiệm thu

1. Viết kiểm thử nhận mới, gửi lại và lỗi cập nhật bộ đếm trên PostgreSQL thử riêng. Bổ sung kiểm tra hai yêu cầu trùng đồng thời.
2. Thay registry tĩnh và supplier bằng bean datasource và executor truyền qua constructor. Chạy kiểm tra khởi động, danh mục, báo cáo và giao dịch có refcursor.
3. Đặt tra khóa, thêm hóa đơn và cập nhật thống kê vào cùng giao dịch. Khóa dòng kết nối trong khi nhận để xử lý nhất quán với thu hồi khóa.
4. Tách service tạo người dùng và interceptor chọn MST/năm. Kiểm tra hai API tạo người dùng và các tình huống chọn đúng đơn vị, thiếu quyền, năm không hợp lệ.
5. Chạy Maven với Java 17, đối chiếu các test hồi quy và đóng gói JAR. Dùng dữ liệu giả trong database thử riêng cho các phép ghi. Phạm vi triển khai là mã nguồn BE v2.

## Chạy lại kiểm thử

- Dùng Java 17 và chạy `mvn package` trong thư mục backend. Các test đọc danh mục và báo cáo dùng cấu hình local của ứng dụng.
- Để chạy cả các test ghi, tạo một database PostgreSQL thử riêng tên `trustbook_test`, rồi chạy `src/main/resources/db/portal-v2.sql` trên database đó. Truyền `TB_TEST_JDBC_URL`, `TB_TEST_DB_USER` và `TB_TEST_DB_PASSWORD` vào môi trường của Maven. Các biến này chỉ định kết nối cho nhóm test ghi. Tài khoản thử cần có quyền tạo bảng trong schema public của database thử.
- Bộ test tạo người dùng và chọn đơn vị dùng dữ liệu giả trong giao dịch tự rollback. Test tiếp nhận hóa đơn kiểm tra kết quả từ kết nối độc lập và dọn bản ghi thử sau mỗi ca.
- Test xuất báo cáo đối soát kỳ chạy khi truyền thuộc tính `review.month` cùng thông tin kỳ theo hướng dẫn nghiệm thu hiện có.

## Kết quả ngày 02/12/2026

- Trước khi sửa, ca làm tràn bộ đếm nhận hóa đơn trả HTTP 500 và còn một bản ghi trong hộp thư. Sau khi sửa, cùng ca thử có 0 hóa đơn, thời điểm nhận vẫn trống và lần gửi lại thành công.
- `mvn package` với Java 17 chạy thành công 16 test. Một test xuất đối soát kỳ được bỏ qua vì chưa truyền kỳ. Các test ghi chạy trên PostgreSQL 18 thử riêng.
- Đã khởi động JAR vừa đóng gói trên cổng local tạm. API tra năm tài chính trả HTTP 200 và mã nghiệp vụ `000`. API danh mục tài khoản trả HTTP 401 khi thiếu phiên.
