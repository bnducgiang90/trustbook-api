# TrustBook Cloud Backend

Đọc và tuân thủ [AGENTS.md](../AGENTS.md) trước khi đề xuất, sửa hoặc review code BE.
Đi theo Controller → Service → Repository → IDatabaseExecutor → PostgreSQL procedure.
Dùng Jackson JsonNode vào và ra, không DTO, không SQL nghiệp vụ trong Java.
Chạy `java tools/ArchitectureCheck.java` từ gốc repo và báo kết quả khi bàn giao thay đổi Java.
