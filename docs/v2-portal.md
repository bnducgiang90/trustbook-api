# TrustBook Cloud v2 · Kế hoạch toàn portal

Đích bàn giao là một lần nghiệm thu qua trình duyệt với MST và năm tài chính của người dùng. Mẫu giao diện là [Trusted Book Prototype](<../../accounting portal-20261130T070535Z-1-001/accounting portal/Trusted_Book_Prototype.html>). [Plan đợt đầu](v2-spec-plan.md) ghi kết quả riêng của danh mục tài khoản.

Đợt cải thiện nhập liệu tiếp theo dùng Phiếu chi làm mẫu, có quy ước bàn phím, bảo vệ nháp và bài đo với WinForms. [Đặc tả UX và kế hoạch triển khai](v2-ux-nhap-lieu.md)

| Thứ tự | Phạm vi | Điều kiện kiểm tra |
|---|---|---|
| 1 | Khung điều hướng, Tổng quan, Đơn vị | Thấy ngữ cảnh MST, kỳ và chỉ tiêu truy về dữ liệu của đơn vị. |
| 2 | Đối tác, tài khoản, kho, vật tư, tài sản, chi phí trả trước, ngoại tệ | Tìm được mã, xem chi tiết, số dư trên bảng và mở được các form quản lý hiện hành. Phân biệt vai trò khách hàng và nhà cung cấp. |
| 3 | Sổ chứng từ, chi tiết hạch toán, hóa đơn, sổ tài khoản | Lọc thời gian, mở từng chứng từ, đối chiếu Nợ/Có và mở các form nhập có sẵn. |
| 4 | Báo cáo, đối chiếu, xuất dữ liệu | Truy về đúng nguồn phát sinh, xuất đúng kỳ và chỉ ra biểu mẫu nào cần công thức hoặc nguồn bổ sung. |
| 5 | Lịch báo cáo, chia sẻ, đồng bộ hóa đơn, quản trị và kết nối | Xác định thao tác chạy được với dữ liệu local và thao tác cần dịch vụ, cấu hình hoặc quyền bên ngoài. |
| 6 | Kiểm thử bàn giao | Đóng gói BE và FE, kiểm thử các route có xác thực, dữ liệu rỗng, kỳ và đơn vị, phân trang, chi tiết và tải lại trang. |

API đọc lấy MST từ phiên Spring Security. Màn hình sử dụng dữ liệu của PostgreSQL qua BE. Chỉ số chưa có nguồn phải ghi rõ trên giao diện. Luồng cấp số, duyệt, ghi sổ chính thức, khóa kỳ và thử procedure ghi vẫn thuộc backlog đã thống nhất.

## Đối chiếu phần triển khai

| Khu vực của prototype | Có thể dùng trên v2 | Phạm vi dữ liệu |
|---|---|---|
| Khung làm việc, Tổng quan | Menu theo nghiệp vụ, chọn đơn vị và năm, chế độ sáng/tối, chuyển ngôn ngữ menu, truy về chứng từ, đồ thị doanh thu và giá vốn, lịch cần xử lý, báo cáo đã lưu. | Doanh thu và giá vốn lấy phát sinh TK 511/632, loại bút toán đối ứng 911. Thẻ dư Có NCC lấy từ danh mục, thẻ tồn đầu năm lấy giá trị trên thẻ vật tư theo năm. |
| Đơn vị, người dùng và quản trị | Người được phân công có thể chuyển MST trong portal. Quản trị có thể tạo người dùng, cấp và thu hồi quyền portal. Người có quyền mở đơn vị có thể tạo đơn vị và năm tài chính đầu tiên. | BE kiểm tra quyền của đơn vị ở mỗi request chuyển MST. Các form nghiệp vụ cũ dùng đơn vị gốc. Quyền quản trị cần bản ghi cấp quyền từ quản trị hệ thống. |
| Tài khoản, đối tác | Danh sách/cây tài khoản, cảnh báo chênh lệch đầu kỳ, xem cha/con, dư Nợ/Có và sổ theo mã. Hồ sơ KH và NCC duy nhất có cùng mã đối tác được xem chung, với hai cặp số dư riêng. | Thao tác xem chung giữ hai hồ sơ nguồn. Mã trống hoặc trùng trong một vai trò được trình bày riêng. |
| Kho, vật tư, tài sản và ngoại tệ | Danh mục, sổ giao dịch vật tư, nhập–xuất–tồn theo kỳ, tài sản và chi phí trả trước, tăng giảm, khấu hao/phân bổ, tỷ giá giao dịch và tài khoản ngân hàng. | Sổ đọc các bảng chi tiết và phát sinh hiện có. Tồn đầu kỳ cần số đầu năm của vật tư tại kho. Danh mục có đường mở form bảo trì hiện hành. |
| Sổ chứng từ | Tìm kiếm, lọc ngày, xem hạch toán, in, xuất CSV, lập và lưu nháp. Bảy loại phiếu hiện hành mở từ **Nhập chứng từ**. | Bản nháp theo người lập và MST, lưu riêng với chứng từ kế toán. |
| Hóa đơn và tích hợp | Bảng kê mua/bán từ chứng từ, nhận XML, chống nhận trùng, lịch sử nhận, tạo lại cùng một bản nháp từ một hóa đơn. API cho hệ thống bên ngoài đẩy hóa đơn bằng khóa riêng có hạn dùng và có thể thu hồi. | Tiếp nhận vào hộp thư. Cần cấu hình nhà cung cấp để đồng bộ trực tuyến. Lần thử dùng XML và client API local. |
| Sổ cái và đối chiếu | Lọc kỳ, mở tài khoản, truy dòng hạch toán, bảng tổng hợp, cân đối tài khoản, phát sinh công nợ và so sánh sổ với chứng từ. Có thể lưu kết quả đối chiếu. | Dư đầu kỳ cần ngày nhập số dư của đơn vị. Khi thiếu mốc hoặc số dư, màn hình hiện dấu —. |
| Báo cáo và chia sẻ | 21 biểu mẫu từ HTML, gồm DN, DNN, hợp nhất và thuế. Lập bản làm việc, lấy chỉ tiêu từ sổ, nhập bổ sung, lưu, in/PDF, tạo liên kết nội bộ có hạn và thu hồi. | Tự lấy các chỉ tiêu có ánh xạ từ số dư, phát sinh và bảng kê GTGT. Hợp nhất, thuế TNCN, tài nguyên và các dòng thiếu nguồn cần số liệu bổ sung. Biểu mẫu phục vụ soạn thảo và đối chiếu. |
| Lịch, kết nối và nguyên tắc hạch toán | Lập lịch, đánh dấu hoàn thành, ghi đầu mối nhà cung cấp, lưu nguyên tắc làm việc và xem lịch sử. | Lịch và ghi chú thuộc tài khoản và MST. Khóa nhận hóa đơn do quản trị đơn vị quản lý. |

### Dữ liệu và quyết định triển khai

Các bảng kế toán tiếp tục ở schema `public`. Migration bổ sung schema `portal_v2` cho bản nháp, báo cáo, lịch, hộp thư hóa đơn, liên kết, quyền đơn vị và khóa tích hợp. Khóa tích hợp được lưu dưới dạng băm. Mã MST người dùng chọn trên giao diện được kiểm tra ở BE. [Migration](../src/main/resources/db/portal-v2.sql)

Màn mới dùng Vue 2 và Element UI chung với bộ nhập liệu hiện hành. Mẫu HTML cung cấp cấu trúc menu, bố cục và định nghĩa biểu mẫu. Các con số trên Tổng quan phản ánh nguồn có thật trên database. Chỉ tiêu chưa xác định được cách tính được để trống để kế toán bổ sung. Quản trị có thể chọn loại hình Mini/Basic/Pro/Partner trong màn đơn vị để đổi các lối tắt theo công việc. Quyền truy cập dữ liệu do BE kiểm tra riêng theo MST. Ký/nộp tờ khai và đồng bộ với dịch vụ hóa đơn bên ngoài cần cấu hình và kiểm thử với nhà cung cấp.

**Hợp đồng tiếp nhận hóa đơn.** Nhà cung cấp gửi JSON đến `POST /api/integrations/invoices` với tiêu đề `Authorization: Bearer <khóa tiếp nhận>`. Các trường định danh là `seller`, `buyer`, `series`, `form`, `number`. Ngày hóa đơn `date` dùng định dạng YYYY-MM-DD. Tiền tệ là `currency`, các số tiền là `net`, `tax`, `gross`, tên đối tác là `partner`. Một trong hai MST phải trùng với MST sở hữu khóa. Kết quả `created` cho biết hóa đơn mới hay đã tiếp nhận trước đó. [API](../src/main/java/org/klkt/klktaccouting/portal/InvoiceConnections.java)

## Nghiệm thu một lượt

Ngày 01/12/2026, bản bàn giao đạt 8/8 test BE và 37/37 test FE. Hai kịch bản Chrome chạy với bản FE production, JAR đã đóng gói và PostgreSQL riêng. Kịch bản đầu đối chiếu danh mục tài khoản. Kịch bản thứ hai đi qua 20 màn hình bảng và thử lưu nháp, đối chiếu, lập và chia sẻ báo cáo, nhận hóa đơn, quản trị đơn vị và hiển thị trên điện thoại. Trên bản nối `qn_acc`, đã kiểm tra màn đăng nhập qua cổng 9528 và các API yêu cầu xác thực qua cổng 8081. Kết quả đối chiếu số liệu nghiệp vụ trên MST thực do kế toán xác nhận khi nghiệm thu.

1. Mở [Tổng quan local](http://localhost:9528/#/dashboard), đăng nhập và xác nhận MST/năm. Trong **Đơn vị kế toán**, kiểm tra danh sách đơn vị được cấp quyền. Người có một đơn vị thấy đơn vị của mình.
2. Mở **Quản lý danh mục → Danh mục tài khoản**, thử tìm không dấu, bật cây, mở một tài khoản, xem cha/con và chọn **Mở sổ tài khoản**. Thử đổi khoảng ngày và **Xuất CSV**. Xem cả trường hợp chưa có phát sinh.
3. Mở **Đối tác**, **Tài sản & chi phí trả trước** và **Nhập – xuất – tồn**. So mã, vai trò, số dư và kho với dữ liệu của MST đã chọn.
4. Vào **Sổ chứng từ**, mở **Chi tiết → Xem hạch toán**, thử lọc theo kỳ. Để thử ghi mà không tác động sổ kế toán, chọn **Chứng từ nháp**, lập hai tài khoản và số tiền, lưu rồi tải lại trang.
5. Vào **Báo cáo tài chính**, chọn B02-DNN và **Lập bản làm việc**. So chỉ tiêu với **Đối chiếu nguồn**, lưu, rồi mở **Xuất báo cáo & chia sẻ**. Tạo liên kết, mở bản chụp, in và thu hồi.
6. Trên **Nhận hóa đơn XML**, chọn tệp có MST bên mua hoặc bán trùng đơn vị. Nhận hai lần, kiểm tra hộp thư có một hóa đơn và hai lần xử lý. Chọn hóa đơn để mở bản nháp, kiểm tra số, ký hiệu và số tiền. Người quản trị có thể thử API nhận hóa đơn qua **Thông tin kết nối**.
7. Trên **Đối chiếu sổ và chứng từ**, lưu kết quả rồi kiểm tra **Lịch sử đối chiếu**. Thêm một lịch báo cáo, quay lại Tổng quan và kiểm tra lịch hiển thị. Dùng môi trường QA riêng khi muốn thử tạo người dùng, đơn vị và chuyển MST.

## Chạy lại kiểm thử

Tại BE chạy `mvn package` với Java 17. Tại FE chạy `npm run test:unit -- --runInBand` và `npm run build:prod`. Với Node 22, đặt `NODE_OPTIONS=--openssl-legacy-provider`. Từ thư mục FE chạy `python tests/e2e/run-portal.py`. Script dùng Python với PyYAML, bcrypt, PostgreSQL 18 CLI và Chrome. Nó đọc cấu trúc bảng cùng hai procedure tra cứu từ bản clone ở chế độ chỉ đọc, tạo cluster tạm, nạp dữ liệu giả, chạy bản production rồi dừng các tiến trình thử. [Bộ chạy](../../klkt-accouting-web-v2/tests/e2e/run-portal.py) · [Kịch bản Chrome](../../klkt-accouting-web-v2/tests/e2e/portal.cjs)

Dùng tùy chọn `--review` để giữ môi trường QA trên loopback tối đa 24 giờ sau khi test đạt. Địa chỉ và thông tin đăng nhập tạm nằm trong `klktaccouting-v2/target/portal-review-session.txt`. Dừng sớm bằng `python tests/e2e/run-portal.py --stop-review`.
