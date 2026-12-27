# ESS_MVC — Quy trình nhóm độc lập

## Nhánh và sở hữu
- main: ổn định; dev: tích hợp. feature/khoi-scheduling: đóng băng phần 9 HC, 6 SC, Solver, Fitness, Design C (Khôi chỉ review tích hợp). feature/dong-catalog: catalog, nhập xuất, scanner/khung thời gian. feature/duong-lecturer: giảng viên/bộ môn/định mức/lịch bận/Excel/portal. feature/hoang-portal-admin: SV, portal, báo cáo, tài khoản, Security, Backup/Restore/Audit. Không chuyển quyền theo số file.
- Một owner rõ ràng; file dùng chung có ranh giới handler, review riêng và phối hợp. Xem SOURCE-OWNERSHIP-RULES.tsv, 3 hồ sơ member và SHARED-FILE-BOUNDARIES.md. Không tự thêm table/cột/migration, không thay business logic Khôi. Mọi thứ chỉ ESS_MVC độc lập; không đụng API gốc, Jira, PR84, Azure.
- Khi có URL GitHub mới và Khôi phê duyệt bootstrap, dùng GIT-SETUP-GUIDE.md. Chưa có remote/push/commit/tag kích hoạt, branch refs chỉ tồn tại sau initial commit. Không tự cấu hình remote cũ, không mời người.

## Mỗi thành viên làm phần của mình
1. Clone repo mới đã được Khôi cung cấp; checkout feature của mình, cập nhật từ dev trước khi bắt đầu. Đọc danh sách file, native MVC replacement, REST route và các test hiện có. Nếu file mới nằm ngoài parent được phép hoặc cần sửa shared ngoài handler rõ ràng, xin cấp quyền đường dẫn/region trên **base** trước; không sửa ownership trong PR.
2. Tạo DB MariaDB riêng trên máy cá nhân và đặt credentials local không commit; dùng default isolation guard của MVC, port 33382/schema ess_mvc_test/account ess_mvc, app loopback 15267/SMTP 33383. Không chạy vào DB Khôi. Theo LOCAL-DEVELOPMENT-SETUP.md.
3. Tự hoàn thiện module, loại bỏ đúng REST dư thừa khi native MVC đủ feature. Không gọi HTTP loopback nội bộ; vào Service/Repository đúng lớp. Giữ Service business invariants, RBAC/CSRF. Hỗ trợ JSON chỉ khi luồng browser cần và có lý do, không tự thêm REST dư thừa. Không xóa endpoint còn caller. Không xóa test đang bảo vệ nghiệp vụ; nếu bỏ REST contract phải thay bằng MVC contract tương đương kiểm actor, error and persistence.
4. Build Maven JDK21, test scope module + liên module liên quan, dùng UI thật các role, API/SQL riêng khi cần. Ghi ngắn kết quả và giới hạn; không giả PASS. Theo checklist PR. Không chạy full suite liên tục trên máy 12GB; CI chạy unit/controller regression và DB migrations, bản QA của từng người chứng minh hành vi.
5. Chạy `git diff --name-status dev...HEAD`, `git diff --check`, kiểm file add/delete/rename, không stage runtime, secret, dump, artifact. Commit/push/tạo PR từ feature vào dev chỉ khi repo đã thiết lập chính thức. Không push main/dev trực tiếp. PR chỉ một người chịu trách nhiệm, tách module, không kéo thay đổi cả repo.
6. Required CI và shared review: mọi PR phải xin Khôi duyệt chính xác head; nếu shared, xin Khôi (và owner file nếu khác); approve đúng head hiện tại, Re-run failed jobs của trusted scope. Nếu thay commit sau approve, cần duyệt lại. Không edit CI/check/ownership để tự thông qua. Nếu gate fail, sửa trong nhánh mình hoặc gửi evidence cho Khôi.
7. Khôi kiểm 9 HC / 6 SC, roster/SBD, quyền, lịch lock, điều động/đồng coi, migration, smoke và liên module theo diff. Khôi tích hợp dev sau pass/review; main qua promotion dev -> main, reviewer độc lập. Không auto merge hay deploy.

## Trục trách nhiệm
- Khôi chỉ bảo toàn core và review; không làm thay Đông/Dương/Hoàng.
- Đông tự chuyển 4 REST Controller / 25 mapping theo hồ sơ riêng.
- Dương tự chuyển 2 REST Controller / 17 mapping, riêng 5 route duty/export shared adapter không sửa handler Khôi.
- Hoàng tự chuyển 9 REST Controller / 36 mapping, không viết lại thuật toán lịch, roster hoặc cấp SBD.
- Việc chưa có bằng chứng thuộc người phụ trách kiểm; bug phát hiện phải tái hiện/ghi bằng chứng, phân loại, không chuyển tùy tiện.

## Bootstrap hiện tại
Target chính thức: https://github.com/ESS-MVC/ESS_MVC (Private, Organization Free). Chỉ VanKhoiIT được xác minh, chưa có lời mời. Ba member phát triển local sau khi được cấp Read chính xác; do fork riêng chưa khả dụng, gửi patch/bundle cho Khôi. Guard vẫn fail closed khi thiếu user mapping. CI guard-regression chạy bộ synthetic 60 ca; không thay thế review true head hoặc enforce branch protection.
