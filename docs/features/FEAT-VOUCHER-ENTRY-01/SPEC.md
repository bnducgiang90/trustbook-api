# SPEC · Sửa nhập chứng từ, phần làm trước (`FEAT-VOUCHER-ENTRY-01`)

| Thuộc tính | Giá trị |
|---|---|
| Feature ID | `FEAT-VOUCHER-ENTRY-01` · task `TASK-B4-BE`, `TASK-B4-FE`, `TASK-B4-REV` |
| Trạng thái | **Rev 2 · APPROVED tại Human Gate 1** · PO duyệt 15/12/2026. Quyết định ghi ở mục 9 |
| Nguồn yêu cầu | `docs/input/2026.12.14-Chung-Sua nhap chung tu-AChung-Confirm_Res.docx` · `docs/input/Phân rã scope 15-12-2026.md` (mục 3, 5, 6) · `docs/input/Trusted_Book_Prototype.html` (menu Sổ chứng từ). Ba nguồn này thay cho file ngày 11/12 |
| Mã nền | BE `klktaccouting-v2` @ `8ff2e27b5302000f8bedeafc616d341cb3de27c7` · FE `klkt-accouting-web-v2` @ `805ce395f7cbea802d7e08ed16aa795e057180cf`, cùng nhánh `feature/trustbook-commerce` |
| Mức rủi ro | Cao: chạm cấp số, ghi sổ, thuế và cấu trúc dữ liệu |
| Thay cho | `FEAT-INVOICE-TAX-01` và `FEAT-EINV-PENDING-01` trong `PLAN-PHASE-B.md`. Phân bổ N:N phiếu và hóa đơn, cảnh báo hạn lập hóa đơn không có trong nguồn mới nên bỏ khỏi kế hoạch |

Mã trong ngoặc như #21a, GD7, TT6, DB3, TH3 là mã trong file phân rã.

---

## 1. Phạm vi

### 1.1 Làm trong phần này

| Nhóm | Việc | Mã |
|---|---|---|
| A. Sổ chứng từ | Menu con 12 loại dưới "Sổ chứng từ", số lượng theo loại, danh sách gồm cả nháp và phiếu chờ duyệt | Prototype |
| B. Loại chứng từ | TAB, chiều mua bán, hình thức thanh toán mặc định lấy từ danh mục. Thêm màn nhập Phiếu xuất kho | #4, #12 |
| C. Số chứng từ | Đơn vị chọn cấp số khi duyệt hoặc khi lập. Đổi tên ô "In số chứng từ". Kiểm kê số cũ | #1, #2, #3 |
| D. Đối tác | Bắt buộc tên đơn vị hoặc người giao dịch. Ngừng dùng tài khoản ngân hàng. Hỏi trước khi lưu tài khoản mới | #8, #10 |
| E. Chi tiết tài khoản | 141 theo nhân viên, 1388 và 3388 theo tài khoản chi tiết. Cảnh báo khi 152, 1561 thiếu dòng vật tư. Thêm danh mục Nhân viên | #15, #16 |
| F. Tồn kho | Hiện số tồn khi xuất. Xuất quá tồn thì cảnh báo hoặc chặn | #21a |
| G. Hóa đơn | Hàng hóa chịu thuế từ danh mục. Ô "Không khấu trừ". Bán hàng chờ phát hành | #24, #25 |
| H. Gửi lại an toàn | Ba lỗi khi gửi lại yêu cầu đã tìm thấy lúc đọc mã | Hợp đồng API |

### 1.2 Đã có từ B2 và B3, không làm lại

Dạng số `PC26-2`, STT khi ghi sổ, bộ đếm theo đơn vị, loại và năm, khóa chống trùng, bảng `partner_bank_account`, email, `requires_detail`, kiểm kho, nhóm, vật tư, tách giá vốn và giá bán.

### 1.3 Không làm

- **Phần làm sau:** đánh số lại, gộp khách hàng và nhà cung cấp, một vật tư nhiều kho, giá vốn, thêm nhanh vật tư, chỉ mục DB chặn trùng số trên dữ liệu cũ.
- Phát hành hóa đơn điện tử, kết nối VNPT, xuất tệp HTKK.
- Ô "Không khấu trừ" trên màn **Mua hàng chưa thanh toán** (`/mua-hang/nhap-kho`). PO quyết định để sau. Trong lúc chờ, dùng Phiếu nhập vật tư với Có TK 331.
- Màn sửa danh mục loại chứng từ. Giá trị đổi bằng migration.
- Tài khoản ngân hàng thứ hai trở đi cho đối tác không có MST. Anh Chung cho biết kế toán thường tạo một mã riêng cho khách lẻ.

### 1.4 Quy tắc đã duyệt trước đây được thay (PO đồng ý 15/12/2026)

| Quy tắc cũ (SPEC B2, B3) | Quy tắc mới |
|---|---|
| Số chỉ cấp khi duyệt | Mặc định khi duyệt, đơn vị được chọn khi lập |
| Cấm đánh số lại | Cho phép trong phần làm sau, chỉ với tháng chưa khóa. Phần này giữ nguyên khóa số hiện có |
| Tăng, giảm tài sản dùng `TS+`, `TS-` | Phiếu mới dùng `TT`, `GT`. Phiếu đã có số giữ nguyên |
| Phiếu thu, chi khóa cứng Tiền mặt | Mặc định Tiền mặt, được đổi. Vẫn phải có TK 111 như hiện nay |

---

## 2. Yêu cầu nghiệp vụ

### A. Sổ chứng từ và menu con

- **A1.** "Sổ chứng từ" trên thanh bên thành nhóm mở được, gồm 12 mục ở bảng mục B. Bấm vào tên nhóm mở "Tất cả chứng từ", bấm mũi tên chỉ mở hoặc thu nhóm. Cả hai dùng được bằng bàn phím.
- **A2.** Số cạnh tên nhóm là số phiếu **Chờ duyệt**. Số cạnh từng mục là tổng số phiếu loại đó.
- **A3.** Số lượng trên menu tính theo bộ lọc đang dùng ở màn danh sách. Khi ở màn khác thì tính theo cả năm làm việc. Tải lại sau khi lưu, gửi duyệt, duyệt, trả lại, ghi sổ và khi đổi đơn vị hoặc năm. Không tải định kỳ.
- **A4.** Mỗi mục có địa chỉ riêng `/portal/documents/<kind>`, đánh dấu trang và quay lại được. Đang ở `/nhap/<kind>` thì mục tương ứng sáng.
- **A5.** Màn danh sách có 4 ô số liệu (Tổng, Bản nháp, Chờ duyệt, Đã ghi sổ) và các cột: Số và nội dung, Nghiệp vụ và đối tác, Ngày, Số tiền, Duyệt, Ghi sổ. Bộ lọc: kỳ, từ khóa, trạng thái duyệt, trạng thái ghi sổ, hóa đơn chờ phát hành. Vẫn có Xuất CSV.
- **A6.** "Tạo chứng từ" mở đúng màn nhập của mục đang chọn. Ở "Tất cả" thì chọn loại trước.
- **A7.** Ai thấy gì: phiếu đã ghi sổ thì mọi người có quyền vào đơn vị; phiếu chờ duyệt, đã duyệt, bị trả lại thì người lập và người duyệt; bản nháp chỉ người lập; phiếu mua hàng theo quyền màn mua hàng hiện nay. Vì vậy hai người có thể thấy số lượng khác nhau.
- **A8.** Một phiếu chỉ hiện một dòng dù có bản nháp, phiếu duyệt và sổ. Trạng thái xa nhất được hiện.

### B. Danh mục loại chứng từ

| # | `kind` | Mã số | Tên trên menu | TAB ngoài Hạch toán | Chiều | Thanh toán mặc định |
|---|---|---|---|---|---|---|
| 1 | `phieuthutienmat` | PT | Phiếu thu tiền mặt | Xuất vật tư, HĐ bán ra | Bán | Tiền mặt |
| 2 | `phieuchitienmat` | PC | Phiếu chi tiền mặt | Nhập vật tư, HĐ mua vào | Mua | Tiền mặt |
| 3 | `chungtunganhang` | NH | Chứng từ ngân hàng | HĐ mua vào | Cả hai | Chuyển khoản |
| 4 | `purchase.receipt` | PN | Mua hàng chưa thanh toán | Màn riêng có sẵn | Mua | Không dùng |
| 5 | `banhangthutiensau` | BH | Bán hàng thu tiền sau | Xuất vật tư, HĐ bán ra | Bán | Chuyển khoản |
| 6 | `phieunhapvattucongcu` | PN | Phiếu nhập vật tư - công cụ | Nhập vật tư, HĐ mua vào | Mua | Chuyển khoản |
| 7 | `chungtuluuchuyennoibo` | LC | Chứng từ lưu chuyển nội bộ | Nhập vật tư, Xuất vật tư | Không | Để trống |
| 8 | `tangtaisan` | TT | Tăng tài sản - CP trả trước | Thẻ tài sản, HĐ mua vào | Cả hai | Chuyển khoản |
| 9 | `giamtaisan` | GT | Giảm tài sản - CP trả trước | Thẻ tài sản, HĐ bán ra | Cả hai | Chuyển khoản |
| 10 | `chungtughiso` | GS | Chứng từ ghi sổ | HĐ mua vào | Cả hai | Chuyển khoản |
| 11 | `phieuxuatvattucongcu` | PX | Phiếu xuất kho | Xuất vật tư, HĐ bán ra | Cả hai | Để trống |
| 12 | `khauhaotaisan` | KH | Khấu hao & phân bổ tháng | Thẻ tài sản | Không | Để trống |

- **B1.** TAB lấy theo cờ trong `tbldmloai_chungtu` của anh Chung. Hai điểm khác: Chứng từ ghi sổ giữ TAB HĐ mua vào vì màn hiện nay đang dùng; Lưu chuyển nội bộ chưa có TAB tài sản vì ghi sổ hiện chưa xử lý.
- **B2.** File phân rã đề xuất Chuyển khoản cho mọi loại ngoài thu, chi. SPEC để trống cho LC, PX và KH vì các loại này không có thanh toán.
- **B3.** Phiếu `UNC` của màn mua hàng nằm ở mục 3. Chứng từ cũ có ký hiệu không thuộc bảng chỉ hiện ở "Tất cả".
- **B4.** TAB không thuộc loại chứng từ nhưng bản nháp cũ đã có dữ liệu thì vẫn hiện, để người dùng không mất dữ liệu.
- **B5.** Tên đang lưu trong bản nháp cũ (ví dụ `Nhập vật tư - công cụ`) giữ nguyên làm khóa. Tên trên menu chỉ để hiển thị.

### C. Số chứng từ

- **C1.** Thiết lập đơn vị `numbering`: `on_approve` (mặc định) hoặc `on_create`. Chỉ quản trị đơn vị sửa được, có lưu lịch sử.
- **C2.** `on_create`: số được cấp ở lần **Lưu nháp đầu tiên** thành công, kể cả phiếu mua hàng. Lưu lại, gửi duyệt, duyệt và ghi sổ dùng đúng số đó.
- **C3.** Đổi thiết lập không đụng phiếu đã có số. Nháp chưa có số sẽ theo thiết lập tại lần lưu kế tiếp.
- **C4.** Phiếu đã có số thì không đổi loại và không chuyển sang năm khác (TT3). Máy chủ từ chối, FE khóa ô Loại và báo cách xử lý: bỏ phiếu, lập phiếu mới.
- **C5.** Xóa nháp đã có số thì số đó bỏ trống, không dùng lại. FE báo trước khi xóa.
- **C6.** Đầu phiếu ghi rõ số sẽ cấp lúc nào, theo thiết lập của đơn vị. "Hiện số chứng từ" đổi tên thành "In số chứng từ".

### D. Đối tác và thanh toán

- **D1.** Gửi duyệt phải có **Tên đơn vị** hoặc **Người giao dịch**. MST được để trống. Khách lẻ thì ghi "Khách lẻ". Máy chủ kiểm tra.
- **D2.** LC và KH không có đối tác nên FE điền sẵn Người giao dịch là người lập, sửa được.
- **D3.** Tài khoản ngân hàng của đối tác: thêm, sửa tên ngân hàng, ngừng dùng, dùng lại, chọn mặc định. Không xóa. Mỗi MST có tối đa một tài khoản mặc định và tài khoản đó phải đang dùng.
- **D4.** Gõ tài khoản chưa có trong danh mục thì hiện dòng hỏi ngay dưới ô: "Lưu tài khoản này cho lần sau?". Không trả lời thì chỉ ghi trên phiếu, không lưu vào danh mục.
- **D5.** Hình thức thanh toán của mọi loại phiếu đều đổi được.

### E. Chi tiết tài khoản

| Tài khoản | Chi tiết bắt buộc | Nguồn |
|---|---|---|
| 131*, 331* có cờ đối tượng | Khách hàng, nhà cung cấp | Như hiện nay |
| 141* | Nhân viên đang làm việc | `tbldmcanbo_141` |
| 1388*, 3388* | Tài khoản chi tiết đang dùng | `tbldmtaikhoan_chitiet` |
| 152*, 1561* có cờ vật tư | Không bắt buộc, **chỉ cảnh báo** khi không có dòng vật tư nối với dòng hạch toán đó | TAB Nhập hoặc Xuất vật tư |
| Tài khoản khác | Bắt buộc khi đã khai chi tiết | Như hiện nay |

- **E1.** Máy chủ kiểm khi gửi duyệt và kiểm lại khi ghi sổ. Lỗi nêu số dòng, bên Nợ hay Có và số tài khoản.
- **E2.** 152, 1561: Nợ mà không có dòng nhập, hoặc Có mà không có dòng xuất, thì **cảnh báo ở mọi loại phiếu**, không chặn gửi duyệt và ghi sổ. Lý do: có khoản chỉ cộng giá trị, ví dụ phí vận chuyển. Cảnh báo nêu số dòng và số tài khoản, hiện cho người lập và người duyệt.
- **E3.** Đơn vị chưa khai chi tiết cho 1388, 3388 thì lỗi kèm liên kết tới `/dm-tai-khoan/quan-ly`. Chỉ quản trị đơn vị thêm được, theo quyền hiện có.
- **E4.** Danh mục Nhân viên: mã, tên, bộ phận, chức vụ, trạng thái. Thêm, sửa, ngừng dùng. Mã không trùng trong đơn vị và không đổi sau khi tạo. Người có quyền vào sổ của đơn vị sửa được, như danh mục đối tác.

### F. Tồn kho khi xuất

- **F1.** Chọn kho và vật tư thì hiện "Tồn" tại ngày chứng từ, dùng cùng cách tính với màn Nhập - xuất - tồn. Đổi ngày hoặc kho thì tính lại.
- **F2.** Vật tư chưa khai tồn đầu năm: màn báo cáo vẫn hiện dấu `-` như nay. Trên phiếu hiện số từ phát sinh và ghi chú "chưa khai tồn đầu năm". Kiểm quá tồn lấy tồn đầu bằng 0.
- **F3.** Thiết lập `overstock`: `warn` (mặc định) vẫn ghi sổ và báo số thiếu; `block` từ chối khi ghi sổ. Gửi duyệt chỉ cảnh báo ở cả hai chế độ, vì phiếu nhập có thể vào sau.
- **F4.** Nhiều dòng cùng kho và vật tư trên một phiếu thì cộng lại trước khi so.

### G. Hóa đơn

**Hàng hóa chịu thuế**
- **G1.** Danh mục lấy từ `tbldmthue_suat_banra`, chọn xong thì thuế suất tự điền và lưu mã theo dòng hóa đơn. Áp dụng cho cả mua vào và bán ra.
- **G2.** Bảng hiện có mức 0, 5, 10%, không chịu thuế và không tính thuế, **chưa có 8%**. Migration thêm mã tạm `32.8`, thuế suất 8%. Người phụ trách thuế xác nhận mã HTKK trước khi làm tệp kê khai. Nháp cũ `0% 5% 8% 10% KCT KKKNT` ghép sang `29 30 32.8 32 26 32a`.

**Không khấu trừ**
- **G3.** Đánh dấu theo từng dòng hóa đơn mua vào. Dòng này không tạo Nợ 1331.
- **G4.** Tiền thuế cộng vào giá trị hàng nhập theo tỷ lệ thành tiền, phần lẻ do làm tròn vào dòng lớn nhất. Nếu không qua kho thì cộng vào một dòng Nợ chi phí do người nhập chọn.
- **G5.** Bỏ hoặc đánh dấu lại nhiều lần cho cùng kết quả, không cộng thuế hai lần.
- **G6.** Máy chủ từ chối nếu tổng Nợ 133 lớn hơn thuế được khấu trừ, hoặc tổng thuế đã phân bổ khác tổng thuế không khấu trừ. Quy tắc này chỉ áp dụng cho phiếu có ít nhất một dòng không khấu trừ. *(Human duyệt 23/12/2026: phạm vi so hóa đơn mua vào với hạch toán được mở rộng cho mọi phiếu từ bước Gửi duyệt, xem mục CT03 trong [SPEC FEAT-BA-1712](../FEAT-BA-1712/SPEC.md).)*
- **G7.** Tờ khai 01/GTGT: `[24]` giữ toàn bộ thuế mua vào, `[25]` chỉ nhận thuế được khấu trừ. Màn Hóa đơn và CSV có thêm cột "Khấu trừ".

**Chờ phát hành**
- **G8.** Thiết lập `pending_invoice`, **mặc định tắt**. Chỉ bật sau khi người phụ trách thuế trả lời mục 8. Khi tắt, quy tắc gửi duyệt như hiện nay.
- **G9.** Khi bật, dòng hóa đơn bán ra để trống cả số và ngày được coi là chờ phát hành, được duyệt và ghi sổ. Chỉ nhập một trong hai thì bị từ chối. Doanh thu theo ngày chứng từ.
- **G10.** Sau ghi sổ, người lập hoặc người duyệt điền mẫu số, ký hiệu, số và ngày hóa đơn. Không sửa được tiền, thuế suất, ngày chứng từ. Lệch tiền thì lập chứng từ điều chỉnh.
- **G11.** Tháng của phiếu hoặc tháng của ngày hóa đơn đã khóa thì phải mở khóa trước. Không tạo đường đi vòng qua khóa sổ.
- **G12.** Điền sai thì **người duyệt** sửa lại được kèm lý do. Giá trị cũ, mới, người sửa và thời điểm được lưu trong lịch sử phiếu.
- **G13.** Hóa đơn bán ra trùng khi cùng đơn vị, ký hiệu, số và năm, không phụ thuộc MST người mua vì MST có thể trống. Hóa đơn mua vào vẫn so theo MST người bán.
- **G14.** Hóa đơn chờ phát hành chưa vào màn Hóa đơn và tổng hợp thuế cho tới khi có ngày hóa đơn.

### H. Gửi lại an toàn

- **H1.** Gửi lại đúng nội dung của phiếu đang chờ duyệt, đã duyệt hoặc đã ghi sổ thì nhận lại kết quả cũ. Hiện nay bị báo nhầm "hóa đơn đã có trong sổ".
- **H2.** Yêu cầu gửi duyệt cũ đến trễ sau khi phiếu bị trả lại không được đẩy phiếu về Chờ duyệt. FE mới gửi kèm `version`.
- **H3.** Bấm Trả lại hai lần nhận kết quả cũ, không báo 409.

---

## 3. Dữ liệu

Migration mới `src/main/resources/db/portal-voucher-entry-v1.sql`, đăng ký trong `apply-migrations.py` ngay sau `portal-voucher-data-v1`. Chạy lại nhiều lần không đổi kết quả. Kèm `rollback/portal-voucher-entry-v1-rollback.sql`.

| Đối tượng | Thay đổi |
|---|---|
| `portal_v2.voucher_kind` (mới) | `kind` PK, `code`, `name`, `menu_name`, `tabs text[]`, `partner_role` (`customer`, `supplier`, `both`, `none`), `default_payment`, `menu_order`, `entry_path`, `active`. Dữ liệu theo bảng mục B |
| `portal_v2.voucher_setting` (mới) | `mst` PK, `numbering`, `overstock`, `pending_invoice`, `version`, `updated_by`, `updated_at`, `history jsonb`. Có CHECK cho giá trị. Không có dòng nghĩa là mặc định, `version` 0 |
| `portal_v2.partner_bank_account` | Thêm `active boolean NOT NULL DEFAULT true`. Chép tài khoản đang có trên thẻ khách hàng và nhà cung cấp có MST sang bảng này; MST chưa có tài khoản mặc định thì đánh dấu một tài khoản làm mặc định. Không ghi đè dòng đã có, không sửa thẻ đối tác |
| `public.tbldmcanbo_141` | Thêm `bo_phan varchar(100)`, `trang_thai smallint NOT NULL DEFAULT 1`. Chỉ mục duy nhất `(mst, ma_vattu)`. Quy ước: `sohieutk='141'`, `ma_kho='-'`, `ma_nhom='-'`, `ma_vattu` là mã nhân viên, `ten_vattu` là tên |
| `public.tblchungtu_dtl_hoadon` | Thêm `khong_khau_tru boolean`, `ma_loai_thuesuat varchar(20)` |
| `public.tblchungtu_dtl_hoadon_banra` | Thêm `trang_thai_phat_hanh varchar(10)` (`pending`, `issued`, NULL là dữ liệu cũ đã có số), `nguon_cap_nhat varchar(10)` (`manual`, để sẵn `xml`, `provider`), `ma_tra_cuu varchar(50)`, `nguoi_cap_nhat text`, `thoi_gian_cap_nhat timestamptz` |
| `public.tbldmthue_suat_banra` | Thêm dòng `32.8` nếu chưa có mức 8% |

**Vì sao thêm `voucher_kind` thay vì mở rộng `tbldmloai_chungtu`:** bảng cũ không có mã cho 12 loại trên menu (thiếu `UNC`, dùng chung `PN` cho hai loại) và cờ của `LC` rộng hơn khả năng ghi sổ hiện tại. Bảng cũ giữ nguyên để đối chiếu.

**Hóa đơn chờ phát hành** lưu `so_hoadon=''`, `ngay_hoadon=NULL`, `trang_thai_phat_hanh='pending'`. Không nới ràng buộc `NOT NULL` của bảng cũ.

**Quyền (`grants.sql`, trong khối `BEGIN..COMMIT`):** `SELECT` trên `voucher_kind` và thu lại quyền ghi; `SELECT, INSERT, UPDATE` trên `voucher_setting`, không `DELETE`; `INSERT, UPDATE` trên `tbldmcanbo_141`; `UPDATE` trên `tblchungtu_dtl_hoadon_banra` chỉ cho các cột `mau_hoadon, kyhieu_hoadon, so_hoadon, ngay_hoadon, trang_thai_phat_hanh, nguon_cap_nhat, ma_tra_cuu, nguoi_cap_nhat, thoi_gian_cap_nhat`; `EXECUTE` cho procedure mới và `REVOKE ... FROM PUBLIC`.

**Xuất sổ của đơn vị:** thêm `tbldmcanbo_141` và `partner_bank_account` vào danh sách bảng ở `ExportService.java` và `commerce-book-v1.sql`, vì sổ cái có mã nhân viên cần tra được tên.

### 3.1 Thay đổi trong procedure hiện có

| File | Thay đổi |
|---|---|
| `portal-voucher-data-v1.sql` | `account_detail_source` thêm `employee` cho 141, bắt buộc `account_detail` cho 1388 và 3388. Hàm mới `account_detail_valid(mst, account, detail)` dùng chung cho gửi duyệt và ghi sổ, thay hai đoạn CASE trùng nhau. Đồng bộ tài khoản ngân hàng: thay `DELETE` bằng `active=false`; lưu từ phiếu không tự bật lại tài khoản đã ngừng |
| `portal-voucher-numbering-v1.sql` | `voucher_kind_code` trả `TT`, `GT`. `next_voucher_number` nhận thêm hai mã, vẫn nhận `TS+`, `TS-`. Hàm mới `assert_number_scope`. `post_voucher`: bỏ khóa TM, cảnh báo thiếu vật tư cho 152 và 1561, kiểm tồn, không khấu trừ, mã thuế, hóa đơn chờ. `purchase.change_receipt`: cấp số ở lần SAVE đầu khi `on_create` |
| `portal-review-v1.sql` | `review_submit_v1`: H1, H2, D1, G6, G9, G13, `warnings`. `review_decide_v1`: H3, `warnings`. `review_queue_v1` trả thêm `invoice_lines`. Procedure mới `review_invoice_v1` |
| `portal-work-v1.sql` | `work_save_v1`: cấp số khi `on_create`, kiểm C4. `work_list_v1`, `work_save_v1` trả thêm `voucher_number` |
| `portal-read-v1.sql` | `INVENTORY` đọc từ hàm chung `portal_v2.inventory_rows(mst, from, to)` và trả thêm `on_hand`. `PARTNER_BANKS` thêm `active`. `INVOICES` thêm `deductible`. `VAT` thêm `deductible_tax` |
| `portal-lookup-v1.sql` | `lookup_details_v1` trả nhân viên đang làm việc khi mã bắt đầu bằng 141. `lookup_accounts_v1` thêm `detail_kind` |

Procedure mới trong `portal-voucher-entry-v1.sql`: `voucher_list_v1`, `voucher_counts_v1` (cùng đọc hàm `voucher_rows` để số lượng luôn khớp danh sách), `voucher_kinds_v1`, `taxable_goods_v1`, `voucher_setting_get_v1`, `voucher_setting_save_v1`, `employee_search_v1`, `employee_save_v1`.

### 3.2 Thứ tự trong giao dịch ghi sổ

1. Cấp hoặc lấy lại số chứng từ, rồi cấp STT. Khóa STT theo (đơn vị, năm) giữ đến hết giao dịch, nên hai phiếu cùng đơn vị ghi sổ lần lượt.
2. Kiểm tồn **sau** bước 1 và trước khi ghi dòng kho. Nhờ khóa trên, hai phiếu xuất cùng lúc không cùng thấy một số tồn.
3. Ghi hạch toán, kho, hóa đơn, tài sản. Lỗi ở bất kỳ bước nào thì hủy toàn bộ, kể cả STT.

### 3.3 Kiểm kê và bổ sung số cũ

- `tools/voucher_number_audit.sql`, **chỉ đọc**, liệt kê: phiếu đã ghi sổ thiếu STT, STT trùng trong năm, thiếu số, số trùng; dòng 141, 1388, 3388 thiếu chi tiết; phiếu **đã duyệt chưa ghi sổ** sẽ vướng quy tắc mới; nhân viên trùng mã; mã thuế không ghép được.
- `tools/voucher_stt_backfill.sql`: cấp STT còn thiếu, nối sau số lớn nhất, theo ngày rồi thời điểm ghi. Bỏ qua tháng đã khóa và liệt kê riêng. Không sửa số chứng từ. Không tự chạy khi triển khai: chỉ chạy sau khi PO xem kết quả kiểm kê.
- Kết quả kiểm kê có dữ liệu khách hàng nên chỉ để ở máy chạy, không đưa vào Git.

---

## 4. Hợp đồng API

Đơn vị, năm và người dùng luôn lấy từ phiên đăng nhập, bỏ qua giá trị do client gửi. Mọi thay đổi với API cũ chỉ là thêm trường hoặc tham số. Đường dẫn dưới đây bỏ tiền tố `/api`.

### 4.1 Đọc

| API | Tham số | Mỗi dòng trả về |
|---|---|---|
| `GET /portal/voucher_kinds` | | `kind, code, name, menu_name, tabs[], partner_role, default_payment, menu_order, entry_path` |
| `GET /portal/voucher_list` | `from, to, search, ref, page, size, kind, approval, posting, invoice` | `id, source, kind, number, book_number, date, title, partner, amount, approval, posting, invoice_status, mine, review_id, document_id` |
| `GET /portal/voucher_counts` | như trên, trừ `kind`, `ref`, `page`, `size` | `kind, total, draft, pending, approved, posted` và một dòng `kind="all"` |
| `GET /portal/taxable_goods` | | `code, name, rate` (`"8"` là 8%, `null` là không tính thuế) |
| `GET /portal/inventory` | như cũ | thêm `on_hand` |
| `GET /portal/partner_banks` | thêm `status=all` | thêm `active`. Không gửi `status` thì chỉ trả tài khoản đang dùng |
| `GET /dm/accounts` | như cũ | thêm `detail_kind` (`employee` cho 141). `detail_source` của 141 vẫn là `account_detail` để FE cũ chạy được |
| `GET /dm/accounts/details?code=` | như cũ | 141 trả nhân viên, cùng tên trường như nay |

- `voucher_kinds`, `voucher_list`, `voucher_counts` và `taxable_goods` là `PortalView` mới, cùng khung `{mst, from, to, total, rows}`, không thêm route Spring.
- `source`: `work`, `review`, `receipt`, `ledger`. `approval`: `draft`, `pending`, `approved`, `returned`, hoặc `null` cho phiếu ghi sổ không qua duyệt. `posting`: `posted`, `unposted`. `invoice_status`: `pending`, `issued`, `null`. Tham số ngoài danh sách trả 400.
- `amount` là tổng hạch toán quy đổi VND. Bản nháp chưa đủ số liệu thì `null`.
- `GET /portal/documents` **giữ nguyên**. Dashboard, bộ lọc chứng từ và FE cũ vẫn dùng.

### 4.2 Ghi

**`GET`, `PUT /portal/settings/vouchers`** (hai route mới)
`{numbering, overstock, pending_invoice, version, may_edit}`. Mọi người đọc được, chỉ quản trị đơn vị ghi. Gửi lại đúng giá trị hiện có thì nhận kết quả hiện có.

**`PUT /portal/work/vouchers/{id}`**: nhận thêm `details.kindKey`, trả thêm `voucher_number`. FE cũ không gửi `kindKey` thì chưa cấp số lúc lưu, số sẽ cấp khi gửi duyệt.

**`POST /portal/voucher-reviews`**
- Nhận thêm, đều tùy chọn: `version`; `payload.header.luuTaiKhoan` (thiếu thì giữ cách tự lưu hiện nay); `payload.invoiceIn[].khongKhauTru`; `payload.stockIn[].thueKhongKhauTru`; `payload.entries[].thueKhongKhauTru`; `hangHoaChiuThue` là mã danh mục hoặc mã cũ.
- Trả thêm `invoice_status` và `warnings: [{code, message, tab, line}]` với `code` là `stock_short`, `stock_detail_missing`.

**`POST /portal/voucher-reviews/{id}`**: trả thêm `warnings` khi ghi sổ.

**`POST /portal/voucher-reviews/{id}/invoice`** (một route mới)
```json
{"version": 4, "line": 1, "mauHoaDon": "1", "kyHieu": "C26TBB", "soHoaDon": "125", "ngayHoaDon": "2026-12-16", "maTraCuu": "", "reason": ""}
```
Trả `{state, version, invoice_status, invoice_lines}`. Có trường khác trong body thì trả 400. Gửi lại cùng giá trị cho dòng đã điền thì nhận kết quả cũ, không tăng `version`. Khác giá trị thì cần người duyệt và `reason`.

**`POST /dm/upsert`**: `bank_accounts[].active` (thiếu thì là `true`). `table_code="tbldmcanbo_141"` nhận `{ma, ten, bo_phan, chuc_vu, trang_thai, is_new}`. `POST /dm/search` với cùng `table_code` trả danh sách có phân trang. Giữ khung trả về `errorCode` hiện có của `/dm`.

### 4.3 Lỗi

Khung mới, giữ `message` như cũ nên FE hiện tại vẫn hiện đúng:
```json
{"message": "Dòng 2 · Chi tiết Nợ TK 141 chưa chọn nhân viên.", "code": "validation_failed", "errors": [{"tab": "entries", "line": 2, "field": "chiTietNo"}]}
```

| HTTP | `code` |
|---|---|
| 400 | `validation_failed`, `period_locked` |
| 403 | `not_allowed` |
| 404 | `not_found` |
| 409 | `version_conflict`, `number_locked`, `invoice_duplicate`, `invoice_already_issued`, `stock_short`, `period_locked` |

- SQL gửi `code` và `errors` qua `DETAIL` dạng JSON. Java chỉ chuyển tiếp, không suy từ câu chữ. `errors` bắt buộc với các kiểm tra mới của SPEC này.
- Mã HTTP của lỗi cũ giữ nguyên. Vì vậy `period_locked` có thể là 400 hoặc 409 tùy nơi phát hiện, và FE xét `code`, không xét mã HTTP.
- Hết thời gian chờ hoặc 5xx: gửi lại **cùng `id` và cùng nội dung**. 400, 403, 404, 409: không tự gửi lại.

---

## 5. Giao diện

Giữ khung màn hiện có. Không thêm hộp thoại nhập liệu, biểu mẫu nằm ngay trong trang. Câu chữ theo `portal-style.spec.js`.

| Màn | Thay đổi |
|---|---|
| `Sidebar/navigation.js`, `index.vue`, `SidebarItem.vue` | Nhóm "Sổ chứng từ" 12 mục, số lượng, trạng thái sáng, dùng được khi thu gọn và ở chế độ tối |
| `views/portal/Documents.vue` (mới) | Màn danh sách mục A. `PortalTable` vẫn phục vụ các sổ khác. Địa chỉ cũ `/portal/documents?ref=...` vẫn đúng |
| `store/modules/vouchers.js` (mới) | Danh mục loại, số lượng, thiết lập. Xóa khi đổi đơn vị, năm, tài khoản. Khi `voucher_kinds` lỗi thì menu vẫn hiện theo khai báo sẵn và màn nhập có nút Tải lại |
| `Drafts.vue`, `voucher-fields.js`, `voucher-assist.js`, `voucher-draft.js` | TAB và mặc định theo danh mục, bỏ khóa tiền mặt, dòng trạng thái số, cột Tồn, ô Không khấu trừ, chọn nhân viên, hỏi lưu tài khoản, cảnh báo sau khi gửi |
| `VoucherReviews.vue` | Nhãn Chờ phát hành, phần điền hóa đơn trong trang, cảnh báo tồn trước khi ghi sổ |
| `VoucherSettings.vue` (mới) `/portal/voucher-settings` | Ba thiết lập. Người không có quyền chỉ xem. Nằm trong "Kết nối & quản trị". Cạnh lựa chọn chờ phát hành có dòng nhắc hỏi người phụ trách thuế |
| `dm-nhan-vien/index.vue` (mới) `/dm-nhan-vien` | Danh mục Nhân viên, nằm trong "Quản lý danh mục" |
| `CustomerForm`, `SupplierForm` và màn chi tiết | Ngừng dùng và dùng lại tài khoản ngân hàng |
| `Reports.vue`, `catalog.js` | Chỉ tiêu `[25]`, cột Khấu trừ |
| Router | `/portal/documents/:kind?`, `/nhap/phieuxuatvattucongcu`, hai màn mới ở trên |

Mở một dòng trong danh sách: nháp hoặc bị trả lại của mình mở màn nhập; phiếu duyệt mở màn Duyệt; phiếu mua hàng mở màn mua hàng; phiếu cũ không qua duyệt mở Chi tiết hạch toán.

Prototype khác tài liệu ở ba điểm, SPEC theo tài liệu: prototype cho gõ tay số chứng từ, luôn chặn xuất quá tồn, và mở màn tài sản khi tạo phiếu tăng, giảm. Ở đây ba loại tài sản mở thẳng màn nhập đã có.

---

## 6. Tương thích và bảo mật

**Tương thích**
- BE mới chạy được với FE đang chạy (`805ce395`). Triển khai theo thứ tự: migration, BE, FE.
- Hành vi FE cũ sẽ khác ở các điểm có chủ đích: thiếu cả hai tên bị từ chối; 141, 1388, 3388 thiếu chi tiết bị từ chối; hóa đơn bán ra trùng ký hiệu và số bị từ chối dù khác MST người mua.
- Phiếu đã duyệt trước khi triển khai mà thiếu chi tiết mới sẽ không ghi sổ được, và hiện không trả lại được phiếu đã duyệt. Vì vậy phải chạy kiểm kê 3.3 trước, số phiếu loại này phải bằng 0.

**Bảo mật**

| Nguy cơ | Cách chặn |
|---|---|
| Đọc hoặc sửa phiếu, nhân viên, thiết lập của đơn vị khác | Mọi câu truy vấn lọc `mst` từ phiên. Có test hai đơn vị cho từng API mới |
| Đoán `id` để điền hóa đơn phiếu của người khác | Phải là thành viên của đơn vị và là người lập hoặc người duyệt. Sai thì 404 |
| Sửa tiền qua API điền hóa đơn | Từ chối trường lạ. Quyền `UPDATE` của DB chỉ mở cho cột tham chiếu |
| Lộ bản nháp qua số lượng | `voucher_counts` và `voucher_list` dùng chung một hàm có điều kiện người lập |
| Tự nới kiểm soát | Thiết lập chỉ quản trị sửa, có `version` và lịch sử |
| Chèn SQL qua bộ lọc | Giá trị lọc so với danh sách cho phép và truyền bằng tham số |

---

## 7. Tiêu chí nghiệm thu

| Mã | Tiêu chí |
|---|---|
| AC-01 | Phiếu chi đầu tiên ngày 2027 nhận `PC27-1`, phiếu thu đầu tiên nhận `PT27-1` |
| AC-02 | Hai người duyệt hai phiếu chi cùng lúc nhận hai số khác nhau |
| AC-03 | Mọi phiếu ghi sổ mới có STT, không trùng trong năm. Ghi sổ lỗi giữa chừng không mất STT |
| AC-04 | `on_create`: số hiện sau lần lưu đầu và không đổi tới khi ghi sổ. Gửi lại lần lưu không sinh số thứ hai. Đổi loại hoặc năm bị `number_locked` |
| AC-05 | Phiếu tăng tài sản mới nhận `TT27-1`. Phiếu `TS+` đã có số ghi sổ với số cũ |
| AC-06 | Gọi thẳng máy chủ không có cả tên đơn vị và người giao dịch bị 400. Chỉ có một trong hai thì được |
| AC-07 | Dòng 141 không có nhân viên, hoặc nhân viên của đơn vị khác, hoặc đã ngừng dùng, bị từ chối. Tương tự với 1388, 3388 |
| AC-08 | Phiếu chi và Phiếu nhập có Nợ 1561 mà không có dòng vật tư nối tới: gửi duyệt và ghi sổ được, cả hai lần đều có cảnh báo `stock_detail_missing`. Có dòng vật tư thì không cảnh báo |
| AC-09 | Số tồn trên phiếu bằng số tồn cuối ở Nhập - xuất - tồn cùng kho, cùng ngày. Vật tư chưa khai đầu năm có ghi chú |
| AC-10 | Tồn 10, hai phiếu cùng xuất 8, chế độ `block`: một phiếu ghi sổ, một phiếu bị `stock_short`. Chế độ `warn`: cả hai ghi sổ và có cảnh báo |
| AC-11 | Hóa đơn mua 1.000.000 đ, thuế 10%, không khấu trừ: không có dòng 1331, giá trị hàng nhập 1.100.000 đ. Đánh dấu rồi bỏ rồi đánh dấu lại cho cùng kết quả |
| AC-12 | Không khấu trừ với 3 dòng hàng lẻ và ngoại tệ: tổng phân bổ đúng bằng tiền thuế |
| AC-13 | `pending_invoice` tắt: bán hàng thiếu số hóa đơn bị từ chối như nay. Bật: ghi sổ được. Điền hóa đơn sau không đổi ngày chứng từ, số tiền và STT |
| AC-14 | Điền hóa đơn khi tháng đã khóa bị `period_locked`. Gửi lại cùng giá trị nhận kết quả cũ. Người lập sửa lại bị 403, người duyệt sửa lại cần lý do |
| AC-15 | Menu có đủ 12 mục đúng thứ tự. Tổng 12 mục cộng phiếu cũ ngoài danh mục bằng "Tất cả". Số trên menu bằng `total` của danh sách cùng bộ lọc |
| AC-16 | Phiếu vừa có nháp vừa đã gửi duyệt chỉ hiện một dòng. Người khác không thấy và không đếm được bản nháp của tôi |
| AC-17 | Bấm menu, tải lại trang, nút Quay lại đều giữ đúng loại. Dùng được bằng bàn phím và ở bề rộng 390 px |
| AC-18 | Phiếu chi đổi sang Chuyển khoản ghi sổ được và lưu đúng hình thức. Thiếu TK 111 vẫn bị từ chối |
| AC-19 | Ngừng dùng một tài khoản: không còn trong tra cứu trên phiếu, phiếu cũ không đổi. FE cũ lưu đối tác không làm mất tài khoản đã ngừng. Tài khoản cũ trên thẻ đối tác cũng ngừng dùng được |
| AC-20 | Gửi lại sau khi đã ghi sổ nhận kết quả cũ. Yêu cầu cũ đến sau khi bị trả lại nhận `version_conflict`. Trả lại hai lần nhận kết quả cũ |
| AC-21 | FE hiện tại với BE mới: lập, lưu, gửi duyệt, duyệt, ghi sổ phiếu chi và bán hàng thành công |
| AC-22 | 20.000 phiếu trong một năm: `voucher_list` và `voucher_counts` dưới 1 giây trên DB test. FE hết thời gian chờ sau 5 giây |
| AC-23 | Migration chạy hai lần cho cùng kết quả. Rollback đưa procedure về bản nền, giữ dữ liệu đã nhập |
| AC-24 | Tờ khai 01/GTGT có `[25]` nhỏ hơn `[24]` đúng bằng thuế không khấu trừ |

---

## 8. Câu hỏi cho người phụ trách thuế

Không chặn lập trình. Câu 1 phải có trả lời trước khi bật `pending_invoice` cho đơn vị thật.

1. Phiếu "Chờ phát hành" lên bảng kê bán ra theo ngày chứng từ hay ngày hóa đơn? SPEC tạm theo **ngày hóa đơn**, đúng cách các màn thuế hiện nay. Chọn khác thì sửa điều kiện ngày ở hai view `INVOICES` và `VAT`.
2. Mã HTKK cho thuế suất 8%?
3. Điều kiện không khấu trừ. SPEC để kế toán tự đánh dấu, không tự suy ra.

---

## 9. Quyết định của PO tại Human Gate 1 (15/12/2026)

| # | Điểm | Quyết định |
|---|---|---|
| 1 | TK 1388, 3388 luôn phải có chi tiết | Giữ |
| 2 | TK 152, 1561 thiếu dòng vật tư | **Đổi:** chỉ cảnh báo ở mọi loại phiếu |
| 3 | "Chờ phát hành" mặc định tắt | Giữ |
| 4 | Tháng đã khóa thì phải mở khóa mới điền được hóa đơn | Giữ |
| 5 | LC, PX, KH để trống hình thức thanh toán | Giữ |
| 6 | Ô "Không khấu trừ" trên màn Mua hàng chưa thanh toán | **Để sau** |

Các điểm đội phát triển suy luận từ yêu cầu của anh Chung nằm ở `DIEM-SUY-LUAN-GUI-ANH-CHUNG.md`. Anh Chung trả lời khác thì cập nhật SPEC và trình PO lại trước khi đổi mã.
