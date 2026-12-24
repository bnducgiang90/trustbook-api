# SPEC-B3-VOUCHER-DATA — Đợt B3 (`FEAT-VOUCHER-DATA-01`: `BE-NV3` + `FE-NV3`)

| Thuộc tính | Giá trị |
|---|---|
| **Feature ID** | `FEAT-VOUCHER-DATA-01` (`BE-NV3` + `FE-NV3`) |
| **Phiên bản tài liệu** | `Rev 2` (`APPROVED — Human Gate 1: 2026-12-14 15:09 +07:00`) |
| **Ngày lập / cập nhật** | 2026-12-14 (`Asia/Bangkok`, `+07:00`) |
| **Căn cứ nghiệp vụ** | Mục 3, Mục 4, Mục 7 (Đợt 3) và Mục 10.3 (`BE-NV3`) của `klktaccouting-v2/docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md`; `klktaccouting-v2/docs/v2-ux-nhap-lieu.md` |
| **Target Repos & Base Commits** | BE `klktaccouting-v2` (`feature/trustbook-commerce` @ `46236f576405376a307f37b7cec8cc18e9fd632c`) · FE `klkt-accouting-web-v2` (`feature/trustbook-commerce` @ `264e581df8e75950612bf80fa8cac3cdab07f1e4`) |
| **Risk Tier** | **High** (Chạm DDL bổ sung trên bảng đối tác/chứng từ/xuất vật tư, procedure `lookup_accounts_v1`/`read_view_v1`/`work_save_v1`/`review_submit_v1`/`post_voucher`, validate nghiệp vụ server-side, tách giá vốn/giá bán và tương thích ngược nháp v1/v2) |
| **Lịch sử rà soát** | Rev 2 đóng toàn bộ 10/10 phát hiện từ `DESIGN-REVIEW-B3-R1.md` (`F-01`..`F-10`: 3 Blocker, 4 Major, 2 Minor, 1 Nit) |
| **Trạng thái Gate** | **`APPROVED` tại Human Gate 1 (PO duyệt 14/12/2026 15:09 +07:00; Design Review R2/2 `approved` bởi Antigravity `qn-21`, đã gộp lưu ý `N-01`)** |

---

## 1. Mục tiêu & Phạm vi

Hoàn thiện **Phần B của Đợt 3** (tiếp nối Phần A thuần FE đã nghiệm thu tại `598821dc`), bổ sung đầy đủ lớp dữ liệu, hợp đồng API và kiểm soát phía server cho nhập liệu chứng từ & danh mục theo Mục 3 và Mục 4 đặc tả gốc:

1. **`email` trên danh mục đối tác & đầu phiếu chứng từ**:
   - Bổ sung cột `email` (additive, nullable) trên `public.tbldmkhachhang`, `public.tbldmnhacungcap` và `public.tblchungtu_hdr`.
   - View `/api/portal/partners` (`PARTNERS`) trả về `email`; màn danh mục Khách hàng & Nhà cung cấp cho phép nhập/sửa `email` và lưu bền vững qua `POST /api/dm/upsert` (mà **không** sửa procedure legacy `public.sp_cate_upsert`).
   - Khi ghi sổ (`post_voucher`), lưu snapshot `email` tại thời điểm giao dịch vào `public.tblchungtu_hdr.email`.
2. **Nhiều cặp `(Số TK – Ngân hàng)` theo MST đối tác dùng chung KH/NCC**:
   - Bảng mới `portal_v2.partner_bank_account` khóa chính `(mst, partner_tax_code, account_number)` trong phạm vi đơn vị đang làm việc (`mst`), giới hạn độ dài `account_number <= 50` và `bank_name <= 150` khớp chính xác với `public.tblchungtu_hdr` (`so_tknh varchar(50)`, `ngan_hang varchar(150)`).
   - View mới `PortalView.PARTNER_BANKS` (`GET /api/portal/partner_banks`, hỗ trợ `?ref=<partner_mst>` và `?search=...`, không thêm Spring route mới nên giữ nguyên 100% hợp đồng 198 routes của `RouteContractTests` và 202 routes/jobs của `tools/route_trace.py`). Hợp nhất và khử trùng dữ liệu từ `portal_v2.partner_bank_account` và các cặp legacy `(tai_khoan, ngan_hang)` trong `tbldmkhachhang` / `tbldmnhacungcap`, dùng chung cho đối tác vừa mua vừa bán.
   - Tự động lưu (upsert) cặp `(soTaiKhoan, nganHang)` theo `(mst, maSoThue)` khi lưu nháp (`work_save_v1` sau khi xác nhận ghi thành công không xung đột 409), gửi duyệt (`review_submit_v1`), ghi sổ (`post_voucher`), hoặc cập nhật danh mục đối tác (`POST /api/dm/upsert` kèm mảng `bank_accounts` tùy chọn). Chứng từ đã ghi sổ giữ nguyên snapshot `so_tknh`/`ngan_hang` trên `tblchungtu_hdr`.
   - FE `Drafts.vue` biến ô `Số tài khoản` thành ô tra cứu `F2`/icon (`partnerBanks` lọc theo `data.header.maSoThue`, trả `[]` nếu đối tác có MST nhưng chưa có TK đã lưu — tuyệt đối không rò TK của đối tác khác), chọn 1 cặp sẽ tự điền cả `Số tài khoản` và `Ngân hàng`, đồng thời vẫn cho nhập tay cặp mới và lưu tự động khi lưu nháp/gửi duyệt.
3. **Cờ `requires_detail` & `detail_source` trên `/api/dm/accounts` + Kiểm soát server**:
   - Hàm dùng chung `portal_v2.account_detail_source(p_mst, p_account)` phản ánh đúng cấu hình danh mục thực tế của từng đơn vị (`tbldmtaikhoan.chitiet_doituong` cho `131`/`331`, và `EXISTS` dòng hoạt động trong `tbldmtaikhoan_chitiet`).
   - `GET /api/dm/accounts` (`portal_v2.lookup_accounts_v1`) trả thêm `requires_detail` (boolean) và `detail_source` (`'customer' | 'supplier' | 'account_detail' | null`), giữ nguyên toàn bộ 6 cột hiện có.
   - FE dùng `requires_detail` & `detail_source` trực tiếp ngay khi chọn TK (không gọi thừa `/dm/accounts/details` cho TK không yêu cầu chi tiết; tự động nhảy qua ô chi tiết khi nhấn `Enter`, và focus vào ô chi tiết khi `requires_detail = true`).
   - BE (`review_submit_v1` và `post_voucher`) bắt buộc có mã chi tiết hợp lệ thuộc danh mục của đúng đơn vị `mst` khi `account_detail_source(...) IS NOT NULL`, trả `SQLSTATE 'V0400'` nêu rõ số dòng, bên Nợ/Có và số hiệu tài khoản.
4. **Kiểm soát phía server cho phương thức thanh toán tiền mặt & tổ hợp kho–nhóm–vật tư**:
   - `VoucherService.validate()`, `review_submit_v1` và `post_voucher`: với `phieuthutienmat` và `phieuchitienmat`, từ chối (HTTP `400` / `V0400`) nếu `header.hinhThucTT` khác rỗng và khác `'TM'` / `'Tiền mặt'`; khi ghi sổ chuẩn hóa `tblchungtu_hdr.hinhthuctt = 'TM'`.
   - `review_submit_v1` và `post_voucher`: với mọi dòng `stockIn` / `stockOut`, kiểm tra tổ hợp `(mst, sohieutk nếu có, ma_kho, ma_nhom, ma_vattu)` tồn tại và hoạt động (`trang_thai = 1`, đồng bộ quy tắc `nam` 1:1 với FE `yearItems()`) trong `public.tbldmvattu_hanghoa` và không bị khóa theo đúng `(mst, sohieutk, ma_kho)` trong `tbldmkhohang`. Ghi nhận đầy đủ `tk_no_ma_nhom` / `tk_co_ma_nhom` vào `tblchungtu_dtl_nhapvattu`, `tblchungtu_dtl_xuatvattu` và `tblgiaodich_vattu`. Hỗ trợ nháp cũ thiếu `maNhom` bằng cách chỉ tự suy luận khi duy nhất 1 nhóm khớp; nếu trùng mã ở nhiều nhóm thì trả `V0400` yêu cầu chọn rõ nhóm.
5. **Tách `don_gia_ban` / `thanh_tien_ban` khỏi giá vốn xuất kho (`don_gia` / `thanh_tien`)**:
   - Bổ sung cột `don_gia_ban numeric`, `thanh_tien_ban numeric` (nullable) vào `public.tblchungtu_dtl_xuatvattu`.
   - Trên FE `stockOut`: tách rõ **Đơn giá vốn (`donGiaVon`) / Thành tiền vốn (`thanhTien`)** và **Đơn giá bán (`donGiaBan`) / Thành tiền bán (`thanhTienBan`)**.
   - Trên BE `post_voucher`: tách riêng câu lệnh `INSERT` cho `tblchungtu_dtl_nhapvattu` và `tblchungtu_dtl_xuatvattu`; ghi giá vốn vào `tblchungtu_dtl_xuatvattu.(don_gia, thanh_tien)` và `tblgiaodich_vattu.(don_gia, thanh_tien)`; ghi giá bán vào `tblchungtu_dtl_xuatvattu.(don_gia_ban, thanh_tien_ban)` (quy đổi VND theo `rate` nếu là ngoại tệ). Giá vốn **tuyệt đối không** được dùng để tự điền `invoiceOut.tienHang`; chỉ `thanhTienBan` (khi có) mới được dùng làm nguồn gợi ý tiền hàng bán ra (kèm tính lại `tienThue`/`tongTien` và `33311`).
   - Tương thích ngược 100% khi mở và ghi sổ nháp v1/v2 cũ (`schemaVersion` rỗng hoặc `< 3`).

### Ngoài phạm vi Đợt B3 (giữ nguyên cho B4 & B5)
- Danh mục DB `Hàng hóa chịu thuế`, phân bổ N:N nhiều phiếu ↔ nhiều hóa đơn, làm tròn phần dư lớn nhất theo nhóm thuế suất (`B4 — FEAT-INVOICE-TAX-01`).
- Bán hàng chờ phát hành hóa đơn, tách `posting_status` / `invoice_status`, cảnh báo hạn lập HĐ, bổ sung HĐ sau khóa kỳ (`B5 — FEAT-EINV-PENDING-01`, chờ 2 đầu vào từ Kế toán trưởng).
- Không sửa luồng mua hàng riêng (`purchase.*`) ngoài việc giữ nguyên 100% tương thích.

---

## 2. Thiết kế Cơ sở dữ liệu & Migration (`BE-NV3`)

### 2.1. Migration mới: `src/main/resources/db/portal-voucher-data-v1.sql`
- **Vị trí trong `deploy/render/apply-migrations.py` (`ORDER`)**: đặt **ngay sau `product-v5`** và **ngay trước `portal-voucher-numbering-v1`**, đảm bảo mọi bảng/cột/hàm mới đã tồn tại trước khi `portal-voucher-numbering-v1.sql`, `portal-read-v1.sql`, `portal-work-v1.sql`, `portal-review-v1.sql`, `portal-lookup-v1.sql` và `grants.sql` chạy (kể cả khi chạy lặp 2 lần trên DB mới hoặc DB nâng cấp).
- Toàn bộ file chạy trong `BEGIN; ... COMMIT;`, idempotent 100%.

#### 2.1.1. Cột bổ sung (Additive, Nullable — không phá BE cũ)
```sql
ALTER TABLE public.tbldmkhachhang
  ADD COLUMN IF NOT EXISTS email varchar(254);

ALTER TABLE public.tbldmnhacungcap
  ADD COLUMN IF NOT EXISTS email varchar(254);

ALTER TABLE public.tblchungtu_hdr
  ADD COLUMN IF NOT EXISTS email varchar(254);

ALTER TABLE public.tblchungtu_dtl_xuatvattu
  ADD COLUMN IF NOT EXISTS don_gia_ban numeric,
  ADD COLUMN IF NOT EXISTS thanh_tien_ban numeric;
```
> `don_gia_ban` và `thanh_tien_ban` dùng kiểu `numeric` đồng nhất với `don_gia`/`thanh_tien` hiện hành trên `tblchungtu_dtl_xuatvattu`, bảo toàn độ chính xác tuyệt đối cho cả VND lẫn ngoại tệ.

#### 2.1.2. Bảng `portal_v2.partner_bank_account` *(đóng `F-03`)*
```sql
CREATE TABLE IF NOT EXISTS portal_v2.partner_bank_account (
  mst text NOT NULL,
  partner_tax_code text NOT NULL,
  account_number text NOT NULL,
  bank_name text NOT NULL DEFAULT '',
  is_default boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (mst, partner_tax_code, account_number),
  CHECK (btrim(mst) <> ''),
  CHECK (btrim(partner_tax_code) <> ''),
  CHECK (btrim(account_number) <> '' AND char_length(account_number) <= 50),
  CHECK (char_length(bank_name) <= 150)
);

CREATE INDEX IF NOT EXISTS partner_bank_account_mst_partner_idx
  ON portal_v2.partner_bank_account (mst, partner_tax_code, is_default DESC, updated_at DESC);
```
- **Ràng buộc độ dài đồng nhất với `public.tblchungtu_hdr`** (`F-03`): `account_number <= 50` khớp `tblchungtu_hdr.so_tknh varchar(50)`, `bank_name <= 150` khớp `tblchungtu_hdr.ngan_hang varchar(150)` — triệt tiêu hoàn toàn nguy cơ lỗi `22001` (`string_data_right_truncation`) khi ghi sổ.
- **Cách ly tenant**: Khóa chính bắt đầu bằng `mst`; mọi truy vấn đọc/ghi đều ràng buộc `mst` từ ngữ cảnh phiên đã xác thực phía server.
- **Dùng chung KH/NCC**: Khóa theo `partner_tax_code` (`mst_kh_ncc`), không tách riêng theo `customer_id`/`supplier_id`, nên đối tác vừa là KH vừa là NCC tự động dùng chung toàn bộ cặp `(account_number, bank_name)`.
- **Tính bất biến của chứng từ đã ghi**: Chứng từ đã ghi lưu snapshot `so_tknh` và `ngan_hang` trực tiếp trên `public.tblchungtu_hdr`; chỉnh sửa/xóa dòng trên `portal_v2.partner_bank_account` không bao giờ làm thay đổi chứng từ đã ghi sổ.

#### 2.1.3. Hàm & Procedure hỗ trợ dùng chung
1. **`portal_v2.account_detail_source(p_mst text, p_account text) RETURNS text`** (`LANGUAGE sql STABLE`):
   ```sql
   SELECT CASE
     WHEN a.sohieutk IS NULL THEN NULL
     WHEN coalesce(a.chitiet_doituong, 0) = 1 AND left(a.sohieutk, 3) = '131' THEN 'customer'
     WHEN coalesce(a.chitiet_doituong, 0) = 1 AND left(a.sohieutk, 3) = '331' THEN 'supplier'
     WHEN EXISTS (
       SELECT 1 FROM public.tbldmtaikhoan_chitiet d
       WHERE d.mst = a.mst AND d.sohieutk = a.sohieutk AND coalesce(d.trang_thai, 1) = 1
     ) THEN 'account_detail'
     ELSE NULL
   END
   FROM public.tbldmtaikhoan a
   WHERE a.mst = p_mst AND a.sohieutk = p_account AND a.trang_thai = 1
   LIMIT 1;
   ```
   - `co_chitiet = 1` đánh dấu TK tổng hợp có TK con (`111`, `112`, `511`, `642`), không phải chi tiết đối tượng.
   - `131`/`331` có `chitiet_doituong = 1` ở cả đơn vị legacy (`9900000009`) lẫn đơn vị seed TT99 (`1111111111-111`), tra từ `tbldmkhachhang`/`tbldmnhacungcap`.
   - Các tài khoản như `1121`, `151`, `2411`, `3411`, `5113` yêu cầu chi tiết khi và chỉ khi đơn vị đã khai báo ít nhất 1 mã chi tiết đang hoạt động (`coalesce(trang_thai, 1) = 1`) trong `tbldmtaikhoan_chitiet`.
   - Các fixture test B2 (`VoucherNumberingDatabaseTests` chèn `331` với `chitiet_doituong = NULL` và không có `tbldmtaikhoan_chitiet`) tương thích ngược 100%.

2. **`portal_v2.upsert_partner_bank_account(p_mst text, p_partner_tax text, p_account text, p_bank text, p_default boolean DEFAULT false) RETURNS void`** (`LANGUAGE plpgsql`, *đóng `F-03`*):
   - Cắt khoảng trắng (`btrim`) cả 4 chuỗi; nếu `p_mst`, `p_partner_tax` hoặc `p_account` rỗng → `RETURN` (no-op).
   - Nếu `char_length(v_account) > 50` hoặc `char_length(v_bank) > 150`:
     `RAISE EXCEPTION 'Số tài khoản tối đa 50 ký tự, tên ngân hàng tối đa 150 ký tự.' USING ERRCODE = 'V0400';`
   - Nếu `coalesce(p_default, false) = true`, đặt `is_default = false` cho các dòng khác cùng `(mst, partner_tax_code)`.
   - `INSERT ... ON CONFLICT (mst, partner_tax_code, account_number) DO UPDATE SET bank_name = CASE WHEN nullif(btrim(EXCLUDED.bank_name),'') IS NOT NULL THEN btrim(EXCLUDED.bank_name) ELSE portal_v2.partner_bank_account.bank_name END, is_default = CASE WHEN EXCLUDED.is_default THEN true ELSE portal_v2.partner_bank_account.is_default END, updated_at = now();`

3. **`portal_v2.partner_profile_sync_v1(in p_params text, inout p_result refcursor)`** (`LANGUAGE plpgsql`, *đóng `F-03`, `F-05`*):
   - Đầu vào JSON `p_params` (mọi trường scope do `CateService` gắn từ phiên server, client không thể ghi đè):
     - `mst` (bắt buộc), `table_code` (`'tbldmkhachhang'` hoặc `'tbldmnhacungcap'`), `id` (bắt buộc khi `has_email = true`), `mst_kh_ncc` (tùy chọn), `has_email` (boolean), `email` (string/null), `tai_khoan` (string/null), `ngan_hang` (string/null), `sync_banks` (boolean — `true` khi client gửi rõ mảng `bank_accounts`), `bank_accounts` (mảng tùy chọn `{code, name, is_default}`).
   - Hành vi:
     - Kiểm tra `v_mst := nullif(btrim(p->>'mst'), '')` và `table_code IN ('tbldmkhachhang', 'tbldmnhacungcap')`; nếu sai → `RAISE SQLSTATE 'V0400'`.
     - Nếu `coalesce((p->>'has_email')::boolean, false)`:
       - Yêu cầu `v_id := nullif(btrim(p->>'id'), '')` khác rỗng (nếu rỗng → `RAISE SQLSTATE 'V0400' USING MESSAGE = 'Thiếu mã định danh đối tác để cập nhật email.'`).
       - Chuẩn hóa `v_email := nullif(btrim(p->>'email'), '')`. Nếu `v_email IS NOT NULL` và (`char_length(v_email) > 254` hoặc `v_email !~ '^[^\s@]+@[^\s@]+\.[^\s@]+$'`) → `RAISE SQLSTATE 'V0400' USING MESSAGE = 'Email đối tác không hợp lệ.'`.
       - Cập nhật cột `email` trên đúng bảng (`tbldmkhachhang` hoặc `tbldmnhacungcap`) với `WHERE mst = v_mst AND id = v_id`.
     - Nếu `v_partner_tax := nullif(btrim(p->>'mst_kh_ncc'), '')` không rỗng:
       - `v_primary_acc := nullif(btrim(p->>'tai_khoan'), '')`, `v_primary_bank := coalesce(btrim(p->>'ngan_hang'), '')`.
       - Nếu `coalesce((p->>'sync_banks')::boolean, false)` và `jsonb_typeof(p->'bank_accounts') = 'array'`:
         - Xóa các dòng trong `portal_v2.partner_bank_account` thuộc `(v_mst, v_partner_tax)` có `account_number` không nằm trong tập mã hợp lệ của `bank_accounts` VÀ khác `coalesce(v_primary_acc, '')`.
         - Upsert từng phần tử hợp lệ (`code` khác rỗng, kiểm tra độ dài ≤ 50 / ≤ 150 trong `upsert_partner_bank_account`).
       - Upsert cặp chính `(v_primary_acc, v_primary_bank)` (nếu `v_primary_acc` khác rỗng) vào `portal_v2.partner_bank_account` (đặt `is_default = true` nếu đối tác chưa có dòng nào `is_default = true`).
     - Mở cursor `p_result` trả `SELECT true AS ok`.

#### 2.1.4. Quyền truy cập (`REVOKE` & `grants.sql`) *(đóng `F-08`)*
- Cuối `portal-voucher-data-v1.sql`:
  ```sql
  REVOKE EXECUTE ON FUNCTION portal_v2.account_detail_source(text, text),
      portal_v2.upsert_partner_bank_account(text, text, text, text, boolean) FROM PUBLIC;
  REVOKE EXECUTE ON PROCEDURE portal_v2.partner_profile_sync_v1(text, refcursor) FROM PUBLIC;
  ```
- Trong `src/main/resources/db/grants.sql` — **đặt bên trong duy nhất khối `BEGIN; ... COMMIT;`** (ngay sau dòng `GRANT EXECUTE ON FUNCTION portal_v2.voucher_kind_code...` tại dòng 23 để bảo đảm cấp quyền nguyên tử và giữ nguyên kiểm tra `grants.substring(BEGIN;, COMMIT;)` trong `VoucherNumberingTests.java`):
  - `GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA portal_v2, ...` đã bao phủ bảng mới `portal_v2.partner_bank_account`.
  - Bổ sung bên trong `BEGIN; ... COMMIT;`:
    ```sql
    GRANT EXECUTE ON FUNCTION portal_v2.account_detail_source(text, text),
        portal_v2.upsert_partner_bank_account(text, text, text, text, boolean) TO :"app_role";
    GRANT EXECUTE ON PROCEDURE portal_v2.partner_profile_sync_v1(text, refcursor) TO :"app_role";
    ```

### 2.2. Cập nhật 5 Procedure / Function hiện có *(đóng `F-01`, `F-02`, `F-03`, `F-04`, `F-06`)*

| File SQL | Procedure / Function | Thay đổi chi tiết |
|---|---|---|
| `portal-lookup-v1.sql` | `portal_v2.lookup_accounts_v1` | Giữ nguyên 6 cột cũ (`sohieutk, ten_tk, sohieutk_cha, trang_thai, du_no_dau_ky, du_co_dau_ky`), bổ sung 2 cột: `portal_v2.account_detail_source(a.mst, a.sohieutk) IS NOT NULL AS requires_detail` và `portal_v2.account_detail_source(a.mst, a.sohieutk) AS detail_source`. |
| `portal-read-v1.sql` | `portal_v2.read_view_v1` | **1) View `PARTNERS`** *(đóng `F-04`)*:<br>- Bổ sung `coalesce(nullif(btrim(c.email),''), nullif(btrim(v.email),'')) AS email`.<br>- Gắn `LEFT JOIN LATERAL (SELECT b.account_number, b.bank_name FROM portal_v2.partner_bank_account b WHERE b.mst = coalesce(c.mst, v.mst) AND b.partner_tax_code = coalesce(c.mst_kh_ncc, v.mst_kh_ncc) ORDER BY b.is_default DESC, b.updated_at DESC, b.account_number ASC LIMIT 1) pb ON true` (KHÔNG tham chiếu `s.mst` ngoài phạm vi FROM!).<br>- Chọn cặp `(bank_account, bank)` **nguyên tử từ đúng 1 nguồn thắng** (không ghép chéo số TK của `c` với tên NH của `v`/`pb`):<br>`CASE WHEN nullif(btrim(c.tai_khoan),'') IS NOT NULL THEN btrim(c.tai_khoan) WHEN nullif(btrim(v.tai_khoan),'') IS NOT NULL THEN btrim(v.tai_khoan) ELSE pb.account_number END AS bank_account` và<br>`CASE WHEN nullif(btrim(c.tai_khoan),'') IS NOT NULL THEN coalesce(nullif(btrim(c.ngan_hang),''), '') WHEN nullif(btrim(v.tai_khoan),'') IS NOT NULL THEN coalesce(nullif(btrim(v.ngan_hang),''), '') ELSE pb.bank_name END AS bank`.<br>**2) Nhánh mới `WHEN 'PARTNER_BANKS'`** *(đóng `F-04`)*:<br>- Hợp nhất 3 nguồn với thứ tự ưu tiên rõ ràng (`1 = portal_v2.partner_bank_account`, `2 = public.tbldmkhachhang` với `coalesce(trang_thai,1)=1`, `3 = public.tbldmnhacungcap` với `coalesce(trang_thai,1)=1`), mọi nhánh đều lọc `mst = s.mst`, `nullif(btrim(partner),'') IS NOT NULL`, `nullif(btrim(code),'') IS NOT NULL`, và lọc ngoài `(s.ref = '' OR partner = btrim(s.ref))`.<br>- Khử trùng bằng `SELECT DISTINCT ON (partner, code) partner, code, name, is_default FROM (...) u ORDER BY partner, code, priority ASC, is_default DESC, (nullif(name,'') IS NULL) ASC, updated_at DESC NULLS LAST`.<br>- Trả về các cột: `partner, code, name, is_default::text AS is_default` (ép kiểu `::text` tường minh để khớp 100% chuỗi `'true'`/`'false'` với hợp đồng JSON §4.3 & FE §5); `sort_sql := 'partner, is_default desc, code'`. |
| `portal-work-v1.sql` | `portal_v2.work_save_v1` | *(Đóng `F-01`)* **Không** dùng `IF FOUND` sau `OPEN cursor`! Thay bằng:<br>1) Khai báo biến `v_id text; v_title text; v_date text; v_payload text; v_version integer;`.<br>2) Thực thi `WITH input(...), inserted(...), updated(...) SELECT item_id::text, title, work_date::text, details::text, version INTO v_id, v_title, v_date, v_payload, v_version FROM (SELECT * FROM inserted UNION ALL SELECT * FROM updated) saved;`.<br>3) `IF FOUND THEN`: nếu `p->>'category' = 'vouchers'` và độ dài `soTaiKhoan <= 50` và `nganHang <= 150` (tránh làm lỗi lưu nháp dở dang khi người dùng đang gõ quá dài), gọi `PERFORM portal_v2.upsert_partner_bank_account(p->>'mst', p#>>'{details,header,maSoThue}', p#>>'{details,header,soTaiKhoan}', p#>>'{details,header,nganHang}', false);`; sau đó `OPEN p_result FOR SELECT v_id AS id, v_title AS title, v_date AS date, v_payload AS payload, v_version AS version;`.<br>4) `ELSE OPEN p_result FOR SELECT null::text AS id, null::text AS title, null::text AS date, null::text AS payload, null::integer AS version WHERE false; END IF;`.<br>Bảo đảm: 409 conflict không bao giờ ghi `partner_bank_account`, nháp gõ dở không bị chặn lưu, và cursor trả về đúng 5 cột y nguyên. |
| `portal-review-v1.sql` | `portal_v2.review_submit_v1` | Bổ sung kiểm tra phía server trước khi chèn/cập nhật `voucher_review` (tất cả raise `SQLSTATE 'V0400'` với thông báo chi tiết):<br>1) **Thanh toán tiền mặt**: nếu `kind IN ('phieuthutienmat','phieuchitienmat')` và `v_httt := nullif(btrim(doc#>>'{header,hinhThucTT}'),'')` khác rỗng và `upper(v_httt) <> 'TM'` và `lower(v_httt) <> 'tiền mặt'` → `V0400`.<br>2) **Email & độ dài TK ngân hàng đầu phiếu** *(đóng `F-03`)*: nếu `v_email` khác rỗng mà `char_length(v_email) > 254` hoặc sai regex `^[^\s@]+@[^\s@]+\.[^\s@]+$` → `V0400`; nếu `char_length(coalesce(btrim(doc#>>'{header,soTaiKhoan}'),'')) > 50` hoặc `char_length(coalesce(btrim(doc#>>'{header,nganHang}'),'')) > 150` → `V0400`.<br>3) **Chi tiết Nợ/Có** *(đóng `F-06`)*: duyệt từng dòng `entries` (chỉ số `n` 1-based) cho cả 2 bên `(debit, chiTietNo, 'Nợ')` và `(credit, chiTietCo, 'Có')`; gọi `v_src := portal_v2.account_detail_source(v_mst, v_acct)`. Khi `v_src IS NOT NULL`: bắt buộc mã chi tiết không rỗng và tồn tại trong đúng bảng hoạt động (`tbldmkhachhang` với `coalesce(trang_thai,1)=1` khớp `id` hoặc `mst_kh_ncc`; `tbldmnhacungcap` với `coalesce(trang_thai,1)=1` khớp `id` hoặc `mst_kh_ncc`; `tbldmtaikhoan_chitiet` với `coalesce(trang_thai,1)=1` khớp `(mst, sohieutk, ma_chitiet)`), sai/thiếu → `V0400` nêu rõ `Dòng n · Chi tiết Nợ/Có ...`.<br>4) **Tổ hợp vật tư & quy tắc năm đồng nhất FE/BE** *(đóng `F-02`, `F-06`)*: duyệt `tab` trong `ARRAY['stockIn','stockOut']` với guard `CASE WHEN jsonb_typeof(doc->tab)='array' THEN doc->tab ELSE '[]'::jsonb END`. Tính `v_has_year_items := EXISTS (SELECT 1 FROM public.tbldmvattu_hanghoa x WHERE x.mst = v_mst AND x.trang_thai = 1 AND (x.nam IS NULL OR x.nam = extract(year from v_day)::int))`. Với từng dòng `n`:<br>- Yêu cầu `v_wh` (`maKhoNhap`/`maKhoXuat`) và `v_item` (`maVatTu`) khác rỗng; đọc `v_tk := nullif(btrim(CASE WHEN is_in THEN l->>'tkNhap' ELSE l->>'tkXuat' END), '')`, `v_grp := nullif(btrim(l->>'maNhom'), '')`.<br>- Tra ứng viên trên `public.tbldmvattu_hanghoa i` với điều kiện: `i.mst = v_mst AND i.ma_kho = v_wh AND i.ma_vattu = v_item AND i.trang_thai = 1 AND (v_tk IS NULL OR i.sohieutk = v_tk) AND (NOT v_has_year_items OR i.nam IS NULL OR i.nam = extract(year from v_day)::int) AND (v_grp IS NULL OR i.ma_nhom = v_grp)`.<br>- Nếu `v_grp IS NOT NULL`: phải tồn tại ≥ 1 dòng khớp và không tồn tại dòng `tbldmkhohang` bị khóa (`w.mst = v_mst AND w.sohieutk = matched.sohieutk AND w.ma_kho = v_wh AND coalesce(w.trang_thai,1) = 0`), sai → `V0400`.<br>- Nếu `v_grp IS NULL` (tương thích nháp cũ): đếm số `DISTINCT i.ma_nhom` khớp; nếu `= 0` → `V0400` không tồn tại; nếu `> 1` → `V0400` yêu cầu chọn Nhóm vật tư; nếu `= 1` → hợp lệ (và kiểm tra `tbldmkhohang` tương tự theo `matched.sohieutk`).<br>- Kiểm tra `dongHachToan` (nếu không rỗng phải là số nguyên `1..entry_count`), `soLuong > 0`, các trường giá/tiền (`donGiaVon`, `thanhTien`, `donGiaBan`, `thanhTienBan`) nếu không rỗng phải là số hợp lệ `>= 0`.<br>5) Sau khi lưu `voucher_review` thành công, gọi `portal_v2.upsert_partner_bank_account(...)` nếu có `maSoThue` + `soTaiKhoan`. |
| `portal-voucher-numbering-v1.sql` | `portal_v2.post_voucher` | *(Đóng `F-02`, `F-03`, `F-06`)* Thực thi đầy đủ các kiểm tra tương đương `review_submit_v1` tại thời điểm ghi sổ. **Mọi lỗi validate B3 PHẢI dùng `RAISE EXCEPTION '...' USING ERRCODE = 'V0400'`** (tuyệt đối không dùng `22023` và không dùng `SELECT ... INTO STRICT` cho tra cứu chi tiết/vật tư để `review_decide_v1` không nuốt thông báo chi tiết):<br>1) Khóa `hinhThucTT = 'TM'` cho `phieuthutienmat`/`phieuchitienmat` (nháp cũ bỏ trống thì mặc định ghi `'TM'` vào `tblchungtu_hdr.hinhthuctt`); kiểm tra độ dài `soTaiKhoan <= 50`, `nganHang <= 150`, `email` hợp lệ ≤ 254; ghi `email` vào `tblchungtu_hdr.email`; gọi `portal_v2.upsert_partner_bank_account(...)`.<br>2) Kiểm tra chi tiết Nợ/Có theo `portal_v2.account_detail_source(v.mst, ...)` với `coalesce(trang_thai,1) = 1` cho KH/NCC/TK chi tiết.<br>3) Guard `CASE WHEN jsonb_typeof(v.payload->tab) = 'array' THEN v.payload->tab ELSE '[]'::jsonb END` trước vòng lặp `stockIn`/`stockOut`. Kiểm tra tổ hợp `(mst, sohieutk nếu có, ma_kho, ma_nhom, ma_vattu)` với đúng quy tắc `v_has_year_items` và kiểm tra khóa kho `tbldmkhohang(mst, matched.sohieutk, ma_kho)` như `review_submit_v1`, tự suy luận `v_resolved_grp` duy nhất cho nháp cũ thiếu `maNhom`, kiểm tra `dongHachToan` trong `1..entry_count`.<br>4) **Tách riêng 2 câu `INSERT`** (không dùng chung `EXECUTE format` giữa `nhapvattu` và `xuatvattu`):<br>- Với `stockIn`: `INSERT INTO public.tblchungtu_dtl_nhapvattu(..., tk_no_ma_kho, tk_no_ma_nhom, ..., don_gia, thanh_tien, dong_hachtoan)` và `INSERT INTO public.tblgiaodich_vattu(..., tk_no_ma_kho, tk_no_ma_nhom, ..., don_gia, thanh_tien)`.<br>- Với `stockOut`: xác định `is_v3_stock_out := (coalesce(nullif(v.payload->>'schemaVersion','')::int, 0) >= 3) OR (l ? 'donGiaVon') OR (l ? 'thanhTienBan')`.<br>  - Nếu `is_v3_stock_out`:<br>    `cogs_price := nullif(btrim(l->>'donGiaVon'), '')::numeric;` (nếu `< 0` → `V0400`)<br>    `cogs_amount := coalesce(nullif(btrim(l->>'thanhTien'), '')::numeric, CASE WHEN cogs_price IS NOT NULL THEN round(qty * cogs_price, places) ELSE 0 END);` (nếu `< 0` → `V0400`)<br>    `sales_price := nullif(btrim(l->>'donGiaBan'), '')::numeric;` (nếu `< 0` → `V0400`)<br>    `sales_amount := coalesce(nullif(btrim(l->>'thanhTienBan'), '')::numeric, CASE WHEN sales_price IS NOT NULL THEN round(qty * sales_price, places) ELSE NULL END);` (nếu `< 0` → `V0400`)<br>    Quy đổi VND: `cogs_amount := round(cogs_amount * rate); cogs_price := CASE WHEN cogs_price IS NOT NULL THEN cogs_price * rate END; sales_amount := CASE WHEN sales_amount IS NOT NULL THEN round(sales_amount * rate) END; sales_price := CASE WHEN sales_price IS NOT NULL THEN sales_price * rate END;`<br>  - Nếu legacy v1/v2 (`NOT is_v3_stock_out`): giữ nguyên công thức `46236f57` cho `cogs_price`/`cogs_amount` (nhân `rate`), đặt `sales_price := NULL; sales_amount := NULL;`.<br>  - `INSERT INTO public.tblchungtu_dtl_xuatvattu(..., tk_co_ma_kho, tk_co_ma_nhom, ..., don_gia, thanh_tien, don_gia_ban, thanh_tien_ban, dong_hachtoan)` với `(cogs_price, cogs_amount, sales_price, sales_amount)`.<br>  - `INSERT INTO public.tblgiaodich_vattu(..., tk_co_ma_kho, tk_co_ma_nhom, ..., don_gia, thanh_tien)` chỉ ghi `(cogs_price, cogs_amount)` — **tuyệt đối không** ghi giá bán vào sổ kho. |

### 2.3. Kịch bản Quay lui (Rollback — Mục 10.2) *(đóng `F-08`)*
- Tạo file `src/main/resources/db/rollback/portal-voucher-data-v1-rollback.sql` với chú thích đầu file rõ ràng (đồng nhất chuẩn B2 `portal-voucher-numbering-v1-rollback.sql:1`):
  `-- Rollback BE-NV3 (FEAT-VOUCHER-DATA-01). Restores the 5 SQL routines to 46236f57 while preserving additive columns and portal_v2.partner_bank_account data. After running this script, deploy BE 46236f57 and re-run grants.sql from 46236f57.`
- Khôi phục nguyên bản 5 định nghĩa `lookup_accounts_v1`, `read_view_v1`, `work_save_v1`, `review_submit_v1`, `post_voucher` tại mốc `46236f57` (không xóa cột additive hay bảng `portal_v2.partner_bank_account` để bảo toàn dữ liệu mới phát sinh theo Mục 10.2).

---

## 3. Thiết kế Backend Java (`klktaccouting-v2`)

Tuân thủ tuyệt đối kiến trúc **Controller → Service → Repository → IDatabaseExecutor → PostgreSQL procedure**, dữ liệu `JsonNode`, 0 DTO nghiệp vụ, 0 SQL trong Java, giữ nguyên 198 routes của `RouteContractTests` và 202 routes/jobs của `tools/route_trace.py`:

1. **`PortalView.java`** (`service.portal`):
   - Thêm enum value `PARTNER_BANKS` (tự động kích hoạt `GET /api/portal/partner_banks` qua `PortalController.read()`).
2. **`CateRepository.java`** (`repository.catalog`):
   - Thêm method `syncPartnerProfile(JsonNode params)` gọi `database.executeProcedureToJson("portal_v2.partner_profile_sync_v1", Map.of("p_params", params.toString()))`.
3. **`CateService.java`** (`service.catalog`, *đóng `F-03`, `F-05`*):
   - Helper `badRequest(String message)` trả về `ObjectNode` chứa đủ 3 khóa: `{"errorCode": "400", "errorMessage": message, "message": message}`.
   - Trong `write(user, input, operation)` khi `"upsert".equals(action)` và `table` là `"tbldmkhachhang"` hoặc `"tbldmnhacungcap"`:
     - Validate `email` trước khi ghi (nếu `input.has("email")` và chuỗi sau trim không rỗng: `length <= 254` và khớp `^[^\s@]+@[^\s@]+\.[^\s@]+$`; sai trả `badRequest("Email đối tác không hợp lệ.")`).
     - Validate độ dài `tai_khoan` (≤ 30 cho bảng legacy `tbldmkhachhang`/`tbldmnhacungcap`, tránh crash `22001` trên `sp_cate_upsert`) và `ngan_hang` (≤ 100); nếu vượt trả `badRequest(...)`.
     - Validate `bank_accounts` (nếu `input.has("bank_accounts")` và không null): phải là JSON array (tối đa 50 phần tử); mỗi phần tử phải là object có `code` (hoặc `account_number`) khác rỗng ≤ 50 ký tự và `name` (hoặc `bank_name`, nếu có) ≤ 150 ký tự; sai trả `badRequest(...)`.
     - Gọi `var upsertOut = repository.upsert(params);` (giữ nguyên legacy `sp_cate_upsert`).
     - Trích xuất `id` bằng `extractId(upsertOut, input)` (hỗ trợ cả `TextNode` chuỗi JSON của `sp_cate_upsert` lẫn `ObjectNode` trong unit test; fallback `input.path("id")`):
       - Nếu `hasEmail` là `true` mà `id` vẫn rỗng → đánh dấu rollback giao dịch (`TransactionAspectSupport.currentTransactionStatus().setRollbackOnly()` khi đang ở trong giao dịch, hoặc ném ngoại lệ rollback được bắt ở controller) để không commit dở dữ liệu `repository.upsert()`, rồi trả `badRequest("Không xác định được mã đối tác để lưu email.")` (đóng `N-01`, không truyền `id` rỗng xuống `partner_profile_sync_v1`).
       - Nếu `id` khác rỗng HOẶC (`syncBanks` hoặc có `mst_kh_ncc` + `tai_khoan`) → trong **cùng `@Transactional`** gọi `repository.syncPartnerProfile(syncParams)` với `mst = user.get("tax_code")` (server-scoped). Nếu cả `id`, `hasEmail`, `syncBanks`, và `tai_khoan` đều vắng (mock cũ), bỏ qua an toàn.
4. **`CateController.java`** (`controller.catalog`, *đóng `F-05`*):
   - Trong `write(...)`:
     - Bổ sung `case "400" -> ResponseEntity.status(400).body(result);`.
     - Trong `catch (SQLException error)`: nếu `SQLState` là `"V0400"` hoặc `"22023"`, lấy `String msg = PostgresErrors.message(error, "Dữ liệu danh mục không hợp lệ.");` và trả HTTP `400` với đủ 3 trường `{"errorCode": "400", "errorMessage": msg, "message": msg}` (khớp hoàn toàn `request.js:89` và FE `CustomerForm`/`SupplierForm`).
5. **`VoucherService.java`** (`service.portal`, *đóng `F-03`, `F-09`*):
   - Trong `validate(JsonNode s)`:
     - **Tiền mặt**: nếu `kind` là `phieuthutienmat` hoặc `phieuchitienmat`, đọc `header.hinhThucTT` sau trim; nếu khác rỗng và không khớp `"TM"` (ignore case) và không khớp `"Tiền mặt"` (ignore case) → `throw bad("Phiếu thu/chi tiền mặt bắt buộc hình thức thanh toán là Tiền mặt (TM).")`.
     - **Email & TK ngân hàng đầu phiếu**: `header.email` (nếu không rỗng: `<= 254` ký tự và đúng regex email), `header.soTaiKhoan` (nếu không rỗng: `<= 50` ký tự), `header.nganHang` (nếu không rỗng: `<= 150` ký tự) → vi phạm `throw bad(...)`.
     - **Dòng vật tư (`stockIn`, `stockOut`)** *(đóng `F-09`)*: nếu là JSON array không rỗng, duyệt từng phần tử (chỉ số 1-based `n`):
       - `soLuong`: bắt buộc là `BigDecimal > 0`, `stripTrailingZeros().scale() <= 8`, `precision() <= 18`.
       - `donGiaVon`, `donGiaBan`: tùy chọn (được phép vắng/null/rỗng — ví dụ `stockOut` chưa tính giá vốn hoặc phiếu xuất không phải bán hàng); nếu có giá trị phải là `BigDecimal >= 0`, `stripTrailingZeros().scale() <= 8`, `precision() <= 18`.
       - `thanhTien`, `thanhTienBan`: tùy chọn (được phép vắng/null/rỗng trên `stockOut` chưa tính giá vốn hoặc không phải bán hàng; trên `stockIn` bắt buộc có `thanhTien >= 0` hoặc `donGiaBan >= 0`); nếu có giá trị phải là `BigDecimal >= 0`, `stripTrailingZeros().scale() <= places` (`places = foreign ? 2 : 0`), `precision() <= 18`.
       - `dongHachToan`: tùy chọn; nếu có và khác rỗng phải phân tích được thành số nguyên nằm trong `[1, lines.size()]`.

---

## 4. Hợp đồng API (JSON Contract FE ↔ BE)

### 4.1. `GET /api/dm/accounts`
```json
{
  "mst": "9900000009",
  "items": [
    {
      "sohieutk": "1111",
      "ten_tk": "Tiền Việt Nam",
      "sohieutk_cha": "111",
      "trang_thai": 1,
      "du_no_dau_ky": "0",
      "du_co_dau_ky": "0",
      "requires_detail": false,
      "detail_source": null
    },
    {
      "sohieutk": "131",
      "ten_tk": "Phải thu của khách hàng",
      "sohieutk_cha": null,
      "trang_thai": 1,
      "du_no_dau_ky": "0",
      "du_co_dau_ky": "0",
      "requires_detail": true,
      "detail_source": "customer"
    },
    {
      "sohieutk": "1121",
      "ten_tk": "Tiền Việt Nam",
      "sohieutk_cha": "112",
      "trang_thai": 1,
      "du_no_dau_ky": "0",
      "du_co_dau_ky": "0",
      "requires_detail": true,
      "detail_source": "account_detail"
    }
  ]
}
```

### 4.2. `GET /api/portal/partners`
Giữ nguyên mọi field cũ, bổ sung field `email`; `(bank_account, bank)` chọn nguyên tử từ đúng 1 nguồn:
```json
{
  "mst": "9900000009",
  "total": 1,
  "rows": [
    {
      "kind": "Khách hàng / Nhà cung cấp",
      "code": "0101234567",
      "name": "Công ty TNHH Minh Anh",
      "customer_id": "KH-01",
      "supplier_id": "NCC-01",
      "address": "Quảng Ninh",
      "phone": "0901234567",
      "email": "ketoan@minhanh.vn",
      "bank_account": "1900112233",
      "bank": "Ngân hàng TMCP Kỹ Thương Việt Nam"
    }
  ]
}
```

### 4.3. `GET /api/portal/partner_banks` (Tùy chọn `?ref=<partner_mst>&search=<term>&page=1&size=500`)
`is_default` luôn là chuỗi `'true'` / `'false'` (ép kiểu `::text` trong SQL):
```json
{
  "mst": "9900000009",
  "total": 2,
  "rows": [
    {
      "partner": "0101234567",
      "code": "1900112233",
      "name": "Ngân hàng TMCP Kỹ Thương Việt Nam",
      "is_default": "true"
    },
    {
      "partner": "0101234567",
      "code": "0000000000888",
      "name": "Ngân hàng TMCP Ngoại Thương Việt Nam",
      "is_default": "false"
    }
  ]
}
```

### 4.4. `POST /api/dm/upsert` (mở rộng tùy chọn cho `tbldmkhachhang` / `tbldmnhacungcap`)
- Nhận thêm các trường tùy chọn: `email` (string, ≤ 254), `bank_accounts` (mảng `[{ "code": "...", "name": "...", "is_default": true/false }]`, mỗi `code <= 50`, `name <= 150`).
- Lỗi validate trả HTTP `400`: `{ "errorCode": "400", "errorMessage": "Email đối tác không hợp lệ.", "message": "Email đối tác không hợp lệ." }`.

### 4.5. Payload chứng từ (`PUT /api/portal/work/vouchers/{id}` & `POST /api/portal/voucher-reviews`)
- `details.schemaVersion`: `3` (tương thích hoàn toàn khi đọc nháp cũ không có `schemaVersion` hoặc `schemaVersion: 2`).
- `details.header.email`: chuỗi email (trim, ≤ 254 ký tự).
- `details.header.soTaiKhoan` (≤ 50) / `details.header.nganHang` (≤ 150): tự động lưu vào `portal_v2.partner_bank_account` theo `(mst, header.maSoThue)` khi lưu nháp / gửi duyệt / ghi sổ.
- `details.stockOut[]`:
  ```json
  {
    "tkXuat": "156",
    "maKhoXuat": "K1",
    "maNhom": "NH1",
    "maVatTu": "VT01",
    "tenVatTu": "Xi măng PCB40",
    "dvt": "Tấn",
    "soLuong": "10",
    "donGiaVon": "1200000",
    "thanhTien": "12000000",
    "donGiaBan": "1500000",
    "thanhTienBan": "15000000",
    "thanhToan": "15000000",
    "dongHachToan": "1"
  }
  ```

---

## 5. Thiết kế Frontend (`klkt-accouting-web-v2` — `FE-NV3`) *(đóng `F-03`, `F-05`, `F-07`, `F-10`)*

1. **`src/views/portal/voucher-fields.js`**:
   - Trên `headerFields`: thêm nguồn tra cứu `'partnerBanks'` cho trường `['soTaiKhoan', 'Số tài khoản', 'partnerBanks']` (giữ đúng số `<label>` = 11 cho `phieuchitienmat` để pass `voucher-ux.cjs:93`).
   - Tách cột của `stockIn` và `stockOut`:
     - `stockIn`: giữ nguyên `['donGiaBan', 'Đơn giá', 'quantity']`, `['thanhTien', 'Thành tiền', 'money']`.
     - `stockOut`: hiển thị rõ `['donGiaVon', 'Đơn giá vốn', 'quantity']`, `['thanhTien', 'Thành tiền vốn', 'money']`, `['donGiaBan', 'Đơn giá bán', 'quantity']`, `['thanhTienBan', 'Thành tiền bán', 'money']`.
2. **`src/views/portal/voucher-assist.js`** *(tuân thủ nghiêm ngặt `portal-style.spec.js`: không dùng `—–−→·“”` hay emoji)*:
   - Trong `derive(section, row, scale, auto)`:
     - `stockIn`: giữ nguyên (`thanhTien = soLuong * donGiaBan`, `thanhToan = thanhTien - chietKhau`).
     - `stockOut`:
       - Nếu có `soLuong` và `donGiaVon`: tự tính `thanhTien = round(soLuong * donGiaVon, scale)`.
       - Nếu có `soLuong` và `donGiaBan`: tự tính `thanhTienBan = round(soLuong * donGiaBan, scale)`.
       - `thanhToan`: ưu tiên `thanhTienBan - chietKhau` khi `thanhTienBan` có giá trị; ngược lại dùng `thanhTien - chietKhau` khi `thanhTien` có giá trị.
3. **`src/views/portal/voucher-draft.js`**:
   - `newDraft()` và `storedDraft()` đặt `schemaVersion = 3`.
   - `editDraft(row)` tương thích ngược nháp cũ (`!data.schemaVersion || data.schemaVersion < 3`): với mỗi dòng `stockOut` có `donGiaBan` mà chưa có `donGiaVon` và chưa có `thanhTienBan`, chuyển `donGiaBan` sang `donGiaVon` và xóa `donGiaBan`.
4. **`src/views/portal/Drafts.vue`** *(đóng `F-03`, `F-07`, `F-10`)*:
   - **Giới hạn độ dài đầu phiếu (`F-03`)**: đặt `maxlength="50"` cho input `soTaiKhoan`, `maxlength="150"` cho input `nganHang` (và giữ `maxlength="254"` cho `email`).
   - **Chọn nhiều cặp `(Số TK – Ngân hàng)`**:
     - Thêm `partnerBanks: 'tài khoản ngân hàng đối tác'` vào `lookupLabels`, ánh xạ `catalogKey('partnerBanks') = 'partner_banks'` (tải qua `/portal/partner_banks`).
     - Hint cho mỗi mục `partner_banks` (`F-10`): `(a.is_default === 'true' ? 'Mặc định · ' : '') + 'MST ' + a.partner`.
     - `lookupItems` cho `partnerBanks` (`F-07`): nếu `mst = (this.data.header.maSoThue || '').trim()` khác rỗng → **chỉ trả về** `all.filter(i => i.partner === mst)` (nếu 0 dòng khớp thì trả `[]`, **tuyệt đối không** fallback sang TK của đối tác khác); chỉ hiện toàn bộ danh sách của đơn vị khi `maSoThue` đang trống.
     - Khi chọn 1 dòng từ `partnerBanks` trong `closeLookup()`: điền đồng thời `soTaiKhoan = item.code` và `nganHang = item.name`.
     - Sau khi `save()` thành công (`F-07`): **không mutate tại chỗ mảng đã `Object.freeze`** trong `this.catalogs.partner_banks`! Nếu `header.maSoThue` và `header.soTaiKhoan` khác rỗng và `this.catalogs.partner_banks` đã tải, thay thế bất biến bằng `this.$set(this.catalogs, 'partner_banks', Object.freeze([...]))` (hoặc xóa cache bằng `this.$delete(this.catalogs, 'partner_banks')` để lần mở tra cứu tiếp theo tải lại tươi từ BE).
     - Trong `fillPartner(item, side)`: giữ tự điền `email: item.email`, `soTaiKhoan: item.bank_account`, `nganHang: item.bank`.
   - **Dùng cờ `requires_detail` & `detail_source` từ `/api/dm/accounts` (`F-07`)**:
     - `fetchCatalog('accounts')`: lưu thêm `requiresDetail: a.requires_detail`, `detailSource: a.detail_source` vào từng phần tử `catalogs.accounts`.
     - `detailSpec(code)`:
       - Tìm `acct` trong `this.catalogs.accounts`.
       - Nếu `acct && typeof acct.requiresDetail === 'boolean'`:
         - `!acct.requiresDetail` → trả ngay `{ required: false }`.
         - `acct.detailSource === 'customer'` → `{ required: true, source: 'customerDetails', value: this.data.header.khachHang }`.
         - `acct.detailSource === 'supplier'` → `{ required: true, source: 'supplierDetails', value: this.data.header.nhaCungCap }`.
         - `acct.detailSource === 'account_detail'` → tra `this.detailsCache[key]` hoặc `{ required: true, pending: true, source: 'accountDetails' }`.
       - Khi `acct` chưa có cờ `requiresDetail` (tương thích ngược BE cũ / mock test cũ): giữ nguyên logic fallback cũ (`/^131/`, `/^331/`, `detailsCache`).
     - **`syncPartner()` (`F-07`)**: thay kiểm tra cứng `/^(131|331)/` bằng `['customerDetails', 'supplierDetails'].includes(this.detailSpec(row[side]).source)`.
     - **Tránh race `accounts` vs `ensureDetails` (`F-07`)**:
       - Trong `validateForSubmit()`: `await this.fetchCatalog('accounts', true)` **trước**, sau đó chỉ chạy `Promise.all` gọi `ensureDetails(code)` cho những mã mà `this.detailSpec(code)` có `pending || source === 'accountDetails'` (song song với `fetchCatalog('items', true)` nếu có tab vật tư).
       - Trong `install()`: chỉ gọi trước `ensureDetails` cho các tài khoản đang có trên phiếu nếu `this.catalogs.accounts` đã tải và `detailSpec(code)` yêu cầu `accountDetails` (hoặc đợi `fetchCatalog('accounts', true)` hoàn tất trong `created()` rồi mới kiểm tra các mã cần `accountDetails`), loại bỏ hoàn toàn request thừa `/dm/accounts/details` cho các TK `requires_detail = false`.
     - Trong `fields` computed: gắn hậu tố tiền tệ `(${currency})` cho cả `donGiaVon`, `donGiaBan`, `chietKhau`, và các cột `money` (`thanhTien`, `thanhTienBan`, `thanhToan`).
   - **Nguồn giá bán tách giá vốn (`refreshAmounts`, `F-07`)**:
     - Không bao giờ lấy `stockOut[].thanhTien` (giá vốn) điền vào `invoiceOut[0].tienHang`.
     - Khi `tabs.includes('invoiceOut')` và `tabs.includes('stockOut')`: lọc `sold = this.data.stockOut.filter(r => populated(r) && String(r.thanhTienBan || '').trim() !== '')`. Nếu `sold.length > 0`, `invoiceOut[0]` đã có dữ liệu và `(!invoiceOut.tienHang || this.isAuto(invoiceOut, 'tienHang'))`, và mọi `parseAmount(r.thanhTienBan, this.scale)` đều hợp lệ → tự điền `invoiceOut.tienHang = SUM(thanhTienBan)`, rồi gọi `this.invoicePartner(invoiceOut)` và `for (const [k, v] of derive('invoiceOut', invoiceOut, this.scale, this.auto)) this.$set(invoiceOut, k, v)` để tự cập nhật `tienThue`, `tongTien` và đồng bộ `33311`.
   - **Kiểm tra trước khi gửi duyệt (`validateForSubmit`, `F-07`)**:
     - Kiểm tra độ dài `soTaiKhoan <= 50` và `nganHang <= 150`.
     - Tách riêng validate `stockIn` vs `stockOut`:
       - `stockIn`: giữ nguyên yêu cầu `thanhTien >= 0` hoặc `donGiaBan >= 0`.
       - `stockOut`: cho phép bỏ trống `donGiaVon`/`thanhTien` (chưa tính giá vốn cuối kỳ) và bỏ trống `donGiaBan`/`thanhTienBan` (phiếu xuất nội bộ/không bán hàng); mọi ô có giá trị phải là số không âm hợp lệ (`donGiaVon`/`donGiaBan` scale ≤ 8, `thanhTien`/`thanhTienBan` scale ≤ `this.scale`).
       - Cả `stockIn` và `stockOut`: nếu `dongHachToan` không rỗng thì phải là số nguyên từ `1` đến `this.entryCount`.
5. **Danh mục Khách hàng & Nhà cung cấp (`CustomerForm.vue`, `SupplierForm.vue`, `CustomerDetail.vue`, `SupplierDetail.vue`)** *(đóng `F-03`, `F-05`, `F-10`)*:
   - Trên `CustomerForm.vue` & `SupplierForm.vue`:
     - Thêm trường **Email** (`form.email`, `maxlength="254"`, rule kiểm tra email hợp lệ khi có nhập).
     - Giới hạn độ dài khớp DB: `maxlength="30"` cho `form.tai_khoan`, `maxlength="100"` cho `form.ngan_hang` (khớp `tbldmkhachhang`/`tbldmnhacungcap`), và `maxlength="50"` / `maxlength="150"` cho từng dòng trong danh sách **Tài khoản ngân hàng bổ sung**.
     - **Chống xóa nhầm `bank_accounts` khi lỗi tải / đang tải (`F-05`)**: dùng cờ trạng thái `bankAccountsLoaded` (`false` mặc định khi mở sửa):
       - Gọi `GET /api/portal/partner_banks?ref=<mst_kh_ncc>` với `{ localErrors: true }`.
       - Khi tải thành công: lọc bỏ dòng trùng `btrim(form.tai_khoan)` khỏi danh sách bổ sung (tránh trùng lặp với ô TK chính) và đặt `bankAccountsLoaded = true`.
       - Khi bấm Lưu (`POST /api/dm/upsert` với `{ localErrors: true }`): **chỉ gửi** khóa `bank_accounts` khi `(!isEdit && additionalBanks.length > 0)` HOẶC `bankAccountsLoaded === true`.
       - Hiển thị lỗi 1 lần duy nhất trong `catch`: `(err.response && err.response.data && (err.response.data.errorMessage || err.response.data.message)) || 'Có lỗi xảy ra khi lưu dữ liệu'`.
   - Trên `CustomerDetail.vue` & `SupplierDetail.vue` *(đóng `F-10`)*:
     - Hiển thị rõ cả **Email** (`row.email`) lẫn danh sách **Tài khoản ngân hàng bổ sung** tải từ `GET /api/portal/partner_banks?ref=<mst_kh_ncc>` (với `{ localErrors: true }`, lọc trùng TK chính).

---

## 6. Ma trận Tiêu chí Nghiệm thu (Acceptance Criteria)

| Mã AC | Mô tả hành vi bắt buộc | Tầng kiểm chứng |
|---|---|---|
| **AC-DATA-01** | Lưu `email` trên Khách hàng/Nhà cung cấp qua `POST /api/dm/upsert`; `/api/portal/partners` trả đúng `email`; chọn đối tác trên `Drafts.vue` tự điền `email`; ghi sổ lưu đúng `tblchungtu_hdr.email`. Email sai cú pháp bị từ chối HTTP 400 (có đủ `errorCode`, `errorMessage`, `message`) ở cả danh mục và chứng từ. | BE Unit/DB + FE Unit |
| **AC-DATA-02** | Một đối tác (cùng `mst_kh_ncc` trong đơn vị `mst`) lưu được ≥ 2 cặp `(Số TK – Ngân hàng)` (≤ 50 / ≤ 150 ký tự) trên `portal_v2.partner_bank_account`; đối tác vừa là KH vừa là NCC dùng lại được cả 2 cặp trên phiếu mua và phiếu bán qua `/api/portal/partner_banks` (không trùng dòng, `is_default` dạng `'true'`/`'false'`) và lookup `F2` trên `Drafts.vue`. | BE DB + FE Unit |
| **AC-DATA-03** | Cách ly tenant: cặp TK ngân hàng đối tác của đơn vị A không rò sang đơn vị B dù cùng `partner_tax_code`; lookup `partnerBanks` trên FE trả `[]` khi đối tác có MST nhưng chưa có TK đã lưu. Sửa/xóa cặp TK ngân hàng đối tác không làm thay đổi `so_tknh`/`ngan_hang` của chứng từ đã ghi sổ trên `tblchungtu_hdr`. Xung đột 409 khi lưu nháp không ghi `partner_bank_account`. | BE DB + FE Unit |
| **AC-DATA-04** | `GET /api/dm/accounts` trả `requires_detail` và `detail_source` đúng cấu hình đơn vị (`131`→`customer`, `331`→`supplier`, TK có dòng hoạt động trong `tbldmtaikhoan_chitiet`→`account_detail`, TK khác→`false/null`). FE bỏ qua ô chi tiết ngay khi `requires_detail=false` (không gọi `/dm/accounts/details`) và bắt buộc/focus khi `true`. | BE DB + FE Unit |
| **AC-DATA-05** | BE (`review_submit_v1` và `post_voucher`) chặn (HTTP 400 / `V0400` giữ nguyên thông báo chi tiết qua `review_decide_v1`) khi thiếu hoặc sai mã chi tiết đối tượng của TK có `requires_detail=true` (nêu rõ số dòng, bên Nợ/Có, số hiệu TK), và chặn mã chi tiết của đơn vị khác. | BE DB |
| **AC-DATA-06** | BE (`VoucherService.validate`, `review_submit_v1`, `post_voucher`) từ chối HTTP 400 nếu `phieuthutienmat`/`phieuchitienmat` gửi `hinhThucTT = 'CK'` (hoặc khác `TM`/`Tiền mặt`); nháp cũ bỏ trống `hinhThucTT` ghi sổ thành `'TM'`. Độ dài `soTaiKhoan > 50` hoặc `nganHang > 150` bị chặn HTTP 400. | BE Unit/DB + FE Unit |
| **AC-DATA-07** | BE (`review_submit_v1` và `post_voucher`) kiểm tra tổ hợp `(mst, sohieutk, ma_kho, ma_nhom, ma_vattu)` trong `tbldmvattu_hanghoa` (đúng quy tắc năm đồng nhất `yearItems()` và khóa kho theo `(mst, sohieutk, ma_kho)`) và ghi `tk_no_ma_nhom`/`tk_co_ma_nhom` vào bảng chi tiết vật tư & `tblgiaodich_vattu`. Vật tư trùng mã khác nhóm: chọn đúng nhóm đạt, bỏ trống nhóm khi mơ hồ bị chặn `V0400`. `dongHachToan` ngoài `1..entry_count` bị chặn `V0400`. | BE DB + FE Unit |
| **AC-DATA-08** | Phiếu bán hàng có giá vốn khác giá bán (VD: SL 10, `donGiaVon=80.000`, `thanhTien=800.000`, `donGiaBan=120.000`, `thanhTienBan=1.200.000`, cả VND và ngoại tệ quy đổi theo `rate`, cả ca chưa tính giá vốn `donGiaVon` trống): `tblchungtu_dtl_xuatvattu` lưu đúng `don_gia/thanh_tien` (giá vốn) và `don_gia_ban/thanh_tien_ban` (giá bán); `tblgiaodich_vattu` chỉ lưu giá vốn; FE chỉ dùng `thanhTienBan` (không bao giờ dùng giá vốn `thanhTien`) để gợi ý `invoiceOut.tienHang` và tự tính `tienThue`/`tongTien`. | BE DB + FE Unit |
| **AC-DATA-09** | Tương thích ngược nháp v1/v2 cũ: mở lại nháp không có `schemaVersion` hoặc `schemaVersion: 2` (có `stockOut.donGiaBan` cũ, thiếu `email`, thiếu `maNhom` đơn nhất) không lỗi, không nhầm giá vốn thành giá bán, vẫn lưu và ghi sổ được. | BE DB + FE Unit |
| **AC-DATA-10** | Kiến trúc & hồi quy: `ArchitectureCheck.java --base 46236f57` và `--all` 0 vi phạm; `test_architecture.py` 3/3; `RouteContractTests` 198 routes; `route_trace.py` 202 routes/jobs; chuỗi migration chạy lặp 2× & rollback đạt; FE `eslint --no-ignore --max-warnings 0` 0 lỗi, `test:unit` (gồm `portal-style.spec.js`, `ProductWave4.spec.js`, `VoucherDrafts.spec.js`, `voucher-draft.spec.js`, `voucher-assist.spec.js`, `PartnerFormEmailBanks.spec.js`) và `build:prod` xanh 100%. | BE + FE CI |
