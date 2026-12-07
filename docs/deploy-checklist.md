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
| `PORTAL_REV` trong `deploy/render/Dockerfile` | Đang trỏ commit giao diện cũ. Cập nhật sau khi nhánh giao diện được push và review | Kỹ thuật |

## 2. Thứ tự migration

Chạy bằng tài khoản chủ database, mỗi tệp một lần theo đúng thứ tự. Mọi tệp đều chạy lại được (idempotent).

1. `portal-v2.sql`
2. `commerce.sql`
3. `purchase-workflow.sql`
4. `purchase-ledger.sql`
5. `uat-workflow.sql`. Tên tệp dễ hiểu nhầm nhưng tệp này **bắt buộc chạy trên prod**: nó thêm các cột đang dùng thật như `replaces`, `handler`, `history`, `order_id`.
6. `commerce-v2.sql`
7. `grants.sql` (mục 3)

```sh
for f in portal-v2 commerce purchase-workflow purchase-ledger uat-workflow commerce-v2; do
  psql -v ON_ERROR_STOP=1 -f src/main/resources/db/$f.sql || break
done
```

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
- [ ] Đăng nhập bằng role ứng dụng, thử `update commerce.ops_log` và nhận lỗi quyền.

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
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | SMTP gửi mã xác thực và thông báo | Có |
| `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE`, `..._REQUIRED` | Bắt buộc TLS khi gửi mail | Có, `true` |
| `TRUSTBOOK_MAIL_FROM` | Địa chỉ người gửi | Có |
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
- [ ] Mở `/van-hanh` bằng từng tài khoản vận hành, kiểm tra thấy 5 hàng chờ.

## 6. Rollback

Các migration chỉ thêm cột và bảng. Bản ứng dụng trước chạy được trên schema mới, nên rollback thông thường là **deploy lại jar trước**, giữ nguyên database.

Chỉ gỡ schema khi thật cần:

```sh
psql -v ON_ERROR_STOP=1 -f src/main/resources/db/rollback/commerce-v2-rollback.sql
```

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
- [ ] Đăng ký tài khoản mới nhận được mã qua email thật.
- [ ] Gọi `/api/commerce/settlements` không có khóa trả 403.
- [ ] `/van-hanh` từ chối tài khoản khách hàng.
- [ ] Log `logs/access-audit.log` có dòng cho mỗi lần từ chối truy cập.
- [ ] Swagger tắt: `/swagger-ui.html` không mở được.

## 9. Quy tắc khi sửa mã

- Đường dẫn API công khai phải có ở **cả hai** nơi: `SecurityConfig` (`permitAll`) và `JwtAuthFilter.PUBLIC_ENDPOINTS`. Thiếu một nơi sẽ trả 401.
- Tệp tĩnh mới của giao diện ngoài `static/` (ví dụ `brand/`) phải có trong `JwtAuthFilter.WEB_ASSETS` và được chép trong `deploy/render/Dockerfile`.
- Bảng mới cần chạy lại `grants.sql` và thêm vào script rollback tương ứng.
