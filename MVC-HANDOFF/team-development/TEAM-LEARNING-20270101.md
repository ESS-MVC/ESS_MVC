# PHÂN CÔNG CÔNG VIỆC — ESS_MVC

Hệ thống quản lý và xếp lịch thi theo kiến trúc Spring MVC. Mỗi thành viên phụ trách một nhóm nghiệp vụ hoàn chỉnh, từ giao diện, xử lý nghiệp vụ đến dữ liệu và kết quả hiển thị.

## 1. Tổng quan phân công

| Thành viên | Nhóm nghiệp vụ phụ trách | Nội dung trình bày chính |
|---|---|---|
| **Trương Văn Khôi** | Lõi xếp lịch tự động | Solver, 9 HC, 6 SC, Fitness, Design C, sinh và so sánh phương án |
| **Đông** | Danh mục, bảo mật và điều chỉnh lịch | Quản lý dữ liệu đầu vào, đăng nhập/phân quyền, chỉnh phòng/ca và điều động giám thị |
| **Dương** | Quản lý giảng viên | Hồ sơ, Excel, định mức, lịch bận và tra cứu lịch coi thi |
| **Hoàng** | Sinh viên và quản lý vận hành | Roster, SBD, duyệt/công bố lịch, tra cứu, báo cáo, audit, sao lưu và phục hồi |

**Luồng nghiệp vụ chung:** Chuẩn bị dữ liệu → Chuẩn bị giảng viên → Sinh lịch → Điều chỉnh lịch → Duyệt, công bố và tra cứu.

## 2. Trương Văn Khôi — Lõi xếp lịch tự động

| Nhóm chức năng | File xử lý chính | Nội dung cần nắm |
|---|---|---|
| Cấu hình ràng buộc | [ScheduleConstraintMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/schedule/ScheduleConstraintMvcController.java)<br>[ConstraintConfigService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/constraint/service/ConstraintConfigService.java)<br>[HardConstraintValidator](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/solver/validator/HardConstraintValidator.java) | Kiểm tra 9 ràng buộc cứng: tính hợp lệ về phòng, giám thị, sinh viên, thời gian và tài nguyên. |
| Đánh giá chất lượng | [SoftConstraintEvaluator](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/constraint/service/SoftConstraintEvaluator.java)<br>[SubjectClusteringServiceImpl](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/solver/optimizer/SubjectClusteringServiceImpl.java) | 6 ràng buộc mềm, penalty, Fitness và phân cụm môn. SC06 ưu tiên mỗi SV/lớp một môn đúng chương trình/ngày. |
| Preflight và sinh lịch | [ScheduleWorkbenchController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/schedule/ScheduleWorkbenchController.java)<br>[ScheduleOptimizationService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/solver/optimizer/ScheduleOptimizationService.java)<br>[SectionAwarePlanningService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/solver/optimizer/SectionAwarePlanningService.java)<br>`SectionCandidatePlanner` | Kiểm tra đầu vào → tìm ca, phòng, giám thị phù hợp bằng DFS có pruning → kiểm chứng → lưu phương án. |
| Design C | [CourseSectionsMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/sections/CourseSectionsMvcController.java)<br>[CourseSectionService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/section/CourseSectionService.java)<br>[SectionDemandCompiler](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/solver/optimizer/SectionDemandCompiler.java) | Liên kết lớp học phần, giảng viên trực tiếp, sinh viên đăng ký và nhu cầu xếp lịch. |
| So sánh phương án | [ScheduleComparisonServiceImpl](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/schedule/service/ScheduleComparisonServiceImpl.java)<br>[ScheduleMatrixController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/schedule/ScheduleMatrixController.java) | Đọc kết quả, so sánh Fitness/penalty và chọn phương án hợp lệ. |

- **Repository:** [SolverJobRepository](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/solver/repository/SolverJobRepository.java), [ExamScheduleRepository](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/schedule/repository/ExamScheduleRepository.java), `ExamSessionRepository`, `StudentRegistrationRepository`.
- **View:** [generate.html](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/resources/templates/mvc/schedule/generate.html), [constraints.html](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/resources/templates/mvc/schedule/constraints.html), `compare.html`, `index.html`.
- **Demo:** dùng dữ liệu nhỏ, sinh lịch, so sánh phương án và giải thích một trường hợp HC/SC. Có thể trình bày kết quả benchmark đã nghiệm thu 15.000 sinh viên, 300 môn, 80 phòng, 5 khoa, 75.000 lượt đăng ký; không cần chạy lại benchmark trong buổi báo cáo.
- **Test tham khảo:** [SectionCandidatePlannerTest](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/test/java/com/ess/modules/solver/optimizer/SectionCandidatePlannerTest.java), [HardConstraintValidatorTest](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/test/java/com/ess/modules/solver/validator/HardConstraintValidatorTest.java), `Sc06DailySubjectLoadTest`.

**Điểm nhấn:** Solver tìm lời giải; Validator kiểm tra lời giải; 6 SC/Fitness đánh giá chất lượng. Không cam kết tối ưu toàn cục.

## 3. Đông — Danh mục, bảo mật và điều chỉnh lịch

| Nhóm chức năng | File xử lý chính | Nội dung cần nắm |
|---|---|---|
| Danh mục khoa, phòng, môn | [FacultyCatalogController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/catalog/FacultyCatalogController.java)<br>[RoomCatalogController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/catalog/RoomCatalogController.java)<br>[SubjectCatalogController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/catalog/SubjectCatalogController.java)<br>`RoomService`<br>`SubjectServiceImpl` | Quản lý danh mục, tìm kiếm, lọc và phân trang; kiểm tra dữ liệu trước khi lưu. |
| Excel và scanner | [WorkbookImportMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/catalog/WorkbookImportMvcController.java)<br>[MasterDataValidationMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/catalog/MasterDataValidationMvcController.java)<br>[DataValidationScannerServiceImpl](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/room/service/DataValidationScannerServiceImpl.java) | Tải mẫu, preview, xử lý dòng lỗi, xác nhận import; quét và xác nhận dữ liệu sạch. |
| Khung ca và khóa tài nguyên | [ExamTimeframeServiceImpl](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/constraint/service/impl/ExamTimeframeServiceImpl.java)<br>[TimeBlockMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/timeblock/TimeBlockMvcController.java)<br>[ScheduleTimeBlockService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/constraint/timeblock/ScheduleTimeBlockService.java) | Cấu hình khung ca 60/90/120 phút, khóa khoảng thời gian/phòng/tài nguyên theo phạm vi. |
| Đăng nhập và quản lý tài khoản | [MvcAuthController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/MvcAuthController.java)<br>[AuthService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/auth/service/AuthService.java)<br>[AuthSessionService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/auth/service/AuthSessionService.java)<br>`AccountManagementMvcController`<br>`UserService` | Kiểm tra mật khẩu BCrypt, khóa/throttling, session; tạo, import và quản lý tài khoản. |
| Phân quyền | [MvcSecurityConfig](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/MvcSecurityConfig.java)<br>[MvcSessionAuthenticationFilter](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/MvcSessionAuthenticationFilter.java) | Xác thực, RBAC, CSRF và kiểm soát truy cập theo vai trò; không chỉ ẩn nút trên giao diện. |
| Chỉnh lịch thủ công | [ScheduleMatrixController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/schedule/ScheduleMatrixController.java)<br>[ExamScheduleServiceImpl](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/schedule/service/ExamScheduleServiceImpl.java)<br>[ScheduleEditPolicy](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/schedule/service/ScheduleEditPolicy.java) | Nhận yêu cầu đổi ca/phòng, kiểm quyền và trạng thái lịch, gọi Validator của Khôi, lưu nếu hợp lệ hoặc từ chối nếu xung đột. |
| Điều động và đồng coi | [WithdrawalReviewMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/portal/WithdrawalReviewMvcController.java)<br>[WithdrawalApprovalService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/lecturer/service/WithdrawalApprovalService.java)<br>[ReplacementCandidateService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/lecturer/service/ReplacementCandidateService.java)<br>`CoInvigilationProposalService` | Xử lý yêu cầu điều động/thay giám thị, xác nhận đồng coi, kiểm tra tài nguyên và ràng buộc. |

- **Repository:** [FacultyRepository](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/lecturer/repository/FacultyRepository.java), [RoomRepository](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/room/repository/RoomRepository.java), `SubjectRepository`, `UserRepository`, `RoleRepository`, `AuthSessionRepository`, `WithdrawRequestRepository`.
- **View:** [rooms.html](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/resources/templates/mvc/catalog/rooms.html), [subjects.html](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/resources/templates/mvc/catalog/subjects.html), `workbook-preview.html`, `login.html`, `users.html`, `matrix.html`, `review-detail.html`.
- **Demo:** đăng nhập theo vai trò; thử đổi phòng/ca trên lịch nháp gây xung đột và quan sát hệ thống từ chối. Thử phương án hợp lệ nếu có.
- **Test tham khảo:** [RoomServiceTest](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/test/java/com/ess/modules/room/service/RoomServiceTest.java), [AuthMvcParityTest](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/test/java/com/ess/mvc/AuthMvcParityTest.java), `ScheduleLifecycleAndDragDropTest`, `WithdrawalApprovalServiceTest`.

**Ranh giới với Khôi:** Đông xử lý thao tác điều chỉnh sau khi sinh lịch; không sinh lại toàn bộ lịch và không viết lại Validator hoặc thuật toán Solver.

## 4. Dương — Quản lý giảng viên

| Nhóm chức năng | File xử lý chính | Nội dung cần nắm |
|---|---|---|
| Hồ sơ giảng viên | [LecturerCatalogController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/catalog/LecturerCatalogController.java)<br>[LecturerService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/lecturer/service/LecturerService.java) | Thêm, sửa, tìm kiếm hồ sơ; khoa, bộ môn, thông tin định danh và định mức coi thi. |
| Import Excel giảng viên | [LecturerExcelImportService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/lecturer/service/LecturerExcelImportService.java)<br>[WorkbookImportMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/catalog/WorkbookImportMvcController.java) | Tải mẫu, kiểm tra mã GV/khoa/bộ môn, preview, xác nhận lưu. |
| Lịch bận | [LecturerBusyTimeController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/catalog/LecturerBusyTimeController.java)<br>[LecturerService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/lecturer/service/LecturerService.java)<br>[BusyTimeExcelMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/catalog/BusyTimeExcelMvcController.java)<br>`BusyTimeExcelImportService` | Đăng ký ngày/ca bận, kiểm quyền và dữ liệu trùng; nhập lịch bận Excel. |
| Portal giảng viên | [TeacherPortalMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/portal/TeacherPortalMvcController.java)<br>[TeacherDutyPortalService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/lecturer/service/TeacherDutyPortalService.java)<br>[DutyQueryService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/lecturer/service/DutyQueryService.java)<br>`TeacherDutyExportPortalService` | Tra cứu và xuất lịch coi thi đã công bố theo đúng giảng viên. Hiểu điểm gửi yêu cầu điều động; điều động được Đông xử lý. |

- **Repository:** [InvigilatorRepository](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/lecturer/repository/InvigilatorRepository.java), [LecturerBusyTimeRepository](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/lecturer/repository/LecturerBusyTimeRepository.java).
- **View:** [lecturers.html](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/resources/templates/mvc/catalog/lecturers.html), [busy-times.html](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/resources/templates/mvc/catalog/busy-times.html), `teacher-duties.html`.
- **Demo:** đăng ký một ca bận, thử đăng ký trùng, sau khi lịch được công bố đối chiếu ca coi thi không trùng lịch bận.
- **Test tham khảo:** [LecturerServiceTest](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/test/java/com/ess/modules/lecturer/service/LecturerServiceTest.java), [BusyTimeExcelImportServiceTest](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/test/java/com/ess/modules/lecturer/service/BusyTimeExcelImportServiceTest.java), `TeacherPortalServiceImplTest`.

**Ranh giới:** Dương quản lý dữ liệu và portal giảng viên; không cần phân tích thuật toán chọn cặp giám thị hoặc logic duyệt điều động.

## 5. Hoàng — Sinh viên và quản lý vận hành

| Nhóm chức năng | File xử lý chính | Nội dung cần nắm |
|---|---|---|
| Quản lý sinh viên và import | [StudentManagementMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/people/StudentManagementMvcController.java)<br>[StudentServiceImpl](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/student/service/impl/StudentServiceImpl.java)<br>[StudentFlagDetectionService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/student/service/StudentFlagDetectionService.java) | Quản lý hồ sơ, enrollment, tìm kiếm/phân trang, phân loại REGULAR/RETAKE/ADVANCED/COMPOSITE; import bảo toàn định danh và roster. |
| Roster, số báo danh và ghế | [ScheduleSeatingMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/schedule/ScheduleSeatingMvcController.java)<br>[SeatingRollCallService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/schedule/service/SeatingRollCallService.java)<br>[StandardCandidateNumbers](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/schedule/service/StandardCandidateNumbers.java) | Đọc đúng danh sách thí sinh, phân phòng/xếp ghế và sinh SBD; bảo toàn dữ liệu lịch sử. |
| Duyệt, công bố và khóa lịch | [ScheduleLifecycleMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/schedule/ScheduleLifecycleMvcController.java)<br>[ScheduleLifecycleService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/schedule/service/ScheduleLifecycleService.java) | CBKT gửi duyệt → ADMIN phê duyệt, công bố/khóa; kiểm lại roster và HC; mở khóa theo quy trình. |
| Portal sinh viên | [StudentPortalMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/portal/StudentPortalMvcController.java)<br>[StudentPortalServiceImpl](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/student/service/impl/StudentPortalServiceImpl.java)<br>[StudentExamScheduleQueryService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/student/service/impl/StudentExamScheduleQueryService.java) | Tra cứu môn, giờ, phòng, SBD và ghế theo đúng quyền; không lộ lịch chưa công bố. |
| Báo cáo, thông báo | [ReportingMvcController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/portal/ReportingMvcController.java)<br>[ReportServiceImpl](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/report/service/ReportServiceImpl.java)<br>[ReportExportServiceImpl](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/report/service/ReportExportServiceImpl.java)<br>`NotificationMvcController`<br>`EmailNotificationService` | Thống kê/xuất báo cáo, thông báo công bố, retry và nhắc lịch. |
| Audit Log | [MvcAuditLogController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/admin/MvcAuditLogController.java)<br>[AuditLogServiceImpl](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/admin/service/AuditLogServiceImpl.java)<br>[AuditLogExportServiceImpl](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/admin/service/AuditLogExportServiceImpl.java) | Ghi nhận người thao tác, thời gian và dữ liệu thay đổi; lọc và xuất nhật ký. |
| Backup & Restore | [MvcBackupController](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/mvc/admin/MvcBackupController.java)<br>[SystemAdminService](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/admin/service/SystemAdminService.java) | Sao lưu, checksum/schema, xác nhận restore và rollback an toàn; vô hiệu hóa session/cache khi cần. |

- **Repository:** [StudentRepository](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/student/repository/StudentRepository.java), [StudentEnrollmentRepository](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/java/com/ess/modules/student/repository/StudentEnrollmentRepository.java), `ExamRoomStudentRepository`, `ExamScheduleRepository`, `AuditLogRepository`, `SystemBackupRepository`.
- **View:** [students.html](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/resources/templates/mvc/people/students.html), [seating.html](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/main/resources/templates/mvc/schedule/seating.html), `matrix.html`, `student-exams.html`, `reports.html`, `audit-logs.html`, `backups.html`.
- **Demo:** gửi duyệt, công bố và khóa một lịch hợp lệ, đăng nhập SV để tra cứu lịch/SBD/ghế; mở audit thao tác và giới thiệu sao lưu/phục hồi.
- **Test tham khảo:** [StudentServiceTest](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/test/java/com/ess/modules/student/service/StudentServiceTest.java), [SeatingRollCallServiceTest](https://github.com/ESS-MVC/ESS_MVC/blob/75fbe10db4f693e1b97510302e38ced22e886163/backend/src/test/java/com/ess/modules/schedule/service/SeatingRollCallServiceTest.java), `ScheduleLifecycleFlowRegressionTest`, `StudentPortalServiceImplTest`, `SystemBackupRestoreIntegrationTest`.

**Lưu ý:** chỉ mô phỏng backup/restore trên môi trường QA cô lập; không khôi phục database thật hoặc gửi SMTP thật khi trình bày.

## 6. Kịch bản demo nhóm

Cả nhóm dùng một bộ dữ liệu thử nghiệm đã chuẩn bị, không chạy lại benchmark lớn.

| Bước | Thành viên | Thao tác minh họa |
|---|---|---|
| 1 | Đông | Đăng nhập, kiểm tra danh mục phòng và môn học |
| 2 | Dương | Đăng ký lịch bận của giảng viên |
| 3 | Khôi | Preflight, sinh lịch, so sánh các phương án thực sự được tạo |
| 4 | Đông | Thử chỉnh phòng/ca gây xung đột, giải thích việc từ chối |
| 5 | Hoàng | Duyệt, công bố lịch, tra cứu SBD và xem audit |
| 6 | Cả nhóm | Giải thích luồng dữ liệu, một trường hợp hợp lệ và một trường hợp bị từ chối |

## 7. Cách đọc source

Mỗi thành viên bắt đầu từ chức năng trên giao diện, lần theo **Controller → Service → Repository → Database → View**, rồi xem test tương ứng. Các bảng trên là danh sách file trọng tâm, không phải toàn bộ code cần học; Repository liệt kê dữ liệu liên quan, không nhất thiết được Controller gọi trực tiếp.

- **Source tham chiếu:** [phiên bản MVC đã nghiệm thu](https://github.com/ESS-MVC/ESS_MVC/tree/75fbe10db4f693e1b97510302e38ced22e886163). Các file trên liên kết trực tiếp đến phiên bản này; dev chưa tích hợp đầy đủ candidate.
- Phân công là phạm vi học, demo và phối hợp nghiệp vụ MVC; Jira ESS API, ownership kỹ thuật và quy tắc bảo vệ nhánh vẫn giữ nguyên. File dùng chung chỉ đọc phần liên quan; sửa code theo ownership và PR được Khôi duyệt.

## 8. Hướng dẫn học và luyện bảo vệ theo từng thành viên

Không học bằng cách mở tất cả file rồi đọc từ đầu đến cuối. Với mỗi bài, hãy chạy một thao tác nhỏ trên giao diện, mở Controller tương ứng, dùng IntelliJ **Ctrl+B** để đi đến method được gọi, theo tiếp Service và Repository. Quay lại giao diện để thấy kết quả. Tự ghi lại một sơ đồ gồm: dữ liệu vào → kiểm tra → xử lý → lưu/đọc → kết quả. Sau đó thử một trường hợp không hợp lệ. Các file trong mục 2–5 là bản đồ tra cứu; không yêu cầu thuộc lòng.

### Khôi — học cách hệ thống tự sinh lịch

| Thứ tự học | Thực hành trước | Đọc code và mục tiêu |
|---|---|---|
| 1. Hiểu dữ liệu bài toán | Mở lớp học phần, xem môn, danh sách SV, GV trực tiếp, phòng và ca thi. | `CourseSectionService` → `SectionDemandCompiler`. Giải thích Design C: cùng một môn có thể có nhiều lớp; giữ đúng roster và giảng viên trực tiếp, không gom tùy tiện. |
| 2. Hiểu các quy tắc | Quan sát ví dụ phòng trùng giờ, giám thị bận, phòng sai loại. | `ConstraintConfigService` → `HardConstraintValidator`. Hiểu đầu vào, từng HC bắt buộc, kết quả lỗi và lý do không được lưu nghiệm sai. Nhớ 3 loại phòng và 60/90/120 phút. |
| 3. Hiểu Solver | Dùng dữ liệu nhỏ, preflight rồi sinh lịch. Theo dõi tiến độ và phương án. | `ScheduleWorkbenchController` → `ScheduleOptimizationService` → `SectionAwarePlanningService` → `SectionCandidatePlanner`. Giải thích chọn ca/phòng/giám thị, DFS, quay lui khi bế tắc; pruning loại nhánh thiếu sức chứa/giám thị chắc chắn không thể hoàn thành. Không cần học mọi nhánh tối ưu ngay. |
| 4. Hiểu điểm và kết quả | Mở bảng so sánh phương án và báo cáo SC. | `SoftConstraintEvaluator` → `ScheduleComparisonServiceImpl`. Hiểu HC là điều kiện hợp lệ; SC là penalty có trọng số, Fitness đánh giá chất lượng; SC06 là ưu tiên, không phải bắt buộc. Nếu Fitness bằng nhau, cần hiểu tiêu chí phân hạng thực tế; không nói thuật toán bảo đảm tối ưu toàn cục. |

**Câu hỏi tự luyện:** Solver và Validator khác nhau thế nào? Vì sao thử một phòng có thể quay lui? Design C có tác dụng gì? Hai phương án cùng hợp lệ thì so sánh thế nào? Nếu thiếu phòng LAB thì hệ thống xử lý ra sao?  
**Ưu tiên:** bài 1–4 là trọng tâm. Phần kéo thả và công bố chỉ cần biết chúng gọi lại ràng buộc dùng chung.

### Đông — học dữ liệu, xác thực và chỉnh lịch

| Thứ tự học | Thực hành trước | Đọc code và mục tiêu |
|---|---|---|
| 1. Đăng nhập | Thử mật khẩu sai rồi đúng, xem chức năng của các vai trò. | `MvcAuthController` → `AuthService` → `AuthSessionService` → `UserRepository`. Hiểu kiểm credential, BCrypt, session, chuyển hướng; `MvcSecurityConfig` và filter kiểm quyền khi gửi request, không phải chỉ ẩn menu. |
| 2. Danh mục | Tìm phòng theo mã, lọc loại phòng, tìm môn theo mã/tên; chuyển trang. | `RoomCatalogController` → `RoomService` → `RoomRepository` → `rooms.html`. Sau đó đọc tương tự cho khoa/môn. Hiểu validation, keyword/filter trước phân trang và lý do không lấy toàn bộ dữ liệu rồi chia trang. |
| 3. Excel, scanner và khung ca | Preview một file có dòng lỗi; sửa lỗi, xác nhận; xem cấu hình ca. | `WorkbookImportMvcController` và service theo loại catalog; `MasterDataValidationMvcController` → `DataValidationScannerServiceImpl`; `ExamTimeframeServiceImpl`. Phân biệt preview và apply, không ghi dữ liệu dở dang khi validation thất bại. |
| 4. Chỉnh lịch | Trên lịch nháp, thử chuyển ca/phòng gây xung đột, rồi thử một vị trí hợp lệ. | `ScheduleMatrixController` → `ExamScheduleServiceImpl` → `ScheduleEditPolicy` và `HardConstraintValidator` dùng chung. Đông giải thích nhận thao tác, quyền, trạng thái, kiểm chứng, lưu hoặc rollback; Khôi giải thích chi tiết HC và thuật toán. |
| 5. Điều động và tài khoản | Xem yêu cầu điều động, chọn người thay phù hợp; xem quản lý tài khoản. | `WithdrawalReviewMvcController` → `WithdrawalApprovalService` → `ReplacementCandidateService`; `CoInvigilationProposalService`. Hiểu đủ điều kiện mới thay người. `AccountManagementMvcController` → `UserService` quản lý tài khoản, đổi/reset mật khẩu. |

**Câu hỏi tự luyện:** Tại sao đăng nhập đúng chưa chắc có quyền vào mọi trang? Preview Excel có ghi database chưa? Chỉnh lịch có chạy lại Solver không? Nếu đổi phòng sai loại hoặc giám thị sai khoa thì sao?  
**Ưu tiên:** học thật chắc bài 1, 2, 4 trước; bài 3 và 5 nối tiếp sau.

### Dương — học một luồng giảng viên hoàn chỉnh

| Thứ tự học | Thực hành trước | Đọc code và mục tiêu |
|---|---|---|
| 1. Hồ sơ giảng viên | Xem danh sách, tìm GV, xem khoa/bộ môn và cập nhật định mức hợp lệ. | `LecturerCatalogController` → `LecturerService` → `InvigilatorRepository` → `lecturers.html`. Hiểu dữ liệu gốc, kiểm đầu vào và quyền chỉnh sửa. |
| 2. Lịch bận | Đăng ký một ngày/ca; thử đăng ký trùng; xem lại danh sách bận. | `LecturerBusyTimeController` → `LecturerService` → `LecturerBusyTimeRepository` → `busy-times.html`. Hiểu kiểm tra mã GV, ngày, ca, trùng và quyền chỉ xem/sửa bản ghi được phép. |
| 3. Excel và portal | Dùng mẫu Excel giảng viên/lịch bận để preview; xem lịch coi thi đã công bố của chính GV. | `LecturerExcelImportService`, `BusyTimeExcelImportService`; `TeacherPortalMvcController` → `TeacherDutyPortalService` → `DutyQueryService` → `teacher-duties.html`. Hiểu kết quả nhập và vì sao portal không hiển thị lịch người khác. |

**Câu hỏi tự luyện:** Lịch bận được lưu ở đâu? Làm thế nào tránh nhập trùng? Solver lấy lịch bận để làm gì? GV có thể xem lịch của người khác không?  
**Ưu tiên:** học bài 2 trước để demo, sau đó bài 1 và 3. Không yêu cầu giải thích code chọn cặp giám thị hay duyệt điều động.

### Hoàng — học sinh viên, công bố và vận hành

| Thứ tự học | Thực hành trước | Đọc code và mục tiêu |
|---|---|---|
| 1. Quản lý sinh viên | Tìm một SV, xem các lượt đăng ký đúng chương trình/học lại/học vượt, lọc và đổi trang. | `StudentManagementMvcController` → `StudentServiceImpl` → `StudentRepository`/enrollment. Hiểu hợp nhất dữ liệu toàn bộ trước khi phân loại/lọc/phân trang, không đếm trùng. |
| 2. Roster và SBD | Mở chi tiết phòng thi, xem danh sách thí sinh và số ghế/SBD. | `ScheduleSeatingMvcController` → `SeatingRollCallService` → `ExamRoomStudentRepository`. Hiểu dữ liệu roster được bảo toàn; SBD/ghế sinh theo lịch hợp lệ. |
| 3. Duyệt và tra cứu | Cán bộ gửi duyệt; quản trị phê duyệt/công bố; chuyển sang SV tra cứu. | `ScheduleLifecycleMvcController` → `ScheduleLifecycleService`, rồi `StudentPortalMvcController` → `StudentPortalServiceImpl` → `StudentExamScheduleQueryService`. Hiểu trạng thái, kiểm lại ràng buộc trước công bố, khóa lịch và che thông tin chưa công bố. |
| 4. Báo cáo, thông báo và audit | Xem thống kê, xuất file, mở audit của thao tác công bố; xem trạng thái thông báo. | `ReportingMvcController` → `ReportServiceImpl`, `NotificationMvcController` → `EmailNotificationService`, `MvcAuditLogController` → `AuditLogServiceImpl`. Hiểu lọc đúng kỳ/phiên bản, retry và nội dung audit. |
| 5. Sao lưu/phục hồi | Xem trang backup và một bản sao QA; giải thích quy trình phục hồi bằng bằng chứng kiểm thử. | `MvcBackupController` → `SystemAdminService` → `SystemBackupRepository`. Hiểu checksum, schema, xác nhận trước khi restore, rollback snapshot và session/cache; không restore trực tiếp database thật trong demo. |

**Câu hỏi tự luyện:** Vì sao không thể công bố lịch có roster thay đổi? Khi nào sinh viên được xem SBD? Audit khác backup như thế nào? Tại sao phải kiểm checksum trước restore? Nếu restore thất bại thì xử lý ra sao?  
**Ưu tiên:** bài 3 và 2 để trình bày chính; bài 1, 4, 5 học tiếp để trả lời phản biện.

### Tiêu chí luyện tập của cả nhóm

Mỗi thành viên tự thực hành một lượt demo với dữ liệu giả, chỉ ra tối thiểu một Controller/Service/Repository/View của chức năng chính và giải thích một trường hợp bị hệ thống từ chối. Không dùng kết quả demo giả hoặc tuyên bố chức năng chưa thực sự kiểm tra. Các phần dùng chung đọc vừa đủ để hiểu kết nối; không chuyển quyền ownership kỹ thuật theo phạm vi trình bày.
