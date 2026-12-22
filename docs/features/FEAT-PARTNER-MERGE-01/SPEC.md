# SPEC · Gộp khách hàng và nhà cung cấp (`FEAT-PARTNER-MERGE-01`)

| Thuộc tính | Giá trị |
|---|---|
| Feature ID | `FEAT-PARTNER-MERGE-01` · task `TASK-C1-BE`, `TASK-C1-FE`, `TASK-C1-REV` |
| Trạng thái | **Rev 1.1 · APPROVED tại Human Gate 1** · PO duyệt 16/12/2026. Đang lập trình. Rev 1.1 chỉ làm rõ kỹ thuật ở mục 4.2, 4.3, 5.2 theo câu hỏi của worker BE, không đổi nghiệp vụ |
| Vị trí | Việc đầu tiên của Đợt 2. Kế hoạch chung: `PLAN.md`, cùng thư mục |
| Nguồn yêu cầu | `docs/input/Phân rã scope 15-12-2026.md`: mục #11, GD11, GD12, TT10, DB9, DB10, TH5, mục 4.5 và câu 11. PO chốt theo đề xuất ngày 16/12/2026 |
| Mã nền | BE `f1a23c7a4abcc0b15d2bf052f8f7721345a877a0` · FE `01c89569bb012afc3f3a13504f0436ea8e9e0ad1`, nhánh `feature/trustbook-commerce`, đã có Đợt 1. Khảo sát ở BE `9437a42`, FE `5d9e19b`; từ đó tới mã nền chỉ thêm tài liệu |
| Mức rủi ro | Cao: đổi danh mục gốc, chạm báo cáo công nợ và chuyển dữ liệu cũ |

---

## 1. Phạm vi

### 1.1 Làm

1. Một danh mục **Đối tác** dùng chung, có vai trò Khách hàng, Nhà cung cấp hoặc cả hai.
2. Chuyển hai danh mục cũ sang danh mục mới, giữ được mã cũ để truy ngược.
3. Màn **Ghép đối tác trùng**: xem gợi ý, so sánh, chọn thông tin giữ lại, ghép, hoàn tác.
4. Màn nhập chứng từ chọn đối tác theo vai trò, có nút "Xem tất cả".
5. Báo cáo công nợ và các sổ hiện tên đối tác, cộng theo đối tác chung.

### 1.2 Không làm

- Không bù trừ số dư 131 với 331 của cùng một đối tác.
- Không sửa mã đối tác trên các dòng sổ đã ghi.
- Không thêm số dư đầu kỳ vào màn "Phát sinh công nợ đối tác". Màn này vẫn chỉ tính phát sinh.
- Không đổi sổ thu chi của hộ kinh doanh (`commerce`). Phần đó lưu tên đối tác dạng chữ.
- Không xóa hai bảng cũ. Xem xét ở một đợt dọn dẹp sau.

---

## 2. Hiện trạng đã kiểm trong mã

| # | Thấy gì | Hệ quả |
|---|---|---|
| H1 | Khách hàng (`tbldmkhachhang`) và nhà cung cấp (`tbldmnhacungcap`) là hai bảng cùng cấu trúc, khóa `(id, mst)`. Nhập CSV đánh số `1, 2, 3…` **riêng cho từng bảng** | Mã `5` ở hai bảng có thể là hai công ty khác nhau |
| H2 | Dòng hạch toán chỉ lưu mã ở `doituong_no`, `doituong_co`, không lưu mã đó thuộc bảng nào. Có dòng lưu MST thay cho mã, vì máy chủ chấp nhận cả hai | Phải suy ra nguồn theo tài khoản và loại chứng từ |
| H3 | Màn Mua hàng lấy nhà cung cấp từ bảng **khách hàng** có cờ `nha_cungcap`. Phiếu ở màn nhập chung lấy từ bảng **nhà cung cấp**. Cả hai cùng ghi vào TK 331 | **Báo cáo công nợ 331 hiện có thể cộng nhầm hai công ty trùng mã, hoặc tách một công ty thành hai dòng.** Gộp danh mục sẽ sửa lỗi này |
| H4 | Màn "Phát sinh công nợ đối tác" chỉ hiện mã, không hiện tên | Kế toán khó đối chiếu |
| H5 | Màn Đối tác đang ghép tạm khách hàng và nhà cung cấp cùng MST khi hiển thị, chỉ khi mỗi bên có đúng một dòng | Đây là cơ sở để tự ghép ở 4.2 |
| H6 | Bảng `tblkhachhang_nhacungcap` đã có sẵn trong DB, cùng cấu trúc, không có mã nào dùng | Dùng lại bảng này, không tạo bảng thứ ba |
| H7 | Tài khoản ngân hàng, người giao dịch và hộp thư hóa đơn khóa theo MST | Không phải chuyển |
| H8 | Trigger `period_guard` chặn sửa dòng sổ của tháng đã khóa | Sửa mã trên sổ cũ là không khả thi và không an toàn |

H3 đọc từ mã nguồn. Chưa biết dữ liệu thật trên UAT có bao nhiêu dòng bị ảnh hưởng; công cụ kiểm kê ở 4.4 sẽ trả lời trước khi chuyển.

---

## 3. Yêu cầu nghiệp vụ

### A. Danh mục Đối tác

- **A1.** Mỗi đối tác có một **mã đối tác** duy nhất trong đơn vị, tối đa 15 ký tự (bằng độ dài cột `ma_dv` trên chứng từ). Để trống thì hệ thống cấp `DT00001`, `DT00002`… Mã không sửa được sau khi lưu.
- **A2.** Vai trò: Khách hàng, Nhà cung cấp, hoặc cả hai. Phải có ít nhất một.
- **A3.** Dư đầu của phần phải thu và phần phải trả lưu riêng.
- **A4.** Thêm đối tác có MST đã tồn tại: báo các đối tác đang có và cho mở để sửa. Vẫn tạo được nếu người dùng xác nhận đây là chi nhánh hoặc đơn vị khác. MST trống hoặc `-` không xét trùng.
- **A5.** Không xóa, chỉ ngừng dùng. Đối tác ngừng dùng không chọn được trên phiếu mới, phiếu và báo cáo cũ không đổi.
- **A6.** Quyền thêm, sửa, ngừng dùng giữ như hai danh mục hiện nay.

### B. Chọn đối tác khi nhập chứng từ

- **B1.** Danh sách mặc định lọc theo chiều của loại chứng từ: bên bán hàng thấy Khách hàng, bên mua thấy Nhà cung cấp. Có nút **"Xem tất cả"**.
- **B2.** Ô chi tiết TK 131 mặc định lọc Khách hàng, TK 331 lọc Nhà cung cấp, cũng có "Xem tất cả".
- **B3.** TK 131 và 331 nhận mọi đối tác đang dùng. Khi **ghi sổ**, đối tác chưa có vai trò tương ứng thì hệ thống tự thêm vai trò và ghi lịch sử. Kế toán không phải quay lại danh mục.
- **B4.** Phiếu nháp và phiếu chờ duyệt đang chứa mã cũ vẫn mở, gửi, duyệt và ghi sổ được. Máy chủ đổi sang mã mới khi ghi sổ.

### C. Ghép đối tác trùng

- **C1.** Gợi ý ghép khi cùng MST, xếp theo nhóm. Đối tác không có MST chỉ được gợi ý khi trùng tên (bỏ dấu, bỏ khoảng trắng thừa), và có nhãn "Cần kiểm tra".
- **C2.** Người dùng cũng tự chọn được 2 đến 10 đối tác để ghép, không cần có gợi ý.
- **C3.** Trước khi ghép phải xem bản so sánh: thông tin từng bên, số dòng phát sinh, phát sinh Nợ và Có của 131, 331, và kết quả sau khi ghép. Thông tin khác nhau thì chọn giữ bên nào.
- **C4.** Ghép xong, các mã cũ trỏ về đối tác giữ lại. Vai trò và dư đầu được cộng gộp, **131 và 331 vẫn tách riêng**.
- **C5.** **Hoàn tác** được, cần ghi lý do. Phiếu ghi sổ sau khi ghép vẫn thuộc đối tác giữ lại. Chỉ hoàn tác được lần ghép gần nhất của đối tác đó.
- **C6.** Chỉ quản trị đơn vị được ghép và hoàn tác. Mọi lần đều có lịch sử: ai, lúc nào, ghép mã nào, đã giữ và đã bỏ thông tin gì.
- **C7.** Ghép được cả khi có tháng đã khóa, vì không dòng sổ nào bị sửa và tổng theo tài khoản không đổi.

### D. Báo cáo

- **D1.** "Phát sinh công nợ đối tác" có thêm mã, tên và MST đối tác, cộng theo đối tác chung. 131 và 331 là hai dòng riêng.
- **D2.** Dòng có mã không xác định được đối tác thì hiện nguyên mã cũ với nhãn **"Chưa xác định"**. Không đoán, không bỏ khỏi tổng.
- **D3.** Sổ tài khoản và Chi tiết hạch toán có thêm tên đối tượng cạnh mã.
- **D4.** Tổng phát sinh 131 và tổng phát sinh 331 của mọi kỳ **không đổi** so với trước khi chuyển.

---

## 4. Dữ liệu

### 4.1 Cấu trúc

**`public.tblkhachhang_nhacungcap`** (dùng lại, khóa `(id, mst)`)
- Dùng các cột có sẵn. `khach_hang`, `nha_cungcap` là vai trò. `du_no`, `du_co` là dư đầu phần phải thu.
- Thêm `du_no_ncc`, `du_co_ncc` (dư đầu phần phải trả), `email varchar(254)`, `trang_thai smallint default 1`, `gop_vao varchar(20)` (đối tác giữ lại), `version integer default 1`, `created_at`, `updated_at`, `updated_by`.
- Ràng buộc: có ít nhất một vai trò; `gop_vao` khác chính nó và trỏ tới đối tác chưa bị ghép.
- Chỉ mục `(mst, mst_kh_ncc)` và `(mst, gop_vao)`.

**`portal_v2.partner_alias`** (mới, giữ lâu dài)
`(mst, source, old_id)` là khóa chính, `partner_id` là đối tác gốc. `source` là `customer` hoặc `supplier`. Chỉ thêm, không sửa.

**`portal_v2.partner_merge`** (mới)
`id uuid`, `mst`, `kept_id`, `merged_ids text[]`, `kept_values jsonb`, `before jsonb`, `actor`, `at`, `undone_by`, `undone_at`, `undo_reason`.

### 4.2 Chuyển dữ liệu

Migration `portal-partner-v1.sql`, chạy lại nhiều lần cho cùng kết quả:

1. Nếu `tblkhachhang_nhacungcap` có dòng **không có trong `partner_alias` và `updated_by` đang trống** thì **dừng và báo**, không ghi đè dữ liệu lạ. Đối tác tạo trên BE mới không có `partner_alias` nhưng luôn có `updated_by`, nên chạy lại migration không bị dừng. Kiểm xong thì đặt `updated_by` thành `NOT NULL`.
2. Mỗi dòng cũ thành một đối tác và một dòng `partner_alias`. Vai trò lấy theo bảng gốc, cộng thêm cờ vai trò đang bật trên dòng đó.
3. **Giữ mã cũ** làm mã đối tác khi mã đó không tồn tại ở bảng còn lại của cùng đơn vị và dài tối đa 15 ký tự. Mã có ở cả hai bảng thì **cả hai dòng đều nhận mã mới** `DT…`, kể cả khi là cùng một công ty. Nhờ vậy một mã cũ không bao giờ chỉ nhầm người, kể cả sau khi hoàn tác.
4. **Tự ghép** một cặp khi đủ cả ba: cùng MST và mỗi bảng có đúng một dòng với MST đó; trùng tên sau khi chuẩn hóa; địa chỉ, điện thoại, email không mâu thuẫn. Lần tự ghép có lịch sử và hoàn tác được như ghép tay.
5. Mọi trường hợp khác giữ riêng và đưa vào danh sách gợi ý.

Mã cũ vẫn tìm được ở ô tìm kiếm của màn Đối tác.

### 4.3 Tra mã cũ sang đối tác

Một hàm chung `portal_v2.partner_resolve(mst, source, code)`, và một bản theo tập dòng cho báo cáo. Thứ tự:

1. `partner_alias` theo `(mst, source, code)`.
2. Mã đối tác hiện hành.
3. MST: lấy **mọi** đối tác của đơn vị mang MST đó, kể cả đối tác đã bị ghép, đưa từng đối tác về đối tác giữ lại, và chỉ nhận khi ra **đúng một** kết quả. Ra từ hai trở lên thì coi như không thấy. Đối tác giữ lại đổi sang MST khác lúc ghép thì MST trước khi ghép (trong `partner_merge.before` của lần ghép chưa hoàn tác) vẫn được tính là của đối tác đó.
4. Không thấy thì trả `null`, báo cáo hiện "Chưa xác định".

Kết quả luôn đi tiếp theo `gop_vao`. `source` của một dòng sổ: TK `131*` là `customer`; TK `331*` là `customer` nếu chứng từ thuộc `purchase.receipt` hoặc `purchase.payment`, còn lại là `supplier`.

Mã cấp mới hoặc người dùng tự gõ không được trùng với bất kỳ `old_id` nào của đơn vị.

### 4.4 Công cụ, chỉ đọc

- `tools/partner_audit.sql`: theo từng đơn vị, số khách hàng, nhà cung cấp, cặp tự ghép được, cặp cần người xem, mã trùng giữa hai bảng, số dòng 331 có nguy cơ cộng nhầm (H3), số dòng không xác định được.
- `tools/partner_balance_compare.sql`: so phát sinh 131, 331 theo tài khoản và theo từng đối tác gốc, trước và sau. Chênh lệch theo tài khoản phải bằng 0. Chênh lệch theo đối tác phải giải thích được bằng danh sách mã trùng ở H3.

### 4.5 Quy tắc ghi

- Sau khi chuyển, không đường nào của ứng dụng còn ghi vào hai bảng cũ. `grants.sql` thu hồi `INSERT`, `UPDATE`, `DELETE` của tài khoản ứng dụng trên hai bảng đó, kể cả qua API danh mục chung `/cate/*`.
- Ghép, hoàn tác, cấp mã khóa theo đơn vị trong cùng giao dịch, để hai người ghép cùng lúc không tạo vòng.
- Ghi sổ lưu mã đối tác chung vào `doituong_no`, `doituong_co` và `ma_dv`. Nội dung phiếu đã gửi duyệt không bị sửa.

### 4.6 Quay lui

File rollback đưa procedure về bản nền, chép các đối tác tạo hoặc sửa sau khi chuyển về lại hai bảng cũ theo vai trò, trả lại quyền ghi. Mã không trùng nhờ quy tắc 4.2. Bảng mới giữ lại.

---

## 5. Hợp đồng API

Đơn vị, năm, người dùng lấy từ phiên đăng nhập. API cũ chỉ thêm trường hoặc tham số. Bỏ tiền tố `/api`.

### 5.1 API hiện có

| API | Thay đổi |
|---|---|
| `GET /portal/partners` | Thêm tham số `role=customer\|supplier`, `status=active`. Thêm `partner_code`, `is_customer`, `is_supplier`, `active`. `customer_id`, `supplier_id` cùng bằng mã đối tác khi có vai trò đó, ngược lại `null`. `code` **vẫn là MST**. Không gửi `status` thì trả cả đối tác ngừng dùng như hiện nay, kèm `active`. Đối tác đã bị ghép không bao giờ xuất hiện. `search` tìm được cả mã cũ |
| `GET /portal/debts` | Thêm `partner_code`, `partner_name`, `partner_tax_code`, `resolved`. `object` là mã đối tác chung, hoặc mã cũ khi chưa xác định |
| `GET /portal/ledger`, `/portal/entries` | Thêm `object_name`; `debit_object_name`, `credit_object_name` |
| `POST /dm/search`, `/dm/upsert`, `/dm/update-status` | Nhận `table_code="tblkhachhang_nhacungcap"`, thêm `role`. Hai `table_code` cũ vẫn nhận, được chuyển sang danh mục mới và lọc theo vai trò |
| `GET`, `POST /dm/{catalog}/columns`, `export`, `import` | Thêm `catalog=partners` có cột vai trò. `customers`, `suppliers` vẫn dùng được; mã trong tệp cũ tra qua `partner_alias` |
| `GET /purchases/{mst}/{period}` | `partners` đọc từ danh mục mới. `body.supplier` trả mã đối tác chung |

- `upsert` nhận `version`. Thiếu `version` thì giữ cách ghi hiện nay để FE cũ chạy được.
- Trùng MST trả `errorCode="409"`, `code="partner_exists"`, kèm `partners: [{id, name, address, roles}]`. Gửi lại với `allow_duplicate: true` để vẫn tạo. FE cũ không gửi `table_code` mới thì không bị chặn, giữ hành vi cũ.

### 5.2 Bốn route mới

| Route | Nhận | Trả |
|---|---|---|
| `GET /portal/partner-merges` | `tab=suggested\|done`, `search`, `page`, `size` | `suggested`: nhóm `{key, reason, needs_check, partners[]}`. `done`: lịch sử và `can_undo` |
| `POST /portal/partner-merges/preview` | `{keep, merge[]}` | Thông tin từng bên, `conflicts[]`, phát sinh 131, 331 từng bên và sau ghép, `versions{}` |
| `POST /portal/partner-merges` | `{id, keep, merge[], values{}, versions{}}` | `{id, partner}`. Gửi lại cùng `id` và nội dung nhận kết quả cũ |
| `POST /portal/partner-merges/{id}/undo` | `{reason}` | `{id, partners[]}`. Gửi lại nhận kết quả cũ |

`values` chỉ nhận `name`, `tax_code`, `address`, `district`, `province`, `phone`, `email`, `director`, `accountant`, `business`. Trường lạ trả 400. `partner` và `partners[]` trong mọi kết quả dùng đúng các tên này, thêm `id`, `is_customer`, `is_supplier`, `active`, `version`. Ví dụ JSON đầy đủ của bốn route do worker BE ghi ở `PLAN.md`, mục tiến độ BE, trước khi FE bắt đầu.

`RouteContractTests` từ 201 thành **205**, `route_trace.py` từ 205 thành **209**.

### 5.3 Lỗi

Dùng khung `{message, code, errors}` của Đợt 1. Mã mới: `partner_exists` (409), `partner_merged` (409, đối tác đã bị ghép, kèm mã đối tác giữ lại), `merge_not_latest` (409). Dùng lại `validation_failed`, `not_allowed`, `not_found`, `version_conflict`. FE xét `code`, không xét câu chữ.

---

## 6. Giao diện

Biểu mẫu nằm ngay trong trang, không dùng hộp thoại nhập liệu. Câu chữ theo `portal-style.spec.js`.

| Màn | Nội dung |
|---|---|
| **Đối tác** `/dm-doi-tac` (mới) | Một danh sách, lọc Tất cả, Khách hàng, Nhà cung cấp. Tìm theo tên, MST, mã. Thẻ đối tác gồm vai trò, hai phần dư đầu, danh sách tài khoản ngân hàng như hiện có |
| `/dm-khach-hang`, `/dm-nha-cung-cap` | Chuyển sang màn trên với bộ lọc đúng vai trò. Liên kết đã lưu vẫn chạy |
| **Ghép đối tác trùng** `/dm-doi-tac/ghep` (mới) | Danh sách gợi ý, bảng so sánh hai cột trở lên, chọn thông tin giữ lại, xem phát sinh trước và sau, lịch sử và hoàn tác. Người không có quyền chỉ xem |
| Màn Đối tác | Có gợi ý chưa xử lý thì hiện một dòng "Có N nhóm đối tác có thể trùng" kèm liên kết |
| `Drafts.vue` | Lọc theo vai trò, nút "Xem tất cả". Bỏ phụ thuộc vào hai mã khách hàng, nhà cung cấp riêng |
| `Documents`, `VoucherReviews`, sổ, công nợ | Hiện tên cạnh mã, nhãn "Chưa xác định" |
| Menu, trợ giúp, hướng dẫn bắt đầu | Trỏ về màn Đối tác |

---

## 7. Tương thích và bảo mật

- BE mới chạy được với FE của Đợt 1. Triển khai: migration, BE, **chạy lại migration một lần** để lấy đối tác vừa thêm trong lúc chuyển, rồi FE.
- Mọi truy vấn lọc `mst` từ phiên. Mã đối tác của đơn vị khác trả 404. Có test hai đơn vị cho từng route mới.
- Ghép sai là rủi ro nghiệp vụ lớn nhất. Cách giảm: xem trước bắt buộc, chỉ quản trị đơn vị, có lịch sử, hoàn tác được, không sửa sổ.
- Xuất dữ liệu đơn vị có thêm ba bảng mới và vẫn giữ hai bảng cũ.

---

## 8. Tiêu chí nghiệm thu

| Mã | Tiêu chí |
|---|---|
| AC-01 | Khách hàng `5` là công ty A, nhà cung cấp `5` là công ty B: sau khi chuyển thành hai đối tác mã khác nhau. Dòng 131 cũ mã `5` thuộc A, dòng 331 cũ từ màn nhập chung thuộc B |
| AC-02 | Dòng 331 cũ từ màn Mua hàng mã `5` thuộc A, không cộng vào B |
| AC-03 | Cặp 1-1 cùng MST, cùng tên, không mâu thuẫn được tự ghép. Khác địa chỉ thì không tự ghép mà nằm trong gợi ý |
| AC-04 | Tổng phát sinh Nợ, Có theo từng tài khoản 131, 331 của mọi tháng bằng nhau trước và sau khi chuyển, và trước và sau khi ghép |
| AC-05 | Sau khi ghép A và B: phát sinh của đối tác giữ lại bằng tổng của A và B trên từng tài khoản. 131 và 331 vẫn là hai dòng |
| AC-06 | Không dòng nào của `tblgiaodich_taikhoan`, `tblchungtu_hdr`, `tblchungtu_dtl_*` bị thay đổi khi chuyển, ghép, hoàn tác |
| AC-07 | Hoàn tác đưa phát sinh từng bên về đúng trước khi ghép. Phiếu ghi sau khi ghép vẫn thuộc bên giữ lại |
| AC-08 | Ghép C vào B rồi B vào A: mã cũ của C ra A. Hoàn tác lần đầu khi chưa hoàn tác lần sau bị `merge_not_latest` |
| AC-09 | Hai người ghép ngược chiều cùng lúc: một người thành công, người kia bị từ chối, không tạo vòng |
| AC-10 | Phiếu nháp và phiếu đã duyệt lập trước khi chuyển, mang mã cũ, vẫn ghi sổ được và sổ lưu mã đối tác chung. Áp dụng cho cả phiếu mua hàng và thanh toán mua hàng |
| AC-11 | Chọn một khách hàng cho TK 331 qua "Xem tất cả": ghi sổ được và đối tác có thêm vai trò Nhà cung cấp |
| AC-12 | Thêm đối tác trùng MST bị hỏi lại kèm danh sách. Xác nhận chi nhánh thì tạo được. MST trống không bị hỏi |
| AC-13 | Mã tự gõ trùng với một mã cũ của đơn vị bị từ chối |
| AC-14 | Dòng sổ có mã không tồn tại hiện "Chưa xác định" và vẫn nằm trong tổng. Dòng cũ lưu MST: ghép B (MST X) vào A (MST Y) thì dòng lưu X và dòng lưu Y đều ra A. Nếu còn đối tác C khác cũng mang MST X thì dòng lưu X là "Chưa xác định" cả trước và sau khi ghép, không chuyển sang C |
| AC-15 | Kế toán không có quyền quản trị gọi thẳng API ghép hoặc hoàn tác bị 403. Mã của đơn vị khác bị 404 |
| AC-16 | Tài khoản ứng dụng ghi vào hai bảng cũ bị từ chối. FE của Đợt 1 thêm, sửa, ngừng dùng khách hàng và nhà cung cấp vẫn thành công |
| AC-17 | Migration chạy hai lần cho cùng kết quả. Bảng đích có dữ liệu lạ thì dừng. Rollback giữ được đối tác tạo sau khi chuyển |
| AC-18 | Đơn vị có 5.000 đối tác và 200.000 dòng sổ: màn công nợ và màn gợi ý ghép trả về dưới 2 giây trên DB test |
| AC-19 | Nhập tệp CSV khách hàng cũ có cột mã vẫn cập nhật đúng đối tác. Sao chép danh mục sang đơn vị khác không tạo mã trùng |
| AC-20 | Màn Đối tác và màn Ghép dùng được bằng bàn phím, ở bề rộng 390 px và chế độ tối |

---

## 9. Quyết định của PO tại Human Gate 1 (16/12/2026)

PO duyệt cả năm điểm theo đề xuất.

| # | Điểm | Quyết định | Vì sao |
|---|---|---|---|
| 1 | Sổ đã ghi có bị sửa mã không? | **Không sửa.** Tra qua bảng ánh xạ | Tháng đã khóa không sửa được, và cách này hoàn tác được |
| 2 | Khi nào hệ thống tự ghép? | Chỉ cặp cùng MST, cùng tên, không mâu thuẫn. Còn lại để kế toán quyết định | Ghép nhầm khó phát hiện hơn để riêng |
| 3 | Công nợ 331 theo từng đối tác có thể **khác báo cáo hiện nay** | Chấp nhận, kèm danh sách mã bị ảnh hưởng | Báo cáo hiện nay có thể đang cộng nhầm hai công ty trùng mã (H3). Tổng theo tài khoản không đổi |
| 4 | TK 131, 331 nhận mọi đối tác, vai trò tự thêm khi ghi sổ | Đồng ý | Kế toán không phải dừng phiếu để sửa danh mục |
| 5 | Ai được ghép, có được ghép khi tháng đã khóa? | Chỉ quản trị đơn vị, được ghép khi tháng đã khóa | Không dòng sổ nào đổi, tổng không đổi |
