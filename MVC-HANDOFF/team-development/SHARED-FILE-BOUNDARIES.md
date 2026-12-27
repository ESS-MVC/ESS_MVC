# Phạm vi sở hữu và bảo vệ source dùng chung

Nguồn duy nhất: `SOURCE-OWNERSHIP-RULES.tsv` là bản **byte-for-byte** của ma trận 724 file mới nhất, không phân công lại. Checkpoint nguồn `45ce38313ea0ece5877847a8f8928f6c20870ec250de8cec29c1c46c5d75025d`. SHA256 fingerprint khác commit hash Git.

**Khôi 316, Đông 78, Dương 42, Hoàng 288** là số file có owner chính, không phải quyền sửa vô điều kiện: migration, lõi bất biến, file dùng chung luôn có điều kiện bổ sung. Không lấy số lượng file làm mục tiêu. Bất kỳ path mới chưa có trong ma trận đều phải đăng ký phạm vi trước, không tự quyền sửa. Owner chính duy nhất, người phối hợp không trở thành đồng sở hữu. Mọi path khác chỉ đọc nếu chưa được phê duyệt. Không sửa API gốc, GitHub/Jira gốc, DB nhóm.

## Luật bắt buộc trước khi mở PR

- Đóng băng 31 bảng nghiệp vụ, 32 migration đến V33 (mọi migration, file ledger/seed schema chỉ đọc ở cả 4 nhóm), Solver, HC01-09, SC01-06/Fitness, toàn bộ Design C, logic roster/phân phòng/SBD và publish/lock/withdraw/co-invigilation. Không tự xóa, đổi tên, di chuyển/chia package hoặc giảm kiểm tra, không sửa test để khỏi lỗi.
- File owner Khôi mặc định chỉ đọc. Nếu file có handler thuộc thành viên khác thật sự thì chỉ thay cụ thể handler đó sau review Khôi; không được sửa protected method, helper/gate, dependency dùng cho nghiệp vụ lõi. Không cho phép một PR rộng chỉ vì cùng tên package. Không thay scope rule từ PR để tự cấp quyền; quy tắc từ nhánh đích, cập nhật ownership qua PR quản trị riêng được Khôi duyệt.
- Dương: TeacherPortalMvcController hiện tại có duties và export thuộc Dương; các requests/newRequest/submit/cancel/confirm/reject thuộc Khôi; giữ nguyên các helper withdrawal, evidence, eligibility, peer approval, co-invigilation. TeacherPortalService/Impl, TeacherPortalSummaryDTO, InvigilatorDutyService chỉ các method duty-read/summary/export (getTeachingDutySchedule/generateICSFile nếu cần); không sửa phần withdrawal.
- Đông: ScheduleConstraintMvcController chỉ timeframe/saveTimeframe; giữ configuration/saveSoft/clusters/saveCluster, Preflight, HC09 và timeblock. Schedule/timeframe.html phục vụ Đông, nhưng validation/time policy cần Khôi review. MasterDataController thuộc Đông, chỉ thay import aliases Dương/Hoàng bằng link/adapter đến form của mỗi nhóm, không copy importer.
- Hoàng: ReportingMvcController chỉ overview/export/report UI; masterExport đã thay service native Khôi và đã nghiệm thu. ScheduleSeatingMvcController chỉ view/export/attendance nếu cần presentation parity đã xin review Khôi; không thay autoSort, roomSeating mutation, allocation, service cấp SBD hoặc đường POST+CSRF cho attendance. Portal, student enrollment dùng dữ liệu section/roster của Khôi, không sửa khóa và không tự tạo đồng bộ dữ liệu. Publication notification outbox Khôi bất biến, dispatch/report Hoàng.
- SecurityConfig/MvcSecurityConfig, session filter, auth, maintenance và DTO/exception chung Hoàng quản trị, toàn 4 nhóm phối hợp. Không mở access để test pass; giữ scoped POST /mvc/schedules/{scheduleId}/move-data + CSRF, role, membership; deny các route đã loại. Bảo toàn maintenance/snapshot/revalidation, exact BIGINT và transaction gate.
- File shared: PR phải ghi phạm vi method, rationale, diff context, test chứng minh phần đó và test ranh giới, owner chính + người phối hợp review; nếu có lõi cần Khôi chấp thuận. Nếu không cấu hình được quyền review bắt buộc, chỉ Khôi tích hợp patch đã review vào dev/main; không quảng cáo branch protection đang hoạt động.
- Test dùng chung: không xóa assertion/skip; sửa test REST sang native MVC bảo toàn semantics, CSRF, dữ liệu, role. Mỗi thành viên phải tự chạy test của họ và kiểm thử luồng thực tế. Tất cả QA DB riêng.

## Bảng path dùng chung

Mỗi dòng có một owner chính; cột phạm vi handler là nguyên văn ma trận. Cần đối chiếu file/handler và bảo toàn hành vi hiện hành, không dùng tên trong TSV để cấp quyền blanket. Tất cả file migration bị khóa dù owner nào. Các path có phối hợp được liệt kê đầy đủ dưới đây.

| Path | Owner | Phối hợp review | Ranh giới (ma trận) |
|---|---|---|---|
| `backend/src/main/java/com/ess/common/dto/ApiResponse.java` | Hoàng | Khôi; Đông; Dương | Exception/DTO/serialization common |
| `backend/src/main/java/com/ess/common/dto/ErrorDetail.java` | Hoàng | Khôi; Đông; Dương | Exception/DTO/serialization common |
| `backend/src/main/java/com/ess/common/dto/ExcelImportResultDTO.java` | Đông | Hoàng; Dương; Khôi | Danh mục/import helper dùng chung |
| `backend/src/main/java/com/ess/common/dto/PageResponse.java` | Hoàng | Khôi; Đông; Dương | Exception/DTO/serialization common |
| `backend/src/main/java/com/ess/common/enums/RoomType.java` | Đông | Hoàng; Dương; Khôi | Danh mục/import helper dùng chung |
| `backend/src/main/java/com/ess/common/exception/BusinessException.java` | Hoàng | Khôi; Đông; Dương | Exception/DTO/serialization common |
| `backend/src/main/java/com/ess/common/exception/GlobalExceptionHandler.java` | Hoàng | Khôi; Đông; Dương | Exception/DTO/serialization common |
| `backend/src/main/java/com/ess/common/exception/ResourceNotFoundException.java` | Hoàng | Khôi; Đông; Dương | Exception/DTO/serialization common |
| `backend/src/main/java/com/ess/common/util/CampusCatalogPolicy.java` | Hoàng | Khôi; Đông; Dương | Exception/DTO/serialization common |
| `backend/src/main/java/com/ess/common/util/ExamDurationPolicy.java` | Hoàng | Khôi; Đông; Dương | Exception/DTO/serialization common |
| `backend/src/main/java/com/ess/common/util/StrictExcelHelper.java` | Đông | Hoàng; Dương; Khôi | Danh mục/import helper dùng chung |
| `backend/src/main/java/com/ess/common/util/VietnamesePdfFontHelper.java` | Hoàng | Khôi; Dương | Font/export dùng chung |
| `backend/src/main/java/com/ess/config/JacksonConfig.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/main/java/com/ess/config/JwtAuthenticationFilter.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/main/java/com/ess/config/JwtTokenProvider.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/main/java/com/ess/config/MaintenanceModeFilter.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/main/java/com/ess/config/RateLimitingFilter.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/main/java/com/ess/config/SecurityConfig.java` | Hoàng | Khôi; Đông; Dương | Hoàng: security chain stateless module chung; deny route Khôi đã nghỉ, session/CSRF MVC không đổi. |
| `backend/src/main/java/com/ess/EssBackendApplication.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/main/java/com/ess/modules/constraint/dto/ExamSlotConfigDTO.java` | Đông | Khôi | Quản lý config khung cơ sở; không sở hữu luật kiểm HC09 |
| `backend/src/main/java/com/ess/modules/constraint/dto/ExamTimeframeConfigDTO.java` | Đông | Khôi | Quản lý config khung cơ sở; không sở hữu luật kiểm HC09 |
| `backend/src/main/java/com/ess/modules/constraint/dto/TimeframeCapacityResponseDTO.java` | Đông | Khôi | Quản lý config khung cơ sở; không sở hữu luật kiểm HC09 |
| `backend/src/main/java/com/ess/modules/constraint/entity/ExamSlotConfig.java` | Đông | Khôi | Quản lý config khung cơ sở; không sở hữu luật kiểm HC09 |
| `backend/src/main/java/com/ess/modules/constraint/entity/ExamTimeframeConfig.java` | Đông | Khôi | Quản lý config khung cơ sở; không sở hữu luật kiểm HC09 |
| `backend/src/main/java/com/ess/modules/constraint/repository/ExamTimeframeConfigRepository.java` | Đông | Khôi | Quản lý config khung cơ sở; không sở hữu luật kiểm HC09 |
| `backend/src/main/java/com/ess/modules/constraint/service/ExamTimeframeService.java` | Đông | Khôi | Quản lý config khung cơ sở; không sở hữu luật kiểm HC09 |
| `backend/src/main/java/com/ess/modules/constraint/service/impl/ExamTimeframeServiceImpl.java` | Đông | Khôi | Quản lý config khung cơ sở; không sở hữu luật kiểm HC09 |
| `backend/src/main/java/com/ess/modules/constraint/timeblock/ScheduleTimeBlock.java` | Khôi | Đông; Dương; Hoàng | Gate/timeblock dùng chung mọi mutation |
| `backend/src/main/java/com/ess/modules/constraint/timeblock/ScheduleTimeBlockRepository.java` | Khôi | Đông; Dương; Hoàng | Gate/timeblock dùng chung mọi mutation |
| `backend/src/main/java/com/ess/modules/constraint/timeblock/ScheduleTimeBlockRule.java` | Khôi | Đông; Dương; Hoàng | Gate/timeblock dùng chung mọi mutation |
| `backend/src/main/java/com/ess/modules/constraint/timeblock/ScheduleTimeBlockService.java` | Khôi | Đông; Dương; Hoàng | Gate/timeblock dùng chung mọi mutation |
| `backend/src/main/java/com/ess/modules/constraint/timeblock/TimeBlockInterval.java` | Khôi | Đông; Dương; Hoàng | Gate/timeblock dùng chung mọi mutation |
| `backend/src/main/java/com/ess/modules/lecturer/controller/FacultyController.java` | Đông | Khôi; Dương | Danh mục khoa dùng chung |
| `backend/src/main/java/com/ess/modules/lecturer/controller/TeacherPortalController.java` | Dương | Khôi | Dương: 5 REST read/summary/export; handler điều động Khôi đã bỏ, dùng TeacherPortalMvcController. |
| `backend/src/main/java/com/ess/modules/lecturer/dto/EligibleReplacementOptionDTO.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/dto/FacultyDTO.java` | Đông | Khôi; Dương | Danh mục khoa dùng chung |
| `backend/src/main/java/com/ess/modules/lecturer/dto/IncomingSwapRequestDTO.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/dto/MyWithdrawalRequestDTO.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/dto/TeacherPortalSummaryDTO.java` | Dương | Khôi | Dương: duties/summary/export Excel/PDF/ICS; Khôi: withdraw submit/cancel/swap candidates/peer confirm/reject |
| `backend/src/main/java/com/ess/modules/lecturer/dto/WithdrawalApprovalItemDTO.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/dto/WithdrawDTO.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/entity/Faculty.java` | Đông | Khôi; Dương | Danh mục khoa dùng chung |
| `backend/src/main/java/com/ess/modules/lecturer/entity/WithdrawRequest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/repository/FacultyRepository.java` | Đông | Khôi; Dương | Danh mục khoa dùng chung |
| `backend/src/main/java/com/ess/modules/lecturer/repository/WithdrawRequestRepository.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/ExamBusyTimeSnapshot.java` | Khôi | Đông; Dương | Ràng buộc dùng dữ liệu lịch bận/BM và môn |
| `backend/src/main/java/com/ess/modules/lecturer/service/FacultyNameResolver.java` | Đông | Khôi; Dương | Danh mục khoa dùng chung |
| `backend/src/main/java/com/ess/modules/lecturer/service/FacultyService.java` | Đông | Khôi; Dương | Danh mục khoa dùng chung |
| `backend/src/main/java/com/ess/modules/lecturer/service/InvigilatorDutyService.java` | Khôi | Dương | Điều động và thay thế một chiều; Dương phụ trách getTeachingDutySchedule/generateICSFile khi facade dùng chung |
| `backend/src/main/java/com/ess/modules/lecturer/service/ReplacementCandidateService.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/SubjectPolicy.java` | Khôi | Đông; Dương | Ràng buộc dùng dữ liệu lịch bận/BM và môn |
| `backend/src/main/java/com/ess/modules/lecturer/service/TeacherPortalService.java` | Dương | Khôi | Dương: duties/summary/export Excel/PDF/ICS; Khôi: withdraw submit/cancel/swap candidates/peer confirm/reject |
| `backend/src/main/java/com/ess/modules/lecturer/service/TeacherPortalServiceImpl.java` | Dương | Khôi | Dương: duties/summary/export Excel/PDF/ICS; Khôi: withdraw submit/cancel/swap candidates/peer confirm/reject |
| `backend/src/main/java/com/ess/modules/lecturer/service/TeacherWithdrawalPortalService.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/WithdrawalApprovalScheduleLock.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/WithdrawalApprovalService.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/WithdrawalAttachmentService.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/WithdrawalDeadlinePolicy.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/WithdrawalEmailService.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/WithdrawalEvidenceStorage.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/WithdrawalRequestMapper.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/WithdrawalRequestService.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/WithdrawalRosterPolicy.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/WithdrawalSectionPolicy.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/lecturer/service/WithdrawalSubmissionService.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/main/java/com/ess/modules/portal/controller/NotificationController.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/portal/dto/EmailQueueLogItemDTO.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/portal/dto/PublishEmailQueueSummaryDTO.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/portal/dto/Reminder24hHistoryItemDTO.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/portal/dto/Reminder24hSummaryDTO.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/portal/entity/NotificationDispatchLog.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/portal/repository/NotificationDispatchLogRepository.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/portal/service/EmailNotificationService.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/portal/service/MailDeliveryClient.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/report/controller/ReportController.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/report/dto/BuildingUtilizationDTO.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/report/dto/DailySlotStatDTO.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/report/dto/InvigilatorWorkloadDTO.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/report/dto/ReportOverviewDTO.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/report/dto/TopSubjectStatDTO.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/report/service/ReportExportService.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/report/service/ReportExportServiceImpl.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/report/service/ReportService.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/report/service/ReportServiceImpl.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/main/java/com/ess/modules/room/controller/MasterDataController.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/controller/RoomController.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/dto/ConfirmCleanResponseDTO.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/dto/DataScanIssueDTO.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/dto/DataScanReportDTO.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/dto/InlineEditResultDTO.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/dto/RoomDTO.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/dto/ValidationReportDTO.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/entity/Room.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/repository/RoomRepository.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/service/DataValidationScannerService.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/service/DataValidationScannerServiceImpl.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/service/InlineEditService.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/service/InlineEditServiceImpl.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/service/RoomService.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/room/service/RoomValidator.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/main/java/com/ess/modules/schedule/dto/MasterScheduleExportFilter.java` | Hoàng | Khôi | Xem/tải/định dạng roster/SBD sẵn có; không cấp lại SBD |
| `backend/src/main/java/com/ess/modules/schedule/dto/SeatingCandidateDTO.java` | Khôi | Hoàng | Hoàng tiêu thụ roster/SBD/lịch; không viết lại lifecycle |
| `backend/src/main/java/com/ess/modules/schedule/service/PublicationNotificationOutbox.java` | Khôi | Hoàng |  |
| `backend/src/main/java/com/ess/modules/schedule/service/RollCallDocumentBuilder.java` | Hoàng | Khôi | Xem/tải/định dạng roster/SBD sẵn có; không cấp lại SBD |
| `backend/src/main/java/com/ess/modules/schedule/service/ScheduleExportService.java` | Hoàng | Khôi | Xem/tải/định dạng roster/SBD sẵn có; không cấp lại SBD |
| `backend/src/main/java/com/ess/modules/schedule/service/ScheduleExportServiceImpl.java` | Hoàng | Khôi | Xem/tải/định dạng roster/SBD sẵn có; không cấp lại SBD |
| `backend/src/main/java/com/ess/modules/schedule/service/SeatingRollCallService.java` | Khôi | Hoàng | Hoàng tiêu thụ roster/SBD/lịch; không viết lại lifecycle |
| `backend/src/main/java/com/ess/modules/section/CourseSectionAudit.java` | Khôi | Đông; Hoàng; Dương | C; ghi dữ liệu qua gate, rõ khóa định danh |
| `backend/src/main/java/com/ess/modules/section/CourseSectionService.java` | Khôi | Đông; Hoàng; Dương | C; ghi dữ liệu qua gate, rõ khóa định danh |
| `backend/src/main/java/com/ess/modules/section/SectionSnapshot.java` | Khôi | Đông; Hoàng; Dương | C; ghi dữ liệu qua gate, rõ khóa định danh |
| `backend/src/main/java/com/ess/modules/section/SectionWorkbookService.java` | Khôi | Đông; Hoàng; Dương | C; ghi dữ liệu qua gate, rõ khóa định danh |
| `backend/src/main/java/com/ess/modules/student/controller/SubjectController.java` | Đông | Khôi | Danh mục môn/hình thức thi/BM phụ trách |
| `backend/src/main/java/com/ess/modules/student/dto/SubjectDTO.java` | Đông | Khôi | Danh mục môn/hình thức thi/BM phụ trách |
| `backend/src/main/java/com/ess/modules/student/dto/SubjectResourceWarningDTO.java` | Đông | Khôi | Danh mục môn/hình thức thi/BM phụ trách |
| `backend/src/main/java/com/ess/modules/student/entity/Student.java` | Hoàng | Khôi | Legacy import/cờ; liên kết lớp C không suy đoán |
| `backend/src/main/java/com/ess/modules/student/entity/StudentEnrollment.java` | Hoàng | Khôi | Legacy import/cờ; liên kết lớp C không suy đoán |
| `backend/src/main/java/com/ess/modules/student/entity/StudentRegistration.java` | Khôi | Hoàng | Dữ liệu roster/chỗ/SBD; Hoàng tra cứu và sửa dữ liệu quản trị theo service guard |
| `backend/src/main/java/com/ess/modules/student/entity/Subject.java` | Đông | Khôi | Danh mục môn/hình thức thi/BM phụ trách |
| `backend/src/main/java/com/ess/modules/student/repository/StudentEnrollmentRepository.java` | Hoàng | Khôi | Legacy import/cờ; liên kết lớp C không suy đoán |
| `backend/src/main/java/com/ess/modules/student/repository/StudentRegistrationRepository.java` | Khôi | Hoàng | Dữ liệu roster/chỗ/SBD; Hoàng tra cứu và sửa dữ liệu quản trị theo service guard |
| `backend/src/main/java/com/ess/modules/student/repository/SubjectRepository.java` | Đông | Khôi | Danh mục môn/hình thức thi/BM phụ trách |
| `backend/src/main/java/com/ess/modules/student/service/impl/StudentFlagDetectionServiceImpl.java` | Hoàng | Khôi | Legacy import/cờ; liên kết lớp C không suy đoán |
| `backend/src/main/java/com/ess/modules/student/service/impl/StudentServiceImpl.java` | Hoàng | Khôi | Legacy import/cờ; liên kết lớp C không suy đoán |
| `backend/src/main/java/com/ess/modules/student/service/impl/SubjectServiceImpl.java` | Đông | Khôi | Danh mục môn/hình thức thi/BM phụ trách |
| `backend/src/main/java/com/ess/modules/student/service/StudentScheduleCache.java` | Hoàng | Khôi |  |
| `backend/src/main/java/com/ess/modules/student/service/SubjectService.java` | Đông | Khôi | Danh mục môn/hình thức thi/BM phụ trách |
| `backend/src/main/java/com/ess/mvc/catalog/CatalogMvcAdvice.java` | Đông | Dương | Dùng chung catalog nếu advice/UI |
| `backend/src/main/java/com/ess/mvc/catalog/CatalogUi.java` | Đông | Dương | Dùng chung catalog nếu advice/UI |
| `backend/src/main/java/com/ess/mvc/MvcAuthController.java` | Hoàng | Khôi; Đông; Dương | Security/session và dashboard do Hoàng quản trị; các cụm sử dụng |
| `backend/src/main/java/com/ess/mvc/MvcIsolationGuard.java` | Hoàng | Khôi; Đông; Dương | Security/session và dashboard do Hoàng quản trị; các cụm sử dụng |
| `backend/src/main/java/com/ess/mvc/MvcNavigation.java` | Hoàng | Khôi; Đông; Dương | Security/session và dashboard do Hoàng quản trị; các cụm sử dụng |
| `backend/src/main/java/com/ess/mvc/MvcSecurityConfig.java` | Hoàng | Khôi; Đông; Dương | Security/session và dashboard do Hoàng quản trị; các cụm sử dụng |
| `backend/src/main/java/com/ess/mvc/MvcSessionAuthenticationFilter.java` | Hoàng | Khôi; Đông; Dương | Security/session và dashboard do Hoàng quản trị; các cụm sử dụng |
| `backend/src/main/java/com/ess/mvc/people/PeopleMvcErrors.java` | Hoàng | Khôi; Đông; Dương | Helpers/binding dùng chung quản trị và SV |
| `backend/src/main/java/com/ess/mvc/people/PeopleViews.java` | Hoàng | Khôi; Đông; Dương | Helpers/binding dùng chung quản trị và SV |
| `backend/src/main/java/com/ess/mvc/portal/PortalMvcErrors.java` | Hoàng | Khôi; Dương | Portal hỗ trợ dùng chung |
| `backend/src/main/java/com/ess/mvc/portal/PortalResponses.java` | Hoàng | Khôi; Dương | Portal hỗ trợ dùng chung |
| `backend/src/main/java/com/ess/mvc/portal/TeacherPortalMvcController.java` | Dương | Khôi | Dương: duties/export; Khôi: requests/newRequest/submit/cancel/confirm/reject |
| `backend/src/main/java/com/ess/mvc/schedule/ScheduleConstraintMvcController.java` | Khôi | Đông | Khôi: configuration/saveSoft/clusters/saveCluster; Đông: timeframe/saveTimeframe |
| `backend/src/main/java/com/ess/mvc/schedule/ScheduleSeatingMvcController.java` | Khôi | Hoàng | Khôi: roomSeating/createRoomSeating/sessionStudents/autoSort; Hoàng: roomAttendance/sessionAttendance/export |
| `backend/src/main/resources/application.yml` | Hoàng | Khôi; Đông; Dương | Cấu hình khởi động, bảo mật, DB/sink cô lập |
| `backend/src/main/resources/db/migration/V10__create_exam_timeframe_tables.sql` | Đông | Khôi | Khung thời gian cơ sở |
| `backend/src/main/resources/db/migration/V17__create_exam_room_students_table.sql` | Khôi | Hoàng | Roster/chỗ ngồi |
| `backend/src/main/resources/db/migration/V1__init_exam_scheduling_schema.sql` | Khôi | Đông; Dương; Hoàng | Schema lịch thi cơ sở (chia sẻ cả 4) |
| `backend/src/main/resources/db/migration/V20__add_schedule_scope_and_notification_logs.sql` | Khôi | Hoàng | Scope lịch + log thông báo (Hoàng) |
| `backend/src/main/resources/db/migration/V23__create_faculties_table.sql` | Đông | Dương; Khôi | Khoa |
| `backend/src/main/resources/db/migration/V28__add_exam_room_students_schedule_sbd_unique.sql` | Khôi | Hoàng | Unique SBD |
| `backend/src/main/resources/db/migration/V2__seed_exam_scheduling_data.sql` | Khôi | Đông; Dương; Hoàng | Seed demo cơ sở (chia sẻ cả 4) |
| `backend/src/main/resources/db/migration/V32__add_subject_responsible_department.sql` | Đông | Khôi | BM phụ trách môn; Khôi dùng trong HC07 |
| `backend/src/main/resources/db/migration/V33__add_faculty_section_scheduling.sql` | Khôi | Đông; Dương; Hoàng | Toàn bộ C; các cột liên kết vào catalog/SV dùng chung |
| `backend/src/main/resources/db/migration/V6__add_department_and_quota_check_to_invigilators.sql` | Dương | Khôi | BM và quota GV |
| `backend/src/main/resources/db/migration/V7__create_lecturer_busy_times.sql` | Dương | Khôi | Lịch bận GV |
| `backend/src/main/resources/fonts/LiberationSans-Bold.ttf` | Hoàng | Dương; Khôi | Font PDF dùng chung |
| `backend/src/main/resources/fonts/LiberationSans-Regular.ttf` | Hoàng | Dương; Khôi | Font PDF dùng chung |
| `backend/src/main/resources/META-INF/additional-spring-configuration-metadata.json` | Hoàng | Khôi; Đông; Dương | Cấu hình khởi động, bảo mật, DB/sink cô lập |
| `backend/src/main/resources/META-INF/spring.factories` | Hoàng | Khôi; Đông; Dương | Cấu hình khởi động, bảo mật, DB/sink cô lập |
| `backend/src/main/resources/static/mvc-assets/catalog.css` | Đông | Dương | CSS/JS danh mục dùng chung |
| `backend/src/main/resources/static/mvc-assets/ess.css` | Hoàng | Khôi; Đông; Dương | Asset dùng chung; mỗi chủ nghiệp vụ bảo trì use case của mình |
| `backend/src/main/resources/static/mvc-assets/people.css` | Hoàng | Khôi; Đông; Dương | Asset dùng chung; mỗi chủ nghiệp vụ bảo trì use case của mình |
| `backend/src/main/resources/static/mvc-assets/portal.css` | Hoàng | Khôi; Đông; Dương | Asset dùng chung; mỗi chủ nghiệp vụ bảo trì use case của mình |
| `backend/src/main/resources/templates/mvc/catalog/error.html` | Đông | Dương | Fragment/giao diện lỗi danh mục dùng chung |
| `backend/src/main/resources/templates/mvc/catalog/fragments.html` | Đông | Dương | Fragment/giao diện lỗi danh mục dùng chung |
| `backend/src/main/resources/templates/mvc/dashboard.html` | Hoàng | Khôi; Đông; Dương | Dashboard, số liệu/điều hướng phân quyền |
| `backend/src/main/resources/templates/mvc/fragments.html` | Hoàng | Khôi; Đông; Dương | Layout, fragment, header/footer/sidebar |
| `backend/src/main/resources/templates/mvc/people/error.html` | Hoàng | Khôi; Đông; Dương | Fragment thông báo/error dùng chung |
| `backend/src/main/resources/templates/mvc/people/messages.html` | Hoàng | Khôi; Đông; Dương | Fragment thông báo/error dùng chung |
| `backend/src/main/resources/templates/mvc/portal/error.html` | Hoàng | Khôi; Dương | Giao diện lỗi portal dùng chung |
| `backend/src/main/resources/templates/mvc/portal/teacher-duties.html` | Dương | Khôi | Portal lịch coi thi; nút rút ca dẫn vào workflow Khôi |
| `backend/src/main/resources/templates/mvc/schedule/matrix-actions.html` | Khôi | Hoàng | Khôi tạo/xếp chỗ/SBD/lifecycle; Hoàng chỉ xem và tải danh sách/điểm danh/xuất |
| `backend/src/main/resources/templates/mvc/schedule/seating.html` | Khôi | Hoàng | Khôi tạo/xếp chỗ/SBD/lifecycle; Hoàng chỉ xem và tải danh sách/điểm danh/xuất |
| `backend/src/main/resources/templates/mvc/schedule/timeframe.html` | Đông | Khôi | Form khung giờ cấu hình; Khôi kiểm HC09/timeblock |
| `backend/src/test/java/com/ess/common/dto/DtoSerializationContractTest.java` | Hoàng | Khôi; Đông; Dương | Exception/DTO/serialization common |
| `backend/src/test/java/com/ess/common/exception/GlobalExceptionHandlerTest.java` | Hoàng | Khôi; Đông; Dương | Exception/DTO/serialization common |
| `backend/src/test/java/com/ess/common/util/StrictExcelHelperTest.java` | Đông | Hoàng; Dương; Khôi | Danh mục/import helper dùng chung |
| `backend/src/test/java/com/ess/common/util/VietnamesePdfFontHelperTest.java` | Hoàng | Khôi; Dương | Font/export dùng chung |
| `backend/src/test/java/com/ess/config/JwtSecurityTest.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/test/java/com/ess/config/PasswordEncoderFunctionalTest.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/test/java/com/ess/config/RateLimitingFilterTest.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/test/java/com/ess/config/SecurityFilterChainTest.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/test/java/com/ess/EssBackendApplicationTests.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/test/java/com/ess/FlywayMigrationIntegrationTest.java` | Khôi | Hoàng; Đông; Dương | Oracle/migration test liên module |
| `backend/src/test/java/com/ess/modules/constraint/controller/ConstraintConfigControllerTest.java` | Khôi | Đông | Khôi: kiểm thử MVC cluster/bottleneck; GET/PUT timeframe REST đã bỏ. |
| `backend/src/test/java/com/ess/modules/constraint/controller/ExamTimeframeControllerTest.java` | Đông | Khôi | Đông: MVC time frame; phối hợp Khôi score/CSRF. Không đổi quyền nghiệp vụ. |
| `backend/src/test/java/com/ess/modules/constraint/repository/ExamTimeframeConfigRepositoryContractTest.java` | Đông | Khôi | Quản lý config khung cơ sở; không sở hữu luật kiểm HC09 |
| `backend/src/test/java/com/ess/modules/constraint/service/impl/ExamTimeframeServiceImplTest.java` | Đông | Khôi | Quản lý config khung cơ sở; không sở hữu luật kiểm HC09 |
| `backend/src/test/java/com/ess/modules/constraint/timeblock/MaintenancePolicyGateTest.java` | Khôi | Đông; Dương; Hoàng | Gate/timeblock dùng chung mọi mutation |
| `backend/src/test/java/com/ess/modules/constraint/timeblock/ScheduleTimeBlockRuleTest.java` | Khôi | Đông; Dương; Hoàng | Gate/timeblock dùng chung mọi mutation |
| `backend/src/test/java/com/ess/modules/constraint/timeblock/ScheduleTimeBlockServiceTest.java` | Khôi | Đông; Dương; Hoàng | Gate/timeblock dùng chung mọi mutation |
| `backend/src/test/java/com/ess/modules/lecturer/controller/FacultyControllerTest.java` | Đông | Khôi; Dương | Danh mục khoa dùng chung |
| `backend/src/test/java/com/ess/modules/lecturer/controller/TeacherPortalControllerTest.java` | Dương | Khôi | Dương: kiểm thử read/summary/export; test điều động đã chuyển TeacherWithdrawalMvcControllerTest (Khôi). |
| `backend/src/test/java/com/ess/modules/lecturer/controller/TeacherWithdrawalMvcControllerTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/controller/WithdrawalApprovalControllerBranchTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/controller/WithdrawalApprovalControllerTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/ExplicitResponsibleDepartmentFixtureTest.java` | Khôi | Đông; Dương | Ràng buộc dùng dữ liệu lịch bận/BM và môn |
| `backend/src/test/java/com/ess/modules/lecturer/service/FacultyNameResolverTest.java` | Đông | Khôi; Dương | Danh mục khoa dùng chung |
| `backend/src/test/java/com/ess/modules/lecturer/service/InvigilatorDutyServiceBranchTest.java` | Khôi | Dương | Điều động và thay thế một chiều; Dương phụ trách getTeachingDutySchedule/generateICSFile khi facade dùng chung |
| `backend/src/test/java/com/ess/modules/lecturer/service/InvigilatorDutyServiceTest.java` | Khôi | Dương | Điều động và thay thế một chiều; Dương phụ trách getTeachingDutySchedule/generateICSFile khi facade dùng chung |
| `backend/src/test/java/com/ess/modules/lecturer/service/ReplacementCandidateServiceTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/SubjectPolicyTest.java` | Khôi | Đông; Dương | Ràng buộc dùng dữ liệu lịch bận/BM và môn |
| `backend/src/test/java/com/ess/modules/lecturer/service/TeacherPortalServiceImplTest.java` | Dương | Khôi | Dương: duties/summary/export Excel/PDF/ICS; Khôi: withdraw submit/cancel/swap candidates/peer confirm/reject |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalApprovalRosterRegressionTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalApprovalServiceTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalAttachmentCurrentStateRegressionTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalAttachmentServiceTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalConcurrencyIntegrationTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalDeadlinePolicyTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalEmailAndAttachmentTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalEmailServiceBranchTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalRequestServiceEdgeTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalSectionPolicyTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalServiceTestFixture.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalSubmissionServiceTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/lecturer/service/WithdrawalSwapFlowTest.java` | Khôi | Dương | Điều động; portal Dương liên kết |
| `backend/src/test/java/com/ess/modules/portal/controller/NotificationControllerTest.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/test/java/com/ess/modules/portal/service/EmailNotificationServiceTest.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/test/java/com/ess/modules/report/controller/ReportControllerTest.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/test/java/com/ess/modules/report/service/ReportExportServiceImplTest.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/test/java/com/ess/modules/report/service/ReportServiceImplTest.java` | Hoàng | Khôi | Sử dụng lịch chính thức/notification từ lịch |
| `backend/src/test/java/com/ess/modules/room/controller/MasterDataControllerTest.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/test/java/com/ess/modules/room/controller/RoomControllerTest.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/test/java/com/ess/modules/room/service/DataValidationScannerServiceTest.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/test/java/com/ess/modules/room/service/InlineEditServiceTest.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/test/java/com/ess/modules/room/service/RoomServiceTest.java` | Đông | Khôi | Scanner kiểm dữ liệu cấu trúc, không chứng minh khả thi Solver |
| `backend/src/test/java/com/ess/modules/schedule/controller/NativeSeatingMvcTestSupport.java` | Khôi | Hoàng | Hoàng tiêu thụ roster/SBD/lịch; không viết lại lifecycle |
| `backend/src/test/java/com/ess/modules/schedule/controller/ScheduleExportControllerTest.java` | Hoàng | Khôi | Hoàng: kiểm thử xuất lịch qua ScheduleSeatingMvcController native. Khôi phối hợp SBD/CSRF. |
| `backend/src/test/java/com/ess/modules/schedule/service/ScheduleExportServiceTest.java` | Hoàng | Khôi | Xem/tải/định dạng roster/SBD sẵn có; không cấp lại SBD |
| `backend/src/test/java/com/ess/modules/schedule/service/SeatingAllocationContractTest.java` | Khôi | Hoàng | Hoàng tiêu thụ roster/SBD/lịch; không viết lại lifecycle |
| `backend/src/test/java/com/ess/modules/schedule/service/SeatingBalancedCapacityRegressionTest.java` | Khôi | Hoàng | Hoàng tiêu thụ roster/SBD/lịch; không viết lại lifecycle |
| `backend/src/test/java/com/ess/modules/schedule/service/SeatingConcurrencyRegressionTest.java` | Khôi | Hoàng | Hoàng tiêu thụ roster/SBD/lịch; không viết lại lifecycle |
| `backend/src/test/java/com/ess/modules/schedule/service/SeatingDomainSeparationTest.java` | Khôi | Hoàng | Hoàng tiêu thụ roster/SBD/lịch; không viết lại lifecycle |
| `backend/src/test/java/com/ess/modules/schedule/service/SeatingRollCallExportTest.java` | Hoàng | Khôi | Xem/tải/định dạng roster/SBD sẵn có; không cấp lại SBD |
| `backend/src/test/java/com/ess/modules/schedule/service/SeatingRollCallServiceTest.java` | Khôi | Hoàng | Hoàng tiêu thụ roster/SBD/lịch; không viết lại lifecycle |
| `backend/src/test/java/com/ess/modules/section/SectionWorkbookServiceTest.java` | Khôi | Đông; Hoàng; Dương | C; ghi dữ liệu qua gate, rõ khóa định danh |
| `backend/src/test/java/com/ess/modules/student/controller/SubjectControllerTest.java` | Đông | Khôi | Danh mục môn/hình thức thi/BM phụ trách |
| `backend/src/test/java/com/ess/modules/student/service/StudentRegistrationScopeTest.java` | Hoàng | Khôi |  |
| `backend/src/test/java/com/ess/modules/student/service/SubjectServiceImplTest.java` | Đông | Khôi | Danh mục môn/hình thức thi/BM phụ trách |
| `backend/src/test/java/com/ess/mvc/AuthMvcParityTest.java` | Hoàng | Khôi; Đông; Dương | Security/session và dashboard do Hoàng quản trị; các cụm sử dụng |
| `backend/src/test/java/com/ess/mvc/catalog/CatalogFormsTest.java` | Đông | Dương | Test department fields/mẫu môn Đông; lecturerTemplateUsesExistingHeadersAndTextDepartmentCell Dương |
| `backend/src/test/java/com/ess/mvc/MvcIsolationGuardTest.java` | Hoàng | Khôi; Đông; Dương | Security/session và dashboard do Hoàng quản trị; các cụm sử dụng |
| `backend/src/test/java/com/ess/mvc/MvcNavigationTest.java` | Hoàng | Khôi; Đông; Dương | Security/session và dashboard do Hoàng quản trị; các cụm sử dụng |
| `backend/src/test/java/com/ess/mvc/MvcSecurityChainTest.java` | Hoàng | Khôi; Đông; Dương | Security/session và dashboard do Hoàng quản trị; các cụm sử dụng |
| `backend/src/test/java/com/ess/mvc/MvcSessionAuthenticationFilterTest.java` | Hoàng | Khôi; Đông; Dương | Security/session và dashboard do Hoàng quản trị; các cụm sử dụng |
| `backend/src/test/java/com/ess/mvc/people/PeopleMvcControllerTest.java` | Hoàng | Khôi | Covers accounts + student roster; Khôi phối hợp validation roster |
| `backend/src/test/java/com/ess/mvc/portal/PortalMvcAdaptersTest.java` | Hoàng | Khôi; Dương | personalExams Hoàng; teacherSubmission/officerApproval Khôi |
| `backend/src/test/java/com/ess/mvc/portal/RoomAndDepartmentReportingTest.java` | Hoàng | Khôi; Dương | Portal hỗ trợ dùng chung |
| `backend/src/test/java/com/ess/OpenApiIntegrationTest.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/test/java/com/ess/oracle/Sprint2BusinessOracleTest.java` | Khôi | Hoàng; Đông; Dương | Oracle/migration test liên module |
| `backend/src/test/java/com/ess/oracle/Sprint3BusinessOracleTest.java` | Khôi | Hoàng; Đông; Dương | Oracle/migration test liên module |
| `backend/src/test/java/com/ess/PendingWithdrawMigrationTest.java` | Khôi | Hoàng; Đông; Dương | Oracle/migration test liên module |
| `backend/src/test/java/com/ess/RealDatabaseIntegrationTest.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
| `backend/src/test/java/com/ess/security/ControllerRbacAnnotationsTest.java` | Hoàng | Khôi; Đông; Dương | Boot/config/security/integration dùng chung |
