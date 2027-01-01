package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit Tests cho InvigilatorDutyService (Kiểm soát hạn mức ca thi - BUG-INT-15 / HC-05)")
class InvigilatorDutyServiceTest {

    @Mock
    private InvigilatorRepository invigilatorRepository;

    @Mock
    private ExamSessionRepository examSessionRepository;

    @Mock
    private WithdrawRequestRepository withdrawRequestRepository;

    @Mock
    private LecturerBusyTimeRepository lecturerBusyTimeRepository;

    @Mock
    private LifecycleSuccessAuditWriter auditLogService;

    @Mock
    private ExamTimeframeConfigRepository examTimeframeConfigRepository;

    @Mock
    private WithdrawalEmailService withdrawalEmailService;

    @Mock
    private TeacherDutyPortalService teacherDutyPortalService;

    @Mock
    private TeacherDutyExportPortalService teacherDutyExportPortalService;

    private InvigilatorDutyService invigilatorDutyService;

    private Invigilator activeTeacher;

    @BeforeEach
    void setUp() {
        invigilatorDutyService = WithdrawalServiceTestFixture.dutyService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                lecturerBusyTimeRepository, examTimeframeConfigRepository, null,
                auditLogService, withdrawalEmailService,
                teacherDutyPortalService, teacherDutyExportPortalService,
                System.getProperty("java.io.tmpdir"));
        java.time.Clock fixtureClock = java.time.Clock.fixed(java.time.LocalDateTime.of(2026, 12, 20, 7, 0)
                .atZone(java.time.ZoneId.systemDefault()).toInstant(), java.time.ZoneId.systemDefault());
        invigilatorDutyService.setClock(fixtureClock);
        // Approval has its own clock; freeze it so the quota tests reach the quota checks.
        ((WithdrawalApprovalService) org.springframework.test.util.ReflectionTestUtils.getField(
                invigilatorDutyService, "withdrawalApprovalService")).setClock(fixtureClock);

        activeTeacher = Invigilator.builder()
                .id(100L)
                .teacherCode("GV100")
                .fullName("ThS. Nguyễn Văn Thử")
                .email("gv100@qnu.edu.vn")
                .facultyId(1L)
                .departmentId(10L)
                .maxDutySlots(1)
                .isActive(true)
                .build();
    }

    private Invigilator teacher(Long id, String code, String name, Long facultyId, Long deptId, int max, boolean active) {
        return Invigilator.builder().id(id).teacherCode(code).fullName(name)
                .email(code != null ? code.toLowerCase() + "@qnu.edu.vn" : null)
                .facultyId(facultyId).departmentId(deptId)
                .maxDutySlots(max).isActive(active).build();
    }

    private ExamSession sessionWith(Invigilator... invigilators) {
        return ExamSession.builder()
                .id(100L).examDate(LocalDate.of(2026, 12, 31)).timeSlot(2).durationMinutes(90)
                .examSchedule(ExamSchedule.builder().id(7L).academicTerm("HK1").status("PUBLISHED").build())
                .room(Room.builder().id(1L).roomCode("B101").roomType("STANDARD").capacity(40).build())
                .subject(Subject.builder().id(1L).subjectCode("IT202").subjectName("Hệ điều hành")
                        .faculty("CNTT").examFormat("ESSAY").isGeneral(false).build())
                .invigilators(new ArrayList<>(List.of(invigilators)))
                .build();
    }

    private WithdrawRequest pendingRequest(long reqId, long teacherId, long sessionId) {
        return WithdrawRequest.builder().id(reqId).teacherId(teacherId).sessionId(sessionId)
                .status("PENDING").reason("Đổi ca").build();
    }

    private void stubApproval(Invigilator original, Invigilator replacement, ExamSession session) {
        when(withdrawRequestRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(pendingRequest(1L, original.getId(), session.getId())));
        when(invigilatorRepository.findByIdForUpdate(replacement.getId()))
                .thenReturn(Optional.of(replacement));
        when(invigilatorRepository.findById(original.getId())).thenReturn(Optional.of(original));
        when(examSessionRepository.findById(session.getId())).thenReturn(Optional.of(session));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, replacement.getId()))
                .thenReturn(0L);
    }

    private void stubApprovalSideEffects() {
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        when(withdrawRequestRepository.save(any(WithdrawRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(examSessionRepository.save(any(ExamSession.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("BUG-INT-15: Chặn điều động khi giảng viên thay thế đã đạt định mức tối đa maxDutySlots")
    void reviewWithdrawAndReassign_WhenSubstituteReachesMaxDutySlots_ThrowsBusinessException() {
        Invigilator original = teacher(1L, "GV001", "TS. A", 1L, 10L, 8, true);
        Invigilator other = teacher(2L, "GV002", "B", 1L, 20L, 8, true);
        ExamSession session = sessionWith(original, other);

        stubApproval(original, activeTeacher, session);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 100L)).thenReturn(1L);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                invigilatorDutyService.reviewWithdrawAndReassign(1L, 100L));

        assertTrue(ex.getMessage().contains("đã đạt định mức tối đa 1 ca coi thi (HC-05)"));
        assertEquals(400, ex.getCode());
        verify(examSessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("Điều động thành công khi giảng viên thay thế còn hạn mức ca coi thi (slots < maxDutySlots)")
    void reviewWithdrawAndReassign_WhenSubstituteHasRemainingQuota_Succeeds() {
        Invigilator original = teacher(1L, "GV001", "TS. A", 1L, 10L, 8, true);
        Invigilator other = teacher(2L, "GV002", "B", 1L, 20L, 8, true);
        ExamSession session = sessionWith(original, other);
        activeTeacher.setMaxDutySlots(5);

        stubApproval(original, activeTeacher, session);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 100L)).thenReturn(2L);
        stubApprovalSideEffects();

        assertDoesNotThrow(() -> invigilatorDutyService.reviewWithdrawAndReassign(1L, 100L));

        verify(examSessionRepository, times(1)).save(session);
        assertEquals(2, session.getInvigilators().size());
        assertFalse(session.getInvigilators().stream().anyMatch(i -> i.getId().equals(original.getId())));
        assertTrue(session.getInvigilators().stream().anyMatch(i -> i.getId().equals(activeTeacher.getId())));
    }

    @Test
    @DisplayName("[ESS-54] getTeachingDutySchedule trả về danh sách ca thi theo logic TeacherPortal, không lộ entity")
    void getTeachingDutySchedule_ReturnsSessionListFromTeacherPortal() {
        when(invigilatorRepository.findById(100L)).thenReturn(Optional.of(activeTeacher));
        com.ess.modules.lecturer.dto.TeacherDutyDTO duty = com.ess.modules.lecturer.dto.TeacherDutyDTO.builder()
                .sessionId(88L)
                .subjectCode("IT202")
                .coProctorName("ThS. Lê Thị Hoa")
                .studentCount(42)
                .timeRange("07:00 – 09:00")
                .build();
        TeacherDutyFilter filter = TeacherDutyFilter.of(
                "WEEK", "2026-12-20", "HK1-2026-2027", 7L, 1, "IT202", "B103", "Công nghệ Thông tin");
        when(teacherDutyPortalService.getMyDuties("GV100", filter)).thenReturn(List.of(duty));

        List<com.ess.modules.lecturer.dto.TeacherDutyDTO> result =
                invigilatorDutyService.getTeachingDutySchedule(100L, filter);

        assertEquals(1, result.size());
        assertEquals("IT202", result.get(0).getSubjectCode());
        assertEquals("ThS. Lê Thị Hoa", result.get(0).getCoProctorName());
        assertEquals(42, result.get(0).getStudentCount());
        verify(teacherDutyPortalService).getMyDuties("GV100", filter);
    }

    @Test
    @DisplayName("ESS-54: generateICSFile dùng lại service mới thay vì trả mảng rỗng")
    void generateICSFile_ShouldDelegateToTeacherPortalService() {
        when(invigilatorRepository.findById(100L)).thenReturn(Optional.of(activeTeacher));
        byte[] expected = "BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(teacherDutyExportPortalService.exportMyDutiesIcs("GV100", null)).thenReturn(expected);

        byte[] actual = invigilatorDutyService.generateICSFile(100L);

        assertArrayEquals(expected, actual);
        verify(teacherDutyExportPortalService).exportMyDutiesIcs("GV100", null);
    }

    @Test
    @DisplayName("Phase 5: verifyTeacherOwnership chặn IDOR khi TEACHER truy cập ID của giảng viên khác")
    void verifyTeacherOwnership_BlocksOtherTeacherWith403() {
        when(invigilatorRepository.findById(100L)).thenReturn(Optional.of(activeTeacher));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> invigilatorDutyService.verifyTeacherOwnership("GV999", 100L));
        assertEquals(403, ex.getCode());

        assertDoesNotThrow(() -> invigilatorDutyService.verifyTeacherOwnership("GV100", 100L));
    }

    @Test
    @DisplayName("Ném ResourceNotFoundException khi giảng viên thay thế không tồn tại trong hệ thống")
    void reviewWithdrawAndReassign_WhenSubstituteNotFound_ThrowsNotFound() {
        when(withdrawRequestRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(pendingRequest(1L, 1L, 100L)));
        when(invigilatorRepository.findByIdForUpdate(999L)).thenReturn(Optional.empty());
        when(invigilatorRepository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () ->
                invigilatorDutyService.reviewWithdrawAndReassign(1L, 999L));
    }

    @Test
    @DisplayName("Ném BusinessException khi giảng viên thay thế đang ở trạng thái không hoạt động (isActive = false)")
    void reviewWithdrawAndReassign_WhenSubstituteInactive_ThrowsException() {
        when(withdrawRequestRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(pendingRequest(1L, 1L, 100L)));
        when(invigilatorRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(activeTeacher));

        activeTeacher.setActive(false);
        BusinessException ex = assertThrows(BusinessException.class, () ->
                invigilatorDutyService.reviewWithdrawAndReassign(1L, 100L));

        assertTrue(ex.getMessage().contains("hiện đang không hoạt động"));
    }
}