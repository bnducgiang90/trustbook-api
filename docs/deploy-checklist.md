# TrustBook Cloud - checklist triển khai production

Tài liệu cho người triển khai và người vận hành. Thực hiện theo thứ tự. Mỗi mục có ô đánh dấu để ghi lại người làm và ngày làm.

Liên quan: BA spec G21-G25 (`TrustBook_BA_Hoan_thien_Spec_Plan.md`), mẫu cấu hình `deploy/render/render.prod.yaml`.

## 1. Điều kiện trước khi lên prod

Các mục sau chưa xong thì không mở bán thật.

| Mục | Trạng thái hiện tại | Người quyết |
|---|---|---|
| G21 Adapter thật: tra MST, cổng thanh toán, ngân hàng, hóa đơn điện tử, SMTP | Chỉ có hợp đồng API và bộ giả lập trong `tests/e2e`. Cần chọn nhà cung cấp và viết adapter | PO, kỹ thuật |
| G25 Nội dung pháp lý: hợp đồng, quyền riêng tư, hoàn tiền, lưu và xóa dữ liệu | Trang `/dieu-khoan`, `/chinh-sach-du-lieu` đang gắn nhãn bản nháp. Bảng giá UAT dùng `terms_version = uat-v1` | PO, pháp chế |
| Bảng giá thật | Chưa có. Bảng `commerce.offer` trên UAT là giá thử | PO |
| Người vận hành | Cần ít nhất 2 người, trong đó 1 người có quyền duyệt | PO |
| `PORTAL_REV` trong `deploy/render/Dockerfile` | Phải trỏ commit giao diện đã push lên `trustbook-fe`. Dockerfile tải đúng commit này khi build; push giao diện trước, cập nhật mã commit, rồi mới push backend | Kỹ thuật |

## 2. Thứ tự migration

Chạy bằng tài khoản chủ database, mỗi tệp một lần theo đúng thứ tự. Mọi tệp đều chạy lại được (idempotent), trừ `purchase-workflow.sql`: tệp này tạo schema `purchase` và chỉ chạy một lần, chạy lại sẽ báo schema đã có và không thay đổi gì. `deploy/render/apply-migrations.py` tự bỏ qua tệp này khi schema đã có.

1. `portal-v2.sql`
2. `commerce.sql`
3. `purchase-workflow.sql`
4. `purchase-ledger.sql`
5. `uat-workflow.sql`. Tên tệp dễ hiểu nhầm nhưng tệp này **bắt buộc chạy trên prod**: nó thêm các cột đang dùng thật như `replaces`, `handler`, `history`, `order_id`.
6. `commerce-v2.sql`
7. `commerce-v3.sql`: hàng đợi thư, mã xác thực 6 số, tài khoản nhận tiền, báo chuyển khoản, ghi nhận và duyệt tiền, hoàn tiền
8. `product-v1.sql`: danh mục mẫu và hàm nạp danh mục cho đơn vị, ghi nhận hóa đơn dịch vụ thủ công, việc cần làm khi mở sổ, thông báo cho nhân viên vận hành
9. `catalog-template-tt99.sql`: hệ thống tài khoản mẫu theo Thông tư 99 (sinh từ `tools/build-tt99-template.py`, kế toán trưởng duyệt theo `docs/tt99-template-review.md`)
10. `product-v2.sql`: ảnh đại diện và chức danh, kết thúc phiên khi đổi mật khẩu, nhật ký phân quyền, mã xác nhận chuyển quyền quản trị, đếm đăng nhập sai
11. `product-v3.sql`: vai trò nhân viên khu nội bộ (`commerce.staff`, chép từ `commerce.operator`, gán sẵn admin@openx.com và giangtd@openx.com nếu tài khoản đã có), mã vào khu nội bộ 12 giờ, trạng thái yêu cầu mở sổ (chờ thanh toán, đang xử lý, cần bổ sung), giấy tờ kèm yêu cầu, thư E19
12. `product-v4.sql`: khóa sổ theo kỳ (trigger `period_guard` trên `tblchungtu_hdr` và các bảng `tblchungtu_dtl_*`, báo lỗi SQLSTATE `TBLCK`), lịch sử sửa chứng từ (`portal_v2.voucher_history`), chốt số dư đầu kỳ (trigger `opening_guard` trên tài khoản, chi tiết tài khoản, vật tư, tài sản), trạng thái chuông thông báo, dùng thử 14 ngày (`commerce.trial`). Chạy trên bản sao prod trước: tạo trigger cần khóa ngắn trên các bảng chứng từ, chạy lúc ít người dùng
13. `product-v5.sql`: xóa mật khẩu thô còn sót trong `public.k_users.password` và bỏ 4 procedure không dùng (`sp_users_insert`, `sp_user_create_item`, `update_item`, `get_categories_by_id`). Sau khi chạy, báo các tài khoản có mật khẩu thô trước đó (đếm bằng `select count(*) from public.k_users where coalesce(password, '') <> ''` trước khi chạy) đổi mật khẩu. Cột `password` chưa bị bỏ
14. `grants.sql` (mục 3). Bản hiện tại có thêm quyền ghi 9 bảng danh mục `public.tbldm*`; thiếu quyền này thì thêm hoặc sửa danh mục báo lỗi máy chủ

```sh
for f in portal-v2 commerce purchase-workflow purchase-ledger uat-workflow commerce-v2 commerce-v3 product-v1 catalog-template-tt99 product-v2 product-v3 product-v4 product-v5; do
  psql -v ON_ERROR_STOP=1 -f src/main/resources/db/$f.sql || break
done
```

Môi trường đã chạy các tệp này trước đây vẫn phải chạy lại `uat-workflow.sql` và `grants.sql` của bản này: thủ tục ghi sổ nay nhận chứng từ ngoại tệ (số tiền quy đổi VND theo tỷ giá, nguyên tệ và tỷ giá lưu theo dòng, ghi thêm `tblgiaodich_ngoaite`), bảng `tblchungtu_hdr` có thêm cột `ma_nguoi_giao_dich`, role ứng dụng cần quyền thêm dòng vào `tblgiaodich_ngoaite`.

- [ ] Đã chạy trên bản sao prod trước, ghi lại thời gian chạy từng tệp.
- [ ] Đã chạy trên prod.

## 3. Quyền của role ứng dụng

```sh
psql -v ON_ERROR_STOP=1 -v app_role=trustbook_app -f src/main/resources/db/grants.sql
```

- Chạy lại sau mỗi lần migration có bảng mới, vì quyền chỉ áp cho bảng đang tồn tại.
- `commerce.ops_log`, `commerce.invoice_amendment`, `commerce.handover` chỉ được thêm và đọc, không sửa hoặc xóa.
- Role ứng dụng không phải chủ bảng, không có quyền tạo bảng.

- [ ] Đã chạy `grants.sql`.
- [ ] Đăng nhập bằng role ứng dụng, thử `update commerce.ops_log`, `update commerce.payment_file set name=name` và `delete from commerce.payment_entry where false`; cả ba phải báo lỗi quyền.
- `commerce.receipt`, `payment_entry`, `payment_claim`, `refund`, `bank_account` không xóa được bằng role ứng dụng.

## 4. Biến môi trường

Nhập trong Render Dashboard, không lưu vào Git. `start.sh` từ chối khởi động khi `TRUSTBOOK_ENV=prod` mà thiếu khóa, thiếu SMTP hoặc thiếu chứng chỉ database.

| Biến | Ý nghĩa | Bắt buộc ở prod |
|---|---|---|
| `TRUSTBOOK_ENV` | `prod` để bật kiểm tra khởi động | Có |
| `TRUSTBOOK_PUBLIC_URL` | Địa chỉ https công khai, dùng cho link trong email và CORS. Bỏ trống thì dùng địa chỉ Render | Nên có |
| `UAT_DB_HOST`, `UAT_DB_PORT`, `UAT_DB_NAME` | Kết nối database. Tên biến giữ tiền tố `UAT_` vì `start.sh` đọc tên này | Có |
| `UAT_DB_CA_PEM` | Chứng chỉ CA, bật `sslmode=verify-full` | Có |
| `KLKT_V2_DB_USER`, `KLKT_V2_DB_PASSWORD` | Role ứng dụng ở mục 3 | Có |
| `KLKT_V2_JWT_SECRET` | Khóa ký phiên, tối thiểu 48 byte ngẫu nhiên, base64 | Có |
| `TRUSTBOOK_SETTLEMENT_KEY` | Khóa của bộ đối soát ngân hàng gọi `/api/commerce/settlements` | Có, từ 32 ký tự |
| `TRUSTBOOK_ENROLLMENT_KEY` | Khóa của công cụ duyệt mở sổ gọi `/api/commerce/book-reviews/*` | Có, từ 32 ký tự |
| `TRUSTBOOK_INVOICE_KEY` | Khóa của nhà cung cấp hóa đơn gọi `/api/commerce/invoice-feed` | Có, từ 32 ký tự |
| `TRUSTBOOK_ADAPTER_URL`, `TRUSTBOOK_ADAPTER_TOKEN` | Adapter tra MST và cổng thanh toán | Khi có G21 |
| `TRUSTBOOK_GATEWAY_HOST` | Tên máy chủ cổng thanh toán được phép chuyển hướng | Khi có G21 |
| `TRUSTBOOK_MAIL_TRANSPORT` | `smtp` (mặc định, dùng `SPRING_MAIL_*`) hoặc `brevo` (API HTTPS cổng 443, khi máy chủ chặn cổng SMTP như Render bản miễn phí) | Không, mặc định `smtp` |
| `TRUSTBOOK_BREVO_API_KEY` | Khóa API Brevo, chỉ khi `TRUSTBOOK_MAIL_TRANSPORT=brevo` | Có nếu dùng `brevo` |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | SMTP gửi mã xác thực và thông báo | Có nếu dùng `smtp` |
| `SPRING_MAIL_PROPERTIES_MAIL_SMTP_AUTH`, `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE`, `..._REQUIRED` | Đăng nhập SMTP và bắt buộc TLS khi gửi mail | Có nếu dùng `smtp`, `true` |
| `TRUSTBOOK_MAIL_FROM` | Địa chỉ người gửi. Với Gmail phải là chính tài khoản đăng nhập hoặc alias đã xác minh. Với Brevo phải là sender đã xác minh trong Brevo | Có |
| `TRUSTBOOK_SERVICE_MAIL` | Bật hàng đợi gửi thư. Mặc định `true`; `start.sh` từ chối giá trị khác khi prod. Thiếu SMTP thì thư nằm chờ, trang đăng ký báo chưa kết nối email | Có, `true` |
| `TRUSTBOOK_MAIL_FROM_NAME` | Tên người gửi. Mặc định `TrustBook Cloud` | Không |
| `TRUSTBOOK_MAIL_REPLY_TO` | Địa chỉ nhận thư trả lời của khách | Nên có |
| `TRUSTBOOK_OPS_MAIL` | Hộp thư vận hành nhận thư tổng hợp báo chuyển khoản chờ xử lý | Có |
| `TRUSTBOOK_MAIL_DAILY_LIMIT` | Hạn mức thư mỗi ngày của tài khoản SMTP. Cảnh báo ở 80% và 95%. Mặc định 500 (Gmail) | Theo nhà cung cấp SMTP |
| `TRUSTBOOK_MAIL_ALLOW` | Danh sách địa chỉ được nhận thư, cách nhau bởi dấu phẩy, dạng `@tenmien.vn` hoặc email đầy đủ. **Để trống ở prod**, `start.sh` từ chối khởi động nếu có giá trị; chỉ dùng ở UAT để không gửi nhầm cho khách thật | Để trống |
| `TRUSTBOOK_ORDER_HOURS` | Số giờ giữ đơn chờ chuyển khoản trước khi hết hạn. Mặc định 72. Đơn đã nhận một phần tiền không tự hết hạn | Theo PO |
| `TRUSTBOOK_TERMS_VERSION` | Phiên bản điều khoản ghi nhận khi khách tạo tài khoản. Phải trùng phiên bản trên `/dieu-khoan` đã duyệt | Có |
| `TRUSTBOOK_CODE_GLOBAL_LIMIT` | Số mã xác thực tối đa mỗi giờ cho toàn hệ thống, bảo vệ hạn mức thư. Mặc định 200 | Theo PO |
| `TRUSTBOOK_COMPANY_NAME`, `TRUSTBOOK_COMPANY_TAX`, `TRUSTBOOK_COMPANY_ADDRESS` | Thông tin bên bán in trên xác nhận đơn, biên nhận, hợp đồng và chân thư | Có |
| `TRUSTBOOK_COMPANY_HOTLINE`, `TRUSTBOOK_COMPANY_SUPPORT` | Số điện thoại và email hỗ trợ trên trang thanh toán và trong thư | Có |
| `TRUSTBOOK_COMPANY_HOURS`, `TRUSTBOOK_PAYMENT_SLA` | Giờ làm việc và thời gian xác nhận chuyển khoản hiển thị cho khách | Theo PO |
| `TRUSTBOOK_EXPORT_DAYS` | Số ngày được xuất dữ liệu sau khi hết hạn. Mặc định 30 | Theo PO |
| `TRUSTBOOK_SLA_*_MIN` | Mục tiêu thời gian của 5 hàng chờ vận hành, tính bằng phút | Theo PO |

Biến khi build giao diện (Docker build arg):

| Biến | Ý nghĩa |
|---|---|
| `PORTAL_REV` | Commit giao diện được build |
| `VUE_APP_SUPPORT_EMAIL` | Email hỗ trợ hiện ở trang Liên hệ và chân trang. Bỏ trống thì ẩn |

- [ ] Khóa sinh bằng `openssl rand -base64 48`, mỗi khóa khác nhau, gửi cho đối tác qua kênh riêng.
- [ ] Đã lưu bản sao khóa trong kho bí mật của công ty.

## 5. Dữ liệu khởi tạo

- [ ] Bảng giá: thêm dòng `commerce.offer` cho từng gói với `version`, `effective_from`, `terms_version` thật. Trigger `offer_no_overlap` chặn hai phiên bản trùng thời gian.
- [ ] Người vận hành:

```sql
insert into commerce.operator(user_id, name, can_approve)
select u_id, 'Tên người vận hành', false from public.k_users where username = '...';
```

  Cần ít nhất một người `can_approve = true` khác người lập. Thao tác tiền, hoàn tiền, khôi phục dữ liệu và bàn giao sổ đều cần người duyệt.
- [ ] Mở `/van-hanh` bằng từng tài khoản vận hành, kiểm tra thấy các hàng chờ, có hàng chờ Thanh toán.
- [ ] Tài khoản nhận tiền: `commerce-v3.sql` lấy tài khoản đang in trên bảng giá làm tài khoản đang dùng, **chưa có mã BIN ngân hàng nên chưa tạo được mã QR**. Vào `/van-hanh`, tab Tài khoản nhận tiền: một người đề xuất tài khoản thật kèm BIN 6 số, một người khác có quyền duyệt chấp thuận.
- [ ] Mẫu thư: tab Mẫu thư ở `/van-hanh`, gửi thử một mẫu tới hộp thư nội bộ, kiểm tra logo và mã QR hiện đúng.

## 6. Rollback

Các migration chỉ thêm cột và bảng. Bản ứng dụng trước chạy được trên schema mới, nên rollback thông thường là **deploy lại jar trước**, giữ nguyên database.

Lưu ý khi deploy lại jar trước `commerce-v3`: trigger thông báo của v3 chỉ ghi `commerce.mail_outbox`, bản cũ không đọc bảng này, nên **khách không nhận thư thông báo** cho tới khi deploy lại bản mới hoặc gỡ v3. Đơn `confirming` không hiện đúng ở bản cũ.

Chỉ gỡ schema khi thật cần:

```sh
psql -v ON_ERROR_STOP=1 -f src/main/resources/db/rollback/commerce-v3-rollback.sql
psql -v ON_ERROR_STOP=1 -f src/main/resources/db/rollback/commerce-v2-rollback.sql
```

Gỡ theo thứ tự ngược: v3 trước, v2 sau. `commerce-v3-rollback.sql` dừng, không thay đổi gì, khi còn đơn đang xác nhận thanh toán, ghi nhận chuyển khoản chờ duyệt hoặc hồ sơ hoàn tiền đang mở. Chứng từ chuyển khoản, lịch sử thư, đồng ý điều khoản (`identity_v3`) và thông tin bên mua của đơn (`orders_v3`) được chép sang `commerce_archive` trước khi xóa. Thư còn chờ gửi không được bản cũ gửi.

- Script dừng, không thay đổi gì, khi có đơn đổi gói hoặc mua thêm, có nhiều phiên bản giá cho một gói, có đơn vị chỉ đọc sau hạ gói, hoặc còn đề xuất đối soát chờ duyệt.
- Nhật ký vận hành, đề xuất đối soát và báo giá được chép sang schema `commerce_archive` trước khi xóa.
- Đã diễn tập ngày 2026-12-07 trên bản sao schema của `qn_acc`: áp dụng, gỡ, áp dụng lại hai lần, đều thành công.

## 7. Sao lưu và diễn tập khôi phục (G24)

- [ ] Bật sao lưu tự động hằng ngày của dịch vụ database, giữ tối thiểu 30 ngày, có khôi phục theo thời điểm.
- [ ] Trước mỗi lần migration: `pg_dump -Fc` toàn bộ database, lưu ngoài máy chủ database.
- [ ] Diễn tập mỗi quý trên database tách biệt:
  1. Khôi phục bản sao lưu mới nhất vào database trống.
  2. So số bảng và số dòng của các bảng `commerce.*`, `portal_v2.*`, `public.tblchungtu_*` với nguồn.
  3. Chạy ứng dụng trỏ vào bản khôi phục, đăng nhập, mở một sổ và một báo cáo.
  4. Ghi thời gian khôi phục thực tế và người thực hiện.
- Lần diễn tập UAT gần nhất khớp 87 bảng.

## 8. Kiểm tra sau triển khai

- [ ] `https://<địa chỉ>/index.html` trả 200, favicon `/brand/favicon.svg` trả 200.
- [ ] Trang `/#/trang-chu`, `/#/goi-dich-vu`, `/#/lien-he` mở được khi chưa đăng nhập.
- [ ] Đăng ký tài khoản mới nhận được mã 6 số qua email thật trong 1 phút, thư có logo.
- [ ] `/van-hanh`, tab Mẫu thư: số thư đã gửi trong 24 giờ tăng sau khi đăng ký thử, không có thư lỗi, không có thư bỏ qua vì danh sách địa chỉ.
- [ ] Đặt một đơn chuyển khoản: trang thanh toán có mã QR, quét bằng app ngân hàng ra đúng số tài khoản, số tiền và nội dung.
- [ ] Báo đã chuyển khoản kèm ảnh chứng từ; người vận hành thấy ở hàng chờ Thanh toán; một người ghi nhận, người khác duyệt; đơn sang trạng thái sẵn sàng và khách nhận thư.
- [ ] Cùng một người vận hành ghi nhận rồi bấm duyệt: bị từ chối "Người duyệt phải khác người ghi nhận".
- [ ] Thêm và sửa một khách hàng ở Danh mục khách hàng bằng tài khoản kế toán, lưu thành công.
- [ ] Chọn một đơn vị được cấp quyền (hoặc đăng nhập bằng MST của đơn vị đó), thêm một tài khoản ở Danh mục tài khoản, kiểm tra dòng mới mang MST của đơn vị đã chọn.
- [ ] Gọi `/api/commerce/settlements` không có khóa trả 403.
- [ ] `/van-hanh` từ chối tài khoản khách hàng.
- [ ] Log `logs/access-audit.log` có dòng cho mỗi lần từ chối truy cập.
- [ ] Swagger tắt: `/swagger-ui.html` không mở được.

## 9. Quy tắc khi sửa mã

- Đường dẫn API công khai phải có ở **cả hai** nơi: `SecurityConfig` (`permitAll`) và `JwtAuthFilter.PUBLIC_ENDPOINTS`. Thiếu một nơi sẽ trả 401.
- Tệp tĩnh mới của giao diện ngoài `static/` (ví dụ `brand/`) phải có trong `JwtAuthFilter.WEB_ASSETS` và được chép trong `deploy/render/Dockerfile`.
- Bảng mới cần chạy lại `grants.sql` và thêm vào script rollback tương ứng.
