# DB test: dữ liệu giả và cách chạy

Chỉ dùng cho DB test cô lập `localhost:5433/trustbook_agent_test`. Không chạy trên `qn_acc`, UAT hay Production. **Cấu hình mặc định của ứng dụng trỏ tới `qn_acc`**, nên luôn đặt `KLKT_V2_DB_URL` trước khi chạy.

## 1. Chuẩn bị

1. DB đã có cấu trúc các bảng `public` (Git chưa có file baseline).
2. Áp các migration theo `ORDER` trong `deploy/render/apply-migrations.py`.
3. Nạp dữ liệu giả, chạy lại được nhiều lần:

```
psql -v ON_ERROR_STOP=1 -h localhost -p 5433 -U trustbook_agent -d trustbook_agent_test -f src/test/resources/db-test/seed-test-data.sql
```

Lệnh `psql` nằm ở `C:\Program Files\PostgreSQL\18\bin\` nếu chưa có trong PATH.

Script tạo đơn vị MST `9800000001`, hai người dùng, danh mục TT99, năm 2026 và hai chứng từ mẫu.

`seed-partner-data.sql` (đơn vị `9800000002`, không bắt buộc) dựng hai danh mục khách hàng và nhà cung cấp CŨ cùng các dòng sổ cho từng bẫy của `FEAT-PARTNER-MERGE-01`. Nạp xong chạy `select portal_v2.partner_migrate_v1('9800000002')` để chuyển sang danh mục đối tác. Các test `Partner*DatabaseTests` tự chép dữ liệu này sang đơn vị tạm và rollback.

## 2. Chạy test

Đặt trong môi trường (không ghi vào file nào trong repo):

| Biến | Giá trị |
|---|---|
| `TB_TEST_JDBC_URL`, `KLKT_V2_DB_URL` | `jdbc:postgresql://localhost:5433/trustbook_agent_test` |
| `TB_TEST_DB_USER`, `KLKT_V2_DB_USER` | `trustbook_agent` |
| `TB_TEST_DB_PASSWORD`, `KLKT_V2_DB_PASSWORD` | mật khẩu của role |
| `KLKT_V2_JWT_SECRET` | chuỗi ngẫu nhiên từ 64 ký tự |

```
mvn test "-Dreview.month=2026-01" "-Dreview.mst=9800000001"
```

Hai tham số `review.*` để `PeriodReviewTests` không bị bỏ qua.

## 3. Đăng nhập bằng người dùng giả

Hai tài khoản `quanly@seed.test` (quản lý, duyệt) và `ketoan@seed.test` (kế toán, lập phiếu) chưa có mật khẩu. Tự chọn một mật khẩu thử, băm BCrypt rồi nạp lại script (PowerShell, chạy tại gốc repo BE):

```powershell
$env:TB_SEED_PASSWORD = Read-Host 'Mật khẩu thử'
$m2 = "$env:USERPROFILE\.m2\repository\org\springframework"
$cp = "$m2\security\spring-security-crypto\6.3.3\spring-security-crypto-6.3.3.jar;$m2\spring-jcl\6.1.13\spring-jcl-6.1.13.jar"
$hash = 'System.out.println(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(System.getenv("TB_SEED_PASSWORD")))', '/exit' |
    jshell -q --class-path $cp - | Where-Object { $_ -like '$2*' }
& "C:\Program Files\PostgreSQL\18\bin\psql.exe" -v ON_ERROR_STOP=1 -v "login_hash=$hash" -h localhost -p 5433 -U trustbook_agent -d trustbook_agent_test -f src/test/resources/db-test/seed-test-data.sql
```

## 4. Khởi động BE

Với các biến `KLKT_V2_*` ở mục 2:

Dùng JDK 17: build bằng JDK mới hơn sẽ lỗi vì Lombok. Tại gốc repo BE (PowerShell):

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
mvn -DskipTests package
& "$env:JAVA_HOME\bin\java.exe" -jar target\klktaccouting-v2-2.0.0-SNAPSHOT.jar
```

API ở `http://localhost:8081/api`. Không đặt `SPRING_MAIL_*` hay khóa Brevo để không gửi thư thật.

## 5. Gọi thử API

Khi BE đã chạy và hai người dùng giả đã có mật khẩu:

```powershell
$env:TB_SEED_PASSWORD = '<mật khẩu đã chọn ở mục 3>'
python src/test/resources/db-test/api-smoke.py   # đặt TB_API nếu BE không ở http://localhost:8081
```

Kịch bản lập, gửi duyệt, duyệt, ghi sổ phiếu chi và bán hàng, điền hóa đơn sau, lưu thiết lập chứng từ, thêm và sửa nhân viên, ngừng dùng tài khoản ngân hàng, đọc danh sách và xuất dữ liệu. Mỗi lần chạy tạo thêm chứng từ mới.

## 6. Thử quyền bằng role ứng dụng

Role ứng dụng phải riêng cho test, không superuser, không sở hữu bảng nào. Người có quyền `CREATEROLE` tạo một lần:

```sql
CREATE ROLE trustbook_agent_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD '<tự đặt>';
GRANT CONNECT ON DATABASE trustbook_agent_test TO trustbook_agent_app;
```

Sau đó:

1. Cấp quyền bằng role owner:
   `psql -v ON_ERROR_STOP=1 -v app_role=trustbook_agent_app -h localhost -p 5433 -U trustbook_agent -d trustbook_agent_test -f src/main/resources/db/grants.sql`
2. Kiểm chiều cấm, **đăng nhập bằng role ứng dụng**:
   `psql -v ON_ERROR_STOP=1 -h localhost -p 5433 -U trustbook_agent_app -d trustbook_agent_test -f src/test/resources/db-test/grants-check.sql`
3. Khởi động BE với `KLKT_V2_DB_USER=trustbook_agent_app` cùng mật khẩu của nó, rồi chạy `api-smoke.py` ở mục 5.
