# PLAN-PHASE-B — Lộ trình Triển khai Phần B (`BE-04` → `BE-NV1..5` & FE Phần B)

| Thuộc tính | Giá trị |
|---|---|
| **Chương trình** | TrustBook Cloud v2 — Chứng từ, Hóa đơn & Lỗi Portal (Phần B) |
| **Mốc nền hiện tại** | FE `klkt-accouting-web-v2`: `805ce395f7cbea802d7e08ed16aa795e057180cf` (đã merge PR #1 Phần A, PR #2 B1, PR #3 B2, PR #4 B3) · BE `klktaccouting-v2`: `8ff2e27b5302000f8bedeafc616d341cb3de27c7` (đã merge PR #1 `BE-04`, PR #2 B1, PR #4 `PORTAL_REV` B1, PR #5 B2, PR #6 `PORTAL_REV` B2, PR #7 B3, PR #8 `PORTAL_REV` B3). Đã áp migration B1–B3 lên local & Aiven. Đã phát hành lên `main`: BE PR #9 `fe1b13db`, FE PR #5 `80a2bbe6` (14/12/2026) |
| **Trạng thái** | `ACTIVE` · `BE-04`, `B1 (FEAT-PORTAL-L03-L04)`, `B2 (FEAT-VOUCHER-NUM-01)` và `B3 (FEAT-VOUCHER-DATA-01)` đã đóng & nghiệm thu UAT. Đợt tiếp theo: **`B4 (FEAT-INVOICE-TAX-01)`**, chưa có SPEC, chưa qua Human Gate 1. Còn nợ: chạy test tích hợp DB của B1–B3 trên DB test cô lập, xem [bảng tiến độ](v2-spec-ke-hoach-chung-tu-va-hoa-don.md#tiến-độ-và-bàn-giao) | · 16/12/2026: thêm đợt sửa theo yêu cầu mới, xem mục 4
| **Ngày lập** | 2026-12-13 |
| **Quy chuẩn áp dụng** | `AGENTS.md` (12 nguyên tắc SSOT), `klktaccouting-v2/AGENTS.md` (`Controller → Service → Repository → IDatabaseExecutor → procedure`, `JsonNode`, `ArchitectureCheck.java`), 2 Human Gates, Concurrency Cap ≤ 2, Reviewer Chat worker (`--mode chat --output artifact`) |

---

## 0. Tiền điều kiện `BE-04`: ĐÃ ĐÓNG (`9a43b640`)

Mốc `BE-04` đã hoàn tất kiểm thử, qua Antigravity Independent Review Vòng 1 (`approved` trên `791bbd93`), xanh CI `Backend architecture` (2/2) và được PO nghiệm thu + merge vào `feature/trustbook-commerce` của `klktaccouting-v2` (PR [#1 `trustbook-api`](https://github.com/bnducgiang90/trustbook-api/pull/1), `mergeCommit`: `9a43b640b51d0efcedb2801895671253f0daab30`, 13/12/2026 19:15 +07:00).

| Hạng mục `BE-04` | Trạng thái | Ghi nhận chốt mốc |
|---|---|---|
| **1. Nghiệm thu đăng nhập local (`BE-04d`)** | **Hoàn thành** | PO nghiệm thu 4/4 mục trên `http://localhost:9528`; đã sửa CORS 400 cho body rỗng tại `SchemaValidationFilter` + 5/5 unit tests (`SchemaValidationFilterCorsTests`). |
| **2. Kiểm chứng kiến trúc & build (`BE-04b/c`)** | **Hoàn thành** | JDK 17.0.12: `ArchitectureCheck --base 63ff61a` (173 files, 0 vi phạm), `--all` (188 files, 0 vi phạm), `test_architecture.py` (3/3), `mvn -DskipTests package`, non-DB tests PASS (Codex 83/83, Antigravity 8/8 gồm `RouteContractTests` 198 routes), sửa 2 dòng font UTF-8. |
| **3. Khóa mốc Git nền (`be04_base_commit`)** | **Hoàn thành** | `be04_base_commit` = `9a43b640b51d0efcedb2801895671253f0daab30` trên `klktaccouting-v2` (`feature/trustbook-commerce`). Mọi nhánh `BE-NV1..5` mở sạch từ mốc này. |

---

## 1. Bảng Lộ trình 5 Đợt Phần B (`BE-NV1..5` + FE Phần B)

Mỗi đợt gồm **cặp BE + FE** đi qua đúng quy trình: `SPEC + PLAN` → **Antigravity Design Review (Chat worker)** → **Human Gate 1** (`spec_commit`) → **Codex Implement** (BE chạy trên DB test cô lập + `ArchitectureCheck.java` + `mvn test`; FE chạy `eslint --no-ignore` + `test:unit` + `build:prod`) → **Antigravity Independent Code Review (Chat worker, tối đa 2 vòng)** → **Human Gate 2** (UAT & Merge).

| Đợt | Feature ID đề xuất | Phụ thuộc | Risk Tier | Phạm vi BE (`klktaccouting-v2`) | Phạm vi FE (`klkt-accouting-web-v2`) | Tiêu chí kết thúc (DoD) |
|---|---|---|---|---|---|---|
| **B1** | `FEAT-PORTAL-L03-L04` (`BE-NV1` + `FE-NV1`) | `BE-04` đóng | Medium–High | **L03**: lọc `OR` theo tên công ty hoặc MST đối tác trong đúng `mst`, đếm `total` & phân trang đồng nhất.<br>**L04**: `GET /portal/access/units` tách riêng `role` với `access_status`/`access_reason`; `setUnit` trả lỗi có lý do khi sổ hết hạn (trước hoặc sau khi tải danh sách). | **L03**: `dm-nha-cungcap/index.vue` bỏ gửi trùng từ khóa ép `AND`, reset `page = 1` khi tìm mới.<br>**L04**: `Units.vue` hiển thị riêng vai trò & tình trạng sổ (hiện lý do ngay trên danh sách), giữ nguyên MST/năm đang làm việc khi `setUnit` lỗi. | Đóng trọn **Đợt 1** (`L01`–`L04` đều đạt; `L01`/`L02` đã xong tại `598821dc`). Truy ngược bảng cân đối → sổ TK → hạch toán → chứng từ gốc giữ đúng MST & kỳ. |
| **B2** | `FEAT-VOUCHER-NUM-01` (`BE-NV2` + `FE-NV2`) | `BE-04` đóng | **High** | Kiểm kê dãy số cũ của cả luồng chung (`uat-workflow.sql`) & luồng mua hàng (`purchase-ledger.sql`); cấp `voucher_number` (`PC26-2`) theo `(mst, year, kind)` khi **duyệt** (`review_decide_v1`); cấp `stt_gs` theo `(mst, year)` khi **ghi sổ thành công** (`post_voucher`); khóa đồng thời, idempotency khi retry; cấm tái sử dụng & cấm đánh lại số đã ghi sổ/khóa kỳ (kể cả Admin). | Hiển thị `voucher_number` & `stt_gs` thật từ API lên đầu phiếu (`Drafts.vue`, `VoucherReviews.vue`, Sổ chứng từ) thay cho nhãn `Chưa cấp`; tùy chọn `Hiện số chứng từ` chỉ điều khiển hiển thị. | Tách dãy 2 MST / 2 năm / 2 loại phiếu; pass test duyệt/ghi đồng thời, hủy nháp, ghi lỗi thử lại, nhập lùi ngày, chặn Admin đánh lại số kỳ khóa; giữ nguyên số lịch sử & `HDR_ID`. |
| **B3** | `FEAT-VOUCHER-DATA-01` (`BE-NV3` + `FE-NV3`) | `BE-04` đóng | **High** | Bổ sung `email` vào `PARTNERS` & lưu `email` trên chứng từ; bảng/API lưu **nhiều cặp (Số TK – Ngân hàng)** theo MST đối tác dùng chung KH/NCC; thêm cờ `requires_detail` vào `/dm/accounts`; kiểm soát phía server: khóa `hinhThucTT = 'TM'` cho phiếu tiền mặt, bắt buộc chi tiết TK, kiểm tra tổ hợp `(mst, ma_kho, ma_nhom, ma_vattu)`, tách cột `don_gia_ban`/`thanh_tien_ban` khỏi giá vốn xuất kho. | Chọn nhiều cặp `(Số TK – Ngân hàng)` theo MST đối tác; tự điền `email` từ `/portal/partners`; dùng `requires_detail` từ `/dm/accounts`; bổ sung trường tách `Đơn giá bán / Thành tiền bán` trên luồng bán hàng (tương thích nháp cũ). | Lưu & mở lại đủ 4 loại phiếu (tiền mặt, ngân hàng, mua nhập kho, bán xuất kho); pass ca đối tác 2 vai trò, 2 TK ngân hàng, vật tư trùng mã, nháp phiên bản cũ & chặn sai phạm ở BE. |
| **B4** | `FEAT-INVOICE-TAX-01` (`BE-NV4` + `FE-NV4`) | `B3` (`BE-NV3` nguồn giá bán & dòng) | **High** | Danh mục DB `Hàng hóa chịu thuế` (`code`, `name`, `tax_rate`); schema & API **phân bổ N:N** cấp dòng nguồn ↔ dòng hóa đơn (đã phân / còn lại, khóa đồng thời 2 người cùng phân, chống nhân đôi khi retry, truy 2 chiều); gom theo cặp `(hóa đơn, thuế suất)`, làm tròn `HALF_UP` + phân bổ phần dư lớn nhất (phá hòa ổn định); tôn trọng thuế chính thức trên hóa đơn mua hợp pháp & khớp `Nợ 1331` / `Có 33311`. | Nối danh mục DB `Hàng hóa chịu thuế`; tự điền `invoiceOut.tienHang` từ **thành tiền bán** (đã tách giá vốn); giao diện phân bổ N:N + truy 2 chiều; bổ sung `Hình thức phân bổ`; đồng bộ hiển thị làm tròn phần dư lớn nhất. | Đạt 5/5 phép thử thuế mục 5 (`925.926×8%=74.074`, `10.006+10.004×8%→801+800`, `105×10%→11`, 2 thuế suất/2 hóa đơn, giá vốn ≠ giá bán), nhiều phiếu ↔ nhiều hóa đơn & concurrency. |
| **B5** | `FEAT-EINV-PENDING-01` (`BE-NV5` + `FE-NV5`) | `B2` + `B4` + **2 đầu vào Kế toán trưởng** | **High** | Tách `posting_status` & `invoice_status`; ghi sổ bán hàng chờ phát hành khi đủ căn cứ tối thiểu; API danh sách "Đã ghi sổ · Chờ phát hành hóa đơn" có lọc & cảnh báo sắp đến hạn/quá hạn; phân quyền bổ sung Mẫu/Ký hiệu/Số/Ngày HĐ sau phát hành (kể cả kỳ đã khóa khi không đổi số liệu kế toán/thuế) + audit log trước/sau; đổi tiền/thuế sau khóa kỳ phải đi qua chứng từ điều chỉnh. | Giao diện nhập căn cứ chờ phát hành; màn theo dõi cảnh báo sắp đến hạn / quá hạn & mở phiếu trực tiếp; luồng bổ sung thông tin HĐĐT sau phát hành theo phân quyền; luồng lập chứng từ điều chỉnh cho kỳ đã khóa. | Kế toán chạy trọn 1 vòng mua + 1 vòng bán (nháp → duyệt → ghi sổ → báo cáo → phiếu gốc); pass ca đủ/thiếu căn cứ, phát hành sau khóa kỳ đúng/sai quyền, kiểm tra số dư/thuế/audit. |

---

## 2. Hai Đầu vào Nghiệp vụ Cần Kế toán trưởng Chốt Sớm (Chặn Đợt B5)

Để không bị tắc khi tới Đợt B5, nên gửi yêu cầu Kế toán trưởng cung cấp song song ngay từ khi chạy B1–B3:
1. **Bộ căn cứ tối thiểu** theo từng tình huống bán hàng chờ phát hành hóa đơn và cách ghi nhận tham chiếu để người duyệt kiểm tra.
2. **Quy tắc xác định hạn lập hóa đơn** theo từng tình huống và **ngưỡng bắt đầu cảnh báo** (sắp đến hạn / quá hạn) kèm bộ ca UAT mẫu.

---

## 3. Chiến lược Thực thi & Quản trị Concurrency (Giới hạn ≤ 2 Worker)

1. **Thứ tự khuyến nghị ít rủi ro nhất**:
   - **Bước ngay bây giờ (15/12/2026)**: viết `SPEC` + `PLAN` đợt **`B4`** rồi trình Human Gate 1. `BE-04` và B1–B3 đã đóng.
   - **Mở đợt đầu tiên của Phần B**: **`B1` (`BE-NV1` + `FE-NV1` cho L03 & L04)** — phạm vi gọn nhất, giúp khóa sạch 4/4 lỗi portal Đợt 1 và kiểm chứng nhịp vận hành quy trình 2 Human Gates trên **repo BE (`klktaccouting-v2`)** kèm `ArchitectureCheck.java` + DB test cô lập!
   - Sau `B1`, triển khai tuần tự **`B2`** (cấp số) → **`B3`** (đối tác/chi tiết/giá bán) → **`B4`** (N:N & thuế) → **`B5`** (chờ phát hành & kỳ khóa).
2. **Tối ưu thời gian trong giới hạn Concurrency Cap ≤ 2**:
   - Trong mỗi đợt, ngay khi hợp đồng JSON (`SPEC.md`) qua **Human Gate 1**, có thể chạy song song tối đa **2 Codex worker** (1 ở `klktaccouting-v2` + 1 ở `klkt-accouting-web-v2` trên 2 repo hoàn toàn rời nhau), sau đó nối kiểm thử tích hợp trên DB test cô lập trước khi vào **Human Gate 2**.
   - Tất cả vòng Design Review và Independent Code Review tiếp tục chạy bằng **Antigravity Chat worker riêng (`--mode chat --output artifact`)** theo đúng chuẩn đã vận hành trơn tru ở Phần A.
3. **Kiểm tra quay lui bắt buộc (Mục 10.3)**:
   - Mọi migration SQL của `BE-NV1..5` phải theo hướng bổ sung, đăng ký đúng thứ tự trong `deploy/render/apply-migrations.py` và `src/main/resources/db/grants.sql`, chạy kiểm thử trên **DB test cô lập** (`localhost:5433/trustbook_agent_test`, role `trustbook_agent`) và chạy `java tools/ArchitectureCheck.java` trước khi bàn giao.

---

## 4. Đợt sửa theo yêu cầu mới (`docs/input`, ngoài lộ trình B1 đến B5)

| Đợt | Feature ID | Trạng thái ngày 16/12/2026 |
|---|---|---|
| 1 | `FEAT-VOUCHER-ENTRY-01` (sửa nhập chứng từ) | BE [PR #11](https://github.com/bnducgiang90/trustbook-api/pull/11) (`f1a23c7`) và FE PR #7 (`01c8956`) đã merge vào `feature/trustbook-commerce` ngày 16/12/2026. **Chưa review độc lập, chưa thử quyền bằng role ứng dụng, chưa nghiệm thu, chưa áp migration lên Aiven, chưa vào `main`.** [PLAN](features/FEAT-VOUCHER-ENTRY-01/PLAN.md) |
| 2 | `FEAT-PARTNER-MERGE-01` (gộp khách hàng và nhà cung cấp) | SPEC duyệt tại Human Gate 1 (Rev 1.1, `32484c5`). BE đã viết mã, `mvn test` 257/0 lỗi trên DB test bằng role owner, chờ review. Phần role ứng dụng của AC-16 chuyển sang UAT: `tools/app_role_check.sql` và `UAT-RUNBOOK.md`, chưa chạy. FE chưa bàn giao. Chưa nghiệm thu, chưa áp Aiven, chưa vào `main`. [PLAN](features/FEAT-PARTNER-MERGE-01/PLAN.md) |
