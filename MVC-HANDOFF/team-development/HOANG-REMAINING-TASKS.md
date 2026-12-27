# Hoàng — Sinh viên/portal/báo cáo/quản trị

Sinh viên, tài khoản/Security, admin, reporting, notifications, Backup/Restore và Audit. Xử lý 9 REST Controller / 36 mapping (Student 8, StudentPortal 5, User 7, Auth 3, AccountPassword 1, Report 2, Notification 4, SystemAdmin 4, AuditLog 2). Không sửa thuật toán tạo lịch, cấp SBD, phân phòng, roster, 9 HC/6 SC, Fitness/Design C.

## Nhiệm vụ cụ thể

### H-01 — Student input

Giữ đầy đủ cả hai POST /students/import có params khác nhau trong form MVC; CRUD/edit theo đúng source và kỳ, flag học lại/vượt/ghép, rollback, phân trang. Kiểm chứng SV cùng môn hai kỳ khác loại; không suy kiểu đăng ký/section hoặc thay đổi liên kết C. QA ESS112/113 kiểm đủ kịch bản có yêu cầu.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-38/86–89, ESS-59/90–93, ESS-112/113; StudentManagementMvcController, StudentServiceImpl, StudentFlagDetectionServiceImpl; StudentControllerTest, StudentServiceTest, StudentFlagDetectionServiceTest, StudentRegistrationScopeTest.

### H-02 — Student portal

GET MVC exams/profile/lookup hiện có; native export Excel/PDF vẫn dùng StudentPortalController adapter, chuyển sang service/helper, giữ đúng term/principal/RBAC và bytes; lookup staff vs self, không lộ schedule draft hoặc PII người khác. ORIG-01 đã xử lý trong MVC, test cross-term chống tái phát.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-53/59/242–246; StudentPortalMvcController, StudentPortalServiceImpl, StudentExamScheduleQueryService, StudentExamExcel/PdfExporter; StudentPortalControllerTest, StudentExamScheduleCrossTermTest, PortalMvcAdaptersTest.

### H-03 — Report

Overview đã gọi service; export vẫn inject ReportController. Loại phụ thuộc này bằng ReportExportService/helper, giữ filter schedule/dept/building/date và file Excel/PDF; báo cáo LAB khác COMPUTER_ROOM, legacy không bị trộn. Master-export native đã qua QA Khôi, không sửa khi không cần; mọi read/export không tự cập nhật roster/SBD.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-49/221–224, ESS-50/225–228; ReportingMvcController, ReportServiceImpl, ReportExportServiceImpl; ReportControllerTest, ReportServiceImplTest, ReportExportServiceImplTest, RoomAndDepartmentReportingTest, ScheduleExportServiceTest.

### H-04 — Notifications

Bốn REST mapping chưa có route MVC equivalent: queue, retry, lịch sử/thống kê reminder và trigger. Tự tạo native view/forms + CSRF, permission, service hiện có, failure/retry idempotent. Kiểm tra side effect bằng fake SMTP/cùng DB QA; không gửi mail thật hoặc tự thay publication outbox của Khôi.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-55/65/261/265/274–279; NotificationController, EmailNotificationService, MailDeliveryClient; NotificationControllerTest, EmailNotificationServiceTest. Cron/SMTP production chưa xác minh.

### H-05 — Authentication/account

Chuyển Auth/User/AccountPassword REST vốn có native MVC; refresh chỉ server-side session, không tạo browser token endpoint. Rà JWT compatibility cho endpoint kéo thả hợp lệ, session/CSRF, revoke giữa tab, account/IP lock độc lập, password update/reset, chỉ Admin mutation. Xóa chain stateless/REST khi không còn caller và có test, phối hợp cả nhóm; giữ deny prefix đã loại của Khôi.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-68/71–76/106, ESS-69/77–80/95; MvcAuthController, AccountManagementMvcController, OwnPasswordMvcController, MvcSecurityConfig, MvcSessionAuthenticationFilter; AuthMvcParityTest, AccountMvcParityTest, MvcSecurityChainTest, MvcSessionAuthenticationFilterTest, PeopleMvcControllerTest, ControllerRbacAnnotationsTest.

### H-06 — Backup/Restore/Audit

MVC backup/audit đã có: giữ verified download, restore catalog/upload schema attestation đúng V33, SHA, password/confirm, maintenance gate, rollback, revoke, audit append-only; không tự sửa ledger, không restore DB thành viên khác. Audit filter/date/actor/diff/export có chứng cứ file thực, role+CSRF, F5. Chạy trên DB riêng có snapshot, không ảnh hưởng DB Khôi.

**Truy vết/Jira gốc (chỉ tham chiếu read-only, không phân công Jira):** ESS-70/198–202, ESS-51/64/229–234; MvcBackupController, SystemAdminService, MvcAuditLogController, AuditLogServiceImpl; SystemAdminControllerTest, SystemAdminBackupAndMaintenanceTest, VerifiedBackupDownloadTest, MvcBackupDownloadSecurityTest, SystemAdminRestoreRecoveryTest, MvcAuditLogControllerTest, AuditLogImmutabilityRealDbTest.

## REST mapping cần thay thế

Các route dưới đây dùng context /api/v1 nếu gọi HTTP. REST path ghi theo annotation. Mỗi dòng là một mapping mở rộng (có 2 handler chung POST /students/import, không nhầm một chức năng). Không đánh đồng native MVC đã có với đã nghiệm thu đủ parity.

| Controller.method | REST HTTP/path | Bản thay thế native / cần bổ sung | Test nguồn hiện có (đọc, chuyển test phù hợp) |
|---|---|---|---|
| `AuditLogController.searchAuditLogs` | `GET /audit-logs` | GET /mvc/audit-logs — MvcAuditLogController.list | AuditLogControllerTest.java; AuditLogServiceTest.java |
| `AuditLogController.exportAuditLogs` | `GET /audit-logs/export` | GET /mvc/audit-logs/export — MvcAuditLogController.export | AuditLogControllerTest.java; AuditLogServiceTest.java |
| `SystemAdminController.listBackups` | `GET /admin/backups` | GET /mvc/admin/backups — MvcBackupController.catalog | SystemAdminControllerTest.java |
| `SystemAdminController.triggerManualBackup` | `POST /admin/backup` | POST /mvc/admin/backups — MvcBackupController.create | SystemAdminControllerTest.java |
| `SystemAdminController.restoreByBackupId` | `POST /admin/backups/{backupId}/restore` | POST /mvc/admin/backups/{backupId}/restore — MvcBackupController.restoreFromCatalog | SystemAdminControllerTest.java |
| `SystemAdminController.restoreDatabase` | `POST /admin/restore` | POST /mvc/admin/backups/restore/upload — MvcBackupController.restoreFromUpload | SystemAdminControllerTest.java |
| `AccountPasswordController.changeOwnPassword` | `POST /account/password` | GET/POST /mvc/account/password — OwnPasswordMvcController.form/change | xem test của nhóm |
| `AuthController.login` | `POST /auth/login` | GET/POST /mvc/login — MvcAuthController.login/authenticate | DemoLoginFailureTelemetryTest.java; LoginIpAuthFlowTest.java |
| `AuthController.refreshToken` | `POST /auth/refresh-token` | Server-side MvcSessionAuthenticationFilter + AuthSessionService; không tạo refresh API browser mới | DemoLoginFailureTelemetryTest.java; LoginIpAuthFlowTest.java |
| `AuthController.logout` | `POST /auth/logout` | POST /mvc/logout — MvcAuthController.logout | DemoLoginFailureTelemetryTest.java; LoginIpAuthFlowTest.java |
| `UserController.getUsers` | `GET /users` | GET /mvc/users — AccountManagementMvcController.index | ControllerRbacAnnotationsTest.java; UserControllerTest.java |
| `UserController.getUserStatistics` | `GET /users/statistics` | GET /mvc/users — index (stats; dashboard cũng có userStats) | ControllerRbacAnnotationsTest.java; UserControllerTest.java |
| `UserController.getUserById` | `GET /users/{id}` | GET /mvc/users/{id} — AccountManagementMvcController.details | ControllerRbacAnnotationsTest.java; UserControllerTest.java |
| `UserController.createUser` | `POST /users` | POST /mvc/users — AccountManagementMvcController.create | ControllerRbacAnnotationsTest.java; UserControllerTest.java |
| `UserController.updateUser` | `PUT /users/{id}` | POST /mvc/users/{id}/edit — AccountManagementMvcController.edit | ControllerRbacAnnotationsTest.java; UserControllerTest.java |
| `UserController.resetPassword` | `POST /users/{id}/reset-password` | GET/POST /mvc/users/{id}/reset-password — AccountManagementMvcController.resetForm/reset | ControllerRbacAnnotationsTest.java; UserControllerTest.java |
| `UserController.toggleLock` | `PATCH /users/{id}/lock` | POST /mvc/users/{id}/lock — AccountManagementMvcController.lock | ControllerRbacAnnotationsTest.java; UserControllerTest.java |
| `NotificationController.getPublishEmailQueue` | `GET /notifications/publish-queue` | CHƯA CÓ @Controller tương đương: trang hàng đợi email với Model | ControllerRbacAnnotationsTest.java; NotificationControllerTest.java |
| `NotificationController.retryFailedPublishEmails` | `POST /notifications/publish-queue/retry-failed` | CHƯA CÓ: POST retry-failed + CSRF, PRG | ControllerRbacAnnotationsTest.java; NotificationControllerTest.java |
| `NotificationController.getReminder24hStats` | `GET /notifications/reminders-24h` | CHƯA CÓ: trang số liệu/lịch sử reminder 24h | ControllerRbacAnnotationsTest.java; NotificationControllerTest.java |
| `NotificationController.triggerManualReminder24h` | `POST /notifications/reminders-24h/trigger` | CHƯA CÓ: POST trigger reminder + CSRF, PRG | ControllerRbacAnnotationsTest.java; NotificationControllerTest.java |
| `ReportController.getOverview` | `GET /reports/overview` | GET /mvc/reports — ReportingMvcController.overview | ReportControllerTest.java |
| `ReportController.exportReport` | `GET /reports/export` | GET /mvc/reports/export — ReportingMvcController.export | ReportControllerTest.java |
| `StudentController.getAllStudents` | `GET /students` | GET /mvc/students — StudentManagementMvcController.index | ControllerRbacAnnotationsTest.java; StudentControllerTest.java |
| `StudentController.getByMssv` | `GET /students/{mssv}` | GET /mvc/students/{mssv} — StudentManagementMvcController.byStudent | ControllerRbacAnnotationsTest.java; StudentControllerTest.java |
| `StudentController.updateStudentRegistration` | `PUT /students/{id}` | GET/POST /mvc/students/{mssv}/entries/{source}/{id}/edit — editForm/edit | ControllerRbacAnnotationsTest.java; StudentControllerTest.java |
| `StudentController.importStudentsExcel` | `POST /students/import (params !semesterId)` | POST /mvc/students/import (không semesterId) — StudentManagementMvcController.importQuick | ControllerRbacAnnotationsTest.java; StudentControllerTest.java |
| `StudentController.importStudents` | `POST /students/import (params semesterId)` | POST /mvc/students/import (semesterId) — StudentManagementMvcController.importBySemester | ControllerRbacAnnotationsTest.java; StudentControllerTest.java |
| `StudentController.detectFlags` | `POST /students/detect-flags` | POST /mvc/students/detect-flags — StudentManagementMvcController.detect | ControllerRbacAnnotationsTest.java; StudentControllerTest.java |
| `StudentController.getSpecialCases` | `GET /students/special-cases` | GET /mvc/students/special-cases — StudentManagementMvcController.specialCases | ControllerRbacAnnotationsTest.java; StudentControllerTest.java |
| `StudentController.overrideFlag` | `PUT /students/enrollments/{id}/flag` | POST /mvc/students/enrollments/{id}/flag — StudentManagementMvcController.override | ControllerRbacAnnotationsTest.java; StudentControllerTest.java |
| `StudentPortalController.getMyExams` | `GET /student/exams` | GET /mvc/student — StudentPortalMvcController.exams | ControllerRbacAnnotationsTest.java; PortalMvcAdaptersTest.java; StudentPortalControllerTest.java |
| `StudentPortalController.exportMyExamsExcel` | `GET /student/exams/export` | GET /mvc/student/export.xlsx — StudentPortalMvcController.excel | ControllerRbacAnnotationsTest.java; PortalMvcAdaptersTest.java; StudentPortalControllerTest.java |
| `StudentPortalController.lookupByMssv` | `GET /student/exams/lookup/{mssv}` | GET /mvc/student/lookup?mssv=... — StudentPortalMvcController.lookup | ControllerRbacAnnotationsTest.java; PortalMvcAdaptersTest.java; StudentPortalControllerTest.java |
| `StudentPortalController.exportMyExamsPdf` | `GET /student/exams/export-pdf` | GET /mvc/student/export.pdf — StudentPortalMvcController.pdf | ControllerRbacAnnotationsTest.java; PortalMvcAdaptersTest.java; StudentPortalControllerTest.java |
| `StudentPortalController.getMyProfile` | `GET /student/profile` | GET /mvc/student/profile — StudentPortalMvcController.profile | ControllerRbacAnnotationsTest.java; PortalMvcAdaptersTest.java; StudentPortalControllerTest.java |

## Source controller cần đọc

- `backend/src/main/java/com/ess/modules/admin/controller/AuditLogController.java`
- `backend/src/main/java/com/ess/modules/admin/controller/SystemAdminController.java`
- `backend/src/main/java/com/ess/modules/auth/controller/AccountPasswordController.java`
- `backend/src/main/java/com/ess/modules/auth/controller/AuthController.java`
- `backend/src/main/java/com/ess/modules/auth/controller/UserController.java`
- `backend/src/main/java/com/ess/modules/portal/controller/NotificationController.java`
- `backend/src/main/java/com/ess/modules/report/controller/ReportController.java`
- `backend/src/main/java/com/ess/modules/student/controller/StudentController.java`
- `backend/src/main/java/com/ess/modules/student/controller/StudentPortalController.java`

## Tiêu chí nghiệm thu chung (chưa thực hiện trong đợt bàn giao)

1. Tự thực hiện code MVC, giữ service nghiệp vụ và quyền đã nghiệm thu, không dùng HTTP loopback hay Controller gọi Controller; Thymeleaf + Model, PRG cho form ghi; CSRF mọi POST, nhập Excel validation và phân quyền.
2. Tìm caller runtime/template/JS/Java/security/test trước khi bỏ REST; thay adapter và test tương đương, không bỏ mapping khi chưa có hành vi tương đương. Link cũ trả 404 hoặc 403 theo security. Không ngắt endpoint JSON kéo thả của Khôi.
3. Dữ liệu synthetic DB riêng; chứng minh trước/sau bằng SQL, giao dịch, quyền 403/no write, validation invalid, F5; nếu export, kiểm nội dung byte thực và identity; không gửi SMTP thật.
4. Build/package, test các class liên quan dưới đây (danh sách xác định từ source, phải tự chạy trên máy mình: không phải chứng cứ PASS mới), test ranh giới/core liên quan không làm suy yếu 9 HC/6 SC/Design C; nếu gặp lỗi core báo Khôi, không sửa thay.
5. PR vào dev từ nhánh được giao; diff chỉ path owner chính không bị đóng băng hoặc path shared theo handler đã có phê duyệt riêng; path mới phải đăng ký trước ở nhánh đích; kiểm file thêm/sửa/xóa/rename. Có screenshot/SQL/test receipt, bỏ log/PII/token/DB dump khỏi commit. Không sửa migration (V33).
6. Bằng chứng lịch sử ở `MVC-HANDOFF/standardization-20261227/09-FINAL-MVC-ACCEPTANCE.md`, `MVC-HANDOFF/khoi-mvc-final/KHOI-MVC-FINAL-ACCEPTANCE.md` và CODEX-KHOI-MVC-FINAL-REVIEW.md. Đây là handover, không tái kiểm thử hoặc tuyên bố mọi module hoàn chỉnh; route có replacement chỉ xác nhận source, parity runtime chưa được chứng minh đầy đủ sau cleanup. Chỉ đánh dấu hoàn thành khi chủ module đưa receipt của PR chính họ.

## Danh sách file được sửa theo ownership

Danh sách owner chính bên dưới lấy từ ma trận 724 file, không tự đổi owner. File shared ghi rõ phải review; file migration chỉ đọc. Toàn bộ path thuộc người khác chỉ đọc trừ handler ngoại lệ đã nêu trong SHARED-FILE-BOUNDARIES.md và được owner chính/Khôi review. Mọi path mới chưa đăng ký chỉ đọc/chờ đăng ký, không mặc định được phép.
- `backend/src/main/java/com/ess/common/dto/ApiResponse.java` — SHARED - review — Exception/DTO/serialization common
- `backend/src/main/java/com/ess/common/dto/ErrorDetail.java` — SHARED - review — Exception/DTO/serialization common
- `backend/src/main/java/com/ess/common/dto/PageResponse.java` — SHARED - review — Exception/DTO/serialization common
- `backend/src/main/java/com/ess/common/enums/EnrollmentType.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/common/exception/BusinessException.java` — SHARED - review — Exception/DTO/serialization common
- `backend/src/main/java/com/ess/common/exception/GlobalExceptionHandler.java` — SHARED - review — Exception/DTO/serialization common
- `backend/src/main/java/com/ess/common/exception/ResourceNotFoundException.java` — SHARED - review — Exception/DTO/serialization common
- `backend/src/main/java/com/ess/common/util/CampusCatalogPolicy.java` — SHARED - review — Exception/DTO/serialization common
- `backend/src/main/java/com/ess/common/util/ExamDurationPolicy.java` — SHARED - review — Exception/DTO/serialization common
- `backend/src/main/java/com/ess/common/util/VietnamesePdfFontHelper.java` — SHARED - review — Font/export dùng chung
- `backend/src/main/java/com/ess/config/JacksonConfig.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/main/java/com/ess/config/JwtAuthenticationFilter.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/main/java/com/ess/config/JwtTokenProvider.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/main/java/com/ess/config/MaintenanceModeFilter.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/main/java/com/ess/config/RateLimitingFilter.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/main/java/com/ess/config/SecurityConfig.java` — SHARED - review — Hoàng: security chain stateless module chung; deny route Khôi đã nghỉ, session/CSRF MVC không đổi.
- `backend/src/main/java/com/ess/EssBackendApplication.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/main/java/com/ess/modules/admin/aspect/AuditLogAspect.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/controller/AuditLogController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/controller/SystemAdminController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/dto/AuditDiffPayload.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/dto/AuditFilterDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/dto/AuditLogDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/dto/BackupOverviewDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/dto/BackupRecordDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/dto/RestoreBackupRequestDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/entity/AuditLog.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/entity/SystemBackup.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/repository/AuditLogQueryRepository.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/repository/AuditLogQueryRepositoryImpl.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/repository/AuditLogRepository.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/repository/AuditLogSpecification.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/repository/SystemBackupRepository.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/AuditLogExportService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/AuditLogExportServiceImpl.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/AuditLogService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/AuditLogServiceImpl.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/BackupEligibilityException.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/BackupFileStore.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/BackupSchemaFingerprint.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/LocalBackupFileStore.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/MysqlBackupCommand.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/MysqlBackupProcess.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/NativeMysqlBackupProcess.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/RestoreRecoveryMarker.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/SystemAdminService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/SystemBackupFiles.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/admin/service/SystemBackupMetadata.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/controller/AccountPasswordController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/controller/AuthController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/controller/UserController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/dto/ChangeOwnPasswordDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/dto/CreateUserDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/dto/LoginDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/dto/RefreshTokenDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/dto/ResetPasswordDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/dto/TokenDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/dto/UpdateUserDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/dto/UserDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/dto/UserStatisticsDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/entity/AuthSession.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/entity/Role.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/entity/User.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/repository/AuthSessionRepository.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/repository/RoleRepository.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/repository/UserLockingRepository.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/repository/UserLockingRepositoryImpl.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/repository/UserRepository.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/service/AccountPasswordService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/service/AuthService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/service/AuthSessionRestoreGate.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/service/AuthSessionService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/service/LoginAttemptService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/service/LoginIpAttemptService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/service/LoginIpThrottledException.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/service/LoginPeerAddress.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/service/PasswordInputPolicy.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/service/TokenBlacklistService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/auth/service/UserService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/portal/controller/NotificationController.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/portal/dto/EmailQueueLogItemDTO.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/portal/dto/PublishEmailQueueSummaryDTO.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/portal/dto/Reminder24hHistoryItemDTO.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/portal/dto/Reminder24hSummaryDTO.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/portal/entity/NotificationDispatchLog.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/portal/repository/NotificationDispatchLogRepository.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/portal/service/EmailNotificationService.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/portal/service/MailDeliveryClient.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/report/controller/ReportController.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/report/dto/BuildingUtilizationDTO.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/report/dto/DailySlotStatDTO.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/report/dto/InvigilatorWorkloadDTO.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/report/dto/ReportOverviewDTO.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/report/dto/TopSubjectStatDTO.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/report/service/ReportExportService.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/report/service/ReportExportServiceImpl.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/report/service/ReportService.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/report/service/ReportServiceImpl.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/main/java/com/ess/modules/schedule/dto/MasterScheduleExportFilter.java` — SHARED - review — Xem/tải/định dạng roster/SBD sẵn có; không cấp lại SBD
- `backend/src/main/java/com/ess/modules/schedule/service/RollCallDocumentBuilder.java` — SHARED - review — Xem/tải/định dạng roster/SBD sẵn có; không cấp lại SBD
- `backend/src/main/java/com/ess/modules/schedule/service/ScheduleExportService.java` — SHARED - review — Xem/tải/định dạng roster/SBD sẵn có; không cấp lại SBD
- `backend/src/main/java/com/ess/modules/schedule/service/ScheduleExportServiceImpl.java` — SHARED - review — Xem/tải/định dạng roster/SBD sẵn có; không cấp lại SBD
- `backend/src/main/java/com/ess/modules/student/controller/StudentController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/controller/StudentPortalController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/dto/FlagDetectionSummaryResponse.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/dto/OverrideFlagRequest.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/dto/StudentDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/dto/StudentEnrollmentResponse.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/dto/StudentExcelRowDto.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/dto/StudentImportResultResponse.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/dto/StudentPersonalExamDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/dto/StudentProfileDTO.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/dto/UpdateStudentRegistrationRequest.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/entity/Student.java` — SHARED - review — Legacy import/cờ; liên kết lớp C không suy đoán
- `backend/src/main/java/com/ess/modules/student/entity/StudentEnrollment.java` — SHARED - review — Legacy import/cờ; liên kết lớp C không suy đoán
- `backend/src/main/java/com/ess/modules/student/mapper/StudentMapper.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/repository/StudentEnrollmentRepository.java` — SHARED - review — Legacy import/cờ; liên kết lớp C không suy đoán
- `backend/src/main/java/com/ess/modules/student/repository/StudentRepository.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/helper/StudentFlagClassifier.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/helper/StudentImportHelper.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentExamExcelExporter.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentExamFilter.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentExamFormatPresenter.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentExamLookupService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentExamMapper.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentExamPdfExporter.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentExamScheduleQueryService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentExamScheduleVisibility.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentExamSemesterResolver.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentFlagDetectionServiceImpl.java` — SHARED - review — Legacy import/cờ; liên kết lớp C không suy đoán
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentPortalServiceImpl.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentProfileQueryService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/impl/StudentServiceImpl.java` — SHARED - review — Legacy import/cờ; liên kết lớp C không suy đoán
- `backend/src/main/java/com/ess/modules/student/service/StudentAccountProvisioningService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/StudentFlagDetectionService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/StudentPortalService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/modules/student/service/StudentScheduleCache.java` — SHARED - review
- `backend/src/main/java/com/ess/modules/student/service/StudentService.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/mvc/admin/MvcAdminPageAdvice.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/mvc/admin/MvcAuditLogController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/mvc/admin/MvcBackupController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/mvc/MvcAuthController.java` — SHARED - review — Security/session và dashboard do Hoàng quản trị; các cụm sử dụng
- `backend/src/main/java/com/ess/mvc/MvcIsolationGuard.java` — SHARED - review — Security/session và dashboard do Hoàng quản trị; các cụm sử dụng
- `backend/src/main/java/com/ess/mvc/MvcNavigation.java` — SHARED - review — Security/session và dashboard do Hoàng quản trị; các cụm sử dụng
- `backend/src/main/java/com/ess/mvc/MvcSecurityConfig.java` — SHARED - review — Security/session và dashboard do Hoàng quản trị; các cụm sử dụng
- `backend/src/main/java/com/ess/mvc/MvcSessionAuthenticationFilter.java` — SHARED - review — Security/session và dashboard do Hoàng quản trị; các cụm sử dụng
- `backend/src/main/java/com/ess/mvc/people/AccountManagementMvcController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/mvc/people/OwnPasswordMvcController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/mvc/people/PeopleMvcErrors.java` — SHARED - review — Helpers/binding dùng chung quản trị và SV
- `backend/src/main/java/com/ess/mvc/people/PeopleViews.java` — SHARED - review — Helpers/binding dùng chung quản trị và SV
- `backend/src/main/java/com/ess/mvc/people/StudentManagementMvcController.java` — owner module (core freeze always applies)
- `backend/src/main/java/com/ess/mvc/portal/PortalMvcErrors.java` — SHARED - review — Portal hỗ trợ dùng chung
- `backend/src/main/java/com/ess/mvc/portal/PortalResponses.java` — SHARED - review — Portal hỗ trợ dùng chung
- `backend/src/main/java/com/ess/mvc/portal/ReportingMvcController.java` — owner module (core freeze always applies) — Hoàng: reporting; master-export gọi trực tiếp ScheduleExportService, chỉ thay adapter phụ thuộc Khôi, giữ filter.
- `backend/src/main/java/com/ess/mvc/portal/StudentPortalMvcController.java` — owner module (core freeze always applies)
- `backend/src/main/resources/application.yml` — SHARED - review — Cấu hình khởi động, bảo mật, DB/sink cô lập
- `backend/src/main/resources/db/migration/V12__enforce_audit_logs_insert_only_triggers.sql` — READ-ONLY migration — Audit insert-only
- `backend/src/main/resources/db/migration/V15__create_system_backups_table.sql` — READ-ONLY migration — Backup
- `backend/src/main/resources/db/migration/V19__add_student_date_of_birth.sql` — READ-ONLY migration — Ngày sinh SV
- `backend/src/main/resources/db/migration/V27__enhance_notification_dispatch_logs.sql` — READ-ONLY migration — Log thông báo
- `backend/src/main/resources/db/migration/V30__create_auth_sessions.sql` — READ-ONLY migration — Phiên đăng nhập
- `backend/src/main/resources/db/migration/V31__create_login_ip_attempts.sql` — READ-ONLY migration — IP login
- `backend/src/main/resources/db/migration/V3__seed_qnu_curriculum_and_students.sql` — READ-ONLY migration — Seed chương trình/SV
- `backend/src/main/resources/db/migration/V4__create_students_and_enrollments_tables.sql` — READ-ONLY migration — SV và enrollment
- `backend/src/main/resources/db/migration/V5__add_student_name_parts.sql` — READ-ONLY migration — Tên SV
- `backend/src/main/resources/fonts/LiberationSans-Bold.ttf` — SHARED - review — Font PDF dùng chung
- `backend/src/main/resources/fonts/LiberationSans-Regular.ttf` — SHARED - review — Font PDF dùng chung
- `backend/src/main/resources/META-INF/additional-spring-configuration-metadata.json` — SHARED - review — Cấu hình khởi động, bảo mật, DB/sink cô lập
- `backend/src/main/resources/META-INF/spring.factories` — SHARED - review — Cấu hình khởi động, bảo mật, DB/sink cô lập
- `backend/src/main/resources/static/mvc-assets/admin-backup.js` — owner module (core freeze always applies)
- `backend/src/main/resources/static/mvc-assets/admin.css` — owner module (core freeze always applies)
- `backend/src/main/resources/static/mvc-assets/auth-ui.js` — owner module (core freeze always applies)
- `backend/src/main/resources/static/mvc-assets/ess.css` — SHARED - review — Asset dùng chung; mỗi chủ nghiệp vụ bảo trì use case của mình
- `backend/src/main/resources/static/mvc-assets/people.css` — SHARED - review — Asset dùng chung; mỗi chủ nghiệp vụ bảo trì use case của mình
- `backend/src/main/resources/static/mvc-assets/portal.css` — SHARED - review — Asset dùng chung; mỗi chủ nghiệp vụ bảo trì use case của mình
- `backend/src/main/resources/templates/mvc/admin/audit-logs.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/admin/backups.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/admin/operation-result.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/admin/restore-credentials.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/dashboard.html` — SHARED - review — Dashboard, số liệu/điều hướng phân quyền
- `backend/src/main/resources/templates/mvc/fragments.html` — SHARED - review — Layout, fragment, header/footer/sidebar
- `backend/src/main/resources/templates/mvc/login.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/people/enrollment-label.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/people/error.html` — SHARED - review — Fragment thông báo/error dùng chung
- `backend/src/main/resources/templates/mvc/people/messages.html` — SHARED - review — Fragment thông báo/error dùng chung
- `backend/src/main/resources/templates/mvc/people/own-password.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/people/student-detail.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/people/student-edit.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/people/student-import.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/people/student-special-cases.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/people/students.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/people/user-create.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/people/user-detail.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/people/user-edit.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/people/user-reset.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/people/users.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/portal/error.html` — SHARED - review — Giao diện lỗi portal dùng chung
- `backend/src/main/resources/templates/mvc/portal/reports.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/portal/student-exams.html` — owner module (core freeze always applies)
- `backend/src/main/resources/templates/mvc/portal/student-profile.html` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/common/dto/DtoSerializationContractTest.java` — SHARED - review — Exception/DTO/serialization common
- `backend/src/test/java/com/ess/common/exception/GlobalExceptionHandlerTest.java` — SHARED - review — Exception/DTO/serialization common
- `backend/src/test/java/com/ess/common/util/VietnamesePdfFontHelperTest.java` — SHARED - review — Font/export dùng chung
- `backend/src/test/java/com/ess/config/JwtSecurityTest.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/test/java/com/ess/config/PasswordEncoderFunctionalTest.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/test/java/com/ess/config/RateLimitingFilterTest.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/test/java/com/ess/config/SecurityFilterChainTest.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/test/java/com/ess/EssBackendApplicationTests.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/test/java/com/ess/modules/admin/aspect/AuditLogAspectProxyTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/aspect/AuditLogAspectTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/AuditLogImmutabilityRealDbTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/controller/AuditLogControllerTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/controller/SystemAdminControllerTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/AuditLogExportServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/AuditLogServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/BackupSchemaFingerprintTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/MysqlBackupCommandTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/NativeMysqlBackupProcessTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/RestoreRecoveryMarkerTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/SystemAdminBackupAndMaintenanceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/SystemAdminBackupCoverageTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/SystemAdminBackupTimezoneTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/SystemAdminCatalogAfterRestoreHttpIntegrationTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/SystemAdminRestoreRecoveryTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/SystemAdminServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/SystemBackupFilesTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/SystemBackupMetadataTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/SystemBackupRestoreIntegrationTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/admin/service/VerifiedBackupDownloadTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/AccountPasswordServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/AuthFixtureDatabasePolicyTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/AuthRealDbIntegrationTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/controller/UserControllerTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/repository/UserLockingRepositoryImplTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/repository/UserRepositoryLoginCandidatesTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/service/AccountLockoutConcurrentDatabaseTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/service/AuthServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/service/AuthSessionRestoreGateTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/service/DemoLoginFailureTelemetryTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/service/LoginAttemptServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/service/LoginIpAttemptsDatabaseTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/service/LoginIpAuthFlowTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/service/LoginIpPolicyTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/service/PasswordInputPolicyTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/service/Sprint1DeepSecurityAndEdgeCaseTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/service/TokenBlacklistServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/auth/service/UserServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/portal/controller/NotificationControllerTest.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/test/java/com/ess/modules/portal/service/EmailNotificationServiceTest.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/test/java/com/ess/modules/report/controller/ReportControllerTest.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/test/java/com/ess/modules/report/service/ReportExportServiceImplTest.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/test/java/com/ess/modules/report/service/ReportServiceImplTest.java` — SHARED - review — Sử dụng lịch chính thức/notification từ lịch
- `backend/src/test/java/com/ess/modules/schedule/controller/ScheduleExportControllerTest.java` — SHARED - review — Hoàng: kiểm thử xuất lịch qua ScheduleSeatingMvcController native. Khôi phối hợp SBD/CSRF.
- `backend/src/test/java/com/ess/modules/schedule/service/ScheduleExportServiceTest.java` — SHARED - review — Xem/tải/định dạng roster/SBD sẵn có; không cấp lại SBD
- `backend/src/test/java/com/ess/modules/schedule/service/SeatingRollCallExportTest.java` — SHARED - review — Xem/tải/định dạng roster/SBD sẵn có; không cấp lại SBD
- `backend/src/test/java/com/ess/modules/student/controller/StudentControllerTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/student/controller/StudentPortalControllerTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/student/dto/StudentDTOTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/student/service/helper/StudentImportHelperTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/student/service/impl/StudentExamSemesterResolverTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/student/service/StudentAccountProvisioningServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/student/service/StudentFlagDetectionServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/student/service/StudentPortalServiceImplTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/student/service/StudentRegistrationScopeTest.java` — SHARED - review
- `backend/src/test/java/com/ess/modules/student/service/StudentScheduleCacheTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/modules/student/service/StudentServiceTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/mvc/admin/MvcAuditLogControllerTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/mvc/admin/MvcAuditTemplateRenderTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/mvc/admin/MvcBackupControllerTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/mvc/AuthMvcParityTest.java` — SHARED - review — Security/session và dashboard do Hoàng quản trị; các cụm sử dụng
- `backend/src/test/java/com/ess/mvc/MvcBackupDownloadSecurityTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/mvc/MvcIsolationGuardTest.java` — SHARED - review — Security/session và dashboard do Hoàng quản trị; các cụm sử dụng
- `backend/src/test/java/com/ess/mvc/MvcNavigationTest.java` — SHARED - review — Security/session và dashboard do Hoàng quản trị; các cụm sử dụng
- `backend/src/test/java/com/ess/mvc/MvcSecurityChainTest.java` — SHARED - review — Security/session và dashboard do Hoàng quản trị; các cụm sử dụng
- `backend/src/test/java/com/ess/mvc/MvcSessionAuthenticationFilterTest.java` — SHARED - review — Security/session và dashboard do Hoàng quản trị; các cụm sử dụng
- `backend/src/test/java/com/ess/mvc/people/AccountMvcParityTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/mvc/people/PeopleMvcControllerTest.java` — SHARED - review — Covers accounts + student roster; Khôi phối hợp validation roster
- `backend/src/test/java/com/ess/mvc/portal/PortalMvcAdaptersTest.java` — SHARED - review — personalExams Hoàng; teacherSubmission/officerApproval Khôi
- `backend/src/test/java/com/ess/mvc/portal/RoomAndDepartmentReportingTest.java` — SHARED - review — Portal hỗ trợ dùng chung
- `backend/src/test/java/com/ess/mvc/portal/StudentExamScheduleCrossTermTest.java` — owner module (core freeze always applies)
- `backend/src/test/java/com/ess/OpenApiIntegrationTest.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/test/java/com/ess/RealDatabaseIntegrationTest.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/test/java/com/ess/security/ControllerRbacAnnotationsTest.java` — SHARED - review — Boot/config/security/integration dùng chung
- `backend/src/test/resources/test-data/sample_students_500.xlsx` — owner module (core freeze always applies) — Fixture Excel SV
- `backend/src/test/resources/test-data/sample_students_duplicate.xlsx` — owner module (core freeze always applies) — Fixture Excel SV
- `backend/src/test/resources/test-data/sample_students_flags.xlsx` — owner module (core freeze always applies) — Fixture Excel SV
- `backend/src/test/resources/test-data/sample_students_invalid.xlsx` — owner module (core freeze always applies) — Fixture Excel SV
- `backend/src/test/resources/test-data/sample_students_valid.xlsx` — owner module (core freeze always applies) — Fixture Excel SV
