# ESS_MVC — Hệ thống xếp lịch thi
Dự án Spring Boot + Spring MVC + Thymeleaf độc lập, không liên kết repository, database hoặc Jira của API gốc. Java target 21 (đã kiểm chứng JDK 25), Maven wrapper, MariaDB riêng. Không cần React/Node để chạy.

## Bắt đầu
1. Đọc [hướng dẫn cài đặt local](MVC-HANDOFF/team-development/LOCAL-DEVELOPMENT-SETUP.md) trước khi chạy. Chỉ sử dụng database cô lập của mình.
2. Build trong backend: ` .\mvnw.cmd -B -DskipTests package`.
3. Từ root chạy ` .\Start-ESS-MVC-QA.ps1 -LowMemory` (kiểm tra đường dẫn công cụ local, cổng, RAM). Mở http://127.0.0.1:15267/api/v1/mvc/login. Dừng bằng ` .\Stop-ESS-MVC-QA.ps1`.
4. Dữ liệu Excel giả lập có trong [small campus fixture](MVC-HANDOFF/demo-data-campus/small/). Không phải dữ liệu QNU thật. Không nhập vào database thật, không gửi email thật.

## Kiến trúc và ranh giới
Browser → Spring Security (session + CSRF) → MVC Controller → Service → Repository → MariaDB → Model → Thymeleaf. Phần Khôi đã nghiệm thu tại fingerprint SHA-256 45ce3831…025d, 9 HC bắt buộc, 6 SC, Fitness và Design C; 31 bảng, 32 migration đến V33. Môn/ca 60/90/120 phút; TH/VĐ chỉ LAB, MCQ ưu tiên COMPUTER_ROOM, tự luận ưu tiên STANDARD. Giữ JSON kéo thả hợp lệ. Không viết lại Solver.

15 REST Controller/78 mapping còn lại thuộc công việc thành viên khác (không phải React runtime), sẽ chuyển tiếp trong PR riêng của họ theo phạm vi. Không tự xóa API dùng chung nếu MVC còn gọi.

## Bàn giao nhóm
- [Quy trình Git](MVC-HANDOFF/team-development/GIT-SETUP-GUIDE.md)
- [Quy trình làm việc](MVC-HANDOFF/team-development/TEAM-WORKFLOW.md)
- [Ma trận file sở hữu](MVC-HANDOFF/team-development/SOURCE-OWNERSHIP-RULES.tsv)
- [Bảo vệ core](MVC-HANDOFF/team-development/CORE-PROTECTION-RULES.md)
- [Đông](MVC-HANDOFF/team-development/DONG-REMAINING-TASKS.md), [Dương](MVC-HANDOFF/team-development/DUONG-REMAINING-TASKS.md), [Hoàng](MVC-HANDOFF/team-development/HOANG-REMAINING-TASKS.md)
- [File dùng chung](MVC-HANDOFF/team-development/SHARED-FILE-BOUNDARIES.md)
- [Checklist PR](MVC-HANDOFF/team-development/PR-ACCEPTANCE-CHECKLIST.md)

Hồ sơ kiểm thử, React/REST reference, checkpoint ZIP, logs, database và credentials riêng vẫn được giữ ở máy Khôi ngoài danh sách Git. Không công bố hoặc sử dụng lại môi trường triển khai API gốc. CI chỉ kiểm tra, không triển khai.
