package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.WithdrawalApprovalItemDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * ESS-58 Tests: Email thông báo tự động (Approve -> 2 GV, Reject -> 1 GV, SMTP lỗi không rollback DB),
 * Upload/Preview tệp minh chứng (PDF/PNG/JPG magic bytes, quá 5MB, sai MIME, path traversal) và lọc theo academicTerm.
 */
@ExtendWith(MockitoExtension.class)
class WithdrawalEmailAndAttachmentTest {

    @Mock private InvigilatorRepository invigilatorRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private WithdrawRequestRepository withdrawRequestRepository;
    @Mock private LecturerBusyTimeRepository lecturerBusyTimeRepository;
    @Mock private LifecycleSuccessAuditWriter auditLogService;
    @Mock private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    @Mock private JavaMailSender mailSender;

    @TempDir
    Path tempUploadDir;

    private InvigilatorDutyService service;
    private WithdrawalEmailService emailService;

    @BeforeEach
    void setUp() {
        emailService = new WithdrawalEmailService(mailSender, "no-reply@ess.qnu.edu.vn");

        service = WithdrawalServiceTestFixture.dutyService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                lecturerBusyTimeRepository, examTimeframeConfigRepository, null,
                auditLogService, emailService,
                mock(TeacherDutyPortalService.class), mock(TeacherDutyExportPortalService.class),
                tempUploadDir.toString());
        // Synthetic approval sessions in this class use December 2026 exam dates.
        ((WithdrawalApprovalService) org.springframework.test.util.ReflectionTestUtils.getField(
                service, "withdrawalApprovalService")).setClock(clockAt(LocalDateTime.of(2026, 12, 20, 7, 0)));
    }

    private Clock clockAt(LocalDateTime dateTime) {
        return Clock.fixed(dateTime.atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault());
    }

    private ExamTimeframeConfig timeframeOne() {
        ExamSlotConfig slotConfig = ExamSlotConfig.builder()
                .slotNumber(1)
                .label("Ca 1")
                .startTime(LocalTime.of(13, 30))
                .durationMinutes(90)
                .build();
        return ExamTimeframeConfig.builder()
                .id(1L)
                .startDate(LocalDate.of(2026, 12, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .requiredSlots(1)
                .slots(new ArrayList<>(List.of(slotConfig)))
                .build();
    }

    private ExamSession draftSession(long sessionId, Invigilator original) {
        ExamSchedule schedule = ExamSchedule.builder()
                .id(1L)
                .academicTerm("HK1_2026")
                .status("PUBLISHED")
                .startDate(LocalDate.of(2026, 12, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .build();
        return ExamSession.builder()
                .id(sessionId)
                .examSchedule(schedule)
                .examDate(LocalDate.of(2026, 12, 25))
                .timeSlot(1)
                .durationMinutes(90)
                .status("SCHEDULED")
                .subject(WithdrawalServiceTestFixture.writtenSubject("MULTIPLE_CHOICE"))
                .invigilators(new ArrayList<>(List.of(original)))
                .build();
    }

    @Test
    @DisplayName("ESS-58 Email: Approve gửi email xác nhận cho cả 2 giảng viên (GV gốc và GV thay thế)")
    void approveSendsEmailToBothInvigilators() {
        ExamSchedule sched = ExamSchedule.builder().id(1L).academicTerm("HK1_2026").build();
        Invigilator orig = Invigilator.builder().id(1L).facultyId(1L).departmentId(10L).fullName("Nguyễn Văn A").email("gva@qnu.edu.vn").maxDutySlots(8).isActive(true).build();
        Invigilator rep = Invigilator.builder().id(2L).facultyId(1L).departmentId(20L).fullName("Trần Thị B").email("gvb@qnu.edu.vn").maxDutySlots(8).isActive(true).build();
        Invigilator stays = Invigilator.builder().id(3L).facultyId(1L).departmentId(30L).isActive(true).build();
        ExamSession session = ExamSession.builder().id(10L).examSchedule(sched).examDate(LocalDate.of(2026, 12, 31)).timeSlot(1).subject(Subject.builder().id(9900L).subjectCode("SYN-WITHDRAW").subjectName("Synthetic written exam").isGeneral(true).examFormat("ESSAY").faculty("CNTT").build()).room(com.ess.modules.room.entity.Room.builder().id(1L).roomType("STANDARD").capacity(60).isActive(true).build()).invigilators(new ArrayList<>(List.of(orig, stays))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(50L).teacherId(1L).sessionId(10L).status("PENDING").build();

        when(withdrawRequestRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(rep));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        when(examSessionRepository.findById(10L)).thenReturn(Optional.of(session));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(1L, 2L)).thenReturn(1L);
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        lenient().when(examSessionRepository.findByExamScheduleId(1L)).thenReturn(List.of(session));

        service.approveWithdrawRequest(50L, 2L, "khaothi");
        assertEquals(List.of(3L, 2L), session.getInvigilators().stream().map(Invigilator::getId).toList());

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, times(2)).send(captor.capture());
        List<String> recipients = captor.getAllValues().stream()
                .map(m -> m.getTo()[0])
                .toList();
        assertTrue(recipients.contains("gva@qnu.edu.vn"));
        assertTrue(recipients.contains("gvb@qnu.edu.vn"));
    }

    @Test
    @DisplayName("ESS-58 Email: Reject gửi email phản hồi kèm lý do từ chối cho GV gửi đơn")
    void rejectSendsEmailWithReasonToRequester() {
        Invigilator orig = Invigilator.builder().id(1L).fullName("Nguyễn Văn A").email("gva@qnu.edu.vn").build();
        WithdrawRequest req = WithdrawRequest.builder().id(51L).teacherId(1L).sessionId(10L).status("PENDING").build();

        when(withdrawRequestRepository.findByIdForUpdate(51L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        when(examSessionRepository.findById(10L)).thenReturn(Optional.empty());

        service.rejectWithdrawRequest(51L, "Không đủ minh chứng hợp lệ", "khaothi");

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, times(1)).send(captor.capture());
        assertEquals("gva@qnu.edu.vn", captor.getValue().getTo()[0]);
        assertTrue(captor.getValue().getText().contains("Không đủ minh chứng hợp lệ"));
    }

    @Test
    @DisplayName("ESS-58 Email: Lỗi SMTP KHÔNG làm rollback giao dịch hoán đổi ACID")
    void smtpFailureDoesNotRollbackSwapTransaction() {
        ExamSchedule sched = ExamSchedule.builder().id(1L).academicTerm("HK1_2026").build();
        Invigilator orig = Invigilator.builder().id(1L).facultyId(1L).departmentId(10L).fullName("GV A").email("gva@qnu.edu.vn").maxDutySlots(8).isActive(true).build();
        Invigilator rep = Invigilator.builder().id(2L).facultyId(1L).departmentId(20L).fullName("GV B").email("gvb@qnu.edu.vn").maxDutySlots(8).isActive(true).build();
        Invigilator stays = Invigilator.builder().id(3L).facultyId(1L).departmentId(30L).isActive(true).build();
        ExamSession session = ExamSession.builder().id(10L).examSchedule(sched).examDate(LocalDate.of(2026, 12, 31)).timeSlot(1).subject(Subject.builder().id(9900L).subjectCode("SYN-WITHDRAW").subjectName("Synthetic written exam").isGeneral(true).examFormat("ESSAY").faculty("CNTT").build()).room(com.ess.modules.room.entity.Room.builder().id(1L).roomType("STANDARD").capacity(60).isActive(true).build()).invigilators(new ArrayList<>(List.of(orig, stays))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(52L).teacherId(1L).sessionId(10L).status("PENDING").build();

        when(withdrawRequestRepository.findByIdForUpdate(52L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(rep));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        when(examSessionRepository.findById(10L)).thenReturn(Optional.of(session));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(1L, 2L)).thenReturn(1L);
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        lenient().when(examSessionRepository.findByExamScheduleId(1L)).thenReturn(List.of(session));
        doThrow(new MailSendException("SMTP connection refused")).when(mailSender).send(any(SimpleMailMessage.class));

        assertDoesNotThrow(() -> service.approveWithdrawRequest(52L, 2L, "khaothi"));
        assertEquals("APPROVED", req.getStatus());
        assertEquals("ADJUSTED", session.getStatus());
        assertEquals(List.of(3L, 2L), session.getInvigilators().stream().map(Invigilator::getId).toList());
    }

    @Test
    @DisplayName("ESS-58 Attachment: Upload PDF/PNG/JPG hợp lệ & preview trả đúng nội dung và MIME thật")
    void uploadAndPreviewValidPdfPngJpg() {
        WithdrawRequest req = WithdrawRequest.builder().id(60L).teacherId(1L).sessionId(10L).status("PENDING").build();
        when(withdrawRequestRepository.findStatusById(60L)).thenReturn(Optional.of(req.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(60L)).thenReturn(Optional.of(req));
        when(withdrawRequestRepository.findById(60L)).thenReturn(Optional.of(req));

        byte[] pdfBytes = "%PDF-1.4\n%Valid PDF Content".getBytes();
        Map<String, String> meta = service.uploadWithdrawAttachment(60L, "giay_xac_nhan.pdf", pdfBytes);
        assertEquals("application/pdf", meta.get("mimeType"));
        assertEquals("/api/v1/mvc/withdrawals/60/evidence", meta.get("evidenceUrl"));

        InvigilatorDutyService.AttachmentContent loaded = service.loadWithdrawAttachment(60L);
        assertEquals("application/pdf", loaded.mimeType());
        assertArrayEquals(pdfBytes, loaded.bytes());

        // PNG magic bytes
        byte[] pngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01};
        Map<String, String> pngMeta = service.uploadWithdrawAttachment(60L, "minh_chung.png", pngBytes);
        assertEquals("image/png", pngMeta.get("mimeType"));

        // JPEG magic bytes
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10};
        Map<String, String> jpgMeta = service.uploadWithdrawAttachment(60L, "minh_chung.jpg", jpgBytes);
        assertEquals("image/jpeg", jpgMeta.get("mimeType"));
    }

    @Test
    @DisplayName("ESS-56: Upload minh chứng cho đơn DRAFT không có người đề xuất -> chuyển PENDING")
    void uploadAttachmentPromotesDraftWithoutSubstituteToPending() {
        ExamSchedule sched = ExamSchedule.builder().id(1L).academicTerm("HK1_2026").build();
        Invigilator orig = Invigilator.builder().id(1L).fullName("GV Gốc").maxDutySlots(8).isActive(true).build();
        ExamSession session = ExamSession.builder().id(10L).examSchedule(sched)
                .examDate(LocalDate.of(2027, 12, 20)).timeSlot(1)
                .subject(WithdrawalServiceTestFixture.writtenSubject("MULTIPLE_CHOICE"))
                .invigilators(new ArrayList<>(List.of(orig))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(61L).teacherId(1L).sessionId(10L).status("DRAFT").build();
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        when(withdrawRequestRepository.findSessionIdByRequestId(61L)).thenReturn(Optional.of(10L));
        when(examSessionRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(session));
        when(withdrawRequestRepository.findStatusById(61L)).thenReturn(Optional.of(req.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(61L)).thenReturn(Optional.of(req));

        byte[] pdfBytes = "%PDF-1.4\n%Valid PDF Content".getBytes();
        service.uploadWithdrawAttachment(61L, "giay_xac_nhan.pdf", pdfBytes);

        assertEquals("PENDING", req.getStatus());
        verify(withdrawRequestRepository).save(req);
    }

    @Test
    @DisplayName("ESS-56: Upload minh chứng cho đơn DRAFT có người đề xuất -> chuyển PENDING_PEER")
    void uploadAttachmentPromotesDraftWithSubstituteToPendingPeer() {
        ExamSchedule sched = ExamSchedule.builder().id(1L).academicTerm("HK1_2026").build();
        Invigilator orig = Invigilator.builder().id(1L).facultyId(1L).fullName("GV Gốc").maxDutySlots(8).isActive(true).build();
        Invigilator sub = Invigilator.builder().id(2L).facultyId(1L).fullName("GV Thay").maxDutySlots(8).isActive(true).build();
        ExamSession session = ExamSession.builder().id(10L).examSchedule(sched)
                .examDate(LocalDate.of(2027, 12, 20)).timeSlot(1)
                .subject(Subject.builder().id(9900L).subjectCode("SYN-WITHDRAW").subjectName("Synthetic written exam").isGeneral(true).examFormat("MULTIPLE_CHOICE").faculty("CNTT").build())
                .invigilators(new ArrayList<>(List.of(orig))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(62L).teacherId(1L).sessionId(10L)
                        .status("DRAFT").proposedSubstituteId(2L).build();
                when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
                when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(sub));
                when(withdrawRequestRepository.findSessionIdByRequestId(62L)).thenReturn(Optional.of(10L));
                when(examSessionRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(session));
                when(withdrawRequestRepository.findStatusById(62L)).thenReturn(Optional.of(req.getStatus()));
                when(withdrawRequestRepository.findByIdForUpdate(62L)).thenReturn(Optional.of(req));

        byte[] pngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01};
        service.uploadWithdrawAttachment(62L, "minh_chung.png", pngBytes);

        assertEquals("PENDING_PEER", req.getStatus());
        verify(withdrawRequestRepository).save(req);
    }

    @Test
    @DisplayName("ESS-178: Upload minh chứng không xoá xác nhận peer của đơn PENDING_PEER")
    void uploadAttachmentKeepsPendingPeerConfirmation() {
        WithdrawRequest req = WithdrawRequest.builder().id(60L).teacherId(1L).sessionId(10L)
                .status("PENDING_PEER").proposedSubstituteId(2L)
                .peerConfirmedAt(LocalDateTime.of(2026, 12, 19, 10, 0)).reason("Đổi ca").build();
        when(withdrawRequestRepository.findStatusById(60L)).thenReturn(Optional.of(req.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(60L)).thenReturn(Optional.of(req));
        when(withdrawRequestRepository.save(req)).thenReturn(req);

        byte[] pdfBytes = "%PDF-1.4\n%Valid PDF Content".getBytes();
        service.uploadWithdrawAttachment(60L, "giay_xac_nhan.pdf", pdfBytes);

        assertEquals("PENDING_PEER", req.getStatus());
        assertEquals(LocalDateTime.of(2026, 12, 19, 10, 0), req.getPeerConfirmedAt());
        verify(withdrawRequestRepository).save(req);
    }

    @Test
    @DisplayName("ESS-178: Upload minh chứng DRAFT bị chặn khi GV gốc không còn được phân công")
    void uploadAttachmentDraftBlocksWhenOriginalNotAssigned() {
        ExamSchedule sched = ExamSchedule.builder().id(1L).academicTerm("HK1_2026").build();
        Invigilator orig = Invigilator.builder().id(1L).fullName("GV Gốc").maxDutySlots(8).isActive(true).build();
        Invigilator other = Invigilator.builder().id(2L).fullName("GV Khác").maxDutySlots(8).isActive(true).build();
        ExamSession session = ExamSession.builder().id(10L).examSchedule(sched)
                .examDate(LocalDate.of(2027, 12, 20)).timeSlot(1)
                .invigilators(new ArrayList<>(List.of(other))).build();
        WithdrawRequest req = WithdrawRequest.builder().id(61L).teacherId(1L).sessionId(10L).status("DRAFT").build();
        when(withdrawRequestRepository.findStatusById(61L)).thenReturn(Optional.of(req.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(61L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(orig));
        when(withdrawRequestRepository.findSessionIdByRequestId(61L)).thenReturn(Optional.of(10L));
        when(examSessionRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(session));

        byte[] pdfBytes = "%PDF-1.4\n%Valid PDF Content".getBytes();
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.uploadWithdrawAttachment(61L, "giay_xac_nhan.pdf", pdfBytes));

        assertEquals(409, ex.getCode());
        assertEquals("DRAFT", req.getStatus());
        verify(withdrawRequestRepository, never()).save(any(WithdrawRequest.class));
    }

    @Test
    @DisplayName("ESS-56: Hoàn tất nháp không có người thay đúng 48h trước giờ ca được chuyển PENDING")
    void uploadDraftWithoutSubstitute_Exactly48h_IsPending() {
        Invigilator original = Invigilator.builder().id(1L).fullName("GV Gốc").maxDutySlots(8).isActive(true).build();
        ExamSession session = draftSession(10L, original);
        WithdrawRequest req = WithdrawRequest.builder().id(61L).teacherId(1L).sessionId(10L).status("DRAFT").build();
        when(withdrawRequestRepository.findStatusById(61L)).thenReturn(Optional.of(req.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(61L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(original));
        when(withdrawRequestRepository.findSessionIdByRequestId(61L)).thenReturn(Optional.of(10L));
        when(examSessionRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(session));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(timeframeOne()));
        service.setClock(clockAt(LocalDateTime.of(2026, 12, 23, 13, 30)));

        byte[] pdfBytes = "%PDF-1.4\n%Valid PDF Content".getBytes();
        service.uploadWithdrawAttachment(61L, "giay_xac_nhan.pdf", pdfBytes);

        assertEquals("PENDING", req.getStatus());
        verify(withdrawRequestRepository).save(req);
    }

    @Test
    @DisplayName("ESS-56: Hoàn tất nháp không có người thay còn 47h59 phải bị chặn")
    void uploadDraftWithoutSubstitute_47h59_IsRejected() {
        Invigilator original = Invigilator.builder().id(1L).fullName("GV Gốc").maxDutySlots(8).isActive(true).build();
        ExamSession session = draftSession(10L, original);
        WithdrawRequest req = WithdrawRequest.builder().id(61L).teacherId(1L).sessionId(10L).status("DRAFT").build();
        when(withdrawRequestRepository.findStatusById(61L)).thenReturn(Optional.of(req.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(61L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(original));
        when(withdrawRequestRepository.findSessionIdByRequestId(61L)).thenReturn(Optional.of(10L));
        when(examSessionRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(session));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(timeframeOne()));
        service.setClock(clockAt(LocalDateTime.of(2026, 12, 23, 13, 31)));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.uploadWithdrawAttachment(61L, "giay_xac_nhan.pdf",
                        "%PDF-1.4\n%Valid PDF Content".getBytes()));

        assertEquals(400, ex.getCode());
        assertTrue(ex.getMessage().contains("48 giờ"));
        assertEquals("DRAFT", req.getStatus());
        verify(withdrawRequestRepository, never()).save(any(WithdrawRequest.class));
    }

    @Test
    @DisplayName("ESS-56: Hoàn tất nháp có người thay đúng 48h trước giờ ca được chuyển PENDING_PEER")
    void uploadDraftWithSubstitute_Exactly48h_IsPendingPeer() {
        Invigilator original = Invigilator.builder().id(1L).facultyId(1L).fullName("GV Gốc").maxDutySlots(8).isActive(true).build();
        Invigilator substitute = Invigilator.builder().id(2L).facultyId(1L).fullName("GV Thay").maxDutySlots(8).isActive(true).build();
        ExamSession session = draftSession(10L, original);
        session.getSubject().setFaculty("CNTT");
        WithdrawRequest req = WithdrawRequest.builder().id(62L).teacherId(1L).sessionId(10L)
                .status("DRAFT").proposedSubstituteId(2L).build();
        when(withdrawRequestRepository.findStatusById(62L)).thenReturn(Optional.of(req.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(62L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(original));
        when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(substitute));
        when(withdrawRequestRepository.findSessionIdByRequestId(62L)).thenReturn(Optional.of(10L));
        when(examSessionRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(session));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(timeframeOne()));
        service.setClock(clockAt(LocalDateTime.of(2026, 12, 23, 13, 30)));

        byte[] pngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01};
        service.uploadWithdrawAttachment(62L, "minh_chung.png", pngBytes);

        assertEquals("PENDING_PEER", req.getStatus());
        verify(withdrawRequestRepository).save(req);
    }

    @Test
    @DisplayName("ESS-56: Hoàn tất nháp có người thay còn 47h59 phải bị chặn")
    void uploadDraftWithSubstitute_47h59_IsRejected() {
        Invigilator original = Invigilator.builder().id(1L).facultyId(1L).fullName("GV Gốc").maxDutySlots(8).isActive(true).build();
        Invigilator substitute = Invigilator.builder().id(2L).facultyId(1L).fullName("GV Thay").maxDutySlots(8).isActive(true).build();
        ExamSession session = draftSession(10L, original);
        session.getSubject().setFaculty("CNTT");
        WithdrawRequest req = WithdrawRequest.builder().id(62L).teacherId(1L).sessionId(10L)
                .status("DRAFT").proposedSubstituteId(2L).build();
        when(withdrawRequestRepository.findStatusById(62L)).thenReturn(Optional.of(req.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(62L)).thenReturn(Optional.of(req));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(original));
        when(invigilatorRepository.findById(2L)).thenReturn(Optional.of(substitute));
        when(withdrawRequestRepository.findSessionIdByRequestId(62L)).thenReturn(Optional.of(10L));
        when(examSessionRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(session));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(timeframeOne()));
        service.setClock(clockAt(LocalDateTime.of(2026, 12, 23, 13, 31)));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.uploadWithdrawAttachment(62L, "minh_chung.png",
                        new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01}));

        assertEquals(400, ex.getCode());
        assertTrue(ex.getMessage().contains("48 giờ"));
        assertEquals("DRAFT", req.getStatus());
        verify(withdrawRequestRepository, never()).save(any(WithdrawRequest.class));
    }

    @Test
    @DisplayName("ESS-58 Attachment: Chặn file giả mạo đuôi .pdf (sai magic bytes), quá 5MB và path traversal")
    void uploadRejectsFakeMimeOversizedAndPathTraversal() {
        WithdrawRequest req = WithdrawRequest.builder().id(61L).teacherId(1L).sessionId(10L).status("PENDING").build();
        when(withdrawRequestRepository.findStatusById(61L)).thenReturn(Optional.of(req.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(61L)).thenReturn(Optional.of(req));

        // 1. Fake extension (.pdf nhưng nội dung là text/script)
        BusinessException exMime = assertThrows(BusinessException.class,
                () -> service.uploadWithdrawAttachment(61L, "fake.pdf", "<script>alert(1)</script>".getBytes()));
        assertEquals(400, exMime.getCode());

        // 2. Oversized (> 5MB)
        byte[] huge = new byte[(int) InvigilatorDutyService.MAX_ATTACHMENT_BYTES + 10];
        huge[0] = 0x25; huge[1] = 0x50; huge[2] = 0x44; huge[3] = 0x46; huge[4] = 0x2D;
        BusinessException exSize = assertThrows(BusinessException.class,
                () -> service.uploadWithdrawAttachment(61L, "huge.pdf", huge));
        assertEquals(400, exSize.getCode());

        // 3. Path traversal in filename
        byte[] validPdf = "%PDF-1.4\nOK".getBytes();
        BusinessException exTrav = assertThrows(BusinessException.class,
                () -> service.uploadWithdrawAttachment(61L, "../../etc/passwd.pdf", validPdf));
        assertEquals(400, exTrav.getCode());
    }

    @Test
    @DisplayName("ESS-58 Filter: Lọc danh sách đơn theo đợt thi (academicTerm)")
    void listWithdrawRequestsFiltersByAcademicTerm() {
        ExamSchedule s1 = ExamSchedule.builder().id(1L).academicTerm("HK1_2026").build();
        ExamSchedule s2 = ExamSchedule.builder().id(2L).academicTerm("HK2_2026").build();
        Subject subj = Subject.builder().id(1L).subjectName("Giải tích").faculty("CNTT").build();
        ExamSession es1 = ExamSession.builder().id(10L).examSchedule(s1).subject(subj).examDate(LocalDate.of(2026, 12, 1)).timeSlot(1).build();
        ExamSession es2 = ExamSession.builder().id(20L).examSchedule(s2).subject(subj).examDate(LocalDate.of(2027, 5, 1)).timeSlot(1).build();
        WithdrawRequest w1 = WithdrawRequest.builder().id(1L).teacherId(1L).sessionId(10L).status("PENDING").reason("R1").build();
        WithdrawRequest w2 = WithdrawRequest.builder().id(2L).teacherId(1L).sessionId(20L).status("PENDING").reason("R2").build();

        when(withdrawRequestRepository.findAll()).thenReturn(List.of(w1, w2));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(Invigilator.builder().id(1L).fullName("GV 1").build()));
        when(examSessionRepository.findById(10L)).thenReturn(Optional.of(es1));
        when(examSessionRepository.findById(20L)).thenReturn(Optional.of(es2));

        List<WithdrawalApprovalItemDTO> filtered = service.listWithdrawRequests(null, "ALL", "HK2_2026");
        assertEquals(1, filtered.size());
        assertEquals("HK2_2026", filtered.get(0).getAcademicTerm());
    }

    @Test
    @DisplayName("ESS-58 Security IDOR: Chặn giảng viên khác upload hoặc xem tệp minh chứng của đồng nghiệp (403)")
    void attachmentEndpointsBlockOtherTeacherIdor() {
        WithdrawRequest reqOfTeacher4 = WithdrawRequest.builder()
                .id(77L)
                .teacherId(4L)
                .status("PENDING")
                .build();
        Invigilator owner = Invigilator.builder().id(4L).teacherCode("GV004").email("gv004@qnu.edu.vn").build();

        when(withdrawRequestRepository.findStatusById(77L)).thenReturn(Optional.of(reqOfTeacher4.getStatus()));

        when(withdrawRequestRepository.findByIdForUpdate(77L)).thenReturn(Optional.of(reqOfTeacher4));

        when(withdrawRequestRepository.findById(77L)).thenReturn(Optional.of(reqOfTeacher4));
        when(invigilatorRepository.findById(4L)).thenReturn(Optional.of(owner));

        byte[] validPdf = "%PDF-1.4\nOK".getBytes();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> service.uploadWithdrawAttachment(77L, "doc.pdf", validPdf, "GV001", false));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> service.loadWithdrawAttachment(77L, "GV001", false));
    }
}

