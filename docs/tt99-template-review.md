# Rà soát bộ danh mục mẫu TT99-2026

Dành cho kế toán trưởng. Bộ mẫu được chép vào mỗi đơn vị doanh nghiệp khi mở sổ. Nguồn là tệp Excel hệ thống tài khoản
kèm Thông tư 99/2025/TT-BTC. Tệp có một số chỗ lệch, script đã sửa như dưới đây. Xin xác nhận từng dòng, hoặc ghi cách sửa khác.

Tổng số tài khoản: 186 (cấp 1: 70).

## 1. Các chỗ đã sửa so với tệp gốc

| TK | Nội dung sửa | Xác nhận |
|---|---|---|
| 121 | Tên của TK 128 bị đặt lên dòng TK 121; TK 121 giữ tên Chứng khoán kinh doanh | |
| 128 | Dòng TK 128 trong bảng bị trống tên | |
| 241 | Bảng gõ 214 lần thứ hai; các tài khoản con 2411 đến 2414 cho thấy đây là TK 241 | |
| 3525 | Đổi số hiệu so với TT200: 3524 (Dự phòng phải trả khác) thành 3525 | |
| 353 | Sửa chữ: "Qũy khen thưởng, phúc lợi" thành "Quỹ khen thưởng, phúc lợi" | |
| 419 | Đổi tên so với TT200: "Cổ phiếu quỹ" thành "Cổ phiếu mua lại" | |
| 6274 | Sửa chữ: "chi khí khấu hao TSCĐ" thành "Chi phí khấu hao TSCĐ" | |
| 6412 | Sửa chữ: "chi phí vật liệu, bao bì" thành "Chi phí vật liệu, bao bì" | |
| 6414 | Sửa chữ: "Chi phí khấu hao tài sản cố đinh" thành "Chi phí khấu hao tài sản cố định" | |
| 6415 | Đổi tên so với TT200: "Chi phí bảo hành" thành "Thuế, phí, lệ phí" | |
| 82111 | Sửa chữ: "Chi phí thuế TNDN hiên hành theo quy định của Luật Thuế TNDN" thành "Chi phí thuế TNDN hiện hành theo quy định của Luật Thuế TNDN" | |
| 82112 | Sửa chữ: "chi phí thuế TNDN bổ sung theo quy định về thuế tối thiểu toàn cầu" thành "Chi phí thuế TNDN bổ sung theo quy định về thuế tối thiểu toàn cầu" | |
| 1211 | Giữ TK cấp 2 của TK 121 (Cổ phiếu); bảng chỉ ghi ở cột TT200 | |
| 1212 | Giữ TK cấp 2 của TK 121 (Trái phiếu); bảng chỉ ghi ở cột TT200 | |
| 1218 | Giữ TK cấp 2 của TK 121 (Chứng khoán và công cụ tài chính khác); bảng chỉ ghi ở cột TT200 | |

## 2. Tài khoản TT200 không có trong TT99 (không đưa vào mẫu)

| TK TT200 | Tên | Xác nhận bỏ |
|---|---|---|
| 1385 | Phải thu về cổ phần hóa | |
| 161 | Chi sự nghiệp | |
| 171 | Giao dịch mua bán lại trái phiếu chính phủ | |
| 417 | Quỹ Hỗ Trợ sắp xếp doanh nghiệp | |
| 441 | Nguồn vốn đầu tư XD cơ bản | |
| 461 | Nguồn kinh phí sự nghiệp | |
| 466 | Nguyooinf kinh phí đã hình thành lên TSCĐ | |
| 611 | Mua hàng | |

## 3. Quyết định (2026-12-09)

PO giao đội sản phẩm tự quyết mục này. Kế toán trưởng vẫn xem lại khi có thời gian, các mục 1 và 2 giữ như trên.

- Không thêm 1111, 1112, 1121, 1122. TT99 bỏ cấp 2 của 111, 112, 113. Ngoại tệ theo dõi trên từng dòng chứng từ
  bằng mã ngoại tệ và tỷ giá (đã có trong màn nhập chứng từ). Đơn vị cần tài khoản con thì tự mở trong Danh mục tài khoản.
- TK theo dõi chi tiết theo đối tượng giữ nguyên: 131, 1368, 1388, 141, 244, 331, 3368, 3388, 344.
- TK theo dõi theo vật tư, hàng hóa giữ nguyên: các TK đầu 151 đến 158.
- Ngoại tệ mẫu giữ 13 mã: USD, EUR, JPY, CNY, KRW, GBP, AUD, SGD, HKD, THB, TWD, CAD, CHF.
- Kho mẫu giữ một kho "Kho hàng hóa" (mã KHO) gắn TK 156. Đơn vị có kho nguyên liệu hoặc thành phẩm tự thêm.

## 3a. Đối chiếu mẫu báo cáo với Phụ lục IV TT99 (2026-12-09)

Đối chiếu B01-DN và B02-DN trong `report-forms.json` (web) với bản chụp Phụ lục IV TT99 và các bảng so sánh TT99 với TT200.

- B02-DN: 21 chỉ tiêu khớp. Mã 21 là lãi, lỗ bán, thanh lý bất động sản đầu tư; 22 doanh thu tài chính; 23 chi phí tài chính;
  24 chi phí đi vay; công thức 30 = 20 + 21 + 22 - (23 + 25 + 26).
- B01-DN: phần tài sản và nợ phải trả khớp. Phần vốn chủ sở hữu thiếu dòng cuối, đã bổ sung 418 Quỹ đầu tư phát triển,
  419 Quỹ khác thuộc vốn chủ sở hữu, 420, 420a, 420b Lợi nhuận sau thuế chưa phân phối, 440 Tổng cộng nguồn vốn (440 = 300 + 400).
  Dòng gộp "411 411a 411b" tách thành ba dòng.
- B01-DN/HN (TT43/2026): bổ sung cùng phần đuôi, 429 Lợi ích cổ đông không kiểm soát chuyển xuống sau 420b. Chưa có bản
  chính thức TT43 để đối chiếu, cần kế toán trưởng xem lại.
- Sửa lỗi lấy số: Thuế GTGT được khấu trừ (TK 133) trước đây ghi vào mã 151, theo TT99 là mã 162.
- Kiểm thử: `tests/unit/components/Portal.spec.js` giữ mã số không trùng và thứ tự các dòng trên.

## 4. Danh sách tài khoản trong mẫu

| TK | Tên | TK cha |
|---|---|---|
| 111 | Tiền mặt |  |
| 112 | Tiền gửi không kỳ hạn |  |
| 113 | Tiền đang chuyển |  |
| 121 | Chứng khoán kinh doanh |  |
| 1211 | Cổ phiếu | 121 |
| 1212 | Trái phiếu | 121 |
| 1218 | Chứng khoán và công cụ tài chính khác | 121 |
| 128 | Đầu tư nắm giữ đến ngày đáo hạn |  |
| 1281 | Tiền gửi có kỳ hạn | 128 |
| 1282 | Trái phiếu | 128 |
| 1283 | Cho vay | 128 |
| 1288 | Các khoản đầu tư khác nắm giữ đến ngày đáo hạn | 128 |
| 131 | Phải thu của khách hàng |  |
| 133 | Thuế GTGT được khấu trừ |  |
| 1331 | Thuế GTGT được khấu trừ của hàng hóa, dịch vụ | 133 |
| 1332 | Thuế GTGT được khấu trừ của TSCĐ | 133 |
| 136 | Phải thu nội bộ |  |
| 1361 | Vốn kinh doanh ở đơn vị trực thuộc | 136 |
| 1362 | Phải thu nội bộ về chênh lệch tỷ giá | 136 |
| 1363 | Phải thu nội bộ về chi phí đi vay đủ điều kiện vốn hóa | 136 |
| 1368 | Phải thu nội bộ khác | 136 |
| 138 | Phải thu khác |  |
| 1381 | Tài sản thiếu chờ xử lý | 138 |
| 1383 | Thuế TTĐB của hàng nhập khẩu | 138 |
| 1388 | Phải thu khác | 138 |
| 141 | Tạm ứng |  |
| 151 | Hàng mua đang đi đường |  |
| 152 | Nguyên liệu, vật liệu |  |
| 153 | Công cụ, dụng cụ |  |
| 154 | Chi phí sản xuất, kinh doanh dở dang |  |
| 155 | Sản phẩm |  |
| 156 | Hàng hóa |  |
| 157 | Hàng gửi đi bán |  |
| 158 | Nguyên liệu, vật tư tại kho bảo thuế |  |
| 211 | TSCĐ hữu hình |  |
| 212 | TSCĐ thuê tài chính |  |
| 213 | TSCĐ vô hình |  |
| 214 | Hao mòn tài sản cố định |  |
| 2141 | Hao mòn TSCĐ hữu hình | 214 |
| 2142 | Hao mòn TSCĐ thuê tài chính | 214 |
| 2143 | Hao mòn TSCĐ vô hình | 214 |
| 2147 | Hao mòn BĐS đầu tư | 214 |
| 215 | Tài sản sinh học |  |
| 2151 | Súc vật nuôi cho sản phẩm định kỳ | 215 |
| 21511 | Súc vật nuôi cho sản phẩm định kỳ chưa đạt đến giai đoạn trưởng thành | 2151 |
| 21512 | Súc vật nuôi cho sản phẩm định kỳ đạt đến giai đoạn trưởng thành | 2151 |
| 215121 | Nguyên giá | 21512 |
| 215122 | Giá trị khấu hao lũy kế | 21512 |
| 2152 | Súc vật nuôi lấy sản phẩm một lần | 215 |
| 2153 | Cây trồng theo mùa vụ hoặc lấy sản phẩm một lần | 215 |
| 217 | Bất động sản đầu tư |  |
| 221 | Đầu tư vào công ty con |  |
| 222 | Đầu tư vào công ty liên doanh, liên kết |  |
| 228 | Đầu tư khác |  |
| 2281 | Đầu tư góp vốn vào đơn vị khác | 228 |
| 2288 | Đầu tư khác | 228 |
| 229 | Dự phòng tổn thất tài sản |  |
| 2291 | Dự phòng giảm giá chứng khoán kinh doanh | 229 |
| 2292 | Dự phòng tổn thất đầu tư vào đơn vị khác | 229 |
| 2293 | Dự phòng phải thu khó đòi | 229 |
| 2294 | Dự phòng giảm giá hàng tồn kho | 229 |
| 2295 | Dự phòng tổn thất tài sản sinh học | 229 |
| 241 | Xây dựng cơ bản dở dang |  |
| 2411 | Mua sắm TSCĐ | 241 |
| 2412 | Xây dựng cơ bản | 241 |
| 2413 | Sửa chữa, bảo dưỡng định kỳ TSCĐ | 241 |
| 2414 | Nâng cấp, cải tạo TSCĐ | 241 |
| 242 | Chi phí chờ phân bổ |  |
| 243 | Tài sản thuế TNDN hoãn lại |  |
| 244 | Ký quỹ, ký cược |  |
| 331 | Phải trả người bán |  |
| 332 | Phải trả cổ tức, lợi nhuận |  |
| 333 | Thuế và các khoản phải nộp Nhà nước |  |
| 3331 | Thuế GTGT phải nộp | 333 |
| 33311 | Thuế GTGT đầu ra | 3331 |
| 33312 | Thuế GTGT hàng nhập khẩu | 3331 |
| 3332 | Thuế TTĐB | 333 |
| 3333 | Thuế xuất, nhập khẩu | 333 |
| 3334 | Thuế TNDN | 333 |
| 3335 | Thuế TNCN | 333 |
| 3336 | Thuế tài nguyên | 333 |
| 3337 | Thuế nhà đất, tiền thuê đất | 333 |
| 3338 | Thuế BVMT và các loại khác | 333 |
| 33381 | Thuế BVMT | 3338 |
| 33382 | Các loại thuế khác | 3338 |
| 3339 | Phí, lệ phí và các khoản khác | 333 |
| 334 | Phải trả người lao động |  |
| 335 | Chi phí phải trả |  |
| 336 | Phải trả nội bộ |  |
| 3361 | Phải trả nội bộ về vốn kinh doanh | 336 |
| 3362 | Phải trả nội bộ về chênh lệch tỷ giá | 336 |
| 3363 | Phải trả nội bộ về chi phí đi vay vốn hóa | 336 |
| 3368 | Phải trả nội bộ khác | 336 |
| 337 | Thanh toán theo tiến độ hợp đồng XD |  |
| 338 | Phải trả, phải nộp khác |  |
| 3381 | Tài sản thừa chờ giải quyết | 338 |
| 3382 | Kinh phí công đoàn | 338 |
| 3383 | BHXH | 338 |
| 3384 | BHYT | 338 |
| 3386 | BHTN | 338 |
| 3387 | Doanh thu chờ phân bổ | 338 |
| 3388 | Phải trả, phải nộp khác | 338 |
| 341 | Vay và nợ thuê tài chính |  |
| 3411 | Các khoản đi vay | 341 |
| 3412 | Nợ thuê tài chính | 341 |
| 343 | Trái phiếu phát hành |  |
| 3431 | Trái phiếu thường | 343 |
| 3432 | Trái phiếu chuyển đổi | 343 |
| 344 | Nhận ký quỹ, ký cược |  |
| 347 | Thuế TNDN hoãn lại phải trả |  |
| 352 | Dự phòng phải trả |  |
| 3521 | Dự phòng bảo hành sản phẩm, hàng hóa | 352 |
| 3522 | Dự phòng bảo hành công trình XD | 352 |
| 3523 | Dự phòng tái cơ cấu DN | 352 |
| 3525 | Dự phòng phải trả khác | 352 |
| 353 | Quỹ khen thưởng, phúc lợi |  |
| 3531 | Quỹ khen thưởng | 353 |
| 3532 | Quỹ phúc lợi | 353 |
| 3533 | Quỹ phúc lợi hình thành TSCĐ | 353 |
| 3534 | Quỹ thưởng BQL điều hành | 353 |
| 356 | Quỹ phát triển khoa học và công nghệ |  |
| 3561 | Quỹ phát triển KHCN | 356 |
| 3562 | Quỹ KHCN đã hình thành TSCĐ | 356 |
| 357 | Quỹ bình ổn giá |  |
| 411 | Vốn đầu tư của chủ sở hữu |  |
| 4111 | Vốn góp của chủ sở hữu | 411 |
| 41111 | Cổ phiếu phổ thông có quyền biểu quyết | 4111 |
| 41112 | Cổ phiếu ưu đãi | 4111 |
| 4112 | Thặng dư vốn cổ phần | 411 |
| 4113 | Quyền chọn chuyển đổi trái phiếu | 411 |
| 4118 | Vốn khác | 411 |
| 412 | Chênh lệch đánh giá lại tài sản |  |
| 413 | Chênh lệch tỷ giá hối đoái |  |
| 414 | Quỹ đầu tư phát triển |  |
| 418 | Các quỹ khác thuộc vốn chủ sở hữu |  |
| 419 | Cổ phiếu mua lại |  |
| 421 | Lợi nhuận sau thuế chưa phân phối |  |
| 4211 | Lợi nhuận sau thuế chưa phân phối lũy kế | 421 |
| 4212 | Lợi nhuận sau thuế chưa phân phối năm nay | 421 |
| 511 | Doanh thu bán hàng và cung cấp dịch vụ |  |
| 515 | Doanh thu hoạt động tài chính |  |
| 521 | Các khoản giảm trừ doanh thu |  |
| 621 | Chi phí nguyên liệu, vật liệu trực tiếp |  |
| 622 | Chi phí nhân công trực tiếp |  |
| 623 | Chi phí sử dụng máy thi công |  |
| 6231 | Chi phí nhân công | 623 |
| 6232 | Chi phí vật liệu | 623 |
| 6233 | Chi phí dụng cụ sản xuất | 623 |
| 6234 | Chi phí khấu hao máy thi công | 623 |
| 6237 | Chi phí dịch vụ mua ngoài | 623 |
| 6238 | Chi phí bằng tiền khác | 623 |
| 627 | Chi phí sản xuất chung |  |
| 6271 | Chi phí nhân viên phân xưởng | 627 |
| 6272 | Chi phí vật liệu | 627 |
| 6273 | Chi phí dụng cụ sản xuất | 627 |
| 6274 | Chi phí khấu hao TSCĐ | 627 |
| 6275 | Thuế, phí, lệ phí | 627 |
| 6277 | Chi phí dịch vụ mua ngoài | 627 |
| 6278 | Chi phí bằng tiền khác | 627 |
| 632 | Giá vốn hàng bán |  |
| 635 | Chi phí tài chính |  |
| 641 | Chi phí bán hàng |  |
| 6411 | Chi phí nhân viên | 641 |
| 6412 | Chi phí vật liệu, bao bì | 641 |
| 6413 | Chi phí dụng cụ, đồ dùng | 641 |
| 6414 | Chi phí khấu hao tài sản cố định | 641 |
| 6415 | Thuế, phí, lệ phí | 641 |
| 6417 | Chi phí dịch vụ mua ngoài | 641 |
| 6418 | Chi phí bằng tiền khác | 641 |
| 642 | Chi phí quản lý doanh nghiệp |  |
| 6421 | Chi phí nhân viên quản lý | 642 |
| 6422 | Chi phí vật liệu quản lý | 642 |
| 6423 | Chi phí đồ dùng văn phòng | 642 |
| 6424 | Chi phí khấu hao TSCĐ | 642 |
| 6425 | Thuế, phí, lệ phí | 642 |
| 6426 | Chi phí dự phòng | 642 |
| 6427 | Chi phí dịch vụ mua ngoài | 642 |
| 6428 | Chi phí bằng tiền khác | 642 |
| 711 | Thu nhập khác |  |
| 811 | Chi phí khác |  |
| 821 | Chi phí thuế TNDN |  |
| 8211 | Chi phí thuế TNDN hiện hành | 821 |
| 82111 | Chi phí thuế TNDN hiện hành theo quy định của Luật Thuế TNDN | 8211 |
| 82112 | Chi phí thuế TNDN bổ sung theo quy định về thuế tối thiểu toàn cầu | 8211 |
| 8212 | Chi phí thuế TNDN hoãn lại | 821 |
| 911 | Xác định kết quả kinh doanh |  |
