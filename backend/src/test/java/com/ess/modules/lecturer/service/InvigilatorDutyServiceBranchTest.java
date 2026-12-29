package com.ess.modules.lecturer.service;

import com.ess.common.enums.RoomType;
import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.EligibleReplacementOptionDTO;
import com.ess.modules.lecturer.dto.WithdrawDTO;
import com.ess.modules.lecturer.dto.WithdrawalApprovalItemDTO;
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
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** ESS-56: Bổ sung nhánh biên cho InvigilatorDutyService để đạt độ phủ dòng + nhánh >= 80%. */
@ExtendWith(MockitoExtension.class)
class InvigilatorDutyServiceBranchTest {

    @Mock private InvigilatorRepository invigilatorRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private WithdrawRequestRepository withdrawRequestRepository;
    @Mock private LecturerBusyTimeRepository lecturerBusyTimeRepository;
    @Mock private LifecycleSuccessAuditWriter auditLogService;
    @Mock private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    @Mock private WithdrawalEmailService withdrawalEmailService;
    @Mock private TeacherDutyPortalService teacherDutyPortalService;
    @Mock private TeacherDutyExportPortalService teacherDutyExportPortalService;

    @TempDir Path tempDir;

    private InvigilatorDutyService service;

    @BeforeEach
    void setUp() {
        service = WithdrawalServiceTestFixture.dutyService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                lecturerBusyTimeRepository, examTimeframeConfigRepository, null,
                auditLogService, withdrawalEmailService,
                teacherDutyPortalService, teacherDutyExportPortalService,
                tempDir.toString());
        // Keep synthetic exam dates deterministic; boundary-specific tests may override this clock.
        service.setClock(java.time.Clock.fixed(LocalDateTime.of(2026, 12, 20, 7, 0)
                .atZone(java.time.ZoneId.systemDefault()).toInstant(), java.time.ZoneId.systemDefault()));
        ((WithdrawalApprovalService) org.springframework.test.util.ReflectionTestUtils.getField(
                service, "withdrawalApprovalService")).setClock(java.time.Clock.fixed(
                        LocalDateTime.of(2026, 12, 20, 7, 0).atZone(java.time.ZoneId.systemDefault()).toInstant(),
                        java.time.ZoneId.systemDefault()));
    }

    private Invigilator teacher(Long id, String code, String name, Long facultyId, Long deptId, int max, boolean active) {
        return Invigilator.builder().id(id).teacherCode(code).fullName(name)
                .email(code != null ? code.toLowerCase() + "@qnu.edu.vn" : null).facultyId(facultyId).departmentId(deptId)
                .maxDutySlots(max).isActive(active).build();
    }

    private ExamSession session(Long id, LocalDate date, int slot, Invigilator... invs) {
        return ExamSession.builder()
                .id(id).examDate(date).timeSlot(slot).durationMinutes(90)
                .examSchedule(ExamSchedule.builder().id(7L).academicTerm("HK1").status("PUBLISHED").build())
                .room(Room.builder().id(1L).roomCode("B101").roomType("STANDARD").capacity(40).build())
                .subject(Subject.builder().id(1L).subjectCode("IT202").responsibleDepartmentId(10L).subjectName("Hệ điều hành")
                        .faculty("CNTT").examFormat("ESSAY").isGeneral(false).build())
                .invigilators(new ArrayList<>(List.of(invs)))
                .build();
    }

    @Test
    @DisplayName("ESS-56 guard: setClock null, getTeachingDutySchedule thiếu GV/portal, generateICS thiếu dữ liệu")
    void guardsAndPortalDelegation_HandleNulls() {
        service.setClock(null);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.getTeachingDutySchedule(1L));

        Invigilator gv = teacher(2L, "GV002", "TS. B", 1L, 10L, 8, true);
        when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(gv));
        when(teacherDutyPortalService.getMyDuties("GV002", null)).thenReturn(List.of());
        assertTrue(service.getTeachingDutySchedule(2L).isEmpty());

        assertArrayEquals(new byte[0], service.generateICSFile(null));
        when(invigilatorRepository.findById(3L)).thenReturn(Optional.empty());
        assertArrayEquals(new byte[0], service.generateICSFile(3L));
        byte[] ics = "BEGIN:VCALENDAR".getBytes();
        when(teacherDutyExportPortalService.exportMyDutiesIcs("GV002", null)).thenReturn(ics);
        assertArrayEquals(ics, service.generateICSFile(2L));
    }

    @Test
    @DisplayName("ESS-56 guard: verifyTeacherOwnership null args, thiếu giảng viên và khớp email")
    void verifyTeacherOwnership_BranchVariants() {
        assertThrows(BusinessException.class, () -> service.verifyTeacherOwnership(null, 1L));
        assertThrows(BusinessException.class, () -> service.verifyTeacherOwnership("GV001", null));
        when(invigilatorRepository.findById(9L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.verifyTeacherOwnership("GV001", 9L));

        Invigilator gv = teacher(1L, null, "TS. A", 1L, 10L, 8, true);
        gv.setEmail("a@qnu.edu.vn");
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(gv));
        assertDoesNotThrow(() -> service.verifyTeacherOwnership(" A@QNU.EDU.VN ", 1L));
        assertThrows(BusinessException.class, () -> service.verifyTeacherOwnership("other@qnu.edu.vn", 1L));

        gv.setTeacherCode("GV001");
        gv.setEmail(null);
        assertDoesNotThrow(() -> service.verifyTeacherOwnership("gv001", 1L));
        assertThrows(BusinessException.class, () -> service.verifyTeacherOwnership("GV999", 1L));
    }

    @Test
    @DisplayName("ESS-56 guard: legacy submit null fields, ca thi thiếu, không phân công, trùng đơn, thay thế lỗi")
    void legacySubmit_AllValidationBranches() {
        assertThrows(BusinessException.class, () -> service.submitWithdrawRequest(null));
        assertThrows(BusinessException.class, () -> service.submitWithdrawRequest(WithdrawDTO.builder().build()));

        Invigilator gv = teacher(1L, "GV001", "TS. A", 1L, 10L, 8, true);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.submitWithdrawRequest(
                WithdrawDTO.builder().teacherId(1L).sessionId(88L).reason("Bận").build()));

        service.setClock(java.time.Clock.fixed(
                LocalDateTime.of(2026, 12, 20, 7, 0).atZone(java.time.ZoneId.systemDefault()).toInstant(),
                java.time.ZoneId.systemDefault()));
        ExamSession session = session(88L, LocalDate.of(2026, 12, 25), 1, gv);
        session.getSubject().setExamFormat("MULTIPLE_CHOICE");
        session.setInvigilators(null);
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        BusinessException notAssigned = assertThrows(BusinessException.class,
                () -> service.submitWithdrawRequest(WithdrawDTO.builder().teacherId(1L).sessionId(88L).reason("Bận").build()));
        assertEquals(400, notAssigned.getCode());

        session.setInvigilators(new ArrayList<>(List.of(gv)));
        // ESS-178: nháp không chặn gửi lại; chỉ PENDING/PENDING_PEER mới là đơn đang chờ.
        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(
                1L, 88L, List.of("PENDING", "PENDING_PEER")))
                .thenReturn(true);
        BusinessException dup = assertThrows(BusinessException.class,
                () -> service.submitWithdrawRequest(WithdrawDTO.builder().teacherId(1L).sessionId(88L).reason("Bận").build()));
        assertEquals(409, dup.getCode());

        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(
                1L, 88L, List.of("PENDING", "PENDING_PEER")))
                .thenReturn(false);
        when(invigilatorRepository.findById(404L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.submitWithdrawRequest(
                WithdrawDTO.builder().teacherId(1L).sessionId(88L).reason("Bận").proposedSubstituteId(404L).build()));

        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(gv));
        BusinessException self = assertThrows(BusinessException.class, () -> service.submitWithdrawRequest(
                WithdrawDTO.builder().teacherId(1L).sessionId(88L).reason(" ").proposedSubstituteId(1L).build()));
        assertEquals(400, self.getCode());

        Invigilator peer = teacher(2L, "GV002", "ThS. B", 1L, 10L, 8, true);
        when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(peer));
        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> inv.getArgument(0));
        assertDoesNotThrow(() -> service.submitWithdrawRequest(
                WithdrawDTO.builder().teacherId(1L).sessionId(88L).reason(null).proposedSubstituteId(2L).build()));
        verify(withdrawRequestRepository, atLeastOnce()).save(argThat(r ->
                "DRAFT".equals(r.getStatus()) && "Xin đổi ca coi thi".equals(r.getReason())));
    }

    @Test
    @DisplayName("ESS-56 guard: listWithdrawRequests khi kho null, lọc trạng thái/học kỳ/khoa, thiếu dữ liệu liên kết")
    void listWithdrawRequests_BranchVariants() {
        WithdrawRequest pendingPeer = WithdrawRequest.builder().id(1L).teacherId(10L).sessionId(100L).status("PENDING_PEER").build();
        WithdrawRequest missingAll = WithdrawRequest.builder().id(2L).teacherId(11L).sessionId(101L)
                .status(null).reason("R").proposedSubstituteId(99L)
                .evidencePath("  ").attachmentPath(null).peerConfirmedAt(LocalDateTime.of(2026, 12, 20, 8, 0)).build();
        WithdrawRequest fullEvidence = WithdrawRequest.builder().id(3L).teacherId(12L).sessionId(102L)
                .status("APPROVED").proposedSubstituteId(13L)
                .attachmentPath("x.PDF").attachmentMimeType("APPLICATION/PDF").build();
        WithdrawRequest fallbackPng = WithdrawRequest.builder().id(4L).teacherId(12L).sessionId(102L)
                .status("APPROVED").attachmentPath(" ").evidencePath("chung.PNG").build();
        WithdrawRequest fallbackJpg = WithdrawRequest.builder().id(5L).teacherId(12L).sessionId(102L)
                .status("APPROVED").evidencePath("chung.JPG").build();
        WithdrawRequest fallbackJpeg = WithdrawRequest.builder().id(6L).teacherId(12L).sessionId(102L)
                .status("APPROVED").evidencePath("chung.JPEG").build();
        WithdrawRequest fallbackUnknown = WithdrawRequest.builder().id(7L).teacherId(12L).sessionId(102L)
                .status("APPROVED").evidencePath("chung.txt").build();
        when(withdrawRequestRepository.findAll()).thenReturn(List.of(
                pendingPeer, missingAll, fullEvidence, fallbackPng, fallbackJpg, fallbackJpeg, fallbackUnknown));

        ExamSchedule schedule = ExamSchedule.builder().id(7L).academicTerm("HK1-2026").build();
        ExamSession fullSession = ExamSession.builder().id(102L).examSchedule(schedule)
                .subject(Subject.builder().id(1L).subjectName("Toán").faculty("TOAN").build())
                .room(Room.builder().id(1L).roomCode("B101").build())
                .examDate(LocalDate.of(2026, 12, 25)).timeSlot(2).build();
        when(invigilatorRepository.findById(11L)).thenReturn(Optional.empty());
        when(invigilatorRepository.findById(12L)).thenReturn(Optional.of(teacher(12L, "GV012", "TS. C", 1L, 10L, 8, true)));
        when(invigilatorRepository.findById(13L)).thenReturn(Optional.empty());
        when(invigilatorRepository.findById(99L)).thenReturn(Optional.empty());
        when(examSessionRepository.findById(101L)).thenReturn(Optional.empty());
        when(examSessionRepository.findById(102L)).thenReturn(Optional.of(fullSession));

        assertTrue(service.listWithdrawRequests(null, "   ", " ").size() >= 1);
        List<WithdrawalApprovalItemDTO> all = service.listWithdrawRequests(null, "ALL", "all");
        assertEquals(6, all.size());
        assertTrue(all.stream().noneMatch(i -> "PENDING_PEER".equals(i.getStatus())));
        WithdrawalApprovalItemDTO missing = all.stream().filter(i -> i.getId().equals(2L)).findFirst().orElseThrow();
        assertEquals("N/A", missing.getAcademicTerm());
        assertEquals("Chung", missing.getFaculty());
        assertEquals("GV #11", missing.getLecturerName());
        assertEquals("N/A", missing.getSubjectName());
        assertEquals("N/A", missing.getRoomCode());
        assertEquals("", missing.getExamDate());
        assertEquals(0, missing.getTimeSlot());
        assertNull(missing.getEvidenceUrl());
        assertNull(missing.getEvidenceType());
        assertEquals("2026-12-20T08:00", missing.getPeerConfirmedAt());

        WithdrawalApprovalItemDTO full = all.stream().filter(i -> i.getId().equals(3L)).findFirst().orElseThrow();
        assertEquals("HK1-2026", full.getAcademicTerm());
        assertEquals("TOAN", full.getFaculty());
        assertEquals("Toán", full.getSubjectName());
        assertEquals("B101", full.getRoomCode());
        assertEquals("2026-12-25", full.getExamDate());
        assertEquals(2, full.getTimeSlot());
        assertEquals("application/pdf", full.getEvidenceType());
        assertNotNull(full.getEvidenceUrl());
        assertNull(full.getPeerConfirmedAt());

        assertEquals("image/png", all.stream().filter(i -> i.getId().equals(4L)).findFirst().orElseThrow().getEvidenceType());
        assertEquals("image/jpeg", all.stream().filter(i -> i.getId().equals(5L)).findFirst().orElseThrow().getEvidenceType());
        assertEquals("image/jpeg", all.stream().filter(i -> i.getId().equals(6L)).findFirst().orElseThrow().getEvidenceType());
        assertNull(all.stream().filter(i -> i.getId().equals(7L)).findFirst().orElseThrow().getEvidenceType());

        assertEquals(5, service.listWithdrawRequests(null, "approved", null).size());
        assertEquals(5, service.listWithdrawRequests("toan", "ALL", null).size());
        assertEquals(0, service.listWithdrawRequests("CNTT", "ALL", null).size());
        assertTrue(service.listWithdrawRequests(null, "APPROVED", "HK2").isEmpty());
    }

    @Test
    @DisplayName("ESS-56 MIME: detectRealMimeType xử lý null/ngắn/PDF/PNG/JPEG và nhánh sai")
    void detectRealMimeType_BranchVariants() {
        assertNull(service.detectRealMimeType(null));
        assertNull(service.detectRealMimeType(new byte[]{1, 2, 3}));
        assertNull(service.detectRealMimeType(new byte[]{0x25, 0x50, 0x44, 0x46}));
        assertEquals("application/pdf", service.detectRealMimeType(new byte[]{0x25, 0x50, 0x44, 0x46, 0x2D}));
        assertNull(service.detectRealMimeType(new byte[]{0x25, 0x50, 0x44, 0x46, 0x00}));
        assertEquals("image/png", service.detectRealMimeType(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}));
        assertNull(service.detectRealMimeType(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A}));
        assertNull(service.detectRealMimeType(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x00}));
        assertNull(service.detectRealMimeType(new byte[]{(byte) 0x89, 0x00, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}));
        assertEquals("image/jpeg", service.detectRealMimeType(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00}));
        assertNull(service.detectRealMimeType(new byte[]{(byte) 0xFF, (byte) 0xD8, 0x00, 0x00}));
        assertNull(service.detectRealMimeType(new byte[]{(byte) 0xFF, (byte) 0xD9, (byte) 0xFF, 0x00}));
        assertNull(service.detectRealMimeType(new byte[]{(byte) 0x00, (byte) 0xD8, (byte) 0xFF, 0x00}));
    }

    @Test
    @DisplayName("ESS-56 guard: reviewWithdrawAndReassign không fallback; đơn không tồn tại -> 404 và không sửa session")
    void reviewWithdrawAndReassign_MissingRequest_Throws_AndDoesNotMutateSession() {
        when(withdrawRequestRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());
        when(withdrawRequestRepository.findById(1L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.reviewWithdrawAndReassign(1L, 100L));
        verify(examSessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("ESS-56: reviewWithdrawAndReassign dùng luồng duyệt có khóa, chặn quota (HC-05)")
    void reviewWithdrawAndReassign_Quota_UsesLockedApproval() {
        Invigilator orig = teacher(1L, "GV001", "TS. A", 1L, 10L, 8, true);
        Invigilator sub = teacher(100L, "GV100", "B", 1L, 10L, 1, true);
        ExamSession sess = session(100L, LocalDate.of(2026, 12, 31), 2, orig);
        sess.getSubject().setExamFormat("MULTIPLE_CHOICE");
        WithdrawRequest req = WithdrawRequest.builder()
                .id(1L).teacherId(1L).sessionId(100L).status("PENDING").reason("Đổi ca").build();

        when(withdrawRequestRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(100L)).thenReturn(Optional.of(sub));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(sess));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 100L)).thenReturn(1L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.reviewWithdrawAndReassign(1L, 100L));
        assertEquals(400, ex.getCode());
        verify(examSessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("ESS-56: reviewWithdrawAndReassign chặn đơn PENDING_PEER (chưa có GV xác nhận), không sửa ca")
    void reviewWithdrawAndReassign_PendingPeerRequest_IsRejected_AndDoesNotMutateSession() {
        Invigilator original = teacher(1L, "GV001", "TS. A", 1L, 10L, 8, true);
        Invigilator other = teacher(2L, "GV002", "B", 1L, 10L, 8, true);
        ExamSession sess = session(100L, LocalDate.of(2026, 12, 20), 2, original, other);
        WithdrawRequest req = WithdrawRequest.builder()
                .id(1L).teacherId(1L).sessionId(100L).status("PENDING_PEER").reason("Đổi ca").build();

        when(withdrawRequestRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(req));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.reviewWithdrawAndReassign(1L, 100L));
        assertEquals(400, ex.getCode());
        assertEquals(2, sess.getInvigilators().size());
        assertTrue(sess.getInvigilators().stream().anyMatch(i -> i.getId().equals(original.getId())));
        verify(examSessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("ESS-56: reviewWithdrawAndReassign đọc session của đơn, không map nhầm sang ca cùng ID đơn")
    void reviewWithdrawAndReassign_UsesRequestSessionNotSameIdSession() {
        Invigilator original = teacher(1L, "GV001", "TS. A", 1L, 10L, 8, true);
        Invigilator other = teacher(2L, "GV002", "B", 1L, 10L, 8, true);
        Invigilator replacement = teacher(100L, "GV100", "C", 1L, 20L, 8, true);
        ExamSession target = session(100L, LocalDate.of(2026, 12, 31), 2, original, other);
        ExamSession wrongSession = session(1L, LocalDate.of(2026, 12, 21), 1,
                teacher(3L, "GV003", "D", 1L, 10L, 8, true),
                teacher(4L, "GV004", "E", 1L, 10L, 8, true),
                teacher(5L, "GV005", "F", 1L, 10L, 8, true));
        WithdrawRequest req = WithdrawRequest.builder()
                .id(1L).teacherId(1L).sessionId(100L).status("PENDING").reason("Đổi ca").build();

        when(withdrawRequestRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(replacement));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(original));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(target));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 100L)).thenReturn(0L);
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> inv.getArgument(0));

        service.reviewWithdrawAndReassign(1L, 100L);

        assertEquals(2, target.getInvigilators().size());
        assertFalse(target.getInvigilators().stream().anyMatch(i -> i.getId().equals(original.getId())));
        assertTrue(target.getInvigilators().stream().anyMatch(i -> i.getId().equals(replacement.getId())));
        assertEquals(3, wrongSession.getInvigilators().size());
        assertTrue(wrongSession.getInvigilators().stream().allMatch(i ->
                i.getId().equals(3L) || i.getId().equals(4L) || i.getId().equals(5L)));
    }

    @Test
    @DisplayName("ESS-56 guard: reject lý do null/blank, kho null, đơn thiếu/sai trạng thái, thiếu session/original/email service")
    void rejectWithdrawRequest_BranchVariants() {
        assertThrows(BusinessException.class, () -> service.rejectWithdrawRequest(1L, null, "x"));
        assertThrows(BusinessException.class, () -> service.rejectWithdrawRequest(1L, " ", "x"));
        when(withdrawRequestRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());
        when(withdrawRequestRepository.findById(1L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.rejectWithdrawRequest(1L, "Lý do", null));

        WithdrawRequest approved = WithdrawRequest.builder().id(2L).teacherId(1L).sessionId(9L).status("APPROVED").build();
        when(withdrawRequestRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(approved));
        assertThrows(BusinessException.class, () -> service.rejectWithdrawRequest(2L, "Lý do", null));

        WithdrawRequest req = WithdrawRequest.builder().id(3L).teacherId(1L).sessionId(9L).status("PENDING").build();
        when(withdrawRequestRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(req));
        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> inv.getArgument(0));
        when(examSessionRepository.findById(9L)).thenReturn(Optional.empty());
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.empty());
        assertDoesNotThrow(() -> service.rejectWithdrawRequest(3L, " Lý do \"x\" ", null));
        verify(withdrawalEmailService).sendRejectionEmail(req, null, null, "Lý do \"x\"");
        assertEquals("exam_officer", req.getReviewedBy());
        assertEquals("REJECTED", req.getStatus());
    }

    @Test
    @DisplayName("ESS-56 attachment: repo null, tìm không thấy, sai trạng thái, bytes rỗng/quá lớn/tên xấu")
    void uploadWithdrawAttachment_BranchVariants() {
        when(withdrawRequestRepository.findStatusById(1L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.uploadWithdrawAttachment(1L, "a.pdf", new byte[]{1}));

        WithdrawRequest approved = WithdrawRequest.builder().id(2L).teacherId(1L).status("APPROVED").build();
        when(withdrawRequestRepository.findStatusById(2L)).thenReturn(Optional.of(approved.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(approved));
        BusinessException statusEx = assertThrows(BusinessException.class,
                () -> service.uploadWithdrawAttachment(2L, "a.pdf", new byte[]{1}));
        assertEquals(409, statusEx.getCode());

        WithdrawRequest pending = WithdrawRequest.builder().id(3L).teacherId(1L).status("PENDING_PEER").build();
        when(withdrawRequestRepository.findStatusById(3L)).thenReturn(Optional.of(pending.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(pending));
        byte[] pdf = "%PDF-1.4".getBytes();
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.uploadWithdrawAttachment(3L, "a.pdf", null)).getCode());
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.uploadWithdrawAttachment(3L, "a.pdf", new byte[0])).getCode());
        byte[] huge = new byte[(int) InvigilatorDutyService.MAX_ATTACHMENT_BYTES + 1];
        huge[0] = 0x25; huge[1] = 0x50; huge[2] = 0x44; huge[3] = 0x46; huge[4] = 0x2D;
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.uploadWithdrawAttachment(3L, "a.pdf", huge)).getCode());
        assertThrows(BusinessException.class, () -> service.uploadWithdrawAttachment(3L, null, pdf));
        assertThrows(BusinessException.class, () -> service.uploadWithdrawAttachment(3L, "  ", pdf));
        assertThrows(BusinessException.class, () -> service.uploadWithdrawAttachment(3L, "../a.pdf", pdf));
        assertThrows(BusinessException.class, () -> service.uploadWithdrawAttachment(3L, "a/b.pdf", pdf));
        assertThrows(BusinessException.class, () -> service.uploadWithdrawAttachment(3L, "a\\b.pdf", pdf));
        assertThrows(BusinessException.class, () -> service.uploadWithdrawAttachment(3L, "a\0.pdf", pdf));
        assertThrows(BusinessException.class, () -> service.uploadWithdrawAttachment(3L, "a.png", new byte[]{1, 2, 3, 4}));

        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> inv.getArgument(0));
        assertEquals("application/pdf", service.uploadWithdrawAttachment(3L, "ok.pdf", pdf).get("mimeType"));
    }

    @Test
    @DisplayName("ESS-56 attachment: load kiểm tra quyền, đường dẫn tương đối/tuyệt đối, fallback mime/tên và lỗi đọc")
    void loadWithdrawAttachment_BranchVariants() throws IOException {
        when(withdrawRequestRepository.findById(1L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.loadWithdrawAttachment(1L));

        WithdrawRequest req = WithdrawRequest.builder().id(2L).teacherId(1L).status("PENDING").build();
        when(withdrawRequestRepository.findById(2L)).thenReturn(Optional.of(req));
        assertThrows(ResourceNotFoundException.class, () -> service.loadWithdrawAttachment(2L));

        byte[] pdf = "%PDF-1.4".getBytes();
        Path file = tempDir.resolve("evidence.pdf");
        Files.write(file, pdf);
        req.setEvidencePath(file.toString());
        req.setAttachmentName(null);
        InvigilatorDutyService.AttachmentContent abs = service.loadWithdrawAttachment(2L);
        assertEquals("application/pdf", abs.mimeType());
        assertEquals("evidence.pdf", abs.fileName());

        req.setEvidencePath("evidence.pdf");
        req.setAttachmentMimeType("application/pdf");
        assertEquals("application/pdf", service.loadWithdrawAttachment(2L).mimeType());

        req.setEvidencePath(tempDir.resolve("unknown.bin").toString());
        Files.write(tempDir.resolve("unknown.bin"), new byte[]{1, 2, 3, 4});
        req.setAttachmentMimeType(null);
        assertEquals("application/octet-stream", service.loadWithdrawAttachment(2L).mimeType());

        req.setEvidencePath(tempDir.resolve("missing.pdf").toString());
        assertThrows(ResourceNotFoundException.class, () -> service.loadWithdrawAttachment(2L));

        req.setEvidencePath("../outside.pdf");
        assertThrows(ResourceNotFoundException.class, () -> service.loadWithdrawAttachment(2L));

        // Quyền truy cập
        when(withdrawRequestRepository.findById(2L)).thenReturn(Optional.of(req));
        assertThrows(AccessDeniedException.class, () -> service.loadWithdrawAttachment(2L, null, false));
        assertThrows(AccessDeniedException.class, () -> service.loadWithdrawAttachment(2L, " ", false));
        req.setTeacherId(null);
        assertThrows(AccessDeniedException.class, () -> service.loadWithdrawAttachment(2L, "gv001", false));
        req.setTeacherId(1L);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.empty());
        assertThrows(AccessDeniedException.class, () -> service.loadWithdrawAttachment(2L, "gv001", false));

        Invigilator owner = teacher(1L, null, "A", 1L, 10L, 8, true);
        owner.setEmail("owner@qnu.edu.vn");
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(owner));
        req.setEvidencePath(tempDir.resolve("evidence.pdf").toString());
        assertEquals("application/pdf", service.loadWithdrawAttachment(2L, " owner@qnu.edu.vn ", false).mimeType());
        owner.setTeacherCode("GV001");
        owner.setEmail(null);
        assertEquals("application/pdf", service.loadWithdrawAttachment(2L, "gv001", false).mimeType());
        assertThrows(AccessDeniedException.class, () -> service.loadWithdrawAttachment(2L, "gv999", false));
        assertEquals("application/pdf", service.loadWithdrawAttachment(2L).mimeType());

        // Lỗi đọc file (đường dẫn là thư mục)
        Path dir = tempDir.resolve("subdir");
        Files.createDirectories(dir);
        req.setEvidencePath(dir.toString());
        assertThrows(BusinessException.class, () -> service.loadWithdrawAttachment(2L));
    }

    @Test
    @DisplayName("ESS-56 eligible: kho null, đơn không tồn tại, ca thi không tồn tại")
    void eligibleReplacements_Guards() {
        when(withdrawRequestRepository.findById(1L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.getEligibleReplacements(1L));

        when(withdrawRequestRepository.findById(2L)).thenReturn(Optional.of(
                WithdrawRequest.builder().id(2L).teacherId(1L).sessionId(9L).build()));
        when(examSessionRepository.findById(9L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.getEligibleReplacements(2L));
    }

    @Test
    @DisplayName("ESS-56 eligible: không có lịch thi, không có bộ môn bận, danh sách coi thi null/ID null, bỏ GV nghỉ/bận")
    void eligibleReplacements_NullScheduleAndNullCollections() {
        Invigilator original = teacher(1L, "GV001", "A", 1L, 10L, 8, true);
        Invigilator inactive = teacher(2L, "GV002", "B", 1L, 10L, 8, false);
        Invigilator ok = teacher(3L, "GV003", "C", 1L, 10L, 8, true);
        Invigilator noId = teacher(null, "GV004", "D", 1L, 10L, 8, true);
        Invigilator busyByOtherSession = teacher(5L, "GV005", "E", 1L, 10L, 8, true);
        ExamSession session = ExamSession.builder().id(88L).examDate(LocalDate.of(2026, 12, 25)).timeSlot(1)
                .subject(null).invigilators(new ArrayList<>(List.of(original))).build();
        ExamSession sameSlotNullInvs = ExamSession.builder().id(89L).examDate(LocalDate.of(2026, 12, 25)).timeSlot(1)
                .invigilators(null).build();
        ExamSession sameSlotWithNullId = ExamSession.builder().id(90L).examDate(LocalDate.of(2026, 12, 25)).timeSlot(1)
                .invigilators(new ArrayList<>(List.of(noId, busyByOtherSession))).build();
        ExamSession otherSlot = ExamSession.builder().id(91L).examDate(LocalDate.of(2026, 12, 25)).timeSlot(2).build();
        when(withdrawRequestRepository.findById(1L)).thenReturn(Optional.of(
                WithdrawRequest.builder().id(1L).teacherId(1L).sessionId(88L).build()));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.empty());
        lenient().when(examSessionRepository.findAll()).thenReturn(List.of(session, sameSlotNullInvs, sameSlotWithNullId, otherSlot));
        when(invigilatorRepository.findAll()).thenReturn(List.of(original, inactive, ok, busyByOtherSession));
        when(examSessionRepository.countByInvigilatorId(3L)).thenReturn(1L);
        lenient().when(examSessionRepository.countByInvigilatorId(2L)).thenReturn(0L);
        when(examSessionRepository.findByInvigilatorId(3L)).thenReturn(List.of());
        when(examSessionRepository.findByInvigilatorId(5L)).thenReturn(List.of(sameSlotWithNullId));

        List<EligibleReplacementOptionDTO> options = service.getEligibleReplacements(1L);

        // Original invigilator không tồn tại -> không được mặc định qua HC-06/HC-07.
        assertTrue(options.isEmpty());
    }

    @Test
    @DisplayName("ESS-56 eligible: lọc báo bận toàn cục và cùng bộ môn/khoa theo môn thực hành, khoa khác và định mức 0")
    void eligibleReplacements_BusyTimesDepartmentAndFacultyVariants() {
        Invigilator original = teacher(1L, "GV001", "A", 1L, 10L, 8, true);
        Invigilator wrongDept = teacher(2L, "GV002", "B", 1L, 20L, 8, true);
        Invigilator sameDept = teacher(3L, "GV003", "C", 1L, 10L, 0, true);
        Invigilator wrongFaculty = teacher(4L, "GV004", "D", 2L, 10L, 8, true);
        Invigilator busyGlobal = teacher(5L, "GV005", "E", 1L, 10L, 8, true);
        Invigilator noDeptOriginal = teacher(6L, "GV006", "F", 1L, null, 8, true);
        Invigilator partner = teacher(7L, "GV007", "G", 1L, 10L, 8, true);
        ExamSession session = ExamSession.builder().id(88L).examDate(LocalDate.of(2026, 12, 25)).timeSlot(1)
                .examSchedule(ExamSchedule.builder().id(7L).build())
                .subject(Subject.builder().id(1L).subjectCode("SYN-HC07-BRANCH").responsibleDepartmentId(10L).subjectName("Thực hành mạng").faculty("CNTT").examFormat("COMPUTER_PRACTICE").isGeneral(false).build())
                .invigilators(new ArrayList<>(List.of(original, partner))).build();
        when(withdrawRequestRepository.findById(1L)).thenReturn(Optional.of(
                WithdrawRequest.builder().id(1L).teacherId(1L).sessionId(88L).build()));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(original));
        when(invigilatorRepository.findById(6L)).thenReturn(Optional.of(noDeptOriginal));
        when(invigilatorRepository.findAll()).thenReturn(List.of(original, wrongDept, sameDept, wrongFaculty, busyGlobal));
        lenient().when(examSessionRepository.findByExamScheduleId(7L)).thenReturn(List.of(session));
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of(
                LecturerBusyTime.builder().id(1L).teacherId(null).busyDate(LocalDate.of(2026, 12, 25)).busySlot(1).build(),
                LecturerBusyTime.builder().id(2L).teacherId(5L).busyDate(LocalDate.of(2026, 12, 24)).busySlot(1).build(),
                LecturerBusyTime.builder().id(3L).teacherId(5L).busyDate(LocalDate.of(2026, 12, 25)).busySlot(2).build(),
                LecturerBusyTime.builder().id(4L).teacherId(5L).busyDate(LocalDate.of(2026, 12, 25)).busySlot(1).build()));
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(5L)).thenReturn(List.of(
                LecturerBusyTime.builder().id(2L).teacherId(5L).busyDate(LocalDate.of(2026, 12, 24)).busySlot(1).build(),
                LecturerBusyTime.builder().id(3L).teacherId(5L).busyDate(LocalDate.of(2026, 12, 25)).busySlot(2).build(),
                LecturerBusyTime.builder().id(4L).teacherId(5L).busyDate(LocalDate.of(2026, 12, 25)).busySlot(1).build()));
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(2L)).thenReturn(List.of());
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(3L)).thenReturn(List.of());
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(4L)).thenReturn(List.of());
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of());
        when(examSessionRepository.findByInvigilatorId(3L)).thenReturn(List.of());
        when(examSessionRepository.findByInvigilatorId(4L)).thenReturn(List.of());
        when(examSessionRepository.findByInvigilatorId(5L)).thenReturn(List.of());
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 2L)).thenReturn(1L);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 3L)).thenReturn(0L);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 4L)).thenReturn(1L);

        List<EligibleReplacementOptionDTO> practical = service.getEligibleReplacements(1L);
        assertEquals(List.of(3L), practical.stream().map(EligibleReplacementOptionDTO::getId).toList());

        session.getSubject().setExamFormat("ORAL");
        session.getSubject().setGeneral(true);
        session.setInvigilators(new ArrayList<>(List.of(noDeptOriginal, partner)));
        when(invigilatorRepository.findAll()).thenReturn(List.of(noDeptOriginal, wrongDept, sameDept, wrongFaculty, busyGlobal));
        when(withdrawRequestRepository.findById(1L)).thenReturn(Optional.of(
                WithdrawRequest.builder().id(1L).teacherId(6L).sessionId(88L).build()));
        List<EligibleReplacementOptionDTO> general = service.getEligibleReplacements(1L);
        // Môn ORAL đại cương vẫn yêu cầu đúng khoa CNTT và bộ môn 10; GV004 sai khoa bị loại.
        assertEquals(List.of(3L), general.stream().map(EligibleReplacementOptionDTO::getId).toList());
    }

    @Test
    @DisplayName("ESS-56 approve: các guard kho null, đơn thiếu/sai trạng thái, replacement null/không tồn tại, thiếu ca thi")
    void approve_Guards() {
        when(withdrawRequestRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());
        when(withdrawRequestRepository.findById(1L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.approveWithdrawRequest(1L, 2L, "x"));

        WithdrawRequest pending = WithdrawRequest.builder().id(2L).teacherId(1L).sessionId(88L).status("PENDING").build();
        when(withdrawRequestRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(pending));
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(2L, null, "x")).getCode());

        when(invigilatorRepository.findByIdForUpdate(3L)).thenReturn(Optional.empty());
        when(invigilatorRepository.findById(3L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.approveWithdrawRequest(2L, 3L, "x"));

        Invigilator replacement = teacher(4L, "GV004", "B", 1L, 10L, 8, true);
        when(invigilatorRepository.findByIdForUpdate(4L)).thenReturn(Optional.empty());
        when(invigilatorRepository.findById(4L)).thenReturn(Optional.of(replacement));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.approveWithdrawRequest(2L, 4L, "x"));
    }

    @Test
    @DisplayName("ESS-56 approve: lịch thi null, max=0, busyTime null, original null, reviewer null, exactly one audit")
    void approve_NullScheduleAndMinimalData() {
        Invigilator replacement = teacher(2L, "GV002", "B", 1L, 10L, 0, true);
        ExamSession session = ExamSession.builder().id(88L).examDate(LocalDate.of(2026, 12, 25)).timeSlot(1)
                .room(Room.builder().id(1L).roomCode("B101").roomType("STANDARD").capacity(40).build())
                .subject(Subject.builder().subjectCode("SYN-MINIMAL-ESSAY").subjectName("Synthetic written exam")
                        .examFormat("ESSAY").isGeneral(true).faculty("CNTT").build())
                .invigilators(new ArrayList<>(List.of(teacher(1L, "GV001", "A", 1L, 10L, 8, true),
                        teacher(3L, "GV003", "C", 1L, 20L, 8, true)))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(50L).teacherId(1L).sessionId(88L).status("PENDING").build();
        when(withdrawRequestRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findByIdForUpdate(2L)).thenReturn(Optional.empty());
        when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(replacement));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.empty());
        when(examSessionRepository.countByInvigilatorId(2L)).thenReturn(0L);
        lenient().when(examSessionRepository.findAll()).thenReturn(List.of(session));
        lenient().when(examSessionRepository.countByInvigilatorId(2L)).thenReturn(0L);
        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> inv.getArgument(0));

        assertDoesNotThrow(() -> service.approveWithdrawRequest(50L, 2L, null));
        verify(auditLogService, times(1)).recordDiff(eq("APPROVE_WITHDRAW"), eq("WithdrawRequest#50"), any(), any());

        assertEquals("APPROVED", req.getStatus());
        assertEquals("exam_officer", req.getReviewedBy());
        assertEquals("ADJUSTED", session.getStatus());
        assertEquals(List.of(3L, 2L), session.getInvigilators().stream().map(Invigilator::getId).toList());
    }

    @Test
    @DisplayName("ESS-56 approve: giảng viên thay thế báo bận, đã trong ca, trùng ca khác, khác khoa, khác bộ môn đều bị chặn")
    void approve_ConflictAndRoleBranchVariants() {
        Invigilator original = teacher(1L, "GV001", "A", 1L, 10L, 8, true);
        Invigilator replacement = teacher(2L, "GV002", "B", 1L, 10L, 8, true);
        Invigilator stays = teacher(3L, "GV003", "C", 1L, 20L, 8, true);
        ExamSession session = session(88L, LocalDate.of(2026, 12, 25), 1, original, stays);
        WithdrawRequest req = WithdrawRequest.builder().id(50L).teacherId(1L).sessionId(88L).status("PENDING").build();
        when(withdrawRequestRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(replacement));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(original));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 2L)).thenReturn(0L);

        // Báo bận
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of(
                LecturerBusyTime.builder().id(1L).teacherId(2L).busyDate(LocalDate.of(2026, 12, 25)).busySlot(1).build()));
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(2L)).thenReturn(List.of(
                LecturerBusyTime.builder().id(1L).teacherId(2L).busyDate(LocalDate.of(2026, 12, 25)).busySlot(1).build()));
        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(50L, 2L, "x")).getCode());

        // Đã coi cùng ca
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(2L)).thenReturn(List.of());
        session.setInvigilators(new ArrayList<>(List.of(original, replacement)));
        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(50L, 2L, "x")).getCode());

        // Trùng ca khác
        session.setInvigilators(new ArrayList<>(List.of(original, stays)));
        ExamSession other = session(89L, LocalDate.of(2026, 12, 25), 1, replacement);
        lenient().when(examSessionRepository.findByExamScheduleId(7L)).thenReturn(List.of(session, other));
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of(session, other));
        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(50L, 2L, "x")).getCode());

        // Khác khoa môn chuyên ngành
        lenient().when(examSessionRepository.findByExamScheduleId(7L)).thenReturn(List.of(session));
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of(session));
        replacement.setFacultyId(2L);
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(50L, 2L, "x")).getCode());

        // Khác bộ môn môn thực hành, original dept khác
        replacement.setFacultyId(1L);
        replacement.setDepartmentId(20L);
        session.getSubject().setExamFormat("COMPUTER_PRACTICE");
        stays.setDepartmentId(10L);
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.approveWithdrawRequest(50L, 2L, "x")).getCode());

        // Môn đại cương: không suy khoa từ người xin rút thiếu dữ liệu; dùng khoa CNTT đã khai báo.
        session.getSubject().setGeneral(true);
        session.getRoom().setRoomType(RoomType.LAB.name());
        replacement.setDepartmentId(stays.getDepartmentId());
        Invigilator originalNoIds = teacher(1L, "GV001", "A", null, null, 8, true);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(originalNoIds));
        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> inv.getArgument(0));
        assertDoesNotThrow(() -> service.approveWithdrawRequest(50L, 2L, "x"));
        assertEquals(List.of(3L, 2L), session.getInvigilators().stream().map(Invigilator::getId).toList());

        // Môn chuyên ngành nhưng original faculty/dept null
        WithdrawRequest req2 = WithdrawRequest.builder().id(51L).teacherId(1L).sessionId(88L).status("PENDING").build();
        when(withdrawRequestRepository.findByIdForUpdate(51L)).thenReturn(Optional.of(req2));
        session.getSubject().setGeneral(false);
        session.getSubject().setExamFormat("ESSAY");
        replacement.setDepartmentId(20L);
        session.setInvigilators(new ArrayList<>(List.of(originalNoIds, stays)));
        assertDoesNotThrow(() -> service.approveWithdrawRequest(51L, 2L, "x"));
        assertEquals(List.of(3L, 2L), session.getInvigilators().stream().map(Invigilator::getId).toList());
    }
}
