package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WithdrawalAttachmentCurrentStateRegressionTest {

    private static final long REQUEST_ID = 10L;
    private static final long SESSION_ID = 20L;
    private static final long OWNER_ID = 30L;
    private static final String ACTOR = "QA_OWNER";
    private static final byte[] FIXTURE_PDF = "%PDF-1.4\n%synthetic proof\n".getBytes(StandardCharsets.US_ASCII);
    private static final LocalDateTime CONFIRMED_AT = LocalDateTime.of(2026, 12, 21, 19, 0);

    @TempDir Path scratch;

    private final WithdrawRequestRepository requests = mock(WithdrawRequestRepository.class);
    private final InvigilatorRepository invigilators = mock(InvigilatorRepository.class);
    private final ExamSessionRepository sessions = mock(ExamSessionRepository.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private WithdrawalAttachmentService service;

    @BeforeEach
    void setUp() {
        WithdrawalEvidenceStorage storage = new WithdrawalEvidenceStorage();
        storage.setUploadDir(scratch.toString());
        service = new WithdrawalAttachmentService(requests, invigilators, sessions,
                mock(ExamTimeframeConfigRepository.class), mock(ReplacementCandidateService.class), storage);
        ReflectionTestUtils.setField(service, "entityManager", entityManager);
        when(invigilators.findById(OWNER_ID)).thenReturn(Optional.of(
                Invigilator.builder().id(OWNER_ID).teacherCode(ACTOR).build()));
    }

    @Test
    void peerConfirmationThatWonTheRaceIsNotLostWhenUploadChangesMetadata() {
        WithdrawRequest request = managedInitially("PENDING_PEER");
        confirmBeforeLockRefresh(request);

        var result = service.upload(REQUEST_ID, "proof.pdf", FIXTURE_PDF, ACTOR, false);

        assertEquals("PENDING", request.getStatus());
        assertEquals(CONFIRMED_AT, request.getPeerConfirmedAt());
        assertEquals("proof.pdf", request.getAttachmentName());
        assertEquals("application/pdf", result.get("mimeType"));
        assertTrue(Files.exists(scratch.resolve(request.getAttachmentPath())));
        var order = inOrder(requests, entityManager, invigilators);
        order.verify(requests).findStatusById(REQUEST_ID);
        order.verify(requests).findByIdForUpdate(REQUEST_ID);
        order.verify(entityManager).refresh(request, LockModeType.PESSIMISTIC_WRITE);
        order.verify(invigilators).findById(OWNER_ID);
        order.verify(requests).save(request);
        verify(requests, never()).findById(REQUEST_ID);
        verifyNoInteractions(sessions);
    }

    @Test
    void terminalRequestReturnedFromLockRefreshStillRejectsUploadWith409AndNoWrites() throws Exception {
        WithdrawRequest request = managedInitially("PENDING");
        doAnswer(call -> {
            request.setStatus("APPROVED");
            return null;
        }).when(entityManager).refresh(request, LockModeType.PESSIMISTIC_WRITE);

        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.upload(REQUEST_ID, "proof.pdf", FIXTURE_PDF, ACTOR, false)).getCode());
        assertEquals("APPROVED", request.getStatus());
        assertNull(request.getAttachmentPath());
        verify(requests, never()).save(any());
        try (var paths = Files.walk(scratch)) {
            assertTrue(paths.noneMatch(Files::isRegularFile));
        }
    }

    @Test
    void draftRoutingKeepsSessionThenRequestLockWithoutDowngradingCurrentStatus() {
        WithdrawRequest request = managedInitially("DRAFT");
        when(sessions.findByIdForUpdate(SESSION_ID)).thenReturn(Optional.of(ExamSession.builder().id(SESSION_ID).build()));
        confirmBeforeLockRefresh(request);

        service.upload(REQUEST_ID, "draft-routed.pdf", FIXTURE_PDF, ACTOR, false);

        assertEquals("PENDING", request.getStatus());
        assertEquals(CONFIRMED_AT, request.getPeerConfirmedAt());
        var order = inOrder(requests, sessions, entityManager);
        order.verify(requests).findStatusById(REQUEST_ID);
        order.verify(requests).findSessionIdByRequestId(REQUEST_ID);
        order.verify(sessions).findByIdForUpdate(SESSION_ID);
        order.verify(requests).findByIdForUpdate(REQUEST_ID);
        order.verify(entityManager).refresh(request, LockModeType.PESSIMISTIC_WRITE);
        order.verify(requests).save(request);
        verify(requests, never()).findById(REQUEST_ID);
        verify(sessions, never()).findById(SESSION_ID);
    }

    @Test
    void aRunningTransactionWithoutPersistenceContextFailsBeforeWrites() {
        managedInitially("PENDING_PEER");
        ReflectionTestUtils.setField(service, "entityManager", null);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThrows(IllegalStateException.class,
                    () -> service.upload(REQUEST_ID, "proof.pdf", FIXTURE_PDF, ACTOR, false));
            verify(requests, never()).save(any());
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }

    private WithdrawRequest managedInitially(String current) {
        WithdrawRequest request = WithdrawRequest.builder().id(REQUEST_ID).sessionId(SESSION_ID)
                .teacherId(OWNER_ID).proposedSubstituteId(40L).status(current).build();
        // A locking query may return an entity already managed by an outer transaction.
        when(requests.findStatusById(REQUEST_ID)).thenReturn(Optional.of(current));
        if ("DRAFT".equals(current)) {
            when(requests.findSessionIdByRequestId(REQUEST_ID)).thenReturn(Optional.of(SESSION_ID));
        }
        when(requests.findByIdForUpdate(REQUEST_ID)).thenReturn(Optional.of(request));
        return request;
    }

    private void confirmBeforeLockRefresh(WithdrawRequest request) {
        doAnswer(call -> {
            request.setStatus("PENDING");
            request.setPeerConfirmedAt(CONFIRMED_AT);
            return null;
        }).when(entityManager).refresh(request, LockModeType.PESSIMISTIC_WRITE);
    }

    @Test
    void oldTwoProctorGeneralDraftCannotAdvanceWhenUploadingEvidence() throws Exception {
        WithdrawRequest request = managedInitially("DRAFT");
        var first = Invigilator.builder().id(OWNER_ID).teacherCode(ACTOR).build();
        var second = Invigilator.builder().id(41L).teacherCode("QA_SECOND").build();
        var general = com.ess.modules.student.entity.Subject.builder().isGeneral(true).examFormat("MULTIPLE_CHOICE").build();
        var session = ExamSession.builder().id(SESSION_ID).subject(general)
                .invigilators(java.util.List.of(first, second)).build();
        when(sessions.findByIdForUpdate(SESSION_ID)).thenReturn(Optional.of(session));

        var ex = assertThrows(BusinessException.class,
                () -> service.upload(REQUEST_ID, "proof.pdf", FIXTURE_PDF, ACTOR, false));

        assertEquals(409, ex.getCode());
        assertTrue(ex.getMessage().contains("cán bộ khảo thí"));
        assertEquals("DRAFT", request.getStatus());
        assertNull(request.getAttachmentPath());
        verify(requests, never()).save(any());
        try (var paths = Files.walk(scratch)) {
            assertTrue(paths.noneMatch(Files::isRegularFile));
        }
    }
}
