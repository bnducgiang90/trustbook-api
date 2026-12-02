# Trải nghiệm làm việc của kế toán trên TrustBook Cloud v2

**Đặc tả và kế hoạch đề xuất · 01/12/2026.** Một kế toán đại lý phải nhìn được mình đang làm cho doanh nghiệp nào, nhập liên tục một tập phiếu bằng bàn phím, dừng giữa chừng và mở lại đúng việc đang làm. Người mới phải thực hiện được cùng luồng bằng các nút có tên rõ ràng. Bản mẫu HTML là tham chiếu cho bố cục. Bài nhập chứng từ trên phần mềm WinForms đang dùng là tham chiếu cho tốc độ. [Phạm vi portal hiện hành](v2-portal.md)

## Một buổi làm việc điển hình

**Bản đã triển khai ngày 01/12/2026.** Các đường vào bảy loại phiếu mở trình nhập nháp mới. Các tab vật tư, hóa đơn và thông tin giao dịch được lưu cùng phiếu. Trên đơn vị gốc, liên kết **Mở màn nhập chứng từ cũ** mở luồng cũ riêng. Người dùng có thể thử ngay từ [Phiếu chi tiền mặt](http://localhost:9528/#/nhap/phieuchitienmat).

1. **Bắt đầu.** Từ Tổng quan, kế toán thấy tên doanh nghiệp, MST, năm và hai lối vào chính là **Lập chứng từ** và **Tiếp tục bản nháp**. Khi có nhiều nháp, danh sách ghi loại phiếu, ngày, diễn giải, tổng tiền và lúc lưu cuối để nhận ra phiếu.
2. **Nhập.** Chọn Phiếu chi, nhập ngày, người nhận, diễn giải rồi xuống dòng hạch toán đầu tiên. Kế toán gõ mã nếu nhớ, tìm theo tên nếu quên. Ngay cạnh số tiền luôn có đơn vị tiền. Sau mỗi dòng, tổng phiếu cập nhật tại chỗ.
3. **Lặp lại.** Chọn **Lưu nháp và nhập phiếu tiếp**. Khi lưu thành công, mở phiếu mới cùng loại, đơn vị, năm và ngày làm việc vừa dùng. Người nhận, tài khoản, số tiền, diễn giải và định danh phiếu được làm mới. Khi lưu lỗi, con trỏ và nội dung ở lại phiếu hiện tại.
4. **Kiểm tra.** Từ danh sách nháp hoặc sổ chứng từ, mở chi tiết rồi quay lại đúng bộ lọc, trang và dòng vừa xem. Nháp cá nhân và chứng từ trong sổ có tên trạng thái riêng. Từ ô tổng trên báo cáo, cho xem nguồn khi có ánh xạ, giữ nguyên đơn vị và kỳ.

## Đặc tả màn nhập

| Vùng | Cách dùng và điều kiện nghiệm thu |
|---|---|
| Đầu phiếu | Hiện loại chứng từ, tên đơn vị, MST, năm và trạng thái lưu. Nhãn **Ngày chứng từ**, **Người nhận**, **Diễn giải** vẫn đọc được sau khi điền. Phiếu mới đặt con trỏ tại trường đầu tiên cần nhập. Ngày mặc định phải thuộc kỳ đang làm việc hoặc để người dùng chọn. |
| Lưới hạch toán | Trên laptop 1366 × 768, kế toán nhìn thấy các cột nhập thường xuyên và tổng tiền. Hiển thị ô đang nhập bằng viền rõ, đánh số dòng, căn phải số tiền. Chi tiết theo đối tượng, kho, hóa đơn xuất hiện khi loại phiếu hoặc tài khoản cần đến. Giữ vị trí con trỏ khi hiện thêm cột. |
| Tra cứu | Cùng một cách tìm cho tài khoản, đối tác, kho và vật tư. Tìm theo mã hoặc tên có/không dấu, ưu tiên mã khớp nguyên vẹn. Mỗi kết quả hiện mã và tên, thêm MST hoặc đơn vị tính khi cần phân biệt. Chỉ tìm trong phạm vi đơn vị đang nhập. Gõ nhanh hai từ khóa liên tiếp thì kết quả thuộc từ khóa sau. |
| Cuối phiếu | Hiện tổng tiền, số dòng đã nhập và trạng thái lưu. Nút chính **Lưu nháp**, nút kế bên **Lưu nháp và nhập phiếu tiếp**. Lỗi ghi tại dòng và ô, ví dụ “Dòng 3 · TK Có 3311 chưa có trong danh mục của đơn vị”. Bấm thông báo để tới ô. Dòng trắng cuối lưới được bỏ qua khi tính tổng. |
| Màn hình nhỏ | Trên điện thoại 390 px, ưu tiên xem phiếu, tra danh mục và tiếp tục nháp. Khi sửa một dòng, mở các trường theo chiều dọc, có nút Trở về phiếu. Ở mức thu phóng 200%, người dùng vẫn tới được nút lưu và đọc được nội dung lỗi. |

### Quy ước bàn phím

| Khi đang ở | Phím | Hành vi |
|---|---|---|
| Một ô nhập | `Enter` / `Shift+Enter` | Tiến/lùi một ô có thể sửa theo thứ tự nhìn thấy. Ở ô cuối của dòng đã nhập, Enter tới dòng kế hoặc tạo đúng một dòng mới. Dòng cuối trắng giữ nguyên. Trong ô diễn giải nhiều dòng, Enter vẫn xuống dòng văn bản. |
| Trên phiếu | `Tab` / `Shift+Tab` | Đi theo thứ tự tự nhiên qua trường, nút và tab nghiệp vụ, ra được khỏi lưới theo cả hai chiều. Kích hoạt nút Thêm dòng đưa con trỏ vào ô đầu của dòng vừa thêm. |
| Ô mã | `F2` hoặc nút Tra cứu | Mở bảng chọn và đặt con trỏ vào ô tìm. Giữ phím Space để mở danh mục tại ô mã đang hỗ trợ. Trong ô diễn giải, Space nhập khoảng trắng. |
| Bảng chọn | `↑` / `↓`, `Enter`, `Esc` | Di chuyển kết quả, chọn hoặc hủy. Khi chọn, đi tới ô kế. Khi hủy, trả con trỏ và giá trị ban đầu về ô mở bảng chọn. Bấm chuột một lần cũng chọn được kết quả. |
| Phiếu có hỗ trợ nháp | `Ctrl+S` | Lưu nháp và ở lại phiếu. Bấm liên tiếp trong lúc lưu chỉ tạo một yêu cầu đang xử lý. Nút Lưu nháp cho kết quả tương đương. |
| Phiếu đang nhập | `Ctrl+Enter` | Lưu nháp và mở phiếu kế tiếp cùng loại và ngày. Khi lưu lỗi hoặc vừa gõ thêm trong lúc máy chủ phản hồi, giữ phiếu hiện tại. |

Phím tắt chỉ hoạt động trong màn đang nhập. Hộp thoại đang mở nhận phím trước lưới. Trong lúc bộ gõ tiếng Việt đang ghép chữ, Enter xác nhận chữ trước. Nút **Phím tắt** cạnh lưới cho phép tra các phím ngay tại màn hình. Trạng thái đang chọn, đã lưu và lỗi đều có chữ, nhãn đọc được bằng trình đọc màn hình và dấu hiệu ngoài màu sắc.

### Số tiền, ngày và sửa lỗi

- Cho nhập hoặc dán số theo quy ước Việt Nam. Ví dụ với ngoại tệ cho phép hai chữ số thập phân, `1.234,50` và `1234,5` cùng biểu diễn giá trị thập phân `1234.50`. Với trường tiền VND nguyên, `1.234` là 1.234 đồng. Khi gặp chuỗi mơ hồ hoặc số lẻ vượt độ chính xác của trường, giữ nguyên chuỗi, hiện ví dụ hợp lệ và yêu cầu sửa. Dữ liệu nháp đã lưu theo dạng `1234.50` vẫn mở đúng giá trị. Tính tổng bằng số thập phân chính xác.
- Cho nhập `dd/MM/yyyy` và tám chữ số ngày tháng năm. Ví dụ `01022026` hiển thị `01/02/2026`. Ngày `31/02/2026` được giữ tại ô để sửa. Phân biệt kỳ người dùng đang xem với ngày trên chứng từ.
- Cho lưu bản đang làm dở, kể cả thiếu TK Có. Đánh dấu dòng cần bổ sung khi mở lại. Chuỗi tiền chưa phân tích được được bảo toàn trong nháp, tổng có ghi rõ số dòng chưa tính. Thêm, sửa hoặc bỏ một dòng cập nhật lại tổng. Có thao tác **Hoàn tác bỏ dòng** trước khi rời phiếu.

### Lưu nháp và chuyển ngữ cảnh

| Tình huống | Kết quả người dùng phải thấy |
|---|---|
| Đang gõ, lưu, lưu xong | Lần lượt hiện **Có thay đổi**, **Đang lưu**, **Đã lưu lúc …**. Chỉ hiện giờ sau phản hồi máy chủ. Nếu người dùng gõ thêm khi phản hồi đang về, phần mới gõ vẫn ở trạng thái có thay đổi. |
| Đổi trang, mở nháp khác, tạo phiếu mới, đổi MST/năm hoặc đăng xuất trong ứng dụng | Khi có thay đổi, chọn **Lưu nháp và tiếp tục**, **Bỏ thay đổi**, **Ở lại**. Lưu thành công vào đúng ngữ cảnh cũ rồi mới chuyển. Làm mới hoặc đóng tab dùng cảnh báo gốc của trình duyệt khi còn thay đổi. |
| Mất mạng, hết phiên hoặc lưu trùng | Giữ dữ liệu trên form trong tab còn mở. Cho thử lưu lại sau khi có kết nối hoặc xác thực lại cùng người dùng. Dùng lại ID của cùng bản nháp. Nếu máy chủ đã nhận lần trước, đọc lại phiên bản và nội dung để đối chiếu trước khi thử ghi tiếp. |
| Hai tab sửa một bản | So phiên bản khi lưu. Khi có xung đột, giữ phần đang gõ, cho xem bản mới nhất và lưu thành một bản nháp khác nếu cần. |
| Quay lại ngày hôm sau | Mở đúng bản đã lưu theo người lập, MST và năm làm việc. Với nháp cũ thiếu thông tin năm, hiển thị ngày chứng từ và cho nhận diện khi mở. Nháp mở từ hóa đơn giữ liên kết tới hóa đơn nguồn. |

Form cũ hiện chạy theo đơn vị gốc. Khi portal đang ở MST khác, điểm vào form phải nêu rõ đơn vị áp dụng và cung cấp thao tác chuyển về đơn vị gốc hoặc mở bản nháp của MST đang chọn. Tên đơn vị trên đầu phiếu phải khớp phạm vi BE thực sự đọc và ghi.

## Kế hoạch triển khai

| Đợt | Công việc | Điều kiện hoàn thành |
|---|---|---|
| 1 · Đo hiện trạng và bảo vệ dữ liệu | Dùng một bộ chứng từ giả để đo bản v2 hiện tại và WinForms. Hoàn thiện lưu nháp dở, cảnh báo rời form và xử lý mất mạng, xung đột, đổi MST/năm. | Tạo, rời, mở lại nháp có ba dòng với một dòng chưa đủ thông tin. Chạy lại trường hợp hai tab và trường hợp yêu cầu lưu đã đến BE nhưng trình duyệt mất phản hồi. |
| 2 · Phiếu chi làm mẫu | Hoàn thiện nhập từ đầu phiếu qua lưới tới lưu nháp, tra mã, số tiền, ngày và phím tắt. Đưa toàn bộ trường của phiếu chi, kể cả chi tiết theo từng tab đang dùng, vào bản nháp có thể khôi phục. | Kế toán làm trọn bài 10 phiếu bên dưới. So lại từng trường sau khi mở nháp, gồm ngày, đối tượng, TK chi tiết và số tiền. |
| 3 · Phủ bảy loại phiếu | Từ phiếu chi, áp dụng cho phiếu thu, nhập vật tư, bán hàng thu tiền sau, chứng từ ngân hàng, chứng từ ghi sổ và lưu chuyển nội bộ. Dùng chung quy ước bàn phím. Thử từng tab đặc thù với kho, bên mua/bán, GTGT hoặc tài khoản ngân hàng. | Mỗi loại có ít nhất một mẫu nhiều dòng được lưu và mở lại, so từng trường và tổng. Bài nhập có gõ dấu, Tab ngược, chọn sai mã rồi sửa và thêm/bỏ dòng ở giữa. |
| 4 · Hoàn thiện luồng toàn portal | Nối Tổng quan, danh sách nháp, danh mục, sổ và chi tiết. Giữ bộ lọc khi quay lại. Thống nhất trạng thái đang tải, chưa có dữ liệu, bộ lọc không có kết quả và tải lỗi. Kiểm tra giao diện sáng/tối và các kích thước ở trên. | Người mới tìm được phiếu theo đơn vị, ngày và đối tác, mở chi tiết rồi về đúng dòng. Khi kỳ trống có nút đổi kỳ, khi lọc trống có nút xóa lọc, khi lỗi có nút thử lại giữ nguyên điều kiện. |

**Điểm sửa trong source.** Bảy loại phiếu dùng chung trình nhập Vue 2, lưới và bảng tra cứu. Từng loại khai báo các cột vật tư, hóa đơn và hạch toán cần dùng. Cấu trúc nháp phiên bản 2 giữ trường đang gõ và giá trị tiền đã phân tích. API Spring Boot kiểm tra ID, phiên bản và quyền theo đơn vị. Trình nhập đọc được cả nháp phiên bản trước và nháp đã liên kết với hóa đơn. Tất cả đường lưu trong bài thử chỉ ghi bản nháp. Phân quyền duyệt, cấp số, ghi sổ chính thức, khóa kỳ và thử procedure ghi thuộc backlog nghiệp vụ đã thống nhất. [Khai báo trường theo loại phiếu](../../klkt-accouting-web-v2/src/views/portal/voucher-fields.js) · [Đọc và lưu nháp](../../klkt-accouting-web-v2/src/views/portal/voucher-draft.js) · [Bảng chọn](../../klkt-accouting-web-v2/src/views/portal/VoucherLookup.vue) · [Màn nháp](../../klkt-accouting-web-v2/src/views/portal/Drafts.vue) · [API lưu](../src/main/java/org/klkt/klktaccouting/portal/WorkspaceController.java)

## Nghiệm thu một lượt

| Bài thử | Cách đo | Mục tiêu đề xuất |
|---|---|---|
| Kế toán quen WinForms nhập 10 phiếu chi, mỗi phiếu 3–5 dòng | Cùng người, bàn phím, máy và bộ dữ liệu QA tương đương. Cho làm quen một phiếu trước. Đổi thứ tự hai ứng dụng giữa người thử nếu có thể. Tính từ khi mở phiếu đầu tới khi lưu phiếu cuối ở trạng thái tương đương. Ghi tổng thời gian, số lần buộc dùng chuột, lỗi và số lần cần trợ giúp. | Hoàn tất bằng bàn phím, số liệu mở lại đúng từng phiếu. Mục tiêu thời gian trung vị của v2 bằng hoặc nhanh hơn WinForms. Khi thiếu phép đo WinForms, ghi kết quả tuyệt đối và để mở kết luận so sánh. |
| Người mới nhập phiếu đầu | Giao một phiếu mẫu, bắt đầu ở Tổng quan, cho phép dùng chuột và hướng dẫn ngay trên giao diện. Yêu cầu chọn đơn vị, điền hai dòng, lưu, mở lại và đọc tổng. | Hoàn thành độc lập trong 5 phút với tổng khớp phiếu mẫu. Ghi lại tên nút hoặc trường khiến người thử dừng. |
| Gián đoạn và chuyển đơn vị | Kiểm thử tự động trên QA với hai đơn vị, hai tab, mất phản hồi sau lưu và rời trang giữa lúc nhập. Đếm bản nháp và so nội dung trước/sau ở cả hai đơn vị. | Không mất nội dung đã xác nhận lưu, không nhân đôi bản nháp do thử lại, không chuyển dữ liệu sang MST khác. |
| Độ trễ khi thao tác | Trên laptop thử nghiệm, dùng danh mục QA 10.000 mã và phiếu 100 dòng. Đo từ sự kiện bàn phím tới lần vẽ hiển thị ô/kết quả, lấy phân vị 95 qua ít nhất 30 lần cho mỗi thao tác sau khi tải trang. | Chuyển ô trong 100 ms, trả gợi ý tra cứu trong 300 ms trên môi trường local. Ghi thêm cấu hình máy, trình duyệt và độ trễ API để tái kiểm tra. |

Trước khi sửa, Chrome ghi nhận con trỏ đứng yên sau khi thêm dòng, Enter chưa chuyển ô, Esc chưa đóng bảng chọn và rời nháp đang sửa chưa hỏi lưu. Màn nháp cũng từ chối số có phần lẻ nhập theo định dạng Việt Nam. Các tình huống này là đầu vào cho bài kiểm tra hồi quy. [Bộ kiểm thử portal](../../klkt-accouting-web-v2/tests/e2e/portal.cjs)

### Kết quả trên bản bàn giao

Bản FE production đã đóng gói thành công. 49/49 test FE đạt. Ba bộ Chrome đã chạy trên PostgreSQL tạm cho danh mục, nhập liệu và portal. Kịch bản portal kiểm tra lại 20 màn hình bảng, khôi phục bộ lọc và vị trí dòng khi quay về sổ, đồng thời xác nhận bản nháp của đơn vị được phân công chỉ xuất hiện trong đúng MST.

| Bài kiểm tra | Kết quả ngày 01/12/2026 |
|---|---|
| Mở, sửa và lưu bảy loại phiếu | Chrome mở lại các dòng hạch toán và nhiều dòng ở từng tab đặc thù. Đã thử ngày dạng tám chữ số, mở danh mục bằng F2/Space, chọn bằng Enter, thoát bằng Esc, nhập tiếp dòng cuối và quay lại phiếu đang nhập. |
| Khôi phục khi gián đoạn | Đã thử lưu nháp có số tiền chưa hợp lệ, mất phản hồi sau khi BE ghi, sửa đồng thời ở hai tab, xác thực lại cùng tài khoản và tiếp tục gõ trong lúc đang lưu. Đã đối chiếu kết quả qua BE và PostgreSQL riêng. |
| Nhập liên tục | Chrome nhập 10 phiếu chi × 3 dòng bằng bàn phím, dùng Ctrl+Enter để sang phiếu mới. Đọc lại đủ 10 phiếu và kiểm tra từng dòng có TK Nợ 111, TK Có 123, số tiền 1.250 đồng. |
| Độ trễ giao diện | AMD Ryzen 7 PRO 5850U, Chrome 157, khung nhìn 1366 × 768. Trên phiếu 100 dòng, p95 chuyển ô là 88 ms. Khi tìm trong 10.000 mã mẫu đã tải vào trình duyệt, p95 là 34 ms. Mỗi phép đo lấy 30 mẫu và đợi vẽ giao diện. Thời gian tải danh mục ban đầu qua mạng nằm ngoài phép đo này. |
| Nghiệm thu với người dùng | Còn hai số liệu cần người thật: thời gian người mới tự lập phiếu đầu tiên và thời gian của cùng kế toán trên v2 và WinForms. Dùng cùng bộ đề ở trên cho hai ứng dụng. |

Chạy lại bằng `python tests/e2e/run-portal.py --suite entry` từ thư mục FE sau khi build. Bộ kiểm thử ghi vào PostgreSQL tạm. [Kịch bản chứng từ](../../klkt-accouting-web-v2/tests/e2e/voucher-ux.cjs) · [Bài đo bàn phím và độ trễ](../../klkt-accouting-web-v2/tests/e2e/voucher-benchmark.cjs)
