# SPEC — FEAT-VOUCHER-NUM-01 (Đợt B2: `BE-NV2` + `FE-NV2` — Định danh, Cấp Số Chứng từ & STT Ghi sổ)

| Thuộc tính | Giá trị |
|---|---|
| **Feature ID** | `FEAT-VOUCHER-NUM-01` (`BE-NV2` + `FE-NV2` — Đợt B2) |
| **Phiên bản** | `Rev 2` *(Đã xử lý 9/9 góp ý `F-01..F-09`, Antigravity Design Review R2/2 `approved`)* |
| **Trạng thái** | `APPROVED` *(Human Gate 1 phê duyệt 2026-12-14 09:35 +07:00)* |
| **Risk Tier** | `High` *(Đụng trực tiếp quy tắc cấp số kế toán, đồng thời/idempotency, trigger chống đánh lại số trên `tblchungtu_hdr`, ánh xạ lỗi HTTP `TBLCK` → `409`, cả 2 luồng duyệt/ghi sổ BE và giao diện FE)* |
| **Target Repos & Base SHA** | BE `klktaccouting-v2` (`feature/trustbook-commerce` @ `22cc2d91b2b799ea7d412963a6be334e5b95452c`) · FE `klkt-accouting-web-v2` (`feature/trustbook-commerce` @ `93b048992bc325bd2f4704fcbfbcda9b38313adf`) |
| **Tài liệu nguồn** | `klktaccouting-v2/docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md` (§2, §7 Đợt 2, §8, §10.3), `klktaccouting-v2/AGENTS.md`, `D:/Personal/Projects/2025/qn/AGENTS.md` |
| **Ngày lập / Cập nhật** | 2026-12-14 (Rev 2) |

---

## 1. Kiểm kê Hiện trạng & Dữ liệu Lịch sử (Bắt buộc trước chuyển đổi theo §2)

### 1.1. Kiểu cột & dữ liệu thực tế đã kiểm kê (chỉ đọc trên `localhost:5433/qn_acc`, 14/12/2026)
- `public.tblchungtu_hdr`:
  - `id` (`HDR_ID`): `varchar(25) NOT NULL` — khóa chính ổn định, liên kết với mọi bảng chi tiết (`tblchungtu_dtl_*`, `tblgiaodich_taikhoan`, `tblgiaodich_vattu`, `tblgiaodich_ngoaite`).
  - `mst`: `varchar(15) NOT NULL`.
  - `kyhieu_ct`: `varchar(20)` (nullable) — lưu số chứng từ hiển thị (`PC26-2`, `PN26-1`, `TS+26-1`...; dài tối đa ~12–14 ký tự, vừa trong `varchar(20)`).
  - `stt_gs`: `integer` (nullable) — số thứ tự ghi sổ theo `(mst, năm)`.
  - `loai_chungtu`: `varchar(10)`.
  - `ngay_ct`: `timestamp without time zone`.
- `public.tblgiaodich_taikhoan.stt_gs`: `integer` (nullable) — đã được `purchase.write_ledger` sao chép thẳng từ `tblchungtu_hdr.stt_gs`.
- **Dữ liệu lịch sử đã kiểm kê trên `qn_acc`** (`3.580` bản ghi `tblchungtu_hdr` thuộc MST `5701750144` năm `2023` và `2025`, 0 dòng thiếu `kyhieu_ct` hoặc `stt_gs`):
  - Tồn tại nhiều dòng lịch sử **trùng `kyhieu_ct`** theo định dạng cũ (như `PT23` × 1.319, `BH23` × 330, `PN23` × 239, `NH23` × 299, `PT25-11` × 3, `333` × 15) và có định dạng có hậu tố số (`KH23-1..KH23-6`, `PC25-12`, `PT25-32`); `max(stt_gs)` = `2.282` (2023) và `1.231` (2025).
  - **Hệ quả thiết kế bắt buộc**:
    1. **TUYỆT ĐỐI KHÔNG đặt ràng buộc `UNIQUE(mst, kyhieu_ct)` trực tiếp lên `public.tblchungtu_hdr`** vì sẽ gãy migration trên dữ liệu lịch sử.
    2. **Giữ nguyên 100% số lịch sử, `stt_gs` lịch sử và `HDR_ID` (`id`) lịch sử** trong `public.tblchungtu_hdr` cũng như các dòng đã ghi sổ trước B2.
    3. Khởi tạo bộ đếm theo từng `(mst, year, scope_key)` bằng cơ chế **lazy seeding an toàn đồng thời**: khớp tiền tố theo chuỗi thuần (`left(...) = v_prefix`, tránh bẫy regex của `TS+`), lấy `GREATEST(0, MAX(...))` hậu tố số hợp lệ trong đúng `(mst, year)` trên 4 nguồn (cho `voucher_number`) và `GREATEST(0, MAX(stt_gs))` (cho `stt_gs`), rồi tăng dần `+1`.

### 1.2. Hiện trạng 3 đường ghi sổ BE trước B2
1. **Luồng chung** (`portal_v2.voucher_review` → `portal_v2.review_decide_v1` → `portal_v2.post_voucher`):
   - Khi duyệt (`approve` / `sign`): chưa cấp `voucher_number`.
   - Khi ghi sổ (`post_voucher`): lấy `purchase.header_seq` toàn cục cho cả `header_id = 'TBV'||seq` lẫn `kyhieu_ct = code||'-'||seq`, và **không ghi `stt_gs`** (`NULL`).
   - Retry sau mất mạng: chỉ `op = 'post'` đã idempotent; `op = 'approve'` / `op = 'sign'` chưa idempotent.
   - `VoucherErrors.java` (`@Order(0)`) bắt `SQLException` trước `GlobalExceptionHandler` nhưng chưa có nhánh `case "TBLCK"` (đẩy ra HTTP 500 thay vì 409).
2. **Luồng mua hàng nhập kho** (`purchase.receipt` → `purchase.change_receipt` → `purchase.post_receipt`):
   - Cấp `number` từ identity toàn cục ngay lúc tạo `DRAFT`; chưa cấp `voucher_number` theo `(mst, năm, 'PN')` lúc `APPROVE`.
   - `post_receipt`: ghi `kyhieu_ct = 'PN-'||doc.number`, **không ghi `stt_gs`** (`NULL`).
   - `change_receipt`: chỉ kiểm `purchase.period.is_open`, chưa kiểm `portal_v2.period_lock`; chưa idempotent khi retry `APPROVE`.
   - `PurchaseController.java` bắt `SQLException` cục bộ nhưng chưa có nhánh `case "TBLCK"` / `case "22023"` (đẩy ra HTTP 500 thay vì 409/400).
3. **Luồng thanh toán mua hàng qua ngân hàng** (`purchase.pay` trong `purchase-ledger.sql`):
   - Ghi trực tiếp `tblchungtu_hdr` với `loai_chungtu = 'UNC'`, `kyhieu_ct = 'PC'||seq`, **không ghi `stt_gs`** (`NULL`), chưa kiểm `portal_v2.period_lock`.

---

## 2. Quy tắc Nghiệp vụ Bắt buộc (Khớp 100% §2 & §7 Đợt 2)

### 2.1. Bảng Vòng đời Số Chứng từ & STT Ghi sổ

| Sự kiện | Số chứng từ (`voucher_number` → `tblchungtu_hdr.kyhieu_ct`) | STT ghi sổ (`stt_gs` → `tblchungtu_hdr.stt_gs` & `tblgiaodich_taikhoan.stt_gs`) |
|---|---|---|
| Lưu nháp (`DRAFT`), gửi duyệt (`PENDING`), trả lại (`RETURNED`), hủy/xóa nháp | **Chưa cấp (`null`)**. Hủy nháp không chạm bộ đếm và không ảnh hưởng dãy số. | **Chưa cấp (`null`)**. |
| **Hoàn tất phê duyệt** (`approve` nếu không yêu cầu ký cấp 2; `sign` nếu `signing_required = true` gói Pro; `APPROVE` trên `purchase.receipt`) | **Cấp một số chính thức duy nhất** theo **`(mst, năm tài chính của ngày chứng từ, mã loại phiếu)`** trong cùng giao dịch. Định dạng: `<MÃ><YY>-<N>`, ví dụ `PC26-1`, `PC26-2`, `PN26-1`, `TS+26-1`. | **Chưa cấp (`null`)**. |
| **Ghi sổ thành công** (`post_voucher`, `purchase.post_receipt`) | **Giữ nguyên số đã cấp khi duyệt** (nếu gặp bản ghi `approved` lịch sử trước B2 chưa có `voucher_number`, cấp bổ sung một lần duy nhất lúc ghi sổ và lưu lại). | **Cấp một số nguyên dương tăng dần** theo **`(mst, năm tài chính của ngày chứng từ)`**, dùng chung cho **mọi loại phiếu** và **mọi luồng ghi sổ**. |
| **Thanh toán mua hàng** (`purchase.pay`, ghi sổ trực tiếp 1 bước, đã có idempotency theo `payment_id`) | Cấp theo **`(mst, năm của paid_day, 'UNC')`** (ví dụ `UNC26-1`), giữ ổn định `header_id = 'PC'||seq`. | Cấp theo **`(mst, năm của paid_day)`** từ đúng bộ đếm `BOOK_STT` dùng chung. |
| **Ghi sổ lỗi rồi thử lại** | Phiếu đã duyệt **giữ nguyên số chính thức** đã cấp ở bước duyệt. | Vì bộ đếm chạy trong cùng giao dịch PostgreSQL, khi ghi sổ lỗi và rollback thì bộ đếm `BOOK_STT` cũng rollback — **chỉ lần ghi sổ thành công mới cấp và tiêu thụ STT**. |
| **Nhập lùi ngày trong kỳ còn mở** | Nhận số chứng từ theo `(mst, năm ngày chứng từ, loại phiếu)` tại thời điểm hoàn tất phê duyệt. | Nhận `stt_gs` theo thứ tự **lần ghi sổ thành công**, không đánh lại số các chứng từ đã ghi sổ trước đó. |
| **Thử lại do mất kết nối (Retry Idempotency)** | Gửi lại cùng yêu cầu `approve` / `sign` / `APPROVE` / `post` / `POST` / `pay` sau khi lần trước đã thành công phải trả lại **đúng kết quả cũ** (`voucher_number`, `stt_gs`, `header_id`, `version`), không cấp số thứ hai. | Không cấp thêm STT thứ hai. |
| **Không tái sử dụng & Không đánh lại số (kể cả Admin)** | Cấm sửa hoặc đánh lại `kyhieu_ct`, `stt_gs`, `id`, `mst` của chứng từ đã ghi sổ hoặc thuộc kỳ đã khóa ở **mọi vai trò kể cả Admin**, cưỡng chế ngay tại trigger PostgreSQL (`ERRCODE = 'TBLCK'`) và ánh xạ thống nhất ra **HTTP `409 Conflict`** ở cả `VoucherErrors`, `PurchaseController` và `GlobalExceptionHandler`. | Cấm sửa `stt_gs` đã cấp; bảng sổ đăng ký số đã cấp là append-only (`REVOKE UPDATE, DELETE`). |

### 2.2. Bảng Ánh xạ Mã Loại Chứng từ (`portal_v2.voucher_kind_code(kind)`)

| `kind` (luồng chung / mua hàng) | Mã loại (`code`) | Ví dụ số năm 2026 |
|---|---|---|
| `phieuthutienmat` | `PT` | `PT26-1` |
| `phieuchitienmat` | `PC` | `PC26-1` |
| `banhangthutiensau` | `BH` | `BH26-1` |
| `phieunhapvattucongcu` **và** `purchase.receipt` | `PN` *(dùng chung 1 bộ đếm `(mst, year, 'KIND:PN')`)* | `PN26-1` |
| `phieuxuatvattucongcu` | `PX` | `PX26-1` |
| `chungtunganhang` | `NH` | `NH26-1` |
| `tangtaisan` | `TS+` | `TS+26-1` |
| `giamtaisan` | `TS-` | `TS-26-1` |
| `khauhaotaisan` | `KH` | `KH26-1` |
| `chungtughiso` | `GS` | `GS26-1` |
| `chungtuluuchuyennoibo` | `LC` | `LC26-1` |
| `purchase.pay` | `UNC` | `UNC26-1` |

---

## 3. Thiết kế Chi tiết — Backend (`BE-NV2`, `klktaccouting-v2`)

### 3.1. Kiến trúc Migration SQL Bổ sung (An toàn cả Cài mới lẫn Nâng cấp — `F-01`, `F-02`, `F-03`, `F-04`, `F-05`)

**Lưu ý vận hành (`F-03`)**: `apply-migrations.py` tự bỏ qua `purchase-workflow.sql` khi schema `purchase` đã tồn tại, còn `purchase-ledger.sql` và `uat-workflow.sql` chạy lại trước `portal-voucher-numbering-v1.sql`. Khi nâng cấp DB đang hoạt động bằng `apply-migrations.py`, bắt buộc chạy trong **cửa sổ bảo trì** (tạm dừng thao tác ghi sổ trong lúc áp migration) và **không chạy lẻ** `uat-workflow.sql` hay `purchase-ledger.sql` mà bỏ qua `portal-voucher-numbering-v1.sql`.

1. **Migration mới `src/main/resources/db/portal-voucher-numbering-v1.sql`** *(idempotent, đăng ký vào `ORDER` của `deploy/render/apply-migrations.py` **sau `product-v5`** và **trước `purchase-api-v1` / `portal-review-v1`**)*:
   - **Bảng bộ đếm `portal_v2.voucher_counter`**:
     ```sql
     CREATE TABLE IF NOT EXISTS portal_v2.voucher_counter (
       mst text NOT NULL,
       year integer NOT NULL CHECK (year BETWEEN 1900 AND 2200),
       scope_key text NOT NULL,
       last_value integer NOT NULL DEFAULT 0 CHECK (last_value >= 0),
       updated_at timestamptz NOT NULL DEFAULT now(),
       PRIMARY KEY (mst, year, scope_key)
     );
     ```
   - **Bảng sổ đăng ký số đã cấp `portal_v2.voucher_number_registry`** *(append-only, chống trùng & chống tái sử dụng xuyên mọi luồng)*:
     ```sql
     CREATE TABLE IF NOT EXISTS portal_v2.voucher_number_registry (
       mst text NOT NULL,
       year integer NOT NULL CHECK (year BETWEEN 1900 AND 2200),
       voucher_number text NOT NULL,
       kind_code text NOT NULL,
       source_type text NOT NULL CHECK (source_type IN ('voucher_review', 'purchase_receipt', 'purchase_payment')),
       source_id text NOT NULL,
       issued_at timestamptz NOT NULL DEFAULT now(),
       PRIMARY KEY (mst, year, voucher_number),
       UNIQUE (mst, source_type, source_id)
     );
     ```
   - **Bổ sung cột & ràng buộc `CHECK` idempotent (`F-05`) trên 2 bảng hàng đợi duyệt**:
     - `ALTER TABLE portal_v2.voucher_review ADD COLUMN IF NOT EXISTS voucher_number varchar(20);`
     - `ALTER TABLE portal_v2.voucher_review ADD COLUMN IF NOT EXISTS stt_gs integer;`
     - `ALTER TABLE purchase.receipt ADD COLUMN IF NOT EXISTS voucher_number varchar(20);`
     - `ALTER TABLE purchase.receipt ADD COLUMN IF NOT EXISTS stt_gs integer;`
     - Thêm ràng buộc `CHECK` idempotent (kiểm `pg_constraint` trong block `DO $$`) trên cả 2 bảng: `voucher_number IS NULL OR btrim(voucher_number) <> ''` và `stt_gs IS NULL OR stt_gs > 0`.
   - **3 hàm SQL cốt lõi (`F-01`, `F-02`)**:
     1. `portal_v2.voucher_kind_code(p_kind text) RETURNS text` (`IMMUTABLE`): ánh xạ đúng bảng §2.2; trả `NULL` nếu không hợp lệ.
     2. `portal_v2.next_voucher_number(p_mst text, p_year integer, p_code text, p_source_type text, p_source_id text) RETURNS text`:
        - Kiểm tra đầu vào hợp lệ (`nullif(btrim(p_mst), '') IS NOT NULL`, `p_year BETWEEN 1900 AND 2200`, `p_code IN ('PT','PC','BH','PN','PX','NH','TS+','TS-','KH','GS','LC','UNC')`, `p_source_type IN ('voucher_review','purchase_receipt','purchase_payment')`, `nullif(btrim(p_source_id), '') IS NOT NULL`); nếu sai **bắt buộc ném `USING ERRCODE = '22023'`** (`F-01`) để `review_decide_v1` / `VoucherErrors` / `PurchaseController` ánh xạ sạch về HTTP `400`.
        - Kiểm tra nhanh trước lock trên `portal_v2.voucher_number_registry` theo `(mst = p_mst AND source_type = p_source_type AND source_id = p_source_id)` → nếu đã có, trả ngay `voucher_number`.
        - Khóa transaction-scoped: `PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'vnum', p_mst, p_year::text, 'KIND:' || p_code), 0));`
        - **Double-checked locking ngay sau lock (`F-02`)**: truy vấn lại `portal_v2.voucher_number_registry` theo `(mst = p_mst AND source_type = p_source_type AND source_id = p_source_id)` → nếu đã có (do giao dịch song song vừa ghi xong), trả ngay `voucher_number`, không tăng bộ đếm!
        - Nếu chưa có hàng `(p_mst, p_year, 'KIND:' || p_code)` trong `portal_v2.voucher_counter`: tính `v_seed` dùng **so khớp chuỗi thuần (literal — TUYỆT ĐỐI KHÔNG ghép `v_prefix` vào regex hay `LIKE`, tránh bẫy `+` của `TS+` — `F-02`)**:
          ```sql
          -- Với v_prefix := p_code || lpad((p_year % 100)::text, 2, '0') || '-'
          -- Điều kiện chuẩn trên từng bảng (lọc đúng năm p_year):
          left(col, length(v_prefix)) = v_prefix
          AND substr(col, length(v_prefix) + 1) ~ '^[0-9]{1,9}$'
          ```
          Quét cả 4 nguồn theo đúng `(mst = p_mst, năm = p_year)`:
          - `public.tblchungtu_hdr` (`extract(year FROM ngay_ct)::int = p_year`, cột `kyhieu_ct`)
          - `portal_v2.voucher_review` (`extract(year FROM day)::int = p_year`, cột `voucher_number`)
          - `purchase.receipt` (`extract(year FROM month)::int = p_year`, cột `voucher_number`)
          - `portal_v2.voucher_number_registry` (`year = p_year`, cột `voucher_number`)
          Gán `v_seed := GREATEST(0, coalesce(v_seed, 0))` rồi `INSERT INTO portal_v2.voucher_counter ... ON CONFLICT DO NOTHING`.
        - Tăng nguyên tử: `UPDATE portal_v2.voucher_counter SET last_value = last_value + 1, updated_at = now() WHERE mst = p_mst AND year = p_year AND scope_key = 'KIND:' || p_code RETURNING last_value INTO v_next;`
        - Tạo `v_num := v_prefix || v_next::text;` — nếu `length(v_num) > 20` ném `USING ERRCODE = '22023'`; chèn vào `portal_v2.voucher_number_registry` và trả về `v_num`.
     3. `portal_v2.next_book_stt(p_mst text, p_year integer) RETURNS integer`:
        - Kiểm tra `nullif(btrim(p_mst), '') IS NOT NULL` và `p_year BETWEEN 1900 AND 2200`; nếu sai ném `USING ERRCODE = '22023'` (`F-01`).
        - Khóa transaction-scoped: `PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'vnum', p_mst, p_year::text, 'BOOK_STT'), 0));`
        - Nếu chưa có hàng `(p_mst, p_year, 'BOOK_STT')` trong `portal_v2.voucher_counter`: tính `v_seed := GREATEST(0, coalesce((SELECT max(stt_gs) FROM public.tblchungtu_hdr WHERE mst = p_mst AND extract(year FROM ngay_ct)::int = p_year AND stt_gs IS NOT NULL), 0), coalesce((SELECT max(stt_gs) FROM public.tblgiaodich_taikhoan WHERE mst = p_mst AND extract(year FROM ngay_ct)::int = p_year AND stt_gs IS NOT NULL), 0))` (`F-02`), rồi `INSERT ... ON CONFLICT DO NOTHING`.
        - Tăng nguyên tử và trả về `v_next` (số nguyên dương `>= 1`).
   - **Cập nhật 5 hàm ghi sổ & duyệt của luồng chung & luồng mua hàng**:
     - `CREATE OR REPLACE FUNCTION portal_v2.post_voucher(v portal_v2.voucher_review, actor text) RETURNS text`:
       - Giữ nguyên `header := 'TBV' || nextval('purchase.header_seq')` (ổn định `HDR_ID`).
       - Xác định `v_year := extract(year FROM v.day)::int`, `v_num := coalesce(nullif(btrim(v.voucher_number), ''), portal_v2.next_voucher_number(v.mst, v_year, code, 'voucher_review', v.id::text))`.
       - Cấp `v_stt := portal_v2.next_book_stt(v.mst, v_year)`.
       - Ghi `tblchungtu_hdr(..., kyhieu_ct = v_num, stt_gs = v_stt, ...)`; giữ nguyên toàn bộ logic hạch toán, `purchase.write_ledger(v.mst, header)`, ngoại tệ, kho, hóa đơn, tài sản.
     - `CREATE OR REPLACE FUNCTION purchase.post_receipt(doc purchase.receipt, actor text) RETURNS text`:
       - Giữ nguyên `h := 'PN' || nextval('purchase.header_seq')` (ổn định `HDR_ID`).
       - Xác định `v_year := extract(year FROM d)::int`, `v_num := coalesce(nullif(btrim(doc.voucher_number), ''), portal_v2.next_voucher_number(doc.mst, v_year, 'PN', 'purchase_receipt', doc.id::text))`.
       - Cấp `v_stt := portal_v2.next_book_stt(doc.mst, v_year)`.
       - Ghi `tblchungtu_hdr(..., kyhieu_ct = v_num, stt_gs = v_stt, ...)`.
     - `CREATE OR REPLACE FUNCTION purchase.change_receipt(...) RETURNS integer`:
       - Bổ sung kiểm tra `portal_v2.period_lock` cùng với `purchase.period.is_open` để kỳ đã khóa chặn luôn `APPROVE`.
       - Idempotency retry `APPROVE`: `IF action = 'APPROVE' AND doc.status = 'APPROVED' AND expected = doc.version - 1 AND (doc.history->-1->>'action') = 'APPROVE' AND (doc.history->-1->>'actor') = actor_name THEN RETURN doc.version; END IF;`.
       - Idempotency retry `POST`: giữ nguyên `IF action = 'POST' AND doc.status = 'POSTED' THEN RETURN doc.version; END IF;`.
       - Khi `action = 'APPROVE' AND doc.status = 'PENDING'`: cấp `v_num := coalesce(nullif(btrim(doc.voucher_number), ''), portal_v2.next_voucher_number(unit_id, extract(year FROM (doc.body->>'date')::date)::int, 'PN', 'purchase_receipt', doc_id::text))`.
       - Khi `action = 'POST' AND doc.status = 'APPROVED'`: gọi `h := purchase.post_receipt(doc, actor_name);`, đọc `SELECT kyhieu_ct, stt_gs INTO v_num, v_stt FROM public.tblchungtu_hdr WHERE mst = unit_id AND id = h;` và cập nhật đồng thời `header_id = h, voucher_number = coalesce(v_num, voucher_number), stt_gs = coalesce(v_stt, stt_gs)` trên `purchase.receipt`.
     - `CREATE OR REPLACE FUNCTION purchase.workspace(actor text, unit_id text, period_start date) RETURNS jsonb` (`F-04`):
       - Join `LEFT JOIN public.tblchungtu_hdr h ON h.mst = r.mst AND h.id = r.header_id`.
       - Trả thêm `voucher_number`: **`coalesce(r.voucher_number, h.kyhieu_ct, CASE WHEN r.status = 'POSTED' THEN 'PN-'||r.number END) AS voucher_number`** *(bỏ `'APPROVED'` khỏi nhánh tổng hợp `'PN-'||r.number` để phiếu `APPROVED` lịch sử chưa cấp số hiển thị trung thực `Chưa cấp` thay vì số giả rồi đổi số khi `POST` — `F-04`)* và `coalesce(r.stt_gs, h.stt_gs) AS stt_gs`.
       - Giữ `coalesce(r.voucher_number, h.kyhieu_ct, 'PN-'||r.number) AS code` cho tương thích ngược trên `entries`/`stock` và script cũ.
     - `CREATE OR REPLACE FUNCTION purchase.pay(...) RETURNS text`:
       - Bổ sung kiểm tra `NOT EXISTS (SELECT FROM portal_v2.period_lock WHERE mst = unit_id AND month = date_trunc('month', paid_day)::date)`.
       - Giữ nguyên idempotency theo `payment_id` và `header := 'PC' || nextval('purchase.header_seq')`.
       - Cấp `v_num := portal_v2.next_voucher_number(unit_id, extract(year FROM paid_day)::int, 'UNC', 'purchase_payment', payment_id::text)` và `v_stt := portal_v2.next_book_stt(unit_id, extract(year FROM paid_day)::int)`.
       - Ghi `tblchungtu_hdr(..., kyhieu_ct = v_num, stt_gs = v_stt, ...)`, sau đó `purchase.write_ledger(unit_id, header)` tự sao chép `stt_gs` vào `tblgiaodich_taikhoan`.
   - **3 Trigger chống đánh lại số — idempotent với `DROP TRIGGER IF EXISTS ...; CREATE TRIGGER ...` (`F-05`)**:
     1. **`period_number_guard`** (`BEFORE UPDATE ON public.tblchungtu_hdr` — chạy sau `period_guard` và trước `voucher_history`):
        - Chặn mọi thay đổi `id`, **`mst` (`NEW.mst IS DISTINCT FROM OLD.mst` — `F-05`)**, `kyhieu_ct` khi `nullif(btrim(OLD.kyhieu_ct), '') IS NOT NULL`, và `stt_gs` khi `OLD.stt_gs IS NOT NULL` → `RAISE EXCEPTION 'Không được đánh lại hoặc thay đổi số chứng từ, STT ghi sổ hoặc mã đầu phiếu đã ghi sổ.' USING ERRCODE = 'TBLCK';`.
        - Không chặn `INSERT`, `DELETE` kỳ mở, hay `UPDATE` các cột khác (tương thích B5 chờ phát hành hóa đơn).
     2. **`review_number_guard`** (`BEFORE UPDATE ON portal_v2.voucher_review`): cấm thay đổi `voucher_number` (khi `nullif(btrim(OLD.voucher_number), '') IS NOT NULL`), `stt_gs` (khi `OLD.stt_gs IS NOT NULL`), `header_id` (khi `nullif(btrim(OLD.header_id), '') IS NOT NULL`) → `ERRCODE = 'TBLCK'`.
     3. **`receipt_number_guard`** (`BEFORE UPDATE ON purchase.receipt`): tương tự trên `purchase.receipt` → `ERRCODE = 'TBLCK'`.
   - **Thu hồi quyền PUBLIC cuối file**:
     - `REVOKE EXECUTE ON FUNCTION portal_v2.voucher_kind_code(text), portal_v2.next_voucher_number(text,integer,text,text,text), portal_v2.next_book_stt(text,integer) FROM PUBLIC;`

2. **Cập nhật `src/main/resources/db/portal-review-v1.sql`**:
   - `portal_v2.review_queue_v1`: join `LEFT JOIN public.tblchungtu_hdr h ON h.mst = v.mst AND h.id = v.header_id`; trả thêm `coalesce(v.voucher_number, h.kyhieu_ct) as voucher_number, coalesce(v.stt_gs, h.stt_gs) as stt_gs`.
   - `portal_v2.review_submit_v1`: giữ `voucher_number = NULL, stt_gs = NULL`; trả thêm `voucher_number, stt_gs`.
   - `portal_v2.review_decide_v1` (`F-05`):
     - Khởi tạo ngay sau `SELECT * INTO v ... FOR UPDATE`: `hdr := v.header_id; v_num := v.voucher_number; v_stt := v.stt_gs;` (bảo đảm mọi nhánh trả đủ 5 cột `(state, version, header_id, voucher_number, stt_gs)`).
     - **Idempotency retry**:
       - `op = 'post' AND v.state = 'posted'` → đọc `coalesce(v.voucher_number, h.kyhieu_ct)` & `coalesce(v.stt_gs, h.stt_gs)` từ `tblchungtu_hdr`, trả 5 cột và `return;`.
       - `op = 'approve' AND v.state = 'approved' AND v.approved_by = actor AND (args->>'version')::int = v.version - 1 AND (v.history->-1->>'action') = 'approve'` → trả 5 cột và `return;`.
       - `op = 'sign' AND v.state = 'approved' AND v.signing_required AND v.signed_by = actor AND (args->>'version')::int = v.version - 1 AND (v.history->-1->>'action') = 'sign'` → trả 5 cột và `return;`.
     - **Cấp `voucher_number` khi hoàn tất phê duyệt**:
       - `op = 'approve' AND v.state = 'pending'`: đặt `next_state := 'approved'`; nếu `NOT v.signing_required`, cấp `v_num := coalesce(nullif(btrim(v.voucher_number), ''), portal_v2.next_voucher_number(v_mst, extract(year from v_day)::int, portal_v2.voucher_kind_code(v.kind), 'voucher_review', v.id::text))`.
       - `op = 'sign' AND v.state = 'approved' AND v.signing_required AND v.signed_by IS NULL`: cấp `v_num := coalesce(nullif(btrim(v.voucher_number), ''), portal_v2.next_voucher_number(v_mst, extract(year from v_day)::int, portal_v2.voucher_kind_code(v.kind), 'voucher_review', v.id::text))`.
     - **Ghi sổ (`op = 'post' AND v.state = 'approved'`)**: gọi `hdr := portal_v2.post_voucher(v, actor);`, đọc `SELECT kyhieu_ct, stt_gs INTO v_num, v_stt FROM public.tblchungtu_hdr WHERE mst = v_mst AND id = hdr;`, cập nhật `voucher_review` với `state = 'posted', version = version + 1, header_id = hdr, voucher_number = coalesce(v_num, voucher_number), stt_gs = coalesce(v_stt, stt_gs)`.
     - Trả về `select next_state as state, v.version + 1 as version, hdr as header_id, v_num as voucher_number, v_stt as stt_gs`.

3. **Cập nhật `src/main/resources/db/purchase-api-v1.sql`**:
   - Trong `purchase.workspace_v1`: join `LEFT JOIN public.tblchungtu_hdr h ON h.mst = r.mst AND h.id = pay.header_id` để mỗi phần tử `payments` trả thêm `voucher_number` (`h.kyhieu_ct`) và `stt_gs` (`h.stt_gs`) bên cạnh `header_id`.

4. **Cập nhật `src/main/resources/db/grants.sql` & `deploy/render/apply-migrations.py` (`F-05`)**:
   - `apply-migrations.py`: chèn `'portal-voucher-numbering-v1'` vào `ORDER` ngay sau `'product-v5'` (trước `'purchase-api-v1'` và `'portal-review-v1'`).
   - `grants.sql`:
     - Đặt **bên trong khối `BEGIN; ... COMMIT;`** (ngay sau dòng 20, cùng các bảng append-only để không có khoảng hở quyền):
       - `REVOKE UPDATE, DELETE ON portal_v2.voucher_number_registry FROM :"app_role";`
       - `REVOKE DELETE ON portal_v2.voucher_counter FROM :"app_role";`
     - Cấp quyền thực thi 3 hàm mới:
       - `GRANT EXECUTE ON FUNCTION portal_v2.voucher_kind_code(text), portal_v2.next_voucher_number(text,integer,text,text,text), portal_v2.next_book_stt(text,integer) TO :"app_role";`

5. **Tầng Java (`klktaccouting-v2` — `F-01`, `F-09`)**:
   - **`VoucherErrors.java`**: thêm `case "TBLCK" -> 409;` và `case "22023" -> 400;` trong `@ExceptionHandler(SQLException.class)` để lỗi từ `period_guard`, `period_number_guard`, `review_number_guard` và kiểm tra đầu vào hàm cấp số trả đúng **HTTP `409`** / **`400`** kèm `$.message` tiếng Việt (không bao giờ rơi về HTTP `500`!).
   - **`PurchaseController.java`**: trong `@ExceptionHandler(SQLException.class)`, thêm `case "TBLCK" -> 409;` và `case "22023" -> 400;`, trả thông điệp từ `PostgresErrors.message(ex, "Không thể thực hiện thao tác.")` cho cả `TBLCK` và `22023`.
   - **`VoucherService.java`, `PurchaseService.java`, `CoreService.java`**: đồng bộ `@Transactional(rollbackFor = Exception.class)` (khớp `F-09`).
   - Không thêm/đổi route HTTP nào → **giữ nguyên 198 routes** trong `RouteContractTests` (`http-63ff61a.txt`). Không thêm DTO/record mới (thuần `JsonNode`).

---

## 4. Thiết kế Chi tiết — Frontend (`FE-NV2`, `klkt-accouting-web-v2`)

1. **Màn Duyệt chứng từ (`src/views/portal/VoucherReviews.vue` — `F-07`)**:
   - Bảng danh sách bổ sung 2 cột **Số chứng từ** (`row.voucher_number || 'Chưa cấp'`) và **STT ghi sổ** (`row.stt_gs != null ? row.stt_gs : 'Chưa cấp'`).
   - Phần chi tiết đầu phiếu hiển thị rõ:
     - `Số chứng từ: {{ detail.voucher_number || (detail.signing_required && detail.state === 'approved' && !detail.signed_by ? 'Chờ ký cấp hai' : 'Chưa cấp (cấp khi duyệt)') }}`
     - `STT ghi sổ: {{ detail.stt_gs != null ? detail.stt_gs : 'Chưa cấp (cấp khi ghi sổ)' }}`
     - Giữ nguyên liên kết `Xem hạch toán {{ detail.header_id }}` bằng `detail.header_id` (`HDR_ID` ổn định).
   - Sau `decide(action)` thành công, tự `load()` lại và hiển thị thông báo phòng vệ **`if (this.$message && this.$message.success)`** (`F-07`) khi có số/STT vừa cấp.

2. **Màn Chứng từ nháp (`src/views/portal/Drafts.vue` — `F-06`, `F-08`, `F-09`)**:
   - **Xóa triệt để trường số từ client (`F-06`)**: ngoài vòng lặp từng dòng, xóa rõ `['voucherNumber', 'voucher_number', 'bookNumber', 'stt_gs', 'header_id']` ở **cả cấp `payload` lẫn `payload.header`** trước khi gửi `POST /portal/voucher-reviews`.
   - **Tải `reviewMeta` an toàn chống race-condition & lỗi (`F-06`)**:
     - Chỉ tải `reviewMeta` từ `GET /portal/voucher-reviews` khi mở nháp đã lưu (`draft.version > 0` hoặc mở từ `$route.query.id`); không gọi thừa khi vào màn lập phiếu mới tinh.
     - Luôn đặt lại `this.reviewMeta = null` trong `fresh()`, `startNew()` và `clearCatalogs()`.
     - Gọi với `{ localErrors: true, preserveEditor: true }`, bắt và bỏ qua lỗi im lặng (giữ `reviewMeta = null`, không gán `this.error` làm cản trở lưu nháp), và kiểm tra `this.draft && this.draft.id === draftId && this.sameContext()` trước khi gán `this.reviewMeta`.
   - **Tùy chọn `Hiện số chứng từ` (`data.header.hienSoChungTu` — `F-09`)**: chỉ điều khiển hiển thị số chứng từ trên đầu phiếu/xem-in; khi tắt hiển thị ghi chú ngắn `"Đang ẩn khi xem/in (số vẫn do hệ thống cấp tự động)"` *(không dùng ký tự em-dash `—`)*.
   - Tuân thủ nghiêm ràng buộc kiểm thử tĩnh `tests/unit/portal-style.spec.js:44` & `tests/unit/components/ProductWave4.spec.js:226` (`tb-tabbar` trên `Drafts.vue` — `F-08`).

3. **Màn Mua hàng nhập kho (`src/views/purchases/index.vue` & `src/views/purchases/ReceiptForm.vue` — `F-07`)**:
   - Trong `src/views/purchases/index.vue`:
     - Bảng `docs`: cột **Số chứng từ** hiển thị `d.voucher_number || 'Chưa cấp'` (vẫn bấm `openDoc(d.id)` bằng `d.id` ổn định), bổ sung cột **STT ghi sổ** hiển thị `d.stt_gs != null ? d.stt_gs : 'Chưa cấp'`.
     - Ô tìm kiếm `visible` lọc được theo cả `d.voucher_number` lẫn `d.code`.
     - Bảng `entries`, `stock`, `payables`: hiển thị `voucher_number || code`; cột Thanh toán hiển thị `item.voucher_number || item.header_id` kèm `item.stt_gs` (nếu có).
   - Trong `src/views/purchases/ReceiptForm.vue` (`F-07`):
     - Đổi `<h2>` dòng 8 thành **`<h2>{{ doc ? (doc.voucher_number || 'Phiếu nhập kho (chưa cấp số)') : 'Lập phiếu nhập kho' }}</h2>`** (không hiện `doc.code` dạng `'PN-1'` gây mâu thuẫn trên phiếu nháp/chờ duyệt!).
     - Dải định danh đầu phiếu hiển thị rõ: `Số chứng từ: {{ doc && doc.voucher_number ? doc.voucher_number : 'Chưa cấp (cấp khi duyệt)' }}` và `STT ghi sổ: {{ doc && doc.stt_gs != null ? doc.stt_gs : 'Chưa cấp (cấp khi ghi sổ)' }}`.
   - Không sửa `src/views/purchases/purchase.scss` bằng màu/gradient cấm của `tests/unit/portal-style.spec.js:41`.

4. **Sổ chứng từ (`PortalTable.vue` / `catalog.js`)**:
   - Giữ nguyên cấu trúc cột `code` và `book_number` lấy trực tiếp từ `tblchungtu_hdr.kyhieu_ct` và `tblchungtu_hdr.stt_gs` (tương thích 100% `portal.cjs`).

---

## 5. Tiêu chí Nghiệm thu (Acceptance Criteria — Khớp 100% §2 & §7 Đợt 2)

| Mã AC | Phạm vi | Điều kiện đạt bắt buộc |
|---|---|---|
| **AC-NUM-01** | BE | **Tách dãy số chứng từ theo `(mst, year, kind)`**: 2 MST khác nhau, 2 năm tài chính khác nhau, và 2 loại phiếu khác nhau (`PT` vs `PC` vs `PN` vs `TS+`...) đều có bộ đếm độc lập bắt đầu đúng sau `MAX` lịch sử (`PC26-1`, `PC26-2`...). |
| **AC-NUM-02** | BE | **Dùng chung dãy xuyên 2 luồng `PN` & xuyên mọi luồng `BOOK_STT`**: 1 phiếu `phieunhapvattucongcu` (luồng chung) và 1 phiếu `purchase.receipt` (luồng mua hàng) duyệt trong cùng `(mst, year)` nhận `PN26-1` và `PN26-2` liên tiếp không trùng; khi ghi sổ (kể cả `purchase.pay`) nhận `stt_gs = 1, 2, 3` tăng dần dùng chung trên cả `tblchungtu_hdr.stt_gs` lẫn `tblgiaodich_taikhoan.stt_gs`. |
| **AC-NUM-03** | BE | **Nháp & Hủy nháp**: Lưu nháp, gửi duyệt, trả lại, và hủy/xóa nháp đều giữ `voucher_number = null`, `stt_gs = null` và **không làm nhảy bộ đếm**. |
| **AC-NUM-04** | BE | **Ký cấp hai (Pro `signing_required = true`)**: Bước `approve` chưa cấp số; bước `sign` (hoàn tất phê duyệt) mới cấp `voucher_number`; bước `post` giữ nguyên `voucher_number` và cấp `stt_gs`. |
| **AC-NUM-05** | BE | **Ghi sổ lỗi rồi thử lại**: Phiếu đã duyệt nhận `voucher_number`; khi `post` lỗi và rollback thì `voucher_number` vẫn giữ nguyên và `BOOK_STT` **không bị tiêu thụ**; lần ghi sổ thành công kế tiếp mới cấp `stt_gs`. |
| **AC-NUM-06** | BE Concurrency & Retry | **Đồng thời & Idempotency**: 2 thread/session song song cùng duyệt 2 phiếu khác nhau (hoặc cùng ghi sổ 2 phiếu khác nhau, hoặc gọi đồng thời cùng `source_id` qua double-checked lock) không trùng, không deadlock; gửi lại yêu cầu `approve` / `sign` / `post` / `APPROVE` / `POST` / `pay` sau khi thành công trả đúng kết quả cũ, không cấp số thứ hai. |
| **AC-NUM-07** | BE Security & Immutability | **Cấm tái sử dụng & Cấm đánh lại số (kể cả Admin) → HTTP `409`**: Mọi `UPDATE` thay đổi `kyhieu_ct`, `stt_gs`, `id`, hoặc `mst` trên `tblchungtu_hdr` (cả kỳ mở lẫn kỳ khóa, bởi bất kỳ user nào kể cả Admin) bị chặn bằng `ERRCODE = 'TBLCK'` và trả **HTTP `409 Conflict`** kèm `$.message` tiếng Việt qua cả `VoucherErrors`, `PurchaseController` và `GlobalExceptionHandler`; `voucher_review` & `purchase.receipt` cấm đổi số sau khi đã cấp; `voucher_number_registry` append-only (`REVOKE UPDATE, DELETE` trong `BEGIN..COMMIT`). |
| **AC-NUM-08** | BE | **Nhập lùi ngày & Bảo toàn lịch sử (kể cả `TS+`)**: Phiếu nhập lùi ngày trong kỳ còn mở nhận `stt_gs` theo lần ghi sổ thành công; dữ liệu lịch sử (kể cả trùng `kyhieu_ct` năm cũ như `PT23` / `PT25-11`) giữ nguyên 100% số, STT và `HDR_ID`; bộ đếm khởi tạo tiếp sau `MAX` lịch sử bằng so khớp literal (test rõ cả `PC25-12` → `PC25-13` và `TS+25-3` → `TS+25-4`, và phiếu `APPROVED` lịch sử không hiện số giả `'PN-N'` rồi đổi số). |
| **AC-NUM-09** | FE | `VoucherReviews.vue`, `Drafts.vue`, `purchases/index.vue`, `ReceiptForm.vue` hiển thị chính xác `voucher_number` & `stt_gs` thật từ API (hoặc `Chưa cấp` / `'Phiếu nhập kho (chưa cấp số)'`), xóa trường số ở cả `payload` & `payload.header` & dòng, tải `reviewMeta` an toàn không gây lỗi/race, `Hiện số chứng từ` chỉ điều khiển hiển thị, link truy chứng từ giữ nguyên `header_id` / `id`. |
| **AC-ARCH** | BE + FE Gates | BE (JDK 17): `ArchitectureCheck --base` & `--all` = 0 vi phạm, `test_architecture.py` PASS, `RouteContractTests` (198 routes) PASS, `VoucherNumberingTests` (gồm MockMvc/unit `TBLCK` → 409 cho `VoucherErrors` & `PurchaseController`) PASS, `VoucherNumberingDatabaseTests` trên DB test cô lập (`trustbook_test`/`trustbook_agent_test`, KHÔNG chạm `qn_acc`) xác nhận `Tests run > 0, Skipped = 0` (hoặc ghi rõ `UNVERIFIED` nếu không có DB test cô lập), `mvn -DskipTests package` PASS. FE: `eslint --no-ignore --max-warnings 0` 0 lỗi/cảnh báo, `test:unit` (gồm `VoucherDrafts`, `VoucherNumbering`, `portal-style`, `ProductWave4` & toàn bộ suite cũ) PASS, `build:prod` PASS. |

---

## 6. An toàn, Bảo mật & Quay lui (Rollback — `F-03`)

- **Tenant isolation**: Mọi bộ đếm và bảng đăng ký khóa chặt theo `(mst, year, ...)`, lấy `mst` duy nhất từ phiên server; `period_number_guard` cấm đổi `mst` của chứng từ đã ghi sổ.
- **Quyền DB tối thiểu**: `REVOKE EXECUTE ... FROM PUBLIC` cho 3 hàm mới + `GRANT EXECUTE` tường minh cho `:"app_role"`; `REVOKE UPDATE, DELETE` trên `portal_v2.voucher_number_registry` và `REVOKE DELETE` trên `portal_v2.voucher_counter` đặt bên trong khối `BEGIN; ... COMMIT;` của `grants.sql`.
- **Quay lui đầy đủ (`src/main/resources/db/rollback/portal-voucher-numbering-v1-rollback.sql` — `F-03`)**:
  - Cung cấp sẵn tệp rollback idempotent (theo đúng mẫu `src/main/resources/db/rollback/product-v4-rollback.sql`) thực hiện trong 1 transaction `BEGIN; ... COMMIT;`:
    1. `DROP TRIGGER IF EXISTS period_number_guard ON public.tblchungtu_hdr;`, `review_number_guard ON portal_v2.voucher_review;`, `receipt_number_guard ON purchase.receipt;`.
    2. `CREATE OR REPLACE FUNCTION` khôi phục nguyên bản mốc `22cc2d91` cho **đủ cả 5 hàm**: `portal_v2.post_voucher`, `purchase.post_receipt`, `purchase.change_receipt`, `purchase.workspace`, `purchase.pay`.
    3. Sau đó chạy lại `portal-review-v1.sql` và `purchase-api-v1.sql` bản `22cc2d91` + `grants.sql` và revert commit BE/FE.
  - Không xóa dữ liệu đã ghi sổ hay 2 bảng `voucher_counter`/`voucher_number_registry`; mọi bản ghi đã ghi sổ trước/sau B2 vẫn giữ nguyên `HDR_ID`, `kyhieu_ct`, `stt_gs` đọc lại và đối chiếu bình thường.
  - Khi nâng cấp DB đang chạy bằng `apply-migrations.py`, chạy trong cửa sổ bảo trì và không chạy lẻ `uat-workflow.sql` / `purchase-ledger.sql` tách khỏi `portal-voucher-numbering-v1.sql`.
