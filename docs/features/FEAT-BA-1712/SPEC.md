# TrustBook Cloud · Đặc tả tích hợp BA 17/12/2026

| Thuộc tính | Giá trị |
|---|---|
| Feature / Task | `FEAT-BA-1712` · `TASK-BA-1712-SPEC` |
| Trạng thái | **DRAFT · chưa qua Human Gate 1**. PO đã chọn ưu tiên BA 17/12 khi xung đột; không đồng nghĩa duyệt bản đặc tả này. |
| Cập nhật / phụ trách | 20/12/2026 · Codex (PO/BA duy nhất của đợt) |
| Git nền | Root `d9fffc670eba06f5c92cf5020724607b9a92a879`; BE `195a73126bc7f0dfbc18b86f2c4b6b5cb6037a3c`; FE chỉ đọc `276fad678738365e5f8c5f7b016e9e96f7edffa1`; BE/FE cùng nền `feature/trustbook-commerce`. |
| Kế thừa | `FEAT-VOUCHER-ENTRY-01` Rev 2 APPROVED tại `4e4d467`; `FEAT-PARTNER-MERGE-01` Rev 1.1 APPROVED tại `32484c5`. Hai commit là tổ tiên BE nền. Không sửa các SPEC đó. |
| Bằng chứng / bước tiếp | Đã đối chiếu Git và nguồn cục bộ bên dưới, chưa chạy test/UAT. PLAN riêng do người giao việc viết; triển khai và nghiệm thu BA-1712 chưa bắt đầu. PO xem lại các điểm đề xuất và quyết định tại Gate 1. |

## 1. Nguồn, thẩm quyền và quyết định

Đường dẫn nguồn tính từ `D:/Personal/Projects/2025/qn/docs/input/`. Các mã ngắn bên dưới là dấu vết nội dung (tiền tố SHA-256), không phải commit.

| Mã | Nguồn và phạm vi sử dụng |
|---|---|
| S17-C | `2026-12-17/2026.12.16-Chung-Sua nhap chung tu-AChung-Confirm-res.docx` · `11E6642022EB`: §6, một form/TAB theo loại, đối chiếu trước lưu, mở lại có quyền và log. Sáu đoạn bổ sung so với S14 gồm cả ý kiến loại hình và giới hạn trial. |
| S17-M | `2026-12-17/Thiết kế gói dùng thử TrustBook Cloud.docx` · `197A381228B0`: quy tắc chung, bốn gói, hành trình, hết hạn, chống lạm dụng, chỉ số, V01–V17. |
| S17-Z | `2026-12-17/PLAN.md` · `721008A7802C`: bổ sung quyết định và minh họa Z01–Z20; “xong” là trạng thái nguồn prototype, không là nghiệm thu sản phẩm. |
| S17-H | `2026-12-17/Trusted_Book_Prototype.html` và `Trusted_Book_Prototype.html` cũ có cùng hash `55A5E2EFF454…`; đọc markup, không dùng làm bằng chứng hành vi (thiếu 9 assets JS/CSS). |
| S14 | `2026.12.14-Chung-Sua nhap chung tu-AChung-Confirm_Res.docx` · `1E2A41E0F5F0`: nghiệp vụ nền không bị thay; xem A–H và AC đã duyệt tại `4e4d467`. |
| S15 | `Phân rã scope 15-12-2026.md` · `5D5207C14663`: #5/#11/#19/#20/#21b, GD10–15, TT9–14, DB9–14, tách đợt đối tác và kho. |
| R | `D:/Personal/Projects/fip-ai-factory/ao-data/artifacts/qn-3/SPEC-PLAN-BA-2026-12-17.md` · R2.1, SHA-256 `7028F1AEFBFA1AF5FFF12B130022C7D53C8F71224DE555BCED65322C525E2FF8` đã đối chiếu. Nguồn tham khảo chưa duyệt, không tự nâng thiết kế thành yêu cầu. |

| Quyết định | Áp dụng trong DRAFT |
|---|---|
| Q01 · PO chọn BA 17/12 | Trial lấy S17-M, S17-Z theo phạm vi; phần chứng từ nhận bổ sung S17-C nếu tương thích, còn lại kế thừa S14/S15 và SPEC nền. Git xác nhận hiện trạng, không thay thế yêu cầu mới. Prototype chỉ minh họa; R chỉ làm rõ đề xuất. |
| Q02 · Mô hình sản phẩm | Giữ Mini/Basic/Pro/Partner, ưu tiên Basic. Không suy từ gói ra chế độ kế toán, không cam kết tương thích TT133; không mở phân nhóm màn 18/3/3 của §6.1 ở đợt này. Mini là sổ thu chi, không ép vào form kế toán DN. |
| Q03 · Trial | 14 ngày theo gói, được in/xuất có dấu và 30 ngày đọc/xuất khi hết hạn; không trần 100 chứng từ, không giới hạn nhập 6 tháng, không cấm Excel như ý kiến S17-C. Không ưu đãi riêng; giữ 5%/10% chu kỳ 6/12 tháng. |
| Q04 · Lưu giữ | S17-M mô tả xóa thật và cảnh báo trước 5 ngày; Z05 chỉ lưu trữ mô phỏng. Phạm vi này chỉ khóa truy cập và giữ dữ liệu, không xóa thật; thông báo nói rõ ngày mất truy cập. Xóa thật, OTP thật, email trial thật và CRM ngoài phạm vi, cần duyệt riêng. |
| Q05 · Bảo toàn | #11 giữ trọn bản đã duyệt; chỉ nêu hồi quy. Không gộp phát hành/chuyển dữ liệu #11 và #19; giá vốn chính thức phụ thuộc danh mục và tồn đầu được đối soát. #5 không đổi bút toán, không tái cấp số bằng lập phiếu mới. |

### Gap ở đúng revision

| Phạm vi | BE/FE nền đã có hoặc bằng chứng đọc được | Khoảng cách |
|---|---|---|
| B4 Rev 3 | Rev 2 và luồng nháp/duyệt: C196 → `portal_v2.work_save_v1`; C189/C192 và `portal_v2.review_decide_v1`; FE `Drafts.vue`, `VoucherReviews.vue`, `nhapchungtu/index.vue`. C003 Mua hàng là luồng riêng. | Không coi đối chiếu phân bổ theo từng vai trò/đích, cờ TAB và mở lại phiên bản đã ký có audit là đã có đủ chỉ vì có lưu/duyệt. |
| #11 | BE merge `195a731` (#12), FE merge `276fad6` (#8); SPEC `32484c5` và các luồng danh mục/tra đối tác đã kế thừa. | Cần đối soát, role DB ứng dụng, review độc lập và kiểm dữ liệu chung có sẵn; merge không chứng minh nghiệm thu. |
| #19 | `tbldmvattu_hanghoa` theo DB11; đường danh mục C146/C148/C149, FE nhập TAB vật tư. | Tách thẻ dùng nhiều kho khỏi tồn đầu theo kho/năm/TK; thêm nhanh có quyền và đường đọc lịch sử. |
| #20/#21b | `portal-catalog-v1.sql` có cờ `tinh_gia_von`; S15 DB12/GD15 ghi báo cáo nền theo lượng. | Cờ không chứng minh phương pháp; thiếu đặc tả giá tạm/chính thức theo TK, chuỗi điều chuyển, đối soát giá trị/chốt kỳ. |
| #5 | Rev 2 C1–C6/`voucher_counter` giải quyết cấp số; STT tách số phiếu. | Không đồng nhất cấp số với đổi số hàng loạt có xem trước, duyệt, lịch sử và khóa. |
| Trial | C105/C111, `commerce-signup-v1.sql` có 14 ngày nhưng gán `unit_limit=1, seat_limit=2`; cơ chế checkout, settlement, mở sổ và cờ `trial` đã có. | Bốn hạn mức đúng gói, định danh, đổi/gia hạn một lượt, quyền theo E/A, mẫu cách ly, dấu xuyên đường tải và kích hoạt bù. Không coi JS prototype là mã FE nền. |

## 2. B4 Rev 3 · FEAT-VOUCHER-ENTRY-01

Giữ A1–A8, quyền đếm/lọc, C1–C6, E2, F3, G3–G12 và các AC Rev 2 không bị thay rõ tại đây. Người lập dùng một màn nhập trực tiếp, luôn thấy thông tin chung + Hạch toán; loại lấy từ khóa nghiệp vụ máy chủ, không suy từ nhãn PN trùng. Các TAB bổ sung: PT xuất + HĐ bán; PC nhập + HĐ mua; NH HĐ mua + tìm UNC Mua hàng; PN mua chưa trả dùng màn Mua hàng; BH xuất + HĐ bán; PN nhập vật tư/công cụ nhập + HĐ mua; LC nhập/xuất không bật tài sản; TT thẻ tài sản + HĐ mua; GT thẻ tài sản + HĐ bán; GS giữ ngoại lệ HĐ mua; PX xuất + HĐ bán; KH thẻ tài sản. TAB cũ còn dữ liệu phải hiện cảnh báo để xử lý, không mất khi lưu lại; không thêm dữ liệu vào TAB trái loại. Đổi loại khi chưa cấp số phải xác nhận ảnh hưởng; đã cấp số không đổi loại/năm.

Đối chiếu Hạch toán ↔ hóa đơn, kho, công nợ và tài sản ở mọi đường lưu, gửi, duyệt, ký, ghi sổ, kể cả phím tắt, Mua hàng và đơn vị ghi trực tiếp. Thiếu phần đang nhập có thể giữ nháp; **đề xuất P01**: nếu xác định hai vế đã đủ nhưng sai thì chặn ngay khi lưu, không cấp số; sai định dạng, sai phạm vi/phiên bản hoặc liên kết vô hiệu bị từ chối. Khi chuyển bước BE tính lại trên dữ liệu bị khóa; thiếu bắt buộc thì chặn, ngoại trừ các cảnh báo được Rev 2 cho phép. Lỗi phải nêu TAB, dòng hiện tại, trường, đích, tiền tệ, kỳ vọng, thực tế và chênh lệch, giữ nội dung sửa; không để lệch +/− triệt tiêu.

**Đề xuất P02 (CT08):** quan hệ một dòng nguồn đến nhiều đích ổn định theo phiên bản, mỗi phần có vai trò, bên, TK, đối tượng, tiền gốc/quy đổi. Kiểm cả hai chiều: đúng đích, không trùng/mồ côi, tổng phần của từng vai trò khớp nguồn; tổng theo từng đích khớp hạch toán. Hai TAB mô tả cùng một giá trị đối chiếu độc lập, không cộng hai lần. Ánh xạ số dòng cũ chỉ khi duy nhất; liên kết mơ hồ phải xử lý trước gửi. Tính riêng gốc và quy đổi theo số thập phân, HALF_UP (VND 0; ngoại tệ theo chứng từ, mặc định 2). Chia theo cơ sở chưa làm tròn; chọn cơ sở lớn nhất, hòa chọn ID nhỏ nhất nhận phần dư; các đích khác theo ID tăng, làm tròn không vượt phần còn lại, phần dư không làm tròn thêm; xử lý trị tuyệt đối rồi khôi phục dấu, không chia khi tổng cơ sở 0.

- Hóa đơn: tiền sau giảm trừ + thuế = thanh toán; tách hàng, thuế khấu trừ, thuế phân bổ, công nợ. Khi bật chờ phát hành chỉ được thiếu cặp ngày/số theo G8; không tự bật hay thay mã HTKK tạm. Kho nhập gồm thuế không khấu trừ/phí hợp lệ đúng một lần. Kho xuất tách giá bán và vốn; chưa có vốn chính thức chỉ đối chiếu phần đã biết và đánh dấu chờ tính; giữ cảnh báo E2 (ví dụ phí cộng giá trị thiếu dòng kho 152/1561), nhưng sai đích đã khai thì chặn. Giữ F3 kiểm tồn âm theo cấu hình.
- Công nợ đúng chiều/TK/đối tượng (131/331 không bù, 141 theo nhân viên, 1388/3388 theo chi tiết); tài sản tách nguyên giá, giảm và khấu hao, không cộng trường mô tả. Tổng Nợ = Có theo từng đồng tiền và quy đổi, không thay đối chiếu chi tiết.
- **Đề xuất P03:** người có quyền mở lại được cấp riêng, không tự mở phiếu mình lập. Chỉ mở phiếu đã duyệt chưa ghi sổ, kể cả đã ký, trong kỳ mở; chặn Mua hàng có ghi sổ hoặc thanh toán liên quan chưa xử lý. Xem trước phiên bản/số/người duyệt/cảnh báo ký lại, lý do 1–500 ký tự sau trim. Khóa phiếu, kiểm quyền/phạm vi/phiên bản; ghi bất biến bản trước, lý do, người, thời gian, chữ ký và duyệt cũ; giữ ID/số, tăng phiên bản, thu hiệu lực duyệt/ký, về trả lại (Mua hàng về nháp theo trạng thái hiện hữu). Gửi duyệt/ký lại theo cấu hình; lịch sử ghi chênh lệch từng lần. Giữ đường trả lại từ chờ duyệt. Phiếu đã ghi sổ chỉ điều chỉnh, không mở khóa kỳ ngầm.

## 3. #11 · FEAT-PARTNER-MERGE-01 (giữ nguyên)

Một danh mục Đối tác, hai vai trò có thể cùng tồn tại, tìm theo chiều mua/bán và Xem tất cả theo SPEC nền. Giữ ID/mã tham chiếu, xử lý cặp trùng qua đối chiếu kế toán, không tự gộp theo tên hoặc mặc định coi chi nhánh cùng MST là cùng đối tượng. Giữ lọc, chọn nhanh, quyền và báo cáo 131/331 độc lập; chứng từ cũ phải truy về đúng đối tác. Đối soát trước/sau từng MST, đối tác, TK, số dư và phát sinh; thử với dữ liệu chung có sẵn, thiếu MST, chi nhánh, dữ liệu nhiều đơn vị. Nếu ánh xạ mơ hồ/tiền lệch thì không xác nhận chuyển; diễn tập quay lui không mất phát sinh mới. Không đổi approved contract.

## 4. #19 · FEAT-ITEM-WAREHOUSE-01

Một thẻ theo MST/mã chuỗi (giữ số 0), một tên/nhóm/ĐVT xuyên kho; kho `1` khác `01`, mã khác không tự gộp theo tên. Kho không nằm trong khóa thẻ; tồn đầu theo MST/năm/kho/thẻ/TK, phân biệt chưa khai và xác nhận 0; không tự nạp 0, kho mới vẫn nhận hàng khi được phép. Sau phát sinh đề xuất khóa đổi mã/nhóm/ĐVT, ngừng dùng không mất truy vết. Chọn kho rồi tìm mã/tên, hiện nhóm, ĐVT, tồn tại ngày phiếu và trạng thái tồn đầu. Đổi kho kiểm lại tồn, giữ thẻ hợp lệ. Chứng từ cũ giữ tham chiếu và thông tin tại lúc lập.

Thêm nhanh yêu cầu quyền sửa danh mục; nhập mã/tên/nhóm/ĐVT/TK hợp lệ, thành công chọn ngay dòng gốc và trả tiêu điểm số lượng. Hủy không đổi phiếu; lưu thẻ độc lập với lưu nháp. Hai người tạo một mã chỉ sinh một thẻ; báo đã tồn tại và cho mở nếu được quyền. Không nhận phản hồi cũ sau đổi MST/năm. Quyền tồn đầu độc lập, không ghi đè qua thêm nhanh; kỳ khóa và khóa tồn đầu vẫn có hiệu lực. Mua hàng có ô Không khấu trừ dùng cùng G3–G7 và nhắc cấp số theo C1–C6. Chuyển dữ liệu bảo toàn mã/kho/thẻ/TK và số lẻ; liệt kê khóa cũ không ánh xạ hoặc tên/nhóm/ĐVT xung đột, kế toán xác nhận; chạy lại không nhân bản, chỉ xác nhận khi số lượng và tiền khớp từng khóa.

## 5. #20/#21b · FEAT-STOCK-COST-01

Kế toán chọn kỳ/kho/vật tư, xem trước tồn đầu, nhập, xuất, tồn cuối, tạm/chính thức/đã ghi, chênh so lần trước và bút toán; xác nhận mới ghi. Hiện giá vốn tham khảo tại ngày phiếu bên tồn; doanh thu và đơn giá bán không đổi; NXT có lượng và giá trị. Phương pháp đề xuất đầu tiên là bình quân sau mỗi nhập; cấu hình đầu năm trước phát sinh, có lịch sử; không suy từ `tinh_gia_von`.

**Đề xuất P04 (GV08–10):** bình quân tồn+nhập chia lượng tồn+nhập theo MST/năm/kho/thẻ/**TK tồn**, theo ngày hạch toán, nhập ngoài trước, xuất sau, cùng nhóm theo ID phiếu/dòng bất biến. Xuất từ nhiều TK tách lượng theo TK, tổng khớp dòng; giá gộp chỉ báo cáo, không dùng để ghi Có từng TK. Cặp chuyển xuất nguồn rồi nhập đích đúng trị giá từng phần, không tự tài trợ, chặn cặp thiếu/kho trùng/vòng không xác định. Trị giá nhập gồm phí và thuế không khấu trừ một lần; phí không tăng lượng, không còn tồn thì đưa vào danh sách cần phân bổ. Tính nội bộ tối thiểu 12 chữ số thập phân, HALF_UP khi ghi tiền, xuất hết lấy đúng giá trị còn lại. Giá vốn bán thường Nợ 632/Có TK tồn phù hợp; điều chuyển không tạo doanh thu. Không rõ TK, thiếu tồn đầu, lượng 0 còn giá trị không giải thích được thì chặn áp dụng, không tự gộp/đẩy dư. Khi có nhiều TK, tra giá tham khảo phải chọn TK, không ngầm dùng giá gộp. Trừ phần đã hạch toán đúng dòng; lần tính lại chỉ ghi chênh lệch có tham chiếu, không ghi trùng hoặc sửa đè. Giữ lần thành công gần nhất khi lỗi và đánh dấu cần tính lại; đảo bằng bút toán hợp lệ trong kỳ được phép.

Nếu F3 cho tồn âm, dùng giá hợp lệ gần nhất theo TK với nhãn Giá tạm; chưa có giá thì hiện chưa xác định, không mặc định 0. Nhập bù áp giá nhập thực tế cho phần thiếu theo thứ tự phát sinh rồi tính lại phần dương; kho nhận giá tạm bị đánh dấu. Tính lại từ ngày ảnh hưởng sớm nhất, qua kho nhận và số chuyển năm nếu liên đới. Không sửa ngầm kỳ khóa; từ chối thay đổi gây tác động đến kỳ/năm đã chốt. Xác định toàn bộ phạm vi phụ thuộc trước khi trả dữ liệu; thiếu quyền bất kỳ kho nào thì từ chối toàn bộ cả giá tham khảo, xem trước, lịch sử, tải, áp dụng; không lộ tên hay số kho ẩn. Kiểm lại quyền và dữ liệu sau khóa. Không chốt kỳ/năm qua bất kỳ đường nào khi còn giá tạm, chưa tính, nguồn đổi, chạy lỗi/dở, thiếu ánh xạ hoặc chênh chưa ghi/đối soát từng TK sổ phụ/thẻ kho/sổ cái. Kiểm chốt trong cùng giao dịch với khóa phát sinh và giá vốn.

## 6. #5 · FEAT-VOUCHER-RENUMBER-01

Chọn năm, tháng mở liên tiếp, dãy và chế độ số phiếu/STT/cả hai. Số phiếu theo MST/năm/ký hiệu (hai nguồn PN chung, UNC riêng); STT theo MST/năm cho mọi loại đã ghi sổ, không đổi theo riêng một loại. Chỉ xếp lại phiếu đã ghi sổ theo đề xuất P05. Giữ số đã cấp của nháp/chờ duyệt/đã duyệt/trả lại/mở lại, số ngoài vùng, phiếu có ký ràng buộc số hoặc bị phong tỏa; báo lý do. Không đổi ID/HDR_ID/số hóa đơn, tiền hay phân bổ. Sắp ngày hạch toán, thứ tự ghi sổ gốc, hòa theo ID; thiếu căn cứ chặn. Bắt đầu từ số cố định cao nhất phía trước +1 (đầu năm từ 1), bỏ số giữ chỗ; không tràn qua đoạn cố định sau hoặc tháng khóa. Thiếu chỗ báo có thể mở rộng tháng mở; trùng chỉ xử lý nếu xác định đủ ID và không đụng số bất biến.

**Đề xuất P05 (DS07):** người lập và người duyệt riêng, có quyền cả dãy; không tự duyệt. Xem trước từng ID/ngày/cũ/mới/lý do bỏ qua, số lượng và lý do; gửi → chờ → duyệt/từ chối; chỉ người lập được áp dụng bản đã duyệt còn hạn (15 phút tính từ lúc tạo, không gia hạn khi duyệt). Ràng buộc phê duyệt với nội dung bất biến gồm phạm vi, nguồn, lý do, số cũ/mới. Thay nội dung, dữ liệu phiên bản, quyền một trong hai, kỳ khóa hay quá hạn thì phải xem và duyệt lại. Ghi lịch sử trước/sau, người và thời gian; cập nhật mọi bản sao số phiếu và bộ đếm trong một giao dịch với cấp số thường, giữ ràng buộc duy nhất, không hạ bộ đếm dưới mốc đã cấp. Nếu cần phục hồi, dùng một lần đánh lại được duyệt có tham chiếu lần cũ, không sửa log.

## 7. FEAT-TRIAL-02 · Trial và chuyển đổi

| Gói | Hạn mức thật | Bộ mẫu/đích |
|---|---|---|
| Mini | 1 đơn vị / 2 người | Hộ bán lẻ một tháng; thu chi → lãi lỗ tháng → khoản thu/chi; 10 phút là mục tiêu hướng dẫn, không là SLA. |
| Basic | 1 đơn vị / 5 người | Công ty thương mại một quý; hóa đơn, kho, công nợ; lập → duyệt → ghi sổ → truy vết. |
| Pro | 5 đơn vị / 20 người | Mẹ + 2 con, MST mẫu riêng, dữ liệu GTGT minh họa; thêm đơn vị thứ hai và phân quyền. |
| Partner | 10 khách / 10 người | Đại lý có ít nhất 3 khách mẫu, phân công theo khách; bao phủ bộ hai công ty con MST riêng theo minh họa Z19, không lẫn danh sách thật. |

Từ bảng giá/trang giải pháp bấm Dùng thử 14 ngày cạnh Mua; đăng nhập/đăng ký → gói → tạo không gian → tra MST → xác nhận điều khoản và thông tin → kích hoạt, không yêu cầu thẻ/chuyển khoản. Giữ xác minh mở sổ/hồ sơ và kiểm đơn chờ hiện hữu; có thể đã vào trial nhưng sổ còn chờ xác minh, không cấp quyền trước. Một lượt mỗi MST dù khác gói; một lượt mỗi email/điện thoại **đã xác minh** cho từng gói. Giữ MST dạng chuỗi, không cho đổi MST chính để lấy lượt. Lỗi trùng gợi ý mua, không lộ chủ thể khác. **P06:** định danh phía máy chủ, chỉ dùng nguồn xác minh đã duyệt; cách tính MST chính/đơn vị con/khách Partner và ánh xạ lượt cũ cần PO xác nhận; không giả định điện thoại nhập tay là đã xác minh. Đổi gói kiểm và ghi lượt đích cùng giao dịch.

Hai không gian có nhãn cố định và nút chuyển; bộ mẫu tạo lặp vẫn một bộ/gói, có ngữ cảnh và quyền riêng, không nạp vào đơn vị thật. Không tính mẫu vào hạn mức, số phiếu, sổ, báo cáo thật hay chỉ số thật, trừ mốc truy vết mẫu. Cảnh báo nháp, loại phản hồi cũ và bộ nhớ đệm nhầm ngữ cảnh. Không trộn dữ liệu qua URL, ID, tải tệp, phân công hoặc job. Khách Partner và sổ con không dùng để chuyển dữ liệu sang trial mới.

### Vòng đời và hành động

T là lúc kích hoạt trial phía máy chủ; E = T + 14 ngày, nếu gia hạn thì E tăng đúng 7 ngày; A = E + 30 ngày. **P07:** ngày tính 24 giờ, lưu thời điểm tuyệt đối, hiển thị giờ Việt Nam; thiết bị không quyết định quyền. Trong `[T,E)` dùng theo quyền/hạn mức, xuất có dấu, có lối mua, xin gia hạn, đổi gói; từ đúng E đến trước A chỉ xem/truy vết/in/xuất có dấu hoặc mua, chặn mọi thao tác ghi dữ liệu (kể cả import, mời, phê duyệt, job). Từ đúng A: `archived`, chỉ xem tình trạng dịch vụ, liên hệ hỗ trợ, không đọc/xuất sổ hoặc tự khôi phục bằng đơn đến muộn. Kích hoạt trả phí hợp lệ bỏ banner/nhãn trial, giữ workspace, ID, dữ liệu, thành viên và quyền, kỳ trả phí tính từ lúc kích hoạt thành công, không cộng ngày thử còn dư. Giữ mua thẳng và đường mua lại sau hết hạn trả phí; nút gia hạn trả phí hiện khi còn tối đa 3 ngày (P07, đối chiếu hồi quy).

- Gia hạn khi còn trial, tối đa một lần: từ 2 mốc tự xin được +7 ngày; dưới 2 tạo một yêu cầu chờ. Admin có quyền riêng mới cấp/từ chối kèm lịch sử và lý do; đồng thời chỉ thành công một lần. P07: yêu cầu cũ đóng khi hết E, mua xong hoặc đã cấp đường khác, cập nhật lịch nhắc, không cộng lại.
- Đổi gói khi còn trial, thành công tối đa một lần; giữ T/E, lịch sử và số lượt gia hạn, tính lại mốc theo gói đích. Vượt giới hạn trả từng chiều mức dùng/hạn mức, không mất lượt/mất dữ liệu. P06: tính lời mời còn hiệu lực theo cách đếm hạn mức gói trả phí, chặn đổi khi có đơn chờ; không tự chuyển Mini ↔ sổ doanh nghiệp nếu chưa có ánh xạ được duyệt.
- Banner hiện ngày còn lại và mốc/5, nút Giữ không gian này mở checkout hiện hữu điền sẵn gói, bên mua, đơn vị. Hủy/trả thất bại không đổi hạn; kỳ 1 tháng không giảm, 6 tháng 5%, 12 tháng 10%, không ưu đãi trial. Tái sử dụng luồng thanh toán/provision đã có, không có checkout trial riêng.
- In, sổ/báo cáo, Excel, CSV, PDF và xuất trực tiếp theo định dạng sản phẩm hỗ trợ phải được gắn **Bản dùng thử** cả trong `[T,E)` và `[E,A)`. Kiểm quyền khi tạo và tải (C130/C148/C179, xuất FE và danh sách chứng từ), chặn link cũ sau A/thu hồi, không dùng lại cache sai trạng thái. Tệp mới sau kích hoạt không có dấu; không sửa tệp cũ. **P08:** dấu từng trang in/PDF, từng sheet Excel; CSV giữ nội dung tương thích, đóng ZIP có tên/dấu và tệp thông tin riêng, báo trước định dạng tải.
- E-invoice, nộp tờ khai, ngân hàng chỉ trả **Đã gửi (mô phỏng)** trong trial; không phát sinh số hợp pháp, nộp thật, gửi nhà cung cấp hoặc đưa vào queue thật, kể cả gọi thẳng/job. Sau mua phải cấu hình và xác nhận gửi mới; không phát lại mô phỏng. Không đánh đồng kết nối nghiệp vụ với thanh toán mua gói.

### Đã thu nhưng chưa kích hoạt · P09 (DT21–22)

Đề xuất kiểm chứng nhận tiền theo nhà cung cấp, giao dịch, đơn, workspace, gói, kỳ, tiền tệ và số tiền; lưu biên nhận bền vững duy nhất theo cặp nhà cung cấp/giao dịch trước khi báo đã nhận. Lưu lỗi thì không báo thành công, chuyển đối soát. Một giao dịch chính/đơn; biên nhận khác mã vẫn giữ để tra soát/hoàn riêng, không cộng thêm kỳ. Đơn `paid_pending_activation` hiện “Đã nhận tiền, đang kích hoạt” và mã tra cứu; khóa nút trả tiền lại và đường tạo đơn thanh toán thay thế. Thử lại chỉ kích hoạt, không thu lại; đề xuất chuyển hàng đợi vận hành sau 3 lần lỗi và đối soát hằng ngày.

Khóa đơn/workspace đồng bộ với tác vụ lưu trữ và hoàn; kiểm hạn mức và mốc A theo giờ máy chủ ngay lúc chuyển. Nếu vượt giới hạn, giữ quyền cũ theo E/A, không tự xóa ghế/đơn vị hay thu thêm. Thu trước A nhưng kích hoạt tại/sau A thì ngoại lệ, giữ khóa và biên nhận; nếu đã kích hoạt hợp lệ trước A, tác vụ archived đọc lại và bỏ qua. Biên nhận còn ngay cả khi giao dịch kích hoạt rollback; chưa kích hoạt không bỏ dấu hay mở kết nối. Vận hành tra soát để đề nghị kích hoạt bù có thẩm quyền hoặc hoàn; người duyệt hoàn độc lập kiểm số tiền/lý do, mã hoàn duy nhất; `refund_pending → refunded` chỉ khi có xác nhận. Kết quả chưa rõ phải tra soát trước thử lại. Không vừa kích hoạt vừa hoàn cùng khoản chính; log chuyển trạng thái, không xóa dữ liệu khi có khiếu nại.

### Hành trình, nhắc và đo lường

Checklist nối sau thiết lập Mini 3 bước, gói khác 6 bước. Năm mốc tự tính từ dữ liệu workspace, bỏ qua không chặn và không tính hoàn thành: (1) truy vết chỉ tiêu mẫu về phiếu; (2) chứng từ thật hợp lệ đầu tiên (Mini thu/chi, không tính nháp trống theo P07); (3) Basic mời người và có phiếu qua lập/duyệt/ghi sổ, Mini mời người cùng làm, Pro thêm đơn vị hai và phân quyền, Partner giao một khách cho kế toán; (4) số dư đầu kỳ xác nhận, gồm 0 hợp lệ, hỗ trợ nhập danh mục Excel; (5) báo cáo thật có truy vết đúng đơn vị/khách hoặc lãi lỗ Mini về khoản thu/chi. Dashboard đếm phiếu ghi sổ, báo cáo xem, người mời và mốc/5, không đếm lặp. Mini/Basic hỗ trợ chat giờ hành chính; Pro/Partner hướng dẫn 30 phút qua sales hoặc link tài liệu, demo ghi nhãn. Từ 3 mốc hoặc 3 lời mời khác nhau tạo một đầu mối nội bộ cho Pro/Partner, không chuyển dữ liệu sổ.

Bảy mốc thông báo trong ứng dụng: T+0 mở mẫu, +3 gợi ý nếu chưa có phiếu, +7 tổng kết, E−3 nhắc giá chuẩn, E−1 nhắc mua/gia hạn, E+3 nhắc khôi phục, E+25 nhắc còn 5 ngày để xuất. Hủy lịch cũ theo E mới, không gửi trùng mốc, dừng khi mua; nhãn Email mô phỏng, không gửi thư thật. Expiry lab riêng cho demo: 7/11/13, E, E+25, E+31, gia hạn và khôi phục thời gian không làm đổi đồng hồ/quyền sản phẩm thật. Chỉ số theo gói và cohort kích hoạt: tỷ lệ mốc 2 trong 72 giờ, phút đến truy vết đầu, trung bình mốc/5, tỷ lệ trả phí trong 14 ngày/phần gia hạn/30 ngày sau E, cơ cấu 1/6/12 tháng; đếm workspace duy nhất, không đặt chỉ tiêu trước số nền.

## 8. Quyền, lỗi và giả định chờ Gate 1

| Luồng | Quyền và kiểm tra máy chủ | Lỗi/kết quả quan sát được |
|---|---|---|
| Chứng từ | Người lập chỉ phiếu được phân công; người duyệt/ký/ghi sổ theo quyền và cấu hình sẵn có, người ký độc lập nếu cấu hình yêu cầu. Mở lại có quyền riêng, đúng MST/năm/kỳ, không tự mở phiếu mình; lịch sử cùng phạm vi đọc. | Thiếu đầu vào: nháp cảnh báo hoặc chặn chuyển bước. Lệch: chỉ đích/dòng/chênh lệch. Phiên bản cũ/kỳ khóa/đã ghi/có thanh toán: không sửa số, dữ liệu hay lịch sử hiệu lực, đọc lại để tiếp tục. |
| Danh mục/tồn | Tách quyền tạo thẻ và ghi tồn đầu; xem theo phạm vi kho, MST, năm. | Mã trùng, thẻ đã phát sinh, tồn đầu khóa, xung đột ánh xạ: không ghi đè; hiển thị điều cần sửa. |
| Giá vốn | Xem đủ **mọi** kho liên đới; tính và ghi sổ đủ quyền toàn phạm vi; khóa kỳ chỉ sau đối soát. | Thiếu quyền: không tiết lộ phạm vi. Thiếu đầu kỳ/TK, giá tạm, chạy lỗi, lệch sổ hay phiên bản cũ: không áp dụng từng phần/không chốt. |
| Đánh số | Tách lập/duyệt, quyền cả dãy, chỉ người lập áp dụng bản đã duyệt; kiểm cả hai lại khi ghi. | Hết hạn, đổi nguồn/lý do, khóa kỳ, tự duyệt, trùng/thiếu chỗ: không đổi một số nào. Xem và duyệt lại khi điều kiện hợp lệ. |
| Trial | Owner/quyền thương mại hiện hành kích hoạt, mua, xin/đổi; thành viên chỉ nghiệp vụ được phân công; admin có thẩm quyền gia hạn, sales chỉ thấy đầu mối; thu và hoàn có kiểm soát riêng. | Chặn trùng MST, vượt hạn mức, ghi sau E, tải sau A, gọi tích hợp trực tiếp; lỗi không đổi lượt, ngày hay quyền. Trạng thái tiền không chắc chắn dùng tra soát, không bấm trả lại. |

Bất biến xuyên suốt: phiên hợp lệ; kiểm workspace/MST/năm/kho/kỳ và ID đối tượng từ phía máy chủ, không tin cờ quyền/giờ/mô phỏng từ trình duyệt. Không thay mã lỗi/hợp đồng đã duyệt; với lệnh mới đề xuất phân biệt 400 dữ liệu sai, 401 thiếu phiên, 403 thiếu quyền, 404 đối tượng không được thấy, 409 xung đột trạng thái/phiên bản. Lỗi ghi giữa chừng rollback cả nghiệp vụ và nhật ký giao dịch, ngoại trừ biên nhận tiền bền vững độc lập với kích hoạt. Cùng mã yêu cầu và nội dung có tối đa một hiệu ứng sau khi kiểm lại quyền; mã cũ khác nội dung bị từ chối. Xem trước gắn chủ thể, phạm vi, nguồn, quyền, thời hạn; không nhận kết quả tính/đổi số từ FE. Không lưu dữ liệu nhạy cảm vào log kỹ thuật.

| Mã | Giả định/đề xuất chưa duyệt dành cho PO và người viết PLAN |
|---|---|
| P01–P03 | Chặn lưu nháp đủ dữ liệu nhưng sai; quy tắc làm tròn/phân bổ nhiều đích; phiếu đã ký chưa ghi được mở lại, phạm vi người mở và ngoại lệ phụ thuộc Mua hàng. |
| P04 | Bình quân theo TK tồn, thứ tự/cặp chuyển, xử lý bù âm và chốt kỳ; cần xác nhận độ chính xác và ngoại lệ kế toán từ dữ liệu đã được phép dùng. |
| P05 | Chỉ phiếu đã ghi sổ, giữ chỗ số đã cấp, một người lập và một người khác duyệt, cửa sổ 15 phút; cách nhận biết chữ ký ràng buộc số. |
| P06–P08 | Định danh và lượt cũ, chuyển giữa mô hình sổ, cách đếm lời mời, cách tính thời điểm, chính sách yêu cầu tồn, cách đánh dấu từng định dạng. |
| P09 | Biên nhận, hạn mức tại kích hoạt, thử lại có giới hạn, xử lý ngoại lệ tại/sau A, kích hoạt bù và hoàn độc lập. |
| P10 | Tên quyền, trạng thái kỹ thuật, đường dẫn API mới, kiểu trường/bảng/procedure, phân trang, khóa và hợp đồng tương thích chi tiết thuộc thiết kế chưa duyệt; không suy từ R2.1 thành hợp đồng. Giữ `trial` boolean ở C111 cho FE cũ, xác nhận phương án bổ sung dữ liệu vòng đời trước đổi contract. Phân lớp BE theo AGENTS hiện hành. |

## 9. AC định lượng và truy vết nguồn

AC liên quan P01–P10 là **tiêu chí đề xuất** cho Gate 1, chưa có kết quả chạy. Dùng dữ liệu giả, so cả giao diện, gọi trực tiếp và số liệu trước/sau theo quyền. Hồi quy toàn bộ AC nền tương ứng, không thay bằng các ca bổ sung sau.

| AC | Điều kiện đạt | Nguồn |
|---|---|---|
| CT01 | 12/12 lối đúng TAB/luồng; 0 dữ liệu TAB cũ mất; 2 PN phân biệt; số đã cấp không đổi loại/năm. | S17-C §6; S14; `4e4d467` A–C |
| CT02 | Hai dòng lệch +1/−1 vẫn xuất đủ 2 lỗi dù tổng 0; lỗi trỏ đúng hai dòng đích. | S17-C đối chiếu; R §1.2 |
| CT03 | Nháp thiếu giữ được; nháp đủ mà lệch, phím tắt và gọi trực tiếp chặn như nhau, tăng số cấp = 0; sửa khớp thì lưu 1 lần. | S17-C; P01 |
| CT04 | Mua 100 + thuế 10: khấu trừ kho 100, 1331 = 10, công nợ 110; không khấu trừ kho 110, 1331 = 0; phí chỉ tăng trị giá, ngoại tệ kiểm hai vế độc lập. | S14/G3–G7; S17-C; R §1.2 |
| CT05 | 5 nhánh thiếu quyền/sai MST/sai năm/kỳ khóa/tự mở đều 0 thay đổi. | S17-C mở lại; P03 |
| CT06 | Mở phiếu đã ký hợp lệ: ID/số giữ nguyên, phiên bản +1, 1 lịch sử bản trước, ký cũ hết hiệu lực; yêu cầu cũ thất bại, ký mới đúng phiên bản. | S17-C mở lại; P03 |
| CT07 | Mở và ghi sổ đồng thời chỉ 1 thắng; Mua hàng đã thanh toán chặn; sửa hóa đơn sau ghi đi đường điều chỉnh; hồi quy AC-08/14/16/21 nền. | S14; `4e4d467`; R §1.3 |
| CT08 | Hàng 60+40, thuế 10, công nợ 110 khớp 4 đích; 1 đồng chia đều: ID lớn nhận 1, ID nhỏ nhận 0; tách/gộp giữ tổng từng vai trò; đổi đích mồ côi chặn. | S17-C; R phát hiện CT08; P02 |
| PT01 | Hai vai trò dùng một mã; lọc hai chiều và Xem tất cả đúng; các ca không MST/chi nhánh/danh mục chung không tự gộp sai; user ngoài MST thấy 0 dữ liệu. | S15 #11/GD11–12/DB9–10; `32484c5` |
| PT02 | Sau chuyển và diễn tập quay lui, chênh 131 và 331 riêng theo từng MST/đối tác/TK = 0, không mất phiếu hay phát sinh; gọi bằng role ứng dụng không vượt quyền. | S15 #11; `32484c5`; R §2 |
| WH01 | Hai kho dùng đúng 1 thẻ/MST; 2 MST độc lập. | S15 #19/GD13/DB11 |
| WH02 | `1` và `01` không gộp; chuyển lại lần 2 sinh 0 bản sao, lịch sử phiếu vẫn truy được. | S15 #19/DB11; R §3 |
| WH03 | Hai yêu cầu tạo cùng mã sinh 1 thẻ; người không quyền sinh 0. | S15 GD13; R §3 |
| WH04 | Hủy giữ nguyên nháp; đổi ngữ cảnh giữa lúc chờ không gán thẻ nhầm; lưu thành công chọn đúng dòng. | S15 GD13; R §3 |
| WH05 | Tồn đầu 0 xác nhận khác chưa khai, tra đúng ngày; đối soát mọi kho/TK lệch lượng và giá trị = 0, khóa tồn đầu chặn. | S15 DB11; R §3 |
| WH06 | Mua 1.000.000 thuế 10% không khấu trừ: nhập 1.100.000, Nợ 1331 = 0; nhắc cấp số đúng cấu hình. | S15 #19; `4e4d467` C/G; R §3 |
| GV01 | 10×100.000 + 10×120.000 → bình quân 110.000; xuất 5 = 550.000; nhập 5×130.000 → 20, 2.300.000, giá 115.000. | S15 #20/GD14; R §4 |
| GV02 | Xuất hết thì lượng và tiền còn 0; phí hợp lệ chỉ tăng trị giá; giá bán không đổi, NXT hiện cả lượng và tiền. | S15 #20/#21b/GD15; P04 |
| GV03 | Đổi STT cùng ngày không đổi giá vốn. Điều chuyển 1 cặp, giá xuất = giá nhập đích; cặp thiếu/vòng sai ghi 0; phát sinh lùi ngày lan đúng kho nhận/số chuyển năm hoặc bị chặn nếu kỳ khóa. | S15 DB12–13; P04 |
| GV04 | Tồn 2×100, xuất 3 tạm 300, nhập 2×130 → giá vốn 330, tồn 1×130; thử bù một phần vẫn còn trạng thái tạm; không có giá gần nhất không tự gán 0. | S15 #20; P04 |
| GV05 | Bản xem trước chưa xác nhận ghi 0; cùng yêu cầu xác nhận lặp chỉ 1 kết quả; lỗi giữa chừng ghi 0 phần, nguồn đổi buộc xem lại. | S15 GD14; R §4; P04 |
| GV06 | Thiếu tồn đầu/ánh xạ hoặc phí khi hết tồn hiện blocker; không chốt khi còn giá tạm/chênh chưa ghi. | S15 DB12–13; P04 |
| GV07 | Tổng lượng/tiền sổ phụ = thẻ kho, tiền từng TK khớp sổ cái, lệch 0; số và giá bán phiếu không đổi. | S15 #20/#21b; P04 |
| GV08 | Cùng kho/thẻ, A 1×100, B 1×200: xuất hết A ghi 100, A còn 0 tiền/0 lượng, B còn 1/200; xuất cả hai = 300, không dùng 150 cho A. | R phát hiện GV08; P04 |
| GV09 | Thêm phiếu lùi ngày giữa xem và khóa kỳ/chốt năm: cả hai đường chặn; chỉ mở khi tính, ghi, đối soát lại chênh 0. | R phát hiện GV09; P04 |
| GV10 | Thu quyền kho nhận giữa xem/áp dụng: 0 ghi, 0 dữ liệu lịch sử/tải/tham khảo hoặc tên kho bị lộ. | R phát hiện GV10; P04 |
| DS01 | Đầu năm mới bắt đầu từ 1; dãy năm cũ không đổi; không đổi STT chỉ một loại. | S15 #5/GD10; P05 |
| DS02 | Hai nguồn PN chung dãy, UNC riêng; PC mốc 7 và nháp giữ 9 → 8, 10 nếu còn chỗ. | S15 #5/TT9; P05 |
| DS03 | Nếu 10 cố định ở tháng sau hoặc tháng vừa khóa: 0 ghi, báo thiếu chỗ/kỳ khóa. | S15 #5; P05 |
| DS04 | Hai phiếu cùng ngày xếp theo thứ tự ghi gốc, hòa theo ID; thay số hiển thị không thay thứ tự tính. | S15 GD10; P05 |
| DS05 | Cấp số đồng thời làm stale bản xem trước; 0 va chạm, không hạ counter. | S15 TT13; P05 |
| DS06 | Lỗi giữa giao dịch: 0 thay đổi; thành công chênh dòng/ID/liên kết/hóa đơn/giá vốn/công nợ/sổ cái = 0, có đủ lịch sử cũ/mới. | S15 DB14; P05 |
| DS07 | Tự duyệt, sửa số/lý do sau duyệt, quyền người duyệt bị thu hồi hoặc đúng mốc hết hạn đều 0 áp dụng; hợp lệ hai người chỉ áp dụng 1 lần. | R phát hiện DS07; P05 |
| DT01 | Basic từ trang giá/giải pháp kích hoạt 14 ngày, 1 đơn vị/5 người, 0 bước thanh toán, banner đúng gói. | S17-M; S17-Z Z01/Z03/Z04 |
| DT02 | Hai đăng ký cùng MST khác gói đồng thời: 1 thành công, 0 workspace mồ côi. | S17-Z Z02 |
| DT03 | Hai MST với email/điện thoại đã xác minh trùng: cùng gói chặn, gói khác có thể dùng đúng 1 lượt riêng; không lộ người khác. | S17-M chống lạm dụng; P06 |
| DT04 | Mẫu tạo hai lần không thêm bộ; chuyển thật/mẫu không lẫn dữ liệu, phản hồi, số đếm, quyền hay tải. | S17-Z Z12/Z19 |
| DT05 | Basic hoàn thành 5/5 từ sự kiện; bỏ qua/tải lại không tăng; truy được về phiếu gốc. | S17-Z Z10–Z11 |
| DT06 | Một mốc tạo 1 yêu cầu chờ, E chưa đổi trước admin; từ chối lưu đúng lý do. | S17-Z Z06 |
| DT07 | Hai mốc, tự xin đồng thời admin: E +7 ngày đúng 1 lần; thông báo lịch cũ không trùng. | S17-Z Z06/Z13; P07 |
| DT08 | Đổi gói hợp lệ 1 lần, giữ T/E và dữ liệu; lần thứ hai bị từ chối. | S17-Z Z17 |
| DT09 | Hạ gói vượt hạn: nêu từng chiều vượt, 0 mất dữ liệu/lượt. | S17-Z Z17; P06 |
| DT10 | Ngày 13 mua 12 tháng giảm 10%, xác nhận lặp chỉ 1 kỳ trả phí; giữ nguyên dữ liệu; chạy desktop/mobile. | S17-Z Z04/Z14 |
| DT11 | Đúng E chặn mọi ghi, vẫn xuất có dấu; mua ngày +10 mở đúng sổ, kỳ tính từ lúc kích hoạt; desktop/mobile. | S17-Z Z05/Z08/Z14 |
| DT12 | Lab 7/11/13/E/+25/+31, gia hạn/reset; E+25 báo còn 5 ngày, A−1 giây đọc được, đúng A không đọc/xuất; 0 xóa thật; đủ 7 nhắc khi điều kiện đủ. | S17-Z Z05/Z07/Z13 |
| DT13 | In/PDF/Excel/CSV/tải trực tiếp có dấu trong cả trial và đọc; sau mua tệp mới không dấu; thu hồi quyền/A chặn tải cũ. | S17-Z Z08; P08 |
| DT14 | 3 tích hợp trả mô phỏng; 0 gửi ra ngoài/queue thật; sau mua 0 tự phát lại. | S17-Z Z09 |
| DT15 | Mini thu/chi → lãi lỗ tháng truy đúng khoản; người thứ 3 bị chặn. | S17-Z Z15; S17-M Mini |
| DT16 | Pro mẫu 3 đơn vị riêng, thêm đơn vị thứ hai và đổi quyền không lẫn sổ; chặn đơn vị 6 và người 21. | S17-Z Z16/Z19; S17-M Pro |
| DT17 | Partner thấy ≥3 khách mẫu, giao đúng khách, chặn khách 11 và người 11; hết hạn không ghi và không chuyển sổ sang trial khác. | S17-Z Z16/Z19; S17-M Partner |
| DT18 | 3 mốc hoặc 3 lời mời khác nhau tạo 1 đầu mối Pro/Partner; nhấn hướng dẫn mở sales hoặc tài liệu, sales nhận 0 dữ liệu sổ. | S17-Z Z16; S17-M |
| DT19 | Mua thẳng không đổi; 6 tháng giảm 5%, 1 tháng 0%; hủy giữ hạn; nút gia hạn trả phí đúng ngưỡng 3 ngày theo P07. | S17-Z Z04/Z14; S17-M; R §6 |
| DT20 | Dữ liệu trial cũ không tăng lượt/đổi ngày; trả sau A không tự cấp quyền. | S17-Z Z01/Z05; R §6; P06/P09 |
| DT21 | Mất kết nối, webhook lặp, lỗi giữa kích hoạt: 1 biên nhận/giao dịch, 1 kích hoạt/đơn, 0 thu lại; khoản thu khác mã giữ riêng; hoàn chỉ xác nhận 1 lần và không đua thắng cùng kích hoạt. | R phát hiện DT21; S17-Z Z01/Z05; P09 |
| DT22 | Thu trước A, phát sinh vượt hạn mức, kích hoạt đua lưu trữ tại A: còn biên nhận, 0 cấp nhầm quyền, 0 thu thêm, 0 mất dữ liệu; tra soát được, không vừa hoàn vừa kích hoạt. | R phát hiện DT22; S17-Z Z01/Z05; P09 |
| ZAC02 | Z14 (chỉ prototype): bộ Node cũ và mới đạt, 2 luồng Basic ở DT10/DT11 đạt trên desktop/mobile, mua thẳng không đổi, bản đóng gói `dist/` qua `check-single-file.js` và bằng chứng bàn giao prototype khớp bản chạy. Không áp trạng thái/dàn công cụ prototype cho BE/FE. | S17-Z Z14 |
| ZAC01 | Z18: bộ `UAT_Testcase_Onboarding_Monetization_4goi.xlsx` có khoảng 15–20 ca trial đại diện cả 4 gói; Z20: `UAT_TrustBook_Tong_the.xlsx` lấy sheet onboarding mới nhất, đối chiếu mốc 136 dòng nêu trong nguồn, cập nhật tổng, 0 thay đổi sheet retest và giữ bản trước. Chưa có hai workbook để xác minh; không ghi đã nghiệm thu. | S17-Z Z18/Z20 |

**Giới hạn bằng chứng:** 9 assets prototype và hai workbook Z18/Z20 không có trong bộ đã đọc; không kiểm chứng replay prototype, file UAT hoặc hành vi chạy thật. Không chạy code, migration, DB hay test. Các quy tắc đang đề xuất không thay đổi trạng thái approved hoặc mở quyền triển khai. Sau Gate 1 cần dùng commit đặc tả đã duyệt làm mốc, tách bằng chứng implementation/UAT riêng.
