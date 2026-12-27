# Đông — Catalog, dữ liệu đầu vào và khung giờ cơ sở

Khoa, môn học, phòng, khung giờ, nhập/xuất Excel và scanner dữ liệu đầu vào. Xử lý đúng 4 REST Controller / 25 mapping (Faculty 1, Subject 8, Room 7, MasterData 9). Không sửa thuật toán Solver/HC/SC, Design C, cấp SBD, lifecycle. Kiểm chứng mã khoa, bộ môn và room type trước khi xóa lớp REST.

## Nhiệm vụ cụ thể

### D-01 — Faculty / Room

Chuyển hẳn các đường REST danh mục khoa/phòng sang MVC có sẵn; rà GET chi tiết/edit, CRUD, Excel, phân trang và quyền. Giữ 3 loại phòng hiện hành STANDARD/LAB/COMPUTER_ROOM; DRAWING/AUDITORIUM chỉ legacy, không cho tạo/import mới.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-37/81–85; FacultyCatalogController, RoomCatalogController, RoomService/Validator; RoomServiceTest, RoomControllerTest, CampusCatalogWriteBoundaryTest.

### D-02 — Subject

Hoàn thiện parity MVC môn và Excel: 8 cột legacy / 9 cột BM, tránh mất ID BIGINT hoặc ghi đè trường đã lưu, đúng hình thức thi; chỉ 60/90/120, TH/VĐ LAB. Kiểm chứng warnings và từ chối dữ liệu sai/thiếu.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-41/154–157; SubjectCatalogController, SubjectServiceImpl, SubjectPolicy (chỉ đọc); SubjectControllerTest, SubjectServiceImplTest, CatalogFormsTest, ExamDurationCatalogBoundaryTest.

### D-03 — MasterData

Dùng lại form import phòng/môn, dẫn link đến form GV/SV hiện có. Giữ quyền CBKT, rollback và lỗi theo dòng; không viết thêm importer riêng. Bổ sung trải nghiệm MVC cho scanMasterData/applyInlineEdit/confirmClean chưa có route thay thế trực tiếp; gọi đúng InlineEditService, POST+CSRF, không đánh đồng validateAll với scanMasterData, không tuyên bố khả thi Solver. Bảo toàn validation report hiện có.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-40/60/162–165; MasterDataController, InlineEditService, DataValidationScannerService, MasterDataValidationMvcController, catalog/validation.html; MasterDataControllerTest, InlineEditServiceTest, DataValidationScannerServiceTest, MasterDataValidationMvcControllerTest; phối hợp Dương/Hoàng import (không sửa service họ).

### D-04 — Khung giờ (native đã có)

Rà 60/90/120, ngày loại trừ, slot 1–4 và valid/invalid SQL; chỉ chỉnh handler timeframe/saveTimeframe của controller dùng chung nếu thật sự cần, bảo toàn HC09, TimeBlock C và các handler constraints của Khôi.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-36; ExamTimeframeServiceImpl, ScheduleConstraintMvcController, schedule/timeframe.html; ExamTimeframeServiceImplTest, ExamTimeframeControllerTest.

## REST mapping cần thay thế

Các route dưới đây dùng context /api/v1 nếu gọi HTTP. REST path ghi theo annotation. Mỗi dòng là một mapping mở rộng (có 2 handler chung POST /students/import, không nhầm một chức năng). Không đánh đồng native MVC đã có với đã nghiệm thu đủ parity.

| Controller.method | REST HTTP/path | Bản thay thế native / cần bổ sung | Test nguồn hiện có (đọc, chuyển test phù hợp) |
|---|---|---|---|
| `FacultyController.getFaculties` | `GET /faculties` | GET /mvc/catalog/faculties — FacultyCatalogController.list | FacultyControllerTest.java |
| `RoomController.getAllRooms` | `GET /rooms` | GET /mvc/catalog/rooms — RoomCatalogController.list | SecurityFilterChainTest.java; RoomControllerTest.java |
| `RoomController.getRoomById` | `GET /rooms/{id}` | GET /mvc/catalog/rooms/{id}/edit — RoomCatalogController.editForm; chi tiết qua form | SecurityFilterChainTest.java; RoomControllerTest.java |
| `RoomController.createRoom` | `POST /rooms` | POST /mvc/catalog/rooms — RoomCatalogController.create | SecurityFilterChainTest.java; RoomControllerTest.java |
| `RoomController.updateRoom` | `PUT /rooms/{id}` | POST /mvc/catalog/rooms/{id} — RoomCatalogController.update | SecurityFilterChainTest.java; RoomControllerTest.java |
| `RoomController.deleteRoom` | `DELETE /rooms/{id}` | POST /mvc/catalog/rooms/{id}/delete — RoomCatalogController.delete | SecurityFilterChainTest.java; RoomControllerTest.java |
| `RoomController.exportRoomsExcel` | `GET /rooms/export` | GET /mvc/catalog/rooms/export — RoomCatalogController.export | SecurityFilterChainTest.java; RoomControllerTest.java |
| `RoomController.importRoomsExcel` | `POST /rooms/import` | POST /mvc/catalog/rooms/import — RoomCatalogController.importExcel | SecurityFilterChainTest.java; RoomControllerTest.java |
| `SubjectController.getAllSubjects` | `GET /subjects` | GET /mvc/catalog/subjects — SubjectCatalogController.list | ControllerRbacAnnotationsTest.java; SubjectControllerTest.java |
| `SubjectController.createSubject` | `POST /subjects` | POST /mvc/catalog/subjects — SubjectCatalogController.create | ControllerRbacAnnotationsTest.java; SubjectControllerTest.java |
| `SubjectController.updateSubject` | `PUT /subjects/{id}` | POST /mvc/catalog/subjects/{id} — SubjectCatalogController.update | ControllerRbacAnnotationsTest.java; SubjectControllerTest.java |
| `SubjectController.deleteSubject` | `DELETE /subjects/{id}` | POST /mvc/catalog/subjects/{id}/delete — SubjectCatalogController.remove | ControllerRbacAnnotationsTest.java; SubjectControllerTest.java |
| `SubjectController.importSubjectsExcel` | `POST /subjects/import` | POST /mvc/catalog/subjects/import — SubjectCatalogController.importExcel | ControllerRbacAnnotationsTest.java; SubjectControllerTest.java |
| `SubjectController.downloadImportTemplate` | `GET /subjects/import/template` | GET /mvc/catalog/subjects/template — SubjectCatalogController.template | ControllerRbacAnnotationsTest.java; SubjectControllerTest.java |
| `SubjectController.exportSubjectsExcel` | `GET /subjects/export` | GET /mvc/catalog/subjects/export — SubjectCatalogController.export | ControllerRbacAnnotationsTest.java; SubjectControllerTest.java |
| `SubjectController.getResourceWarnings` | `GET /subjects/resource-warnings` | GET /mvc/catalog/subjects/warnings — SubjectCatalogController.warnings | ControllerRbacAnnotationsTest.java; SubjectControllerTest.java |
| `MasterDataController.importRoomsExcel` | `POST /master-data/rooms/import` | POST /mvc/catalog/rooms/import — RoomCatalogController.importExcel | ControllerRbacAnnotationsTest.java; MasterDataControllerTest.java |
| `MasterDataController.importSubjectsExcel` | `POST /master-data/subjects/import` | POST /mvc/catalog/subjects/import — SubjectCatalogController.importExcel | ControllerRbacAnnotationsTest.java; MasterDataControllerTest.java |
| `MasterDataController.importInvigilatorsExcel` | `POST /master-data/invigilators/import` | POST /mvc/catalog/lecturers/import — LecturerCatalogController.importExcel; Dương sở hữu | ControllerRbacAnnotationsTest.java; MasterDataControllerTest.java |
| `MasterDataController.importStudentsExcel` | `POST /master-data/students/import` | POST /mvc/students/import (không semesterId) — StudentManagementMvcController.importQuick; Hoàng sở hữu | ControllerRbacAnnotationsTest.java; MasterDataControllerTest.java |
| `MasterDataController.scanMasterData` | `GET /master-data/scan` | CHƯA CÓ bản thay thế trực tiếp: validateAll tại /mvc/catalog/validation là scanner cấu trúc khác với InlineEditService.scanMasterData | ControllerRbacAnnotationsTest.java; MasterDataControllerTest.java |
| `MasterDataController.saveInlineEditedData` | `PUT /master-data/inline-edit` | CHƯA CÓ: MVC form POST inline-edit gọi InlineEditService.applyInlineEdit | ControllerRbacAnnotationsTest.java; MasterDataControllerTest.java |
| `MasterDataController.confirmCleanData` | `POST /master-data/confirm-clean` | CHƯA CÓ: MVC form POST confirm-clean gọi InlineEditService.confirmClean | ControllerRbacAnnotationsTest.java; MasterDataControllerTest.java |
| `MasterDataController.validateAllMasterData` | `POST /master-data/validate-all` | POST /mvc/catalog/validation — MasterDataValidationMvcController.scan | ControllerRbacAnnotationsTest.java; MasterDataControllerTest.java |
| `MasterDataController.getValidationReport` | `GET /master-data/validation-report` | GET /mvc/catalog/validation — MasterDataValidationMvcController.report | ControllerRbacAnnotationsTest.java; MasterDataControllerTest.java |

## Source controller cần đọc

- `backend/src/main/java/com/ess/modules/lecturer/controller/FacultyController.java`
- `backend/src/main/java/com/ess/modules/room/controller/RoomController.java`
- `backend/src/main/java/com/ess/modules/student/controller/SubjectController.java`
- `backend/src/main/java/com/ess/modules/room/controller/MasterDataController.java`

## Tiêu chí nghiệm thu chung (chưa thực hiện trong đợt bàn giao)

1. Tự thực hiện code MVC, giữ service nghiệp vụ và quyền đã nghiệm thu, không dùng HTTP loopback hay Controller gọi Controller; Thymeleaf + Model, PRG cho form ghi; CSRF mọi POST, nhập Excel validation và phân quyền.
2. Tìm caller runtime/template/JS/Java/security/test trước khi bỏ REST; thay adapter và test tương đương, không bỏ mapping khi chưa có hành vi tương đương. Link cũ trả 404 hoặc 403 theo security. Không ngắt endpoint JSON kéo thả của Khôi.
3. Dữ liệu synthetic DB riêng; chứng minh trước/sau bằng SQL, giao dịch, quyền 403/no write, validation invalid, F5; nếu export, kiểm nội dung byte thực và identity; không gửi SMTP thật.
4. Build/package, test các class liên quan dưới đây (danh sách xác định từ source, phải tự chạy trên máy mình: không phải chứng cứ PASS mới), test ranh giới/core liên quan không làm suy yếu 9 HC/6 SC/Design C; nếu gặp lỗi core báo Khôi, không sửa thay.
5. PR vào dev từ nhánh được giao; diff chỉ path owner chính không bị đóng băng hoặc path shared theo handler đã có phê duyệt riêng; path mới phải đăng ký trước ở nhánh đích; kiểm file thêm/sửa/xóa/rename. Có screenshot/SQL/test receipt, bỏ log/PII/token/DB dump khỏi commit. Không sửa migration (V33).
6. Bằng chứng lịch sử ở `MVC-HANDOFF/standardization-20261227/09-FINAL-MVC-ACCEPTANCE.md`, `MVC-HANDOFF/khoi-mvc-final/KHOI-MVC-FINAL-ACCEPTANCE.md` và CODEX-KHOI-MVC-FINAL-REVIEW.md. Đây là handover, không tái kiểm thử hoặc tuyên bố mọi module hoàn chỉnh; route có replacement chỉ xác nhận source, parity runtime chưa được chứng minh đầy đủ sau cleanup. Chỉ đánh dấu hoàn thành khi chủ module đưa receipt của PR chính họ.

## Danh sách file được sửa theo ownership

Danh sách owner chính bên dưới lấy từ ma trận 724 file, không tự đổi owner. File shared ghi rõ phải review; file migration chỉ đọc. Toàn bộ path thuộc người khác chỉ đọc trừ handler ngoại lệ đã nêu trong SHARED-FILE-BOUNDARIES.md và được owner chính/Khôi review. Mọi path mới chưa đăng ký chỉ đọc/chờ đăng ký, không mặc định được phép.
- `backend/src/main/java/com/ess/common/dto/ExcelImportResultDTO.java` — SHARED - review — Danh mục/import helper dùng chung
- `backend/src/main/java/com/ess/common/enums/RoomType.java` — SHARED - review — Danh mục/import helper dùng chung
- `backend/src/main/java/com/ess/common/util/StrictExcelHelper.java` — SHARED - review — Danh mục/import helper dùng chung
- `backend/src/main/java/com/ess/modules/constraint/dto/ExamSlotConfigDTO.java` — SHARED - review — Quản lý config khung cơ sở; không sở hữu luật kiểm HC09
- `backend/src/main/java/com/ess/modules/constraint/dto/ExamTimeframeConfigDTO.java` — SHARED - review — Quản lý config khung cơ sở; không sở hữu luật kiểm HC09
- `backend/src/main/java/com/ess/modules/constraint/dto/TimeframeCapacityResponseDTO.java` — SHARED - review — Quản lý config khung cơ sở; không sở hữu luật kiểm HC09
- `backend/src/main/java/com/ess/modules/constraint/entity/ExamSlotConfig.java` — SHARED - review — Quản lý config khung cơ sở; không sở hữu luật kiểm HC09
- `backend/src/main/java/com/ess/modules/constraint/entity/ExamTimeframeConfig.java` — SHARED - review — Quản lý config khung cơ sở; không sở hữu luật kiểm HC09
- `backend/src/main/java/com/ess/modules/constraint/repository/ExamTimeframeConfigRepository.java` — SHARED - review — Quản lý config khung cơ sở; không sở hữu luật kiểm HC09
- `backend/src/main/java/com/ess/modules/constraint/service/ExamTimeframeService.java` — SHARED - review — Quản lý config khung cơ sở; không sở hữu luật kiểm HC09
- `backend/src/main/java/com/ess/modules/constraint/service/impl/ExamTimeframeServiceImpl.java` — SHARED - review — Quản lý config khung cơ sở; không sở hữu luật kiểm HC09
- `backend/src/main/java/com/ess/modules/lecturer/controller/FacultyController.java` — SHARED - review — Danh mục khoa dùng chung
- `backend/src/main/java/com/ess/modules/lecturer/dto/FacultyDTO.java` — SHARED - review — Danh mục khoa dùng chung
- `backend/src/main/java/com/ess/modules/lecturer/entity/Faculty.java` — SHARED - review — Danh mục khoa dùng chung
- `backend/src/main/java/com/ess/modules/lecturer/repository/FacultyRepository.java` — SHARED - review — Danh mục khoa dùng chung
- `backend/src/main/java/com/ess/modules/lecturer/service/FacultyNameResolver.java` — SHARED - review — Danh mục khoa dùng chung
- `backend/src/main/java/com/ess/modules/lecturer/service/FacultyService.java` — SHARED - review — Danh mục khoa dùng chung
- `backend/src/main/java/com/ess/modules/room/controller/MasterDataController.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/controller/RoomController.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/dto/ConfirmCleanResponseDTO.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/dto/DataScanIssueDTO.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/dto/DataScanReportDTO.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/dto/InlineEditResultDTO.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/dto/RoomDTO.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/dto/ValidationReportDTO.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/entity/Room.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/repository/RoomRepository.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/service/DataValidationScannerService.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/service/DataValidationScannerServiceImpl.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/service/InlineEditService.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/service/InlineEditServiceImpl.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/service/RoomService.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/room/service/RoomValidator.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/main/java/com/ess/modules/student/controller/SubjectController.java` — SHARED - review — Danh mục môn/hình thức thi/BM phụ trách
- `backend/src/main/java/com/ess/modules/student/dto/SubjectDTO.java` — SHARED - review — Danh mục môn/hình thức thi/BM phụ trách
- `backend/src/main/java/com/ess/modules/student/dto/SubjectResourceWarningDTO.java` — SHARED - review — Danh mục môn/hình thức thi/BM phụ trách
- `backend/src/main/java/com/ess/modules/student/entity/Subject.java` — SHARED - review — Danh mục môn/hình thức thi/BM phụ trách
- `backend/src/main/java/com/ess/modules/student/repository/SubjectRepository.java` — SHARED - review — Danh mục môn/hình thức thi/BM phụ trách
- `backend/src/main/java/com/ess/modules/student/service/impl/SubjectServiceImpl.java` — SHARED - review — Danh mục môn/hình thức thi/BM phụ trách
- `backend/src/main/java/com/ess/modules/student/service/SubjectService.java` — SHARED - review — Danh mục môn/hình thức thi/BM phụ trách
- `backend/src/main/java/com/ess/mvc/catalog/CatalogMvcAdvice.java` — SHARED - review — Dùng chung catalog nếu advice/UI
- `backend/src/main/java/com/ess/mvc/catalog/CatalogUi.java` — SHARED - review — Dùng chung catalog nếu advice/UI
- `backend/src/main/java/com/ess/mvc/catalog/FacultyCatalogController.java` — owner module (core freeze always applies) — Dùng chung catalog nếu advice/UI
- `backend/src/main/java/com/ess/mvc/catalog/MasterDataValidationMvcController.java` — owner module (core freeze always applies) — Dùng chung catalog nếu advice/UI
- `backend/src/main/java/com/ess/mvc/catalog/RoomCatalogController.java` — owner module (core freeze always applies) — Dùng chung catalog nếu advice/UI
- `backend/src/main/java/com/ess/mvc/catalog/SubjectCatalogController.java` — owner module (core freeze always applies) — Dùng chung catalog nếu advice/UI
- `backend/src/main/resources/db/migration/V10__create_exam_timeframe_tables.sql` — READ-ONLY migration — Khung thời gian cơ sở
- `backend/src/main/resources/db/migration/V23__create_faculties_table.sql` — READ-ONLY migration — Khoa
- `backend/src/main/resources/db/migration/V32__add_subject_responsible_department.sql` — READ-ONLY migration — BM phụ trách môn; Khôi dùng trong HC07
- `backend/src/main/resources/db/migration/V8__add_subject_catalog_columns.sql` — READ-ONLY migration — Danh mục môn học
- `backend/src/main/resources/static/mvc-assets/catalog.css` — SHARED - review — CSS/JS danh mục dùng chung
- `backend/src/main/resources/templates/mvc/catalog/error.html` — SHARED - review — Fragment/giao diện lỗi danh mục dùng chung
- `backend/src/main/resources/templates/mvc/catalog/faculties.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/catalog/fragments.html` — SHARED - review — Fragment/giao diện lỗi danh mục dùng chung
- `backend/src/main/resources/templates/mvc/catalog/room-form.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/catalog/rooms.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/catalog/subject-form.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/catalog/subject-warnings.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/catalog/subjects.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/catalog/validation.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/schedule/timeframe.html` — SHARED - review — Form khung giờ cấu hình; Khôi kiểm HC09/timeblock
- `backend/src/test/java/com/ess/common/util/StrictExcelHelperTest.java` — SHARED - review — Danh mục/import helper dùng chung
- `backend/src/test/java/com/ess/modules/constraint/controller/ExamTimeframeControllerTest.java` — SHARED - review — Đông: MVC time frame; phối hợp Khôi score/CSRF. Không đổi quyền nghiệp vụ.
- `backend/src/test/java/com/ess/modules/constraint/repository/ExamTimeframeConfigRepositoryContractTest.java` — SHARED - review — Quản lý config khung cơ sở; không sở hữu luật kiểm HC09
- `backend/src/test/java/com/ess/modules/constraint/service/impl/ExamTimeframeServiceImplTest.java` — SHARED - review — Quản lý config khung cơ sở; không sở hữu luật kiểm HC09
- `backend/src/test/java/com/ess/modules/lecturer/controller/FacultyControllerTest.java` — SHARED - review — Danh mục khoa dùng chung
- `backend/src/test/java/com/ess/modules/lecturer/service/FacultyNameResolverTest.java` — SHARED - review — Danh mục khoa dùng chung
- `backend/src/test/java/com/ess/modules/room/controller/MasterDataControllerTest.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/test/java/com/ess/modules/room/controller/RoomControllerTest.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/test/java/com/ess/modules/room/service/DataValidationScannerServiceTest.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/test/java/com/ess/modules/room/service/InlineEditServiceTest.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/test/java/com/ess/modules/room/service/RoomServiceTest.java` — SHARED - review — Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver
- `backend/src/test/java/com/ess/modules/student/controller/SubjectControllerTest.java` — SHARED - review — Danh mục môn/hình thức thi/BM phụ trách
- `backend/src/test/java/com/ess/modules/student/service/SubjectServiceImplTest.java` — SHARED - review — Danh mục môn/hình thức thi/BM phụ trách
- `backend/src/test/java/com/ess/mvc/catalog/CampusCatalogWriteBoundaryTest.java` — owner module (core freeze always applies) — Dùng chung catalog nếu advice/UI
- `backend/src/test/java/com/ess/mvc/catalog/CatalogFormsTest.java` — SHARED - review — Test department fields/mẫu môn Đông; lecturerTemplateUsesExistingHeadersAndTextDepartmentCell Dương
- `backend/src/test/java/com/ess/mvc/catalog/ExamDurationCatalogBoundaryTest.java` — owner module (core freeze always applies) — Dùng chung catalog nếu advice/UI
- `backend/src/test/java/com/ess/mvc/catalog/MasterDataValidationMvcControllerTest.java` — owner module (core freeze always applies) — Dùng chung catalog nếu advice/UI
