# Đợt B: hoàn tiền và tài sản mua mới, bản trình duyệt

| | |
|---|---|
| Trạng thái | **Đã duyệt 23/12/2026** với cả tám đề xuất. Riêng H4 chờ kế toán, chưa viết mã phần đó. |
| Phát hành | **Đã triển khai · đã phát hành 24/12/2026 (+07) · Human nghiệm thu trên local** (`TASK-REL2`). Tài sản mua mới và hoàn tiền; BE `main` `90daf5f`, FE `main` `6b9953c`. H4 không làm trong bản này, chờ kế toán. Bằng chứng: [bảng tiến độ](../../v2-spec-ke-hoach-chung-tu-va-hoa-don.md). |
| Ngày, người lập | 23/12/2026 (+07), SA/TechLead (qn-3) |
| Người duyệt, ngày | Human, 23/12/2026 (+07). Nguyên văn: "Đồng ý merge PR #32, #17 rồi #31 vào feature/trustbook-commerce. Duyệt bản trình với cả tám đề xuất, gồm đếm Aiven chỉ đọc và sửa lỗi ghi đè tài sản đã ngừng dùng. Riêng H4 chờ mình hỏi kế toán rồi mới viết mã." |
| Mã việc | `FEAT-BA-1712` / `TASK-BA-1712-FIX-B` |
| Nền | BE `865f7bd`, FE `0ee241d` |
| Dựa trên | Thiết kế hoàn tiền (qn-36), đề xuất tài sản (qn-43), review độc lập bằng Opus 5.6 (qn-46) |

Review đồng ý hướng đi của cả hai bản nhưng yêu cầu bổ sung 11 điểm. Tệp này chốt cách xử lý từng điểm. Chỗ nào khác hai bản gốc thì theo tệp này.

## 1. Hoàn tiền cho đơn đã thu nhưng không kích hoạt được

### Cách làm việc

1. Vận hành đề nghị hoàn, ghi lý do. Số tiền do máy chủ lấy từ biên nhận, luôn hoàn đủ.
2. Người khác duyệt hoặc từ chối. Duyệt xong thì đơn đóng, yêu cầu hóa đơn đang chờ bị hủy, khách đặt được đơn mới nếu chưa quá hạn dùng thử.
3. Chuyển khoản ngoài hệ thống, nhập mã giao dịch. Đủ mọi khoản thì đơn hiện "Đã hoàn tiền".

### Bổ sung sau review

| Điểm | Quyết định của SA |
|---|---|
| A1-1. Hóa đơn phát hành xong đúng lúc đơn được hoàn | Vẫn lưu số hóa đơn và đánh dấu "cần điều chỉnh hoặc thay thế". Khi duyệt, khóa và đọc lại yêu cầu hóa đơn. Ba thủ tục ghi kết quả hóa đơn phải kiểm trạng thái trước khi ghi. |
| A1-2. Hai người cùng xác nhận hai khoản của một đơn | Bước xác nhận khóa không gian rồi tới đơn, sau đó mới đếm khoản còn lại. |
| A1-3. Đơn kích hoạt được trong lúc đề nghị hoàn còn chờ | Kích hoạt thành công thì tự đóng đề nghị, ghi lý do "Đơn đã kích hoạt". |
| A1-4. Tiền tới sau khi đơn đã hoàn, nhập tay | Ghi vào danh sách phải hoàn, loại "phần thừa", không mở lại đơn. Phiếu tiền ghi trước đó còn chờ duyệt cũng đi đường này. |
| A1-5. Dòng hoàn cũ | Dòng `open`, `done` là phần thừa. Dòng ở `proposed`, `refund_pending`, `refunded` là hoàn cả đơn. Đếm trên Aiven, chỉ đọc, trước khi áp. |
| A1-6. Mở lại đơn đã hoàn | Chặn ngay trong thủ tục bằng lỗi 409, để bản BE cũ khi quay lui cũng bị chặn. |
| A1-7. Mã hoàn, hai người khác nhau | Hệ thống tự sinh mã hoàn duy nhất. Thêm ràng buộc ở bảng: người duyệt khác người đề nghị. |

**Cần biết trước khi phát hành:** đơn nào đang kẹt vì đã hoàn phần thừa sẽ tự kích hoạt sau khi nâng cấp. Phải đếm trước và báo bạn danh sách.

**Chưa làm trong đợt này:** đếm số lần kích hoạt lỗi để tự chuyển vận hành sau ba lần (P09 ghi đạt một phần); hoàn đơn hẹn ngày khi chưa tới hạn; gửi thư cho khách; khách hoàn đơn đổi gói phải xin báo giá mới.

## 2. Tài sản mua mới

### Quy tắc

1. Nguyên giá, hao mòn và số lượng đầu kỳ trên thẻ chỉ dành cho tài sản có trước khi bắt đầu ghi sổ, nhập ở năm đầu, lúc chưa chốt số dư.
2. Tài sản mua mới: thẻ để trống các số này, giá trị vào bằng chứng từ Tăng tài sản.
3. Đã chốt số dư, hoặc đang ở năm sau năm đầu: thêm thẻ **mới** có số khác 0 thì từ chối 409, kèm câu hướng dẫn. Trống và 0 coi như nhau.
4. Năm đầu, chưa chốt: vẫn cho nhập, chỉ cảnh báo khi ngày lập thẻ sau ngày bắt đầu ghi sổ.

### Bổ sung sau review

| Điểm | Quyết định của SA |
|---|---|
| A2-1. Bỏ sót tài sản đầu kỳ khi đơn vị đã chốt nhiều năm | Phép chặn trên thẻ tài sản chỉ xét việc chốt của năm đầu. Mở lại năm đầu là nhập được. |
| A2-2. Đã ghi mua tài sản bằng loại chứng từ khác | Sửa bằng cách thay chứng từ cũ bằng Tăng tài sản. Kỳ đã khóa thì phải mở kỳ. Câu hướng dẫn nói rõ. |
| A2-2. Tài sản nhận về đã có hao mòn (điều chuyển, sáp nhập) | Giới hạn đã biết, chưa hỗ trợ trong đợt này. |
| A2-3. Màn "Tài sản & chi phí trả trước" chỉ hiện số trên thẻ | Đổi tên cột thành "Nguyên giá đầu kỳ", "Hao mòn đầu kỳ". Cộng thêm phát sinh là việc riêng. |
| A2-4. Trái với SPEC thêm năm | Sửa SPEC trước (mục 5.1, Q7, FY20, FY36, FY38), rồi mới sửa mã. |
| Thẻ cũ còn trống số lượng | Vẫn điền được, không chặn. |
| Ô "Giá trị còn lại" | Khóa cùng ba ô kia. |
| L1 của QA. Thêm tài sản trùng khóa với tài sản đã ngừng dùng thì ghi đè dòng cũ | Từ chối 409: "Mã này thuộc tài sản đã ngừng dùng. Chọn mã khác hoặc mở lại tài sản cũ." Không đổi dòng cũ. |
| B-3 của review. Danh sách tài sản từ trang 2 có thể lặp hoặc sót | Thêm thứ tự sắp xếp ổn định. |

## 3. Thứ tự làm sau khi duyệt

1. Đếm trên Aiven, chỉ đọc: đơn kẹt vì hoàn phần thừa, dòng hoàn theo trạng thái; tài sản vừa có nguyên giá vừa có chứng từ tăng, tách nhóm giá trị tăng bằng đúng nguyên giá; tài sản có nguyên giá, ngày lập thẻ sau ngày bắt đầu ghi sổ mà không có chứng từ tăng.
2. Sửa SPEC, ghi quyết định vào Git.
3. BE làm tài sản và hoàn tiền trong hai PR riêng. FE làm sau khi API ổn định.
4. QA và review bằng Opus 5.6, tối đa hai vòng. Tiền và quyền duyệt là vùng nhạy cảm, nên ca kiểm có thử sai quyền và chạy đồng thời.
5. Trình bạn kết quả trước khi merge. Migration lên Aiven xin duyệt riêng.
6. Trước khi áp migration của PR #32: chạy câu kiểm chỉ đọc B-1 trong báo cáo review, kết quả phải là 1. Khác 1 thì dừng, chưa áp tệp nào.

## 4. Quyết định của bạn, 23/12/2026: theo cột Đề xuất, trừ H4 còn chờ

| # | Câu hỏi | Đề xuất |
|---|---|---|
| H1 | Đơn quá hạn dùng thử: kích hoạt bù hay chỉ hoàn? | Chỉ hoàn |
| H2 | Có hoàn một phần không? | Không |
| H3 | Khách đặt đơn mới được khi nào? | Ngay khi duyệt hoàn |
| H4 | Đơn đã xuất hóa đơn có được hoàn không? | Có, bắt buộc ghi số hóa đơn điều chỉnh hoặc thay thế. **Chờ kế toán.** Trong lúc chờ, đơn đã xuất hóa đơn bị từ chối hoàn, kèm câu báo rõ. |
| T1 | Tài sản mua mới chỉ vào sổ bằng chứng từ Tăng tài sản? | Đồng ý |
| T2 | Chặn cả ở năm sau dù chưa chốt, tức đổi điểm đã duyệt của chức năng thêm năm? | Đổi |
| T3 | Mua trong năm đầu khi chưa chốt: chặn hay cảnh báo? | Cảnh báo |
| T4 | Cho đếm trên Aiven, chỉ đọc, như bước 1 mục 3? | Đồng ý |
