# Đối chiếu FE cũ, BE và UI/UX v2

**Mốc 1 · 01/12/2026.** Đã đối chiếu route đang khai báo trong FE cũ, luồng gọi API trong source, tên bảng, cột và procedure trong schema `public` của `localhost:5433/qn_acc`. Truy vấn lần này chạy ở chế độ chỉ đọc. Đây là kết quả khảo sát source và metadata. Hành vi khi vận hành và tần suất sử dụng từng màn vẫn cần đối chiếu với người dùng.

## Bản đồ màn hình

Các đường dẫn API dưới đây tính từ `/api`. Các mục chuyển vị trí trong giao diện lấy từ sheet `merging`. Prototype HTML mô tả thao tác cụ thể, còn bản BOD trình bày mục tiêu theo vai trò. [Router FE cũ](../../klkt-accouting-web/src/router/index.js) · [Bảng đối chiếu nghiệp vụ](<../../accounting portal-20261130T070535Z-1-001/accounting portal/portal.xlsx>) · [Prototype](<../../accounting portal-20261130T070535Z-1-001/accounting portal/Trusted_Book_Prototype.html>) · [Bản BOD](<../../accounting portal-20261130T070535Z-1-001/accounting portal/Trusted_Book_BOD.html>)

| Luồng trong FE cũ | API và dữ liệu liên quan | Đối chiếu với UI/UX mới |
|---|---|---|
| Đăng nhập, MST, năm tài chính | Nhập MST gọi `POST /auth/years`, đọc `tbldmnamtaichinh` qua `sp_cate_search`. FE chọn năm lớn nhất trong danh sách trả về. `POST /auth/login` dùng thông tin tài khoản qua `sp_users_get_by_username`. | Mẫu có ngữ cảnh đơn vị và kỳ khi làm việc. Danh sách năm ở màn đăng nhập hiện tại chưa đủ để suy ra các tháng và đơn vị một người được phép chuyển sang. |
| Danh mục tài khoản · `/dm-tai-khoan` | `POST /dm/search` tìm tài khoản và chi tiết qua `sp_cate_search` với `tbldmtaikhoan` hoặc `tbldmtaikhoan_chitiet`. Màn cũ còn có API đọc tổng và cập nhật số dư riêng. | Mẫu có cây cha–con, trạng thái sử dụng và số dư đầu kỳ. DB có `sohieutk_cha`, `sohieutk`, `ten_tk`, `du_no_dau_ky`, `du_co_dau_ky`. Cần xử lý cha nằm ngoài trang kết quả tìm kiếm. |
| Khách hàng và nhà cung cấp · hai màn riêng | Nhóm API `/dm` dùng hai mã bảng `tbldmkhachhang`, `tbldmnhacungcap`. | Mẫu gom về **Đối tác** và cho phép một đối tác có hai vai trò. Cần xác định khóa đối chiếu trước khi hợp nhất hai hồ sơ. |
| Tài sản và chi phí trả trước · hai màn riêng | Nhóm API `/dm` dùng `tbldmtaisan`, `tbldmchiphi_tratruoc`. | Mẫu đặt hai loại thẻ dưới **Tài sản & chi phí trả trước**. Các thao tác tăng, giảm trong bảng mapping cần khảo sát riêng vì router nhập chứng từ hiện tại chưa có hai mục này. |
| Vật tư hàng hóa và kho | Nhóm API `/dm` dùng `tbldmvattu_hanghoa`, `tbldmkhohang`, `tbldmnhomhang`. | Mẫu có danh mục vật tư và danh mục kho. Số tồn và nhập–xuất–tồn cần nguồn phát sinh theo kỳ ngoài thông tin danh mục. |
| Danh mục khác · `/dm-others` | Màn danh mục tổng quát dùng nhóm `/cate` theo tên bảng và metadata. DB có `tbldmthue_suat_banra`, `tbldmhinhthuctt`, `tbldmngoaite`. | Mẫu đưa thuế suất về dòng hàng, hình thức thanh toán về form chứng từ và tỷ giá về danh mục. Danh sách ngoại tệ hiện có chưa cung cấp lịch sử tỷ giá. |
| Nhập chứng từ · 7 loại | Thu tiền mặt, chi tiền mặt, nhập vật tư–công cụ, bán hàng thu tiền sau, ngân hàng, ghi sổ và lưu chuyển nội bộ cùng dùng `views/nhapchungtu/index.vue`. Store tra cứu qua `POST /core/get-list-data` và gửi phiếu qua `POST /core/upsert-tax-doc`. BE gọi `sp_core_get_list_data_by_user` và `sp_core_insert_tax_docs_by_user_output`. DB có `tblchungtu_hdr` và các bảng chi tiết hạch toán, vật tư, hóa đơn. | Cả 7 loại xuất hiện dưới **Sổ chứng từ** ở mẫu mới. Có thể lập spec chung cho phần đầu phiếu và hạch toán, rồi đối chiếu các tab khác theo từng loại. Chưa kiểm thử ghi. |
| Dashboard · `/dashboard` | FE chọn component dashboard theo vai trò. Cuộc khảo sát chưa xác định API tính từng chỉ tiêu của dashboard mới. | Mẫu hiển thị hiệu quả kinh doanh, việc cần làm và báo cáo gần đây. Cần gắn nguồn số liệu với từng chỉ tiêu trước khi dùng dữ liệu thật. |
| Mua hàng nhập kho và Test view | `/mua-hang/nhap-kho` dùng API của bản test. `/nhap/test` là màn thử riêng. | Sheet `usecase` ghi kết quả kịch bản thử mua hàng. Cả hai màn nằm ngoài phạm vi nghiệp vụ v2 đã chốt. |

**Điểm tra source.** Luồng chọn năm nằm ở [màn đăng nhập](../../klkt-accouting-web/src/views/login/index.vue) và [AuthController](../src/main/java/org/klkt/klktaccouting/controller/AuthController.java). Tra cứu tài khoản nằm ở [màn tài khoản](../../klkt-accouting-web/src/views/danhmucchung/dm-taikhoan/index.vue), [CateController](../src/main/java/org/klkt/klktaccouting/controller/CateController.java) và [CateRepository](../src/main/java/org/klkt/klktaccouting/repository/CateRepository.java). Các tab chứng từ, lệnh gửi phiếu và procedure tương ứng nằm ở [form chung](../../klkt-accouting-web/src/views/nhapchungtu/index.vue), [store chứng từ](../../klkt-accouting-web/src/store/modules/nhapchungtu.js) và [CoreRepository](../src/main/java/org/klkt/klktaccouting/repository/CoreRepository.java).

## Màn đầu tiên đã chọn

**Tra cứu danh mục tài khoản kế toán** đã được duyệt ở mốc 2. Kế toán có thể đối chiếu trực tiếp với màn quản lý cũ bằng cùng một MST và cùng mã tài khoản. Luồng đọc độc lập với các công việc ghi chứng từ đã chuyển sang backlog.

| Thao tác trong phạm vi | Cách kiểm tra |
|---|---|
| Tìm theo số hiệu hoặc tên, xem số kết quả, chuyển trang | So sánh mã, tên, số kết quả với màn cũ trên cùng dữ liệu. Phân biệt rõ đang tải, kết quả rỗng và lỗi API. |
| Mở chi tiết, xem tài khoản cha và tài khoản chi tiết theo đối tượng | Đối chiếu quan hệ cha bằng `sohieutk_cha`. Chi tiết theo đối tượng lấy từ `tbldmtaikhoan_chitiet`. Khi phân trang, kiểm tra trường hợp có con nhưng cha nằm ngoài trang. |
| Hiển thị trạng thái và số dư đầu kỳ trong ngữ cảnh đơn vị | Đối chiếu Nợ/Có theo từng mã. Kiểm tra nguồn và phạm vi của số dư theo năm trước khi ghi nhãn kỳ trên UI. |

Màn tra cứu lập danh sách cha và con từ danh mục của đơn vị trước khi lọc. Số dư đầu kỳ hiển thị theo bản ghi danh mục. Nút **Quản lý tài khoản** mở màn hiện hành để kế toán có thể thêm, sửa, đổi trạng thái và cập nhật số dư. [Đặc tả và nghiệm thu](v2-spec-plan.md)
