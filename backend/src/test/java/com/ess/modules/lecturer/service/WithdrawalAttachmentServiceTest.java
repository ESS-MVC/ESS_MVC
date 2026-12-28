package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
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
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WithdrawalAttachmentServiceTest {

    @TempDir Path uploadDir;

    @Mock private WithdrawRequestRepository withdrawRequestRepository;
    @Mock private InvigilatorRepository invigilatorRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    @Mock private ReplacementCandidateService replacementCandidateService;

    private WithdrawalAttachmentService newService() {
        WithdrawalEvidenceStorage storage = new WithdrawalEvidenceStorage();
        storage.setUploadDir(uploadDir.toString());
        return new WithdrawalAttachmentService(
                withdrawRequestRepository, invigilatorRepository, examSessionRepository,
                examTimeframeConfigRepository, replacementCandidateService, storage);
    }

    @Test
    void uploadStoresRelativePathAndCleansFileOnRollback() throws Exception {
        WithdrawRequest req = WithdrawRequest.builder().id(1L).teacherId(10L).sessionId(100L)
                .status("PENDING").build();
        when(withdrawRequestRepository.findStatusById(1L)).thenReturn(Optional.of(req.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(req));
        when(withdrawRequestRepository.save(req)).thenAnswer(inv -> {
            throw new IllegalStateException("db down");
        });

        WithdrawalAttachmentService service = newService();
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThrows(IllegalStateException.class, () -> service.upload(
                    1L, "evidence.pdf", "%PDF-1.4\n%test\n".getBytes(), "teacher", true));

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(synchronization -> synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertFalse(req.getAttachmentPath().startsWith("/"));
        assertTrue(req.getAttachmentPath().startsWith("withdraw-attachments/"));
        try (var files = Files.walk(uploadDir)) {
            assertTrue(files.filter(java.nio.file.Files::isRegularFile).findAny().isEmpty(), "File phải bị xóa khi transaction rollback");
        }
    }

    @Test
    void loadResolvesOnlyAuthorizedRegularFilesAndIgnoresStoredMimeClaim() throws Exception {
        WithdrawalAttachmentService service = newService();
        WithdrawRequest request = WithdrawRequest.builder().id(3L).teacherId(10L)
                .attachmentPath("evidence.bin").attachmentMimeType("application/pdf").build();
        when(withdrawRequestRepository.findById(3L)).thenReturn(Optional.of(request));
        byte[] unknown = "Plain file".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        Files.write(uploadDir.resolve("evidence.bin"), unknown);

        var loaded = service.load(3L, "officer", true);
        assertArrayEquals(unknown, loaded.bytes());
        assertEquals("application/octet-stream", loaded.mimeType());
        assertEquals("evidence.bin", loaded.fileName());

        request.setAttachmentPath(uploadDir.resolve("..").resolve("other-store.bin").normalize().toString());
        assertThrows(ResourceNotFoundException.class, () -> service.load(3L, "officer", true));
        request.setAttachmentPath("evidence.bin");
        Files.write(uploadDir.resolve("evidence.bin"), new byte[(int) WithdrawalAttachmentService.MAX_ATTACHMENT_BYTES + 1]);
        var oversized = assertThrows(BusinessException.class, () -> service.load(3L, "officer", true));
        assertEquals(413, oversized.getCode());
    }

    @Test
    void uploadRejectsOriginalFilenameLongerThan255() {
        WithdrawalAttachmentService service = newService();
        WithdrawRequest req = WithdrawRequest.builder().id(2L).teacherId(10L).sessionId(100L)
                .status("PENDING").build();
        when(withdrawRequestRepository.findStatusById(2L)).thenReturn(Optional.of(req.getStatus()));
        when(withdrawRequestRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(req));

        String longName = "a".repeat(255) + ".pdf";
        BusinessException ex = assertThrows(BusinessException.class, () -> service.upload(
                2L, longName, "%PDF-1.4\n%test\n".getBytes(), "teacher", true));
        assertEquals(400, ex.getCode());
    }
}
