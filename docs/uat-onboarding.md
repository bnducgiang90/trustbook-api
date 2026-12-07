# Chạy onboarding và thanh toán TrustBook v2

Bản triển khai gồm frontend Vue trong `klkt-accouting-web-v2`, API Spring Boot và PostgreSQL trong `klktaccouting-v2`. Trang chủ công khai dẫn đến năm nhóm khách và bốn gói. Người đã đăng nhập mở **Gói dịch vụ và thanh toán** trong menu. Lượt duyệt này dùng số tiền thử, giấy ủy quyền thử và dữ liệu kế toán do bộ kiểm thử tạo.

## Vào bản UAT đã nạp trên máy

Mở [trang chủ TrustBook](http://127.0.0.1:9538/#/trang-chu) hoặc [bảng giá](http://127.0.0.1:9538/#/goi-dich-vu). Ứng dụng ghi trực tiếp vào database `qn_acc` tại `127.0.0.1:5433`. Các ví dụ dưới đây dùng MST và tài khoản thử trong cùng database với dữ liệu kế toán hiện có.

Tệp `%LOCALAPPDATA%\TrustBook\uat-5433\tai-khoan-uat.txt` chứa mật khẩu thử và danh sách vai trò. PO và người lập chọn **Đăng nhập bằng tài khoản kế toán**, dùng `account_e2e`, MST `9900000001`, năm 2026. Người duyệt Basic dùng `commerce_reviewer` cùng MST/năm. Các tài khoản có tên dạng email đăng nhập trực tiếp tại [Tài khoản mua dịch vụ](http://127.0.0.1:9538/#/tai-khoan-dich-vu).

| Người kiểm | Đơn vị hoặc đơn tham chiếu trên máy ngày 06/12/2026 | Kết quả để đối chiếu |
|---|---|---|
| Chủ hộ · Mini | Hộ Minh An, MST `9900001011`, đơn `TB361886` | Mở sổ thu chi và chọn tháng 11/2026. Thu 1.000.000, chi 150.000, chênh lệch 850.000 đồng. |
| Kế toán · Basic | Doanh nghiệp Minh An, MST `9900000001`, đơn 6 tháng `TB129457` | Đã thu 2.834.300 rồi bổ sung 10.000 thành 2.844.300 đồng. Hóa đơn thử `HD-UAT-1`. Tại kỳ 11/2026, phiếu mua chịu 22 triệu gồm 2 triệu thuế, đã thanh toán 5 triệu, còn phải trả 17 triệu, kho HH01 tăng 10. |
| Kế toán trưởng · Pro | Mẹ `9900001012`, công ty con A `9900001013`, B `9900001016`, đơn `TB131093` | Chủ không gian thấy lần lượt 0/1/0 phiếu mua đã ghi sổ. Tài khoản `pro-a@example.test` phụ trách công ty con A. Đối chiếu phiếu mua và chứng từ thanh toán tại A. |
| Đại lý · Partner | Khách A `9900001014`, khách B `9900001015`, đơn `TB125376` | `client-a@example.test` mở báo cáo tháng 11 của A, dòng 331 có 17 triệu và số chứng từ nguồn. `client-b@example.test` bị từ chối khi mở cùng liên kết. Dùng liên kết do lệnh `local-review.py` in ra. |
| PO · hết hạn | Chủ hộ `new-buyer@example.test`, MST `9900002011`, đơn 12 tháng `TB248356` | Vẫn xem được hồ sơ đơn và kỳ cũ tại Billing. Sổ hộ đã qua cửa sổ xuất thử 30 ngày. |
| PO · vai trò thanh toán | `billing@example.test`, `viewer@example.test` | Đăng nhập lần lượt để kiểm quyền quản lý thanh toán và quyền xem tại cùng không gian Basic. |

Các mã TB bên trên thuộc bộ dữ liệu hiện có. Khi dựng một database mới, lệnh `python tests/e2e/local-review.py` in mã thực tế và kiểm lại các ví dụ gốc. Nếu người nghiệm thu đã ghi thêm nghiệp vụ vào chính các sổ mẫu, các số kiểm cố định có thể thay đổi.

## Tạo đơn mới bằng nhà cung cấp giả lập

Chạy các lệnh bên dưới từ repo frontend `klkt-accouting-web-v2`.

1. Chọn giải pháp, gói và kỳ. Khi đăng ký bằng email thử, lấy thư mới nhất bằng `python tests/e2e/local_uat.py inbox ten@example.test`. Nhập mã trên màn hình đăng ký.
2. Ở bước khai bên mua, thử hộ `8000000001`, DN hoạt động `0000000001`, DN ngừng hoạt động `0000000002`, chi nhánh `0000000001-001`. Kiểm tên/địa chỉ, cảnh báo và nhập tay khi tra không thấy.
3. Tạo đơn và chọn **Thanh toán qua cổng**. Cổng giả lập HTTPS trên `127.0.0.1:9541` dùng chứng chỉ tự ký lưu trong thư mục UAT của người dùng. Ở lần mở đầu, trình duyệt có thể yêu cầu xác nhận chứng chỉ cho địa chỉ này. Có thể mô phỏng từ chối, đang xử lý rồi xác nhận thành công trên cùng đơn. Quay về Billing, bấm **Kiểm tra trạng thái**, mở **Tra cứu hóa đơn**. Thanh toán, email và hóa đơn đều được xử lý tại máy.
4. Để kiểm chuyển khoản, lấy mã TB của *đơn mới vừa tạo*. Chạy `python tests/e2e/local_uat.py transfer THU01 2834300 TBxxxxxx` rồi `python tests/e2e/local_uat.py transfer THU02 10000 TBxxxxxx` cho Basic 6 tháng. Dùng mã giao dịch nguồn mới cho lượt thử mới. Gửi lại cùng mã để kiểm chống cộng trùng.
5. Khi cần mở sổ mới, gửi yêu cầu từ giao diện. Dùng `python tests/e2e/local_uat.py approve-book UUID "Ủy quyền mẫu UAT"` với ID vừa hiển thị, rồi mở lại sổ. Bản thử lưu tham chiếu giấy ủy quyền.

Danh mục MST, thư xác thực, phiên và sự kiện cổng nằm trong schema `uat_provider`. Giao dịch đối soát thử và hóa đơn mẫu lần lượt nằm ở `commerce.receipt` và `commerce.invoice_request`. Khóa callback nằm trong cấu hình cục bộ của bộ chạy.

## Chạy lại trên máy

Sau khi khởi động lại Windows, bật PostgreSQL cổng 5433, mở PowerShell trong repo frontend và chạy hai dòng sau. Cửa sổ này giữ các dịch vụ hoạt động. Để dừng từ cửa sổ khác, chạy `python tests/e2e/local_uat.py stop`.

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-17'
python tests/e2e/local_uat.py serve
```

Lần đầu dựng trên máy khác cần PostgreSQL 18, JDK 17, Maven, Node, Chrome, Python với PyYAML, bcrypt, psycopg, cryptography và aiosmtpd. Sau khi build hai repo, chạy `python tests/e2e/local_uat.py init` từ frontend. Lần nhập đầu tiên cần bộ fixture đã dựng trong `trustbook_uat_local` và cấu hình local. Lệnh sao lưu `qn_acc`, kiểm tra trùng mã, nhập dữ liệu thử bằng một giao dịch và đánh dấu lần nhập. Các lần chạy sau áp dụng cập nhật cấu trúc trên `qn_acc`. Trên máy này aiosmtpd được cài vào `klktaccouting-v2/target/trustbook-local/lib`. Sau `mvn clean`, cài lại qua `python -m pip install "aiosmtpd>=1.4.6,<2"` nếu Python chưa có thư viện.

| Lệnh từ repo frontend | Phạm vi |
|---|---|
| `python tests/e2e/local-review.py` | Đọc mã đơn từ 5433 và kiểm lại số dư, tồn kho, sổ Mini, cấu trúc Pro, đúng người nhận báo cáo và quyền sau hết hạn qua API. |
| `node tests/e2e/local-checkout.cjs` | Tạo một khách và một đơn mới. Chrome đi từ trang chủ qua giải pháp và bảng giá, tra bốn MST, nhận mã qua SMTP, thanh toán qua cổng và mở hóa đơn thử. Email và mã đơn được in ở cuối lượt. Mật khẩu giống tệp tài khoản UAT. |
| `python tests/e2e/restore-drill.py --local-uat` | Sao lưu snapshot nhất quán của database thử, khôi phục vào cluster PostgreSQL tạm, so số dòng và dấu kiểm dữ liệu toàn bộ bảng. |

### Bằng chứng ngày 06/12/2026

Chrome đã đi từ trang chủ qua cả năm trang giải pháp trên màn hình rộng 390 px, chọn Basic, nhận email xác thực trong hộp thư local và tra bốn MST mẫu. Đơn Basic một tháng `TB342672` của `po-26e1012c@example.test` giữ các sự kiện cổng theo thứ tự `declined → processing → allocated`. Database ghi nhận 499.000 đồng và trạng thái hóa đơn `issued`. Từ Billing đã mở được bản thể hiện hóa đơn có đúng mã đơn. Tài khoản PO này dùng mật khẩu thử chung trong tệp tài khoản.

Khi đọc lại qua API, khách A xem được báo cáo có dòng 331 và hai tham chiếu phiếu nhập/thanh toán. Khách B nhận HTTP 403 khi mở báo cáo A. Kế toán phụ trách A cũng cần liên kết phát cho tài khoản của mình. Bản sao của database thử khôi phục được vào cluster tách biệt. Tất cả 78 bảng và dấu kiểm của 297 dòng khớp với snapshot tại thời điểm chạy.

| Đối chiếu với plan | Phần còn cần bằng chứng hoặc quyết định |
|---|---|
| T01–T08 · Chọn gói, tài khoản, giá và nhận tiền | PO duyệt nội dung/chính sách hỗ trợ, hợp đồng và giá thật. Kế toán xác nhận cách phân bổ tiền thừa, xử lý giao dịch muộn, thay đơn và cách nhận chứng từ nguồn từ nhà cung cấp đã chọn. |
| T09–T13 · Cấp quyền, hóa đơn, gia hạn, hạn mức | Cần diễn tập lỗi cấp quyền, đối chiếu đủ các mốc nhắc hạn, hạ gói vượt hạn mức và quy trình xử lý hóa đơn điều chỉnh. Việc phát hành, tra cứu và hợp đồng trong lượt này dùng dữ liệu thử. |
| T14–T21 · Nghiệp vụ, phân quyền, phục hồi | Đã có số đối chiếu cho Mini, Basic, pilot Pro, bàn giao báo cáo Partner và snapshot sau khôi phục. Kế toán kiểm lại trên giao diện theo đúng kỳ; PO chốt phạm vi mẫu hộ và hợp nhất có loại trừ. |
| T22–T24 · Bàn giao, hồi quy, thông báo | Cần ký bàn giao quyền tự quản, kiểm các biểu mẫu và chạy lại 16 luồng/67 bước theo workbook. Các số 15 đạt, 36 không đạt, 16 chưa kiểm chứng là lượt lịch sử, không dùng làm kết quả build này. |

## Chuẩn bị build và cơ sở dữ liệu

1. Build backend bằng Java 17 và `mvn package`. Tại frontend, đặt `NODE_OPTIONS=--openssl-legacy-provider`, chạy `npm run build:prod`.
2. Trên một cơ sở dữ liệu đã có schema kế toán v2, áp dụng `src/main/resources/db/portal-v2.sql`. Nếu schema `purchase` chưa được cài, áp dụng `purchase-workflow.sql` một lần. Tiếp theo áp dụng `purchase-ledger.sql` rồi `commerce.sql`. Tiến trình ứng dụng cần quyền đọc/ghi các bảng và sử dụng sequence. Các bản ghi cũ đã ghi sổ cần được kế toán đối chiếu riêng trước khi chọn cách xử lý phát sinh lịch sử.
3. Trên môi trường UAT dùng giá thử ở `klkt-accouting-web-v2/tests/e2e/commerce-fixture.sql` **thông qua bộ chạy database tạm**. Khi triển khai riêng, Business và Finance cung cấp các dòng `commerce.offer` gồm phiên bản, giá tháng VND, thuế theo điểm cơ bản, nhãn thuế, hạn mức, hợp đồng và tài khoản nhận tiền. Chỉ dòng được bật mới nhận đơn. Migration không tự công bố giá thử.
4. Từ frontend, chạy `python tests/e2e/run-portal.py --suite commerce`. Bộ chạy dùng PostgreSQL 18, Chrome, Python với PyYAML/bcrypt, bản build FE/BE và schema từ bản clone local qua kết nối chỉ đọc. Dữ liệu thử và giao dịch được ghi vào cluster tạm trên loopback. Chạy `python tests/e2e/run-portal.py` để thực hiện cả các bài hồi quy portal.
5. Khi cần giao máy cho PO và kế toán, dùng `python tests/e2e/run-portal.py --review`. Sau khi toàn bộ kịch bản đạt, tệp `klktaccouting-v2/target/portal-review-session.txt` chứa URL local và tài khoản tạm. Dừng bằng `--stop-review`. Giữ khóa tích hợp ngoài frontend.

## Một lượt chạy cho hai người nghiệm thu

| Người chạy | Thao tác | Điểm kiểm |
|---|---|---|
| PO | Mở bảng giá, chọn gói và kỳ. Tạo tài khoản mua dịch vụ qua email hoặc dùng tài khoản kế toán đang có. Chọn hoặc tạo không gian. | Sau đăng nhập còn đúng kỳ và gói. Đọc hợp đồng, kiểm bên mua, MST, địa chỉ, email và tổng tiền trước khi chấp thuận. |
| Kế toán thanh toán | Tại chi tiết đơn lấy mã TB, số tiền và bên nhận. So với giao dịch nguồn. Thử thiếu, thừa, lặp, mã dính chữ và đơn hủy. | Mã tách riêng mới được nhận diện. Tiền thiếu được phân bổ, thừa/đến muộn có hồ sơ đối soát. Sự kiện lặp không cộng kỳ. Đã trả đủ thì giữ trạng thái đã thu dù khởi tạo cần thử lại. |
| Chủ không gian | Gắn một đơn vị đang có quyền quản trị hoặc gửi **Mở sổ cho đơn vị mới**. Với sổ mới, vận hành xác minh ủy quyền, ghi tham chiếu chứng cứ rồi duyệt. | Đúng MST, tên, năm, loại hình và hạn mức. Bên mua đại lý và khách được phục vụ là hai hồ sơ riêng. |
| Chủ hộ | Mở sổ thu chi Mini, thu 1.000.000 và chi 150.000 cùng tháng. | Hai phiếu có ngày, người lập và mã riêng. Chênh lệch tháng 850.000 VND. |
| Người lập và người duyệt | Trong Basic, quản trị phân công thành viên và kỳ. Lập phiếu mua chịu 20.000.000, thuế mẫu 2.000.000. Gửi, trả lại, sửa, duyệt, ghi sổ. Trong tab **Công nợ** lập thanh toán ngân hàng 5.000.000. | Hai người độc lập. Kho tăng 10, phải trả còn 17.000.000, sổ tài khoản/đối chiếu khớp chứng từ. Dùng chứng từ mới để kiểm áp dụng migration ghi sổ. |
| Quản trị Pro | Gắn đơn vị mẹ và đơn vị con, hoặc chọn doanh nghiệp độc lập. Giao người làm việc ở từng đơn vị và xem số phiếu mua đã ghi sổ. | Đúng cấp trên, kỳ và người phụ trách. Hợp nhất có bút toán loại trừ cần phạm vi triển khai riêng. |
| Quản lý đại lý | Thêm hai khách, cấp lời mời có đúng email và đơn vị. Chọn email người nhận khi chia sẻ báo cáo đã lưu. | Người nhận mở được báo cáo của khách được giao. Thành viên nghiệp vụ không xem đơn/hóa đơn thuê bao qua Billing. |
| Người quản trị sổ | Mở phần xuất dữ liệu của đơn vị trong Gói dịch vụ. Thử mốc hết hạn và cửa sổ xuất đã cấu hình. | ZIP có các dòng JSON theo từng bảng với MST, chứng từ, sổ kho/sổ cái, hồ sơ nguồn, dữ liệu công nợ và sổ thu chi. Phạm vi bản xuất hiện tại nằm trong danh sách ở `BookExport.java`. |

## Các điểm kết nối vận hành

| Chức năng | Cấu hình và hợp đồng tích hợp |
|---|---|
| Xác thực email | Cấu hình SMTP bằng các biến `SPRING_MAIL_*` và `TRUSTBOOK_MAIL_FROM`; bật TLS theo máy chủ thư. Người mua nhận mã dùng một lần, hiệu lực 15 phút. Tài khoản kế toán hiện có tiếp tục dùng màn đăng nhập cũ. |
| Chuyển khoản / cổng báo tiền | Reconciler đã xác thực sự kiện nhà cung cấp gọi `POST /api/commerce/settlements` với `X-Settlement-Key` khớp `TRUSTBOOK_SETTLEMENT_KEY` (ít nhất 32 ký tự). Body gồm `source, reference, amount, memo, sourceAt`. Dùng mã giao dịch nguồn ổn định khi thử lại. Hàng chờ đối soát nằm ở `commerce.receipt`, trạng thái `review`. |
| Tra MST và tạo phiên cổng | Khai báo adapter phía máy chủ bằng `TRUSTBOOK_ADAPTER_URL`, `TRUSTBOOK_ADAPTER_TOKEN`, `TRUSTBOOK_GATEWAY_HOST`. Adapter nhận `GET /tax/{mst}` và trả `taxCode,name,address,status` (ngừng hoạt động dùng `ceased`), hoặc `POST /checkout` với ID đơn, số còn phải thu, mã tham chiếu và hạn. Trả `url` HTTPS thuộc host cổng đã cấu hình. Callback trả tiền đi qua reconciler của nguồn. |
| Hóa đơn dịch vụ | Dùng khóa riêng `TRUSTBOOK_INVOICE_KEY` và header `X-Invoice-Key`. `GET /api/commerce/invoice-feed` trả các đơn chờ/xử lý lỗi, tiền, thuế và mốc nguồn. Adapter phát hành theo quy tắc Finance đã duyệt, chống trùng bằng ID đơn. `PUT /api/commerce/invoice-feed/{id}` trả `state=issued,reference,issuedAt,lookupUrl` hoặc `state=error`. PO kiểm số/ký hiệu trên bản của nhà phát hành. |
| Xác minh mở sổ | Vận hành đối chiếu hồ sơ, danh tính và MST trước khi gọi `POST /api/commerce/book-reviews/{id}` bằng `X-Enrollment-Key` khớp `TRUSTBOOK_ENROLLMENT_KEY`, với `approve` và tham chiếu `evidence`. Sổ hiện hữu chuyển sang quy trình cấp quyền của quản trị sổ. |
| Gia hạn và hỗ trợ | Đơn gia hạn giữ gói, tính tháng lịch theo giờ Việt Nam. Thông báo hiển thị trong Billing. Cửa sổ đọc/xuất mặc định thử 30 ngày, cấu hình bằng `TRUSTBOOK_EXPORT_DAYS`. Yêu cầu đổi gói/đối soát/hoàn tiền/bàn giao vào `commerce.service_request`. Vận hành cần phân công người nhận và chốt chính sách trước mở bán. |

## Phạm vi cần kết luận trên môi trường tích hợp

Kế toán và PO cần xác nhận hợp đồng, thuế từng dịch vụ, tài khoản ngân hàng, chính sách tiền thừa, hóa đơn điều chỉnh, thời gian phục hồi và chính sách lưu dữ liệu. Cần kiểm nhà cung cấp MST, ngân hàng/cổng, SMTP và hóa đơn thật bằng thông tin sandbox được cấp. Bài E2E mới kiểm các chuỗi mua, kích hoạt và nghiệp vụ cụ thể ở trên. 67 bước cũ, 28 hạng mục trong workbook, kiểm sao lưu/khôi phục và mọi biểu mẫu kê khai vẫn cần ghi nhận theo từng build và từng gói.
