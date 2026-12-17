# UAT-RUNBOOK · Đưa Đợt 1 và gộp đối tác lên UAT

| Thuộc tính | Giá trị |
|---|---|
| Trạng thái | **Bản nháp để PO chạy.** Chưa chạy trên UAT lần nào. Đã diễn tập trên DB test cô lập ngày 17/12/2026: BE `fe1b13d` với DB đã migrate, quay lui về `fe1b13d` và về `f1a23c7` rồi áp lại, và các khối PowerShell (xem "Quay lui" và "Điều chưa kiểm chứng"). Phần `grants.sql` và role ứng dụng chưa chạy ở đâu cả |
| Ngày, người viết | 17/12/2026, DEV-BE (`TASK-C1-BE`) |
| Nguồn | `PLAN.md` mục 3.5, `SPEC.md` mục 4.6, `docs/deploy-checklist.md` |
| Phạm vi | Một lượt cho cả hai, vì cùng một DB: **Đợt 1** (`FEAT-VOUCHER-ENTRY-01`, BE PR #11 và FE PR #7, chưa áp lên Aiven) và **gộp đối tác** (BE PR #12 và FE PR #8). `apply-migrations.py` áp đủ cả hai, rồi áp `grants.sql` |
| Bản đang chạy trên UAT | Render triển khai từ nhánh `main`. `main` đang ở BE **`fe1b13d`** (14/12/2026, nội dung bằng `8ff2e27`, tức B1 đến B3, **chưa có Đợt 1**) và FE **`805ce39`** (`PORTAL_REV` trong `deploy/render/Dockerfile`). Bước 4.1 bắt PO xác nhận lại điều này trước khi áp |
| Người chạy | PO, trên Windows PowerShell, bằng tài khoản **chủ DB** |

Tài liệu này không chứa host, tài khoản hay mật khẩu. Kết nối lấy từ file env nằm ngoài repo, đúng như `deploy/render/apply-migrations.py`. Đừng mở file env trong cuộc họp hay dán nội dung vào chat.

## Đọc trước khi chạy

**Điều gì xảy ra với BE cũ.** "BE cũ" là bản đang chạy trên UAT: BE `fe1b13d` với FE `805ce39`, chưa có Đợt 1. Nó chạy với DB đã áp migration từ Bước 4 cho tới khi BE mới lên ở Bước 7.

Điều đã thử và chưa thử, nói đúng như đã làm:

| Việc | Đã thử với `f1a23c7` (BE có Đợt 1, chưa có gộp đối tác) | Đã thử với `fe1b13d` (bản UAT thật) |
|---|---|---|
| Đăng nhập, danh sách, nhập nháp, gửi duyệt, duyệt, ghi sổ, báo cáo | `api-smoke.py` 26/26 trên DB đã migrate, role chủ DB | **Chạy**: 13 bước (đăng nhập, danh sách, phiếu chi từ nháp đến ghi sổ, phiếu bán hàng ghi sổ, mua hàng, báo cáo công nợ), DB đã migrate, role chủ DB |
| Chọn khách hàng, nhà cung cấp trên chứng từ | Chạy, sổ lưu mã đối tác chung | **Chạy** với mã cũ và mã `DT` mới (ghi sổ được) |
| Xem danh sách khách hàng, nhà cung cấp ở màn danh mục cũ | Chạy, đọc từ danh mục chung (thủ tục trong DB đã đổi) | **Chạy**, tìm theo tên thấy cả thẻ mới |
| Thêm khách hàng ở màn cũ trước khi `grants.sql` chạy | Lưu vào bảng cũ, không hiện trên danh sách. Chạy lại migration ở Bước 8 chép đúng 1 thẻ, lần hai không thêm | **Cùng kết quả**: lưu được, danh sách mới chưa thấy, Bước 8 chép đúng 1 thẻ |
| Thêm, sửa, ngừng dùng ở màn cũ, sau khi `grants.sql` chạy | Suy ra từ SQL: DB từ chối ghi hai bảng cũ nên màn báo lỗi, không mất dữ liệu | **Chưa thử với role ứng dụng** (không có role này trên DB test); chỉ suy ra từ SQL |
| Màn danh mục chung (`/cate/*`) ghi hai bảng đối tác | Bị từ chối (`metadata_write_v1`) | **Chưa thử** |

Tất cả lần thử dùng role chủ DB, trên DB test. Bước 4.3 là lần thử trên UAT thật, bằng role ứng dụng và dữ liệu thật.

`fe1b13d` là bản trước Đợt 1: DB sau migration đã đổi cách ghi số chứng từ, ghi sổ và nhiều thủ tục mà bản đó gọi. Trên DB test nó vẫn chạy, nhưng role chủ DB có mọi quyền, nên **Bước 4.3 vẫn là bước bắt buộc** trên UAT (role ứng dụng, dữ liệu thật); sai khác nào cũng dẫn tới quay lui toàn bộ.

Chạy **Bước 4 đến Bước 7 liền một lượt, trong giờ ít người dùng**, và báo kế toán tạm không thêm, sửa khách hàng hay nhà cung cấp trong khoảng đó. Trong các phút `apply-migrations.py` đang chạy, từng file đổi từng nhóm hàm nên thao tác nào trùng đúng lúc có thể lỗi lẻ, làm lại là được.

Điều **chưa kiểm chứng** về cách làm:

- Mọi lần thử dùng role chủ DB, nên việc DB từ chối ghi bảng cũ với role ứng dụng chỉ là suy ra từ SQL. `grants.sql` chưa chạy ở đâu (cấp quyền cho một role có sẵn là việc không làm trên DB test). Bước 5 mới kiểm thật trên UAT.
- Các khối PowerShell đã chạy trên DB test với file env tạm ngoài repo, trừ chỗ `grants.sql` (dùng bản thay thế bỏ qua `grants.sql`), Bước 4.1 mục Render, Bước 4.3, Bước 7 và Bước 9 (làm bằng tay). Chưa chạy trên máy của PO.
- Trên DB test bảng đối tác chung vẫn tồn tại khi diễn tập (rollback giữ bảng mới), nên Bước 1.2 ở đó cho `rows_already_in_target` lớn hơn 0. Trên UAT bảng chưa có và kết quả phải là 0; script đã được sửa để chạy được khi chưa có bảng, và có test.
- Dữ liệu thử có ít đơn vị và vài trăm dòng sổ. Thời gian chạy trên UAT có thể khác.

**Công cụ nào chạy ở đâu**

| Việc | File | DBeaver | psql |
|---|---|---|---|
| Kiểm kê số chứng từ (Đợt 1) | `tools/voucher_number_audit.sql` | Không, có lệnh `\echo` | Có |
| Điền STT ghi sổ còn thiếu (chỉ khi cần) | `tools/voucher_stt_backfill.sql` | Không | Có |
| Kiểm kê đối tác | `tools/partner_audit.sql` | **Có** (SQL thuần, chạy cả script bằng Alt+X) | Có |
| Đối soát công nợ trước và sau | `tools/partner_balance_compare.sql` | Không, có `\echo`, `\pset`, `\gset` | Có |
| Kiểm quyền role ứng dụng | `tools/app_role_check.sql` | **Có** (sửa một dòng tên role rồi Alt+X) | Có |
| Áp migration và `grants.sql` | `deploy/render/apply-migrations.py` | Không | Gọi psql bên trong |
| Sao lưu | `pg_dump` | Không | Không, là lệnh riêng |

Nếu muốn dùng DBeaver cho hai file dùng chung: kết nối bằng đúng tài khoản chủ DB, không phải role ứng dụng.

**Quy tắc DỪNG.** Bước nào không ra kết quả mong đợi thì dừng, giữ nguyên màn hình và file kết quả, báo DEV. Không sửa tay dữ liệu, không `GRANT` tay, không chạy lại bước cho tới khi có hướng dẫn. Riêng `apply-migrations.py` chạy lại được nhiều lần (mọi file idempotent, `purchase-workflow` tự bỏ qua khi đã có).

## Bước 0 · Chuẩn bị

Mở Windows PowerShell. Đặt ba biến cho đúng máy, rồi chạy cả khối.

```powershell
# 1. Thư mục BE đã checkout đúng commit sẽ lên UAT (đầu nhánh PR #12). Đổi cho đúng máy.
$repo    = 'D:\duong\dan\klktaccouting-v2'
# 2. File env nằm ngoài repo, đúng file apply-migrations.py dùng. Đường dẫn dưới đây là mặc định đã dùng; đổi nếu khác.
$envFile = "$env:LOCALAPPDATA\TrustBook\aiven-uat.env"
# 3. Thư mục lưu kết quả lần này. Nằm ngoài repo, không commit.
$out     = "$env:LOCALAPPDATA\TrustBook\uat-run-20261217"

Set-Location -LiteralPath $repo
New-Item -ItemType Directory -Force -Path $out | Out-Null
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# Nạp kết nối vào biến môi trường của cửa sổ này. Không in gì ra màn hình.
Get-Content -LiteralPath $envFile -Encoding UTF8 | ForEach-Object {
    $line = $_.Trim()
    if ($line -and -not $line.StartsWith('#') -and $line.Contains('=')) {
        $k, $v = $line.Split('=', 2)
        Set-Item -Path ('Env:' + $k.Trim()) -Value $v.Trim().Trim('"').Trim("'")
    }
}
if (-not $env:PGSSLMODE) { $env:PGSSLMODE = 'require' }
$env:PGCLIENTENCODING = 'UTF8'

# psql và pg_dump: lấy bản PostgreSQL mới nhất đã cài (chỉ thư mục tên là số phiên bản, bỏ qua psqlODBC, pgAdmin 4...).
$pgbin = (Get-ChildItem 'C:\Program Files\PostgreSQL' -Directory | Where-Object { $_.Name -match '^\d+(\.\d+)?$' } |
          Sort-Object { [int]($_.Name -replace '\..*', '') } -Descending | Select-Object -First 1).FullName + '\bin'
if (-not (Test-Path "$pgbin\psql.exe")) { throw "Không thấy psql.exe trong $pgbin. Cài PostgreSQL client rồi chạy lại." }
$env:Path = "$pgbin;$env:Path"
psql --version
pg_dump --version

git rev-parse HEAD
git status -sb
```

**Kết quả mong đợi:** `git rev-parse HEAD` đúng SHA ghi trên PR #12; `git status -sb` không có dòng thay đổi. Ghi SHA vào bảng ở cuối.

Kiểm đang nối đúng máy, đúng tài khoản. Lệnh này chỉ đọc, không in host hay mật khẩu:

```powershell
psql -X -v ON_ERROR_STOP=1 -c "select current_database() as database, current_user as account, version() as server"
"role ứng dụng sẽ được kiểm: $env:APP_ROLE"
python deploy\render\apply-migrations.py $envFile --check
```

**Kết quả mong đợi:** `database` là DB UAT của TrustBook; `account` là **chủ DB**, khác với `APP_ROLE`; `--check` liệt kê các schema `portal_v2`, `purchase`, `commerce` và không đổi gì.

**DỪNG khi:** database không phải UAT, tài khoản trùng role ứng dụng, hoặc lệnh báo lỗi kết nối. Nếu `pg_dump --version` thấp hơn phiên bản máy chủ ở dòng `server`, cài bản psql mới hơn trước khi sang Bước 2.

## Bước 1 · Kiểm kê, chỉ đọc

**1.1 Số chứng từ (Đợt 1).** psql:

```powershell
psql -X -v ON_ERROR_STOP=1 -f tools\voucher_number_audit.sql | Out-File -LiteralPath "$out\1-voucher-number-audit.txt" -Encoding utf8
if ($LASTEXITCODE -ne 0) { 'DỪNG: lệnh lỗi' } else { Get-Content "$out\1-voucher-number-audit.txt" -Encoding UTF8 }
```

**Kết quả mong đợi:** tám mục `== 1.` đến `== 8.` và dưới mỗi mục không có dòng dữ liệu (chỉ tiêu đề cột).

**DỪNG khi:** mục 2, 3, 4, 5, 6 hoặc 7 có dòng. Đó là chứng từ cần kế toán xử lý tay trước khi áp Đợt 1; mục 7 (mã nhân viên trùng) làm migration tự dừng. Mục 1 (chứng từ đã ghi sổ chưa có STT) có dòng thì không phải dừng: ghi lại số dòng, việc điền STT làm **sau** Bước 4.2 (`tools\voucher_stt_backfill.sql` cần hàm cấp số của Đợt 1; xem Bước 4.4). Mục 8 chỉ là thông tin.

**1.2 Đối tác.** DBeaver (Alt+X) hoặc psql:

```powershell
psql -X -v ON_ERROR_STOP=1 -P format=unaligned -P fieldsep=' | ' -f tools\partner_audit.sql | Out-File -LiteralPath "$out\1-partner-audit.txt" -Encoding utf8
Get-Content "$out\1-partner-audit.txt" -Encoding UTF8
```

Ba kết quả hiện lần lượt: (1) mỗi đơn vị một dòng, (2) các mã TK 331 có thể bị cộng nhầm công ty, (3) các cặp sẽ được tự ghép. PO xem hai con số: **số cặp tự ghép** (`auto_pairs`) và **số mã trùng** (`shared_codes`, `review_groups`, `unresolved_lines`).

**Kết quả mong đợi:** `rows_already_in_target` bằng 0 ở mọi đơn vị.

**DỪNG khi:** `rows_already_in_target` lớn hơn 0. Bảng đích đã có dòng không do phần mềm này ghi, và migration sẽ tự dừng với thông báo "đã có dữ liệu không do phần mềm ghi". Báo DEV, đừng xóa dòng nào.

## Bước 2 · Sao lưu

```powershell
$dump = "$out\uat-truoc-khi-ap.dump"
pg_dump --format=custom --file=$dump
if ($LASTEXITCODE -ne 0) { 'DỪNG: pg_dump lỗi' }
(Get-Item $dump).Length
pg_restore --list $dump | Select-Object -First 5
```

**Kết quả mong đợi:** file có dung lượng lớn hơn 0 và `pg_restore --list` đọc được. Giữ file này cho tới khi nghiệm thu xong.

**DỪNG khi:** `pg_dump` báo lệch phiên bản, lỗi kết nối hoặc file rỗng. Không áp migration khi chưa có bản sao lưu đọc được.

## Bước 3 · Đối soát công nợ trước

psql, ghi đúng vào file này để so ở Bước 6:

```powershell
psql -X -v ON_ERROR_STOP=1 -f tools\partner_balance_compare.sql | Out-File -LiteralPath "$out\3-balance-truoc.txt" -Encoding utf8
if ($LASTEXITCODE -ne 0) { 'DỪNG: lệnh lỗi' } else { (Get-Content "$out\3-balance-truoc.txt" -Encoding UTF8).Count }
```

**Kết quả mong đợi:** file có hai mục `== 1.` và `== 2.` (TK 131, 331 theo đơn vị, tháng và theo mã lưu trong sổ). Chưa có mục 3 đến 5 vì chưa migrate.

## Bước 4 · Áp migration và quyền, rồi thử BE cũ

**4.1 Xác nhận bản đang chạy trên Render (bắt buộc, làm TRƯỚC khi áp).** Ứng dụng không có địa chỉ nào báo phiên bản, nên xem trên Render:

1. Vào Render, mở dịch vụ TrustBook UAT, mục **Events**. Dòng **Deploy live** gần nhất ghi commit đang chạy. Commit phải là **`fe1b13d`** (hoặc khớp đầu nhánh `main` dưới đây).
2. Đối chiếu với `main` trên GitHub:

```powershell
git fetch origin main
git rev-parse --short origin/main
git show origin/main:deploy/render/Dockerfile | Select-String 'ARG PORTAL_REV'
```

3. Kết quả mong đợi: `fe1b13d`, và `ARG PORTAL_REV=805ce39...`. Ghi cả hai vào bảng cuối tài liệu.

**DỪNG khi:** commit đang chạy khác `fe1b13d`, hoặc `PORTAL_REV` khác `805ce39`. Báo DEV: toàn bộ phần "BE cũ" và "Quay lui" ở đây viết cho `fe1b13d`, và đã có Đợt 1 hay chưa quyết định cách làm.

**4.2 Áp.** Từ lúc này BE cũ chạy với DB đã đổi. Chạy liền các Bước 4 đến 7.

```powershell
python deploy\render\apply-migrations.py $envFile | Tee-Object -FilePath "$out\4-apply.txt"
```

Lệnh áp mọi file theo thứ tự `ORDER` (Đợt 1 rồi `portal-partner-v1`), rồi `grants.sql` cho `APP_ROLE`, in dòng `applied ...sql` cho từng file. Ước lượng vài phút; ghi lại thời gian thực tế.

**Kết quả mong đợi:** có dòng `applied portal-partner-v1.sql` (và `applied` cho từng file khác), rồi dòng `applied grants.sql for <role ứng dụng>`, rồi bảng tóm tắt schema ở cuối.

**DỪNG khi:** có dòng bắt đầu bằng `Failed:`. Lệnh dừng ở file lỗi, các file trước đã áp. Ghi tên file và nội dung lỗi gửi DEV. Lỗi hay gặp: `tblkhachhang_nhacungcap đã có dữ liệu không do phần mềm ghi` (xem Bước 1.2) hoặc `tbldmcanbo_141 có mã nhân viên trùng trong một đơn vị` (xem Bước 1.1, mục 7). Không chạy lại cho tới khi có hướng dẫn.

**4.3 Thử BE cũ với DB mới (bắt buộc, ngay sau 4.2).** Trên trang UAT đang chạy (BE `fe1b13d`, FE `805ce39`), bằng tài khoản kế toán, ghi mỗi việc là chạy hay lỗi:

1. Đăng nhập, chọn đơn vị, mở danh sách chứng từ.
2. Nhập một phiếu nháp, gửi duyệt, duyệt, ghi sổ một phiếu chi nhỏ.
3. Nhập và ghi sổ một phiếu mua hàng.
4. Mở báo cáo công nợ TK 131 và 331.
5. Mở danh mục khách hàng, nhà cung cấp (xem; không thêm, sửa, vì `grants.sql` đã thu quyền ghi).

**Kết quả mong đợi:** cả năm việc chạy, không có thông báo lỗi.

**DỪNG và quay lui toàn bộ khi:** bất kỳ việc nào lỗi. Đi thẳng tới "Quay lui", phần A. Đừng sửa tay.

**4.4 Điền STT ghi sổ còn thiếu (chỉ khi mục 1 của Bước 1.1 có dòng).** Xem trước kế hoạch, đọc kết quả, và chỉ khi PO đồng ý mới chạy `-v apply=1`:

```powershell
psql -X -v ON_ERROR_STOP=1 -f tools\voucher_stt_backfill.sql
# chỉ sau khi PO đồng ý kế hoạch ở trên:
# psql -X -v ON_ERROR_STOP=1 -v apply=1 -f tools\voucher_stt_backfill.sql
```

## Bước 5 · Kiểm quyền role ứng dụng

DBeaver hoặc psql, bằng tài khoản chủ DB. Bản trong repo giữ tên mẫu, nên tạo bản chạy thử có tên role thật, không sửa file trong repo:

```powershell
$mau   = Get-Content -LiteralPath tools\app_role_check.sql -Raw -Encoding UTF8
$dong  = "'trustbook_uat_app'::text AS app_role"
if (-not $mau.Contains($dong)) { throw 'không thấy dòng khai role trong app_role_check.sql' }
$chay  = "$out\5-app_role_check_chay.sql"
[System.IO.File]::WriteAllText($chay, $mau.Replace($dong, "'$($env:APP_ROLE)'::text AS app_role"), (New-Object System.Text.UTF8Encoding($false)))
psql -X -v ON_ERROR_STOP=1 -P format=unaligned -P fieldsep=' | ' -f $chay | Out-File -LiteralPath "$out\5-app-role-check.txt" -Encoding utf8
Get-Content "$out\5-app-role-check.txt" -Encoding UTF8 | Select-Object -First 25
'...'
Get-Content "$out\5-app-role-check.txt" -Encoding UTF8 | Select-Object -Last 4
```

Trong DBeaver: mở `tools\app_role_check.sql`, sửa duy nhất dòng có `app_role`, chạy cả script. Kết quả hiện ở một bảng: dòng LỖI trên cùng, dòng cuối là TỔNG KẾT.

Kiểm các điểm sau, theo `grants.sql`: role tồn tại, không phải superuser và không sở hữu bảng; `USAGE` bốn schema; `EXECUTE` mọi hàm và thủ tục (kể cả hàm con gọi lồng); đọc, ghi các bảng sổ và danh mục; **không** ghi được `tbldmkhachhang` và `tbldmnhacungcap`, không xóa sổ, không sửa `partner_alias` và `partner_merge` ngoài việc thêm; không `CREATE` trong schema. Hai dòng `LƯU Ý` về đường nhập chứng từ cũ và thao tác xóa ở danh mục chung là điều đã biết, không phải lỗi.

**Kết quả mong đợi:** dòng TỔNG KẾT cuối cùng là `0 LỖI` và kết quả `ĐẠT`.

**DỪNG khi:** còn bất kỳ dòng `LỖI`. Gửi file `5-app-role-check.txt` cho DEV. Đừng `GRANT` tay. Hai kiểu lỗi thường gặp: "role không tồn tại" hoặc "là chủ DB" (chọn nhầm tài khoản, xem Bước 0), và dòng `CREATE` ở schema `public` (máy chủ PostgreSQL 14 trở xuống cho mọi role tạo bảng trong `public`; DEV sẽ đưa lệnh thu quyền).

**Đây là bước duy nhất kiểm được AC-16 phần role ứng dụng.** Chỉ ghi AC-16 là đạt khi bước này có kết quả như trên.

## Bước 6 · Đối soát công nợ sau

```powershell
psql -X -v ON_ERROR_STOP=1 -f tools\partner_balance_compare.sql | Out-File -LiteralPath "$out\6-balance-sau.txt" -Encoding utf8
$truoc = Get-Content "$out\3-balance-truoc.txt" -Encoding UTF8
$sau   = Get-Content "$out\6-balance-sau.txt"   -Encoding UTF8
$m3    = [array]::FindIndex([string[]]$sau, [Predicate[string]]{ param($l) $l.StartsWith('== 3.') })
if ($m3 -lt 1) { throw 'DỪNG: không thấy mục 3, migration đối tác chưa áp' }
"mục 3 bắt đầu ở dòng $m3"
$boqua = { $_.Trim() -and $_ -ne 'ROLLBACK' }
$khac  = Compare-Object @($truoc | Where-Object $boqua) @($sau[0..($m3 - 1)] | Where-Object $boqua)
if ($khac) { 'mục 1 hoặc 2 có dòng khác lúc trước, xem bên dưới'; $khac | Select-Object -First 20 } else { 'mục 1 và 2 giống hệt trước khi áp' }
$m4 = [array]::FindIndex([string[]]$sau, [Predicate[string]]{ param($l) $l.StartsWith('== 4.') })
$m5 = [array]::FindIndex([string[]]$sau, [Predicate[string]]{ param($l) $l.StartsWith('== 5.') })
"mục 4 (phải rỗng):"
$sau[$m4..($m5 - 1)]
```

**Kết quả mong đợi:**

1. Dòng `mục 1 và 2 giống hệt trước khi áp`: migration không đổi dòng sổ nào. Nếu có dòng khác (`<=` là bản trước, `=>` là bản sau), mỗi dòng phải do một chứng từ ghi sổ **sau Bước 3**: phiếu thử ở Bước 4.3 hoặc phiếu của kế toán trong khoảng đó. Đối chiếu từng dòng với các phiếu đó. Dòng khác mà không giải thích được bằng phiếu nào thì DỪNG.
2. Mục 4 chỉ có dòng tiêu đề, không có dòng dữ liệu: tổng báo cáo công nợ bằng tổng sổ theo từng tài khoản.
3. Mục 3 liệt kê TK 131, 331 theo đối tác chung. Mục 5 liệt kê các mã mà số phát sinh chuyển sang dòng khác của báo cáo, đối chiếu với `partner_audit` ở Bước 1.2 (mã dùng chung, TK 331). Chênh theo từng đối tác là bình thường; chênh theo tài khoản thì không.

**DỪNG và quay lui khi:** mục 1 hoặc 2 có dòng khác mà không giải thích được bằng chứng từ ghi sau Bước 3, hoặc mục 4 có dòng. Theo `PLAN.md` 3.5: chênh lệch theo tài khoản khác 0 thì quay lui toàn bộ (phần A của "Quay lui").

## Bước 7 · Đưa BE và FE mới lên

Chỉ khi Bước 4.3, Bước 5 và Bước 6 đạt.

Ảnh Docker mà Render dựng gồm cả BE lẫn FE: FE được lấy theo `PORTAL_REV` trong `deploy/render/Dockerfile` (FE nằm ở kho `trustbook-fe`, BE đóng gói cùng). Vì vậy BE mới và FE mới lên **cùng một lúc**, khi `main` đổi. Thứ tự đúng:

1. Merge **FE PR #8** (FE gộp đối tác). Lấy mã commit FE mới nhất sau khi merge; commit này đã gồm Đợt 1 (FE PR #7, `01c8956`) và gộp đối tác.
2. Đặt `ARG PORTAL_REV` trong `deploy/render/Dockerfile` bằng commit FE đó, thành một commit riêng trên nhánh PR #12. **PR #12 hiện chưa đổi `PORTAL_REV`** (vẫn `805ce39`); việc này làm đúng lúc triển khai, theo thứ tự này, và DEV làm, PO duyệt.
3. Merge **BE PR #12** (đã gồm commit ghim `PORTAL_REV`) vào `feature/trustbook-commerce`. Không `force push`.
4. Đưa `feature/trustbook-commerce` lên `main` như lần trước (pull request sang `main`). Render dựng lại từ `main`.
5. Chờ Render build xong và dịch vụ khởi động. Ghi commit mới ở mục **Events**.

**Kết quả mong đợi:** trang UAT mở được, đăng nhập được, và mục Events của Render ghi commit mới (khác `fe1b13d`).

**DỪNG khi:** Render báo build lỗi (hay gặp khi `PORTAL_REV` sai hoặc chưa đẩy), hoặc dịch vụ không lên. BE cũ vẫn chạy; xem "Quay lui", phần B.

## Bước 8 · Chạy lại migration sau khi BE mới lên

Chép các khách hàng, nhà cung cấp mà BE cũ thêm hoặc sửa trong khoảng giữa Bước 4 và Bước 7 vào danh mục chung. Chỉ thẻ mới thêm được chép; thẻ đã có, kể cả đã chỉnh sửa bằng BE cũ, giữ nguyên.

```powershell
psql -X -v ON_ERROR_STOP=1 -f src\main\resources\db\portal-partner-v1.sql | Out-File -LiteralPath "$out\8-migrate-lai.txt" -Encoding utf8
if ($LASTEXITCODE -ne 0) { 'DỪNG: lệnh lỗi' } else { Select-String -Path "$out\8-migrate-lai.txt" -Pattern '"cards"' | ForEach-Object { $_.Line } }
```

**Kết quả mong đợi:** một dòng dạng `{"cards": N, "merged_pairs": M}` (các dòng `NOTICE ... already exists, skipping` ở đầu file là bình thường). `N` là số thẻ chép thêm trong khoảng giữa (có thể 0); `M` là số cặp tự ghép thêm (thường 0). Chạy lại lần nữa phải ra `N = 0`.

Sau đó chạy lại Bước 5 và Bước 6 một lần nữa, kết quả vẫn phải như trên.

**DỪNG khi:** lệnh lỗi hoặc Bước 6 sau đó có chênh lệch.

## Bước 9 · Kiểm sau cùng

Trên trang UAT, bằng tài khoản quản lý và tài khoản kế toán:

1. Đăng nhập, chọn đơn vị. Mở danh mục khách hàng, nhà cung cấp: thấy đủ đối tác, không trùng dòng.
2. Thêm một khách hàng, sửa tên, ngừng dùng. Cả ba lưu được và hiện ngay.
3. Nhập một phiếu có chọn khách hàng, gửi duyệt, duyệt, ghi sổ. Chứng từ ghi đúng đối tác.
4. Thử nhập phiếu với mã số thuế của hai đối tác khác nhau cùng dùng một MST: bị từ chối khi gửi duyệt, câu báo yêu cầu chọn lại đối tác.
5. Mở báo cáo công nợ TK 131 và 331: tổng theo tài khoản bằng mục 4 ở Bước 6.
6. **Ghép đối tác (FE PR #8).** Mở màn gộp đối tác. Chọn một cặp khách hàng và nhà cung cấp cùng MST đã được gợi ý (tên màn và nút theo giao diện của FE PR #8). Bấm **xem trước** và đọc số dư, các chứng từ bị ảnh hưởng. Ghép cặp đó. Danh sách chỉ còn một thẻ, thẻ này mang cả hai vai. Mở báo cáo công nợ: tổng theo tài khoản không đổi so với trước khi ghép.
7. **Hoàn tác.** Ở lịch sử ghép, hoàn tác đúng lần ghép vừa làm. Hai thẻ trở lại như cũ, tổng công nợ theo tài khoản vẫn không đổi. Dùng cặp dữ liệu thử; không dùng đối tác đang có chứng từ thật khi kế toán chưa đồng ý.

Cả bảy việc phải chạy không báo lỗi. Gặp lỗi: dừng, chụp màn hình, báo DEV; phần quay lui xử lý khi cần.

## Quay lui

Quay lui về **đúng bản UAT đang chạy: BE `fe1b13d`**. Gỡ **cả gộp đối tác và Đợt 1**. Theo SPEC 4.6: đưa hàm về bản nền, chép các đối tác tạo hoặc sửa sau khi chuyển về hai bảng cũ theo vai trò, trả quyền ghi hai bảng cũ, và gỡ các hàm, thủ tục, quyền mà bản nền không có. Bảng và cột mới giữ lại. Không động tới dòng sổ nào.

**Trạng thái diễn tập (DB test cô lập, 17/12/2026, chạy các file thật, không chạy `grants.sql`):**

- **Về `fe1b13d`** (gỡ cả gộp đối tác và Đợt 1): ba file rollback chạy sạch, rồi áp bản của `fe1b13d`. Sau đó số hàm và thủ tục giảm đúng 64, đúng bằng danh sách hàm chỉ có ở bản mới, không thừa không thiếu; trigger `partner_target` mất; sổ cái giữ nguyên (cùng số dòng, tổng và mã băm); `partner_balance_compare` mục 1 và 2 giống hệt trước; BE `fe1b13d` chạy được (13 bước, gồm phiếu ghi sổ bằng mã `DT` mới và đối tác đã ghép, tìm đúng tên ở danh mục cũ, báo cáo công nợ cho từng mã); áp lại bản mới thì hàm và trigger về đúng như trước.
- **Về `f1a23c7`** (chỉ gỡ gộp đối tác): rollback gỡ đúng 35 hàm, BE `f1a23c7` chạy được (`api-smoke.py` 26/26), áp lại bản mới đúng như trước.
- **Lỗi tìm ra trong diễn tập, đã sửa:** chạy lại migration sau rollback tạo thêm thẻ trùng cho mọi đối tác tạo sau migration, rồi tự ghép một số cặp (167 thẻ thành 211). Rollback nay ghi một dòng `partner_alias` cho mỗi thẻ chép về bảng cũ; chạy lại migration cho `cards = 0`. Có test (`PartnerMigrationDatabaseTests`).
- **Chưa kiểm chứng:** `REVOKE` quyền chạy với một role không có quyền nào (không đổi gì); trả quyền ghi hai bảng cũ (nhờ `grants.sql` của `fe1b13d`) chưa chạy; trên UAT thật có thể còn phụ thuộc mà DB test không có (view, trigger riêng). Gặp lỗi ở bất kỳ bước nào, dừng và đưa kết quả cho DEV; sao lưu ở Bước 2 là đường lui cuối.

**A. Sau Bước 4 hoặc Bước 6, BE mới chưa lên** (BE cũ vẫn đang chạy, không cần deploy lại).

Đứng ở thư mục BE mới (đầu nhánh PR #12). Cả khối nằm trong `& { ... }` và dừng ngay ở lệnh đầu tiên báo lỗi; **dán nguyên khối**, đừng dán từng dòng:

```powershell
& {
    $ErrorActionPreference = 'Stop'
    $rb = "$repo\src\main\resources\db\rollback"
    # 1. Gỡ gộp đối tác (chép đối tác mới về hai bảng cũ, bỏ hàm, thủ tục, trigger và quyền của đợt này),
    # 2. rồi gỡ Đợt 1 theo thứ tự ngược với lúc áp: cấp số trước, nhập chứng từ sau.
    foreach ($f in 'portal-partner-v1-rollback.sql', 'portal-voucher-numbering-v1-rollback.sql', 'portal-voucher-entry-v1-rollback.sql') {
        psql -X -v ON_ERROR_STOP=1 -v app_role=$env:APP_ROLE -f "$rb\$f"
        if ($LASTEXITCODE -ne 0) { throw "DỪNG: $f báo lỗi. Không chạy bước sau." }
    }
    # 3. Từ một bản checkout của commit fe1b13d: áp lại mọi hàm về bản nền và trả quyền ghi hai bảng cũ.
    git worktree add --detach "$out\be-fe1b13d" fe1b13d
    if ($LASTEXITCODE -ne 0) { throw 'DỪNG: không tạo được bản checkout fe1b13d' }
    Push-Location "$out\be-fe1b13d"
    try {
        python deploy\render\apply-migrations.py $envFile
        if ($LASTEXITCODE -ne 0) { throw 'DỪNG: apply-migrations.py của fe1b13d báo lỗi' }
    } finally { Pop-Location }
    git worktree remove --force "$out\be-fe1b13d"
}
```

Không chạy `portal-voucher-data-v1-rollback.sql`: file đó đưa hàm về bản cũ hơn `fe1b13d`. Bước 3 đã áp lại bản của `fe1b13d` cho các hàm đó.

Sau đó: chạy lại Bước 6 (so với `3-balance-truoc.txt`, mục 1 và 2 phải giống hệt) và Bước 4.3 (BE cũ chạy với DB về bản nền). Chỉ khi hai việc đó đạt mới coi là xong.

Quay lui về `f1a23c7` (chỉ gỡ gộp đối tác, giữ Đợt 1) không dùng cho UAT, vì UAT chưa có Đợt 1. Cách làm ở đầu `portal-partner-v1-rollback.sql`.

**B. Sau Bước 7, BE và FE mới đã lên và có vấn đề.**

1. Trên Render, đưa dịch vụ về lần triển khai **`fe1b13d`** (mục **Events**, chọn lần deploy cũ, **Rollback** hoặc **Redeploy**). Không `force push`, không sửa `main`. Cách này quay cả BE lẫn FE về bản trước.
2. Chạy lại phần A để DB về bản nền, theo đúng thứ tự trên.

**C. Khi mất dữ liệu hoặc A, B không đủ.** Khôi phục từ bản sao lưu ở Bước 2 **vào một database mới**, không ghi đè UAT, rồi nhờ DEV xem. Lệnh khôi phục chỉ dùng khi DEV hướng dẫn.

Giới hạn của quay lui: các thẻ đã ghép rồi bị chép lại không mang lại dư đầu vào riêng của từng thẻ cũ (số dư đã cộng khi ghép). Số chứng từ và STT đã cấp được giữ lại. Mọi thứ khác ghi trong `PLAN.md` mục 4.5.

## Bảng ghi lại lần chạy

| Mục | Kết quả | Ngày, giờ, người |
|---|---|---|
| SHA đã checkout | | |
| 0 Kết nối đúng UAT, tài khoản chủ DB | | |
| 1.1 Kiểm kê số chứng từ rỗng | | |
| 1.2 `partner_audit`: `auto_pairs`, `shared_codes`, `rows_already_in_target` | | |
| 2 Sao lưu đọc được | | |
| 3 Đối soát trước | | |
| 4.1 Bản đang chạy trên Render: commit, `PORTAL_REV` (phải là `fe1b13d`, `805ce39`) | | |
| 4.2 `apply-migrations.py`, thời gian chạy | | |
| 4.3 BE cũ với DB mới: 5 việc chạy được | | |
| 5 `app_role_check`: 0 LỖI | | |
| 6 Đối soát sau: mục 1, 2 giống hệt, mục 4 rỗng | | |
| 7 BE và FE mới lên, commit ghi ở Events | | |
| 8 Chạy lại migration: `cards` | | |
| 9 Kiểm sau cùng (gồm ghép, xem trước, hoàn tác) | | |
| AC-16 phần role ứng dụng | **Chỉ ghi đạt khi mục 5 là 0 LỖI** | |
