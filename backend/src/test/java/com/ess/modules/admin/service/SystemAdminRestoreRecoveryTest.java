package com.ess.modules.admin.service;

import com.ess.common.exception.BusinessException;
import com.ess.config.JwtTokenProvider;
import com.ess.modules.auth.dto.LoginDTO;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.repository.AuthSessionRepository;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.LoginAttemptService;
import com.ess.config.MaintenanceModeFilter;
import com.ess.modules.admin.entity.SystemBackup;
import com.ess.modules.admin.repository.SystemBackupRepository;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.auth.service.AuthSessionRestoreGate;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.schedule.service.SolverRestoreCacheInvalidator;
import com.ess.modules.solver.optimizer.LocalSolverRestoreGate;
import com.ess.modules.student.service.StudentScheduleCache;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SystemAdminRestoreRecoveryTest {

    @TempDir
    Path scratch;
    private StubAdminService service;
    private Path source;
    private SystemBackupRepository catalog;
    private AuditLogService audit;
    private AuthSessionService authSessions;
    private AuthSessionRestoreGate.RestorePermit permit;
    private StudentScheduleCache studentCache;
    private SolverRestoreCacheInvalidator solverCaches;
    private LocalSolverRestoreGate restoreGate;

    @BeforeEach
    void setUp() throws IOException {
        source = Files.writeString(scratch.resolve("source.sql"), "-- synthetic source\nSELECT 1;\n");
        BackupSchemaFingerprintTest.attestFixture(source.toFile());
        service = new StubAdminService(scratch.toFile());
        restoreGate = new LocalSolverRestoreGate();
        service.setLocalSolverRestoreGate(restoreGate);
        authSessions = mock(AuthSessionService.class);
        permit = mock(AuthSessionRestoreGate.RestorePermit.class);
        when(authSessions.pauseIssuanceForRestore()).thenReturn(permit);
        service.setAuthSessionService(authSessions);
        studentCache = new StudentScheduleCache();
        studentCache.getOrCompute("synthetic-student|term-1", () -> List.of("before-restore"));
        service.setStudentScheduleCache(studentCache);
        solverCaches = mock(SolverRestoreCacheInvalidator.class);
        doAnswer(call -> {
            assertTrue(service.isMaintenanceMode(), "Eviction must run while service is still guarded");
            return null;
        }).when(solverCaches).evictAfterImport();
        service.setSolverRestoreCacheInvalidator(solverCaches);
        // Existence is checked by SystemAdminService; the process seam below never executes this file.
        Path clientPlaceholder = Files.createFile(scratch.resolve("test-mysql-client"));
        ReflectionTestUtils.setField(service, "mysqlClientPath", clientPlaceholder.toString());
        ReflectionTestUtils.setField(service, "datasourceUrl", "jdbc:mysql://127.0.0.1:1/ess_mock_restore");
        ReflectionTestUtils.setField(service, "configuredDbName", "ess_mock_restore");

        catalog = mock(SystemBackupRepository.class);
        when(catalog.findById(5L)).thenReturn(Optional.of(SystemBackup.builder().id(5L)
                .fileName(source.getFileName().toString()).filePath(source.toString())
                .sha256Checksum(service.calculateSHA256(source.toFile())).build()));
        when(catalog.save(any(SystemBackup.class))).thenAnswer(call -> call.getArgument(0));
        when(catalog.findAllByOrderByCreatedAtDesc()).thenReturn(List.of());
        service.setSystemBackupRepository(catalog);

        UserRepository users = mock(UserRepository.class);
        when(users.findByUsername("test-admin")).thenReturn(Optional.of(
                User.builder().username("test-admin").passwordHash("mock-only").build()));
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.matches("mock-confirmation", "mock-only")).thenReturn(true);
        service.setUserRepository(users);
        service.setPasswordEncoder(encoder);
        audit = mock(AuditLogService.class);
        service.setAuditLogService(audit);
    }

    @Test
    void restoreFromBackupOpensOnlyAfterSuccessfulImportAndCatalogRead() throws Exception {
        Process importProcess = exited(0);
        service.enqueue(importProcess);
        doAnswer(call -> {
            assertTrue(Files.isRegularFile(marker()), "Witness must exist before durable revocation");
            return null;
        }).when(authSessions).revokeAllSessionsAfterRestore();
        doAnswer(call -> {
            assertTrue(service.isMaintenanceMode());
            assertFalse(Files.exists(marker()), "Remove verified witness before enabling issuance");
            assertEquals(0, studentCache.size());
            // Gate is still closed across native writes, eviction, and the auth permit transition.
            assertEquals(409, CompletableFuture.supplyAsync(() ->
                    assertThrows(BusinessException.class, restoreGate::acquireJob).getCode())
                    .get(5, TimeUnit.SECONDS));
            return null;
        }).when(permit).finish(true);
        restoreFromBackup();
        assertEquals(List.of("after-restore"), studentCache.getOrCompute(
                "synthetic-student|term-1", () -> List.of("after-restore")));
        assertEquals(1, service.attempts);
        var order = inOrder(authSessions, importProcess, solverCaches, permit);
        order.verify(authSessions).pauseIssuanceForRestore();
        order.verify(authSessions).revokeAllSessionsAfterRestore();
        order.verify(importProcess).waitFor(120, TimeUnit.SECONDS);
        order.verify(authSessions).revokeAllSessionsAfterRestore();
        order.verify(solverCaches).evictAfterImport();
        order.verify(permit).finish(true);
        order.verify(permit).close();
        assertFalse(service.isMaintenanceMode());
        try (var ignored = restoreGate.acquireJob()) {
            assertFalse(service.isMaintenanceMode());
        }
        verify(audit).recordAuditEntry(isNull(), eq("DATABASE_RESTORE"), eq("source.sql"), anyString(), anyString(), isNull());
    }

    @Test
    void publicAndScheduledBackupsRejectAnActiveRestoreBeforeAnyDumpOrCatalogWrite() throws Exception {
        List<Path> before;
        try (var files = Files.list(scratch)) {
            before = files.sorted().toList();
        }
        try (var restore = restoreGate.acquireRestore()) {
            var refused = assertThrows(BusinessException.class,
                    () -> service.createBackup("MANUAL", "test-admin", "concurrent test backup"));
            assertEquals(409, refused.getCode());
            assertTrue(refused.getMessage().contains("sao lưu"));
            assertEquals(409, assertThrows(BusinessException.class, service::runScheduledDailyBackup).getCode());
        }
        assertEquals(0, service.dumpAttempts);
        verifyNoInteractions(catalog, audit);
        try (var files = Files.list(scratch)) {
            assertEquals(before, files.sorted().toList());
        }
    }

    @Test
    void restoreIsRejectedUntilPublicBackupHasFinishedItsCatalogWrite() {
        when(catalog.save(any(SystemBackup.class))).thenAnswer(call -> {
            var refused = assertThrows(BusinessException.class, restoreGate::acquireRestore);
            assertEquals(409, refused.getCode());
            assertTrue(refused.getMessage().contains("sao lưu"));
            assertEquals(1, service.dumpAttempts);
            return call.getArgument(0);
        });

        assertNotNull(service.createBackup("MANUAL", "test-admin", "concurrent test backup"));
        verify(catalog).save(any(SystemBackup.class));
        try (var restore = restoreGate.acquireRestore()) {
            assertNotNull(restore);
        }
    }

    @Test
    void backupsShareAdmissionWithEachOtherAndSolverWorkUntilLastRelease() {
        var first = restoreGate.acquireBackup();
        var second = restoreGate.acquireBackup();
        try {
            try (var solver = restoreGate.acquireJob()) {
                assertNotNull(solver);
                assertEquals(409, assertThrows(BusinessException.class, restoreGate::acquireRestore).getCode());
            }
            first.close();
            first.close();
            assertEquals(409, assertThrows(BusinessException.class, restoreGate::acquireRestore).getCode());
        } finally {
            second.close();
            first.close();
        }
        try (var restore = restoreGate.acquireRestore()) {
            assertNotNull(restore);
        }
    }

    @Test
    void localSolverJobRefusesRestoreBeforeMaintenanceSnapshotAndNativeWrite() {
        try (var ignored = restoreGate.acquireJob()) {
            assertEquals(409, assertThrows(BusinessException.class, this::restoreFromBackup).getCode());
            assertEquals(0, service.attempts);
            assertFalse(service.isMaintenanceMode());
            verifyNoInteractions(authSessions, solverCaches);
        }
    }

    @Test
    void failedImportAndVerifiedRollbackReportFailureButReturnToService() throws Exception {
        Process failedImport = exited(1);
        Process rollback = exited(0);
        service.enqueue(failedImport);
        service.enqueue(rollback);
        BusinessException failure = assertThrows(BusinessException.class, this::restoreFromBackup);
        var order = inOrder(authSessions, failedImport, rollback, solverCaches, permit);
        order.verify(authSessions).pauseIssuanceForRestore();
        order.verify(authSessions).revokeAllSessionsAfterRestore();
        order.verify(failedImport).waitFor(120, TimeUnit.SECONDS);
        order.verify(rollback).waitFor(120, TimeUnit.SECONDS);
        order.verify(authSessions).revokeAllSessionsAfterRestore();
        order.verify(solverCaches).evictAfterImport();
        order.verify(permit).finish(true);
        assertTrue(failure.getMessage().contains("hoàn tác"));
        assertEquals(2, service.attempts);
        assertEquals(0, studentCache.size());
        assertFalse(service.isMaintenanceMode());
        try (var ignored = restoreGate.acquireJob()) {
            assertFalse(service.isMaintenanceMode());
        }
        verify(audit).recordAuditEntry(isNull(), eq("DATABASE_RESTORE_ROLLBACK"), eq("source.sql"),
                anyString(), contains("\"rollbackSucceeded\":true"), isNull());
    }

    @Test
    void failedRestoreAndRollbackKeepMaintenanceAndBlockNonAdminRequest() throws Exception {
        service.enqueue(exited(1));
        service.enqueue(exited(2));
        assertThrows(BusinessException.class, this::restoreFromBackup);
        assertEquals(2, service.attempts);
        assertTrue(Files.isRegularFile(marker()), "An unverified rollback must retain the witness");
        assertEquals(1, service.dumpAttempts, "The private rollback snapshot remains permitted");
        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.createBackup("MANUAL", "test-admin", "unverified recovery")).getCode());
        assertEquals(409, assertThrows(BusinessException.class, service::runScheduledDailyBackup).getCode());
        assertEquals(1, service.dumpAttempts, "Neither public path may start a dump in recovery");
        verify(catalog, times(1)).save(any(SystemBackup.class));
        assertEquals(0, studentCache.size(), "A partial import may already have changed rows");
        assertTrue(service.isMaintenanceMode());
        assertEquals(409, assertThrows(BusinessException.class, () -> service.setMaintenanceMode(false)).getCode());
        assertEquals(409, assertThrows(BusinessException.class, this::restoreFromBackup).getCode());

        SecurityContextHolder.clearContext();
        MaintenanceModeFilter filter = new MaintenanceModeFilter(service);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/exam-schedules");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(request, response, chain);
        assertEquals(503, response.getStatus());
        verifyNoInteractions(chain);
        verify(audit).recordAuditEntry(isNull(), eq("DATABASE_RESTORE_ROLLBACK"), eq("source.sql"),
                anyString(), contains("\"rollbackSucceeded\":false"), isNull());
    }

    @Test
    void failedNativeRollbackDiscardsStaleManagedEntitiesBeforeRecordingFailure() throws Exception {
        var previousPersistenceContext = mock(jakarta.persistence.EntityManager.class);
        ReflectionTestUtils.setField(service, "entityManager", previousPersistenceContext);
        Process failedImport = exited(97);
        Process failedRollback = exited(98);
        service.enqueue(failedImport);
        service.enqueue(failedRollback);

        BusinessException failure = assertThrows(BusinessException.class, this::restoreFromBackup);

        assertEquals(400, failure.getCode());
        assertTrue(service.isMaintenanceMode());
        assertTrue(Files.isRegularFile(marker()));
        var order = inOrder(failedImport, failedRollback, previousPersistenceContext, audit, permit);
        order.verify(failedImport).waitFor(120, TimeUnit.SECONDS);
        order.verify(failedRollback).waitFor(120, TimeUnit.SECONDS);
        order.verify(previousPersistenceContext).clear();
        order.verify(audit).recordAuditEntry(isNull(), eq("DATABASE_RESTORE_ROLLBACK"), eq("source.sql"),
                anyString(), contains("\"rollbackSucceeded\":false"), isNull());
        order.verify(permit).finish(false);
    }

    @Test
    void failedPersistenceClearCannotOpenMaintenanceOrMaskDoubleFailure() throws Exception {
        var inaccessiblePersistenceContext = mock(jakarta.persistence.EntityManager.class);
        ReflectionTestUtils.setField(service, "entityManager", inaccessiblePersistenceContext);
        doThrow(new IllegalStateException("test-context-unavailable")).when(inaccessiblePersistenceContext).clear();
        service.enqueue(exited(97));
        service.enqueue(exited(98));

        BusinessException failure = assertThrows(BusinessException.class, this::restoreFromBackup);

        assertEquals(400, failure.getCode());
        assertTrue(failure.getMessage().contains("Chưa xác nhận hoàn tác"));
        assertEquals(2, service.attempts);
        assertTrue(service.isMaintenanceMode());
        assertTrue(Files.isRegularFile(marker()));
        verify(inaccessiblePersistenceContext).clear();
        verify(audit).recordAuditEntry(isNull(), eq("DATABASE_RESTORE_ROLLBACK"), eq("source.sql"),
                anyString(), contains("\"rollbackSucceeded\":false"), isNull());
        verify(permit).finish(false);
    }


    @Test
    void uploadUsesSameRecoveryGateWhenCatalogCannotBeCheckedAfterSuccess() throws Exception {
        service.enqueue(exited(0));
        failFirstReconciliationRead();
        when(catalog.existsBySha256ChecksumIgnoreCase(service.calculateSHA256(source.toFile()))).thenReturn(true);
        assertThrows(BusinessException.class, () -> service.restoreFromUploadedSql(source.toFile(), "fixture.sql",
                "test-admin", "mock-confirmation", SystemAdminService.REQUIRED_CONFIRMATION_TOKEN));
        assertEquals(1, service.attempts);
        assertTrue(service.isMaintenanceMode());
        verify(audit).recordAuditEntry(isNull(), eq("DATABASE_RESTORE_FAILED"), eq("fixture.sql"),
                isNull(), contains("CATALOG_UNVERIFIED"), isNull());
        verify(audit, never()).recordAuditEntry(any(), eq("DATABASE_RESTORE"), any(), any(), any(), any());
    }

    @Test
    void completedRollbackDoesNotOpenIfCatalogCannotBeReconciled() throws Exception {
        service.enqueue(exited(1));
        service.enqueue(exited(0));
        failFirstReconciliationRead();
        assertThrows(BusinessException.class, this::restoreFromBackup);
        assertEquals(2, service.attempts);
        assertTrue(service.isMaintenanceMode());
        verify(audit).recordAuditEntry(isNull(), eq("DATABASE_RESTORE_ROLLBACK"), eq("source.sql"),
                anyString(), contains("\"rollbackSucceeded\":false"), isNull());
    }

    @Test
    void snapshotPreparationFailureDoesNotLieAboutDatabaseWrites() {
        service.createSnapshot = false;
        assertThrows(BusinessException.class, this::restoreFromBackup);
        assertEquals(0, service.attempts);
        assertFalse(service.isMaintenanceMode());
        verifyNoInteractions(solverCaches);
        try (var ignored = restoreGate.acquireJob()) {
            assertFalse(service.isMaintenanceMode());
        }
        verify(audit, never()).recordAuditEntry(any(), eq("DATABASE_RESTORE"), any(), any(), any(), any());
    }

    @Test
    void rollbackNeverStartsWhileTimedOutRestoreIsUnconfirmed() throws Exception {
        Process stuck = mock(Process.class);
        when(stuck.waitFor(120, TimeUnit.SECONDS)).thenReturn(false);
        when(stuck.isAlive()).thenReturn(true);
        when(stuck.waitFor(5, TimeUnit.SECONDS)).thenReturn(false);
        service.enqueue(stuck);
        assertThrows(BusinessException.class, this::restoreFromBackup);
        verify(stuck).destroyForcibly();
        assertEquals(1, service.attempts);
        var order = inOrder(solverCaches, permit);
        order.verify(solverCaches).evictAfterImport();
        order.verify(permit).finish(false);
        assertTrue(service.isMaintenanceMode());
        assertEquals(409, assertThrows(BusinessException.class, restoreGate::acquireJob).getCode());
    }

    @Test
    void timedOutRestoreMayRollbackOnlyAfterConfirmedTermination() throws Exception {
        Process timedOut = mock(Process.class);
        when(timedOut.waitFor(120, TimeUnit.SECONDS)).thenReturn(false);
        when(timedOut.isAlive()).thenReturn(true, false);
        when(timedOut.waitFor(5, TimeUnit.SECONDS)).thenReturn(true);
        service.enqueue(timedOut);
        service.enqueue(exited(0));
        assertThrows(BusinessException.class, this::restoreFromBackup);
        verify(timedOut).destroyForcibly();
        assertEquals(2, service.attempts);
        assertFalse(service.isMaintenanceMode());
    }

    @Test
    void interruptionIsPreservedAndDoesNotStartRollback() throws Exception {
        Process interrupted = mock(Process.class);
        when(interrupted.waitFor(120, TimeUnit.SECONDS)).thenThrow(new InterruptedException("test"));
        service.enqueue(interrupted);
        try {
            assertThrows(BusinessException.class, this::restoreFromBackup);
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(1, service.attempts);
            assertTrue(service.isMaintenanceMode());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void markerWithoutTrustedCatalogDigestDoesNotEnterRestore() {
        BusinessException failure = assertThrows(BusinessException.class, () -> service.restoreFromUploadedSql(
                source.toFile(), "fixture.sql", "test-admin", "mock-confirmation",
                SystemAdminService.REQUIRED_CONFIRMATION_TOKEN));
        assertEquals(409, failure.getCode());
        assertFalse(service.isMaintenanceMode());
        assertEquals(0, service.attempts);
        verifyNoInteractions(authSessions);
    }

    @Test
    void matchedLegacyChecksumWithoutSessionlessAttestationDoesNotEnterRestore() throws Exception {
        Path legacy = Files.writeString(scratch.resolve("legacy.sql"), "-- unverified legacy artifact\nSELECT 1;\n");
        when(catalog.findById(5L)).thenReturn(Optional.of(SystemBackup.builder().id(5L)
                .fileName("legacy.sql").filePath(legacy.toString()).sha256Checksum(service.calculateSHA256(legacy.toFile())).build()));
        assertEquals(409, assertThrows(BusinessException.class, this::restoreFromBackup).getCode());
        assertFalse(service.isMaintenanceMode());
        assertEquals(0, service.attempts);
        verifyNoInteractions(authSessions);
    }

    @Test
    void preRestoreRevocationFailureRejectsBeforeNativeImport() {
        doThrow(new IllegalStateException("test-only revoke unavailable")).when(authSessions).revokeAllSessionsAfterRestore();
        assertEquals(503, assertThrows(BusinessException.class, this::restoreFromBackup).getCode());
        assertEquals(0, service.attempts);
        assertFalse(service.isMaintenanceMode(), "No native import started");
        assertFalse(Files.exists(marker()), "The original database remains verified");
        verify(permit).finish(true);
    }

    @Test
    void postRestoreRevocationFailureKeepsMaintenanceAndIssuanceClosed() throws Exception {
        doNothing().doThrow(new IllegalStateException("test-only revoke unavailable"))
                .when(authSessions).revokeAllSessionsAfterRestore();
        service.enqueue(exited(0));
        assertEquals(503, assertThrows(BusinessException.class, this::restoreFromBackup).getCode());
        assertEquals(1, service.attempts);
        assertTrue(service.isMaintenanceMode());
        verify(permit).finish(false);
        verify(audit, never()).recordAuditEntry(any(), eq("DATABASE_RESTORE"), any(), any(), any(), any());
    }

    @Test
    void nativeWriteDoesNotReopenWhenLocalSolverEvictionCannotBeConfirmed() throws Exception {
        service.enqueue(exited(0));
        doThrow(new IllegalStateException("synthetic cache eviction failure")).when(solverCaches).evictAfterImport();

        assertThrows(IllegalStateException.class, this::restoreFromBackup);
        assertEquals(1, service.attempts);
        assertEquals(0, studentCache.size());
        assertTrue(service.isMaintenanceMode());
        verify(permit).finish(false);
        verify(permit).close();
    }

    @Test
    void existingWitnessIsNeverOverwrittenOrFollowedByDatabaseWrites() throws Exception {
        byte[] previous = {3, 1, 4};
        Files.write(marker(), previous);
        assertEquals(503, assertThrows(BusinessException.class, this::restoreFromBackup).getCode());
        assertArrayEquals(previous, Files.readAllBytes(marker()));
        assertEquals(0, service.attempts);
        assertTrue(service.isMaintenanceMode());
        var barrier = inOrder(authSessions, permit);
        barrier.verify(authSessions).pauseIssuanceForRestore();
        barrier.verify(permit).finish(false);
        barrier.verify(permit).close();
        verify(authSessions, never()).revokeAllSessionsAfterRestore();
        verify(catalog, never()).save(any());
    }

    @Test
    void changedWitnessAfterNativeSuccessBlocksAvailabilityAndSuccessAudit() throws Exception {
        service.enqueue(exited(0));
        doAnswer(call -> {
            Files.writeString(marker(), "unconfirmed witness");
            return null;
        }).when(solverCaches).evictAfterImport();

        assertEquals(503, assertThrows(BusinessException.class, this::restoreFromBackup).getCode());
        assertEquals("unconfirmed witness", Files.readString(marker()));
        assertEquals(1, service.attempts);
        assertTrue(service.isMaintenanceMode());
        verify(permit).finish(false);
        verify(audit, never()).recordAuditEntry(any(), eq("DATABASE_RESTORE"), any(), any(), any(), any());
    }

    @Test
    void existingMarkerClosesNormalLoginAndRefreshUntilVerifiedRecovery() throws Exception {
        Files.writeString(marker(), "existing witness");
        verifyUncertainStorageClosesIssuance();
        assertEquals("existing witness", Files.readString(marker()));
    }

    @Test
    void invalidBackupLocationClosesNormalLoginAndRefreshUntilVerifiedRecovery() throws Exception {
        Path invalidBackupDirectory = Files.writeString(scratch.resolve("not-a-backup-directory"), "fixture");
        service.directoryOverride = invalidBackupDirectory.toFile();
        verifyUncertainStorageClosesIssuance();
        assertEquals("fixture", Files.readString(invalidBackupDirectory));
    }

    private void verifyUncertainStorageClosesIssuance() {
        var gate = new AuthSessionRestoreGate();
        var normalUsers = mock(UserRepository.class);
        var normalEncoder = mock(PasswordEncoder.class);
        var realBarrier = new AuthSessionService(normalUsers, mock(AuthSessionRepository.class),
                mock(JwtTokenProvider.class), gate,
                mock(com.ess.modules.auth.service.LoginIpAttemptService.class));
        when(authSessions.pauseIssuanceForRestore()).thenAnswer(call -> realBarrier.pauseIssuanceForRestore());

        var login = new AuthService(normalUsers, normalEncoder, mock(LoginAttemptService.class),
                authSessions, gate, mock(com.ess.modules.auth.service.LoginIpAttemptService.class));
        var fixture = User.builder().id(83L).username("synthetic-officer").passwordHash("synthetic-comparison").build();
        var normalRequest = new LoginDTO(fixture.getUsername(), "synthetic-input");
        var normalResponse = TokenDTO.builder().build();
        when(normalUsers.findByUsernameOrEmail(fixture.getUsername())).thenReturn(Optional.of(fixture));
        when(normalEncoder.matches("synthetic-input", fixture.getPasswordHash())).thenReturn(true);
        when(authSessions.issueForLogin(83L, fixture.getPasswordHash())).thenReturn(normalResponse);
        when(authSessions.refresh("synthetic-refresh-input")).thenReturn(normalResponse);
        assertSame(normalResponse, login.authenticateUser(normalRequest));
        assertSame(normalResponse, login.refreshAccessToken("synthetic-refresh-input"));
        clearInvocations(normalUsers, normalEncoder, authSessions);

        assertEquals(503, assertThrows(BusinessException.class, this::restoreFromBackup).getCode());
        assertTrue(service.isMaintenanceMode());
        assertEquals(0, service.attempts);
        assertEquals(503, assertThrows(BusinessException.class, () -> login.authenticateUser(normalRequest)).getCode());
        assertEquals(503, assertThrows(BusinessException.class,
                () -> login.refreshAccessToken("synthetic-refresh-input")).getCode());
        verifyNoInteractions(normalUsers, normalEncoder);
        verify(authSessions, never()).issueForLogin(anyLong(), anyString());
        verify(authSessions, never()).refresh(anyString());
        verify(authSessions, never()).revokeAllSessionsAfterRestore();
        verify(catalog, never()).save(any());

        // Refusing retries and an unverified manual resume does not reopen the real gate.
        assertEquals(409, assertThrows(BusinessException.class, this::restoreFromBackup).getCode());
        assertEquals(409, assertThrows(BusinessException.class, () -> service.setMaintenanceMode(false)).getCode());
        assertEquals(503, assertThrows(BusinessException.class, () -> login.authenticateUser(normalRequest)).getCode());
    }

    private Path marker() {
        return scratch.resolve(RestoreRecoveryMarker.FILE_NAME);
    }

    private void failFirstReconciliationRead() {
        AtomicInteger reads = new AtomicInteger();
        when(catalog.findAllByOrderByCreatedAtDesc()).thenAnswer(call -> {
            // Backup retention read, pre-import catalog snapshot, then post-import reconciliation.
            if (reads.incrementAndGet() == 3) throw new IllegalStateException("synthetic catalog failure");
            return List.of();
        });
    }

    private void restoreFromBackup() {
        service.restoreFromBackupId(5L, "test-admin", "mock-confirmation",
                SystemAdminService.REQUIRED_CONFIRMATION_TOKEN);
    }

    private static Process exited(int exitCode) throws InterruptedException {
        Process process = mock(Process.class);
        when(process.waitFor(120, TimeUnit.SECONDS)).thenReturn(true);
        when(process.exitValue()).thenReturn(exitCode);
        return process;
    }

    private static final class StubAdminService extends SystemAdminService {

        @Override
        protected String captureBackupSchemaFingerprint() {
            return BackupSchemaFingerprintTest.FIXTURE;
        }

        private final File directory;
        private File directoryOverride;
        private final Queue<Process> results = new ArrayDeque<>();
        private int attempts;
        private int dumpAttempts;
        private boolean createSnapshot = true;

        private StubAdminService(File directory) {
            this.directory = directory;
        }

        private void enqueue(Process process) {
            results.add(process);
        }

        @Override
        protected File resolveBackupDir() {
            return directoryOverride != null ? directoryOverride : directory;
        }

        @Override
        protected boolean tryRunMysqldump(File targetFile) {
            dumpAttempts++;
            if (!createSnapshot) return false;
            try {
                Files.writeString(targetFile.toPath(), "-- synthetic recovery snapshot\nSELECT 2;\n");
                return true;
            } catch (IOException failure) {
                throw new AssertionError(failure);
            }
        }

        @Override
        protected Process startRestoreProcess(ProcessBuilder builder) {
            assertTrue(isMaintenanceMode(), "Every import must still be guarded");
            assertNotNull(builder.redirectInput().file());
            attempts++;
            if (results.isEmpty()) throw new AssertionError("Unexpected additional restore process");
            assertTrue(Files.isRegularFile(directory.toPath().resolve(RestoreRecoveryMarker.FILE_NAME)),
                "The forced out-of-database witness must precede every native writer");
        return results.remove();
        }
    }
}

