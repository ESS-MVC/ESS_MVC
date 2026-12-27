# Dương — Giảng viên và portal lịch coi thi

Giảng viên, bộ môn, định mức, lịch bận, Excel và portal tra cứu. Xử lý 2 REST Controller / 17 mapping (Lecturer 12, TeacherPortal 5). Không sửa handler điều động hoặc đồng coi, logic thay thế, roster, lớp học phần và Solver của Khôi.

## Nhiệm vụ cụ thể

### DU-01 — Lecturer catalog

Hoàn thiện MVC danh mục, CRUD/deactivate, quota, phân trang, tìm kiếm và validation; template Excel 6/7 cột, ID BM chính xác, lỗi theo dòng, rollback và quyền CBKT/role chỉ đọc. Không suy BM từ khoa. Xác minh create/update không làm mất các trường khác và gate mutation vẫn giữ.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-39/94/96–98; LecturerCatalogController, LecturerService, LecturerExcelImportService; LecturerControllerTest, LecturerServiceTest, LecturerExcelImportServiceTest, LecturerApiRealDbTest, CatalogFormsTest (phần GV).

### DU-02 — Busy times

Dùng MVC principal thật, F5 và SQL, duplicate, ngày/slot invalid, quyền ghi CBKT/GV-own, Admin đọc; giữ các gate dùng chung khi Solver chạy. Kiểm chứng cả đường cũ /lecturers/busy-time và /{id}/busy-times được thay thế nghiệp vụ không mất nhánh role.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-95/97/114/120–125; LecturerBusyTimeController, LecturerService, LecturerBusyTimeRepository; LecturerBusyTimeControllerTest, LecturerControllerTest.

### DU-03 — Teacher portal

Hai route read dùng TeacherDutyPortalService hiện có. Ba export hiện vẫn gọi TeacherPortalController từ TeacherPortalMvcController; chuyển adapter export sang service/helper byte nội bộ phù hợp, giữ role, principal, filter term/date/range, Content-Disposition, Content-Type, no-store và byte thực. Không đổi requests/newRequest/submit/cancel/confirm/reject, candidate/peer, DTO điều động hay đề xuất đồng coi.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-54/247–250; TeacherPortalMvcController, TeacherDutyPortalService, TeacherDutyExportPortalService, DutyQueryService, DutyExcel/Pdf/IcsExporter; TeacherPortalControllerTest, TeacherPortalServiceImplTest (chỉ phần duty/export), DutyQueryServiceBranchTest, PortalMvcAdaptersTest (phối hợp phần tương ứng).

## REST mapping cần thay thế

Các route dưới đây dùng context /api/v1 nếu gọi HTTP. REST path ghi theo annotation. Mỗi dòng là một mapping mở rộng (có 2 handler chung POST /students/import, không nhầm một chức năng). Không đánh đồng native MVC đã có với đã nghiệm thu đủ parity.

| Controller.method | REST HTTP/path | Bản thay thế native / cần bổ sung | Test nguồn hiện có (đọc, chuyển test phù hợp) |
|---|---|---|---|
| `LecturerController.getLecturers` | `GET /lecturers` | GET /mvc/catalog/lecturers — LecturerCatalogController.list | ControllerRbacAnnotationsTest.java; LecturerControllerTest.java |
| `LecturerController.getLecturerById` | `GET /lecturers/{id}` | GET /mvc/catalog/lecturers/{id}/edit — LecturerCatalogController.editForm | ControllerRbacAnnotationsTest.java; LecturerControllerTest.java |
| `LecturerController.createLecturer` | `POST /lecturers` | POST /mvc/catalog/lecturers — LecturerCatalogController.create | ControllerRbacAnnotationsTest.java; LecturerControllerTest.java |
| `LecturerController.importLecturersExcel` | `POST /lecturers/import` | POST /mvc/catalog/lecturers/import — LecturerCatalogController.importExcel | ControllerRbacAnnotationsTest.java; LecturerControllerTest.java |
| `LecturerController.downloadImportTemplate` | `GET /lecturers/import/template` | GET /mvc/catalog/lecturers/template — LecturerCatalogController.template | ControllerRbacAnnotationsTest.java; LecturerControllerTest.java |
| `LecturerController.updateLecturer` | `PUT /lecturers/{id}` | POST /mvc/catalog/lecturers/{id} — LecturerCatalogController.update | ControllerRbacAnnotationsTest.java; LecturerControllerTest.java |
| `LecturerController.deactivateLecturer` | `DELETE /lecturers/{id}` | POST /mvc/catalog/lecturers/{id}/deactivate — LecturerCatalogController.deactivate | ControllerRbacAnnotationsTest.java; LecturerControllerTest.java |
| `LecturerController.configureDutyQuota` | `PATCH /lecturers/{id}/quota` | POST /mvc/catalog/lecturers/{id}/quota — LecturerCatalogController.quota | ControllerRbacAnnotationsTest.java; LecturerControllerTest.java |
| `LecturerController.registerBusyTime` | `POST /lecturers/busy-time` | GET /mvc/catalog/lecturers/my-busy-times (principal) → POST /mvc/catalog/lecturers/{id}/busy-times — LecturerBusyTimeController.register | ControllerRbacAnnotationsTest.java; LecturerControllerTest.java |
| `LecturerController.registerBusyTimeForLecturer` | `POST /lecturers/{id}/busy-times` | POST /mvc/catalog/lecturers/{id}/busy-times — LecturerBusyTimeController.register | ControllerRbacAnnotationsTest.java; LecturerControllerTest.java |
| `LecturerController.getBusyTimes` | `GET /lecturers/{id}/busy-times` | GET /mvc/catalog/lecturers/{id}/busy-times — LecturerBusyTimeController.list | ControllerRbacAnnotationsTest.java; LecturerControllerTest.java |
| `LecturerController.deleteBusyTime` | `DELETE /lecturers/{id}/busy-times/{busyTimeId}` | POST /mvc/catalog/lecturers/{id}/busy-times/{busyId}/delete — LecturerBusyTimeController.remove | ControllerRbacAnnotationsTest.java; LecturerControllerTest.java |
| `TeacherPortalController.getMySummary` | `GET /invigilators/my-summary` | GET /mvc/teacher — TeacherPortalMvcController.duties (summary) | ControllerRbacAnnotationsTest.java; PortalMvcAdaptersTest.java; TeacherPortalControllerTest.java |
| `TeacherPortalController.getMyDuties` | `GET /invigilators/my-duties` | GET /mvc/teacher — TeacherPortalMvcController.duties (duty list) | ControllerRbacAnnotationsTest.java; PortalMvcAdaptersTest.java; TeacherPortalControllerTest.java |
| `TeacherPortalController.exportMyDutiesExcel` | `GET /invigilators/my-duties/export` | GET /mvc/teacher/export.xlsx — TeacherPortalMvcController.export | ControllerRbacAnnotationsTest.java; PortalMvcAdaptersTest.java; TeacherPortalControllerTest.java |
| `TeacherPortalController.exportMyDutiesPdf` | `GET /invigilators/my-duties/export-pdf` | GET /mvc/teacher/export.pdf — TeacherPortalMvcController.export | ControllerRbacAnnotationsTest.java; PortalMvcAdaptersTest.java; TeacherPortalControllerTest.java |
| `TeacherPortalController.exportMyDutiesIcs` | `GET /invigilators/my-duties/export-ics` | GET /mvc/teacher/export.ics — TeacherPortalMvcController.export | ControllerRbacAnnotationsTest.java; PortalMvcAdaptersTest.java; TeacherPortalControllerTest.java |

## Source controller cần đọc

- `backend/src/main/java/com/ess/modules/lecturer/controller/LecturerController.java`
- `backend/src/main/java/com/ess/modules/lecturer/controller/TeacherPortalController.java`

## Tiêu chí nghiệm thu chung (chưa thực hiện trong đợt bàn giao)

1. Tự thực hiện code MVC, giữ service nghiệp vụ và quyền đã nghiệm thu, không dùng HTTP loopback hay Controller gọi Controller; Thymeleaf + Model, PRG cho form ghi; CSRF mọi POST, nhập Excel validation và phân quyền.
2. Tìm caller runtime/template/JS/Java/security/test trước khi bỏ REST; thay adapter và test tương đương, không bỏ mapping khi chưa có hành vi tương đương. Link cũ trả 404 hoặc 403 theo security. Không ngắt endpoint JSON kéo thả của Khôi.
3. Dữ liệu synthetic DB riêng; chứng minh trước/sau bằng SQL, giao dịch, quyền 403/no write, validation invalid, F5; nếu export, kiểm nội dung byte thực và identity; không gửi SMTP thật.
4. Build/package, test các class liên quan dưới đây (danh sách xác định từ source, phải tự chạy trên máy mình: không phải chứng cứ PASS mới), test ranh giới/core liên quan không làm suy yếu 9 HC/6 SC/Design C; nếu gặp lỗi core báo Khôi, không sửa thay.
5. PR vào dev từ nhánh được giao; diff chỉ path owner chính không bị đóng băng hoặc path shared theo handler đã có phê duyệt riêng; path mới phải đăng ký trước ở nhánh đích; kiểm file thêm/sửa/xóa/rename. Có screenshot/SQL/test receipt, bỏ log/PII/token/DB dump khỏi commit. Không sửa migration (V33).
6. Bằng chứng lịch sử ở `MVC-HANDOFF/standardization-20261227/09-FINAL-MVC-ACCEPTANCE.md`, `MVC-HANDOFF/khoi-mvc-final/KHOI-MVC-FINAL-ACCEPTANCE.md` và CODEX-KHOI-MVC-FINAL-REVIEW.md. Đây là handover, không tái kiểm thử hoặc tuyên bố mọi module hoàn chỉnh; route có replacement chỉ xác nhận source, parity runtime chưa được chứng minh đầy đủ sau cleanup. Chỉ đánh dấu hoàn thành khi chủ module đưa receipt của PR chính họ.

## Danh sách file được sửa theo ownership

Danh sách owner chính bên dưới lấy từ ma trận 724 file, không tự đổi owner. File shared ghi rõ phải review; file migration chỉ đọc. Toàn bộ path thuộc người khác chỉ đọc trừ handler ngoại lệ đã nêu trong SHARED-FILE-BOUNDARIES.md và được owner chính/Khôi review. Mọi path mới chưa đăng ký chỉ đọc/chờ đăng ký, không mặc định được phép.
- `backend/src/main/java/com/ess/modules/lecturer/controller/LecturerController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/controller/TeacherPortalController.java` — SHARED - review — Dương: 5 REST read/summary/export; handler điều động Khôi đã bỏ, dùng TeacherPortalMvcController.
- `backend/src/main/java/com/ess/modules/lecturer/dto/BusyTimeDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/dto/LecturerDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/dto/TeacherDutyDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/dto/TeacherPortalSummaryDTO.java` — SHARED - review — Dương: duties/summary/export Excel/PDF/ICS; Khôi: withdraw submit/cancel/swap candidates/peer confirm/reject
- `backend/src/main/java/com/ess/modules/lecturer/entity/Invigilator.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/entity/LecturerBusyTime.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/repository/InvigilatorRepository.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/repository/LecturerBusyTimeRepository.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/DutyAssembler.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/DutyExcelExporter.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/DutyFilterMatcher.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/DutyFormats.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/DutyIcsExporter.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/DutyPdfExporter.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/DutyQueryService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/LecturerExcelImportService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/LecturerService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/TeacherDutyExportPortalService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/TeacherDutyFilter.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/TeacherDutyPortalService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/lecturer/service/TeacherPortalService.java` — SHARED - review — Dương: duties/summary/export Excel/PDF/ICS; Khôi: withdraw submit/cancel/swap candidates/peer confirm/reject
- `backend/src/main/java/com/ess/modules/lecturer/service/TeacherPortalServiceImpl.java` — SHARED - review — Dương: duties/summary/export Excel/PDF/ICS; Khôi: withdraw submit/cancel/swap candidates/peer confirm/reject
- `backend/src/main/java/com/ess/mvc/catalog/LecturerBusyTimeController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/mvc/catalog/LecturerCatalogController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/mvc/portal/TeacherPortalMvcController.java` — SHARED - review — Dương: duties/export; Khôi: requests/newRequest/submit/cancel/confirm/reject
- `backend/src/main/resources/db/migration/V26__audit_legacy_invigilator_faculty.sql` — READ-ONLY migration — Dữ liệu khoa GV legacy
- `backend/src/main/resources/db/migration/V6__add_department_and_quota_check_to_invigilators.sql` — READ-ONLY migration — BM và quota GV
- `backend/src/main/resources/db/migration/V7__create_lecturer_busy_times.sql` — READ-ONLY migration — Lịch bận GV
- `backend/src/main/resources/templates/mvc/catalog/busy-times.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/catalog/lecturer-form.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/catalog/lecturers.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/portal/teacher-duties.html` — SHARED - review — Portal lịch coi thi; nút rút ca dẫn vào workflow Khôi
- `backend/src/test/java/com/ess/modules/lecturer/controller/LecturerControllerTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/lecturer/controller/TeacherPortalControllerTest.java` — SHARED - review — Dương: kiểm thử read/summary/export; test điều động đã chuyển TeacherWithdrawalMvcControllerTest (Khôi).
- `backend/src/test/java/com/ess/modules/lecturer/LecturerApiRealDbTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/lecturer/service/DutyQueryServiceBranchTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/lecturer/service/LecturerExcelImportServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/lecturer/service/LecturerServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/lecturer/service/TeacherPortalServiceImplTest.java` — SHARED - review — Dương: duties/summary/export Excel/PDF/ICS; Khôi: withdraw submit/cancel/swap candidates/peer confirm/reject
- `backend/src/test/java/com/ess/mvc/catalog/LecturerBusyTimeControllerTest.java` — owner module (core freeze always applies)
