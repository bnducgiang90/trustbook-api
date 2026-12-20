# Kế hoạch kỹ thuật BA 17/12 cho chứng từ, kho và dùng thử

| Theo dõi | Giá trị |
|---|---|
| Phạm vi | FEAT-BA-1712 · TASK-BA-1712-PLAN · SA/Tech Lead · 20/12/2026 |
| Trạng thái | DRAFT · SPEC đã viết, PLAN đã thiết kế, chưa duyệt Gate 1, chưa triển khai hay UAT thay đổi mới |
| Nguồn | [SPEC.md](SPEC.md) tại `8734d9dc5bb0edd57f097fd05d6e6d8f8952b77f` · 57 tiêu chí, Q01–05, P01–10 |
| Nền | `feature/trustbook-commerce` · klktaccouting-v2 `195a73126bc7f0dfbc18b86f2c4b6b5cb6037a3c` · klkt-accouting-web-v2 `276fad678738365e5f8c5f7b016e9e96f7edffa1` |
| Bằng chứng | Đã đối chiếu luồng Java, SQL và màn FE trên hai mốc nền. Tên mới trong tài liệu là đề xuất P10. Kết quả vòng 1 trên dự thảo trước không phải phê duyệt bản Git này. |
| Việc tiếp | Rà soát độc lập đúng cặp SPEC/PLAN, trình PO chốt P01–10, ghi mốc phê duyệt vào Git trước khi lập trình. |

## 1. Thứ tự và phạm vi

Tách thay đổi theo nguồn số liệu. Giữ hợp đồng đối tác ở `32484c5` và các điều khoản B4 Rev 2 ở `4e4d467` mà SPEC mới không sửa. Bảng này phân bổ đủ 57 tiêu chí. Kết quả thử cũ chỉ dùng để xác định ca hồi quy.

| Mốc và mã việc | Phụ thuộc | Phạm vi và bằng chứng để chuyển bước |
|---|---|---|
| C1 · TASK-C1-REV · #11 | Nền đã merge | PT01–02. Kiểm danh mục chung, ánh xạ giấy tờ cũ, đối chiếu 131/331 và quyền thực thi. Phát hành riêng trước C2. |
| TASK-B4R3 · chứng từ | Chốt P01–03 | CT01–08 trên 12 lối vào, C003 và đường ghi trực tiếp. Mở đường xử lý nháp cũ trước bật kiểm bắt buộc. |
| TASK-C2 · #19 | C1 đã phát hành, liên kết B4R3 ổn định | WH01–06. Từng kho và TK khớp. Mua hàng nhận Không khấu trừ, kiểm lại CT04. |
| TASK-C3 · #20 và #21b | C2, đủ tồn đầu, P04 | GV01–10. Kiểm sổ phụ, sổ cái và phạm vi điều chuyển trước mở chốt kỳ. |
| TASK-C4 · #5 | B4R3, P05, dùng chung khóa cấp số | DS01–07. Độc lập C2/C3, tránh thay đồng thời thủ tục cấp số. Sau khi có C3 chạy lại GV03, DS04 và DS06. |
| TASK-TRIAL-02 · thương mại | Q01–04, P06–09. Luồng thật Basic cần B4R3 | DT01–22. Xác nhận ranh giới quyền và thanh toán trước mở giao diện. Basic trước, sau đó Mini, Pro, Partner. |
| TASK-BA-1712-EVIDENCE | Bản prototype đủ assets và hai workbook | ZAC01–02 riêng. Thiếu 9 assets, hai workbook và bằng chứng chạy. Không suy số ca đã đạt từ PLAN của prototype. |

Mỗi mốc triển khai dùng hậu tố BE, FE, REV khi giao việc. BE sở hữu controller/service/repository theo miền, procedure và migration trong `src/main/resources/db`, kiểm thử tương ứng và hồ sơ bàn giao. FE sở hữu `src/views/portal`, `purchases`, `danhmucchung`, `commerce` theo từng phần dưới, router, store và test liên quan. Chỉ thay phần được giao. Không sửa luồng legacy hay mã của đơn vị khác. Kiểm HEAD, file đang sửa và quyền trước khi nhận việc.

## 2. Quy tắc dùng chung cho các hợp đồng

- Đường dẫn tính từ `/api`. Controller nhận HTTP, Service xử lý nghiệp vụ và biên giao dịch, Repository gọi IDatabaseExecutor tới procedure. Dùng JsonNode, không đưa SQL vào Java. Procedure nhận tham số theo mẫu hiện có, không tự commit. Một lệnh ghi trong một giao dịch Service, rollback cả SQLException và lỗi nghiệp vụ sau ghi. Riêng biên nhận tiền và kích hoạt là hai lệnh độc lập tại §7.
- Máy chủ lấy chủ thể từ phiên và xác thực workspace, MST, năm, kỳ, kho, quyền thao tác và ID liên quan. Với thao tác nhiều đối tượng, xác định toàn bộ phạm vi liên đới trước trả kết quả. Lọc cả số đếm, lịch sử, trang tiếp theo, báo cáo và tệp. Không tiết lộ đối tượng ẩn qua lỗi. Quyền mới mặc định chưa cấp. GRANT tối thiểu cho role ứng dụng, không mở quyền ghi trực tiếp vào bảng lịch sử.
- ID, MST, mã, tiền và lượng truyền dưới dạng chuỗi trên lệnh mới. Ngày YYYY-MM-DD, thời điểm ISO 8601 có múi giờ, version nguyên, requestId UUID. FE Big.js, BE BigDecimal và DB numeric. Làm tròn theo SPEC P02/P04. Không đổi tên, mã lỗi, kiểu số hay vỏ phản hồi hiện hành kể cả `/dm`. Chỉ thêm trường tùy chọn vào đường cũ. Đường ghi mới cần requestId, sửa đối tượng cần version đang đọc.
- Ghi khóa duy nhất theo chủ thể, phạm vi, thao tác và requestId. Ràng buộc nội dung chuẩn hóa với khóa. Sau kiểm lại quyền, gửi trùng cùng nội dung trả đúng kết quả trước, khác nội dung trả 409 `request_conflict`. Không dùng một khóa để truy cập kết quả của người khác. Ghi kết quả, trạng thái và audit cùng giao dịch. Chỉ thử lại tự động lỗi truyền tải với khóa cũ. Lỗi 409 cần đọc lại, không ghi đè dữ liệu người dùng.
- Trả 200 trừ trường hợp nêu riêng. Lệnh mới trả lỗi `{code,message,issues[]}`, 400 sai dữ liệu, 401 thiếu phiên, 403 thiếu quyền, 404 tài nguyên bị ẩn, 409 xung đột phiên bản hoặc trạng thái. Danh sách nhận page từ 1, size mặc định 30 tối đa 100, trả items và total, sắp ổn định theo ID cuối cùng. FE giữ dữ liệu khi lỗi, hiển thị dòng đầu sai và thao tác khắc phục. Đổi đơn vị, năm, không gian hoặc đăng xuất phải kiểm nháp, bỏ cache và phản hồi trễ.
- Dữ liệu kế toán lấy khóa cùng thứ tự theo MST, năm, tháng, dãy, kho, vật tư, TK, ID. Thao tác cần nhiều tháng hoặc nhiều kho khóa toàn bộ tập theo thứ tự, kiểm lại phiên bản và phạm vi sau khóa. Nếu xuất hiện phụ thuộc mới thì hủy và tính lại. Không giữ transaction trong lúc chờ người dùng. Khi chuyển quyền ghi hoặc thay nguồn đọc phải thu hồi cache tại máy chủ và FE.

## 3. B4R3 và đối tác

### Điểm tích hợp ở nền

| Luồng | Gọi qua Service → Repository → procedure |
|---|---|
| C196 PUT /portal/work/vouchers/{id} | WorkspaceService → WorkspaceRepository → portal_v2.work_save_v1 |
| C189 POST /portal/voucher-reviews | VoucherService → VoucherRepository → portal_v2.review_submit_v1 |
| C192 POST /portal/voucher-reviews/{id} | VoucherService → VoucherRepository → portal_v2.review_decide_v1 |
| C205 POST /portal/voucher-reviews/{id}/invoice | VoucherService → VoucherRepository → portal_v2.review_invoice_v1, chỉ thông tin hóa đơn |
| C003 POST /purchases/{mst}/{period}/{id} và C004 payments | PurchaseService → PurchaseRepository → purchase.change_v1 và purchase.pay_v1 |

**P01–02.** Thêm `lineId` ổn định vào từng dòng nguồn, từng dòng đích trong payload phiên bản. Dòng chi tiết có `allocations[]` gồm `entryId, role, side, account, subjectId, currency, amount, baseAmount`. Tách hàng, thuế khấu trừ, thuế phân bổ, thanh toán, vốn, tài sản. Kiểm khóa (phiếu, phiên bản, dòng nguồn, vai trò, dòng đích), cấm trùng và tham chiếu vượt phiếu. Với dữ liệu cũ ánh xạ duy nhất theo snapshot đúng phiên bản. Giữ nháp cũ mơ hồ ở trạng thái cần xử lý trước gửi. FE cũ không hỗ trợ nhiều đích không được làm mất allocations khi lưu lại, trả 409 `client_upgrade_required` nếu không bảo toàn được.

Đề xuất `portal_v2.voucher_check_v1` dùng chung, gọi dưới khóa trước mọi đường chuyển bước, kể cả Mua hàng và ghi không qua duyệt. Không tin kết quả preview phía khách. Dựng các tổng theo nhóm độc lập của từng TAB, đích, tài khoản, chiều, đối tượng, đồng tiền và vai trò. Kiểm cả nguồn lẫn đích, tách phép so tiền quy đổi. Khóa quy tắc phân bổ bằng CT08. Bảo toàn E2, F3 và G3–12. Trả `issues[]` gồm code, severity, tab, row từ 1, field, entryId, currency, expected, actual, delta bằng thực tế trừ kỳ vọng. Khuyết khi nhập dở cho lưu có cảnh báo, sai xác định trả 400 `validation_failed` trước cấp số. FE `Drafts.vue`, `voucher-draft.js`, `ReceiptForm.vue` giữ liên kết khi sắp xếp, tách hoặc gộp và dẫn về từng dòng sai. Dùng một ma trận loại do BE cung cấp qua trường bổ sung `kinds[].tabs` trên dữ liệu mở màn nhập, khóa nghiệp vụ thay vì ký hiệu PN. Hiện lại TAB cũ có dữ liệu và chỉ cho xử lý dòng cũ.

**P03.** Bổ sung `POST /portal/voucher-reviews/{id}/reopen` qua VoucherService và VoucherRepository tới `portal_v2.review_reopen_v1`. Mua hàng thêm `action=REOPEN` ở C003. Cả hai nhận version, reason 1–500 ký tự đã trim và requestId. Portal trả `{id,state,version,voucher_number,requiresSignature}`, Mua hàng giữ vỏ cũ. Kiểm `voucher.reopen`, cấm người lập tự mở. Khóa kỳ, phiếu và phụ thuộc thanh toán, kiểm sau khóa rồi lưu snapshot bất biến kèm người mở, lý do, trạng thái duyệt/ký cũ, thời điểm và phiên bản. Trả về returned hoặc DRAFT của Mua hàng, giữ ID và số, tăng version, bỏ hiệu lực ký/duyệt, lưu chênh lệch các lần sau. Từ chối 409 `period_locked, dependent_payment, already_posted, version_conflict`. Không gộp với C205. Hiện cảnh báo phải ký lại trên `VoucherReviews.vue` và Mua hàng, lịch sử chỉ đọc theo quyền. Thử hai thứ tự đua với ghi sổ.

**#11.** Kiểm kê dữ liệu danh mục chung có sẵn trước khi di chuyển. Đối chiếu thẻ 131/331, chi nhánh, thiếu MST, vai trò kép, tên cũ và hóa đơn đến theo ánh xạ. Giữ quyết định gộp của kế toán, không tự dọn bảng. Chạy đối soát trước/sau từng đối tác, tài khoản và tổng theo MST trên bản sao. Kiểm thử cả đường ghi trực tiếp và quyền role ứng dụng. Nếu dữ liệu chưa được phân loại hoặc lệch khác 0 thì dừng bước chuyển.

## 4. C2 và C3

### Danh mục và số dư

Đề xuất `item_group` và `item` theo MST, duy nhất mã chuỗi trong MST. Khóa ngoại có MST, `item_account` chứa các TK được phép. `item_opening` khóa MST, năm, kho, itemId, account, có qty, amount, confirmed và version. Bảng ánh xạ ID cũ và ảnh chụp tên/nhóm/ĐVT giữ truy vết. Cấm đổi mã, nhóm và ĐVT sau phát sinh theo đề xuất SPEC. C146, C148, C149 cùng nguồn đọc và kiểm quyền với UI mới. Chặn đường ghi cũ có thể làm mất khóa hoặc vượt quyền.

| API mới qua ItemService → ItemRepository | Procedure portal_v2 và kết quả |
|---|---|
| GET /portal/items?warehouse=…&date=…&q=… | item_search_v1 trả id, code, name, groupId, uom, accounts, available, openingKnown, version |
| POST /portal/items | item_create_v1 nhận code, name, groupId, uom, accounts, requestId. Trả thẻ hoặc 409 item_exists |
| PUT /portal/item-openings/{warehouse}/{itemId} | item_opening_save_v1 nhận balances gồm account, qty, amount, confirmed, kiểm quyền riêng và version, trả version mới hoặc 409 opening_locked |

FE tìm theo kho/mã/tên, trả tiêu điểm về số lượng sau tạo nhanh. Lưu thẻ độc lập, không làm mất nháp. Phân biệt đầu kỳ 0 và chưa có số liệu. Tại Mua hàng ô Không khấu trừ dùng đúng G3–G7, nhắc cấp số theo C1–C6. Dữ liệu `tbldmvattu_hanghoa` qua bước kiểm kê, ánh xạ kế toán, nạp lặp an toàn và đối chiếu theo đúng khóa. Đặc biệt kho 1 và 01 tách riêng. Không xác nhận chuyển nếu còn xung đột tên, nhóm, đơn vị tính hoặc tài khoản.

### Mô hình tính giá và khóa kỳ

Cấu hình `stock_method` theo MST/năm. `stock_movement` lưu ID phiếu, dòng, vế chuyển, ngày, lượng, tiền và phiên bản. Khóa định giá gồm MST, năm, kho, vật tư, TK tồn. `cost_run, cost_result` giữ phiên bản nguồn, chi tiết giá, cờ tạm, số đã ghi, chênh và tham chiếu bút toán. `cost_dirty` giữ mốc sớm nhất cần tính lại theo khóa. Mọi thay đổi lùi ngày hoặc hủy ghi dấu trong chính giao dịch phát sinh, lan theo cặp điều chuyển và số dư chuyển năm. Không dùng STT để định thứ tự.

1. Áp thuật toán SPEC §5 theo từng khóa. Khởi đầu từ dư đã xác nhận. Tính tối thiểu 12 chữ số lẻ bằng số thập phân. Phí và thuế không khấu trừ tính một lần. Xuất hết lấy số tiền còn lại. Tách xuất nhiều TK thành từng vế, áp giá từng TK, không dùng giá gộp. Chuyển kho ghi vế nguồn và đích đồng thời. Theo dõi phần âm chưa bù theo thứ tự phát sinh, tính lại bằng giá nhập thực tế, không gán giá 0 khi thiếu.
2. Duyệt đồ thị phụ thuộc, kiểm quyền toàn bộ tập, ẩn cả tổng khi thiếu quyền. Chặn vòng không xác định, đầu kỳ thiếu, TK mơ hồ, giá chưa giải quyết. Phân biệt giá tham khảo, giá tạm, số chính thức và đã ghi. Màn Tính giá vốn, TAB Xuất và báo cáo NXT cùng đọc nguồn có phiên bản. Chỉ áp dụng cả tập sau xác nhận. Ghi chênh so với bút toán hiện hữu đúng dòng. Giao dịch lỗi giữ bản thành công trước và cờ cần tính lại.
3. Đặt kiểm tra chung `portal_v2.cost_close_check_v1` trước các đường khóa/chốt, gồm BookPeriods → PeriodService → PeriodRepository → `period_change_v1` và C191 → `review_period_v1` nếu chuyển sang trạng thái khóa. Bao phủ kỳ Mua hàng và kết chuyển năm. Cùng khóa với ghi phiếu và tính giá. Chặn nếu còn dirty, chạy dở/lỗi, giá tạm, thiếu ánh xạ, chênh chưa ghi hoặc số dư từng TK chưa khớp. Không cho sửa lùi ngày tác động kỳ đã khóa.

CostService → CostRepository → `portal_v2.cost_reference_v1, cost_preview_v1, cost_apply_v1, cost_read_v1`. `GET /portal/stock/cost-reference` cần warehouse, itemId, account, date, trả qty, unitCost có thể null, provisional, sourceVersion và asOf. `POST /portal/stock/cost-runs/preview` nhận from, to, warehouseIds, itemIds, trả §5 kèm affectedScopes, movements, postings. `POST /portal/stock/cost-runs/{id}/apply` và `GET /portal/stock/cost-runs/{id}` theo §5. 409 `opening_missing, account_mapping_required, provisional_cost, period_locked, preview_stale`.

## 5. Xem trước dùng chung và C4

Mỗi bản xem trước lưu id, người tạo, workspace, MST, năm, điều kiện lọc, phiên bản các nguồn liên quan, chính sách quyền và expiresAt. Phản hồi `{id,state,version,sourceVersion,expiresAt,summary,rows,blockers}`. Phân trang phần chi tiết, tổng cho toàn bộ phạm vi. Giới hạn 15 phút từ lúc tạo cho C4, đề xuất cùng thời hạn cho C3. Lệnh áp dụng lấy `{requestId,version,sourceVersion,reason}` và trả `{id,state,version,changedCount,historyId}`. Không nhận giá hoặc số mới từ máy khách. Sau khóa, đối chiếu ngữ cảnh, quyền, trạng thái, thời hạn, nguồn và blocker trước khi ghi. Phiên bản nguồn gồm cả thay đổi do thêm hoặc xóa dòng. Hết hạn hoặc sai dữ liệu trả 409 `preview_stale`. Sau thành công gửi lặp lại bằng requestId cũ chỉ nhận lại kết quả đã ghi theo quyền hiện tại.

RenumberService → RenumberRepository → `portal_v2.renumber_preview_v1, renumber_submit_v1, renumber_decide_v1, renumber_apply_v1, renumber_read_v1`. Lưu `renumber_run` và `renumber_line` theo ID nghiệp vụ, số trước/sau, lý do, thời gian và tham chiếu lần phục hồi. Lịch sử quyết định chỉ bổ sung. FE tách màn xem trước, hộp duyệt và lịch sử. Hiển thị rõ hai nguồn PN chung dãy, UNC riêng và mọi số giữ chỗ.

| Đường dẫn /portal/renumber | Kiểm tra và trạng thái |
|---|---|
| POST /preview | year, fromMonth, toMonth, mode number/book/both, codes, reason. STT chỉ toàn dãy năm trong khoảng tháng mở. Trả bản xem trước, lý do bỏ qua và lỗi cản trở |
| POST /{id}/submit | Quyền voucher.renumber, đúng người lập. requestId, version, sourceVersion, reason khớp bản xem trước. preview → pending |
| POST /{id}/decision | Quyền voucher.renumber.approve, khác người lập. Thêm decision approve/reject và decisionNote riêng. pending → approved hoặc rejected. Không kéo dài hạn |
| POST /{id}/apply | Người lập áp dụng khi đã duyệt. Kiểm quyền cả hai, cùng phạm vi, lý do, số cũ/mới và nguồn. approved → applied |
| GET /{id} | Xem chi tiết, tiến độ và lịch sử sau kiểm quyền toàn dãy |

Khóa đồng bộ `voucher_counter` theo MST/năm/`KIND:<ký hiệu>` và `BOOK_STT` với các luồng cấp số hiện có. Dựng tập ID duy nhất từ sổ, duyệt, nháp, mua hàng và thanh toán. Đếm số đã giữ chỗ một lần cho mỗi phiếu. Chỉ dùng thứ tự ghi gốc, ngày, ID như SPEC §6. Chữ ký không xác định có ràng buộc số hay không thì chặn và liệt kê để xác minh. Không sửa chữ ký. Phát hiện số mới vượt đoạn cố định, trùng không xử lý được hoặc kỳ khóa thì từ chối toàn bộ với `number_conflict` hoặc `period_locked`. Kiểm kê ràng buộc và trigger hiện có trước migration. Đề xuất kiểm duy nhất hoãn tới cuối giao dịch trên khóa bị hoán vị, bảo vệ đường ghi thông thường và không tắt trigger. Nếu ràng buộc hiện hành không hỗ trợ thì chặn phát hành cho đến khi chứng minh được phép hoán vị an toàn. Cập nhật mọi bản sao theo ID, không thay khóa liên kết hay mốc cấp cao nhất. Đối chiếu nội dung sổ, giá vốn và hóa đơn trước commit.

## 6. Trial, hạn mức và cách ly dữ liệu

### Mô hình chuyển tiếp

C105 `POST /commerce/signup/trial` đi qua BookEnrollment → SignupService → SignupRepository → `commerce.signup_trial_v1` và `signup_savetrial_v1`. C111 `GET /commerce/workspaces/{wid}` dùng BillingController và BillingService. C117 dùng BillingController và OrderService. Lấy chữ ký ở code nền khi bảng route cũ còn ghi tên controller khác.

1. Mở rộng `commerce.trial` theo workspace với gói gốc/hiện tại, startedAt, endsAt, archiveAt, extendedAt, switchedAt, convertedOrderId, version. Đồng bộ với hạn mức `workspace`. Ranh giới T, E, A theo SPEC §7 và đồng hồ DB tại thời điểm quyết định sau khóa. Không phụ thuộc lịch job, FE hoặc chỉ so sánh hai ngày hết hạn. Khi gia hạn tính A từ E mới, khi mua giữ lịch sử dùng thử. Không áp dụng vòng đời trial cho gói trả phí.
2. Giữ chỉ mục một lượt mỗi MST chính sau chuẩn hóa, không mất số 0 hoặc mã chi nhánh. Đề xuất P06 lưu quan hệ MST con/khách theo workspace và cấm sao chép dữ liệu qua trial khác, không tự coi mỗi MST con là người đăng ký mới. Lập sổ lượt theo loại định danh đã xác minh và gói, khóa duy nhất theo định danh chuẩn hóa có bảo vệ và gói. Không dùng số tự nhập làm bằng chứng. Trước khi bật cần xác nhận nguồn xác minh và chính sách đối với tài khoản cũ thiếu định danh. Không tự cấp thêm lượt.
3. Nạp lượt cũ theo gói và thông tin đã xác minh, so từng workspace, giữ T/E, dữ liệu và đơn. Chỉ thay `trial_once_per_email` toàn cục sau khi có chỉ mục mới, đủ dữ liệu và mọi đường ghi đều dùng quy tắc mới trong cùng đợt chuyển. Nếu chưa đủ thì chặn mở chính sách mới. Khi quay lui, dừng đăng ký mới và giữ lịch sử, không xóa dữ liệu để phục hồi chỉ mục toàn cục. Đăng ký đồng thời trùng khóa rollback cả workspace chưa hoàn tất.
4. Bảng cấu hình hạn mức dùng chung với gói trả phí theo SPEC §7. Tính lại đơn vị, khách hàng, người dùng và lời mời còn hiệu lực dưới khóa workspace trước thêm thành viên, đổi gói và kích hoạt. Đổi gói cần bảo toàn mô hình sổ, giữ T/E, ghi lượt đích và lần đổi cùng giao dịch. Không tự chuyển Mini sang sổ doanh nghiệp, hoặc ngược lại, khi chưa có quy tắc chuyển đổi.
5. Tách `sample_workspace` duy nhất theo workspace và gói, có ID tổng hợp, kho dữ liệu mẫu và quyền truy cập độc lập. Không dựa vào bộ lọc FE để tách dữ liệu. Session mẫu ngắn hạn ràng buộc người, gói và phiên bản quyền. API mẫu không nhận MST thật, không gọi thủ tục ghi sổ thật. Đổi ngữ cảnh hủy yêu cầu cũ, xóa dữ liệu đệm liên quan và hỏi xử lý nháp. Chỉ sự kiện truy vết mẫu đầu tiên được tính vào mốc thật.

### API và trải nghiệm

Giữ C105 gồm plan, unit, thông tin liên hệ, consent, termsVersion và kiểm đơn chờ. Thêm requestId cho FE mới. C111 giữ `trial` boolean. Bổ sung `trialInfo` có state, plan, startedAt, endsAt, archiveAt, extended, switched, version, limits, usage, milestones, canExtend, canChangePlan, canExport, canWrite, simulationOnly. Không thay `status` xét mở sổ. Không cấp quyền sổ khi hồ sơ còn chờ. Hạn mức dùng units, clients, seats, chiều không áp dụng trả null.

Các đường dưới `/commerce/workspaces/{wid}` qua TrialService → TrialRepository → schema commerce, trừ luồng có sẵn. Kiểm quyền phía máy chủ dù khách biết URL.

| Đường | Đầu vào, procedure và kết quả |
|---|---|
| POST /trial/extension | version, requestId. trial_extend_v2 trả trialInfo khi đủ 2 mốc. Thiếu mốc trả 202 và mã yêu cầu pending, tái dùng C124/C125. Quyền vận hành trial.extend.approve, ghi quyết định và lý do. Kiểm giới hạn một lần ngay khi cấp |
| POST /trial/plan | version, requestId, plan. trial_plan_v2 trả trialInfo hoặc 409 limit_exceeded với từng chiều. Chặn khi có đơn chờ |
| GET /trial/progress | trial_progress_v2 trả mốc, số liệu và bước tiếp theo theo quyền. Không nhận tổng tự khai |
| POST /trial/sample | requestId. trial_sample_v2 trả sampleId và ngữ cảnh ngắn hạn sau kiểm quyền |
| POST /orders | C117 tái dùng checkout, báo giá và thanh toán hiện hành. Một đơn không kích hoạt hai kỳ |

Dùng `trial_status_v2` làm nguồn chính sách khi đăng ký, đọc sổ, ghi sổ, import, mời, xuất, tải và chạy job. Sau E chặn ghi dữ liệu kế toán, vẫn cho thanh toán và đọc/xuất theo quyền đến trước A. Sau A chỉ còn tình trạng dịch vụ và hỗ trợ. Lỗi mới 409 `trial_already_used, extension_used, plan_change_used, order_pending, trial_expired`, 403 `trial_read_only`, giữ `book_access_archived` hiện hành. Không tiết lộ người từng đăng ký.

- Tại bảng giá, giải pháp, `CheckoutForm.vue` và `Service.vue` cho đăng ký trực tiếp không nhập tiền. `SubscriptionBanner.vue`, `PlanStatus.vue` và dashboard hiển thị ngày còn lại, mốc, lối mua và tình trạng đơn. Giữ quy tắc chu kỳ và giảm giá, luồng gia hạn gói trả phí. Đặt Basic trước, kiểm DT01–14 và DT19–22, rồi thêm ba gói và chạy lại DT01–22 ở các gói liên quan.
- Duy nhất một sự kiện hoàn thành theo workspace, mốc và chứng cứ nguồn. Dùng sự kiện đáng tin cậy sau commit. Tính lại khi đổi gói. Bỏ qua không tăng mốc. Bộ đếm và báo cáo đo lường tuân thủ SPEC §7, kiểm loại dữ liệu mẫu. Lịch thông báo theo T/E có version, hủy lịch cũ sau gia hạn hoặc mua, chống lặp mốc đã gửi. Chỉ thông báo trong ứng dụng. Không đưa đồng hồ thử hay giả vai trò admin lên môi trường thật. Chỉ mở một đầu mối tư vấn theo ngưỡng Pro/Partner, không gửi dữ liệu sổ cho sales.
- P08 bao phủ C130 BookExport → ExportService, C148, C179, báo cáo, danh sách và xuất cục bộ FE. Tệp gắn ngữ cảnh, thời điểm, chủ sở hữu và quyền, kiểm lại lúc tải. Dấu mỗi trang PDF/in và từng sheet Excel. CSV giữ dữ liệu trong ZIP có dấu và tệp mô tả, công bố thay đổi định dạng, kiểm tương thích với bên nhận trước bật. Không cho đường tải trực tiếp bỏ qua kiểm tra. Xuất lại khi trả phí không dấu, tệp cũ không bị sửa.
- Hóa đơn điện tử, khai thuế và nghiệp vụ ngân hàng chỉ dùng mô phỏng khi còn trial. Cổng gọi ra ngoài và job kiểm lại chính sách, từ chối khi thiếu ngữ cảnh. Tách dữ liệu và hàng đợi mô phỏng, không phát lại sau chuyển gói. Thanh toán mua gói là luồng riêng.

## 7. Thu tiền và kích hoạt an toàn

**P09 cần PO xác nhận.** `SettlementService.apply` tại nền cho cộng nhiều khoản tới đủ tiền. Đề xuất hiểu “một giao dịch chính” là một lần đơn đạt đủ tiền và có quyền kích hoạt, giữ từng biên nhận hợp lệ. Ví dụ đơn 100 nhận 60 rồi 40 có hai biên nhận, một lần đủ tiền, một kỳ dịch vụ. Khoản khác đến sau khi đủ tiền phải tra soát riêng. Nếu cần giới hạn đúng một lần chuyển tiền, phải thay cả quy trình phân bổ hiện hành và cách xử lý khoản trả thiếu trước triển khai.

| Biên giao dịch | Điều kiện và kết quả |
|---|---|
| Nhận tiền | Xác thực phía nhà cung cấp, đối chiếu đơn, workspace, gói, kỳ, số tiền và tiền tệ. Tận dụng settlement_register_v1 duy nhất theo source/reference. Lặp mã cùng nội dung trả lại biên nhận. Khác nội dung chuyển tra soát, không ghi đè. Biên nhận phải bền vững trước khi xác nhận đã nhận. Nếu chưa ghi được, không báo thành công |
| Phân bổ | Khóa workspace, đơn, biên nhận theo thứ tự cố định. Kiểm khoản còn thiếu, chống phân bổ hai lần qua settlement_apply_v1. Khi đủ tiền tạo đúng một yêu cầu kích hoạt theo orderId trong cùng giao dịch. Đơn cũ giữ paid và period_start rỗng, bổ sung trạng thái hiển thị paid_pending_activation. Chặn thu hoặc tạo đơn thay thế cả ở API |
| Kích hoạt | Service giao dịch riêng đọc lại đơn, workspace, hợp đồng, hạn mức, quyền, trạng thái hoàn và thời gian DB sau khóa. Chỉ kích hoạt đủ điều kiện trước A qua settlement_activate_v1. Cập nhật kỳ mới, dấu chuyển đổi, quyền và lịch nhắc nguyên tử. Không lùi ngày kỳ dịch vụ. Không kích hoạt lại đơn có kỳ |
| Ngoại lệ | Không đủ hạn mức hoặc tới A thì giữ tiền và chứng cứ, không cấp quyền sai. Lỗi kỹ thuật chỉ thử lại kích hoạt, sau ba lần chuyển vận hành. Đối soát hằng ngày theo giao dịch, đơn và kỳ cho cả lỗi mất callback. Hiển thị mã tra cứu, không nhắc trả lại |
| Hoàn | Phê duyệt hoàn độc lập với người đề nghị. Khóa cùng phạm vi với kích hoạt, duy nhất mã hoàn của khoản cần hoàn. Đã quyết định hoàn thì chặn kích hoạt trên số tiền đó. Gọi bên ngoài sau commit qua hàng đợi bền vững, không giữ khóa DB. Kết quả chưa rõ phải truy vấn trước thử lại. Chỉ chuyển refund_pending sang refunded khi có xác nhận. Hoàn khoản dư không hủy kỳ đã mua hợp lệ |

Bổ sung sổ sự kiện theo đơn và giao dịch, hàng đợi yêu cầu kích hoạt/hoàn có khóa duy nhất và số lần thử. Không gộp việc nhận tiền và kích hoạt vào một transaction bao ngoài. Kiểm các đường callback, vận hành thủ công và job cùng tuân thủ khóa. Cả lưu trữ và kích hoạt đọc lại trạng thái sau khóa để chỉ một bên thắng ở A. Không xóa dữ liệu khi còn tranh chấp. Không ghi nội dung nhạy cảm vào log.

## 8. Chuyển đổi, kiểm chứng và quay lui

1. Ghi SHA đã duyệt, nhánh, phạm vi, nguồn và cấu hình cờ cho mỗi mốc. Chốt P01–10, đặc biệt P04, P05, P06 và cách hiểu P09 nêu trên. Không khởi động triển khai từ DRAFT. Chỉ dùng cơ sở dữ liệu thử cô lập `localhost:5433/trustbook_agent_test` với role `trustbook_agent` đã xác minh và dịch vụ thử tách biệt.
2. Chạy kiểm kê chỉ đọc trên dữ liệu thử đã được phép. Tạo migration bổ sung có thể chạy lại, đăng ký đúng thứ tự tạo bảng → nạp → procedure → quyền → kiểm. Thử cả cài mới và nâng từ nền hai lần. Kiểm quyền dương và âm bằng role ứng dụng, kể cả người bị thu quyền giữa yêu cầu. Giữ bản sao, ánh xạ, số lượng và tiền trước chuyển. Không dùng dữ liệu nhạy cảm trong Git.
3. Kiểm BE bằng `java tools/ArchitectureCheck.java`, Maven unit/integration và kiểm đồng thời. FE Node 22, lint từng tệp sửa, `npm.cmd run test:unit` và `npm.cmd run build:prod` theo AGENTS. Chạy E2E desktop/mobile, quay lại màn hình, nhập bàn phím và đổi MST, năm. Thử FE cũ với BE mới, chặn kích hoạt FE mới khi BE chưa hỗ trợ. Gắn kết quả theo mã AC, SHA, cấu hình, kỳ và phạm vi quyền.
4. Ca bắt buộc gồm CT08 tách/gộp và 1 đồng, GV08 tách TK, GV09 khóa khi lùi ngày, GV10 mất quyền kho đích, DS07 duyệt hai người, DT21–22 lỗi thu tiền và biên A. Thêm hồi quy trả một phần 60 + 40, thông báo thu trùng, hoàn khoản dư, lặp xác nhận. Chưa có bằng chứng chạy các ca này. Hai ZAC cần chủ prototype cung cấp đầy đủ tệp nguồn trước xác nhận.
5. Nếu phát hiện lệch, tắt đường ghi mới, giữ đọc an toàn và đối soát lại. B4 giữ lịch sử mở lại và bản phân bổ. C2 chỉ chuyển nguồn đọc về bản cũ khi đã bảo toàn phát sinh mới. C3 đảo phần chênh bằng bút toán hợp lệ. C4 phục hồi bằng lần đổi được duyệt mới. Trial ngừng mở lượt mới, tiếp tục bảo vệ hạn, quyền, dấu và biên nhận. Không khôi phục quyền ghi cũ cho trial hết hạn. Không xóa log, không chạy xóa dữ liệu sau 30 ngày.
6. Bàn giao từng mốc bằng commit, kiểm chứng, đối soát và sự cố còn mở trong bảng tiến độ. Chỉ trình nghiệm thu sau kiểm tra độc lập, kiểm bảo mật và UAT trên đúng mã. Không tự merge hay triển khai.
