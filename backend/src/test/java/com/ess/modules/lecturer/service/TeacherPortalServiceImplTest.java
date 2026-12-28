package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.MyWithdrawalRequestDTO;
import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import com.ess.modules.lecturer.dto.TeacherPortalSummaryDTO;
import com.ess.modules.lecturer.entity.Faculty;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.FacultyRepository;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TeacherPortalServiceImplTest {

    @Mock
    private InvigilatorRepository invigilatorRepository;

    @Mock
    private ExamSessionRepository examSessionRepository;

    @Mock
    private LecturerBusyTimeRepository busyTimeRepository;

    @Mock
    private WithdrawRequestRepository withdrawRequestRepository;

    @Mock
    private StudentRegistrationRepository studentRegistrationRepository;

    @Mock
    private ExamTimeframeConfigRepository examTimeframeConfigRepository;

    @Mock
    private FacultyRepository facultyRepository;

    private TeacherPortalServiceImpl teacherPortalService;

    @BeforeEach
    void setUp() {
        FacultyNameResolver facultyNameResolver = new FacultyNameResolver(facultyRepository);
        DutyAssembler dutyAssembler = new DutyAssembler(facultyNameResolver);
        DutyQueryService dutyQueryService = new DutyQueryService(
                invigilatorRepository,
                examSessionRepository,
                busyTimeRepository,
                withdrawRequestRepository,
                studentRegistrationRepository,
                examTimeframeConfigRepository,
                new DutyFilterMatcher(),
                dutyAssembler);
        WithdrawalEvidenceStorage evidenceStorage = new WithdrawalEvidenceStorage();
        ReplacementCandidateService replacementCandidateService = new ReplacementCandidateService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                busyTimeRepository, facultyNameResolver);
        WithdrawalSubmissionService submissionService = new WithdrawalSubmissionService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                examTimeframeConfigRepository, busyTimeRepository, evidenceStorage,
                replacementCandidateService);
        WithdrawalRequestService withdrawalRequestService = new WithdrawalRequestService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                submissionService, replacementCandidateService);
        withdrawalRequestService.setClock(Clock.fixed(
                LocalDateTime.of(2026, 12, 1, 0, 0).atZone(ZoneId.systemDefault()).toInstant(),
                ZoneId.systemDefault()));
        teacherPortalService = new TeacherPortalServiceImpl(
                dutyQueryService,
                withdrawalRequestService,
                new DutyExcelExporter(),
                new DutyPdfExporter(facultyNameResolver),
                new DutyIcsExporter());
    }

    private Invigilator teacher(String code, Long id, String name) {
        return Invigilator.builder()
                .id(id)
                .teacherCode(code)
                .fullName(name)
                .phone("090" + id)
                .email(code.toLowerCase() + "@qnu.edu.vn")
                .facultyId(id)
                .build();
    }

    @Test
    @DisplayName("[ESS-54] getMySummary trả về đầy đủ định mức, ca phân công, ca bận và đơn chờ duyệt")
    void getMySummary_ShouldReturnAggregatedCounts() {
        Invigilator gv = Invigilator.builder().id(1L).teacherCode("GV001").fullName("TS. Nguyễn A").maxDutySlots(8).build();
        ExamSchedule published = ExamSchedule.builder().id(7L).status("PUBLISHED").build();
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByInvigilatorId(1L)).thenReturn(List.of(
                ExamSession.builder().id(101L).examSchedule(published).build(),
                ExamSession.builder().id(102L).examSchedule(published).build(),
                ExamSession.builder().id(103L)
                        .examSchedule(ExamSchedule.builder().id(8L).status("DRAFT").build()).build(),
                ExamSession.builder().id(104L)
                        .examSchedule(ExamSchedule.builder().id(9L).status("ARCHIVED").build()).build()));
        when(busyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(1L))
                .thenReturn(List.of(LecturerBusyTime.builder().id(10L).build()));
        when(withdrawRequestRepository.countByTeacherIdAndStatus(1L, "PENDING")).thenReturn(2L);
        when(withdrawRequestRepository.countByTeacherIdAndStatus(1L, "PENDING_PEER")).thenReturn(1L);

        TeacherPortalSummaryDTO summary = teacherPortalService.getMySummary("GV001");

        assertThat(summary.getTeacherId()).isEqualTo(1L);
        assertThat(summary.getMaxDutySlots()).isEqualTo(8);
        assertThat(summary.getAssignedDutiesCount()).isEqualTo(2);
        assertThat(summary.getBusySlotsCount()).isEqualTo(1);
        // ESS-56: tổng đơn chờ gồm PENDING + PENDING_PEER.
        assertThat(summary.getPendingWithdrawalsCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("[ESS-54] getMyDuties ánh xạ đủ cán bộ cùng coi, sĩ số và xuất Excel hợp lệ")
    void getMyDutiesAndExportExcel_ShouldIncludeCoProctorAndValidWorkbook() throws IOException {
        Invigilator gv1 = teacher("GV001", 1L, "TS. Nguyễn A");
        Invigilator gv2 = teacher("GV002", 2L, "ThS. Lê Thị Hoa");
        Subject subject = Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành").build();
        Room room = Room.builder().roomCode("B103").building("Tòa B").build();
        ExamSession session = ExamSession.builder()
                .id(88L)
                .examDate(LocalDate.of(2026, 12, 20))
                .timeSlot(2)
                .examSchedule(ExamSchedule.builder().status("PUBLISHED").build())
                .subject(subject)
                .room(room)
                .invigilators(List.of(gv1, gv2))
                .build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        when(examSessionRepository.findByInvigilatorId(1L)).thenReturn(List.of(session));
        when(studentRegistrationRepository.countByExamSessionIdIn(List.of(88L)))
                .thenReturn(List.<Object[]>of(new Object[]{88L, 42L}));
        when(facultyRepository.findById(2L))
                .thenReturn(Optional.of(Faculty.builder().id(2L).code("TOAN").name("Toán & Thống kê").build()));

        List<TeacherDutyDTO> duties = teacherPortalService.getMyDuties("GV001", "ALL", null);

        assertThat(duties).hasSize(1);
        TeacherDutyDTO duty = duties.get(0);
        assertThat(duty.getCoProctorName()).isEqualTo("ThS. Lê Thị Hoa");
        assertThat(duty.getCoProctorCode()).isEqualTo("GV002");
        assertThat(duty.getCoProctorPhone()).isEqualTo("0902");
        assertThat(duty.getCoProctorEmail()).isEqualTo("gv002@qnu.edu.vn");
        assertThat(duty.getCoProctorDepartment()).isEqualTo("Toán & Thống kê");
        assertThat(duty.getCoProctors()).hasSize(1);
        assertThat(duty.getCoProctors().get(0).getTeacherCode()).isEqualTo("GV002");
        assertThat(duty.getCoProctors().get(0).getDepartment()).isEqualTo("Toán & Thống kê");
        assertThat(duty.getStudentCount()).isEqualTo(42);
        assertThat(duty.getTimeRange()).isEqualTo("09:30 – 11:00");

        byte[] xlsx = teacherPortalService.exportMyDutiesExcel("GV001");
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertThat(wb.getSheetName(0)).isEqualTo("LichCoiThiCaNhan");
            assertThat(wb.getSheetAt(0).getRow(1).getCell(4).getStringCellValue()).isEqualTo("IT202");
            assertThat(wb.getSheetAt(0).getRow(1).getCell(8).getNumericCellValue()).isEqualTo(42d);
            assertThat(wb.getSheetAt(0).getRow(1).getCell(9).getStringCellValue()).isEqualTo("ThS. Lê Thị Hoa");
        }
    }

    @Test
    @DisplayName("[ESS-54] PDF/ICS dùng cấu hình ca thi và thời lượng thực tế (120 phút), có trạng thái lịch")
    void exportPdfAndIcs_ShouldUseConfiguredTimeAndActualDuration() throws IOException {
        Invigilator gv1 = teacher("GV001", 1L, "TS. Nguyễn A");
        Invigilator gv2 = teacher("GV002", 2L, "ThS. Lê Thị Hoa");
        ExamSchedule schedule = ExamSchedule.builder()
                .id(7L)
                .academicTerm("HK1-2026-2027")
                .status("PUBLISHED")
                .startDate(LocalDate.of(2026, 12, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .build();
        ExamSession session = ExamSession.builder()
                .id(88L)
                .examDate(LocalDate.of(2026, 12, 20))
                .timeSlot(1)
                .durationMinutes(120)
                .examSchedule(schedule)
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành")
                        .faculty("Công nghệ Thông tin").build())
                .room(Room.builder().roomCode("B103").building("Tòa B").build())
                .invigilators(List.of(gv1, gv2))
                .build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        when(examSessionRepository.findByInvigilatorId(1L)).thenReturn(List.of(session));
        when(studentRegistrationRepository.countByExamSessionIdIn(List.of(88L)))
                .thenReturn(List.<Object[]>of(new Object[]{88L, 42L}));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(timeframe(1, LocalTime.of(7, 0), 90)));

        TeacherDutyDTO duty = teacherPortalService.getMyDuties("GV001", "ALL", null).get(0);
        assertThat(duty.getTimeRange()).isEqualTo("07:00 – 09:00");
        assertThat(duty.getStartTime()).isEqualTo("07:00");
        assertThat(duty.getEndTime()).isEqualTo("09:00");
        assertThat(duty.getStatusLabel()).isEqualTo("Đã xác nhận");
        assertThat(duty.getAcademicTerm()).isEqualTo("HK1-2026-2027");

        String pdfText = extractPdfText(teacherPortalService.exportMyDutiesPdf("GV001", null));
        assertThat(pdfText).contains("GV001", "IT202", "Hệ điều hành", "07:00", "09:00");
        assertThat(pdfText).contains("42", "ThS. Lê Thị Hoa", "Đã xác nhận");

        String ics = new String(teacherPortalService.exportMyDutiesIcs("GV001", null), StandardCharsets.UTF_8);
        assertThat(ics).contains("BEGIN:VCALENDAR", "UID:ess-duty-88@ess.local");
        assertThat(ics).contains("BEGIN:VEVENT", "END:VEVENT", "END:VCALENDAR");
        assertThat(ics).contains("DTSTART;TZID=Asia/Ho_Chi_Minh:20261220T070000");
        assertThat(ics).contains("DTEND;TZID=Asia/Ho_Chi_Minh:20261220T090000");
        assertThat(ics).contains("SUMMARY:Coi thi IT202 - Hệ điều hành");
        assertThat(ics).contains("LOCATION:B103 - Tòa B");
        assertThat(ics).contains("END:VCALENDAR");
    }

    @Test
    @DisplayName("[ESS-54] giờ bắt đầu lấy theo cấu hình khung thời gian khi ca chưa có thời lượng")
    void getMyDuties_ShouldUseConfiguredStartTime() {
        Invigilator gv = teacher("GV001", 1L, "TS. Nguyễn A");
        ExamSession session = ExamSession.builder()
                .id(88L)
                .examDate(LocalDate.of(2026, 12, 20))
                .timeSlot(1)
                .examSchedule(ExamSchedule.builder().status("PUBLISHED").build())
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành").build())
                .room(Room.builder().roomCode("B103").build())
                .invigilators(List.of(gv))
                .build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByInvigilatorId(1L)).thenReturn(List.of(session));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(timeframe(1, LocalTime.of(8, 0), 90)));

        TeacherDutyDTO duty = teacherPortalService.getMyDuties("GV001", "ALL", null).get(0);

        assertThat(duty.getTimeRange()).isEqualTo("08:00 – 09:30");
    }

    @Test
    @DisplayName("[ESS-54] getMyDuties lọc theo học kỳ, đợt thi, ca, môn, phòng và khoa")
    void getMyDuties_ShouldApplyExtendedFilters() {
        Invigilator gv = teacher("GV001", 1L, "TS. Nguyễn A");
        ExamSchedule schedule1 = ExamSchedule.builder()
                .id(7L).academicTerm("HK1-2026-2027").status("PUBLISHED").build();
        ExamSchedule schedule2 = ExamSchedule.builder()
                .id(8L).academicTerm("HK2-2026-2027").status("PUBLISHED").build();
        ExamSession session1 = ExamSession.builder()
                .id(1L).examDate(LocalDate.of(2026, 12, 20)).timeSlot(1).examSchedule(schedule1)
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành")
                        .faculty("Công nghệ Thông tin").build())
                .room(Room.builder().roomCode("B103").build())
                .invigilators(List.of(gv)).build();
        ExamSession session2 = ExamSession.builder()
                .id(2L).examDate(LocalDate.of(2026, 12, 21)).timeSlot(2).examSchedule(schedule2)
                .subject(Subject.builder().subjectCode("MA101").subjectName("Giải tích")
                        .faculty("Toán - Thống kê").build())
                .room(Room.builder().roomCode("A201").build())
                .invigilators(List.of(gv)).build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByInvigilatorId(1L)).thenReturn(List.of(session1, session2));

        assertThat(ids(teacherPortalService.getMyDuties("GV001", filter("ALL", null,
                "HK1-2026-2027", null, null, null, null, null)))).containsExactly(1L);
        assertThat(ids(teacherPortalService.getMyDuties("GV001", filter("ALL", null,
                null, 8L, null, null, null, null)))).containsExactly(2L);
        assertThat(ids(teacherPortalService.getMyDuties("GV001", filter("ALL", null,
                null, null, 2, null, null, null)))).containsExactly(2L);
        assertThat(ids(teacherPortalService.getMyDuties("GV001", filter("ALL", null,
                null, null, null, "it202", null, null)))).containsExactly(1L);
        assertThat(ids(teacherPortalService.getMyDuties("GV001", filter("ALL", null,
                null, null, null, null, "b103", null)))).containsExactly(1L);
        assertThat(ids(teacherPortalService.getMyDuties("GV001", filter("ALL", null,
                null, null, null, null, null, "toán")))).containsExactly(2L);
    }

    @Test
    @DisplayName("[ESS-54] lịch DRAFT/ARCHIVED bị loại khỏi API, Excel và PDF")
    void getMyDuties_ShouldExcludeDraftAndArchivedSchedules() throws IOException {
        Invigilator gv = teacher("GV001", 1L, "TS. Nguyễn A");
        ExamSession archived = ExamSession.builder()
                .id(1L).examDate(LocalDate.of(2026, 12, 20)).timeSlot(1)
                .examSchedule(ExamSchedule.builder().id(7L).academicTerm("HK1-2026-2027")
                        .status(" archived ").build())
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành").build())
                .room(Room.builder().roomCode("B103").build())
                .invigilators(List.of(gv)).build();
        ExamSession draft = ExamSession.builder()
                .id(3L).examDate(LocalDate.of(2026, 12, 22)).timeSlot(3)
                .examSchedule(ExamSchedule.builder().id(9L).academicTerm("HK1-2026-2027")
                        .status(" draft ").build())
                .subject(Subject.builder().subjectCode("PH101").subjectName("Vật lý").build())
                .room(Room.builder().roomCode("C301").build())
                .invigilators(List.of(gv)).build();
        ExamSession active = ExamSession.builder()
                .id(2L).examDate(LocalDate.of(2026, 12, 21)).timeSlot(2)
                .examSchedule(ExamSchedule.builder().id(8L).academicTerm("HK1-2026-2027")
                        .status("PUBLISHED").build())
                .subject(Subject.builder().subjectCode("MA101").subjectName("Giải tích").build())
                .room(Room.builder().roomCode("A201").build())
                .invigilators(List.of(gv)).build();
        ExamSession pending = ExamSession.builder()
                .id(4L).examDate(LocalDate.of(2026, 12, 23)).timeSlot(4)
                .examSchedule(ExamSchedule.builder().id(10L).academicTerm("HK1-2026-2027")
                        .status("PENDING_APPROVAL").build())
                .subject(Subject.builder().subjectCode("IT998").subjectName("Chờ duyệt").build())
                .room(Room.builder().roomCode("D401").build())
                .invigilators(List.of(gv)).build();
        ExamSession approved = ExamSession.builder()
                .id(5L).examDate(LocalDate.of(2026, 12, 24)).timeSlot(5)
                .examSchedule(ExamSchedule.builder().id(11L).academicTerm("HK1-2026-2027")
                        .status("APPROVED").build())
                .subject(Subject.builder().subjectCode("IT997").subjectName("Đã duyệt").build())
                .room(Room.builder().roomCode("D402").build())
                .invigilators(List.of(gv)).build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByInvigilatorId(1L))
                .thenReturn(List.of(archived, draft, pending, approved, active));

        assertThat(ids(teacherPortalService.getMyDuties("GV001", "ALL", null))).containsExactly(2L);

        byte[] xlsx = teacherPortalService.exportMyDutiesExcel("GV001", null);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertThat(wb.getSheetAt(0).getLastRowNum()).isEqualTo(1);
            assertThat(wb.getSheetAt(0).getRow(1).getCell(4).getStringCellValue()).isEqualTo("MA101");
        }

        String pdfText = extractPdfText(teacherPortalService.exportMyDutiesPdf("GV001", null));
        assertThat(pdfText).contains("MA101").doesNotContain("IT202");
    }

    @Test
    @DisplayName("[ESS-54] submitWithdrawalRequest lưu đơn PENDING và chặn hủy khi đã duyệt")
    void submitAndCancelWithdrawal_ShouldEnforcePendingStatus() {
        Invigilator gv1 = Invigilator.builder().id(1L).teacherCode("GV001").fullName("TS. Nguyễn A").build();
        ExamSession session = ExamSession.builder()
                .id(88L)
                .examDate(LocalDate.of(2026, 12, 20))
                .timeSlot(2)
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành").examFormat("MULTIPLE_CHOICE").build())
                .room(Room.builder().roomCode("B103").build())
                .invigilators(List.of(gv1))
                .build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> {
            WithdrawRequest r = inv.getArgument(0);
            r.setId(55L);
            return r;
        });

        MockMultipartFile evidence = new MockMultipartFile(
                "evidence", "minh-chung.pdf", "application/pdf", "%PDF-1.4".getBytes());
        MyWithdrawalRequestDTO created = teacherPortalService.submitWithdrawalRequest(
                "GV001", 88L, "Bận hội đồng khoa học", null, evidence);

        assertThat(created.getId()).isEqualTo(55L);
        assertThat(created.getStatus()).isEqualTo("PENDING");

        WithdrawRequest approved = WithdrawRequest.builder().id(56L).teacherId(1L).status("APPROVED").build();
        when(withdrawRequestRepository.findByIdAndTeacherIdForUpdate(56L, 1L)).thenReturn(Optional.of(approved));

        assertThatThrownBy(() -> teacherPortalService.cancelPendingWithdrawal("GV001", 56L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Chờ duyệt");

        WithdrawRequest pending = WithdrawRequest.builder().id(55L).teacherId(1L).status("PENDING").build();
        when(withdrawRequestRepository.findByIdAndTeacherIdForUpdate(55L, 1L)).thenReturn(Optional.of(pending));
        when(withdrawRequestRepository.deleteByIdAndTeacherIdAndStatusIn(
                55L, 1L, WithdrawalRequestService.CANCELLABLE_STATUSES)).thenReturn(1);
        teacherPortalService.cancelPendingWithdrawal("GV001", 55L);
        verify(withdrawRequestRepository).deleteByIdAndTeacherIdAndStatusIn(
                55L, 1L, WithdrawalRequestService.CANCELLABLE_STATUSES);
    }

    @Test
    @DisplayName("[ESS-54] submitWithdrawalRequest từ chối ca thi không được phân công cho giảng viên")
    void submitWithdrawalRequest_WhenSessionNotAssignedToTeacher_ShouldThrowBusinessException() {
        Invigilator gv1 = Invigilator.builder().id(1L).teacherCode("GV001").fullName("TS. Nguyễn A").build();
        Invigilator gv2 = Invigilator.builder().id(2L).teacherCode("GV002").fullName("ThS. Lê Thị Hoa").build();
        ExamSession session = ExamSession.builder()
                .id(88L)
                .examDate(LocalDate.of(2026, 12, 20))
                .timeSlot(2)
                .invigilators(List.of(gv2))
                .build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));

        assertThatThrownBy(() -> teacherPortalService.submitWithdrawalRequest("GV001", 88L, "Bận công tác", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("không thuộc danh sách ca thi được phân công");

        verify(withdrawRequestRepository, never()).save(any(WithdrawRequest.class));
    }

    @Test
    @DisplayName("[ESS-56] resubmit không xóa đơn PENDING đã có và bị từ chối")
    void submitWithdrawalRequest_WhenPendingExists_ShouldRejectAndNotDelete() {
        Invigilator gv = teacher("GV001", 1L, "TS. Nguyễn A");
        ExamSession session = ExamSession.builder()
                .id(88L)
                .examDate(LocalDate.of(2026, 12, 10))
                .timeSlot(2)
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành").examFormat("MULTIPLE_CHOICE").build())
                .invigilators(List.of(gv))
                .build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(
                eq(1L), eq(88L), anyCollection())).thenReturn(true);

        MockMultipartFile evidence = new MockMultipartFile(
                "evidence", "minh-chung.pdf", "application/pdf", "%PDF-1.4".getBytes());

        assertThatThrownBy(() -> teacherPortalService.submitWithdrawalRequest(
                "GV001", 88L, "Bận đột xuất", null, evidence))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("đang chờ");

        verify(withdrawRequestRepository, never()).deleteByTeacherIdAndSessionIdAndStatus(
                any(), any(), eq("DRAFT"));
        verify(withdrawRequestRepository, never()).save(any(WithdrawRequest.class));
    }

    @Test
    @DisplayName("[ESS-56][FR-11] submitWithdrawalRequest chặn ca thi còn < 48h, ca đã qua và mã GV thay thế không tồn tại")
    void submitWithdrawalRequest_ShouldEnforce48HourRuleAndValidateSuggestedReplacement() {
        Invigilator gv = Invigilator.builder().id(1L).teacherCode("GV001").fullName("TS. A").build();
        ExamSession urgentSession = ExamSession.builder()
                .id(90L).examDate(LocalDate.of(2026, 12, 2)).timeSlot(1)
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành").examFormat("MULTIPLE_CHOICE").build())
                .invigilators(List.of(gv)).build();
        ExamSession pastSession = ExamSession.builder()
                .id(91L).examDate(LocalDate.of(2026, 11, 30)).timeSlot(1)
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành").examFormat("MULTIPLE_CHOICE").build())
                .invigilators(List.of(gv)).build();
        ExamSession futureSession = ExamSession.builder()
                .id(92L).examDate(LocalDate.of(2026, 12, 10)).timeSlot(2)
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành").examFormat("MULTIPLE_CHOICE").build())
                .invigilators(List.of(gv)).build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByIdForUpdate(90L)).thenReturn(Optional.of(urgentSession));
        when(examSessionRepository.findByIdForUpdate(91L)).thenReturn(Optional.of(pastSession));
        when(examSessionRepository.findByIdForUpdate(92L)).thenReturn(Optional.of(futureSession));
        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(
                eq(1L), eq(92L), eq(List.of("PENDING", "PENDING_PEER")))).thenReturn(false);
        when(invigilatorRepository.findByTeacherCode("GV999")).thenReturn(Optional.empty());

        MockMultipartFile evidence = new MockMultipartFile(
                "evidence", "minh-chung.pdf", "application/pdf", "%PDF-1.4".getBytes());

        assertThatThrownBy(() -> teacherPortalService.submitWithdrawalRequest("GV001", 90L, "Bận đột xuất", null, evidence))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("48 giờ");

        assertThatThrownBy(() -> teacherPortalService.submitWithdrawalRequest("GV001", 91L, "Quá hạn", null, evidence))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("đã bắt đầu hoặc đã kết thúc");

        assertThatThrownBy(() -> teacherPortalService.submitWithdrawalRequest("GV001", 92L, "Bận công tác", "GV999", evidence))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("GV999");
    }

    @Test
    @DisplayName("[ESS-54] getMySummary & getMyDuties khi khong tim thay giang vien -> Tra ve gia tri mac dinh an toan")
    void getMySummaryAndDuties_WhenInvigilatorNotFound_ShouldReturnSafeDefaults() {
        when(invigilatorRepository.findByTeacherCode("ADMIN")).thenReturn(Optional.empty());

        TeacherPortalSummaryDTO summary = teacherPortalService.getMySummary("admin");
        List<TeacherDutyDTO> duties = teacherPortalService.getMyDuties("admin", "ALL", null);

        assertThat(summary.getTeacherId()).isNull();
        assertThat(summary.getMaxDutySlots()).isEqualTo(8);
        assertThat(summary.getAssignedDutiesCount()).isZero();
        assertThat(duties).isEmpty();
    }

    @Test
    @DisplayName("[ESS-54] getMyDuties loc theo ngay cu the, tuan va thang lich")
    void getMyDuties_WhenFilteredByDateOrRange_ShouldFilterAccurately() {
        Invigilator gv = Invigilator.builder().id(1L).teacherCode("GV001").fullName("TS. A").build();
        LocalDate today = LocalDate.now();
        LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate weekEnd = weekStart.plusDays(6);
        LocalDate monthStart = today.withDayOfMonth(1);
        LocalDate monthEnd = today.with(TemporalAdjusters.lastDayOfMonth());
        LocalDate inMonthNotWeek = weekEnd.isBefore(monthEnd) ? weekEnd.plusDays(1) : monthStart;

        ExamSession inWeek = ExamSession.builder()
                .id(1L).examDate(today).timeSlot(1)
                .examSchedule(ExamSchedule.builder().status("PUBLISHED").build())
                .subject(Subject.builder().subjectCode("S1").subjectName("M1").build())
                .room(Room.builder().roomCode("A1").build())
                .invigilators(List.of(gv)).build();
        ExamSession inMonth = ExamSession.builder()
                .id(2L).examDate(inMonthNotWeek).timeSlot(3)
                .examSchedule(ExamSchedule.builder().status("PUBLISHED").build())
                .subject(Subject.builder().subjectCode("S2").subjectName("M2").build())
                .room(Room.builder().roomCode("A2").build())
                .invigilators(List.of(gv)).build();
        ExamSession farFuture = ExamSession.builder()
                .id(3L).examDate(today.plusMonths(3)).timeSlot(4)
                .examSchedule(ExamSchedule.builder().status("PUBLISHED").build())
                .subject(Subject.builder().subjectCode("S3").subjectName("M3").build())
                .room(Room.builder().roomCode("A3").build())
                .invigilators(List.of(gv)).build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByInvigilatorId(1L)).thenReturn(List.of(inWeek, inMonth, farFuture));

        assertThat(ids(teacherPortalService.getMyDuties("GV001", "WEEK", null))).containsExactly(1L);
        assertThat(ids(teacherPortalService.getMyDuties("GV001", "MONTH", null)))
                .containsExactlyElementsOf(inMonthNotWeek.isBefore(today) ? List.of(2L, 1L) : List.of(1L, 2L));
        assertThat(ids(teacherPortalService.getMyDuties("GV001", "ALL", inMonthNotWeek.toString())))
                .containsExactly(2L);
        assertThat(teacherPortalService.getMyDuties("GV001", "ALL", "not-a-date")).hasSize(3);
    }

    @Test
    @DisplayName("[ESS-54] submitWithdrawalRequest chan thieu sessionId, ly do trong va trung don PENDING")
    void submitWithdrawalRequest_WhenInvalidOrDuplicatePending_ShouldThrowBusinessException() {
        assertThatThrownBy(() -> teacherPortalService.submitWithdrawalRequest("GV001", null, "Lý do", null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> teacherPortalService.submitWithdrawalRequest("GV001", 88L, "   ", null))
                .isInstanceOf(BusinessException.class);

        Invigilator gv = Invigilator.builder().id(1L).teacherCode("GV001").build();
        ExamSession session = ExamSession.builder()
                .id(88L)
                .examDate(LocalDate.of(2026, 12, 10)).timeSlot(2)
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành").examFormat("MULTIPLE_CHOICE").build())
                .invigilators(List.of(gv))
                .build();
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(
                eq(1L), eq(88L), eq(List.of("PENDING", "PENDING_PEER")))).thenReturn(true);

        assertThatThrownBy(() -> teacherPortalService.submitWithdrawalRequest("GV001", 88L, "Trùng đơn", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("đang chờ duyệt");
    }

    @Test
    @DisplayName("[ESS-178] Gửi đề xuất bị chặn khi GV thay đã coi ca khác cùng khung giờ trên lịch PUBLISHED khác (HC-05)")
    void submitWithdrawalRequest_BlocksSubstituteBusyInOtherPublishedSchedule() {
        Invigilator requester = Invigilator.builder().id(1L).teacherCode("GV001").facultyId(1L).departmentId(10L).build();
        Invigilator substitute = Invigilator.builder().id(2L).teacherCode("GV002").facultyId(1L).departmentId(10L).build();
        Invigilator currentPartner = Invigilator.builder().id(3L).teacherCode("GV003").facultyId(1L).departmentId(10L).build();
        Invigilator otherPartner = Invigilator.builder().id(4L).teacherCode("GV004").facultyId(1L).departmentId(10L).build();
        ExamSchedule schedule1 = ExamSchedule.builder().id(1L).academicTerm("HK1_2026").status("PUBLISHED").build();
        ExamSchedule schedule2 = ExamSchedule.builder().id(2L).academicTerm("HK2_2026").status("PUBLISHED").build();
        Subject practical = Subject.builder().id(1L).subjectCode("IT401").subjectName("Hệ điều hành")
                .examFormat("PRACTICAL").faculty("CNTT").responsibleDepartmentId(10L).isGeneral(false).build();
        ExamSession current = ExamSession.builder().id(88L).examSchedule(schedule1)
                .examDate(LocalDate.of(2027, 12, 20)).timeSlot(1).subject(practical)
                .invigilators(List.of(requester, currentPartner)).build();
        ExamSession other = ExamSession.builder().id(89L).examSchedule(schedule2)
                .examDate(LocalDate.of(2027, 12, 20)).timeSlot(1).subject(practical)
                .invigilators(List.of(substitute, otherPartner)).build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(requester));
        when(invigilatorRepository.findByTeacherCode("GV002")).thenReturn(Optional.of(substitute));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(current));
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of(other));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(1L, 2L)).thenReturn(0L);
        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(
                eq(1L), eq(88L), eq(List.of("PENDING", "PENDING_PEER")))).thenReturn(false);

        assertThatThrownBy(() -> teacherPortalService.submitWithdrawalRequest("GV001", 88L, "Đổi ca", "GV002"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("không còn phù hợp");

        verify(withdrawRequestRepository, never()).save(any(WithdrawRequest.class));
    }

    @Test
    @DisplayName("[ESS-54] getMyWithdrawalRequests tra ve lich su don kem ten giang vien thay the")
    void getMyWithdrawalRequests_ShouldMapSessionAndSubstituteName() {
        Invigilator gv1 = Invigilator.builder().id(1L).teacherCode("GV001").fullName("TS. A").build();
        Invigilator sub = Invigilator.builder().id(2L).teacherCode("GV002").fullName("ThS. Lê Thị Hoa").build();
        ExamSession session = ExamSession.builder()
                .id(88L).examDate(LocalDate.of(2026, 12, 20)).timeSlot(2)
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành").build())
                .room(Room.builder().roomCode("B103").build()).build();
        WithdrawRequest req = WithdrawRequest.builder()
                .id(10L).teacherId(1L).sessionId(88L).proposedSubstituteId(2L)
                .reason("Bận công tác").status("APPROVED").reviewNote("Đã duyệt")
                .peerConfirmedAt(LocalDateTime.of(2026, 12, 15, 10, 0)).build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        when(withdrawRequestRepository.findByTeacherIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(req));
        when(examSessionRepository.findAllById(List.of(88L))).thenReturn(List.of(session));
        when(invigilatorRepository.findAllById(List.of(2L))).thenReturn(List.of(sub));

        List<MyWithdrawalRequestDTO> list = teacherPortalService.getMyWithdrawalRequests("GV001");

        assertThat(list).hasSize(1);
        assertThat(list.get(0).getSubjectName()).isEqualTo("Hệ điều hành");
        assertThat(list.get(0).getSubstituteName()).isEqualTo("ThS. Lê Thị Hoa");
        assertThat(list.get(0).getSubstituteCode()).isEqualTo("GV002");
        assertThat(list.get(0).getRequesterName()).isEqualTo("TS. A");
        assertThat(list.get(0).getRequesterCode()).isEqualTo("GV001");
        assertThat(list.get(0).getPeerConfirmedAt()).isEqualTo("2026-12-15T10:00");
        assertThat(list.get(0).getReviewNote()).isEqualTo("Đã duyệt");
    }

    @Test
    @DisplayName("[ESS-56] getMyWithdrawalRequests ưu tiên giảng viên thực tế được phân công hơn người được đề xuất")
    void getMyWithdrawalRequests_PrefersAssignedInvigilatorOverProposed() {
        Invigilator gv1 = Invigilator.builder().id(1L).teacherCode("GV001").fullName("TS. A").build();
        Invigilator proposed = Invigilator.builder().id(2L).teacherCode("GV002").fullName("ThS. Đề xuất").build();
        Invigilator assigned = Invigilator.builder().id(3L).teacherCode("GV003").fullName("TS. Phân công").build();
        ExamSession session = ExamSession.builder()
                .id(88L).examDate(LocalDate.of(2026, 12, 20)).timeSlot(2)
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành").build())
                .room(Room.builder().roomCode("B103").build()).build();
        WithdrawRequest req = WithdrawRequest.builder()
                .id(11L).teacherId(1L).sessionId(88L).proposedSubstituteId(2L)
                .assignedInvigilatorId(3L).reason("Bận công tác").status("APPROVED").build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        when(withdrawRequestRepository.findByTeacherIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(req));
        when(examSessionRepository.findAllById(List.of(88L))).thenReturn(List.of(session));
        when(invigilatorRepository.findAllById(List.of(2L, 3L))).thenReturn(List.of(proposed, assigned));

        List<MyWithdrawalRequestDTO> list = teacherPortalService.getMyWithdrawalRequests("GV001");

        assertThat(list).hasSize(1);
        assertThat(list.get(0).getSubstituteName()).isEqualTo("TS. Phân công");
        assertThat(list.get(0).getSubstituteCode()).isEqualTo("GV003");
        assertThat(list.get(0).getProposedSubstituteId()).isEqualTo(2L);
        assertThat(list.get(0).getAssignedInvigilatorId()).isEqualTo(3L);
    }

    @Test
    @DisplayName("submitWithdrawalRequest lưu tệp minh chứng hợp lệ và chặn định dạng không cho phép")
    void submitWithdrawalRequest_WithEvidenceFile_ShouldPersistValidAndRejectInvalid(@TempDir Path tempDir) {
        teacherPortalService.setUploadDir(tempDir.toString());
        Invigilator gv = Invigilator.builder().id(1L).teacherCode("GV001").fullName("TS. A").build();
        ExamSession session = ExamSession.builder()
                .id(88L).examDate(LocalDate.of(2026, 12, 20)).timeSlot(2)
                .subject(Subject.builder().subjectCode("IT202").subjectName("Hệ điều hành").examFormat("MULTIPLE_CHOICE").build())
                .room(Room.builder().roomCode("B103").build())
                .invigilators(List.of(gv))
                .build();

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> {
            WithdrawRequest r = inv.getArgument(0);
            r.setId(99L);
            return r;
        });

        MockMultipartFile validPdf = new MockMultipartFile(
                "evidence", "giay-xac-nhan.pdf", "application/pdf", "%PDF-1.4".getBytes()
        );
        teacherPortalService.submitWithdrawalRequest("GV001", 88L, "Bận công tác", null, validPdf);

        ArgumentCaptor<WithdrawRequest> captor = ArgumentCaptor.forClass(WithdrawRequest.class);
        verify(withdrawRequestRepository).save(captor.capture());
        String savedPath = captor.getValue().getEvidencePath();
        assertThat(savedPath).startsWith("withdrawals/").endsWith(".pdf");
        assertThat(Files.exists(tempDir.resolve(savedPath))).isTrue();

        MockMultipartFile invalidExe = new MockMultipartFile(
                "evidence", "malware.exe", "application/octet-stream", new byte[]{1, 2}
        );
        assertThatThrownBy(() -> teacherPortalService.submitWithdrawalRequest(
                "GV001", 88L, "Bận công tác", null, invalidExe))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("PDF, PNG hoặc JPG");

        MockMultipartFile spoofedPdf = new MockMultipartFile(
                "evidence", "fake.pdf", "application/pdf", "NOT_A_REAL_PDF_CONTENT".getBytes()
        );
        assertThatThrownBy(() -> teacherPortalService.submitWithdrawalRequest(
                "GV001", 88L, "Bận công tác", null, spoofedPdf))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("MIME");

        byte[] oversizedPdf = new byte[(5 * 1024 * 1024) + 10];
        oversizedPdf[0] = '%';
        oversizedPdf[1] = 'P';
        oversizedPdf[2] = 'D';
        oversizedPdf[3] = 'F';
        oversizedPdf[4] = '-';
        MockMultipartFile hugePdf = new MockMultipartFile(
                "evidence", "huge.pdf", "application/pdf", oversizedPdf
        );
        assertThatThrownBy(() -> teacherPortalService.submitWithdrawalRequest(
                "GV001", 88L, "Bận công tác", null, hugePdf))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("5MB");
    }

    private TeacherDutyFilter filter(
            String range,
            String date,
            String academicTerm,
            Long examScheduleId,
            Integer timeSlot,
            String subjectCode,
            String roomCode,
            String faculty
    ) {
        return TeacherDutyFilter.of(
                range, date, academicTerm, examScheduleId, timeSlot, subjectCode, roomCode, faculty);
    }

    private List<Long> ids(List<TeacherDutyDTO> duties) {
        return duties.stream().map(TeacherDutyDTO::getSessionId).toList();
    }

    private ExamTimeframeConfig timeframe(int slot, LocalTime startTime, int durationMinutes) {
        ExamSlotConfig slotConfig = ExamSlotConfig.builder()
                .slotNumber(slot)
                .label("Ca " + slot)
                .startTime(startTime)
                .durationMinutes(durationMinutes)
                .build();
        return ExamTimeframeConfig.builder()
                .id(1L)
                .startDate(LocalDate.of(2026, 12, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .requiredSlots(4)
                .slots(List.of(slotConfig))
                .build();
    }

    private String extractPdfText(byte[] pdfBytes) throws IOException {
        PdfReader reader = new PdfReader(pdfBytes);
        try {
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            StringBuilder text = new StringBuilder();
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                text.append(extractor.getTextFromPage(page)).append(' ');
            }
            return text.toString().replaceAll("\\s+", " ");
        } finally {
            reader.close();
        }
    }
}
