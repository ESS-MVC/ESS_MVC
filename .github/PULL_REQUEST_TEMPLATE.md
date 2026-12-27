## Phạm vi PR
- [ ] Đúng nhánh và module được phân công.
- Mã công việc bàn giao (nội bộ ESS_MVC):
- REST mapping bỏ/chuyển; MVC route thay thế:
- File thêm/sửa/xóa/rename và lý do:
- File dùng chung, handler được phép sửa, người review:

## Bảo vệ lõi
- [ ] Không sửa Solver, 9 HC, 6 SC, Fitness, Design C, roster/SBD/lifecycle của Khôi.
- [ ] Không thêm/sửa/xóa/rename migration, giữ 31 bảng và 32 migration đến V33.
- [ ] Không tái lập mapping cũ thuộc Khôi; giữ scoped JSON kéo thả.
- [ ] Không thay đổi API gốc, Jira, DB nhóm; không dùng SMTP thật.
- [ ] Không commit runtime, passwords, token, backup, artifact, log.

## Bằng chứng
- Maven build/test (lệnh, kết quả, số test):
- UI MVC/E2E, quyền vai trò, CSRF, SQL:
- Regression liên module và trường hợp còn thiếu:
- [ ] Các check bắt buộc PASS trên đúng HEAD; approver xác nhận đúng HEAD.
- [ ] Khôi review các file dùng chung; PR được phê duyệt trước merge.
