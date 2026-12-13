# TrustBook Cloud v2 · Backend

**Tiếp quản công việc** · Xem [tiến độ, người phụ trách và bước tiếp theo của kế hoạch chứng từ, hóa đơn và kiến trúc BE](docs/v2-spec-ke-hoach-chung-tu-va-hoa-don.md#tiến-độ-và-bàn-giao). Cập nhật đúng mã việc khi nhận và bàn giao.

Trước khi sửa hoặc review BE, đọc [quy tắc kiến trúc và hướng dẫn cho agent](AGENTS.md). Chạy `java tools/ArchitectureCheck.java` tại gốc repo với JDK 17 và Git để kiểm tra thay đổi Java mà không cần kết nối DB.

Spring Boot 3.3.4, Java 17, Maven và PostgreSQL. API phát triển dùng cổng 8081. Source bao gồm danh mục, nhập chứng từ hiện có và bản test luồng mua hàng nhập kho có duyệt.

Portal v2 có tổng quan, sổ chứng từ, danh mục, báo cáo, chia sẻ và quản trị theo MST. Trên bản clone mới, chạy [migration bổ sung](src/main/resources/db/portal-v2.sql) trước khi chạy BE và kiểm thử. [Plan toàn portal và nghiệm thu một lượt](docs/v2-portal.md)

## Cấu hình kết nối

BE v2 mặc định kết nối PostgreSQL 18 tại `localhost:5433/qn_acc`. Chạy từ thư mục BE để Spring đọc `application-local.properties` tại đây. Có thể đặt các biến bên dưới trong file đó hoặc trong môi trường chạy.

| Biến | Giá trị |
|---|---|
| `KLKT_V2_DB_URL` | Tùy chọn. Mặc định `jdbc:postgresql://localhost:5433/qn_acc`. |
| `KLKT_V2_DB_USER` | Tài khoản PostgreSQL được cấp trên bản clone |
| `KLKT_V2_DB_PASSWORD` | Mật khẩu của tài khoản trên |
| `KLKT_V2_JWT_SECRET` | Khóa ký riêng cho v2, dạng Base64 của ít nhất 32 byte ngẫu nhiên. Dùng cùng một giá trị giữa các lần khởi động. |
| `KLKT_V2_WEB_ORIGIN` | Origin của FE khi chạy khác origin. Mặc định `http://localhost:9528`. |

Từ thư mục này, chạy `mvn spring-boot:run`. Lệnh `mvn package` chạy cả kiểm thử khởi tạo Spring và cần kết nối database. Dùng `mvn -DskipTests package` để chỉ đóng gói.

## Mua hàng nhập kho

Schema `purchase` thuộc bản thử mua hàng chạy trên database demo riêng. Database nghiệp vụ v2 `qn_acc` hiện dùng các bảng chứng từ và procedure trong `public`. Phạm vi, mốc triển khai và tiêu chí nghiệm thu nằm trong [đặc tả và kế hoạch v2](docs/v2-spec-plan.md).

Để tái hiện demo trên database thử tách biệt, xem [hướng dẫn chạy bản thử](src/main/resources/db/README-purchase.md).
