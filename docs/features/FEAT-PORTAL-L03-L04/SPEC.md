# SPEC — FEAT-PORTAL-L03-L04 (Đợt B1: `BE-NV1` + `FE-NV1` — Sửa Lỗi L03 & L04)

| Thuộc tính | Giá trị |
|---|---|
| **Feature ID** | `FEAT-PORTAL-L03-L04` (`BE-NV1` + `FE-NV1` — Đợt B1) |
| **Phiên bản** | `Rev 2` *(Đã xử lý 7/7 góp ý `F-01..F-07`, Antigravity Design Review R2/2 `approved`)* |
| **Trạng thái** | `APPROVED` *(Human Gate 1 phê duyệt 2026-12-13 21:28 +07:00)* |
| **Risk Tier** | `High` *(Chạm phân quyền truy cập sổ, kiểm soát tenant/MST, stored procedure PostgreSQL và hợp đồng API FE/BE)* |
| **Target Repos & Base SHA** | BE `klktaccouting-v2` (`feature/trustbook-commerce` @ `9a43b640b51d0efcedb2801895671253f0daab30`) · FE `klkt-accouting-web-v2` (`feature/trustbook-commerce` @ `598821dcdbe2fd2495eb8247c3d747dfad557032`) |
| **Tài liệu nguồn** | `klktaccouting-v2/docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md` (§1 L03, L04; §8; §10), `klktaccouting-v2/AGENTS.md`, `D:/Personal/Projects/2025/qn/AGENTS.md` |
| **Ngày lập / Cập nhật** | 2026-12-13 (Rev 2) |

---

## 1. Mục tiêu & Phạm vi

Đợt **B1 (`FEAT-PORTAL-L03-L04`)** đóng trọn 2 lỗi còn lại của **Đợt 1 (Sửa 4 lỗi portal đã ghi nhận)** trong kế hoạch tổng (`L01` và `L02` đã hoàn tất ở `FEAT-VOUCHER-UX-01`, `598821dc`):

1. **L03 (`BE-NV1` + `FE-NV1`) — Tìm kiếm Nhà cung cấp & Khách hàng theo Tên hoặc MST đối tác**:
   - **Hiện trạng đã xác minh trong mã nguồn**:
     - `klkt-accouting-web-v2/src/views/danhmucchung/dm-nha-cungcap/index.vue:146-154` và `dm-khachhang/index.vue:156-164` cùng gửi một chuỗi tìm kiếm vào cả 3 trường `mst`, `mst_kh_ncc`, `ten_congty` tới `POST /api/dm/search`.
     - `klktaccouting-v2/.../CateService.java` chuyển toàn bộ `POST /api/dm/search` xuống procedure cũ `public.sp_cate_search` (nằm ngoài migration của repo), khiến tìm theo tên (`"Nhà cung cấp thử 7"`) trả `0` dòng trong khi tìm theo MST (`"9900000007"`) trả `1` dòng (xác nhận tại `src/test/purchase-browser.cjs:102-104`).
     - Ngoài ra hai màn hình FE còn để `console.log`/`console.error` và gửi `mst: this.searchQuery` (không nên để client gửi trường tenant `mst` bằng từ khóa tìm kiếm).
   - **Mục tiêu**: Cho phép tìm kiếm bằng **1 ô từ khóa duy nhất** khớp theo **MST đối tác (`mst_kh_ncc`) HOẶC Tên đối tác (`ten_congty`)** trong đúng `mst` của đơn vị đang làm việc (lấy từ phiên server, không tin `mst` do client gửi), trả đúng `total` & phân trang đồng nhất, reset `page = 1` khi tìm mới, áp dụng đồng bộ cho cả `tbldmnhacungcap` (Nhà cung cấp) và `tbldmkhachhang` (Khách hàng), đồng thời giữ nguyên 100% hành vi của mọi `table_code` khác trên `/api/dm/search`.

2. **L04 (`BE-NV1` + `FE-NV1`) — Màn Đơn vị kế toán & Chặn Chuyển vào Đơn vị Hết hạn Truy cập Sổ**:
   - **Hiện trạng đã xác minh trong mã nguồn**:
     - `portal_v2.units_v1` (`src/main/resources/db/portal-actions-v1.sql`) trả về `mst, name, role, create_unit, years, mode, has_manager, uses_review`, **không** join `commerce.workspace` và **không** trả tình trạng quyền vào sổ (`expired`, `archived`, `read_only`, `book_status`, `book_reason`).
     - `klkt-accouting-web-v2/src/views/portal/Units.vue:122` gọi thẳng `setUnit(mst, this.years[mst]); window.location.hash='/dashboard'; window.location.reload()` mà không kiểm tra tình trạng sổ.
     - Khi chuyển vào đơn vị đã quá thời hạn truy cập sổ (như `9900001011`, có `archived = true` theo `portal_v2.access_book_v1`), `SubscriptionAccess.preHandle` gọi `BookAccessService.book(mst, write=false)` trả HTTP 403 (`"Đã hết thời gian truy cập sổ."`) **không kèm `code`**, khiến `request.js` không điều hướng hồi phục và `Dashboard.vue` rơi vào trạng thái lỗi chung `"Không tải được tổng quan."` trong khi đơn vị hết hạn vẫn bị lưu làm đơn vị hiện tại trong `sessionStorage`.
     - Các điểm chuyển đơn vị khác (`EnterBook.vue`, `UnitWorkload.vue`, `Service.vue`, `permission.js:enterOnlyUnit`) cũng gọi `setUnit(...)` không kiểm tra trạng thái `archived`.
   - **Mục tiêu**:
     - Tách bạch rõ **Vai trò (`role`)** với **Tình trạng quyền vào sổ (`book_status`, `can_enter`, `book_reason`)** ngay trong `GET /api/portal/access/units` và trên bảng danh sách đơn vị (`Units.vue`).
     - Đơn vị đã hết thời gian truy cập sổ (`archived`) hiển thị lý do rõ ràng ngay trên dòng trong danh sách.
     - Khi người dùng chọn chuyển sang đơn vị khác — **kể cả trường hợp sổ vừa hết hạn hoặc quyền vừa bị thu hồi sau khi danh sách được tải** — hệ thống xác minh trực tiếp với server trước khi đổi `sessionStorage`: nếu không được vào sổ, **giữ nguyên tuyệt đối đơn vị và năm tài chính đang làm việc**, cập nhật lại danh sách và thông báo đúng lý do.
     - Nếu người dùng đã đang ở trong một đơn vị và sổ hết hạn truy cập trong lúc thao tác (403 `book_access_archived` cho cả Đọc lẫn Ghi), `request.js` xử lý có cấu trúc (hồi phục sạch về `/portal/units` kèm thông báo lý do, không vòng lặp reload).

3. **Ngoài phạm vi (Out of Scope)**:
   - Không thay đổi các màn hình danh mục ngoài đối tác (`tbldmtaikhoan`, `tbldmtaisan`, `tbldmvattu_hanghoa`, `tbldmkhohang`, `tbldmchiphi_tratruoc`, `tbldmnamtaichinh`) trên `/api/dm/search`.
   - Không thêm route HTTP mới làm thay đổi danh sách 198 tuyến chuẩn trong `src/test/resources/http-63ff61a.txt` (`RouteContractTests`).
   - Không thay đổi cấu trúc bảng `public.tbldmnhacungcap`, `public.tbldmkhachhang`, `commerce.unit`, `commerce.workspace`.
   - Không thực hiện các hạng mục thuộc `B2..B5` (`BE-NV2..5`: cấp số chứng từ, đa TK ngân hàng đối tác, thuế/N:N, chờ phát hành HĐĐT).

---

## 2. Thiết kế Chi tiết — L03 (`BE-NV1` + `FE-NV1`)

### 2.1. Hợp đồng API `POST /api/dm/search` (Tương thích ngược 100%)

- **Endpoint**: `POST /api/dm/search` *(không đổi đường dẫn, không đổi `RouteContractTests`; `api-schemas.json` chỉ bắt buộc `table_code` và cho phép thêm trường mới)*.
- **Xác thực & Tenant Scope**: Đi qua `PortalUnitInterceptor` + `SubscriptionAccess` (đã đăng ký trên `/api/dm/**`). `user.tax_code` trên server luôn là MST đơn vị đang làm việc đã kiểm quyền. **Mọi giá trị `mst` nằm trong JSON request body bị bỏ qua hoàn toàn** khi lọc tenant.
- **Request JSON (cho `table_code` ∈ `{"tbldmnhacungcap", "tbldmkhachhang"}`)**:
  ```json
  {
    "table_code": "tbldmnhacungcap",
    "keyword": "Nhà cung cấp thử 7",
    "page": 1,
    "pageSize": 10
  }
  ```
  - **Tương thích ngược cho client/test cũ**:
    - Nếu `keyword` (hoặc alias `search`) khác rỗng → lọc `OR`: `(coalesce(mst_kh_ncc, '') ILIKE pattern ESCAPE '\' OR coalesce(ten_congty, '') ILIKE pattern ESCAPE '\')`.
    - Nếu `keyword`/`search` rỗng và client cũ gửi đồng thời `mst_kh_ncc` và `ten_congty` với **cùng một giá trị** (hành vi của FE cũ) → coi như từ khóa thống nhất và lọc `OR` trên `(mst_kh_ncc ILIKE ... OR ten_congty ILIKE ...)`.
    - Nếu `keyword`/`search` rỗng và client gửi riêng lẻ `mst_kh_ncc` hoặc `ten_congty` (hoặc hai giá trị khác nhau có chủ đích) → lọc tương ứng theo từng trường không rỗng (`AND` nếu cả hai đều khác rỗng và khác nhau).
    - **Lọc `trang_thai` phòng thủ (`F-05`)**: chỉ lọc khi `trim(coalesce(p_input->>'trang_thai', '')) IN ('0', '1')` → `v_status := (trim(p_input->>'trang_thai'))::int`; mọi chuỗi rỗng hoặc giá trị sai kiểu khác bị bỏ qua an toàn (không bao giờ ném `SQLException` cast → 404).
  - **An toàn ký tự đặc biệt LIKE**: Thoát lần lượt `\`, `%`, `_` (`replace(replace(replace(term, '\', '\\'), '%', '\%'), '_', '\_')`) rồi ghép `'%' || escaped || '%'` với `ESCAPE '\'`.
  - **Phân trang chuẩn hóa hai lớp (`CateService.java` + phòng thủ trong SQL — `F-05`)**:
    - Chấp nhận cả `pageSize` (Vue catalog) và `size` (script/API khác).
    - `CateService.java` chuẩn hóa `page` (mặc định `1`, ép `>= 1`) và `pageSize` (từ `pageSize` hoặc `size`, mặc định `10`, giới hạn `[1, 500]`).
    - Ngay trong `portal_v2.partner_search_v1` cũng kiểm tra regex `^\d+$` trước khi ép `::int` cho `page`, `pageSize`, `size` (dự phòng khi procedure được gọi trực tiếp trong test SQL):
      - `v_page := case when trim(coalesce(p_input->>'page','')) ~ '^\d+$' then greatest(1, (trim(p_input->>'page'))::int) else 1 end`
      - `v_size_raw := coalesce(nullif(trim(coalesce(p_input->>'pageSize','')), ''), nullif(trim(coalesce(p_input->>'size','')), ''))`
      - `v_size := case when v_size_raw ~ '^\d+$' then greatest(1, least(v_size_raw::int, 500)) else 10 end`
- **Response JSON (giữ nguyên 100% vỏ cũ)**:
  ```json
  {
    "error_code": "000",
    "error_message": "",
    "data": {
      "total": 1,
      "items": [
        {
          "id": "...",
          "mst": "9900000001",
          "mst_kh_ncc": "9900000007",
          "ten_congty": "Nhà cung cấp thử 7",
          "...": "...",
          "total": 1
        }
      ]
    }
  }
  ```
  - `data.total` và `data.items` dùng chung **đúng một mệnh đề `WHERE`** (`SELECT t.*, count(*) OVER()::int AS total ... ORDER BY t.id ASC LIMIT v_size OFFSET v_offset`).
  - Sắp xếp ổn định, tất định theo `ORDER BY t.id ASC` (khóa chính `(id, mst)` của cả hai bảng, khớp `portal-catalog-v1.sql:18-20` và bảo toàn phân trang `portal.cjs` / `purchase-browser.cjs`).

### 2.2. Kiến trúc BE cho L03 (Tuân thủ `klktaccouting-v2/AGENTS.md`)

1. **Migration SQL bổ sung**: `src/main/resources/db/portal-partner-search-v1.sql` *(new)*
   - Tạo procedure **`portal_v2.partner_search_v1(in p_params text, inout p_result refcursor)`** trong khối `BEGIN; ... COMMIT;`.
   - Không dùng dynamic SQL (`EXECUTE format`), phân nhánh tĩnh `IF v_table = 'tbldmnhacungcap' THEN ... ELSIF v_table = 'tbldmkhachhang' THEN ... ELSE RAISE EXCEPTION ...` (an toàn tuyệt đối chống SQL injection).
   - Bắt buộc `v_mst := nullif(trim(p_input #>> '{user,tax_code}'), '')` — nếu `v_mst IS NULL`, mở cursor rỗng `WHERE false`.
   - Cuối file bắt buộc có `REVOKE EXECUTE ON PROCEDURE portal_v2.partner_search_v1(text,refcursor) FROM PUBLIC;`.
2. **Đăng ký triển khai & phân quyền**:
   - Thêm `'portal-partner-search-v1'` vào cuối danh sách `ORDER` trong `deploy/render/apply-migrations.py`.
   - Thêm `GRANT EXECUTE ON PROCEDURE portal_v2.partner_search_v1(text,refcursor) TO :"app_role";` trong `src/main/resources/db/grants.sql`.
3. **Java Layers (`Controller → Service → Repository → IDatabaseExecutor`)**:
   - `CateRepository.java`: thêm `public JsonNode partnerSearch(JsonNode params) throws SQLException` gọi `database.executeProcedureToJson("portal_v2.partner_search_v1", Map.of("p_params", params.toString()))`.
   - `CateService.java`:
     - Đổi `@Transactional(rollbackFor = SQLException.class)` → `@Transactional(rollbackFor = Exception.class)`.
     - Trong `read(user, input, operation)`: khi `"search".equals(operation.asText())` và `table_code` thuộc `Set.of("tbldmnhacungcap", "tbldmkhachhang")`, tạo bản sao `params`, xóa khóa `mst` từ input client nếu có (chỉ giữ `user.tax_code` trong `user`), chuẩn hóa `page` và `pageSize`, rồi gọi `repository.partnerSearch(params)`.
     - Mọi `table_code` khác tiếp tục gọi `repository.search(params)` (`public.sp_cate_search`) không thay đổi.
   - Không tạo DTO/record/model mới — dùng thuần `JsonNode` / `ObjectNode`.

### 2.3. Thiết kế FE cho L03

- **File**: `src/views/danhmucchung/dm-nha-cungcap/index.vue` và `src/views/danhmucchung/dm-khachhang/index.vue`.
- **Thay đổi**:
  1. Payload tìm kiếm gửi `POST ${baseUrl}/dm/search`:
     ```js
     const keyword = (this.searchQuery || '').trim()
     const payload = {
       table_code: 'tbldmnhacungcap', // hoặc 'tbldmkhachhang'
       page: this.pagination.page,
       pageSize: this.pagination.pageSize
     }
     if (keyword) payload.keyword = keyword
     ```
     - Bỏ hoàn toàn `mst: this.searchQuery`, `mst_kh_ncc: this.searchQuery`, `ten_congty: this.searchQuery`.
  2. `handleSearch()` luôn đặt `this.pagination.page = 1` trước khi gọi `fetchSuppliers()` / `fetchCustomers()`.
  3. **Stale-response guard (`F-05`)**: dùng `const seq = ++this.requestSeq` và kiểm tra `if (seq !== this.requestSeq) return` trong **cả `try`, `catch` và `finally`** (chỉ đặt `this.loading = false` khi `seq === this.requestSeq`).
  4. **Hồi phục trang vượt biên (`F-05`)**: nếu đang ở `this.pagination.page > 1` mà kết quả trả về `items.length === 0 && total === 0` (ví dụ sau khi sửa/đổi trạng thái làm giảm số trang), tự đặt `this.pagination.page = 1` và gọi lại 1 lần (có chặn lặp lại khi `page === 1`) để tránh hiển thị danh sách trống giả.
  5. Xóa `console.log('API result:', res)` và `console.error(...)` dư thừa.

---

## 3. Thiết kế Chi tiết — L04 (`BE-NV1` + `FE-NV1`)

### 3.1. Mô hình Trạng thái Quyền vào Sổ (Nhất quán 100% giữa `units_v1`, `access_book_v1` và `BookAccessService`)

Dùng đúng một nguồn sự thật từ `commerce.unit c` + `commerce.workspace w` và cấu hình `TRUSTBOOK_EXPORT_DAYS` (mặc định `30` ngày, đồng nhất giữa `BookAccessService` và `PortalActionService`):

| `book_status` | Điều kiện SQL | `expired` | `archived` | `read_only` | `can_enter` | `book_reason` (Chuỗi hiển thị nhất quán) | Hành vi truy cập thực tế của `SubscriptionAccess` |
|---|---|---|---|---|---|---|---|
| `'active'` | Không thuộc `commerce.unit` (đơn vị nền/legacy) HOẶC (`(w.ends IS NULL OR w.ends > now())` và `NOT coalesce(c.read_only, false)`) | `false` | `false` | `false` | `true` | `null` | Đọc + Ghi đầy đủ |
| `'read_only'` | `(w.ends IS NULL OR w.ends > now())` và `coalesce(c.read_only, false)` | `false` | `false` | `true` | `true` | `"Đơn vị đang ở chế độ chỉ đọc vì vượt hạn mức của gói hiện tại."` | Đọc OK; Ghi trả 403 (`code: "book_read_only"`) |
| `'expired'` | `w.ends IS NOT NULL` và `w.ends <= now()` và `w.ends + (exportDays * interval '1 day') > now()` | `true` | `false` | `coalesce(c.read_only, false)` | `true` | `"Gói đã hết hạn. Chỉ xem và xuất dữ liệu trong thời hạn lưu sổ."` | Đọc/Xuất OK (trong cửa sổ `exportDays` ngày); Ghi trả 403 (`code: "book_subscription_expired"`) |
| `'archived'` | `w.ends IS NOT NULL` và `w.ends + (exportDays * interval '1 day') <= now()` | `true` | `true` | `coalesce(c.read_only, false)` | `false` | `"Đã hết thời gian truy cập sổ."` | **Cả Đọc lẫn Ghi đều trả 403 (`code: "book_access_archived"`)** |

> **Tính nhất quán (`F-01`)**: Vì mọi đơn vị `archived = true` đều đồng thời có `expired = true`, `BookAccessService.book()` **bắt buộc kiểm tra `archived` trước tiên** (không phân biệt `write`), đảm bảo cả Đọc lẫn Ghi trên đơn vị đã quá hạn truy cập sổ đều trả đúng `code: "book_access_archived"` và `"Đã hết thời gian truy cập sổ."`.

### 3.2. Hợp đồng API `GET /api/portal/access/units` (Mở rộng chỉ thêm trường — Backward-Compatible)

- **Endpoint**: `GET /api/portal/access/units` *(không đổi route, vẫn được miễn kiểm `SubscriptionAccess` để người dùng luôn xem được danh sách đơn vị và lý do hết hạn)*.
- **Giữ nguyên 100% 8 trường hiện có**: `mst`, `name`, `role`, `create_unit`, `years`, `mode`, `has_manager`, `uses_review`.
- **Thêm 6 trường trạng thái sổ (tách hẳn khỏi `role`)**:
  ```json
  {
    "mst": "9900001011",
    "name": "Đơn vị hết hạn",
    "role": "manager",
    "create_unit": false,
    "years": "2026,2025",
    "mode": "sme",
    "has_manager": true,
    "uses_review": true,
    "book_status": "archived",
    "can_enter": false,
    "expired": true,
    "archived": true,
    "read_only": false,
    "book_reason": "Đã hết thời gian truy cập sổ."
  }
  ```

### 3.3. Mã Lỗi Cấu trúc từ `SubscriptionAccess` & `BookAccessService` (`F-01`, `F-06`)

- **`BookAccessService.book(JsonNode context)`**:
  - Thứ tự kiểm tra bắt buộc (khớp 100% §3.1 — `F-01`):
    1. `if (unit.path("archived").asBoolean())` → `return result.put("code", "book_access_archived").put("error", "Đã hết thời gian truy cập sổ.");` *(cho cả `write = false` và `write = true`)*.
    2. `if (write && unit.path("expired").asBoolean())` → `return result.put("code", "book_subscription_expired").put("error", "Gói đã hết hạn.");`
    3. `if (write && unit.path("read_only").asBoolean())` → `return result.put("code", "book_read_only").put("error", "Đơn vị đang ở chế độ chỉ đọc vì vượt hạn mức của gói hiện tại.");`
  - Tương thích ngược hoàn toàn với `ExportService.java:35-36` và `InvoiceReceiptService.java:84-85` (đều chỉ đọc `has("error")` và `get("error").asText()`).
  - Đổi `@Transactional(rollbackFor = SQLException.class)` → `@Transactional(rollbackFor = Exception.class)`.
- **`SubscriptionAccess.check(String mst, boolean write)`**:
  - Nếu `result.has("error")`: ném `CodedStatusException(HttpStatus.FORBIDDEN, result.path("code").asText("book_access_denied"), result.get("error").asText())`.
  - Vì `CodedStatusException extends ResponseStatusException` và `GlobalExceptionHandler` đã hỗ trợ sẵn `CodedStatusException`, HTTP status vẫn là `403`, JSON body là `{"message": "...", "code": "..."}`.
- **`PortalActionService.units(JsonNode context)` (`F-06`)**:
  - Inject `@Value("${TRUSTBOOK_EXPORT_DAYS:30}") int exportDays` (kiểm tra `exportDays >= 0`, giống `BookAccessService`).
  - Tạo bản sao **`ObjectNode params = context.deepCopy(); params.put("exportDays", exportDays);`** (không biến đổi đối tượng `context` đầu vào) trước khi gọi `repository.units(params)`.
  - Đổi `@Transactional(rollbackFor = SQLException.class)` → `@Transactional(rollbackFor = Exception.class)`.
- **SQL `portal_v2.units_v1` trong `src/main/resources/db/portal-actions-v1.sql`**:
  - Cập nhật tại chỗ (`create or replace procedure portal_v2.units_v1`) để giữ 1 file định nghĩa duy nhất (tương thích `tools/route_trace.py`; `apply-migrations.py` chạy lại idempotent).
  - Thêm `left join commerce.workspace w on w.id = c.workspace` (quan hệ 1-to-0..1 theo PK `commerce.unit.mst` và `commerce.workspace.id`, không nhân bản dòng) và tính 6 cột `book_status`, `can_enter`, `expired`, `archived`, `read_only`, `book_reason` theo bảng §3.1, dùng `v_export_days := greatest(0, coalesce((p_input->>'exportDays')::integer, 30))`.

### 3.4. Thiết kế FE cho L04 (`F-03`, `F-06`, `F-07`)

1. **Module dùng chung mới: `src/utils/unit-switch.js`**:
   - `bookAccessInfo(unit)`: suy luận trạng thái hiển thị chuẩn hóa từ phản hồi unit (tương thích an toàn ngay cả khi trường mới chưa có → mặc định `active` / `canEnter: true`):
     - `archived` → `{ status: 'archived', canEnter: false, label: 'Hết hạn truy cập sổ', tone: 'danger', reason: unit.book_reason || 'Đã hết thời gian truy cập sổ.' }`
     - `expired` → `{ status: 'expired', canEnter: true, label: 'Gói hết hạn (chỉ xem/xuất)', tone: 'warning', reason: unit.book_reason || 'Gói đã hết hạn. Chỉ xem và xuất dữ liệu trong thời hạn lưu sổ.' }`
     - `read_only` → `{ status: 'read_only', canEnter: true, label: 'Chỉ đọc', tone: 'warning', reason: unit.book_reason || 'Đơn vị đang ở chế độ chỉ đọc vì vượt hạn mức của gói hiện tại.' }`
     - `active` → `{ status: 'active', canEnter: true, label: 'Đang hoạt động', tone: 'ok', reason: '' }`
   - `verifyUnitEntry(targetMst, fetchUnits = ...)`:
     - Gọi mới `GET /portal/access/units` (`{ localErrors: true }`) để kiểm tra trạng thái **thời điểm hiện tại** (bắt trọn race condition khi sổ vừa hết hạn hoặc quyền vừa bị thu hồi *sau* khi trang đã tải danh sách).
     - Trả về `{ ok: true, unit, units }` nếu đơn vị tồn tại và `canEnter === true`.
     - Nếu đơn vị không còn trong danh sách → `{ ok: false, code: 'unit_access_revoked', units, reason: 'Quyền vào đơn vị này đã bị thu hồi.' }`.
     - Nếu `canEnter === false` (`archived`) → `{ ok: false, code: 'book_access_archived', unit, units, reason: info.reason }`.
     - Nếu lỗi mạng/server → `{ ok: false, code: 'verify_failed', reason: 'Không kiểm tra được tình trạng quyền vào sổ. Vui lòng thử lại.' }`.

2. **Màn `src/views/portal/Units.vue`**:
   - Bảng danh sách đơn vị tách thành **2 cột riêng biệt**:
     - Cột **Vai trò** (`label="Vai trò"`): chỉ hiển thị `Quản trị đơn vị` / `Kế toán` (`roleName(row.role)`).
     - Cột **Tình trạng sổ** (`label="Tình trạng sổ"`, `min-width="220"`): hiển thị nhãn trạng thái (`Đang hoạt động`, `Chỉ đọc`, `Gói hết hạn (chỉ xem/xuất)`, `Hết hạn truy cập sổ`) và **hiển thị trực tiếp dòng lý do (`reason`) ngay dưới nhãn** khi `reason` khác rỗng (đặc biệt với đơn vị `archived` như `9900001011`).
   - Cột **Thao tác** (`width="84"`):
     - **BẮT BUỘC giữ nguyên `<row-action>` dạng icon** (không dùng nút chữ như `'Áp dụng'}}` để bảo toàn tuyệt đối ràng buộc `ProductWave4.spec.js:201`).
     - Nếu đang là đơn vị & năm hiện tại → `<row-action icon="el-icon-circle-check" label="Đang làm việc" tone="current" disabled />`.
     - Ngược lại (`F-07`) → `<row-action :icon="canEnter(row) ? 'el-icon-right' : 'el-icon-lock'" :tone="canEnter(row) ? '' : 'danger'" :label="canEnter(row) ? 'Áp dụng' : 'Hết hạn truy cập sổ'" :disabled="switching" @click="choose(row)" />` (vẫn bấm được để chạy `choose(row)` kiểm tra live và hiện thông báo lý do rõ ràng).
   - **Tránh request 403 thừa trên `/portal/units` (`F-03`)**: chỉ mount `<unit-workload>` khi `!peopleMode && activeYear && !noUnit && current && canEnter(current)` (tránh trường hợp đơn vị gốc bị `archived` phát sinh request `GET /portal/access/workload` trả 403 không cần thiết ngay trên màn đơn vị).
   - Phương thức `async choose(rowOrMst)` (`F-06`):
     - Chặn bấm đúp bằng cờ `this.switching = true`.
     - Xác định `targetMst` và `chosenYear = this.years[targetMst]`.
     - Gọi `verifyUnitEntry(targetMst)` (luôn lấy dữ liệu mới nhất từ `GET /portal/access/units`).
     - Khi nhận `result.units`: cập nhật `this.units = result.units` và đồng bộ `this.years` theo nguyên tắc **giữ nguyên năm đang chọn `this.years[u.mst]`** nếu năm đó vẫn nằm trong `u.years` mới (chỉ đổi về năm đầu tiên nếu năm cũ không còn hợp lệ).
     - Nếu `!result.ok`:
       - **TUYỆT ĐỐI KHÔNG gọi `setUnit(...)`** và **KHÔNG thay đổi `this.active` / `this.activeYear`** → giữ nguyên 100% đơn vị và năm tài chính đang làm việc!
       - Gán `this.notice = 'Không thể chuyển sang đơn vị ' + targetMst + ': ' + result.reason` (hiển thị tại `p[data-testid="unit-notice"][role="alert"]`) và gọi `this.$message.warning(this.notice)`.
       - Kết thúc tại `/portal/units` (không reload, không rời trang).
     - Nếu `result.ok`:
       - Chọn năm hợp lệ (`chosenYear` nếu nằm trong `result.unit.years`, ngược lại năm đầu tiên trong `result.unit.years`).
       - Gọi `setUnit(targetMst, validYear)`, chuyển `window.location.hash = '/dashboard'` và `window.location.reload()`.

3. **Đồng bộ các điểm vào sổ khác & Guard chống lặp reload (`F-03`, `F-06`)**:
   - **Ràng buộc test tĩnh FE (`F-06`)**: Khi sửa `Service.vue` và `EnterBook.vue` (cũng như `Units.vue`), **KHÔNG** dùng các ký tự cấm `[—–−→·“”]`, emoji, CSS gradient, box-shadow mờ hoặc màu vùng tím để đảm bảo `tests/unit/portal-style.spec.js`, `tests/unit/components/ProductWave1.spec.js` và `ProductWave4.spec.js` đạt 100%.
   - **`src/views/portal/EnterBook.vue`**: kiểm tra `bookAccessInfo(unit).canEnter` sau khi tải `/portal/access/units`; nếu `false`, không gọi `setUnit`, hiển thị `this.message = info.reason`.
   - **`src/permission.js` (`enterOnlyUnit`)**: nếu người dùng chỉ có 1 đơn vị nhưng `!bookAccessInfo(unit).canEnter`, không tự động nhảy vào `/dashboard` (trả `false`).
   - **`src/views/portal/UnitWorkload.vue`**: trong `async open(row, item)`, xác minh qua `await verifyUnitEntry(row.mst)` trước khi gọi `setUnit`; nếu bị từ chối thì giữ nguyên đơn vị hiện tại và hiện `$message.warning(...)`.
   - **`src/views/commerce/Service.vue` (`F-06`)**: chuyển `openBook(u)` thành `async openBook(u)` gọi `await verifyUnitEntry(u.mst)` trực tiếp (cập nhật `this.books = result.units` khi có); nếu `!result.ok`, không gọi `setUnit`, hiển thị thông báo lý do và giữ nguyên đơn vị hiện tại.
   - **`src/utils/request.js` (`F-03`)**:
     - Khi gặp `403` với `code === 'book_access_archived'`:
       - Kiểm tra xem đã ở màn đơn vị chưa bằng regex chuẩn hóa: `const onUnitsPage = /^#?\/portal\/units(?:$|[/?#])/.test(window.location.hash || '')`.
       - Nếu `!onUnitsPage && !unitRevoked`: đặt `unitRevoked = true`, chỉ gọi `setUnit('')` nếu `delegatedUnit()` khác rỗng (thoát khỏi đơn vị ủy quyền đã hết hạn), lưu `sessionStorage.setItem('tb-unit-notice', response.data.message || 'Đã hết thời gian truy cập sổ.')`, đặt `window.location.hash = '/portal/units'` và gọi `window.location.reload()`.
       - Nếu đã ở màn đơn vị (`onUnitsPage === true`), không reload vòng lặp, trả `Promise.reject(error)`.
   - **`src/views/portal/Dashboard.vue`**: lưu `this.errorMessage` từ `e.response.data.message` (nếu có) và hiển thị bên cạnh thông báo lỗi tải dữ liệu để mọi lỗi 403 không bị nuốt thành câu chung chung.

---

## 4. Tiêu chí Nghiệm thu (Acceptance Criteria)

| Mã AC | Phạm vi | Điều kiện đạt bắt buộc |
|---|---|---|
| **AC-L03-1** | BE + FE | Tìm kiếm Nhà cung cấp (`tbldmnhacungcap`) theo **tên đầy đủ** (`"Nhà cung cấp thử 7"`), **một phần tên** (`"thử 7"`, không phân biệt hoa thường), và **MST đối tác** (`"9900000007"`) đều trả đúng bản ghi và `total` khớp danh sách. |
| **AC-L03-2** | BE + FE | Tìm kiếm Khách hàng (`tbldmkhachhang`) hoạt động đồng nhất theo cùng quy tắc `OR` (tên hoặc MST đối tác). |
| **AC-L03-3** | BE + FE | Tìm mới khi đang ở **trang 2** tự động reset về `page = 1`; phân trang trên tập kết quả lọc giữ đúng `total` và thứ tự ổn định (`ORDER BY id ASC`), không lặp/sót dòng giữa các trang; guard `requestSeq` hoạt động ở cả `try`/`catch`/`finally`. |
| **AC-L03-4** | BE Security | **Cô lập tenant (Cross-MST isolation)**: Tạo 2 nhà cung cấp cùng tên ở 2 đơn vị `MST-A` và `MST-B`; khi tìm dưới phiên `MST-A` (kể cả body gửi giả `mst: "MST-B"`), chỉ trả dòng thuộc `MST-A`, tuyệt đối không lộ dữ liệu `MST-B`. |
| **AC-L03-5** | BE Compat | Ký tự đặc biệt `%`, `_`, `\` trong từ khóa tìm kiếm được escape literal; `trang_thai` rỗng/sai kiểu và `page`/`size` sai kiểu không gây lỗi 404; payload cũ (`mst_kh_ncc == ten_congty`) vẫn tìm `OR` đúng; các `table_code` khác trên `/api/dm/search` không bị ảnh hưởng. |
| **AC-L04-1** | BE + FE | `GET /api/portal/access/units` trả đủ 8 trường cũ + 6 trường mới (`book_status`, `can_enter`, `expired`, `archived`, `read_only`, `book_reason`) tách bạch với `role`; danh sách trên `Units.vue` hiển thị riêng **Vai trò** và **Tình trạng sổ**, nêu rõ lý do ngay trên dòng với đơn vị hết hạn (`9900001011`). |
| **AC-L04-2** | BE + FE | Khi chọn chuyển sang đơn vị hết hạn truy cập sổ (`archived`, ví dụ `9900001011`), kể cả trường hợp sổ **vừa chuyển sang `archived` sau khi trang đã tải danh sách** (race case), FE **không gọi `setUnit`**, giữ nguyên 100% đơn vị và năm tài chính đang làm việc, đồng thời hiển thị rõ lý do. |
| **AC-L04-3** | BE + FE | Khi chọn đơn vị còn hạn (`active`, ví dụ `9900001014`) hoặc còn quyền xem (`expired` trong cửa sổ xuất dữ liệu / `read_only`), chuyển đơn vị thành công và mở đúng ngữ cảnh MST & năm tài chính. |
| **AC-L04-4** | BE + FE | `BookAccessService.book()` kiểm tra `archived` trước `expired`, nên `SubscriptionAccess` trả HTTP 403 kèm `code: "book_access_archived"` cho **cả Đọc lẫn Ghi** trên đơn vị `archived` (và `book_subscription_expired` / `book_read_only` cho thao tác Ghi trên đơn vị `expired` / `read_only`); `request.js` tự hồi phục về `/portal/units` không vòng lặp (kể cả `#/portal/units?...`); `EnterBook`, `permission.js`, `UnitWorkload`, `Service.vue` đều chặn vào sổ `archived` bằng kiểm tra live. |
| **AC-ARCH** | BE + FE Gates | BE: `java tools/ArchitectureCheck.java --base 9a43b640` & `--all` = 0 vi phạm, `python tools/test_architecture.py` PASS, `RouteContractTests` (198 routes) PASS, `PartnerSearchTests` & `PortalAccessTests` chạy thực (`Tests run > 0, Skipped = 0`) trên DB test cô lập (`trustbook_test` hoặc `trustbook_agent_test`, KHÔNG chạm `qn_acc`) PASS, `mvn -DskipTests package` PASS. FE: `npx.cmd eslint --no-ignore` 0 lỗi trên mọi file chạm tới, `npm.cmd run test:unit` (gồm `ProductWave1`, `ProductWave4`, `portal-style`, `request-revoked`, `request-scope` & test mới) PASS, `npm.cmd run build:prod` PASS. |

---

## 5. An toàn, Bảo mật & Quay lui (Rollback)

- **Tenant isolation**: `portal_v2.partner_search_v1` chỉ đọc MST từ `p_input #>> '{user,tax_code}'` do interceptor server xác thực; không bao giờ tin `p_input->>'mst'`.
- **SQL injection**: 0 dynamic SQL (`EXECUTE format`), phân nhánh bảng bằng whitelist tĩnh, escape ký tự wildcard `%`, `_`, `\`, phòng thủ cast kiểu số bằng whitelist/regex.
- **Quyền DB**: Mọi procedure mới có `REVOKE EXECUTE ... FROM PUBLIC` và `GRANT EXECUTE ... TO :"app_role"` trong `grants.sql`; tuyệt đối không ghi vào `qn_acc`.
- **Transaction**: Đổi `CateService`, `PortalActionService`, `BookAccessService` sang `@Transactional(rollbackFor = Exception.class)`.
- **Rollback**: Migration hoàn toàn bổ sung/idempotent (`CREATE OR REPLACE PROCEDURE`). Quay lui chỉ cần: (1) chạy lại `portal-actions-v1.sql` bản `9a43b640`, (2) `DROP PROCEDURE IF EXISTS portal_v2.partner_search_v1(text, refcursor)`, (3) revert commit BE/FE. Không có thay đổi DDL bảng hay mất dữ liệu.
