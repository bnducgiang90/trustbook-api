# TrustBook Cloud v2 — đợt 1, đăng nhập và tra cứu tài khoản

Kế hoạch cho toàn bộ giao diện và hướng dẫn test một lượt nằm ở [bàn giao portal v2](v2-portal.md).

**Trạng thái ngày 01/12/2026** · Đã hoàn thành bốn mốc cho luồng đăng nhập và tra cứu danh mục tài khoản kế toán. Bản local sẵn sàng cho kế toán nghiệm thu một lượt. [Bản đồ hiện trạng và tiêu chí đối chiếu](v2-hien-trang.md)

## Đặc tả màn tra cứu đã chọn

- Mở **Quản lý danh mục → Danh mục tài khoản** để tìm theo một phần số hiệu hoặc tên, xem số kết quả, chuyển trang và chọn một tài khoản. Nút **Quản lý tài khoản** mở màn hiện hành để thêm, sửa và cập nhật số dư.
- BE trả danh mục theo MST trong phiên đã xác thực. Nhánh tài khoản của procedure tìm kiếm hiện hành chỉ lọc mã chính xác và chưa trả mã cha. API đọc mới dùng hai bảng hiện có, giữ nguyên procedure. FE lập chỉ mục trên danh mục của đơn vị trước khi lọc và phân trang. Trong chi tiết có thể mở cha hoặc con trực tiếp, kể cả khi tài khoản liên quan ở trang khác. Cha thiếu dữ liệu vẫn hiển thị mã tham chiếu.
- Chi tiết hiển thị trạng thái, dư Nợ/Có đầu kỳ trên bản ghi danh mục và danh sách đối tượng theo MST, số hiệu tài khoản. Hai bảng danh mục không có cột năm tài chính. Nhãn số dư nêu nguồn danh mục, không gán số dư cho năm đã chọn.
- Nghiệm thu bằng tìm mã, tìm tên, mở cha ngoài trang, mở con, xem chi tiết đối tượng, danh sách rỗng, lỗi tải và thử lại. Kiểm tra trường hợp chọn nhanh hai tài khoản và đường sang màn quản lý. Chỉ đọc dữ liệu khi kiểm tra trên `qn_acc`.

### Kết quả triển khai trên v2

**Bổ sung phạm vi nghiệm thu đăng nhập.** Form gửi MST và năm tài chính đã chọn. Với phiên tra cứu theo đơn vị của tài khoản, BE đối chiếu MST được gửi với MST của tài khoản trước khi cấp phiên. Client hiện hành chỉ gửi tên đăng nhập và mật khẩu vẫn dùng ngữ cảnh đơn vị của tài khoản. Khi đổi MST trên form, chỉ danh sách năm của MST mới nhất được chọn. Đối chiếu dư Nợ/Có của cả tài khoản và đối tượng với PostgreSQL ở chế độ đọc.

- Route tra cứu là `/#/dm-tai-khoan`. Route `/#/dm-tai-khoan/quan-ly` mở màn quản lý cũ. Hai API đọc là `GET /api/dm/accounts` và `GET /api/dm/accounts/details?code=…`. Số dư được truyền dưới dạng chuỗi thập phân để giữ độ chính xác khi hiển thị.
- Đã build FE production và đóng gói BE bằng Java 17. Kiểm thử Spring MVC với ngữ cảnh người dùng thử đã đối chiếu số lượng tài khoản và chi tiết với truy vấn độc lập trên `qn_acc`. Kiểm tra riêng qua HTTP cho kết quả 401 khi thiếu phiên đăng nhập.
- Kiểm thử FE bao phủ tìm kiếm, phân trang, cha ngoài trang hoặc thiếu trong danh mục, lỗi tải và trường hợp phản hồi chi tiết đến khác thứ tự. Khi người dùng chọn nhanh hai tài khoản, màn hình chỉ hiển thị chi tiết của lựa chọn cuối.
- Ngày 01/12/2026, người dùng đã đăng nhập bằng tài khoản làm việc và xác nhận đúng MST và danh mục trên bản local đang chạy. Kiểm thử tích hợp đã đối chiếu số dư Nợ/Có của một tài khoản cùng các dòng chi tiết theo đối tượng với PostgreSQL. Xác nhận của người dùng áp dụng cho MST và danh mục hiển thị.
- Bản sửa đăng nhập đã qua kiểm thử gửi MST và năm từ FE, đổi nhanh MST, xử lý MST không khớp, giữ năm khi làm mới phiên và tương thích với client chỉ gửi tên đăng nhập, mật khẩu.
- Đã nạp JAR có bản sửa đăng nhập từ `target/session-build/klktaccouting-v2-2.0.0-SNAPSHOT.jar` lên cổng 8081 và đóng gói lại JAR chuẩn trong `target`. Sau khi nạp, Chrome tại cổng 9528 đã gọi BE tại 8081 và hiển thị đủ 3 năm tài chính của MST đối chiếu trong `qn_acc` qua SQL chỉ đọc.
- Lần chạy bàn giao đạt 32/32 test FE và 5/5 test BE. Chrome chạy với FE production, JAR vừa đóng gói và PostgreSQL 18 riêng. Database thử dùng cấu trúc 5 bảng và định nghĩa 2 procedure đọc từ `qn_acc`, với dữ liệu giả của hai MST có cùng mã tài khoản. Kịch bản chủ động ngắt một lần tải danh mục và một lần tải chi tiết. Cả hai nút **Thử lại** đều lấy được dữ liệu từ BE. [Kịch bản E2E](../../klkt-accouting-web-v2/tests/e2e/account-lookup.cjs)

**Ví dụ đã đối chiếu.** Đơn vị thử có 24 tài khoản. Tìm `tien dang chuyen` ra tài khoản `123 · Tiền đang chuyển`. Từ chi tiết mở được cha `100` rồi quay lại `123`. Dư Nợ đầu kỳ 1.234.567 ₫, dư Có 890 ₫ và hai dòng đối tượng khớp với truy vấn SQL độc lập. Màn quản lý cũ trả cùng tổng 24, tìm chính xác `123` được một dòng cùng mã và tên. Từ menu bên trái mở lại màn tra cứu rồi tải lại trang vẫn thấy đủ 24 tài khoản.

Giữ Spring Boot cho BE. Hai bộ source thực hiện là `klktaccouting-v2` và `klkt-accouting-web-v2`.

## Mua hàng nhập kho trong bản test

Màn `/#/mua-hang/nhap-kho`, API `/api/purchases` và schema `purchase` thuộc bản test. Các thao tác lưu nháp, gửi duyệt, trả lại, duyệt và ghi sổ đã được thử trên dữ liệu mô phỏng. Có thể tái hiện bằng [hướng dẫn chạy bản thử](../src/main/resources/db/README-purchase.md).

Database `qn_acc` trên PostgreSQL 18 tại `localhost:5433` hiện dùng các bảng chứng từ và procedure trong `public`. Schema `purchase` chỉ được tạo ở database demo. Việc hệ thống hiện hành có màn nhập vật tư và hóa đơn mua vào chưa đủ để kết luận quy trình thực tế giống bản test.

## Mục tiêu của đợt khảo sát

Xác định người dùng đang thực hiện công việc nào trên FE hiện hành, BE xử lý qua API nào, và mẫu UI/UX mới thay đổi bước nào. Kết quả dùng để chọn nghiệp vụ đầu tiên, xác định ranh giới mô-đun trong Spring Boot và viết ca nghiệm thu theo dữ liệu thực tế.

## Bốn mốc đã hoàn thành

| Mốc | Công việc | Bàn giao và điều kiện hoàn thành |
|---|---|---|
| 1 · Lập bản đồ hiện trạng | Đối chiếu menu và màn hình FE với API, service, bảng hoặc procedure trong `qn_acc` bằng tra cứu chỉ đọc. Bắt đầu từ đăng nhập, chọn đơn vị và năm, danh mục, nhập chứng từ. So với `Trusted_Book_Prototype.html`, `Trusted_Book_BOD.html` và `portal.xlsx`. | Bảng đối chiếu từng luồng, có đường dẫn source, màn hình tương ứng ở mẫu mới và điểm cần kế toán xác nhận. Đánh dấu riêng chức năng thử nghiệm. |
| 2 · Chọn nghiệp vụ đầu tiên | Từ bảng đối chiếu, đề xuất nghiệp vụ dựa trên nhu cầu sử dụng, phụ thuộc dữ liệu và khả năng đối soát. | Người phụ trách xác nhận nghiệp vụ, người dùng và kết quả cần đạt. |
| 3 · Đặc tả trước khi sửa | Lần theo một ví dụ của nghiệp vụ đã chọn. Mô tả thao tác trên FE, hợp đồng API, quyền theo đơn vị và cách BE dùng dữ liệu hiện có. | Spec nêu rõ phần giữ lại, phần thay đổi, ca nghiệm thu và tác động DB nếu có. Quyết định mô-đun BE và phạm vi chuyển đổi FE dựa trên spec này. |
| 4 · Triển khai và đối chiếu | Thực hiện trong hai source v2 theo spec đã thống nhất. | Chạy từ màn hình đến dữ liệu đầu ra. Đối chiếu kết quả với ví dụ nghiệp vụ ở mốc 3 và ghi nhận sai khác. |

## Nghiệm thu một lượt bằng tài khoản làm việc

| Bước | Thao tác | Kết quả cần thấy |
|---|---|---|
| 1 | [Mở bản local](http://localhost:9528/#/dm-tai-khoan), đăng nhập với MST và năm tài chính của đơn vị. | Màn **Danh mục tài khoản** hiện đúng MST. Ghi nhận tổng số tài khoản khi chưa nhập từ khóa. |
| 2 | Chọn một tài khoản con có chi tiết đối tượng. Tìm theo tên không dấu, rồi theo số hiệu. Nhập một chuỗi không có trong danh mục, sau đó xóa từ khóa. | Cả tên và mã đều tìm được tài khoản. Khi tìm trượt, màn hình hiện **Không tìm thấy tài khoản**. Xóa từ khóa khôi phục tổng số ban đầu. |
| 3 | Mở số hiệu vừa tìm, xem trạng thái, dư Nợ/Có và các đối tượng. Bấm vào cha rồi quay lại con trong hộp chi tiết. | Mã, tên và số dư khớp với dữ liệu của đơn vị. Mỗi lần chuyển tài khoản, danh sách đối tượng đi theo tài khoản đang mở. Mục **Số dư đầu kỳ theo danh mục** lấy từ bản ghi danh mục. |
| 4 | Đóng chi tiết, chọn **Quản lý tài khoản**, tìm đúng số hiệu vừa xem. Vào lại **Quản lý danh mục → Danh mục tài khoản** và tải lại trang. | Màn quản lý tìm thấy cùng mã và tên. Sau khi quay lại, MST và tổng số tài khoản vẫn đúng. |

## Backlog

- Xác nhận với kế toán ai được duyệt chứng từ, ai được ghi sổ, khi nào cấp số chứng từ và cách khóa kỳ.
- Chạy thử procedure ghi chứng từ trên database thử riêng để kiểm tra kết quả ghi, cấp số và xử lý lỗi.
