package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.WithdrawDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import org.mockito.ArgumentCaptor;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WithdrawalSubmissionServiceTest {

    @Mock private InvigilatorRepository invigilatorRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private WithdrawRequestRepository withdrawRequestRepository;
    @Mock private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    @Mock private LecturerBusyTimeRepository lecturerBusyTimeRepository;
    @Mock private ReplacementCandidateService replacementCandidateService;
    @Mock private WithdrawalEvidenceStorage evidenceStorage;

    @TempDir Path uploadDir;

    private WithdrawalSubmissionService newService() {
        WithdrawalSubmissionService service = new WithdrawalSubmissionService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                examTimeframeConfigRepository, lecturerBusyTimeRepository, evidenceStorage,
                replacementCandidateService);
        service.setClock(Clock.fixed(
                LocalDateTime.of(2026, 12, 1, 0, 0).atZone(ZoneId.systemDefault()).toInstant(),
                ZoneId.systemDefault()));
        return service;
    }

    @Test
    void submitLegacy_doesNotReplacePendingRequestWithDraft() {
        Invigilator invigilator = Invigilator.builder()
                .id(1L).teacherCode("GV001").fullName("Nguyễn Văn A").build();
        ExamSession session = ExamSession.builder()
                .id(10L)
                .examSchedule(ExamSchedule.builder().id(1L).build())
                .examDate(LocalDate.of(2027, 1, 10))
                .timeSlot(1)
                .subject(WithdrawalServiceTestFixture.writtenSubject("MULTIPLE_CHOICE"))
                .invigilators(List.of(invigilator))
                .build();
        WithdrawRequest pending = WithdrawRequest.builder()
                .id(99L).teacherId(1L).sessionId(10L).status("PENDING").build();
        WithdrawDTO request = new WithdrawDTO();
        request.setTeacherId(1L);
        request.setSessionId(10L);
        request.setReason("Xin đổi ca");

        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(invigilator));
        when(examSessionRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(session));
        // Giả lập trường hợp existsBy không thấy đơn do dữ liệu không nhất quán.
        lenient().when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(
                any(), any(), any())).thenReturn(false);
        lenient().when(withdrawRequestRepository.findByTeacherIdAndSessionIdOrderByCreatedAtDesc(1L, 10L))
                .thenReturn(List.of(pending));

        assertThrows(BusinessException.class, () -> newService().submitLegacy(request));
        verify(withdrawRequestRepository, never()).deleteByTeacherIdAndSessionIdAndStatus(any(), any(), any());
        verify(withdrawRequestRepository).findByTeacherIdAndSessionIdOrderByCreatedAtDesc(1L, 10L);
        verify(withdrawRequestRepository, never()).save(any());
    }


    @Test
    void evidenceRollbackCleanup_deletesUploadedFileOnRollback() throws Exception {
        WithdrawalEvidenceStorage storage = new WithdrawalEvidenceStorage();
        storage.setUploadDir(uploadDir.toString());
        Path file = uploadDir.resolve("withdrawals/evidence.pdf");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "pdf");

        WithdrawalSubmissionService service = new WithdrawalSubmissionService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                examTimeframeConfigRepository, lecturerBusyTimeRepository, storage,
                replacementCandidateService);

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.registerEvidenceRollbackCleanup("withdrawals/evidence.pdf");
            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(synchronization -> synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertFalse(Files.exists(file));
    }

    @Test
    void deleteEvidence_onlyRemovesFileInsideUploadRoot() throws Exception {
        WithdrawalEvidenceStorage storage = new WithdrawalEvidenceStorage();
        storage.setUploadDir(uploadDir.toString());
        Path file = uploadDir.resolve("withdrawals").resolve("evidence.pdf");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "pdf");

        storage.deleteEvidence("withdrawals/evidence.pdf");
        assertFalse(Files.exists(file));

        storage.deleteEvidence("../outside.pdf");
        assertFalse(Files.exists(uploadDir.getParent().resolve("outside.pdf")));
    }

    @Test
    void submitLegacy_updatesDraftAndKeepsAttachment() {
        Invigilator invigilator = Invigilator.builder()
                .id(1L).teacherCode("GV001").fullName("Nguyễn Văn A").build();
        ExamSession session = ExamSession.builder()
                .id(10L)
                .examSchedule(ExamSchedule.builder().id(1L).build())
                .examDate(LocalDate.of(2027, 1, 10))
                .timeSlot(1)
                .subject(WithdrawalServiceTestFixture.writtenSubject("MULTIPLE_CHOICE"))
                .invigilators(List.of(invigilator))
                .build();
        WithdrawRequest draft = WithdrawRequest.builder()
                .id(99L).teacherId(1L).sessionId(10L).status("DRAFT")
                .attachmentPath("withdrawals/old.pdf")
                .attachmentName("old.pdf")
                .build();
        WithdrawDTO request = new WithdrawDTO();
        request.setTeacherId(1L);
        request.setSessionId(10L);
        request.setReason("Cập nhật lý do");

        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(invigilator));
        when(examSessionRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(session));
        lenient().when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(
                any(), any(), any())).thenReturn(false);
        lenient().when(withdrawRequestRepository.findByTeacherIdAndSessionIdOrderByCreatedAtDesc(1L, 10L))
                .thenReturn(List.of(draft));

        newService().submitLegacy(request);

        ArgumentCaptor<WithdrawRequest> captor = ArgumentCaptor.forClass(WithdrawRequest.class);
        verify(withdrawRequestRepository).save(captor.capture());
        assertSame(draft, captor.getValue());
        assertEquals("Cập nhật lý do", captor.getValue().getReason());
        assertEquals("withdrawals/old.pdf", captor.getValue().getAttachmentPath());
        verify(withdrawRequestRepository, never()).deleteByTeacherIdAndSessionIdAndStatus(any(), any(), any());
    }

    @Test
    void legacyGeneralWrittenRoomBlocksBothNewRequestRoutesAndPreservesRoster() {
        Invigilator requester = Invigilator.builder().id(1L).teacherCode("GV001").build();
        Invigilator second = Invigilator.builder().id(2L).teacherCode("GV002").build();
        var original = com.ess.modules.student.entity.Subject.builder()
                .subjectCode("SYN-GENERAL").examFormat("MULTIPLE_CHOICE").isGeneral(true).build();
        ExamSession session = ExamSession.builder().id(10L).subject(original)
                .examDate(LocalDate.of(2027, 1, 10)).timeSlot(1)
                .invigilators(List.of(requester, second)).build();
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(requester));
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(requester));
        when(examSessionRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(session));
        WithdrawDTO json = new WithdrawDTO();
        json.setTeacherId(1L);
        json.setSessionId(10L);

        for (var error : List.of(
                assertThrows(BusinessException.class, () -> newService().submitLegacy(json)),
                assertThrows(BusinessException.class, () -> newService().submitPortal(
                        "GV001", 10L, "Lý do kiểm thử", null, null)))) {
            assertEquals(409, error.getCode());
            org.junit.jupiter.api.Assertions.assertTrue(error.getMessage().contains("cán bộ khảo thí"));
        }
        assertEquals(List.of(requester, second), session.getInvigilators());
        verify(withdrawRequestRepository, never()).save(any());
        verify(withdrawRequestRepository, never()).deleteByTeacherIdAndSessionIdAndStatus(any(), any(), any());
        verify(evidenceStorage, never()).savePortalEvidence(any());
    }
}
