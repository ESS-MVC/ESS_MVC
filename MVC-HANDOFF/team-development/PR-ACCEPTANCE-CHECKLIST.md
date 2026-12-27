# Checklist PR nội bộ ESS_MVC

| Kiểm tra | Điều kiện pass |
|---|---|
| Nhánh | feature/<module> -> dev; main chỉ promotion dev do Khôi mở |
| File | Đúng owner từ base 724-row matrix, cả thêm/sửa/xóa/rename/copy; không phạm core, migration, workflow, secret/runtime |
| REST/MVC | Liệt kê mỗi mapping xử lý, MVC route thay thế, caller và kiểm thử; route nghỉ không còn đăng ký; không loại REST còn caller |
| Service | Controller gọi Service; giữ transaction, quyền, validation, audit đã có; tránh HTTP loopback |
| Dữ liệu | DB riêng người làm, đúng schema V33 (31 bảng,32 migration); SQL đối chứng; không động DB nhóm/gốc |
| Security | Các role cơ bản, CSRF form/JSON, user khác bị từ chối, no real SMTP; không khôi phục REST Khôi đã bỏ |
| Core | 9 HC,6 SC,Fitness, Design C, Solver, roster/SBD và vòng đời nguyên trạng; handler shared chỉ phần được phép |
| Kiểm thử | Lệnh + số run/fail/error/skip thật; MVC browser, fixture SQL, test replacement native nếu bỏ REST; scope hiện hữu không mất |
| Regression | Tối thiểu các unit/controller liên quan + luồng dùng chung liên quan; evidence core trước/sau nếu chạm shared |
| CI | `ess-mvc/scope-and-core`; `ESS MVC compile/package and unit regression`; `ESS MVC migration (fresh)`; `ESS MVC migration (upgrade-v31)` phải xanh thật trên head mới nhất; hosted chưa chạy ở bước local |
| Review shared | Khôi approve exact head, thêm owner khác nếu cần; re-run scope; sau synchronize approve lại |
| Review PR | Khôi review feature; resolve conversations; không merge khi có finding nghiêm trọng hoặc thiếu bằng chứng |
| Merge | Không force push/deletion/direct push; branch up-to-date; người được cấp quyền mới merge; promotion main có một teammate độc lập approve đúng head |

**Khi ghi report:** ghi rõ PASS (thực thi có bằng chứng), FAIL, PARTIAL (môi trường/hành vi chưa đủ) hoặc NOT VERIFIED. Không đánh đồng CI xanh với 100% E2E. Không lưu token/password, DB thật, log có sensitive data. Không cập nhật API gốc/GitHub cũ/Jira.
