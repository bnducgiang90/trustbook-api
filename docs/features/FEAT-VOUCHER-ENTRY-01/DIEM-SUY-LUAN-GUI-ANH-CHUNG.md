# Sửa nhập chứng từ: các điểm cần anh Chung xem lại

Ngày 15/12/2026, bổ sung phần E ngày 16/12/2026 · Dựa trên file anh trả lời ngày 14/12/2026

Khi chuyển các câu trả lời của anh thành cách làm cụ thể, có những chỗ file chưa nói rõ nên đội phát triển phải tự hiểu thêm, và có vài chỗ đang làm khác ý anh. File này ghi lại hết để anh kiểm tra.

**Cách trả lời:** anh chỉ cần ghi số của điểm muốn sửa và cách anh muốn. Đội đã bắt đầu làm theo cách ghi dưới đây, nên anh trả lời phần A và B càng sớm càng tốt.

---

## A. Ba câu cần anh hoặc người phụ trách thuế trả lời

**1. Hóa đơn "Chờ phát hành" kê khai vào tháng nào?**
- Anh ghi: ngày chứng từ giữ nguyên, chỉ ngày hóa đơn thay đổi.
- Còn thiếu: ví dụ phiếu bán ngày 30/11, hóa đơn ngày 02/12. Doanh thu trên sổ vào tháng 11. Vậy bảng kê thuế bán ra lấy tháng 11 hay tháng 12?
- Đang làm: bảng kê theo **ngày hóa đơn**, tức tháng 12. Chức năng này **đang để tắt** cho tới khi có câu trả lời.

**2. Thuế suất 8% dùng mã nào của HTKK?**
- Anh ghi: danh mục hàng hóa chịu thuế theo bảng `tbldmthue_suat_banra` để khớp với HTKK.
- Còn thiếu: bảng này có 0%, 5%, 10%, không chịu thuế và không tính thuế, **chưa có 8%**.
- Đang làm: thêm mức 8% với mã tạm `32.8`. Cần mã đúng trước khi làm tệp kê khai.

**3. Có ô "Không khấu trừ" không, và tiền thuế đưa vào đâu?**
- Anh chưa trả lời câu Q5.1b.
- Đang làm: có ô đánh dấu trên từng dòng hóa đơn mua vào, kế toán tự đánh dấu. Dòng này không ghi Nợ 1331. Tiền thuế cộng vào giá trị hàng nhập, hoặc vào tài khoản chi phí nếu không qua kho.
- Ví dụ: mua hàng 1.000.000 đ, thuế 10%, không khấu trừ thì giá trị hàng nhập là 1.100.000 đ.
- Màn "Mua hàng chưa thanh toán" chưa có ô này, sẽ làm sau. Trong lúc chờ, kế toán dùng Phiếu nhập vật tư và ghi Có 331.

---

## B. Những chỗ đang làm khác ý anh

**4. Hình thức thanh toán mặc định**
- Anh ghi: mặc định chuyển khoản với mọi loại chứng từ.
- Đang làm: Phiếu thu và Phiếu chi tiền mặt mặc định **Tiền mặt**. Lưu chuyển nội bộ, Xuất kho, Khấu hao để **trống** vì không có thanh toán. Các loại còn lại là Chuyển khoản.
- Loại nào kế toán cũng đổi được trên phiếu.

**5. Lưu tài khoản ngân hàng của đối tác**
- Anh ghi: tất cả số tài khoản từng giao dịch theo MST đều được lưu lại.
- Đang làm: gõ tài khoản mới thì phần mềm **hỏi** "Lưu tài khoản này cho lần sau?". Không trả lời thì chỉ ghi trên phiếu. Lý do là tránh lưu nhầm số gõ sai.
- Tài khoản không dùng nữa thì chuyển sang "Ngừng dùng", không xóa.
- Đối tác không có MST thì chỉ lưu được một tài khoản trên thẻ đối tác.

**6. Khóa sổ**
- Anh ghi: không cần khóa sổ; nếu có thì phải cho người có thẩm quyền mở lại.
- Đang làm: giữ chức năng khóa sổ theo tháng đã có, quản trị đơn vị mở lại được và phải ghi lý do. Đơn vị không muốn dùng thì không cần khóa.
- Hệ quả: nếu tháng đã khóa thì phải mở khóa rồi mới điền được số hóa đơn phát hành sau.

**7. TAB của từng loại chứng từ**
- Anh ghi: theo bảng `tbldmloai_chungtu`.
- Đang làm theo bảng của anh, trừ hai chỗ:
  - **Chứng từ ghi sổ** vẫn giữ TAB Hóa đơn mua vào, vì màn hiện nay đang dùng để nhập hóa đơn dịch vụ.
  - **Lưu chuyển nội bộ** chưa có TAB tăng, giảm tài sản, vì phần ghi sổ chưa xử lý trường hợp này.

---

## C. Những chỗ file chưa nói rõ, đội tự hiểu

### Số chứng từ

**8. Lúc nào cấp số?** Mặc định cấp **khi duyệt**. Đơn vị có thể chọn cấp ngay khi lập. STT luôn cấp khi ghi sổ. Không cho gõ tay số. Phiếu đã có số thì không đổi loại và không chuyển sang năm khác; muốn đổi thì bỏ phiếu và lập phiếu mới. Số bị trống sẽ xử lý bằng chức năng đánh số lại.

**9. Ký hiệu tăng, giảm tài sản.** Phiếu mới dùng `TT` và `GT` đúng bảng của anh, thay cho `TS+` và `TS-`. Phiếu cũ giữ nguyên số.

### Đối tượng và chi tiết tài khoản

**10. Tên đơn vị hoặc người giao dịch.** Anh ghi phải có một trong hai, khách lẻ thì ghi "Khách lẻ". Đội áp dụng cho **mọi loại chứng từ**. Lưu chuyển nội bộ và Khấu hao không có đối tác nên phần mềm điền sẵn tên người lập, sửa được.

**11. TK 1388 và 3388.** Anh ghi phải theo dõi phải thu của ai, phải trả cho ai. Trong bản dữ liệu ngày 25/11/2026, cột `chitiet_doituong` của hai tài khoản này đang bằng 0. Đội hiểu theo ý anh: **luôn bắt buộc chọn chi tiết**, lấy từ bảng `tbldmtaikhoan_chitiet`. Đơn vị chưa khai chi tiết thì quản trị đơn vị phải khai trước.

**12. TK 141.** Anh ghi theo nhân viên và đã mở bảng riêng. Đội hiểu đó là bảng `tbldmcanbo_141`, hiện chưa có dữ liệu. Đội thêm màn danh mục Nhân viên gồm mã, tên, bộ phận, chức vụ, trạng thái. Chưa làm hệ số lương và phụ cấp. Số dư tạm ứng đầu kỳ theo từng người cũng chưa có trên màn này.

**13. TK 152 và 1561.** Nếu dòng hạch toán không kèm dòng vật tư thì phần mềm **chỉ cảnh báo**, vẫn cho ghi sổ. Lý do là có khoản chỉ cộng giá trị, ví dụ phí vận chuyển hàng mua.

### Kho

**14. Số tồn khi xuất.** Anh muốn thấy số tồn và giá vốn theo kho đang chọn. Phần này có **số tồn** trước; giá vốn sẽ có cùng chức năng tính giá vốn ở phần làm sau. Xuất quá tồn thì mặc định cảnh báo, vì phiếu nhập có thể được nhập sau. Đơn vị có thể chọn chặn.

### Hóa đơn

**15. Sửa hóa đơn sau khi ghi sổ.** Chỉ điền được mẫu số, ký hiệu, số và ngày hóa đơn. Không đổi được số tiền và thuế suất. Nếu hóa đơn lệch tiền thì lập chứng từ điều chỉnh. Điền sai số thì người duyệt sửa lại được, kèm lý do.

**16. Hóa đơn bán ra trùng.** Vì MST người mua có thể để trống, phần mềm coi là trùng khi cùng ký hiệu, số và năm trong một đơn vị, không xét người mua.

### Menu Sổ chứng từ

**17. 12 mục con.** Phiếu thu, Phiếu chi, Chứng từ ngân hàng, Mua hàng chưa thanh toán, Bán hàng thu tiền sau, Phiếu nhập vật tư, Lưu chuyển nội bộ, Tăng tài sản, Giảm tài sản, Chứng từ ghi sổ, Phiếu xuất kho, Khấu hao và phân bổ tháng. Phiếu trả tiền nhà cung cấp lập từ màn mua hàng nằm trong **Chứng từ ngân hàng**.

---

## D. Đã thống nhất nhưng làm ở phần sau

- Đánh số lại chứng từ.
- Dùng chung một mã cho khách hàng và nhà cung cấp.
- Một vật tư nằm ở nhiều kho.
- Tính giá vốn, mặc định bình quân sau mỗi lần nhập.
- Thêm nhanh vật tư trên phiếu. Câu Q4c anh chưa trả lời, xem điểm 21.

Kết nối hóa đơn điện tử VNPT hoặc FPT là dự án riêng, chưa nằm trong hai phần này.

---

## E. Cách làm dự kiến cho phần sau (bổ sung 16/12/2026)

Các điểm này chưa lập trình. Anh muốn khác thì báo số của điểm, đội sẽ sửa tài liệu trước khi làm.

**18. Chọn đối tác khi danh sách dài.** Khi gộp khách hàng và nhà cung cấp vào một danh mục, phiếu bán chỉ hiện Khách hàng, phiếu mua chỉ hiện Nhà cung cấp. Có nút "Xem tất cả" để chọn đối tác bất kỳ.

**19. Ghép đối tác trùng.** Phần mềm chỉ tự ghép khi cùng MST, cùng tên và thông tin không mâu thuẫn. Trường hợp khác để quản trị đơn vị xem và quyết định, ghép nhầm thì hoàn tác được. Sổ đã ghi không bị sửa. Công nợ 131 và 331 của cùng một đối tác vẫn để riêng, không tự bù trừ.

**20. Giá vốn.** Tính bình quân sau mỗi lần nhập, theo **từng kho**. Các phương pháp khác làm sau. Chỉ đổi phương pháp từ đầu năm.

**21. Thêm nhanh vật tư trên phiếu.** Có, cho người được sửa danh mục.

**22. Mã kho `1` và `01`.** Phần mềm không tự coi là một kho. Kế toán từng đơn vị chọn gộp hay để riêng.
