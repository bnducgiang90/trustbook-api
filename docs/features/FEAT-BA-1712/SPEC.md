# TrustBook Cloud · Đặc tả tích hợp BA 17/12/2026

| Thuộc tính | Giá trị |
|---|---|
| Feature / Task | `FEAT-BA-1712` · `TASK-BA-1712-SPEC-R3` (kế thừa `TASK-BA-1712-SPEC`) |
| Trạng thái | **R3 · APPROVED tại Human Gate 1 · 20/12/2026 (+07)**. PO phê duyệt SPEC/PLAN R3 và P01–P10 theo nội dung đã trình; giữ Q06 về gia hạn sớm gói trả phí. |
| Phát hành | **Đã triển khai · đã phát hành 24/12/2026 (+07) · Human nghiệm thu trên local** (`TASK-REL2`). Gồm CT03, vật tư thẻ cũ, giá vốn thẻ trống năm, tài sản mua mới, hoàn tiền, màn Duyệt chứng từ và chỉnh giao diện. Bản đã xem: BE `ee72d625`, FE `b6e407f`; bản phát hành: BE `main` `90daf5f`, FE `main` `6b9953c`. Bằng chứng: dòng `TASK-REL2` trong [bảng tiến độ](../../v2-spec-ke-hoach-chung-tu-va-hoa-don.md). Việc phát hành không tự nâng trạng thái từng AC. **Không làm trong bản này:** hóa đơn bán ra lệch hạch toán (chờ kế toán), H4, danh sách B, không kiểm bảo mật riêng (theo quyết định của Human), giao diện chưa qua lượt QA riêng. |
| Cập nhật / phụ trách | 20/12/2026 · Codex (PO/BA duy nhất của đợt) |
| Git nền | Root `d9fffc670eba06f5c92cf5020724607b9a92a879`; BE `195a73126bc7f0dfbc18b86f2c4b6b5cb6037a3c`; FE chỉ đọc `276fad678738365e5f8c5f7b016e9e96f7edffa1`; BE/FE cùng nền `feature/trustbook-commerce`. |
| Kế thừa | `FEAT-VOUCHER-ENTRY-01` Rev 2 APPROVED tại `4e4d467`; `FEAT-PARTNER-MERGE-01` Rev 1.1 APPROVED tại `32484c5`. Hai commit là tổ tiên BE nền. Không sửa các SPEC đó. |
| Quyết định PO | `FEAT-BA-1712` · `TASK-BA-1712-GATE1-R3` · 20/12/2026 (+07): “Duyệt Gate 1 bản R3”. SPEC nguồn `94d24067ebc071f7b8975ef9f68b89db37d9f30b`; snapshot SPEC/PLAN được duyệt `35c940987b2b56d4a1b446e817d6b0a0312b1952`. |
| Bằng chứng / bước tiếp | Review R2 của Neon (qn-35) trên snapshot `6d39f40d62689a99ed5676b07e1de2f0d9776565`; review R3 của Gemini Neon (High) Antigravity (qn-35) trên snapshot được duyệt có verdict `approved`, đóng F-01–F-10. Chờ chỉ định triển khai. `impl_commit`: N/A. Chưa triển khai, chưa chạy 79 AC, chưa UAT hoặc Gate 2. |
| Điều chỉnh CT03 | **Human duyệt 23/12/2026 (+07)**: hóa đơn mua vào lệch hạch toán, xem mục "CT03" ở §2. Đã triển khai và phát hành 24/12/2026. |
| Điều chỉnh sau duyệt | **DT14 · DEFERRED · Human duyệt 22/12/2026 (+07)** (`TASK-BA-1712-DT14-DEFER`): hoãn mô phỏng hóa đơn điện tử, tờ khai và ngân hàng khi dùng thử sang đợt làm kết nối thật. Yêu cầu gốc giữ nguyên, điều kiện mở lại ở §7. DT14 chưa đạt và không được tính là PASS. Các dòng trạng thái phía trên là mốc Gate 1; tiến độ hiện hành xem [bảng tiến độ](../../v2-spec-ke-hoach-chung-tu-va-hoa-don.md#tiến-độ-và-bàn-giao). |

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

| Quyết định | Áp dụng trong R3 đã duyệt |
|---|---|
| Q01 · PO chọn BA 17/12 | Trial lấy S17-M, S17-Z theo phạm vi; phần chứng từ nhận bổ sung S17-C nếu tương thích, còn lại kế thừa S14/S15 và SPEC nền. Git xác nhận hiện trạng, không thay thế yêu cầu mới. Prototype chỉ minh họa; R chỉ làm rõ đề xuất. |
| Q02 · Mô hình sản phẩm | Giữ Mini/Basic/Pro/Partner, ưu tiên Basic. Không suy từ gói ra chế độ kế toán, không cam kết tương thích TT133; không mở phân nhóm màn 18/3/3 của §6.1 ở đợt này. Mini là sổ thu chi, không ép vào form kế toán DN. |
| Q03 · Trial | 14 ngày theo gói, được in/xuất có dấu và 30 ngày đọc/xuất khi hết hạn; không trần 100 chứng từ, không giới hạn nhập 6 tháng, không cấm Excel như ý kiến S17-C. Không ưu đãi riêng; giữ 5%/10% chu kỳ 6/12 tháng. |
| Q04 · Lưu giữ | S17-M mô tả xóa thật và cảnh báo trước 5 ngày; Z05 chỉ lưu trữ mô phỏng. Phạm vi này chỉ khóa truy cập và giữ dữ liệu, không xóa thật; thông báo nói rõ ngày mất truy cập. Xóa thật, OTP thật, email trial thật và CRM ngoài phạm vi, cần duyệt riêng. |
| Q05 · Bảo toàn | #11 giữ trọn bản đã duyệt; chỉ nêu hồi quy. Không gộp phát hành/chuyển dữ liệu #11 và #19; giá vốn chính thức phụ thuộc danh mục và tồn đầu được đối soát. #5 không đổi bút toán, không tái cấp số bằng lập phiếu mới. |
| Q06 · Human chốt F-10 | Giữ gia hạn sớm paid như FE nền: hiển thị nút Gia hạn, khóa khi có đơn chờ, banner nhắc từ 15 ngày và giữ lịch paid hiện hành. Giữ đường mua lại; lịch trial giữ riêng. |

### Gap ở đúng revision

| Phạm vi | BE/FE nền đã có hoặc bằng chứng đọc được | Khoảng cách |
|---|---|---|
| B4 Rev 3 | Rev 2 và luồng nháp/duyệt: C196 → `portal_v2.work_save_v1`; C189/C192 và `portal_v2.review_decide_v1`; FE `Drafts.vue`, `VoucherReviews.vue`, `nhapchungtu/index.vue`. C003 Mua hàng là luồng riêng. | Không coi đối chiếu phân bổ theo từng vai trò/đích, cờ TAB và mở lại phiên bản đã ký có audit là đã có đủ chỉ vì có lưu/duyệt. |
| #11 | BE merge `195a731` (#12), FE merge `276fad6` (#8); SPEC `32484c5` và các luồng danh mục/tra đối tác đã kế thừa. | Cần đối soát, role DB ứng dụng, review độc lập và kiểm dữ liệu chung có sẵn; merge không chứng minh nghiệm thu. |
| #19 | `tbldmvattu_hanghoa` theo DB11; đường danh mục C146/C148/C149, FE nhập TAB vật tư. | Tách thẻ dùng nhiều kho khỏi tồn đầu theo kho/năm/TK; thêm nhanh có quyền và đường đọc lịch sử. |
| #20/#21b | `portal-catalog-v1.sql` có cờ `tinh_gia_von`; S15 DB12/GD15 ghi báo cáo nền theo lượng. | Cờ không chứng minh phương pháp; thiếu đặc tả giá tạm/chính thức theo TK, chuỗi điều chuyển, đối soát giá trị/chốt kỳ. |
| #5 | Rev 2 C1–C6/`voucher_counter` giải quyết cấp số; STT tách số phiếu. | Không đồng nhất cấp số với đổi số hàng loạt có xem trước, duyệt, lịch sử và khóa. |
| Trial | C105 cấp 14 ngày, `unit_limit=1, seat_limit=2`, chưa nhận Partner. C109 có cờ `trial`; C108/C111 chưa có. Checkout và settlement chưa tách hết vòng đời trial/paid. | Bốn hạn mức đúng gói, định danh, đổi/gia hạn một lượt, quyền theo E/A, mẫu cách ly, dấu xuyên đường tải và kích hoạt bù. Không coi JS prototype là mã FE nền. |

## 2. B4 Rev 3 · FEAT-VOUCHER-ENTRY-01

Giữ A1–A8, quyền đếm/lọc, C1–C6, E2, F3, G3–G12 và các AC Rev 2 không bị thay rõ tại đây. Người lập dùng một màn nhập trực tiếp, luôn thấy thông tin chung + Hạch toán; loại lấy từ khóa nghiệp vụ máy chủ, không suy từ nhãn PN trùng. Các TAB bổ sung: PT xuất + HĐ bán; PC nhập + HĐ mua; NH HĐ mua + tìm UNC Mua hàng; PN mua chưa trả dùng màn Mua hàng; BH xuất + HĐ bán; PN nhập vật tư/công cụ nhập + HĐ mua; LC nhập/xuất không bật tài sản; TT thẻ tài sản + HĐ mua; GT thẻ tài sản + HĐ bán; GS giữ ngoại lệ HĐ mua; PX xuất + HĐ bán; KH thẻ tài sản. TAB cũ còn dữ liệu phải hiện cảnh báo để xử lý, không mất khi lưu lại; không thêm dữ liệu vào TAB trái loại. Đổi loại khi chưa cấp số phải xác nhận ảnh hưởng; đã cấp số không đổi loại/năm.

Đối chiếu Hạch toán ↔ hóa đơn, kho, công nợ và tài sản ở mọi đường lưu, gửi, duyệt, ký, ghi sổ, kể cả phím tắt, Mua hàng và đơn vị ghi trực tiếp. Thiếu phần đang nhập có thể giữ nháp; **P01**: nếu xác định hai vế đã đủ nhưng sai thì chặn ngay khi lưu, không cấp số; sai định dạng, sai phạm vi/phiên bản hoặc liên kết vô hiệu bị từ chối. Khi chuyển bước BE tính lại trên dữ liệu bị khóa; thiếu bắt buộc thì chặn, ngoại trừ các cảnh báo được Rev 2 cho phép. Lỗi phải nêu TAB, dòng hiện tại, trường, đích, tiền tệ, kỳ vọng, thực tế và chênh lệch, giữ nội dung sửa; không để lệch +/− triệt tiêu.

F-08: C133 `core/upsert-tax-doc` khi tắt duyệt vẫn chuẩn hóa payload, kiểm đối chiếu, quyền MST/năm/kỳ, dùng khóa cấp số và đánh dấu tính lại giá vốn khi có ảnh hưởng. Ghi phiếu, cấp số và đánh dấu cùng giao dịch; lỗi thì không ghi một phần.

**P02 (CT08):** quan hệ một dòng nguồn đến nhiều đích ổn định theo phiên bản, mỗi phần có vai trò, bên, TK, đối tượng, tiền gốc/quy đổi. Kiểm cả hai chiều: đúng đích, không trùng/mồ côi, tổng phần của từng vai trò khớp nguồn; tổng theo từng đích khớp hạch toán. Hai TAB mô tả cùng một giá trị đối chiếu độc lập, không cộng hai lần. Ánh xạ số dòng cũ chỉ khi duy nhất; liên kết mơ hồ phải xử lý trước gửi. Tính riêng gốc và quy đổi theo số thập phân, HALF_UP (VND 0; ngoại tệ theo chứng từ, mặc định 2). F-06: HALF_UP tổng cần chia theo độ chính xác tiền, lấy trị tuyệt đối N theo đơn vị tiền nhỏ nhất. Với cơ sở không âm, suất chính xác của đích = N × cơ sở / tổng cơ sở. Cấp phần nguyên xuống rồi cộng một đơn vị nhỏ nhất cho từng đích theo phần dư giảm dần đến khi đủ N. Hòa phần dư ưu tiên cơ sở lớn, còn hòa ưu tiên ID ổn định lớn. Không HALF_UP riêng từng suất. Khôi phục dấu hợp lệ sau chia. Tổng 0 cho mọi kết quả 0. Tổng khác 0 với tổng cơ sở 0 hoặc cơ sở sai dấu thì chặn và yêu cầu dữ liệu hợp lệ. Thuế không khấu trừ và phí dùng cùng quy tắc.

- Hóa đơn: tiền sau giảm trừ + thuế = thanh toán; tách hàng, thuế khấu trừ, thuế phân bổ, công nợ. Khi bật chờ phát hành chỉ được thiếu cặp ngày/số theo G8; không tự bật hay thay mã HTKK tạm. Kho nhập gồm thuế không khấu trừ/phí hợp lệ đúng một lần. Kho xuất tách giá bán và vốn; chưa có vốn chính thức chỉ đối chiếu phần đã biết và đánh dấu chờ tính; giữ cảnh báo E2 (ví dụ phí cộng giá trị thiếu dòng kho 152/1561), nhưng sai đích đã khai thì chặn. Giữ F3 kiểm tồn âm theo cấu hình.
- Công nợ đúng chiều/TK/đối tượng (131/331 không bù, 141 theo nhân viên, 1388/3388 theo chi tiết); tài sản tách nguyên giá, giảm và khấu hao, không cộng trường mô tả. Tổng Nợ = Có theo từng đồng tiền và quy đổi, không thay đối chiếu chi tiết.
- **P03:** người có quyền mở lại được cấp riêng, không tự mở phiếu mình lập. Chỉ mở phiếu đã duyệt chưa ghi sổ, kể cả đã ký, trong kỳ mở; chặn Mua hàng có ghi sổ hoặc thanh toán liên quan chưa xử lý. Xem trước phiên bản/số/người duyệt/cảnh báo ký lại, lý do 1–500 ký tự sau trim. Khóa phiếu, kiểm quyền/phạm vi/phiên bản; ghi bất biến bản trước, lý do, người, thời gian, chữ ký và duyệt cũ; giữ ID/số, tăng phiên bản, xóa hiệu lực duyệt/ký bản làm việc (F-09: `approved_by = NULL`, `signed_by = NULL` và dữ liệu hiệu lực tương ứng), về trả lại (Mua hàng về nháp, vẫn kiểm `assert_number_scope`). Nộp và duyệt lại không phục hồi chữ ký cũ. Cấu hình cần ký độc lập thì phải ký mới đúng phiên bản trước ghi sổ; lịch sử ghi chênh lệch từng lần. Giữ đường trả lại từ chờ duyệt. Phiếu đã ghi sổ chỉ điều chỉnh, không mở khóa kỳ ngầm.

### CT03 · Hóa đơn mua vào so với hạch toán (bổ sung sau Gate 1)

**Duyệt:** Human, 23/12/2026 (+07): bảng 18 dòng và ba điểm (Lưu nháp chỉ cảnh báo; Chứng từ ghi sổ chỉ cảnh báo phần tiền hàng; hóa đơn bán ra làm sau). `TASK-BA-1712-CT03-BE`. Mục này định nghĩa "hai vế đã đủ nhưng sai" của P01 cho hóa đơn mua vào khi không có phân bổ.

"Chặn" là không Gửi duyệt, Duyệt, Ký, Ghi sổ và ghi trực tiếp được. "Cảnh báo" là vẫn đi tiếp và hiện câu nhắc. Ví dụ dùng hóa đơn tiền hàng 1.000.000, thuế 100.000, trừ khi ghi khác.

| # | Tình huống | Ví dụ hạch toán | Kết quả |
|---|---|---|---|
| 1 | Thiếu dòng thuế | Chỉ có Nợ 156: 1.000.000 | Chặn |
| 2 | Tiền thuế khác hóa đơn, dù 1 đồng | Nợ 1331: 99.999 | Chặn |
| 3 | Tiền hàng ghi thiếu, dù 1 đồng | Nợ 156: 999.999, Nợ 1331: 100.000 | Chặn |
| 4 | Chỉ có một dòng tiền hàng mà ghi thừa | Nợ 156: 10.000.000, Nợ 1331: 100.000 | Chặn |
| 5 | Nhiều dòng chi phí, tổng lớn hơn hóa đơn | Nợ 156: 1.000.000, thêm phí bốc xếp 50.000 không có hóa đơn | Cảnh báo |
| 6 | Mua hàng, trả trước một phần | Nợ 156: 1.000.000, Nợ 1331: 100.000 (Có 331), rồi Nợ 331 / Có 111: 300.000 | Qua |
| 7 | Phiếu chi trả nợ cũ, không nhập hóa đơn | Nợ 331 / Có 111: 300.000 | Không kiểm |
| 8 | Phiếu chi chỉ trả nợ nhưng vẫn nhập hóa đơn | Nợ 331 / Có 112: 1.100.000 | Cảnh báo |
| 9 | Một phiếu nhiều hóa đơn | Hai hóa đơn 1.000.000 và 2.000.000, Nợ 156 tổng 3.000.000, thuế 300.000 | So theo tổng, khớp thì qua |
| 10 | Thuế không khấu trừ | Hóa đơn đánh dấu Không khấu trừ, không có Nợ 133 | Qua |
| 11 | Nhập khẩu | Thêm Nợ 156 / Có 3333 và Nợ 1331 / Có 33312 | Qua |
| 12 | Chứng từ ghi sổ: sai thuế | Nợ 1331: 10.000 | Chặn |
| 13 | Chứng từ ghi sổ: tiền hàng khác hóa đơn | Hàng về trước, hóa đơn về sau: chỉ có Nợ 1331: 100.000 | Cảnh báo |
| 14 | Hóa đơn điều chỉnh giảm (số âm) | Hóa đơn âm 200.000, thuế âm 20.000, không ghi giảm thuế | Cảnh báo |
| 15 | Tăng tài sản ghi thiếu | Hóa đơn 50.000.000, Nợ 211: 40.000.000 | Chặn |
| 16 | Đang nhập dở, Lưu nháp | Mới nhập 5 trong 20 dòng hàng | Cảnh báo, luôn lưu được |
| 17 | Phiếu đã ghi sổ từ trước | | Không đụng tới |
| 18 | Hóa đơn bán ra lệch doanh thu | Hóa đơn bán 1.100.000, hạch toán 100 | **Chưa làm** trong bản này, chờ kế toán; làm việc riêng sau |

**Cách tính.** Chỉ xét khi Hóa đơn mua vào có ít nhất một dòng có tiền. Tính theo tiền của phiếu, làm tròn tổng theo loại tiền (VND 0 số lẻ, ngoại tệ 2), không dung sai. Áp cho mọi phiếu, có hay không có phân bổ.

| Tên | Cách tính |
|---|---|
| Thuế hóa đơn | Tổng Tiền thuế của dòng không đánh dấu Không khấu trừ |
| Tiền hàng hóa đơn | Tổng Tiền hàng trừ giảm trừ |
| Thuế hạch toán | Nợ 133 trừ Có 133; bỏ cặp với 3331 (khấu trừ cuối kỳ). Nợ 133 / Có 3331 là thuế nhập khẩu, tính riêng |
| Tiền hàng hạch toán | Tổng dòng có Nợ khác 11x, 133, 331, 333, 334, 341 và Có khác 15x, 21x, 24x, 333 |

Thuế hạch toán bằng thuế hóa đơn (có hoặc không cộng thuế nhập khẩu) thì qua, khác thì chặn (dòng 8 và 14 chỉ cảnh báo). Tiền hàng hạch toán bằng 0 thì cảnh báo; nhỏ hơn hóa đơn thì chặn; lớn hơn thì chặn khi chỉ có một dòng tiền hàng, cảnh báo khi có nhiều dòng. Chứng từ ghi sổ chỉ cảnh báo phần tiền hàng. Có dòng hóa đơn âm thì không kiểm tiền hàng. Phiếu Mua hàng do máy chủ sinh đủ từ một nguồn; loại chỉ có hóa đơn bán ra, Lưu chuyển nội bộ và Khấu hao không thuộc quy tắc này.

**Trống Tiền hàng (quyết định SA, 23/12/2026).** Dòng hóa đơn mua vào có Tiền thuế hoặc Tổng tiền khác 0 mà để trống Tiền hàng thì chặn từ Gửi duyệt, câu "Nhập tiền hàng trên hóa đơn", vì sổ hóa đơn đang ghi tiền hàng rỗng (QA qn-45, kết quả kiểm lỗi lưu nháp hóa đơn). Nhập rõ số 0 vẫn hợp lệ.

**Bước áp dụng.** Lưu nháp: máy chủ không chạy quy tắc này, màn nhập hiện câu nhắc. Gửi duyệt, ghi trực tiếp, Duyệt, Ký, Ghi sổ: chặn. Trả lại: không kiểm, phiếu lệch luôn trả về được. Phiếu đã ghi sổ không kiểm lại. Phiếu đã duyệt chưa ghi sổ bị lệch phải mở lại theo P03. Phiếu có phân bổ vẫn chặn khi lưu như P01, P02.

**Tiền hàng gồm hoặc không gồm thuế nhập khẩu (bổ sung 24/12/2026, `TASK-FINAL-BE`).** Tiền hàng trên hóa đơn khớp khi bằng tổng tiền hàng hạch toán, hoặc bằng tổng đó cộng thuế nhập khẩu (các dòng ghi Có 3333). Ví dụ có Nợ 156 / Có 331: 1.000.000 và Nợ 156 / Có 3333: 50.000 thì hóa đơn ghi tiền hàng 1.000.000 hay 1.050.000 đều qua.

**Thuế không khấu trừ bị nhập vào tiền hàng (bổ sung 24/12/2026, `TASK-FINAL-BE`).** Khi tiền hàng hạch toán lớn hơn hóa đơn đúng bằng thuế không khấu trừ của phiếu, câu báo là "Thuế không khấu trừ X được tự cộng khi ghi sổ. Hạch toán chỉ nhập tiền hàng Y, bỏ phần thuế." Mức chặn hay cảnh báo giữ như bảng trên.

**Câu báo**, kèm TAB, dòng, trường, tiền tệ, kỳ vọng, thực tế, chênh lệch:

| Lỗi | Ô được chọn | Câu báo mẫu |
|---|---|---|
| Chưa có dòng thuế | Hóa đơn mua vào, Tiền thuế | Hóa đơn có thuế 100.000 nhưng chưa có dòng Nợ 133. Thêm dòng thuế hoặc đánh dấu Không khấu trừ. |
| Thuế khác | Hạch toán, dòng 133, Số tiền | Thuế trên hóa đơn là 100.000, hạch toán Nợ 133 là 99.999, lệch 1. |
| Tiền hàng thiếu | Hạch toán, dòng tiền hàng đầu tiên, Số tiền | Tiền hàng trên hóa đơn là 1.000.000, hạch toán mới có 100. |
| Tiền hàng thừa, một dòng | Như trên | Tiền hàng trên hóa đơn là 1.000.000, hạch toán là 10.000.000. Nếu có khoản không có hóa đơn, tách thành dòng riêng. |
| Trống Tiền hàng | Hóa đơn mua vào, Tiền hàng | Nhập tiền hàng trên hóa đơn |

Giữ E2 (152/1561 chưa có dòng kho chỉ cảnh báo). Quy tắc G6 của `FEAT-VOUCHER-ENTRY-01` (chỉ phiếu có dòng Không khấu trừ) được mở rộng bởi mục này. CT03 mới đủ một chiều: hóa đơn bán ra so với hạch toán chưa được kiểm.

## 3. #11 · FEAT-PARTNER-MERGE-01 (giữ nguyên)

Một danh mục Đối tác, hai vai trò có thể cùng tồn tại, tìm theo chiều mua/bán và Xem tất cả theo SPEC nền. Giữ ID/mã tham chiếu, xử lý cặp trùng qua đối chiếu kế toán, không tự gộp theo tên hoặc mặc định coi chi nhánh cùng MST là cùng đối tượng. Giữ lọc, chọn nhanh, quyền và báo cáo 131/331 độc lập; chứng từ cũ phải truy về đúng đối tác. Đối soát trước/sau từng MST, đối tác, TK, số dư và phát sinh; thử với dữ liệu chung có sẵn, thiếu MST, chi nhánh, dữ liệu nhiều đơn vị. Nếu ánh xạ mơ hồ/tiền lệch thì không xác nhận chuyển; diễn tập quay lui không mất phát sinh mới. Không đổi approved contract.

## 4. #19 · FEAT-ITEM-WAREHOUSE-01

Một thẻ theo MST/mã chuỗi (giữ số 0), một tên/nhóm/ĐVT xuyên kho; kho `1` khác `01`, mã khác không tự gộp theo tên. Kho không nằm trong khóa thẻ; tồn đầu theo MST/năm/kho/thẻ/TK, phân biệt chưa khai và xác nhận 0; không tự nạp 0, kho mới vẫn nhận hàng khi được phép. Sau phát sinh khóa đổi mã/nhóm/ĐVT, ngừng dùng không mất truy vết. Chọn kho rồi tìm mã/tên, hiện nhóm, ĐVT, tồn tại ngày phiếu và trạng thái tồn đầu. Đổi kho kiểm lại tồn, giữ thẻ hợp lệ. Chứng từ cũ giữ tham chiếu và thông tin tại lúc lập.

Thêm nhanh yêu cầu quyền sửa danh mục; nhập mã/tên/nhóm/ĐVT/TK hợp lệ, thành công chọn ngay dòng gốc và trả tiêu điểm số lượng. Hủy không đổi phiếu; lưu thẻ độc lập với lưu nháp. Hai người tạo một mã chỉ sinh một thẻ; báo đã tồn tại và cho mở nếu được quyền. Không nhận phản hồi cũ sau đổi MST/năm. Quyền tồn đầu độc lập, không ghi đè qua thêm nhanh; kỳ khóa và khóa tồn đầu vẫn có hiệu lực. Mua hàng có ô Không khấu trừ dùng cùng G3–G7 và nhắc cấp số theo C1–C6. Chuyển dữ liệu bảo toàn mã/kho/thẻ/TK và số lẻ; liệt kê khóa cũ không ánh xạ hoặc tên/nhóm/ĐVT xung đột, kế toán xác nhận; chạy lại không nhân bản, chỉ xác nhận khi số lượng và tiền khớp từng khóa.

F-07: OpeningBalances và C175–C180 của tab kho (C178 cột, C179 xuất, C180 nhập, C176/C177 khóa/mở; gồm luồng đọc, đếm, lưu và lịch sử) và mọi đường tồn đầu dùng chung nguồn theo MST/năm/kho/thẻ/TK. Không tiếp tục ghi vào nguồn tồn kho cũ. `opening_lock`/`opening_guard` áp theo MST/năm, bảo toàn khóa cũ sau ánh xạ đã xác nhận. Sửa tồn đầu hợp lệ khi đã có phát sinh đồng thời đánh dấu tính lại từ đầu năm cho phạm vi liên đới và làm hết hiệu lực bản xem trước cũ. Chặn nếu ảnh hưởng kỳ/năm đã chốt. Không đoán năm/TK khi chuyển dữ liệu.

## 5. #20/#21b · FEAT-STOCK-COST-01

Kế toán chọn kỳ/kho/vật tư, xem trước tồn đầu, nhập, xuất, tồn cuối, tạm/chính thức/đã ghi, chênh so lần trước và bút toán; xác nhận mới ghi. Hiện giá vốn tham khảo tại ngày phiếu bên tồn; doanh thu và đơn giá bán không đổi; NXT có lượng và giá trị. Phương pháp đầu tiên là bình quân sau mỗi nhập; cấu hình đầu năm trước phát sinh, có lịch sử; không suy từ `tinh_gia_von`.

**P04 (GV08–10):** bình quân tồn+nhập chia lượng tồn+nhập theo MST/năm/kho/thẻ/**TK tồn**, theo ngày hạch toán, nhập ngoài trước, xuất sau, cùng nhóm theo ID phiếu/dòng bất biến. Xuất từ nhiều TK tách lượng theo TK, tổng khớp dòng; giá gộp chỉ báo cáo, không dùng để ghi Có từng TK. Cặp chuyển xuất nguồn rồi nhập đích đúng trị giá từng phần, không tự tài trợ, chặn cặp thiếu/kho trùng/vòng không xác định. Trị giá nhập gồm phí và thuế không khấu trừ một lần; phí không tăng lượng, không còn tồn thì đưa vào danh sách cần phân bổ. Tính nội bộ tối thiểu 12 chữ số thập phân, HALF_UP khi ghi tiền, xuất hết lấy đúng giá trị còn lại. Giá vốn bán thường Nợ 632/Có TK tồn phù hợp; điều chuyển không tạo doanh thu. Không rõ TK, thiếu tồn đầu, lượng 0 còn giá trị không giải thích được thì chặn áp dụng, không tự gộp/đẩy dư. Khi có nhiều TK, tra giá tham khảo phải chọn TK, không ngầm dùng giá gộp. Trừ phần đã hạch toán đúng dòng; lần tính lại chỉ ghi chênh lệch có tham chiếu, không ghi trùng hoặc sửa đè. Giữ lần thành công gần nhất khi lỗi và đánh dấu cần tính lại; đảo bằng bút toán hợp lệ trong kỳ được phép.

**Tồn đầu của mã chỉ có thẻ cũ (bổ sung 24/12/2026, `TASK-FINAL-BE`).** Mã chưa có thẻ vật tư trên portal lấy tồn đầu từ danh mục cũ, và chỉ cho đúng năm được ghi trên thẻ: mọi dòng của kho, mã, tài khoản đó phải ghi đúng năm đang tính. Có dòng để trống năm hoặc ghi năm khác thì chặn `opening_missing`, câu báo nêu năm, kho, mã cần khai và cách khai: Quản lý vật tư, sửa thẻ của mã ở kho đó, chọn Năm, nhập Lượng đầu kỳ và Giá trị đầu kỳ (số 0 là khai tồn bằng 0). Sửa tồn đầu thẻ cũ sau khi đã xem trước thì Áp dụng phải yêu cầu xem trước lại. Giới hạn hiện tại: một dòng thẻ cũ chỉ giữ một năm, khai năm sau sẽ thay số của năm trước, khi đó tính lại năm trước bị chặn cho đến khi khai lại.

Nếu F3 cho tồn âm, dùng giá hợp lệ gần nhất theo TK với nhãn Giá tạm; chưa có giá thì hiện chưa xác định, không mặc định 0. Nhập bù áp giá nhập thực tế cho phần thiếu theo thứ tự phát sinh rồi tính lại phần dương; kho nhận giá tạm bị đánh dấu. Tính lại từ ngày ảnh hưởng sớm nhất, qua kho nhận và số chuyển năm nếu liên đới. Không sửa ngầm kỳ khóa; từ chối thay đổi gây tác động đến kỳ/năm đã chốt. Xác định toàn bộ phạm vi phụ thuộc trước khi trả dữ liệu; thiếu quyền bất kỳ kho nào thì từ chối toàn bộ cả giá tham khảo, xem trước, lịch sử, tải, áp dụng; không lộ tên hay số kho ẩn. Kiểm lại quyền và dữ liệu sau khóa. Không chốt kỳ/năm qua bất kỳ đường nào khi còn giá tạm, chưa tính, nguồn đổi, chạy lỗi/dở, thiếu ánh xạ hoặc chênh chưa ghi/đối soát từng TK sổ phụ/thẻ kho/sổ cái. Kiểm chốt trong cùng giao dịch với khóa phát sinh và giá vốn. F-08: áp cùng kiểm tra qua BookPeriods, C191 và BookAssignments (`PUT /api/commerce/workspaces/{wid}/units/{mst}/period` → `BookService.period → commerce.book_period_v1`, nhánh `purchase.period`), kể cả phát sinh làm bẩn giá vốn đồng thời.

## 6. #5 · FEAT-VOUCHER-RENUMBER-01

Chọn năm, tháng mở liên tiếp, dãy và chế độ số phiếu/STT/cả hai. Số phiếu theo MST/năm/ký hiệu (hai nguồn PN chung, UNC riêng); STT theo MST/năm cho mọi loại đã ghi sổ, không đổi theo riêng một loại. Chỉ xếp lại phiếu đã ghi sổ theo P05. Giữ số đã cấp của nháp/chờ duyệt/đã duyệt/trả lại/mở lại, số ngoài vùng, phiếu có ký ràng buộc số hoặc bị phong tỏa; báo lý do. Không đổi ID/HDR_ID/số hóa đơn, tiền hay phân bổ. Sắp ngày hạch toán, thứ tự ghi sổ gốc, hòa theo ID; thiếu căn cứ chặn. Bắt đầu từ số cố định cao nhất phía trước +1 (đầu năm từ 1), bỏ số giữ chỗ; không tràn qua đoạn cố định sau hoặc tháng khóa. Thiếu chỗ báo có thể mở rộng tháng mở; trùng chỉ xử lý nếu xác định đủ ID và không đụng số bất biến.

**P05 (DS07):** người lập và người duyệt riêng, có quyền cả dãy; không tự duyệt. Xem trước từng ID/ngày/cũ/mới/lý do bỏ qua, số lượng và lý do; gửi → chờ → duyệt/từ chối; chỉ người lập được áp dụng bản đã duyệt còn hạn (15 phút tính từ lúc tạo, không gia hạn khi duyệt). Ràng buộc phê duyệt với nội dung bất biến gồm phạm vi, nguồn, lý do, số cũ/mới. Thay nội dung, dữ liệu phiên bản, quyền một trong hai, kỳ khóa hay quá hạn thì phải xem và duyệt lại. Ghi lịch sử trước/sau, người và thời gian; cập nhật mọi bản sao số phiếu và bộ đếm trong một giao dịch với cấp số thường, giữ ràng buộc duy nhất, không hạ bộ đếm dưới mốc đã cấp. Nếu cần phục hồi, dùng một lần đánh lại được duyệt có tham chiếu lần cũ, không sửa log.

F-03: giữ hoạt động ba trigger `period_number_guard`, `review_number_guard`, `receipt_number_guard`. Chỉ luồng áp dụng nội bộ với bản đã duyệt, còn hiệu lực, đúng MST/năm, đúng tập ID và số đã duyệt được đổi số/STT. Giữ bất biến định danh, chặn cập nhật trực tiếp hoặc cờ do bên gọi tự đặt. Đồng bộ nguyên tử trường số/STT tương ứng trong năm bảng `public.tblchungtu_hdr`, `public.tblgiaodich_taikhoan`, `portal_v2.voucher_review`, `purchase.receipt`, `portal_v2.voucher_number_registry`. STT dòng sổ cái khớp đầu phiếu. Giữ `voucher_history` truy được lần chạy và giá trị cũ/mới; không công bố số trung gian. Registry hiện có khóa duy nhất không hoãn: thiết kế phải hỗ trợ hoán vị dưới khóa và kiểm duy nhất khi commit (kiểm cuối giao dịch hoặc hai pha an toàn). Lỗi thì rollback cả năm bảng, lịch sử và bộ đếm.

## 7. FEAT-TRIAL-02 · Trial và chuyển đổi

| Gói | Hạn mức thật | Bộ mẫu/đích |
|---|---|---|
| Mini | 1 đơn vị / 2 người | Hộ bán lẻ một tháng; thu chi → lãi lỗ tháng → khoản thu/chi; 10 phút là mục tiêu hướng dẫn, không là SLA. |
| Basic | 1 đơn vị / 5 người | Công ty thương mại một quý; hóa đơn, kho, công nợ; lập → duyệt → ghi sổ → truy vết. |
| Pro | 5 đơn vị / 20 người | Mẹ + 2 con, MST mẫu riêng, dữ liệu GTGT minh họa; thêm đơn vị thứ hai và phân quyền. |
| Partner | 10 khách / 10 người | Đại lý có ít nhất 3 khách mẫu, phân công theo khách; bao phủ bộ hai công ty con MST riêng theo minh họa Z19, không lẫn danh sách thật. |

Từ bảng giá/trang giải pháp bấm Dùng thử 14 ngày cạnh Mua; đăng nhập/đăng ký → gói → tạo không gian → tra MST → xác nhận điều khoản và thông tin → kích hoạt, không yêu cầu thẻ/chuyển khoản. Giữ xác minh mở sổ/hồ sơ và kiểm đơn chờ hiện hữu; có thể đã vào trial nhưng sổ còn chờ xác minh, không cấp quyền trước. Một lượt mỗi MST dù khác gói; một lượt mỗi email/điện thoại **đã xác minh** cho từng gói. Giữ MST dạng chuỗi, không cho đổi MST chính để lấy lượt. Lỗi trùng gợi ý mua, không lộ chủ thể khác. **P06:** định danh phía máy chủ, chỉ dùng nguồn xác minh đã duyệt; áp dụng cách tính MST chính/đơn vị con/khách Partner và ánh xạ lượt cũ theo P06 trong PLAN R3 đã duyệt; không giả định điện thoại nhập tay là đã xác minh. Đổi gói kiểm và ghi lượt đích cùng giao dịch.

Hai không gian có nhãn cố định và nút chuyển; bộ mẫu tạo lặp vẫn một bộ/gói, có ngữ cảnh và quyền riêng, không nạp vào đơn vị thật. Không tính mẫu vào hạn mức, số phiếu, sổ, báo cáo thật hay chỉ số thật, trừ mốc truy vết mẫu. Cảnh báo nháp, loại phản hồi cũ và bộ nhớ đệm nhầm ngữ cảnh. Không trộn dữ liệu qua URL, ID, tải tệp, phân công hoặc job. Khách Partner và sổ con không dùng để chuyển dữ liệu sang trial mới.

### Vòng đời và hành động

T là lúc kích hoạt trial phía máy chủ; E = T + 14 ngày, nếu gia hạn thì E tăng đúng 7 ngày; A = E + 30 ngày. **P07:** ngày tính 24 giờ, lưu thời điểm tuyệt đối, hiển thị giờ Việt Nam; thiết bị không quyết định quyền. Trong `[T,E)` dùng theo quyền/hạn mức, xuất có dấu, có lối mua, xin gia hạn, đổi gói; từ đúng E đến trước A chỉ xem/truy vết/in/xuất có dấu hoặc mua, chặn mọi thao tác ghi dữ liệu (kể cả import, mời, phê duyệt, job). Từ đúng A: `archived`, chỉ xem tình trạng dịch vụ và liên hệ hỗ trợ; chặn đọc/xuất, tự khôi phục và tạo đơn mới qua C117 (F-02) dù job lưu trữ chưa chạy. Dùng đồng hồ DB kiểm mốc. Kích hoạt trial → paid hợp lệ bỏ banner/nhãn trial, giữ workspace, ID, dữ liệu, thành viên và quyền. Kỳ paid bắt đầu đúng lúc kích hoạt thành công theo DB, tính hạn từ đó và ghi dấu đơn chuyển đổi trong cùng giao dịch; không cộng ngày thử còn dư. Gia hạn sớm cho gói đã trả phí vẫn nối từ hạn hiện tại, giữ mua thẳng và mua lại theo Q06 (F-10).

- **F-01 · Gia hạn trial:** khách đủ quyền chỉ gửi/xem yêu cầu của workspace mình. Từ 2 mốc hệ thống tự xét theo chính sách BA; dưới 2 mốc tạo tối đa một yêu cầu chờ. Chỉ Ops đã xác minh, có quyền riêng và đúng phạm vi mới duyệt/từ chối qua luồng nội bộ riêng, lưu người, giờ và lý do. C124/C125 giữ nghiệp vụ ticket khách, không tham gia gia hạn. Tự xét và Ops dùng cùng khóa workspace/trial/yêu cầu, kiểm lại quyền, mốc, chưa tới E, chưa mua và còn lượt; chỉ một bên cộng 7 ngày. P07: đóng yêu cầu cũ khi hết E, đã mua hoặc đã cấp, cập nhật lịch nhắc.
- Đổi gói khi còn trial, thành công tối đa một lần; giữ T/E, lịch sử và số lượt gia hạn, tính lại mốc theo gói đích. Vượt giới hạn trả từng chiều mức dùng/hạn mức, không mất lượt/mất dữ liệu. P06: tính lời mời còn hiệu lực theo cách đếm hạn mức gói trả phí, chặn đổi khi có đơn chờ; không tự chuyển Mini ↔ sổ doanh nghiệp nếu chưa có ánh xạ được duyệt.
- Banner hiện ngày còn lại và mốc/5, nút Giữ không gian này mở checkout hiện hữu điền sẵn gói, bên mua, đơn vị. Hủy/trả thất bại không đổi hạn; kỳ 1 tháng không giảm, 6 tháng 5%, 12 tháng 10%, không ưu đãi trial. Tái sử dụng luồng thanh toán/provision đã có, không có checkout trial riêng.

  F-04: C109 giữ `trial` boolean, xác định theo trial chưa chuyển đổi thay cho so hai ngày hết hạn. C108 bổ sung boolean và tóm tắt cho banner (ngày còn lại, mốc/5, trạng thái, khả năng ghi/xuất); C111 bổ sung boolean và tóm tắt trial trước nhánh member, vẫn ẩn chi tiết đơn, thanh toán và dữ liệu nhạy cảm. Gia hạn đồng bộ hạn trial và workspace. Với người có quyền thấy phạm vi, đang trial, sau +7, sau E và archived vẫn true; kích hoạt paid thành công mới false. Cả ba phản ánh cùng trạng thái DB và không thay kiểm quyền máy chủ.
- In, sổ/báo cáo, Excel, CSV, PDF và xuất trực tiếp theo định dạng sản phẩm hỗ trợ phải được gắn **Bản dùng thử** cả trong `[T,E)` và `[E,A)`. Kiểm quyền khi tạo và tải (C130/C148/C179, xuất FE và danh sách chứng từ), chặn link cũ từ đúng A hoặc khi thu hồi quyền, không dùng lại cache sai trạng thái. Tệp mới sau kích hoạt không có dấu; không sửa tệp cũ. **P08:** dấu từng trang in/PDF, từng sheet Excel; CSV giữ nội dung tương thích, đóng ZIP có tên/dấu và tệp thông tin riêng, báo trước định dạng tải.
- E-invoice, nộp tờ khai, ngân hàng chỉ trả **Đã gửi (mô phỏng)** trong trial; không phát sinh số hợp pháp, nộp thật, gửi nhà cung cấp hoặc đưa vào queue thật, kể cả gọi thẳng/job. Sau mua phải cấu hình và xác nhận gửi mới; không phát lại mô phỏng. Không đánh đồng kết nối nghiệp vụ với thanh toán mua gói.

  **DEFERRED · Human duyệt 22/12/2026 (+07), áp dụng cho DT14.** Lý do: hiện chưa có đường gửi thật hóa đơn điện tử, tờ khai hoặc giao dịch ngân hàng cho bất kỳ gói nào (QA `qn-39` đối chiếu 200 route ngày 22/12/2026), nên chưa có luồng thật để thay bằng mô phỏng. Điều kiện mở lại: **bắt buộc hoàn thành và nghiệm thu DT14 trước khi mở bất kỳ kết nối thật nào cho workspace dùng thử**, kể cả mở riêng một trong ba loại. Đợt làm kết nối thật phải ghi DT14 là điều kiện chặn phát hành. Yêu cầu ở dòng trên vẫn còn hiệu lực, không bị xóa hoặc thay nội dung.

F-08: kiểm E/A theo đồng hồ DB cho C115 gửi và C039 nhận lời mời, C128 `/units` và C112–C114 `/book-requests`; chặn ghi từ E kể cả lời mời cũ và gọi thẳng. C105 nhận Partner; `clients` là chiều riêng, bỏ mẫu, áp 10 khách/10 người. Đổi Basic ↔ Pro ↔ Partner kiểm mức dùng và mode/sổ hiện tại; không tự đổi mode theo tên gói. Thiếu ánh xạ được duyệt hoặc vượt hạn thì giữ dữ liệu/lượt theo P06. Link `/api/portal/shares/{id}` kể cả link cũ chịu cùng kiểm quyền và mốc, có dấu khi còn được đọc. C130 là ZIP NDJSON: đánh dấu gói và manifest, giữ định dạng NDJSON và xuất đủ dữ liệu C2–C4 theo quyền. Từ đúng A hoặc khi mất quyền, chặn mở link/tải kể cả đã tạo trước đó.

### Đã thu nhưng chưa kích hoạt · P09 (DT21–22)

Kiểm chứng nhận tiền theo nhà cung cấp, giao dịch, đơn, workspace, gói, kỳ, tiền tệ và số tiền; lưu biên nhận bền vững duy nhất theo cặp nhà cung cấp/giao dịch trước khi báo đã nhận. Lưu lỗi thì không báo thành công, chuyển đối soát. Một giao dịch chính/đơn; biên nhận khác mã vẫn giữ để tra soát/hoàn riêng, không cộng thêm kỳ. Đơn `paid_pending_activation` hiện “Đã nhận tiền, đang kích hoạt” và mã tra cứu; khóa nút trả tiền lại và đường tạo đơn thanh toán thay thế. Thử lại chỉ kích hoạt, không thu lại; chuyển hàng đợi vận hành sau 3 lần lỗi và đối soát hằng ngày.

Khóa đơn/workspace đồng bộ với tác vụ lưu trữ và hoàn; kiểm hạn mức và mốc A theo đồng hồ DB ngay lúc chuyển. Nếu vượt giới hạn, giữ quyền cũ theo E/A, không tự xóa ghế/đơn vị hay thu thêm. Thu trước A nhưng kích hoạt tại/sau A thì ngoại lệ, giữ khóa và biên nhận; nếu đã kích hoạt hợp lệ trước A, tác vụ archived đọc lại và bỏ qua. Biên nhận còn ngay cả khi giao dịch kích hoạt rollback; chưa kích hoạt không bỏ dấu hay mở kết nối. Vận hành tra soát để đề nghị kích hoạt bù có thẩm quyền hoặc hoàn; người duyệt hoàn độc lập kiểm số tiền/lý do, mã hoàn duy nhất; `refund_pending → refunded` chỉ khi có xác nhận. Kết quả chưa rõ phải tra soát trước thử lại. Không vừa kích hoạt vừa hoàn cùng khoản chính; log chuyển trạng thái, không xóa dữ liệu khi có khiếu nại.

F-02: từ A không tạo đơn mới. Giữ biên nhận và đường tra soát khoản thu của đơn trước A, kể cả callback muộn. Đối chiếu thời điểm thu độc lập với callback/kích hoạt; không tự mở sổ từ A. Khoản thu muộn đã phát sinh của đơn cũ cũng được lưu bằng chứng để xử lý ngoại lệ, không thu lại.

### Hành trình, nhắc và đo lường

Checklist nối sau thiết lập Mini 3 bước, gói khác 6 bước. Năm mốc tự tính từ dữ liệu workspace, bỏ qua không chặn và không tính hoàn thành: (1) truy vết chỉ tiêu mẫu về phiếu; (2) chứng từ thật hợp lệ đầu tiên (Mini thu/chi, không tính nháp trống theo P07); (3) Basic mời người và có phiếu qua lập/duyệt/ghi sổ, Mini mời người cùng làm, Pro thêm đơn vị hai và phân quyền, Partner giao một khách cho kế toán; (4) số dư đầu kỳ xác nhận, gồm 0 hợp lệ, hỗ trợ nhập danh mục Excel; (5) báo cáo thật có truy vết đúng đơn vị/khách hoặc lãi lỗ Mini về khoản thu/chi. Dashboard đếm phiếu ghi sổ, báo cáo xem, người mời và mốc/5, không đếm lặp. Mini/Basic hỗ trợ chat giờ hành chính; Pro/Partner hướng dẫn 30 phút qua sales hoặc link tài liệu, demo ghi nhãn. Từ 3 mốc hoặc 3 lời mời khác nhau tạo một đầu mối nội bộ cho Pro/Partner, không chuyển dữ liệu sổ.

Bảy mốc thông báo trong ứng dụng: T+0 mở mẫu, +3 gợi ý nếu chưa có phiếu, +7 tổng kết, E−3 nhắc giá chuẩn, E−1 nhắc mua/gia hạn, E+3 nhắc khôi phục, E+25 nhắc còn 5 ngày để xuất. Hủy lịch cũ theo E mới, không phát lại mốc đã có, dừng lịch trial khi mua. F-05: chỉ bảy mốc trong ứng dụng, một sự kiện T+0 kể cả đăng ký; dùng nhãn Email mô phỏng khi minh họa. Chặn `signup_notice_v1 → queue_notice/enqueue_notice → mail_outbox` và các đường tương đương cho sự kiện trial; thử lại hoặc chuyển paid không phát lại thư trial. Job `settlement_notices_v1` bỏ qua trial chưa chuyển đổi kể cả sau E và archived, không sinh renew-* paid cho các workspace này. Sau mua giữ lịch paid. Expiry lab riêng cho demo: 7/11/13, E, E+25, E+31, gia hạn và khôi phục thời gian không làm đổi đồng hồ/quyền sản phẩm thật. Chỉ số theo gói và cohort kích hoạt: tỷ lệ mốc 2 trong 72 giờ, phút đến truy vết đầu, trung bình mốc/5, tỷ lệ trả phí trong 14 ngày/phần gia hạn/30 ngày sau E, cơ cấu 1/6/12 tháng; đếm workspace duy nhất, không đặt chỉ tiêu trước số nền.

## 8. Quyền, lỗi và các nội dung đã duyệt tại Gate 1

| Luồng | Quyền và kiểm tra máy chủ | Lỗi/kết quả quan sát được |
|---|---|---|
| Chứng từ | Người lập chỉ phiếu được phân công; người duyệt/ký/ghi sổ theo quyền và cấu hình sẵn có, người ký độc lập nếu cấu hình yêu cầu. Mở lại có quyền riêng, đúng MST/năm/kỳ, không tự mở phiếu mình; lịch sử cùng phạm vi đọc. | Thiếu đầu vào: nháp cảnh báo hoặc chặn chuyển bước. Lệch: chỉ đích/dòng/chênh lệch. Phiên bản cũ/kỳ khóa/đã ghi/có thanh toán: không sửa số, dữ liệu hay lịch sử hiệu lực, đọc lại để tiếp tục. |
| Danh mục/tồn | Tách quyền tạo thẻ và ghi tồn đầu; xem theo phạm vi kho, MST, năm. | Mã trùng, thẻ đã phát sinh, tồn đầu khóa, xung đột ánh xạ: không ghi đè; hiển thị điều cần sửa. |
| Giá vốn | Xem đủ **mọi** kho liên đới; tính và ghi sổ đủ quyền toàn phạm vi; khóa kỳ chỉ sau đối soát. | Thiếu quyền: không tiết lộ phạm vi. Thiếu đầu kỳ/TK, giá tạm, chạy lỗi, lệch sổ hay phiên bản cũ: không áp dụng từng phần/không chốt. |
| Đánh số | Tách lập/duyệt, quyền cả dãy, chỉ người lập áp dụng bản đã duyệt; kiểm cả hai lại khi ghi. | Hết hạn, đổi nguồn/lý do, khóa kỳ, tự duyệt, trùng/thiếu chỗ: không đổi một số nào. Xem và duyệt lại khi điều kiện hợp lệ. |
| Trial | Owner/quyền thương mại hiện hành kích hoạt, mua, xin/đổi; thành viên chỉ nghiệp vụ được phân công; Ops đã xác minh có quyền quyết định gia hạn riêng, sales chỉ thấy đầu mối; thu và hoàn có kiểm soát riêng. | Chặn trùng MST, vượt hạn mức, ghi từ đúng E, tải từ đúng A, gọi tích hợp trực tiếp; lỗi không đổi lượt, ngày hay quyền. Trạng thái tiền không chắc chắn dùng tra soát, không bấm trả lại. |

Bất biến xuyên suốt: phiên hợp lệ; kiểm workspace/MST/năm/kho/kỳ và ID đối tượng từ phía máy chủ, không tin cờ quyền/giờ/mô phỏng từ trình duyệt. Không thay mã lỗi/hợp đồng đã duyệt; với lệnh mới phân biệt 400 dữ liệu sai, 401 thiếu phiên, 403 thiếu quyền, 404 đối tượng không được thấy, 409 xung đột trạng thái/phiên bản. Lỗi ghi giữa chừng rollback cả nghiệp vụ và nhật ký giao dịch, ngoại trừ biên nhận tiền bền vững độc lập với kích hoạt. Cùng mã yêu cầu và nội dung có tối đa một hiệu ứng sau khi kiểm lại quyền; mã cũ khác nội dung bị từ chối. Xem trước gắn chủ thể, phạm vi, nguồn, quyền, thời hạn; không nhận kết quả tính/đổi số từ FE. Không lưu dữ liệu nhạy cảm vào log kỹ thuật.

F-09: giữ HTTP 403 `book_subscription_expired` trên các đường cũ đang dùng mã này (gồm portal/dm/purchases khi qua kiểm tra thuê bao). Lệnh mới có thể trả 403 `trial_read_only` khi ghi lúc chỉ đọc, 409 `trial_expired` khi hành động trial xung đột E/A, sau kiểm quyền. Giữ lỗi thiếu quyền/phạm vi hiện hành; FE mới dùng tóm tắt trạng thái để chỉ lối đọc/xuất hoặc hỗ trợ.

| Mã | Nội dung R3 được PO duyệt tại Human Gate 1 |
|---|---|
| P01–P03 | Chặn lưu nháp đủ dữ liệu nhưng sai; quy tắc làm tròn/phân bổ nhiều đích; phiếu đã ký chưa ghi được mở lại, phạm vi người mở và ngoại lệ phụ thuộc Mua hàng. |
| P04 | Bình quân theo TK tồn, thứ tự/cặp chuyển, xử lý bù âm và chốt kỳ; cần xác nhận độ chính xác và ngoại lệ kế toán từ dữ liệu đã được phép dùng. |
| P05 | Chỉ phiếu đã ghi sổ, giữ chỗ số đã cấp, một người lập và một người khác duyệt, cửa sổ 15 phút; cách nhận biết chữ ký ràng buộc số. |
| P06–P08 | Định danh và lượt cũ, chuyển giữa mô hình sổ, cách đếm lời mời, cách tính thời điểm trial, chính sách yêu cầu tồn, cách đánh dấu từng định dạng. Gia hạn paid theo Q06 đã được Human chốt. |
| P09 | Biên nhận, hạn mức tại kích hoạt, thử lại có giới hạn, xử lý ngoại lệ tại/sau A, kích hoạt bù và hoàn độc lập. |
| P10 | Tên quyền, trạng thái kỹ thuật, đường dẫn API mới, kiểu trường/bảng/procedure, phân trang, khóa và hợp đồng tương thích chi tiết theo thiết kế R3 đã duyệt; không suy từ R2.1 thành hợp đồng. Giữ `trial` boolean ở C109, bổ sung C108/C111 theo §7 và giữ biên dữ liệu member. Phân lớp BE theo AGENTS hiện hành. |

## 9. AC định lượng và truy vết nguồn

Giữ 57 AC gốc, cập nhật các ca bị ảnh hưởng và bổ sung AC R3 ở §10. AC liên quan P01–P10 thuộc phạm vi đã duyệt tại Gate 1, chưa có kết quả chạy. Dùng dữ liệu giả, so cả giao diện, gọi trực tiếp và số liệu trước/sau theo quyền. Hồi quy toàn bộ AC nền tương ứng, không thay bằng các ca bổ sung sau.

| AC | Điều kiện đạt | Nguồn |
|---|---|---|
| CT01 | 12/12 lối đúng TAB/luồng; 0 dữ liệu TAB cũ mất; 2 PN phân biệt; số đã cấp không đổi loại/năm. | S17-C §6; S14; `4e4d467` A–C |
| CT02 | Hai dòng lệch +1/−1 vẫn xuất đủ 2 lỗi dù tổng 0; lỗi trỏ đúng hai dòng đích. | S17-C đối chiếu; R §1.2 |
| CT03 | Nháp thiếu giữ được; nháp đủ mà lệch, phím tắt và gọi trực tiếp chặn như nhau, tăng số cấp = 0; sửa khớp thì lưu 1 lần. | S17-C; P01 |
| CT04 | Mua 100 + thuế 10: khấu trừ kho 100, 1331 = 10, công nợ 110; không khấu trừ kho 110, 1331 = 0; phí chỉ tăng trị giá, ngoại tệ kiểm hai vế độc lập. | S14/G3–G7; S17-C; R §1.2 |
| CT05 | 5 nhánh thiếu quyền/sai MST/sai năm/kỳ khóa/tự mở đều 0 thay đổi. | S17-C mở lại; P03 |
| CT06 | Mở phiếu đã ký hợp lệ: ID/số giữ nguyên, phiên bản +1, 1 lịch sử bản trước, trường duyệt/ký hiệu lực đã xóa; yêu cầu cũ thất bại, duyệt lại chưa đủ nếu cần ký độc lập, ký mới đúng phiên bản. | S17-C mở lại; P03 |
| CT07 | Mở và ghi sổ đồng thời chỉ 1 thắng; Mua hàng đã thanh toán chặn; sửa hóa đơn sau ghi đi đường điều chỉnh; hồi quy AC-08/14/16/21 nền. | S14; `4e4d467`; R §1.3 |
| CT08 | Hàng 60+40, thuế 10, công nợ 110 khớp 4 đích; 1 đồng chia đều theo phần dư lớn nhất: ID lớn nhận 1, ID nhỏ nhận 0; tách/gộp giữ tổng từng vai trò; đổi đích mồ côi chặn. | S17-C; R phát hiện CT08; P02 |
| PT01 | Hai vai trò dùng một mã; lọc hai chiều và Xem tất cả đúng; các ca không MST/chi nhánh/danh mục chung không tự gộp sai; user ngoài MST thấy 0 dữ liệu. | S15 #11/GD11–12/DB9–10; `32484c5` |
| PT02 | Sau chuyển và diễn tập quay lui, chênh 131 và 331 riêng theo từng MST/đối tác/TK = 0, không mất phiếu hay phát sinh; gọi bằng role ứng dụng không vượt quyền. | S15 #11; `32484c5`; R §2 |
| WH01 | Hai kho dùng đúng 1 thẻ/MST; 2 MST độc lập. | S15 #19/GD13/DB11 |
| WH02 | `1` và `01` không gộp; chuyển lại lần 2 sinh 0 bản sao, lịch sử phiếu vẫn truy được. | S15 #19/DB11; R §3 |
| WH03 | Hai yêu cầu tạo cùng mã sinh 1 thẻ; người không quyền sinh 0. | S15 GD13; R §3 |
| WH04 | Hủy giữ nguyên nháp; đổi ngữ cảnh giữa lúc chờ không gán thẻ nhầm; lưu thành công chọn đúng dòng. | S15 GD13; R §3 |
| WH05 | Tồn đầu 0 xác nhận khác chưa khai, tra đúng ngày; OpeningBalances C175–C180 dùng chung nguồn theo MST/năm/kho/thẻ/TK; đối soát lượng/tiền lệch 0, khóa đúng năm chặn. | S15 DB11; R §3 |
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
| DT06 | Một mốc tạo 1 yêu cầu chờ, E chưa đổi trước quyết định của Ops đủ quyền; từ chối lưu đúng lý do. | S17-Z Z06 |
| DT07 | Hai mốc, hệ thống xét yêu cầu đồng thời Ops duyệt: E +7 ngày đúng 1 lần; thông báo lịch cũ không trùng. | S17-Z Z06/Z13; P07 |
| DT08 | Đổi gói hợp lệ 1 lần, giữ T/E và dữ liệu; lần thứ hai bị từ chối. | S17-Z Z17 |
| DT09 | Hạ gói vượt hạn: nêu từng chiều vượt, 0 mất dữ liệu/lượt. | S17-Z Z17; P06 |
| DT10 | Ngày 13 mua 12 tháng giảm 10%, kỳ bắt đầu lúc kích hoạt và không cộng ngày trial dư, xác nhận lặp chỉ 1 kỳ trả phí; giữ nguyên dữ liệu; chạy desktop/mobile. | S17-Z Z04/Z14 |
| DT11 | Đúng E chặn mọi ghi, vẫn xuất có dấu; mua ngày +10 mở đúng sổ, kỳ tính từ lúc kích hoạt; desktop/mobile. | S17-Z Z05/Z08/Z14 |
| DT12 | Lab 7/11/13/E/+25/+31, gia hạn/reset; E+25 báo còn 5 ngày, A−1 giây đọc được, đúng A không đọc/xuất; 0 xóa thật; đủ 7 nhắc khi điều kiện đủ. | S17-Z Z05/Z07/Z13 |
| DT13 | In/PDF/Excel/CSV/tải trực tiếp có dấu trong cả trial và đọc; sau mua tệp mới không dấu; thu hồi quyền/A chặn tải cũ. | S17-Z Z08; P08 |
| DT14 | 3 tích hợp trả mô phỏng; 0 gửi ra ngoài/queue thật; sau mua 0 tự phát lại. **[DEFERRED 22/12/2026: chưa đạt, không tính PASS; phải xong trước khi mở kết nối thật cho workspace dùng thử, xem §7]** | S17-Z Z09 |
| DT15 | Mini thu/chi → lãi lỗ tháng truy đúng khoản; người thứ 3 bị chặn. | S17-Z Z15; S17-M Mini |
| DT16 | Pro mẫu 3 đơn vị riêng, thêm đơn vị thứ hai và đổi quyền không lẫn sổ; chặn đơn vị 6 và người 21. | S17-Z Z16/Z19; S17-M Pro |
| DT17 | Partner thấy ≥3 khách mẫu, giao đúng khách, chặn khách 11 và người 11; hết hạn không ghi và không chuyển sổ sang trial khác. | S17-Z Z16/Z19; S17-M Partner |
| DT18 | 3 mốc hoặc 3 lời mời khác nhau tạo 1 đầu mối Pro/Partner; nhấn hướng dẫn mở sales hoặc tài liệu, sales nhận 0 dữ liệu sổ. | S17-Z Z16; S17-M |
| DT19 | Mua thẳng không đổi; 6 tháng giảm 5%, 1 tháng 0%; hủy giữ hạn; giữ nút Gia hạn paid, khóa khi có đơn chờ và banner nhắc từ 15 ngày theo Q06. | S17-Z Z04/Z14; S17-M; R §6 |
| DT20 | Dữ liệu trial cũ không tăng lượt/đổi ngày; C117 chặn đơn mới từ đúng A; đối soát khoản thu tại/sau A không tự cấp quyền. | S17-Z Z01/Z05; R §6; P06/P09 |
| DT21 | Mất kết nối, webhook lặp, lỗi giữa kích hoạt: 1 biên nhận/giao dịch, 1 kích hoạt/đơn, 0 thu lại; khoản thu khác mã giữ riêng; hoàn chỉ xác nhận 1 lần và không đua thắng cùng kích hoạt. | R phát hiện DT21; S17-Z Z01/Z05; P09 |
| DT22 | Thu trước A, phát sinh vượt hạn mức, kích hoạt đua lưu trữ tại A: còn biên nhận, 0 cấp nhầm quyền, 0 thu thêm, 0 mất dữ liệu; tra soát được, không vừa hoàn vừa kích hoạt. | R phát hiện DT22; S17-Z Z01/Z05; P09 |
| ZAC02 | Z14 (chỉ prototype): bộ Node cũ và mới đạt, 2 luồng Basic ở DT10/DT11 đạt trên desktop/mobile, mua thẳng không đổi, bản đóng gói `dist/` qua `check-single-file.js` và bằng chứng bàn giao prototype khớp bản chạy. Không áp trạng thái/dàn công cụ prototype cho BE/FE. | S17-Z Z14 |
| ZAC01 | Z18: bộ `UAT_Testcase_Onboarding_Monetization_4goi.xlsx` có khoảng 15–20 ca trial đại diện cả 4 gói; Z20: `UAT_TrustBook_Tong_the.xlsx` lấy sheet onboarding mới nhất, đối chiếu mốc 136 dòng nêu trong nguồn, cập nhật tổng, 0 thay đổi sheet retest và giữ bản trước. Chưa có hai workbook để xác minh; không ghi đã nghiệm thu. | S17-Z Z18/Z20 |

## 10. AC bổ sung sau review R2

Nguồn F-01–F-10 là báo cáo Neon qn-35 trên snapshot `6d39f40d62689a99ed5676b07e1de2f0d9776565`. Các ca dưới đây bổ sung cho 57 AC cũ và chưa được chạy. Tổng cộng 79 AC. Q06 là quyết định Human cho F-10; P01–P10 đã được duyệt tại Gate 1.

| AC | Truy vết | Đầu vào | Kết quả mong đợi |
|---|---|---|---|
| R3-01 | F-01 · §7, DT06 | Owner/billing/member gọi đường quyết định, Ops thiếu quyền hoặc sai phạm vi, và thử dùng C124/C125 với ID yêu cầu trial. | Đường Ops từ chối khách/Ops không đủ quyền bằng 403 hoặc 404 theo phạm vi; C124/C125 giữ hợp đồng ticket và không đổi yêu cầu trial. Tất cả ca âm có 0 thay đổi E/lượt. Ops đúng quyền có thể từ chối một yêu cầu chờ, lưu đúng người và lý do, E giữ nguyên. |
| R3-02 | F-01 · §7, DT07 | Một yêu cầu đang chờ, workspace đạt mốc 2; chạy tự xét song song cùng hai quyết định Ops. Thử lại tại E hoặc sau khi đã mua. | E chỉ tăng 7 ngày một lần, một kết quả gia hạn và lịch mới không trùng; yêu cầu lặp hoặc đã đóng không cộng ngày lần nữa. |
| R3-03 | F-02 · §7, DT10–11 | Mua và kích hoạt ngày 13 hoặc E+10, lặp xác nhận. Đối chứng một workspace paid gia hạn sớm. | Trial: mỗi đơn chỉ có một kỳ, bắt đầu đúng lúc kích hoạt theo DB, hạn tính từ đó, cờ false sau commit. Paid: kỳ tiếp nối hạn cũ. |
| R3-04 | F-02 · §7, DT20–22 | C117 ngay trước và đúng A khi job chưa chạy; khoản đã thu trước A đến callback sau A; kích hoạt tranh chấp tác vụ lưu trữ/hoàn. | Từ đúng A tạo 0 đơn mới; giữ 1 biên nhận cho giao dịch đã thu, tra soát được, 0 kích hoạt tự động tại/sau A, 0 thu lại, không vừa hoàn vừa kích hoạt. |
| R3-05 | F-03 · §6, DS05–07 | Bản được duyệt hoán vị `PC26-2` ↔ `PC26-3` trong kỳ mở, có bản sao ở 5 bảng và giá trị STT sổ cái. | Hoán vị thành công đúng một lần; 5 bảng đồng bộ, STT đầu phiếu = STT dòng sổ cái; 0 trùng và 0 số tạm lộ ra, lịch sử có cặp cũ/mới. |
| R3-06 | F-03 · §6, DS05–07 | Cập nhật trực tiếp dưới quyền ứng dụng, gắn cờ giả, sai MST/năm/ID, hoặc gây lỗi sau khi đã cập nhật một bảng; thử cấp số song song. | Ba guard giữ hiệu lực; đường thường bị chặn theo mã cũ `TBLCK`/`number_locked` khi phù hợp. 0 ghi dở, 0 trùng, snapshot của cả 5 bảng, bộ đếm và lịch sử giữ nguyên sau rollback. |
| R3-07 | F-04 · §7, DT01/DT07/DT12 | Gọi C108/C109/C111 ở T, sau +7, đúng E, đúng A và sau khi kích hoạt paid. | Cờ true ở 4 trạng thái trial chưa chuyển đổi; false khi paid. Hạn hai nguồn tăng đúng 7 ngày; banner/trạng thái và quyền ghi/xuất đúng mốc. |
| R3-08 | F-04 · §7 | Owner, billing, member được phân công và tài khoản không có phạm vi gọi cả ba API. | Member thấy tóm tắt trial trong phạm vi của mình, 0 chi tiết đơn/thanh toán hoặc dữ liệu ngoài phạm vi; role ngoài phạm vi không thấy sổ/tóm tắt trái quyền. Quyền thương mại cũ giữ nguyên. |
| R3-09 | F-05 · §7, DT12 | Đăng ký, chạy job định kỳ và lặp quá trình đến E+25, đủ điều kiện hiển thị cả 7 mốc. | Đúng 7 thông báo trong app gồm 1 T+0; 0 renew-* paid cho trial, 0 thư trial trong outbox và 0 lần gửi thật. |
| R3-10 | F-05 · §7, DT07/DT19 | Gia hạn sau một số mốc đã phát, chạy job lặp và chuyển paid khi có sự kiện trial cũ đang chờ. | Mốc đã phát không lặp; mốc tương đối chưa phát bám E mới. Sau mua 0 thư trial và 0 phát lại; workspace paid đối chứng vẫn nhận lịch paid hiện hành. |
| R3-11 | F-06 · §2, CT08 | ID tăng dần; tổng 5, cơ sở [4,3,3]; tổng 2, cơ sở [11,10,10]. | Lần lượt [2,1,2] và [1,0,1], tổng đúng 5 và 2; mỗi phần sai lệch so suất chính xác dưới một đơn vị nhỏ nhất. |
| R3-12 | F-06 · §2, CT08 | ID tăng; tổng 1 với [50,50] và [1,1,1]; tổng −5 với [4,3,3]; tổng 0; tổng khác 0 có cơ sở tất cả 0; tổng VND 1,5 với [1,1]. | Lần lượt [0,1], [0,0,1], [−2,−1,−2], mọi phần 0, bị chặn, và [1,1] do HALF_UP tổng lên 2. Đảo thứ tự nhập nhưng giữ ID không đổi kết quả. |
| R3-13 | F-07 · §4–5, WH05 | Nhập tab kho qua C180 và lưu trực tiếp qua luồng OpeningBalances cho hai năm, hai kho/TK; đối chiếu màn, C178 và xuất C179, gồm 0 xác nhận và chưa khai. | Các đường dùng cùng một nguồn; lượng/tiền lệch 0, mỗi bản ghi đúng MST/năm/kho/thẻ/TK, 0 và chưa khai phân biệt, không ghi nguồn cũ. |
| R3-14 | F-07 · §4–5, WH05/GV09 | C176 khóa năm N rồi thử sửa/nhập N và N+1; mở đúng năm qua C177 nếu được quyền. Sửa tồn đầu hợp lệ khi đã có phát sinh và thử áp bản xem trước cũ. | N bị chặn, N+1 không bị khóa lây. Sai quyền mở thay đổi 0; sửa hợp lệ đánh dấu tính lại từ đầu năm, bản cũ hết hiệu lực; kỳ/năm đã chốt không đổi. |
| R3-15 | F-08 · §2/5/6, CT03 | C133 tắt duyệt: thử lệch đủ dữ liệu, sau đó phiếu hợp lệ tác động kho khi cấp số thường chạy đồng thời. | Ca lệch sinh 0 phiếu/số/đánh dấu; ca hợp lệ ghi đúng một phiếu, không trùng số, đánh dấu tính lại cùng giao dịch. |
| R3-16 | F-08 · §5, GV09 | BookAssignments PUT /units/{mst}/period ở nhánh `purchase.period`, có giá tạm hoặc phát sinh lùi ngày đồng thời; so BookPeriods/C191. | Các đường nhất quán: 0 khóa khi còn giá tạm hoặc chưa đối soát. Chỉ cho khóa sau tính, ghi và đối soát chênh 0. |
| R3-17 | F-08 · §7, DT11 | Đúng E gọi trực tiếp C115 gửi, C039 nhận lời mời cũ, C128 thêm đơn vị và thao tác ghi C112–C114. | 0 lời mời/thành viên/liên kết/yêu cầu mở sổ mới hoặc thay đổi trái phép; vẫn đọc và xuất có dấu nếu được quyền. |
| R3-18 | F-08 · §7, DT16–17 | C105 đăng ký Partner; thử khách 11, ghế 11, thêm mẫu; đổi Basic → Pro rồi thêm đơn vị thứ hai nếu mode phù hợp; thử chuyển cần ánh xạ chưa duyệt. | Partner kích hoạt đúng gói, chặn khách/ghế 11 và không đếm mẫu. Chuyển hợp lệ giữ mode và sổ, thêm được đơn vị 2. Ca không tương thích không đổi dữ liệu, mode hoặc lượt. |
| R3-19 | F-08 · §7, DT13 | Link shares và C130 trong [E,A), ZIP có dữ liệu được cấp quyền thuộc C2–C4; thử link cũ khi quyền bị thu hồi hoặc đúng A. | Trang đọc và manifest/gói có dấu, NDJSON vẫn đọc được, xuất đủ phạm vi và không lộ bảng/dòng ngoài quyền. Sau thu hồi hoặc A: 0 trang/ZIP đọc được. |
| R3-20 | F-09 · §2, CT06–07 | Mở lại phiếu đã ký, nộp, duyệt lại rồi thử ghi trước khi ký độc lập; thử dùng phiên bản cũ và thao tác Mua hàng ngoài phạm vi số. | Giữ đúng một snapshot cũ, duyệt/ký hiệu lực xóa sau mở. Cả ghi trước ký mới, dùng phiên bản cũ và sai phạm vi số đều bị chặn. Ký mới đúng phiên bản mới ghi được. |
| R3-21 | F-09 · §8, DT11–13 | Cùng sổ ở đúng E: gọi ghi qua endpoint cũ có hợp đồng lỗi thuê bao và đường trial mới; thử tài khoản sai quyền. | Đường cũ giữ 403 `book_subscription_expired`; lệnh mới phân biệt 403 `trial_read_only` và 409 `trial_expired` theo điều kiện. Sai quyền giữ mã cũ và không lộ trạng thái; 0 ghi. |
| R3-22 | F-10 · Q06/§7, DT19 | Paid còn 16, 15, 4 và 1 ngày, có/không đơn chờ; so luồng trial ở các mốc nhắc. | Nút Gia hạn paid giữ như nền, khóa khi có đơn chờ; banner bắt đầu nhắc từ 15 ngày, giữ lịch paid hiện hành. Trial vẫn đúng 7 mốc, không nhận lịch paid. |

**Giới hạn bằng chứng:** 9 assets prototype và hai workbook Z18/Z20 không có trong bộ đã đọc; không kiểm chứng replay prototype, file UAT hoặc hành vi chạy thật. Chưa chạy code, migration, DB hay test. Chờ chỉ định triển khai; khi được giao, dùng commit ghi phê duyệt Gate 1 làm mốc. Bằng chứng triển khai, UAT và Gate 2 được ghi riêng.
