# ESS_MVC — Thiết lập Git độc lập (local)
Checkpoint nguồn đã được nghiệm thu: `45ce38313ea0ece5877847a8f8928f6c20870ec250de8cec29c1c46c5d75025d` (SHA-256 fingerprint, **không phải Git commit SHA**). Git root mới chỉ là ESS_MVC. Không sử dụng .git hoặc lịch sử/remote API gốc.

## Trạng thái bàn giao
- Git init local main, chưa có commit nào. Chưa stage, push, tạo remote, mời thành viên.
- Git không thể tạo ref dev/feature hoặc tag thật trước commit đầu tiên. .gitattributes giữ nguyên byte source dù core.autocrlf trên Windows bật, tránh đổi fingerprint ngoài ý muốn. Các tên và lệnh bên dưới đã chuẩn bị, **chỉ chạy khi Khôi phê duyệt danh sách dự kiến commit**.
- Từng thành viên clone riêng một lần repo mới; không nhận bản sao runtime hoặc database của Khôi.

## Sau khi Khôi duyệt
Trong PowerShell tại đúng thư mục ESS_MVC:
```powershell
git rev-parse --show-toplevel
git status --short
git ls-files --others --exclude-standard
# Rà lại danh sách và secret scan trước khi stage; không dùng --force.
git add --all
git diff --cached --stat
git diff --cached --name-status
# Nếu Git chưa có danh tính, đặt riêng repository theo chính user đã xác minh:
# git config --local user.name "<TEN_COMMIT>"
# git config --local user.email "<EMAIL_GIT_DA_XAC_NHAN_HOAC_NOREPLY>"
git commit -m "chore: initialize independent ESS MVC baseline"
git branch dev
git branch feature/khoi-scheduling
git branch feature/dong-catalog
git branch feature/duong-lecturer
git branch feature/hoang-portal-admin
git tag -a v1.0-khoi-mvc-ready -m "KHOI MVC READY; source fingerprint 45ce3831…025d"
git log -1 --oneline
git show-ref --heads --tags
```
Lệnh trên tạo commit/ref local, chưa gửi gì. Cần ghi Git SHA mới riêng, không đổi tên checkpoint SHA-256.

## GitHub mới (chưa tạo)
1. Khôi chọn tài khoản/organization, tên repo mới ví dụ ESS_MVC, private (khuyến nghị vì đây là đồ án nhóm). Kiểm tra gói GitHub và quyền quản trị. Không dùng repo API hoặc PR84.
2. Tạo **repository trống**, không tick README/.gitignore/license (để không xung đột initial commit). Chưa cấu hình remote cho tới khi URL được Khôi xác nhận.
3. Cung cấp chính xác: URL repo mới, username GitHub của Khôi, Đông, Dương và Hoàng, gói tài khoản repo, ai có quyền admin/review. Không đoán username. Điền 4 username đã xác minh vào members trong .github/ess-guard/policy.json (không để null khi mở PR). Sinh CODEOWNERS: dùng Python 3, chạy `python .github/ess-guard/render_codeowners.py` xem nội dung trước; sau đó `python .github/ess-guard/render_codeowners.py | Set-Content -Encoding utf8NoBOM .github/CODEOWNERS` trong PowerShell 7. Xác thực owner có quyền phù hợp. Kiểm thử offline `python .github/ess-guard/selftest_guard.py` trước khi duyệt cấu hình. Không cấp Write cho nhóm trước khi bảo vệ đã thiết lập và thử thành công.
4. Chỉ sau khi được cho phép push mới chạy `git remote add origin <URL_REPO_MOI_DA_XAC_NHAN>`, kiểm tra `git remote -v`, rồi push main/dev/tag và các branch đã chuẩn bị. Default branch dev cho nhóm; main chỉ nhận phiên bản ổn định từ dev.
5. Đặt branch protection/ruleset trên main và dev: required pull request, ít nhất 1 review của người không phải tác giả, code owner review, dismiss stale approval, require review of most recent push, resolve conversations, branch up-to-date, required checks theo WORKFLOW, không force push/xóa, không bypass (kể cả admin nếu gói/hệ thống hỗ trợ). Chỉ Khôi có quyền quản trị; thành viên quyền thấp nhất cần thiết. Protected tag release nếu có.
6. Sau khi workflow đã thực thi trên PR thử, xác nhận đúng tên status/check và bảo vệ main/dev; kiểm tra PR vượt scope thật bị chặn, PR đúng scope sau review thành công, update commit làm approval cũ mất hiệu lực. Không làm các thử nghiệm này trên repo API cũ. Không coi status check tự đặt là bảo mật chống người có quyền Write/admin: họ có thể thay workflow hoặc giả status nếu quyền cho phép. Ưu tiên các workflow/ruleset bắt buộc do bên quản trị kiểm soát nếu plan hỗ trợ, kèm review đúng head từ Khôi; nếu không bảo đảm được thì chọn Read + patch có kiểm soát. GitHub Free chỉ hỗ trợ protected branches/rulesets ở repo public; private cần gói phù hợp (Pro/Team/Enterprise), điều kiện thực tế tùy chủ sở hữu repo và plan. Chưa biết gói repo mới, chưa khẳng định cưỡng chế hoạt động. Nguồn: https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches và https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/available-rules-for-rulesets .
7. Nếu private không hỗ trợ enforce: **không cấp Write trực tiếp cho thành viên**; dùng repo chỉ đọc và gửi patch hoặc fork/private fork nếu plan/chính sách cho phép; Khôi kiểm tra guard từ base, chạy test và áp dụng trên branch riêng, PR review trước tích hợp nếu khả dụng. Nếu không cung cấp Read cho repo riêng cá nhân được, dùng private organization với role phù hợp hoặc bản source được kiểm tra và gửi patch riêng. Không public repo chỉ để bật protection nếu chưa cho phép.
8. CI chỉ chạy build/test/guard, không deploy, không Jira, Azure, SMTP thật. CODEOWNERS placeholder chưa enforce; GitHub required checks phải được bật và kiểm chứng thực tế bằng PR thử scope hợp lệ và không hợp lệ, sau khi có repo mới.

## Cập nhật dùng repo thật — bootstrap Owner-only
Repository mới đã tạo tại https://github.com/ESS-MVC/ESS_MVC, Organization ESS-MVC Free, Private, VanKhoiIT sole owner. Không mời Đông/Dương/Hoàng ở giai đoạn này. Chỉ username Khôi được xác minh, ba username còn null; guard phải fail closed với PR thực cho tới khi hoàn thiện config, tuyệt đối không thay bằng account đoán. CODEOWNERS tạm chỉ @VanKhoiIT, không phải enforce trên GitHub Free private. Sau khi Khôi xác nhận danh tính, cập nhật policy và render full CODEOWNERS qua quy trình governance riêng, rồi kiểm chứng quyền Read bằng API. Private fork hiện tắt; dùng patch/bundle riêng dưới quyền Khôi, không cấp Write.
