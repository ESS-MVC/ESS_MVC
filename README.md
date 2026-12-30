# ESS_MVC — Hệ thống xếp lịch thi
Dự án Spring Boot + Spring MVC + Thymeleaf độc lập, không liên kết repository, database hoặc Jira của API gốc. Java target 21 (đã kiểm chứng JDK 25), Maven wrapper, MariaDB riêng. Không cần React/Node để chạy.

## Bắt đầu
1. Đọc [hướng dẫn cài đặt local](MVC-HANDOFF/team-development/LOCAL-DEVELOPMENT-SETUP.md) trước khi chạy. Chỉ sử dụng database cô lập của mình.
2. Build trong backend: ` .\mvnw.cmd -B -DskipTests package`.
3. Từ root chạy ` .\Start-ESS-MVC-QA.ps1 -LowMemory` (kiểm tra đường dẫn công cụ local, cổng, RAM). Mở http://127.0.0.1:15267/api/v1/mvc/login. Dừng bằng ` .\Stop-ESS-MVC-QA.ps1`.
4. Dữ liệu Excel giả lập có trong [small campus fixture](MVC-HANDOFF/demo-data-campus/small/). Không phải dữ liệu QNU thật. Không nhập vào database thật, không gửi email thật.

## Kiến trúc và ranh giới
Browser → Spring Security (session + CSRF) → MVC Controller → Service → Repository → MariaDB → Model → Thymeleaf. Lõi xếp lịch giữ 9 HC bắt buộc, 6 SC, Fitness và Design C; 31 bảng nghiệp vụ, 32 migration đến V33. Môn/ca 60/90/120 phút; TH/VĐ bắt buộc LAB, trắc nghiệm ưu tiên COMPUTER_ROOM, tự luận ưu tiên STANDARD; hỗ trợ chính sách MCQ 1 hoặc 2 giám thị. Không dùng React/Node cho runtime MVC.

15 REST Controller (78 mapping lịch sử) đã được retire khỏi source MVC. Giữ các endpoint JSON/AJAX và tải file thực sự cần cho giao diện native; không đồng nhất việc loại bỏ route với chứng minh tương đương từng endpoint lịch sử. Các tài liệu API/React cũ trong docs chỉ mang tính tham chiếu. Hồ sơ nghiệm thu theo checkpoint, bằng chứng QA và hướng dẫn học source hiện hành được bàn giao riêng trong MVC-HANDOFF/team-development/local-only; thư mục này không nằm trong Git.

## Bàn giao nhóm
- [Quy trình Git](MVC-HANDOFF/team-development/GIT-SETUP-GUIDE.md)
- [Quy trình làm việc](MVC-HANDOFF/team-development/TEAM-WORKFLOW.md)
- [Ma trận file sở hữu](.github/ess-guard/ownership.tsv) (registry 742 đường dẫn hiện hành)
- [Bảo vệ core](MVC-HANDOFF/team-development/CORE-PROTECTION-RULES.md)
- [Đông](MVC-HANDOFF/team-development/DONG-REMAINING-TASKS.md), [Dương](MVC-HANDOFF/team-development/DUONG-REMAINING-TASKS.md), [Hoàng](MVC-HANDOFF/team-development/HOANG-REMAINING-TASKS.md)
- [File dùng chung](MVC-HANDOFF/team-development/SHARED-FILE-BOUNDARIES.md)
- [Checklist PR](MVC-HANDOFF/team-development/PR-ACCEPTANCE-CHECKLIST.md)

Hồ sơ kiểm thử, React/REST reference, checkpoint ZIP, logs, database và credentials riêng vẫn được giữ ở máy Khôi ngoài danh sách Git. Không công bố hoặc sử dụng lại môi trường triển khai API gốc. CI chỉ kiểm tra, không triển khai.
