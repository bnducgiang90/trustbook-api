# TrustBook Cloud · Quy tắc backend v2

Áp dụng khi thiết kế, viết code và review toàn bộ backend, kể cả API cũ, import/export, xác thực, báo cáo, interceptor và job. Các package phẳng `purchase`, `portal`, `commerce` và các truy vấn Java hiện hữu là phần cần chuyển đổi. Không lấy chúng làm mẫu cho code mới.

## Chỉ mục tài liệu

- [be-routes.md](docs/be-routes.md): route → handler → màn FE gọi, mã `Cxxx`. Số dòng theo mốc `63ff61a`. Tìm theo route, không đọc cả file.
- [be-call-paths.md](docs/be-call-paths.md): route/job → Service → Repository → procedure, quyền staff, transaction. Nối với be-routes bằng mã `Cxxx`.
- [v2-hien-trang.md](docs/v2-hien-trang.md): đối chiếu màn FE cũ, API, bảng và procedure trong `public` (khảo sát 01/12/2026).
- [PLAN-PHASE-B.md](docs/PLAN-PHASE-B.md): phạm vi, phụ thuộc và tiêu chí kết thúc các đợt B1–B5. SPEC/PLAN từng đợt ở `docs/features/<FEATURE_ID>/`.

## Theo dõi spec và kế hoạch

- Mỗi spec/plan phải có trạng thái ở đầu tài liệu, ngày cập nhật, người phụ trách, việc đã xong, bằng chứng và bước tiếp theo. Ghi riêng trạng thái đặc tả, kế hoạch, triển khai và nghiệm thu.
- Khi nhận việc, đọc tiến độ trước, xác nhận đúng mốc Git và đánh dấu dòng đang làm. Với chứng từ, hóa đơn, L01–L04 và chuyển đổi BE, dùng [bảng tiến độ chung](docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md#tiến-độ-và-bàn-giao). Khi sửa cả FE và BE, ghi cả hai mốc tại đây.
- Sau mỗi mốc, khi bị chặn và trước khi bàn giao, cập nhật đúng dòng trong cùng đợt thay đổi. Ghi tên người/agent, ngày, file hoặc PR, test đã chạy và kết quả, việc còn lại và điểm tiếp tục cụ thể. Thêm một dòng nhật ký khi bàn giao. Giữ tiến độ của người khác.
- Chỉ đánh dấu hoàn thành khi đủ tiêu chí và bằng chứng. Nếu còn chờ test, UAT hoặc quyết định, ghi rõ đang chờ gì và ai xác nhận. Với lượt chỉ đọc, báo nội dung cần cập nhật trong chat.

## Trước khi sửa

1. Đọc `git status -sb`, README và spec liên quan. Giữ thay đổi đang có của người khác. Với chứng từ hoặc hóa đơn, mục 1–7 của tài liệu trên quy định nghiệp vụ và nghiệm thu, mục 8–9 quy định kiến trúc và trình tự chuyển đổi. [Mục 10](docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md#10-nhiệm-vụ-be-từ-refactor-đến-bàn-giao) giao BE làm trước và quy định kiểm thử tương thích với FE hiện tại, đối soát và quay lui.
2. Lần theo FE hoặc tác vụ gọi đến DB. Ghi ngắn gọn trong kế hoạch tên API/job → Service → Repository → procedure, quyền, MST, năm, transaction và các bên bị ảnh hưởng.
3. Với code cũ, chuyển từng luồng có kiểm thử đối chiếu. Không nhân bản cách làm cũ, mở rộng phạm vi refactor hoặc hạ quy tắc để vượt kiểm tra. Nếu có xung đột với hợp đồng hiện hành, nêu rõ chỗ cần quyết định.

## Kiến trúc bắt buộc

Đặt package dưới `org.klkt.klktaccouting` theo **tầng trước, nghiệp vụ sau**. Ví dụ cho mua hàng:

| Vị trí | Trách nhiệm |
|---|---|
| `controller.purchase.PurchaseController` | Nhận HTTP, đọc path/query/body, chuyển ngữ cảnh đã xác thực cho Service, trả đúng hợp đồng HTTP. Không gọi Controller khác, Repository hay executor. |
| `service.purchase.PurchaseService` | Kiểm tra JSON, quyền và nghiệp vụ, điều phối Repository, quản lý transaction. Không phụ thuộc Controller, HTTP, JDBC hoặc executor. |
| `repository.purchase.PurchaseRepository` | Nhận và trả JsonNode, gọi procedure tên cố định có schema qua IDatabaseExecutor. Không phụ thuộc Controller hoặc Service. |
| `core.database` | Hạ tầng kết nối, tạo CALL, bind tham số, đọc cursor, chuyển kết quả. Chỉ tầng này được thao tác JDBC. Không chuyển SQL nghiệp vụ vào đây. |
| `src/main/resources/db/` | Migration có phiên bản cho PostgreSQL procedure, quyền EXECUTE, kiểm tra toàn vẹn và khóa dòng. Function hiện có chỉ được dùng nội bộ phía DB. |

- Job, filter và interceptor cần dữ liệu phải qua Service. Mọi đọc/ghi nghiệp vụ đều qua procedure, kể cả kiểm tra quyền, tra cứu và phân trang. Không dùng SQL trong Java, enum, annotation hay chuỗi ghép. Cấm JdbcTemplate, truy vấn ORM, `executeQuery*`, `executeNonQuery` và gọi function trực tiếp.
- Trong Repository, truyền tên procedure dưới dạng literal `"schema.ten_thu_tuc"` hoặc hằng `static final String` khai báo cùng lớp bằng literal đó. Bind giá trị riêng. Không nhận tên thủ tục hoặc SQL từ client.

## Hợp đồng JsonNode

- Body JSON nghiệp vụ, đầu vào và kết quả nghiệp vụ của Service/Repository dùng `com.fasterxml.jackson.databind.JsonNode`. Mẫu chữ ký ở cả hai tầng là `public JsonNode save(JsonNode params) throws SQLException`. Với tham số riêng cho ngữ cảnh, dùng JsonNode do phía server tạo. Controller có thể dùng kiểu HTTP, path/query vô hướng và `ResponseEntity<JsonNode>`.
- Không tạo DTO, lớp Request/Response, record nghiệp vụ, kiểu lồng như `PurchaseController.Command`, hoặc truyền payload bằng Map, List, Object hay chuỗi JSON. Dùng ObjectNode/ArrayNode để dựng cây. Map kỹ thuật chỉ dùng nội bộ khi bind executor cũ. Serialize JSON tại biên DB. Trả JsonNode cho Service.
- Kiểm tra kiểu và trường bắt buộc. Phân biệt thiếu, null, chuỗi rỗng và 0. Dùng BigDecimal cho tiền. Giữ chính xác phần thập phân, mã và MST có số 0 đầu. Giữ đường dẫn, HTTP status, mã lỗi, tên trường, kiểu tiền, mảng/object, thứ tự và phân trang của FE theo hợp đồng đã chốt.
- Với procedure mới, mô tả input/output, trường bắt buộc, kiểu, null, ví dụ và ca lỗi. Kiểm chứng [executeProcedureToJson](src/main/java/org/klkt/klktaccouting/core/database/impl/PostgresExecutor.java) trên PostgreSQL test trước khi dùng làm mẫu. Thử `IN p_params text` chứa JSON và `INOUT p_result refcursor` ở cuối, gồm ca OUT cursor có dữ liệu khi JDBC execute trả false. Đây là hợp đồng đề xuất cần kiểm chứng.

## Toàn vẹn và kiểm thử

- Service xác định user, MST, năm và quyền từ phiên và phạm vi đã kiểm tra. Không cho JSON client ghi đè. Thử sai đơn vị/năm, thiếu quyền và kỳ khóa.
- Một thao tác ghi dùng một transaction tại Service. Rollback cả SQLException dạng checked và lỗi nghiệp vụ trả bằng JSON sau khi đã ghi. Đọc hết cursor trong transaction. Procedure không tự commit giữa chừng.
- Kiểm tra đồng thời và thử lại khi cấp số, duyệt, ghi sổ, phân bổ và khóa kỳ. Bảo đảm cùng yêu cầu chỉ có một kết quả. So sánh dữ liệu trước/sau khi gây lỗi giữa các bước.
- Khi sửa luồng chứng từ, kiểm tra riêng số chứng từ lúc duyệt theo MST/năm/loại phiếu và STT lúc ghi sổ theo MST/năm. Không cấp số cho nháp hoặc dùng lại số đã cấp. Tách trạng thái ghi sổ với phát hành hóa đơn. Kiểm tra tiền bán theo giá bán và làm tròn thuế HALF_UP theo từng nhóm thuế suất trên từng hóa đơn, phân bổ chênh lệch theo phần dư lớn nhất.
- Trước migration, khởi động có ghi dữ liệu hoặc test tích hợp, xác minh đích DB test cô lập, dữ liệu giả và dịch vụ gửi thử. Không mặc định cấu hình local là test. Không in bí mật. Đối chiếu 0/1/nhiều dòng, JSON lồng, null, ngày, tiền, lỗi SQL và rollback khi thay đường gọi DB.

## Trước khi bàn giao

Từ gốc BE, dùng JDK 17 và Git. Bộ kiểm tra chỉ phân tích mã nguồn Java, không chạy Spring hay kết nối DB.

| Lệnh | Phạm vi |
|---|---|
| `java tools/ArchitectureCheck.java` | So cây làm việc với HEAD, gồm thay đổi đã stage, chưa stage và file mới chưa bị Git bỏ qua. Chạy trước khi commit. |
| `java tools/ArchitectureCheck.java --base <SHA>` | So cây hiện tại với commit gốc của công việc. Dùng khi đã có commit, thay `<SHA>` bằng SHA thực. |
| `java tools/ArchitectureCheck.java --all` | Kiểm kê cả nợ cũ. Lệnh trả mã lỗi nếu còn vi phạm. |
| `python tools/test_architecture.py` | Kiểm thử bộ kiểm tra trong repo tạm khi sửa quy tắc. |

Sửa các vi phạm mới trước khi bàn giao. Bộ kiểm tra so sánh từng file theo phạm vi lớp/phương thức, mã quy tắc và dấu hiệu vi phạm. Đổi tên hoặc di chuyển file cũ có thể làm lộ nợ cũ.

- `PACKAGE`, `LAYER`, `HTTP`, `TX` kiểm tra vị trí package, hướng phụ thuộc, kiểu HTTP và nơi đặt @Transactional.
- `DTO`, `JSON` kiểm tra khai báo record, tên lớp, @RequestBody và chữ ký phương thức. Trong Service/Repository dành phương thức không private cho hợp đồng JsonNode. Để helper nội bộ là private.
- `JDBC`, `EXECUTOR`, `SQL`, `PROCEDURE` kiểm tra kiểu truy cập DB, lời gọi, chuỗi SQL và tên procedure.

Đây là phân tích cú pháp Java. Luôn review thủ công cả dependency đi qua helper, SQL tạo động, nguồn ngữ cảnh, hợp đồng JSON, transaction và kết quả DB. Báo file đã sửa, kết quả lệnh, test nghiệp vụ đã chạy và phần chưa xác minh.

GitHub Actions chạy job **Backend architecture**. Để chặn merge, quản trị repo cần đặt job này thành required status check trên nhánh đích.
