package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.EligibleReplacementOptionDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * ESS-256: Unit Tests cho gợi ý GV thay thế (rảnh/cùng Khoa-Bộ môn/< max_slots),
 * chặn hết quota max_slots, lịch bận HC-05, khác Bộ môn HC-07 & hoán đổi ACID.
 */
@ExtendWith(MockitoExtension.class)
class WithdrawalApprovalServiceTest {

    @Mock private InvigilatorRepository invigilatorRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private WithdrawRequestRepository withdrawRequestRepository;
    @Mock private LecturerBusyTimeRepository lecturerBusyTimeRepository;
    @Mock private LifecycleSuccessAuditWriter auditLogService;
    @Mock private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    @Mock private WithdrawalEmailService withdrawalEmailService;

    private InvigilatorDutyService service;
    private LocalDate examDate;

    @BeforeEach
    void setUp() {
        service = WithdrawalServiceTestFixture.dutyService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                lecturerBusyTimeRepository, examTimeframeConfigRepository, null,
                auditLogService, withdrawalEmailService,
                mock(TeacherDutyPortalService.class), mock(TeacherDutyExportPortalService.class),
                null);
        examDate = LocalDate.now().plusDays(10);
    }

    @Test
    @DisplayName("ESS-256: Gợi ý GV thay thế lọc đúng 3 điều kiện: rảnh ca/không báo bận, cùng Bộ môn, < max_duty_slots")
    void eligibleReplacementsFiltersCorrectly() {
        Invigilator orig = Invigilator.builder().id(1L).teacherCode("GV01").fullName("GV Gốc").facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator okCandidate = Invigilator.builder().id(2L).teacherCode("GV02").fullName("GV Hợp lệ").facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator maxedOut = Invigilator.builder().id(3L).teacherCode("GV03").fullName("GV Hết Quota").facultyId(1L).departmentId(10L).maxDutySlots(4).isActive(true).build();
        Invigilator busyCandidate = Invigilator.builder().id(4L).teacherCode("GV04").fullName("GV Báo Bận").facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator wrongDept = Invigilator.builder().id(5L).teacherCode("GV05").fullName("GV Khác BM").facultyId(1L).departmentId(20L).maxDutySlots(8).isActive(true).build();

        Subject practical = Subject.builder().id(1L).subjectCode("IT401").responsibleDepartmentId(10L).subjectName("Thực hành Java").faculty("CNTT").examFormat("PRACTICAL").isGeneral(false).build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2).subject(practical).invigilators(new ArrayList<>(List.of(orig, Invigilator.builder()
                        .id(9901L).facultyId(orig.getFacultyId()).departmentId(orig.getDepartmentId()).isActive(true).build()))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L).status("PENDING").reason("Ốm đột xuất").build();

        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(req));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        lenient().when(examSessionRepository.findAll()).thenReturn(List.of(session));
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of(
                LecturerBusyTime.builder().id(1L).teacherId(4L).busyDate(examDate).busySlot(2).build()
        ));
        when(invigilatorRepository.findAll()).thenReturn(List.of(orig, okCandidate, maxedOut, busyCandidate, wrongDept));
        when(examSessionRepository.countByInvigilatorId(2L)).thenReturn(2L);
        when(examSessionRepository.countByInvigilatorId(3L)).thenReturn(4L);
        when(examSessionRepository.countByInvigilatorId(4L)).thenReturn(8L);
        when(examSessionRepository.countByInvigilatorId(5L)).thenReturn(1L);

        List<EligibleReplacementOptionDTO> options = service.getEligibleReplacements(10L);

        assertEquals(1, options.size());
        assertEquals(2L, options.get(0).getId());
        assertEquals("GV Hợp lệ", options.get(0).getFullName());
    }

    @Test
    @DisplayName("ESS-256: Gợi ý loại GV khác Bộ môn cho môn COMPUTER_PRACTICE (HC-07)")
    void eligibleReplacementsExcludeComputerPracticalWrongDepartment() {
        Invigilator orig = Invigilator.builder().id(1L).teacherCode("GV01").fullName("GV Gốc").facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator ok = Invigilator.builder().id(2L).teacherCode("GV02").fullName("GV Hợp lệ").facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator wrongDept = Invigilator.builder().id(3L).teacherCode("GV03").fullName("GV Khác BM").facultyId(1L).departmentId(20L).maxDutySlots(8).isActive(true).build();
        Subject practical = Subject.builder().id(1L).subjectCode("IT401").responsibleDepartmentId(10L).subjectName("Hệ điều hành")
                .examFormat("COMPUTER_PRACTICE").faculty("CNTT").isGeneral(false).build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2)
                .subject(practical).invigilators(new ArrayList<>(List.of(orig, Invigilator.builder()
                        .id(9901L).facultyId(orig.getFacultyId()).departmentId(orig.getDepartmentId()).isActive(true).build()))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L).status("PENDING").reason("Ốm").build();

        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(req));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        lenient().when(examSessionRepository.findAll()).thenReturn(List.of(session));
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        when(invigilatorRepository.findAll()).thenReturn(List.of(orig, ok, wrongDept));
        when(examSessionRepository.countByInvigilatorId(2L)).thenReturn(0L);
        when(examSessionRepository.countByInvigilatorId(3L)).thenReturn(0L);

        List<EligibleReplacementOptionDTO> options = service.getEligibleReplacements(10L);

        assertEquals(1, options.size());
        assertEquals(2L, options.get(0).getId());
    }

    @Test
    @DisplayName("ESS-256: Gợi ý loại GV sai khoa cho 'Tiếng Anh 1' (HC-06)")
    void eligibleReplacementsExcludeGeneralEnglishWrongFaculty() {
        Invigilator orig = Invigilator.builder().id(1L).teacherCode("GV01").fullName("GV Gốc").facultyId(5L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator ok = Invigilator.builder().id(2L).teacherCode("GV02").fullName("GV Ngoại Ngữ").facultyId(5L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator wrongFac = Invigilator.builder().id(3L).teacherCode("GV03").fullName("GV Sai Khoa").facultyId(2L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Subject english = Subject.builder().id(2L).subjectCode("EN101").subjectName("Tiếng Anh 1").examFormat("MULTIPLE_CHOICE").isGeneral(true).build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2)
                .subject(english).invigilators(new ArrayList<>(List.of(orig))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L).status("PENDING").reason("Ốm").build();

        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(req));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        lenient().when(examSessionRepository.findAll()).thenReturn(List.of(session));
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        when(invigilatorRepository.findAll()).thenReturn(List.of(orig, ok, wrongFac));
        when(examSessionRepository.countByInvigilatorId(2L)).thenReturn(0L);
        when(examSessionRepository.countByInvigilatorId(3L)).thenReturn(0L);

        List<EligibleReplacementOptionDTO> options = service.getEligibleReplacements(10L);

        assertEquals(1, options.size());
        assertEquals(2L, options.get(0).getId());
    }

    @Test
    @DisplayName("ESS-178: Gợi ý loại GV đang coi phòng khác cùng khung giờ trên lịch PUBLISHED khác (HC-05)")
    void eligibleReplacementsExcludesCandidateInOtherPublishedScheduleSameSlot() {
        ExamSchedule schedule1 = ExamSchedule.builder().id(1L).academicTerm("HK1_2026").status("PUBLISHED").build();
        ExamSchedule schedule2 = ExamSchedule.builder().id(2L).academicTerm("HK2_2026").status("PUBLISHED").build();
        Invigilator orig = Invigilator.builder().id(1L).teacherCode("GV01").fullName("GV Gốc")
                .facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator candidate = Invigilator.builder().id(2L).teacherCode("GV02").fullName("GV Đang coi phòng khác")
                .facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Subject practical = Subject.builder().id(1L).subjectCode("IT401").responsibleDepartmentId(10L).subjectName("Hệ điều hành")
                .examFormat("COMPUTER_PRACTICE").faculty("CNTT").isGeneral(false).build();
        ExamSession current = ExamSession.builder().id(100L).examSchedule(schedule1)
                .examDate(examDate).timeSlot(2).subject(practical)
                .invigilators(new ArrayList<>(List.of(orig, Invigilator.builder()
                        .id(9901L).facultyId(orig.getFacultyId()).departmentId(orig.getDepartmentId()).isActive(true).build()))).build();
        ExamSession other = ExamSession.builder().id(200L).examSchedule(schedule2)
                .examDate(examDate).timeSlot(2).subject(practical)
                .invigilators(new ArrayList<>(List.of(candidate))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L)
                .status("PENDING").reason("Ốm").build();

        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(req));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(current));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        lenient().when(examSessionRepository.findAll()).thenReturn(List.of(current, other));
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        when(invigilatorRepository.findAll()).thenReturn(List.of(orig, candidate));
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of(current, other));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(1L, 2L)).thenReturn(0L);

        List<EligibleReplacementOptionDTO> options = service.getEligibleReplacements(10L);

        assertTrue(options.isEmpty(), "GV đang coi phòng khác cùng khung giờ không nên xuất hiện trong danh sách thay thế");
    }

    @Test
    @DisplayName("ESS-178: Chặn duyệt khi GV thay đã coi phòng khác cùng khung giờ trên lịch PUBLISHED khác (HC-05)")
    void approveBlocksCandidateInOtherPublishedScheduleSameSlot() {
        ExamSchedule schedule1 = ExamSchedule.builder().id(1L).academicTerm("HK1_2026").status("PUBLISHED").build();
        ExamSchedule schedule2 = ExamSchedule.builder().id(2L).academicTerm("HK2_2026").status("PUBLISHED").build();
        Invigilator orig = Invigilator.builder().id(1L).teacherCode("GV01").fullName("GV Gốc")
                .facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator candidate = Invigilator.builder().id(2L).teacherCode("GV02").fullName("GV Đang coi phòng khác")
                .facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Subject practical = Subject.builder().id(1L).subjectCode("IT401").responsibleDepartmentId(10L).subjectName("Hệ điều hành")
                .examFormat("COMPUTER_PRACTICE").faculty("CNTT").isGeneral(false).build();
        ExamSession current = ExamSession.builder().id(100L).examSchedule(schedule1)
                .examDate(examDate).timeSlot(2).subject(practical)
                .invigilators(new ArrayList<>(List.of(orig, Invigilator.builder()
                        .id(9901L).facultyId(orig.getFacultyId()).departmentId(orig.getDepartmentId()).isActive(true).build()))).build();
        ExamSession other = ExamSession.builder().id(200L).examSchedule(schedule2)
                .examDate(examDate).timeSlot(2).subject(practical)
                .invigilators(new ArrayList<>(List.of(candidate))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L)
                .status("PENDING").reason("Ốm").build();

        when(withdrawRequestRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(candidate));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(current));
        lenient().when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of(current, other));
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(1L, 2L)).thenReturn(0L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(10L, 2L, "khaothi"));

        assertEquals(409, ex.getCode());
        assertEquals("PENDING", req.getStatus());
        verify(withdrawRequestRepository, never()).save(any(WithdrawRequest.class));
    }

    @Test
    @DisplayName("ESS-256: Chặn phê duyệt khi GV thay thế đã đạt định mức max_duty_slots (HC-05)")
    void approveBlocksWhenReplacementReachedMaxQuota() {
        Invigilator rep = Invigilator.builder().id(3L).fullName("GV Hết Quota").maxDutySlots(4).isActive(true).build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2).subject(WithdrawalServiceTestFixture.writtenSubject("MULTIPLE_CHOICE"))
                .invigilators(new ArrayList<>(List.of(Invigilator.builder().id(1L).isActive(true).build()))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L).status("PENDING").build();

        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(3L)).thenReturn(Optional.of(rep));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.empty());
        when(examSessionRepository.countByInvigilatorId(3L)).thenReturn(4L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(10L, 3L, "khaothi"));
        assertEquals(400, ex.getCode());
    }

    @Test
    @DisplayName("ESS-256: Chặn phê duyệt khi GV thay thế trùng lịch bận (HC-05 -> HTTP 409)")
    void approveBlocksWhenReplacementHasBusyTime() {
        Invigilator rep = Invigilator.builder().id(4L).fullName("GV Bận").maxDutySlots(8).isActive(true).build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2).subject(WithdrawalServiceTestFixture.writtenSubject("MULTIPLE_CHOICE"))
                .invigilators(new ArrayList<>(List.of(Invigilator.builder().id(1L).isActive(true).build()))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L).status("PENDING").build();

        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(4L)).thenReturn(Optional.of(rep));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.empty());
        when(examSessionRepository.countByInvigilatorId(4L)).thenReturn(1L);
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of(
                LecturerBusyTime.builder().id(1L).teacherId(4L).busyDate(examDate).busySlot(2).build()
        ));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(10L, 4L, "khaothi"));
        assertEquals(409, ex.getCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ORAL", "ESSAY"})
    void oneWayApprovalUsesMandatoryRuleAgainstTheRemainingProctor(String format) {
        var policy = new Hc07DepartmentPolicy();
        boolean essay = "ESSAY".equals(format);
        var service = WithdrawalServiceTestFixture.dutyServiceWithHc07(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                lecturerBusyTimeRepository, examTimeframeConfigRepository, null, auditLogService, withdrawalEmailService,
                mock(TeacherDutyPortalService.class), mock(TeacherDutyExportPortalService.class), null, policy);
        var leaving = Invigilator.builder().id(1L).teacherCode("TEACH01").facultyId(1L).departmentId(11L).isActive(true).build();
        var stays = Invigilator.builder().id(2L).teacherCode("TEACH02").facultyId(1L).departmentId(11L).isActive(true).build();
        var denied = Invigilator.builder().id(3L).teacherCode("NOT-DESIGNATED").facultyId(1L).departmentId(essay ? 11L : 88L).isActive(true).build();
        var allowed = Invigilator.builder().id(4L).teacherCode("TEACH03").facultyId(1L)
                .departmentId(essay ? 88L : 11L).isActive(true).build();
        var oral = Subject.builder().id(1L).subjectCode("SYNTH-ORAL").examFormat(format).responsibleDepartmentId(11L).faculty("CNTT").build();
        var session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2).subject(oral)
                .room(Room.builder().id(1L).roomCode("SYN-R1").roomType(essay ? "STANDARD" : "LAB").capacity(40).build())
                .invigilators(new ArrayList<>(List.of(leaving, stays))).build();
        var request = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L).status("PENDING").build();
        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(request));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(leaving));
        when(invigilatorRepository.findById(3L)).thenReturn(Optional.of(denied));
        when(invigilatorRepository.findById(4L)).thenReturn(Optional.of(allowed));

        var rejected = assertThrows(BusinessException.class, () -> service.approveWithdrawRequest(10L, 3L, "officer"));
        assertEquals(400, rejected.getCode());
        assertTrue(rejected.getMessage().contains("HC-07"));
        assertEquals(List.of(leaving, stays), session.getInvigilators());
        assertEquals("PENDING", request.getStatus());
        verify(examSessionRepository, never()).save(any());
        verify(withdrawRequestRepository, never()).save(any());

        service.approveWithdrawRequest(10L, 4L, "officer");
        assertEquals(List.of(stays, allowed), session.getInvigilators());
        assertEquals("APPROVED", request.getStatus());
        verify(examSessionRepository).save(session);
        verify(withdrawRequestRepository).save(request);
    }

    @Test
    void approvesOnlyAnAuthorizedCompleteDemoPairAndDoesNotWriteOnMissingOrWrongDepartment() {
        Invigilator leaving = Invigilator.builder().id(1L).facultyId(1L).departmentId(10L).isActive(true).build();
        Invigilator stays = Invigilator.builder().id(3L).facultyId(1L).departmentId(20L).isActive(true).build();
        Invigilator candidate = Invigilator.builder().id(5L).facultyId(1L).departmentId(20L).isActive(true).build();
        Subject oral = Subject.builder().id(1L).subjectCode("DEMO-UNMAPPED").subjectName("Synthetic oral")
                .faculty("CNTT").examFormat("ORAL").build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2)
                .room(Room.builder().id(1L).roomCode("SYN-LAB1").roomType("LAB").capacity(40).build())
                .subject(oral).invigilators(new ArrayList<>(List.of(leaving, stays))).build();
        WithdrawRequest request = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L)
                .status("PENDING").build();
        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(request));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(leaving));
        when(invigilatorRepository.findById(5L)).thenReturn(Optional.of(candidate));

        var missing = assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(10L, 5L, "officer"));
        assertEquals(409, missing.getCode());
        assertTrue(missing.getMessage().contains("V32"));
        oral.setResponsibleDepartmentId(10L); // V32 explicitly requires 10; pair 20/20 remains wrong.
        var wrong = assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(10L, 5L, "officer"));
        assertEquals(400, wrong.getCode());
        assertTrue(wrong.getMessage().contains("HC-07"));
        assertEquals(List.of(leaving, stays), session.getInvigilators());
        assertEquals("PENDING", request.getStatus());
        verify(examSessionRepository, never()).save(any());
        verify(withdrawRequestRepository, never()).save(any());

        stays.setDepartmentId(10L);
        candidate.setDepartmentId(10L);
        service.approveWithdrawRequest(10L, 5L, "officer");
        assertEquals(List.of(stays, candidate), session.getInvigilators());
        assertEquals("APPROVED", request.getStatus());
        verify(examSessionRepository).save(session);
        verify(withdrawRequestRepository).save(request);
    }

    @Test
    @DisplayName("ESS-256: Chặn phê duyệt khi GV thay thế khác Bộ môn cho môn Thực hành (HC-07)")
    void approveBlocksWhenDifferentDepartmentForPractical() {
        Invigilator orig = Invigilator.builder().id(1L).fullName("GV Gốc").departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator rep = Invigilator.builder().id(5L).fullName("GV Khác BM").departmentId(20L).maxDutySlots(8).isActive(true).build();
        Subject practical = Subject.builder().id(1L).subjectCode("IT402").responsibleDepartmentId(10L).subjectName("Thực hành CSDL").examFormat("PRACTICAL").build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2).subject(practical).invigilators(new ArrayList<>(List.of(orig, Invigilator.builder()
                        .id(9901L).facultyId(orig.getFacultyId()).departmentId(orig.getDepartmentId()).isActive(true).build()))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L).status("PENDING").build();

        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(5L)).thenReturn(Optional.of(rep));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        when(examSessionRepository.countByInvigilatorId(5L)).thenReturn(1L);
        lenient().when(examSessionRepository.findAll()).thenReturn(List.of(session));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(10L, 5L, "khaothi"));
        assertEquals(400, ex.getCode());
    }

    @Test
    @DisplayName("ESS-256: Chặn phê duyệt khi môn COMPUTER_PRACTICE khác Bộ môn (HC-07)")
    void approveBlocksComputerPracticalDifferentDepartment() {
        Invigilator orig = Invigilator.builder().id(1L).fullName("GV Gốc").facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator rep = Invigilator.builder().id(5L).fullName("GV Khác BM").facultyId(1L).departmentId(20L).maxDutySlots(8).isActive(true).build();
        Subject practical = Subject.builder().id(1L).subjectCode("IT402").responsibleDepartmentId(10L).subjectName("Hệ điều hành").examFormat("COMPUTER_PRACTICE")
                .faculty("CNTT").isGeneral(false).build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2)
                .subject(practical).invigilators(new ArrayList<>(List.of(orig, Invigilator.builder()
                        .id(9901L).facultyId(orig.getFacultyId()).departmentId(orig.getDepartmentId()).isActive(true).build()))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L).status("PENDING").build();

        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(5L)).thenReturn(Optional.of(rep));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        when(examSessionRepository.countByInvigilatorId(5L)).thenReturn(1L);
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
                lenient().when(examSessionRepository.findAll()).thenReturn(List.of(session));

                BusinessException ex = assertThrows(BusinessException.class,
                        () -> service.approveWithdrawRequest(10L, 5L, "khaothi"));
                assertEquals(400, ex.getCode());
            }

            @Test
            @DisplayName("ESS-256: Chặn phê duyệt 'Tiếng Anh 1' khi GV thay thế sai khoa (HC-06)")
    void approveBlocksGeneralEnglishWrongFaculty() {
        Invigilator orig = Invigilator.builder().id(1L).fullName("GV Gốc").facultyId(5L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator rep = Invigilator.builder().id(5L).fullName("GV Sai Khoa").facultyId(2L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Subject english = Subject.builder().id(2L).subjectName("Tiếng Anh 1").examFormat("MULTIPLE_CHOICE").isGeneral(true).build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2)
                .subject(english).invigilators(new ArrayList<>(List.of(orig))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L).status("PENDING").build();

        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(5L)).thenReturn(Optional.of(rep));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        when(examSessionRepository.countByInvigilatorId(5L)).thenReturn(1L);
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        lenient().when(examSessionRepository.findAll()).thenReturn(List.of(session));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(10L, 5L, "khaothi"));
        assertEquals(400, ex.getCode());
        rep.setFacultyId(null);
        var unknown = assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(10L, 5L, "khaothi"));
        assertEquals(400, unknown.getCode());
        assertTrue(unknown.getMessage().contains("Chưa xác minh được Khoa"));
        assertEquals("PENDING", req.getStatus());
        assertEquals(List.of(orig), session.getInvigilators());
        verify(examSessionRepository, never()).save(any());
        verify(withdrawRequestRepository, never()).save(any());
    }

    @Test
    @DisplayName("ESS-256: Phê duyệt 'Tiếng Anh 1' hợp lệ khi GV thay thế cùng khoa Ngoại ngữ")
    void approveAllowsGeneralEnglishCorrectFaculty() {
        Invigilator orig = Invigilator.builder().id(1L).fullName("GV Gốc").facultyId(5L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator rep = Invigilator.builder().id(2L).fullName("GV Ngoại Ngữ").facultyId(5L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Subject english = Subject.builder().id(2L).subjectName("Tiếng Anh 1").examFormat("MULTIPLE_CHOICE").isGeneral(true).build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2)
                .room(Room.builder().id(1L).roomCode("SYN-COMPUTER1").roomType("COMPUTER_ROOM").capacity(40).build())
                .subject(english).invigilators(new ArrayList<>(List.of(orig))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L).status("PENDING").build();

        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(rep));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        when(examSessionRepository.countByInvigilatorId(2L)).thenReturn(1L);
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        lenient().when(examSessionRepository.findAll()).thenReturn(List.of(session));

        service.approveWithdrawRequest(10L, 2L, "khaothi");

        assertEquals(List.of(2L), session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("ADJUSTED", session.getStatus());
        assertEquals(2L, req.getAssignedInvigilatorId());
    }

    @Test
    @DisplayName("ESS-256: Phê duyệt nominee đã xác nhận, thay thế một chiều ACID và ghi Audit Log")
    void approvePerformsAcidSwapAndLogsAudit() {
        Invigilator orig = Invigilator.builder().id(1L).fullName("GV Gốc").facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator rep = Invigilator.builder().id(2L).fullName("GV Thay Thế").facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator stays = Invigilator.builder().id(3L).facultyId(1L).departmentId(30L).isActive(true).build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2)
                .room(Room.builder().id(1L).roomCode("SYN-R1").roomType("STANDARD").capacity(40).build())
                .subject(Subject.builder().id(9900L).subjectCode("SYN-WITHDRAW").subjectName("Synthetic written exam").isGeneral(true).examFormat("ESSAY").faculty("CNTT").build()).invigilators(new ArrayList<>(List.of(orig, stays))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L)
                .status("PENDING").proposedSubstituteId(2L)
                .peerConfirmedAt(LocalDateTime.of(2026, 12, 21, 12, 0)).build();

        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(rep));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        when(examSessionRepository.countByInvigilatorId(2L)).thenReturn(2L);
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        lenient().when(examSessionRepository.findAll()).thenReturn(List.of(session));

        service.approveWithdrawRequest(10L, 2L, "khaothi");

        assertEquals(2, session.getInvigilators().size());
        assertEquals(List.of(3L, 2L), session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("ADJUSTED", session.getStatus());
        assertEquals("APPROVED", req.getStatus());
        assertEquals(2L, req.getProposedSubstituteId());
        assertEquals(LocalDateTime.of(2026, 12, 21, 12, 0), req.getPeerConfirmedAt());
        assertEquals(2L, req.getAssignedInvigilatorId());
        verify(auditLogService).recordDiff(eq("APPROVE_WITHDRAW"), eq("WithdrawRequest#10"), any(), any());
    }

    @Test
    void approveChecksExistingRoomTypeAndOwnDateRangeBeforeOneWayReplacement() {
        var leaving = Invigilator.builder().id(1L).facultyId(1L).departmentId(1L).isActive(true).build();
        var incoming = Invigilator.builder().id(2L).facultyId(1L).departmentId(2L).maxDutySlots(8).isActive(true).build();
        var staying = Invigilator.builder().id(3L).facultyId(1L).departmentId(3L).isActive(true).build();
        var schedule = ExamSchedule.builder().id(88L).status("DRAFT")
                .startDate(examDate.minusDays(3)).endDate(examDate).build();
        var subject = Subject.builder().id(1L).subjectCode("SYNTH-ROOM-REQ").subjectName("Bài thi tự luận có yêu cầu phòng máy")
                .faculty("CNTT").examFormat("ESSAY").specialRoomRequirement("COMPUTER_ROOM").build();
        var room = Room.builder().id(5L).roomCode("SYNTH-R5").roomType("STANDARD").capacity(30).build();
        var session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2).examSchedule(schedule)
                .room(room).subject(subject).invigilators(new ArrayList<>(List.of(leaving, staying))).build();
        var req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L).status("PENDING").build();
        when(withdrawRequestRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(req));
        when(examSessionRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(incoming));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(leaving));

        var wrongRoom = assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(10L, 2L, "officer"));
        assertEquals(409, wrongRoom.getCode());
        assertTrue(wrongRoom.getMessage().contains("HC-08"));
        room.setRoomType("COMPUTER_ROOM");
        session.setExamDate(examDate.plusDays(1));
        var outside = assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(10L, 2L, "officer"));
        assertEquals(409, outside.getCode());
        assertTrue(outside.getMessage().contains("HC-09"));
        assertEquals("PENDING", req.getStatus());
        assertEquals("SCHEDULED", session.getStatus());
        assertNull(req.getAssignedInvigilatorId());
        assertEquals(List.of(leaving, staying), session.getInvigilators());
        verify(examSessionRepository, never()).save(any());
        verify(withdrawRequestRepository, never()).save(any());
        verifyNoInteractions(auditLogService, withdrawalEmailService);

        session.setExamDate(examDate); // End boundary is inclusive, as for drag and publication.
        service.approveWithdrawRequest(10L, 2L, "officer");
        assertSame(room, session.getRoom());
        assertEquals(examDate, session.getExamDate());
        assertEquals(List.of(staying, incoming), session.getInvigilators());
        assertEquals("APPROVED", req.getStatus());
        assertEquals("ADJUSTED", session.getStatus());
        verify(examSessionRepository).save(session);
        verify(withdrawRequestRepository).save(req);
    }

    @Test
    void onlyConfirmedNomineeIsSuggestedAndLegacyNomineeHasNoSuggestions() {
        var original = Invigilator.builder().id(1L).facultyId(1L).departmentId(10L).isActive(true).build();
        var nominee = Invigilator.builder().id(2L).facultyId(1L).departmentId(20L).isActive(true).build();
        var other = Invigilator.builder().id(3L).facultyId(1L).departmentId(30L).isActive(true).build();
        var session = ExamSession.builder().id(100L)
                .subject(Subject.builder().id(9900L).subjectCode("SYN-WITHDRAW").subjectName("Synthetic written exam").isGeneral(true).examFormat("MULTIPLE_CHOICE").faculty("CNTT").build())
                .invigilators(List.of(original)).build();
        var request = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L)
                .status("PENDING").proposedSubstituteId(2L).build();
        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(request));

        assertTrue(service.getEligibleReplacements(10L).isEmpty());
        verifyNoInteractions(examSessionRepository, invigilatorRepository);

        request.setPeerConfirmedAt(LocalDateTime.of(2026, 12, 21, 12, 0));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(original));
        when(invigilatorRepository.findAll()).thenReturn(List.of(original, nominee, other));
        assertEquals(List.of(2L), service.getEligibleReplacements(10L).stream()
                .map(EligibleReplacementOptionDTO::getId).toList());
    }

    @Test
    void confirmedNomineeCannotBeSilentlyReplacedByTheOfficer() {
        WithdrawRequest req = WithdrawRequest.builder().id(20L).teacherId(1L).sessionId(100L)
                .status("PENDING").proposedSubstituteId(2L)
                .peerConfirmedAt(LocalDateTime.of(2026, 12, 21, 12, 0)).build();
        when(withdrawRequestRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(req));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(20L, 3L, "officer"));

        assertEquals(409, error.getCode());
        assertEquals("PENDING", req.getStatus());
        assertEquals(2L, req.getProposedSubstituteId());
        assertNull(req.getAssignedInvigilatorId());
        verify(withdrawRequestRepository, never()).save(any());
        verifyNoInteractions(examSessionRepository, invigilatorRepository, auditLogService, withdrawalEmailService);
    }

    @Test
    void confirmedNomineeWhoBecameBusyCannotMutateRequestOrAssignments() {
        Invigilator leaves = Invigilator.builder().id(1L).departmentId(10L).build();
        Invigilator stays = Invigilator.builder().id(3L).departmentId(30L).build();
        Invigilator nominee = Invigilator.builder().id(2L).departmentId(20L).maxDutySlots(8).isActive(true).build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2)
                .subject(WithdrawalServiceTestFixture.writtenSubject("ESSAY"))
                .invigilators(new ArrayList<>(List.of(leaves, stays))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(20L).teacherId(1L).sessionId(100L)
                .status("PENDING").proposedSubstituteId(2L)
                .peerConfirmedAt(LocalDateTime.of(2026, 12, 21, 12, 0)).build();
        when(withdrawRequestRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(nominee));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(leaves));
        when(examSessionRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(session));
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of(
                LecturerBusyTime.builder().teacherId(2L).busyDate(examDate).busySlot(2).build()));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(20L, 2L, "officer"));

        assertEquals(409, error.getCode());
        assertEquals(List.of(leaves, stays), session.getInvigilators());
        assertEquals("PENDING", req.getStatus());
        assertNull(req.getAssignedInvigilatorId());
        verify(examSessionRepository, never()).save(any());
        verify(withdrawRequestRepository, never()).save(any());
        verifyNoInteractions(auditLogService, withdrawalEmailService);
    }

    @Test
    void confirmedEligibleNomineeReplacesOnlyTheRequestingInvigilator() {
        Invigilator leaves = Invigilator.builder().id(1L).facultyId(1L).departmentId(10L).build();
        Invigilator stays = Invigilator.builder().id(3L).facultyId(1L).departmentId(30L).build();
        Invigilator nominee = Invigilator.builder().id(2L).facultyId(1L).departmentId(20L).maxDutySlots(8).isActive(true).build();
        ExamSession session = ExamSession.builder().id(100L).examDate(examDate).timeSlot(2)
                .room(Room.builder().id(1L).roomCode("SYN-R1").roomType("STANDARD").capacity(40).build())
                .subject(Subject.builder().id(9900L).subjectCode("SYN-WITHDRAW").subjectName("Synthetic written exam").isGeneral(true).examFormat("ESSAY").faculty("CNTT").build())
                .invigilators(new ArrayList<>(List.of(leaves, stays))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(20L).teacherId(1L).sessionId(100L)
                .status("PENDING").proposedSubstituteId(2L)
                .peerConfirmedAt(LocalDateTime.of(2026, 12, 21, 12, 0)).build();
        when(withdrawRequestRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(nominee));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(leaves));
        when(examSessionRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(session));

        service.approveWithdrawRequest(20L, 2L, "officer");

        assertEquals(List.of(stays, nominee), session.getInvigilators());
        assertEquals("APPROVED", req.getStatus());
        assertEquals(2L, req.getAssignedInvigilatorId());
        verify(examSessionRepository).save(session);
        verify(withdrawRequestRepository).save(req);
    }

    @Test
    @DisplayName("ESS-256: Từ chối đơn thiếu lý do bị chặn với HTTP 400")
    void rejectWithoutReasonThrows400() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.rejectWithdrawRequest(10L, "  ", "khaothi"));
        assertEquals(400, ex.getCode());
        verifyNoInteractions(auditLogService);
        verify(withdrawRequestRepository, never()).save(any(WithdrawRequest.class));
    }

    @Test
    @DisplayName("ESS-256: Từ chối đơn hợp lệ lưu lý do và đổi trạng thái sang REJECTED")
    void rejectWithReasonUpdatesStatus() {
        WithdrawRequest req = WithdrawRequest.builder().id(10L).teacherId(1L).sessionId(100L).status("PENDING")
                .reviewNote("previous synthetic note").build();
        when(withdrawRequestRepository.findById(10L)).thenReturn(Optional.of(req));

        service.rejectWithdrawRequest(10L, "Thiếu giấy xác nhận minh chứng", "khaothi");

        assertEquals("REJECTED", req.getStatus());
        assertEquals("Thiếu giấy xác nhận minh chứng", req.getReviewNote());
        verify(withdrawRequestRepository).save(req);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> beforeCaptor = ArgumentCaptor.forClass(Map.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> afterCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditLogService).recordDiff(
                eq("REJECT_WITHDRAW"), eq("WithdrawRequest#10"),
                beforeCaptor.capture(), afterCaptor.capture());
        assertEquals("previous synthetic note", beforeCaptor.getValue().get("reviewNote"));
        assertEquals("Thiếu giấy xác nhận minh chứng", afterCaptor.getValue().get("reviewNote"));
        assertEquals("Thiếu giấy xác nhận minh chứng", afterCaptor.getValue().get("reason"));
    }

    @Test
    @DisplayName("ESS-58: approve chặn ca thi đã diễn ra thay vì duyệt đơn")
    void approve_BlocksPastExam() {
        Invigilator requester = Invigilator.builder().id(1L).teacherCode("GV001").fullName("GV Gốc")
                .facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        ExamSession pastSession = ExamSession.builder().id(300L).examDate(LocalDate.now().minusDays(1))
                .examSchedule(ExamSchedule.builder().id(1L).build()).timeSlot(1)
                .invigilators(new ArrayList<>(List.of(requester)))
                .build();
        WithdrawRequest req = WithdrawRequest.builder().id(20L).teacherId(1L).sessionId(300L).status("PENDING").build();
        when(withdrawRequestRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(req));
        lenient().when(withdrawRequestRepository.findById(20L)).thenReturn(Optional.of(req));
        when(examSessionRepository.findByIdForUpdate(300L)).thenReturn(Optional.of(pastSession));
        lenient().when(examSessionRepository.findById(300L)).thenReturn(Optional.of(pastSession));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(requester));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.approveWithdrawRequest(20L, 1L, "Duyệt"));
        assertTrue(ex.getMessage().contains("đã diễn ra"));
        verify(withdrawRequestRepository, never()).save(any());
    }

    @Test
    @DisplayName("QA BUG-01: Gợi ý & duyệt GV thay thế chỉ đếm định mức ca trong phạm vi lịch thi hiện tại (không cộng dồn kỳ cũ)")
    void eligibleReplacementsScopesQuotaToCurrentSchedule() {
        ExamSchedule currentSchedule = ExamSchedule.builder().id(88L).academicTerm("2026.2").status("DRAFT").build();
        Invigilator orig = Invigilator.builder().id(1L).teacherCode("GV01").fullName("GV Gốc").facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        Invigilator candidate = Invigilator.builder().id(2L).teacherCode("GV02").fullName("GV Hợp lệ").facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build();
        ExamSession session = ExamSession.builder().id(200L).examSchedule(currentSchedule).examDate(examDate).timeSlot(2).subject(Subject.builder().id(9900L).subjectCode("SYN-WITHDRAW").subjectName("Synthetic written exam").isGeneral(true).examFormat("MULTIPLE_CHOICE").faculty("CNTT").build()).invigilators(new ArrayList<>(List.of(orig))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(20L).teacherId(1L).sessionId(200L).status("PENDING").build();

        when(withdrawRequestRepository.findById(20L)).thenReturn(Optional.of(req));
        when(examSessionRepository.findById(200L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        lenient().when(examSessionRepository.findByExamScheduleId(88L)).thenReturn(List.of(session));
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        when(invigilatorRepository.findAll()).thenReturn(List.of(orig, candidate));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(88L, 2L)).thenReturn(3L);

        List<EligibleReplacementOptionDTO> options = service.getEligibleReplacements(20L);

        assertEquals(1, options.size());
        assertEquals(2L, options.get(0).getId());
        assertEquals(3, options.get(0).getCurrentDutyCount());
        verify(examSessionRepository).countByExamScheduleIdAndInvigilatorId(88L, 2L);
        verify(examSessionRepository, never()).countByInvigilatorId(2L);
    }
}
