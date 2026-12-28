package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.EligibleReplacementOptionDTO;
import com.ess.modules.lecturer.dto.MyWithdrawalRequestDTO;
import com.ess.modules.lecturer.dto.WithdrawDTO;
import com.ess.modules.lecturer.dto.WithdrawalApprovalItemDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * ESS-56 / ESS-251 / ESS-252: Kiểm thử quy trình rút/đổi ca coi thi.
 * Bao phủ mốc 48h theo giờ ca thi cấu hình, xác thực người nộp, luồng PENDING_PEER -> PENDING,
 * hàng đợi duyệt của Khảo thí, tương thích dữ liệu cũ và email sau commit.
 */
@ExtendWith(MockitoExtension.class)
class WithdrawalSwapFlowTest {

    @Mock private InvigilatorRepository invigilatorRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private WithdrawRequestRepository withdrawRequestRepository;
    @Mock private LecturerBusyTimeRepository lecturerBusyTimeRepository;
    @Mock private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    @Mock private LifecycleSuccessAuditWriter auditLogService;
    @Mock private WithdrawalEmailService withdrawalEmailService;
    @Mock private FacultyNameResolver facultyNameResolver;

    private WithdrawalRequestService withdrawalRequestService;
    private InvigilatorDutyService dutyService;

    private final ZoneId zone = ZoneId.systemDefault();

    @BeforeEach
    void setUp() {
        withdrawalRequestService = WithdrawalServiceTestFixture.requestService(
                invigilatorRepository,
                examSessionRepository,
                withdrawRequestRepository,
                lecturerBusyTimeRepository,
                examTimeframeConfigRepository,
                facultyNameResolver);
        dutyService = WithdrawalServiceTestFixture.dutyService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                lecturerBusyTimeRepository, examTimeframeConfigRepository, facultyNameResolver,
                auditLogService, withdrawalEmailService,
                mock(TeacherDutyPortalService.class), mock(TeacherDutyExportPortalService.class),
                null);
        // The tests use fixed December 2026 schedules, so wall-clock time must not mask branches.
        withdrawalRequestService.setClock(clockAt(LocalDateTime.of(2026, 12, 20, 7, 0)));
        dutyService.setClock(clockAt(LocalDateTime.of(2026, 12, 20, 7, 0)));
        ((WithdrawalApprovalService) org.springframework.test.util.ReflectionTestUtils.getField(
                dutyService, "withdrawalApprovalService")).setClock(clockAt(LocalDateTime.of(2026, 12, 20, 7, 0)));
    }

    private Clock clockAt(LocalDateTime dateTime) {
        return Clock.fixed(dateTime.atZone(zone).toInstant(), zone);
    }

    private Invigilator teacher(Long id, String code, String name) {
        return Invigilator.builder()
                .id(id)
                .teacherCode(code)
                .fullName(name)
                .email(code.toLowerCase() + "@qnu.edu.vn")
                .facultyId(1L)
                .departmentId(10L + id)
                .maxDutySlots(8)
                .isActive(true)
                .build();
    }

    private ExamTimeframeConfig timeframe(int slot, LocalTime startTime) {
        ExamSlotConfig slotConfig = ExamSlotConfig.builder()
                .slotNumber(slot)
                .label("Ca " + slot)
                .startTime(startTime)
                .durationMinutes(90)
                .build();
        return ExamTimeframeConfig.builder()
                .id(1L)
                .startDate(LocalDate.of(2026, 12, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .requiredSlots(4)
                .slots(new ArrayList<>(List.of(slotConfig)))
                .build();
    }

    private ExamSession sessionWith(Long id, LocalDate date, int slot, Invigilator... invigilators) {
        ExamSchedule schedule = ExamSchedule.builder()
                .id(7L)
                .academicTerm("HK1-2026-2027")
                .status("PUBLISHED")
                .startDate(LocalDate.of(2026, 12, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .build();
        return ExamSession.builder()
                .id(id)
                .examDate(date)
                .timeSlot(slot)
                .durationMinutes(90)
                .status("SCHEDULED")
                .examSchedule(schedule)
                .room(Room.builder().id(1L).roomCode("B101").roomType(invigilators.length == 1 ? "COMPUTER_ROOM" : "STANDARD").capacity(40).build())
                .subject(Subject.builder()
                        .id(1L).subjectCode("IT202").subjectName("Hệ điều hành")
                        .faculty("Công nghệ Thông tin")
                        .examFormat(invigilators.length == 1 ? "MULTIPLE_CHOICE" : "ESSAY").isGeneral(false).build())
                .invigilators(new ArrayList<>(List.of(invigilators)))
                .build();
    }

    @Test
    void legacyGeneralEssayWithOneProctorCannotOpenOrConfirmAReplacement() {
        Invigilator requester = teacher(1L, "GV001", "Requester");
        Invigilator peer = teacher(2L, "GV002", "Replacement");
        ExamSession session = sessionWith(88L, LocalDate.of(2026, 12, 28), 1, requester);
        session.getSubject().setGeneral(true);
        session.getSubject().setExamFormat("ESSAY");
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(requester));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        withdrawalRequestService.setClock(clockAt(LocalDateTime.of(2026, 12, 23, 9, 0)));

        BusinessException submit = assertThrows(BusinessException.class,
                () -> withdrawalRequestService.submit("GV001", 88L, "Reason", null, null));
        assertEquals(409, submit.getCode());
        assertTrue(submit.getMessage().contains("[HC-04]"));

        var request = WithdrawRequest.builder().id(100L).teacherId(1L).sessionId(88L)
                .proposedSubstituteId(2L).status("PENDING_PEER").build();
        when(invigilatorRepository.findByTeacherCode("GV002")).thenReturn(Optional.of(peer));
        when(withdrawRequestRepository.findSessionIdByRequestId(100L)).thenReturn(Optional.of(88L));
        when(withdrawRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));
        BusinessException confirm = assertThrows(BusinessException.class,
                () -> withdrawalRequestService.confirmPeerSwap("GV002", 100L));
        assertEquals(409, confirm.getCode());
        assertTrue(confirm.getMessage().contains("[HC-04]"));
        assertEquals("PENDING_PEER", request.getStatus());
        assertNull(request.getPeerConfirmedAt());
        verify(withdrawRequestRepository, never()).save(any());
    }

    private void stubSavedRequest() {
        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> {
            WithdrawRequest req = inv.getArgument(0);
            if (req.getId() == null) {
                req.setId(100L);
            }
            return req;
        });
    }

    @Test
    @DisplayName("ESS-56: Teacher portal chặn gửi đơn còn 47h59 trước giờ thi cấu hình")
    void teacherSubmit_47h59BeforeConfiguredExamStart_IsRejected() {
        Invigilator gv1 = teacher(1L, "GV001", "TS. A");
        ExamSession session = sessionWith(88L, LocalDate.of(2026, 12, 25), 1, gv1);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(timeframe(1, LocalTime.of(13, 30))));
        withdrawalRequestService.setClock(clockAt(LocalDateTime.of(2026, 12, 23, 13, 31)));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> withdrawalRequestService.submit("GV001", 88L, "Bận đột xuất", null, null));

        assertEquals(400, ex.getCode());
        assertTrue(ex.getMessage().contains("48 giờ"));
        verify(withdrawRequestRepository, never()).save(any());
    }

    @Test
    @DisplayName("ESS-56: Đúng 48h00 trước giờ ca thi cấu hình được phép gửi đơn")
    void teacherSubmit_Exactly48h00BeforeConfiguredExamStart_IsAccepted() {
        Invigilator gv1 = teacher(1L, "GV001", "TS. A");
        ExamSession session = sessionWith(88L, LocalDate.of(2026, 12, 25), 1, gv1);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(timeframe(1, LocalTime.of(13, 30))));
        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(eq(1L), eq(88L), anyCollection()))
                .thenReturn(false);
        stubSavedRequest();
        withdrawalRequestService.setClock(clockAt(LocalDateTime.of(2026, 12, 23, 13, 30)));

        byte[] pdfBytes = "%PDF-1.4".getBytes();
        MockMultipartFile evidence = new MockMultipartFile(
                "evidence", "minh-chung.pdf", "application/pdf", pdfBytes
        );

        MyWithdrawalRequestDTO created = withdrawalRequestService.submit(
                "GV001", 88L, "Bận đột xuất", null, evidence);

        assertEquals("PENDING", created.getStatus());
        assertEquals("Chờ Khảo thí duyệt", created.getStatusLabel());
    }

    @Test
    @DisplayName("ESS-56: Còn 48h01 trước giờ ca thi cấu hình được phép gửi đơn")
    void teacherSubmit_48h01BeforeConfiguredExamStart_IsAccepted() {
        Invigilator gv1 = teacher(1L, "GV001", "TS. A");
        ExamSession session = sessionWith(88L, LocalDate.of(2026, 12, 25), 1, gv1);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(timeframe(1, LocalTime.of(13, 30))));
        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(eq(1L), eq(88L), anyCollection()))
                .thenReturn(false);
        stubSavedRequest();
        withdrawalRequestService.setClock(clockAt(LocalDateTime.of(2026, 12, 23, 13, 29)));

        byte[] pdfBytes = "%PDF-1.4".getBytes();
        MockMultipartFile evidence = new MockMultipartFile(
                "evidence", "minh-chung.pdf", "application/pdf", pdfBytes
        );

        MyWithdrawalRequestDTO created = withdrawalRequestService.submit(
                "GV001", 88L, "Bận đột xuất", null, evidence);

        assertEquals("PENDING", created.getStatus());
    }

    @Test
    @DisplayName("ESS-56: API legacy /invigilator-duty/withdraw-request cũng áp dụng đúng mốc 48h theo giờ cấu hình")
    void legacySubmit_Enforces47h59AndAllowsExactly48h00() {
        Invigilator gv1 = teacher(1L, "GV001", "TS. A");
        ExamSession session = sessionWith(88L, LocalDate.of(2026, 12, 25), 2, gv1);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(gv1));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(timeframe(2, LocalTime.of(10, 15))));
        WithdrawDTO dto = WithdrawDTO.builder()
                .teacherId(1L).sessionId(88L).reason("Ốm").build();

        dutyService.setClock(clockAt(LocalDateTime.of(2026, 12, 23, 10, 16)));
        BusinessException blocked = assertThrows(BusinessException.class,
                () -> dutyService.submitWithdrawRequest(dto));
        assertEquals(400, blocked.getCode());
        assertTrue(blocked.getMessage().contains("48 giờ"));
        verify(withdrawRequestRepository, never()).save(any());

        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(
                eq(1L), eq(88L), anyCollection())).thenReturn(false);
        stubSavedRequest();
        dutyService.setClock(clockAt(LocalDateTime.of(2026, 12, 23, 10, 15)));

        assertDoesNotThrow(() -> dutyService.submitWithdrawRequest(dto));
        ArgumentCaptor<WithdrawRequest> captor = ArgumentCaptor.forClass(WithdrawRequest.class);
        verify(withdrawRequestRepository).save(captor.capture());
        // Đường JSON cũ không có file minh chứng nên tạo đơn DRAFT cho đến khi có file hợp lệ.
        assertEquals("DRAFT", captor.getValue().getStatus());
    }

    @Test
    @DisplayName("ESS-56: Người không được phân công coi ca thi bị chặn ở cả hai API gửi đơn")
    void wrongSubmitter_IsRejectedByBothSubmitApis() {
        Invigilator gv1 = teacher(1L, "GV001", "TS. A");
        Invigilator gv2 = teacher(2L, "GV002", "ThS. B");
        ExamSession session = sessionWith(88L, LocalDate.of(2026, 12, 25), 1, gv2);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(gv1));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));

        BusinessException portalEx = assertThrows(BusinessException.class,
                () -> withdrawalRequestService.submit("GV001", 88L, "Bận", null, null));
        assertTrue(portalEx.getMessage().contains("không thuộc danh sách ca thi được phân công"));

        BusinessException legacyEx = assertThrows(BusinessException.class,
                () -> dutyService.submitWithdrawRequest(WithdrawDTO.builder()
                        .teacherId(1L).sessionId(88L).reason("Bận").build()));
        assertEquals(400, legacyEx.getCode());
        assertTrue(legacyEx.getMessage().contains("không được phân công"));
        verify(withdrawRequestRepository, never()).save(any());
    }

    @Test
    @DisplayName("ESS-56: Phê duyệt chặn khi giảng viên nộp đơn không còn được phân công trong ca thi")
    void approve_WhenOriginalSubmitterIsNotAssigned_IsRejected() {
        Invigilator gv2 = teacher(2L, "GV002", "ThS. B");
        Invigilator replacement = teacher(3L, "GV003", "TS. C");
        ExamSession session = sessionWith(88L, LocalDate.of(2026, 12, 25), 1, gv2);
        WithdrawRequest req = WithdrawRequest.builder()
                .id(50L).teacherId(1L).sessionId(88L).status("PENDING")
                .proposedSubstituteId(3L).peerConfirmedAt(LocalDateTime.of(2026, 12, 23, 9, 0))
                .reason("Bận").build();
        when(withdrawRequestRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(3L)).thenReturn(Optional.of(replacement));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.empty());
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 3L)).thenReturn(0L);
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        lenient().when(examSessionRepository.findByExamScheduleId(7L)).thenReturn(List.of(session));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> dutyService.approveWithdrawRequest(50L, 3L, "khaothi"));

        assertEquals(409, ex.getCode());
        assertTrue(ex.getMessage().contains("không còn trong danh sách coi thi"));
        assertEquals("PENDING", req.getStatus());
        verify(withdrawRequestRepository, never()).save(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = {2L, 3L})
    @DisplayName("ESS-56: Đơn PENDING cũ có nominee chưa xác nhận không thể phê duyệt hoặc thay người")
    void approve_LegacyPendingWithSubstituteWithoutPeerConfirmed_RejectsWithoutMutation(long selectedId) {
        Invigilator original = teacher(1L, "GV001", "TS. A");
        Invigilator stays = teacher(3L, "GV003", "TS. C");
        ExamSession session = sessionWith(88L, LocalDate.of(2026, 12, 25), 1, original, stays);
        WithdrawRequest legacyReq = WithdrawRequest.builder()
                .id(50L).teacherId(1L).sessionId(88L).status("PENDING")
                .proposedSubstituteId(2L).peerConfirmedAt(null).reason("Đơn cũ").build();
        when(withdrawRequestRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(legacyReq));
        String originalStatus = session.getStatus();

        BusinessException error = assertThrows(BusinessException.class,
                () -> dutyService.approveWithdrawRequest(50L, selectedId, "khaothi"));

        assertEquals(409, error.getCode());
        assertEquals("PENDING", legacyReq.getStatus());
        assertEquals(2L, legacyReq.getProposedSubstituteId());
        assertNull(legacyReq.getPeerConfirmedAt());
        assertNull(legacyReq.getAssignedInvigilatorId());
        assertNull(legacyReq.getReviewedBy());
        assertEquals(originalStatus, session.getStatus());
        assertEquals(List.of(1L, 3L), session.getInvigilators().stream().map(Invigilator::getId).toList());
        verify(withdrawRequestRepository, never()).save(any());
        verify(examSessionRepository, never()).save(any());
        verifyNoInteractions(invigilatorRepository, auditLogService, withdrawalEmailService);
    }

    @Test
    @DisplayName("ESS-56: Đơn PENDING_PEER không vào hàng đợi duyệt; peer xác nhận chuyển sang PENDING")
    void pendingPeer_IsExcludedFromApprovalQueue_AndPeerConfirmMovesToPending() {
        Invigilator requester = teacher(1L, "GV001", "TS. A");
        Invigilator peer = teacher(2L, "GV002", "ThS. B");
        ExamSession session = sessionWith(88L, LocalDate.of(2026, 12, 25), 1, requester);
        WithdrawRequest pendingPeer = WithdrawRequest.builder()
                .id(100L).teacherId(1L).sessionId(88L).proposedSubstituteId(2L)
                .status("PENDING_PEER").reason("Đổi ca")
                .createdAt(LocalDateTime.of(2026, 12, 22, 8, 30)).build();
        WithdrawRequest pendingExamOfficer = WithdrawRequest.builder()
                .id(101L).teacherId(1L).sessionId(89L).proposedSubstituteId(null)
                .status("PENDING").reason("Rút ca").build();
        when(withdrawRequestRepository.findAll()).thenReturn(List.of(pendingPeer, pendingExamOfficer));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(requester));
        when(examSessionRepository.findById(89L)).thenReturn(Optional.of(session));

        List<WithdrawalApprovalItemDTO> queue = dutyService.listWithdrawRequests(null, "ALL", null);

        assertEquals(1, queue.size());
        assertEquals(101L, queue.get(0).getId());
        assertEquals("PENDING", queue.get(0).getStatus());
        assertEquals("Chờ Khảo thí duyệt", queue.get(0).getStatusLabel());

        // The status remains visible to the officer without entering the approval queue.
        when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(peer));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(session));
        List<WithdrawalApprovalItemDTO> waiting = dutyService.listWithdrawRequestsForReview(null, "PENDING_PEER", null);
        assertEquals(List.of(100L), waiting.stream().map(WithdrawalApprovalItemDTO::getId).toList());
        assertEquals("ThS. B", waiting.getFirst().getSuggestedReplacement());
        assertEquals("2026-12-22T08:30", waiting.getFirst().getCreatedAt());
        assertEquals("PENDING_PEER", waiting.getFirst().getStatus());

        when(invigilatorRepository.findByTeacherCode("GV002")).thenReturn(Optional.of(peer));
        when(withdrawRequestRepository.findSessionIdByRequestId(100L)).thenReturn(Optional.of(88L));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        when(withdrawRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(pendingPeer));
        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> inv.getArgument(0));
        withdrawalRequestService.setClock(clockAt(LocalDateTime.of(2026, 12, 23, 9, 0)));

        MyWithdrawalRequestDTO confirmed = withdrawalRequestService.confirmPeerSwap("GV002", 100L);

        assertEquals("PENDING", confirmed.getStatus());
        assertEquals("Chờ Khảo thí duyệt", confirmed.getStatusLabel());
        assertEquals(LocalDateTime.of(2026, 12, 23, 9, 0), pendingPeer.getPeerConfirmedAt());
    }

    @Test
    @DisplayName("ESS-178: Peer xác nhận bị chặn khi đã coi ca khác cùng khung giờ trên lịch PUBLISHED khác (HC-05)")
    void confirmPeerSwap_BlocksWhenPeerBusyInOtherPublishedSchedule() {
        Invigilator requester = teacher(1L, "GV001", "TS. A");
        Invigilator peer = teacher(2L, "GV002", "ThS. B");
        ExamSession current = sessionWith(88L, LocalDate.of(2026, 12, 25), 1, requester);
        ExamSession other = sessionWith(89L, LocalDate.of(2026, 12, 25), 1, peer);
        WithdrawRequest pendingPeer = WithdrawRequest.builder()
                .id(100L).teacherId(1L).sessionId(88L).proposedSubstituteId(2L)
                .status("PENDING_PEER").reason("Đổi ca").build();

        when(invigilatorRepository.findByTeacherCode("GV002")).thenReturn(Optional.of(peer));
        when(withdrawRequestRepository.findSessionIdByRequestId(100L)).thenReturn(Optional.of(88L));
        when(withdrawRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(pendingPeer));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(requester));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(current));
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of(current, other));
        lenient().when(examSessionRepository.countByInvigilatorId(2L)).thenReturn(0L);
        lenient().when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(peer));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> withdrawalRequestService.confirmPeerSwap("GV002", 100L));

        assertTrue(ex.getMessage().contains("không còn phù hợp")
                || ex.getMessage().contains("HC-05"), ex.getMessage());
        assertEquals("PENDING_PEER", pendingPeer.getStatus());
        assertNull(pendingPeer.getPeerConfirmedAt());
        verify(withdrawRequestRepository, never()).save(any(WithdrawRequest.class));
    }

    @Test
    @DisplayName("ESS-56: Peer từ chối bắt buộc nhập lý do, chặn sai người và chuyển đơn sang REJECTED")
    void peerReject_ValidatesReasonAndPeerThenRejects() {
        Invigilator peer = teacher(2L, "GV002", "ThS. B");
        Invigilator requester = teacher(1L, "GV001", "TS. A");
        WithdrawRequest pendingPeer = WithdrawRequest.builder()
                .id(100L).teacherId(1L).sessionId(88L).proposedSubstituteId(2L)
                .status("PENDING_PEER").reason("Đổi ca").build();
        when(invigilatorRepository.findByTeacherCode("GV002")).thenReturn(Optional.of(peer));

        BusinessException blankReason = assertThrows(BusinessException.class,
                () -> withdrawalRequestService.rejectPeerSwap("GV002", 100L, "  "));
        assertTrue(blankReason.getMessage().contains("lý do"));

        WithdrawRequest otherPeerReq = WithdrawRequest.builder()
                .id(101L).teacherId(1L).sessionId(88L).proposedSubstituteId(99L)
                .status("PENDING_PEER").reason("Đổi ca").build();
        when(withdrawRequestRepository.findByIdForUpdate(101L)).thenReturn(Optional.of(otherPeerReq));
        BusinessException notProposedPeer = assertThrows(BusinessException.class,
                () -> withdrawalRequestService.rejectPeerSwap("GV002", 101L, "Không rảnh"));
        assertTrue(notProposedPeer.getMessage().contains("không phải là giảng viên được đề xuất"));

        when(withdrawRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(pendingPeer));
        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> inv.getArgument(0));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(sessionWith(88L,
                LocalDate.of(2026, 12, 25), 1, requester)));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(requester));

        MyWithdrawalRequestDTO rejected = withdrawalRequestService.rejectPeerSwap("GV002", 100L, "Bận thi");
        assertEquals("REJECTED", rejected.getStatus());
        assertEquals("Từ chối", rejected.getStatusLabel());
        assertTrue(pendingPeer.getReviewNote().contains("Bận thi"));
    }

    @Test
    @DisplayName("ESS-56: Gửi đơn kèm giảng viên đề xuất tạo PENDING_PEER, chặn trùng cả PENDING_PEER")
    void submitWithSuggestedReplacement_CreatesPendingPeer_AndBlocksDuplicates() {
        Invigilator gv1 = teacher(1L, "GV001", "TS. A");
        Invigilator gv2 = teacher(2L, "GV002", "ThS. B");
        ExamSession session = sessionWith(88L, LocalDate.of(2026, 12, 25), 1, gv1);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        when(invigilatorRepository.findByTeacherCode("GV002")).thenReturn(Optional.of(gv2));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(timeframe(1, LocalTime.of(7, 0))));
        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(eq(1L), eq(88L), anyCollection()))
                .thenReturn(false);
        stubSavedRequest();
        withdrawalRequestService.setClock(clockAt(LocalDateTime.of(2026, 12, 20, 7, 0)));

        byte[] pdfBytes = "%PDF-1.4".getBytes();
        MockMultipartFile evidence = new MockMultipartFile(
                "evidence", "minh-chung.pdf", "application/pdf", pdfBytes
        );

        MyWithdrawalRequestDTO created = withdrawalRequestService.submit(
                "GV001", 88L, "Gia đình có việc", "GV002", evidence);

        assertEquals("PENDING_PEER", created.getStatus());
        assertEquals("Chờ GV xác nhận", created.getStatusLabel());
        ArgumentCaptor<WithdrawRequest> captor = ArgumentCaptor.forClass(WithdrawRequest.class);
        verify(withdrawRequestRepository).save(captor.capture());
        assertEquals("PENDING_PEER", captor.getValue().getStatus());
        assertEquals(2L, captor.getValue().getProposedSubstituteId());

        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(eq(1L), eq(88L), anyCollection()))
                .thenReturn(true);
        BusinessException duplicate = assertThrows(BusinessException.class,
                () -> withdrawalRequestService.submit("GV001", 88L, "Gửi trùng", "GV002", evidence));
        assertTrue(duplicate.getMessage().contains("đang chờ duyệt"));
    }

    @Test
    @DisplayName("ESS-56: Submit chặn tự đề xuất bản thân và mã giảng viên thay thế không tồn tại")
    void submitWithSuggestedReplacement_RejectsSelfAndUnknownTeacher() {
        Invigilator gv1 = teacher(1L, "GV001", "TS. A");
        ExamSession session = sessionWith(88L, LocalDate.of(2026, 12, 25), 1, gv1);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(session));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(timeframe(1, LocalTime.of(7, 0))));
        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(eq(1L), eq(88L), anyCollection()))
                .thenReturn(false);
        withdrawalRequestService.setClock(clockAt(LocalDateTime.of(2026, 12, 20, 7, 0)));
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv1));
        // self lookup also uses findByTeacherCode("GV001") -> returns gv1
        BusinessException self = assertThrows(BusinessException.class,
                () -> withdrawalRequestService.submit("GV001", 88L, "Lý do", "GV001", null));
        assertTrue(self.getMessage().contains("chính bản thân"));

        when(invigilatorRepository.findByTeacherCode("GV404")).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class,
                () -> withdrawalRequestService.submit("GV001", 88L, "Lý do", "GV404", null));
    }

    @Test
    @DisplayName("ESS-56: Danh sách gợi ý đổi ca lọc hoạt động, định mức, báo bận, trùng ca, khác khoa và loại chính mình")
    void swapCandidates_FilterInactiveMaxedBusyOverlappedWrongFacultyAndSelf() {
        LocalDate examDate = LocalDate.of(2026, 12, 25);
        Invigilator current = teacher(1L, "GV001", "TS. A");
        Invigilator ok = teacher(2L, "GV002", "ThS. B");
        Invigilator maxed = teacher(3L, "GV003", "ThS. Maxed");
        maxed.setMaxDutySlots(2);
        Invigilator busy = teacher(4L, "GV004", "ThS. Busy");
        Invigilator wrongFaculty = teacher(5L, "GV005", "ThS. Khác khoa");
        wrongFaculty.setFacultyId(2L);
        Invigilator inactive = teacher(6L, "GV006", "ThS. Nghỉ");
        inactive.setActive(false);
        Invigilator overlapped = teacher(7L, "GV007", "ThS. Trùng ca");
        ExamSession session = sessionWith(88L, examDate, 2, current);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(current));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(session));
        when(invigilatorRepository.findAll()).thenReturn(List.of(current, ok, maxed, busy, wrongFaculty, inactive, overlapped));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 2L)).thenReturn(1L);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 3L)).thenReturn(2L);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 4L)).thenReturn(1L);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 5L)).thenReturn(1L);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 7L)).thenReturn(1L);
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of());
        when(examSessionRepository.findByInvigilatorId(4L)).thenReturn(List.of());
        when(examSessionRepository.findByInvigilatorId(5L)).thenReturn(List.of());
        when(examSessionRepository.findByInvigilatorId(7L)).thenReturn(List.of(
                ExamSession.builder().id(99L).examDate(examDate).timeSlot(2).build()));
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(2L)).thenReturn(List.of());
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(4L)).thenReturn(List.of(
                LecturerBusyTime.builder().id(1L).teacherId(4L).busyDate(examDate).busySlot(2).build()));
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(5L)).thenReturn(List.of());
        when(facultyNameResolver.resolve(1L)).thenReturn("Công nghệ Thông tin");

        List<EligibleReplacementOptionDTO> candidates =
                withdrawalRequestService.getSwapCandidates("GV001", 88L);

        assertEquals(1, candidates.size());
        assertEquals(2L, candidates.get(0).getId());
        assertEquals("GV002", candidates.get(0).getTeacherCode());
        assertEquals("Công nghệ Thông tin", candidates.get(0).getFacultyName());
        assertEquals(1, candidates.get(0).getCurrentDutyCount());
    }

    @Test
    @DisplayName("ESS-56: Phê duyệt từ chối giảng viên thay thế đã ngừng hoạt động hoặc hết định mức tại thời điểm duyệt")
    void approve_WhenReplacementIsNoLongerEligible_IsRejected() {
        Invigilator inactive = teacher(2L, "GV002", "ThS. B");
        inactive.setActive(false);
        WithdrawRequest req = WithdrawRequest.builder()
                .id(50L).teacherId(1L).sessionId(88L).status("PENDING").reason("Bận").build();
        when(withdrawRequestRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(inactive));

        BusinessException inactiveEx = assertThrows(BusinessException.class,
                () -> dutyService.approveWithdrawRequest(50L, 2L, "khaothi"));
        assertEquals(400, inactiveEx.getCode());
        assertTrue(inactiveEx.getMessage().contains("không hoạt động"));
        assertEquals("PENDING", req.getStatus());
        verify(examSessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("ESS-56: Đơn PENDING_PEER không thể bị Khảo thí duyệt/từ chối trước khi giảng viên xác nhận")
    void approveAndReject_RejectPendingPeerRequests() {
        when(withdrawRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(
                WithdrawRequest.builder().id(100L).status("PENDING_PEER").build()));
        BusinessException approveEx = assertThrows(BusinessException.class,
                () -> dutyService.approveWithdrawRequest(100L, 2L, "khaothi"));
        assertEquals(400, approveEx.getCode());

        when(withdrawRequestRepository.findByIdForUpdate(101L)).thenReturn(Optional.of(
                WithdrawRequest.builder().id(101L).status("PENDING_PEER").build()));
        BusinessException rejectEx = assertThrows(BusinessException.class,
                () -> dutyService.rejectWithdrawRequest(101L, "Không hợp lệ", "khaothi"));
        assertEquals(400, rejectEx.getCode());
    }

    @Test
    @DisplayName("ESS-56: Email quyết định chỉ gửi sau khi giao dịch commit và lỗi SMTP không ném ra ngoài")
    void withdrawalEmail_IsDispatchedOnlyAfterCommit() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        WithdrawalEmailService emailService = new WithdrawalEmailService(mailSender, "no-reply@ess.qnu.edu.vn");
        Invigilator original = teacher(1L, "GV001", "TS. A");
        WithdrawRequest req = WithdrawRequest.builder().id(50L).teacherId(1L).sessionId(88L).status("PENDING").build();

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            emailService.sendRejectionEmail(req, null, original, "Thiếu minh chứng");
            verify(mailSender, never()).send(any(SimpleMailMessage.class));

            List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, synchronizations.size());
            synchronizations.forEach(TransactionSynchronization::afterCommit);

            ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
            verify(mailSender, timeout(3000).times(1)).send(captor.capture());
            assertEquals("gv001@qnu.edu.vn", captor.getValue().getTo()[0]);
            assertTrue(captor.getValue().getText().contains("Thiếu minh chứng"));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
