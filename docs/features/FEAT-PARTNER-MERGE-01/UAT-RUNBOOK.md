# UAT-RUNBOOK · Đưa Đợt 1 và gộp đối tác lên UAT

| Thuộc tính | Giá trị |
|---|---|
| Trạng thái | **Bản nháp để PO chạy.** Chưa chạy trên UAT lần nào. Mọi lệnh đã thử trên DB test cô lập, không thử trên UAT |
| Ngày, người viết | 17/12/2026, DEV-BE (`TASK-C1-BE`) |
| Nguồn | `PLAN.md` mục 3.5, `SPEC.md` mục 4.6, `docs/deploy-checklist.md` |
| Phạm vi | Một lượt cho cả hai, vì cùng một DB: **Đợt 1** (`FEAT-VOUCHER-ENTRY-01`, BE PR #11 và FE PR #7, chưa áp lên Aiven) và **gộp đối tác** (BE PR #12). `apply-migrations.py` áp đủ cả hai, rồi áp `grants.sql` |
| Người chạy | PO, trên Windows PowerShell, bằng tài khoản **chủ DB** |

Tài liệu này không chứa host, tài khoản hay mật khẩu. Kết nối lấy từ file env nằm ngoài repo, đúng như `deploy/render/apply-migrations.py`. Đừng mở file env trong cuộc họp hay dán nội dung vào chat.

## Đọc trước khi chạy

**Điều gì xảy ra với BE cũ** (BE đang chạy trên UAT cho tới khi BE mới lên, từ Bước 4 đến Bước 7):

| Việc của người dùng trên BE cũ | Kết quả | Căn cứ |
|---|---|---|
| Đăng nhập, xem danh sách, nhập nháp, gửi duyệt, duyệt, ghi sổ, điền hóa đơn, báo cáo | **Chạy bình thường** | Bản BE mã nền `f1a23c7` chạy với DB đã áp migration: `api-smoke.py` của chính bản đó 26/26 |
| Chọn khách hàng, nhà cung cấp trên chứng từ, mã cũ hoặc mã số thuế duy nhất | **Chạy.** Sổ lưu mã đối tác chung, báo cáo công nợ đúng | `PartnerPostingDatabaseTests`, `api-smoke.py` |
| Xem danh sách khách hàng, nhà cung cấp ở màn danh mục cũ | **Chạy**, nhưng đọc từ danh mục chung (thủ tục trong DB đã đổi) | Thử trên BE cũ |
| Thêm, sửa, ngừng dùng khách hàng hoặc nhà cung cấp ở màn danh mục cũ | **Không dùng được từ lúc áp `grants.sql`.** DB từ chối ghi hai bảng cũ nên màn báo lỗi và không lưu. Không mất dữ liệu | `grants.sql` thu quyền ghi `tbldmkhachhang`, `tbldmnhacungcap`. Suy ra từ SQL, **chưa thử với role ứng dụng** vì chưa có |
| Thêm khách hàng ở màn cũ **trước** khi `grants.sql` chạy xong | Lưu được vào bảng cũ, **không hiện** trên danh sách, vào danh mục chung khi chạy lại migration ở Bước 8 | Thử trên BE cũ: 1 thẻ thêm, chạy lại migration chép đúng 1 thẻ |
| Màn danh mục chung (`/cate/*`) ghi hai bảng đối tác | Bị từ chối (403) | `metadata_write_v1` |

Vì vậy: **chạy Bước 4 đến Bước 7 liền một lượt, trong giờ ít người dùng**, và báo kế toán tạm không thêm, sửa khách hàng hay nhà cung cấp trong khoảng đó. Trong các phút `apply-migrations.py` đang chạy, từng file đổi từng nhóm hàm nên thao tác nào trùng đúng lúc có thể lỗi lẻ, làm lại là được.

Điều **chưa kiểm chứng** về BE cũ:

- BE đang chạy trên UAT có đúng là `f1a23c7` (Đợt 1) không, tôi không biết. Nếu là bản cũ hơn Đợt 1, hãy làm thêm Bước 4A.
- Mọi lần thử dùng role chủ DB, nên việc DB từ chối ghi bảng cũ với role ứng dụng chỉ là suy ra từ SQL. Bước 5 mới kiểm thật trên UAT.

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

# psql và pg_dump: lấy bản PostgreSQL mới nhất đã cài.
$pgbin = (Get-ChildItem 'C:\Program Files\PostgreSQL' -Directory | Sort-Object Name -Descending | Select-Object -First 1).FullName + '\bin'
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

**DỪNG khi:** mục 2, 3, 4, 5, 6 hoặc 7 có dòng. Đó là chứng từ cần kế toán xử lý tay trước khi áp Đợt 1; mục 7 (mã nhân viên trùng) làm migration tự dừng. Mục 1 (chứng từ đã ghi sổ chưa có STT) có dòng thì không phải dừng: xem trước kế hoạch điền bằng `psql -X -v ON_ERROR_STOP=1 -f tools\voucher_stt_backfill.sql`, đọc kết quả, và chỉ khi PO đồng ý mới chạy `-v apply=1`. Mục 8 chỉ là thông tin.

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

## Bước 4 · Áp migration và quyền

Từ lúc này BE cũ chịu các ảnh hưởng ở bảng đầu tài liệu. Chạy liền các Bước 4 đến 7.

```powershell
python deploy\render\apply-migrations.py $envFile | Tee-Object -FilePath "$out\4-apply.txt"
```

Lệnh áp mọi file theo thứ tự `ORDER` (Đợt 1 rồi `portal-partner-v1`), rồi `grants.sql` cho `APP_ROLE`, in dòng `applied ...sql` cho từng file. Ước lượng vài phút; ghi lại thời gian thực tế.

**Kết quả mong đợi:** có dòng `applied portal-partner-v1.sql` (và `applied` cho từng file khác), rồi dòng `applied grants.sql for <role ứng dụng>`, rồi bảng tóm tắt schema ở cuối.

**DỪNG khi:** có dòng bắt đầu bằng `Failed:`. Lệnh dừng ở file lỗi, các file trước đã áp. Ghi tên file và nội dung lỗi gửi DEV. Lỗi hay gặp: `tblkhachhang_nhacungcap đã có dữ liệu không do phần mềm ghi` (xem Bước 1.2) hoặc `tbldmcanbo_141 có mã nhân viên trùng trong một đơn vị` (xem Bước 1.1, mục 7). Không chạy lại cho tới khi có hướng dẫn.

**4A. Chỉ khi BE đang chạy trên UAT cũ hơn Đợt 1.** Ngay sau Bước 4, dùng BE đó thử: đăng nhập, mở danh sách chứng từ, ghi sổ một phiếu chi nhỏ, mở báo cáo công nợ. Có lỗi thì dừng và đi tới mục "Quay lui", phần B.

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
$khac  = Compare-Object $truoc $sau[0..($m3 - 1)]
if ($khac) { 'DỪNG: mục 1 hoặc 2 khác trước'; $khac | Select-Object -First 20 } else { 'mục 1 và 2 giống hệt trước khi áp' }
$m4 = [array]::FindIndex([string[]]$sau, [Predicate[string]]{ param($l) $l.StartsWith('== 4.') })
$m5 = [array]::FindIndex([string[]]$sau, [Predicate[string]]{ param($l) $l.StartsWith('== 5.') })
"mục 4 (phải rỗng):"
$sau[$m4..($m5 - 1)]
```

**Kết quả mong đợi:**

1. Dòng `mục 1 và 2 giống hệt trước khi áp`. Không dòng sổ nào bị đổi.
2. Mục 4 chỉ có dòng tiêu đề, không có dòng dữ liệu: tổng báo cáo công nợ bằng tổng sổ theo từng tài khoản.
3. Mục 3 liệt kê TK 131, 331 theo đối tác chung. Mục 5 liệt kê các mã mà số phát sinh chuyển sang dòng khác của báo cáo, đối chiếu với `partner_audit` ở Bước 1.2 (mã dùng chung, TK 331). Chênh theo từng đối tác là bình thường; chênh theo tài khoản thì không.

**DỪNG và quay lui khi:** mục 1 hoặc 2 khác trước, hoặc mục 4 có dòng. Theo `PLAN.md` 3.5: chênh lệch theo tài khoản khác 0 thì quay lui (phần A bên dưới).

## Bước 7 · Đưa BE mới lên

Chỉ khi Bước 5 và Bước 6 đạt.

1. Theo quy trình deploy đã dùng: FE đã đẩy, `PORTAL_REV` trong `deploy/render/Dockerfile` đã trỏ đúng commit giao diện (FE Đợt 1 là `01c8956`; việc ghim do DEV-FE hoặc PO quyết, tài liệu này không đổi `PORTAL_REV`).
2. Merge PR #12 vào `feature/trustbook-commerce`, đồng bộ `main` như PO vẫn làm. Không `force push`.
3. Chờ Render build xong và BE mới khởi động.

**Kết quả mong đợi:** trang UAT mở được và đăng nhập được.

**DỪNG khi:** Render báo build lỗi hoặc BE không lên. BE cũ vẫn chạy; xem phần "Quay lui", mục B nếu cần.

## Bước 8 · Chạy lại migration sau khi BE mới lên

Chép các khách hàng, nhà cung cấp mà BE cũ thêm hoặc sửa trong khoảng giữa Bước 4 và Bước 7 vào danh mục chung. Chỉ thẻ mới thêm được chép; thẻ đã có, kể cả đã chỉnh sửa bằng BE cũ, giữ nguyên.

```powershell
psql -X -v ON_ERROR_STOP=1 -f src\main\resources\db\portal-partner-v1.sql | Out-File -LiteralPath "$out\8-migrate-lai.txt" -Encoding utf8
if ($LASTEXITCODE -ne 0) { 'DỪNG: lệnh lỗi' } else { Get-Content "$out\8-migrate-lai.txt" -Encoding UTF8 | Select-Object -Last 4 }
```

**Kết quả mong đợi:** dòng kết quả cuối dạng `{"cards": N, "merged_pairs": M}`. `N` là số thẻ chép thêm trong khoảng giữa (có thể 0); `M` là số cặp tự ghép thêm (thường 0). Chạy lại lần nữa phải ra `N = 0`.

Sau đó chạy lại Bước 5 và Bước 6 một lần nữa, kết quả vẫn phải như trên.

**DỪNG khi:** lệnh lỗi hoặc Bước 6 sau đó có chênh lệch.

## Bước 9 · Kiểm sau cùng

Trên trang UAT, bằng tài khoản quản lý và tài khoản kế toán:

1. Đăng nhập, chọn đơn vị. Mở danh mục khách hàng, nhà cung cấp: thấy đủ đối tác, không trùng dòng.
2. Thêm một khách hàng, sửa tên, ngừng dùng. Cả ba lưu được và hiện ngay.
3. Nhập một phiếu có chọn khách hàng, gửi duyệt, duyệt, ghi sổ. Chứng từ ghi đúng đối tác.
4. Thử nhập phiếu với mã số thuế của hai đối tác khác nhau cùng dùng một MST: bị từ chối khi gửi duyệt, câu báo yêu cầu chọn lại đối tác.
5. Mở báo cáo công nợ TK 131 và 331: tổng theo tài khoản bằng mục 4 ở Bước 6.

Màn ghép, hoàn tác đối tác trên giao diện thuộc `TASK-C1-FE`, chưa có trong đợt này; 4 route `/api/portal/partner-merges` đã sẵn sàng.

## Quay lui

Quay lui theo SPEC 4.6: đưa hàm về bản nền, chép các đối tác tạo hoặc sửa sau khi chuyển về hai bảng cũ theo vai trò, trả quyền ghi. Bảng mới giữ lại. Không động tới dòng sổ nào.

**A. Sau Bước 4 hoặc Bước 6, BE mới chưa lên (chênh lệch, hoặc lỗi nghiệp vụ).** BE cũ vẫn đang chạy nên không cần deploy lại.

```powershell
# 1. Bỏ phần đối tác (bản nền không biết cột mới)
psql -X -v ON_ERROR_STOP=1 -f src\main\resources\db\rollback\portal-partner-v1-rollback.sql

# 2. Từ một bản checkout của commit nền f1a23c7, áp lại mọi hàm về bản nền và trả quyền ghi hai bảng cũ
#    (đứng ở thư mục checkout đó, không phải thư mục đang chạy)
python deploy\render\apply-migrations.py $envFile
```

Lúc này BE cũ ghi lại được hai bảng cũ. Nếu Đợt 1 cũng phải gỡ, chạy thêm các file trong `src\main\resources\db\rollback\`: `portal-voucher-numbering-v1-rollback.sql`, rồi `portal-voucher-entry-v1-rollback.sql`, rồi `portal-voucher-data-v1-rollback.sql` (thứ tự ngược với lúc áp), và chỉ khi DEV đồng ý. Đầu mỗi file rollback Đợt 1 có dặn thêm việc khôi phục hàm từ bản trước Đợt 1, đọc kỹ trước khi chạy. Chạy lại Bước 6 để xác nhận sổ vẫn nguyên.

**B. Sau Bước 7, BE mới đã lên và có vấn đề.**

1. Đưa Render về bản BE cũ (deploy lại commit trước đó trên Render). Không `force push`.
2. Chạy lại phần A để DB về bản nền.

**C. Khi mất dữ liệu hoặc A, B không đủ.** Khôi phục từ bản sao lưu ở Bước 2 **vào một database mới**, không ghi đè UAT, rồi nhờ DEV xem. Lệnh khôi phục chỉ dùng khi DEV hướng dẫn.

Giới hạn của quay lui: các thẻ đã ghép rồi bị chép lại không mang lại dư đầu vào riêng của từng thẻ cũ (số dư đã cộng khi ghép). Mọi thứ khác ghi trong `PLAN.md` mục 4.5.

## Bảng ghi lại lần chạy

| Mục | Kết quả | Ngày, giờ, người |
|---|---|---|
| SHA đã checkout | | |
| 0 Kết nối đúng UAT, tài khoản chủ DB | | |
| 1.1 Kiểm kê số chứng từ rỗng | | |
| 1.2 `partner_audit`: `auto_pairs`, `shared_codes`, `rows_already_in_target` | | |
| 2 Sao lưu đọc được | | |
| 3 Đối soát trước | | |
| 4 `apply-migrations.py`, thời gian chạy | | |
| 5 `app_role_check`: 0 LỖI | | |
| 6 Đối soát sau: mục 1, 2 giống hệt, mục 4 rỗng | | |
| 7 BE mới lên | | |
| 8 Chạy lại migration: `cards` | | |
| 9 Kiểm sau cùng | | |
| AC-16 phần role ứng dụng | **Chỉ ghi đạt khi mục 5 là 0 LỖI** | |
