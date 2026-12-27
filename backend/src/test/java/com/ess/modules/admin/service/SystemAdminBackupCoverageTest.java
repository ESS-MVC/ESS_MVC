package com.ess.modules.admin.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.admin.dto.BackupRecordDTO;
import com.ess.modules.admin.entity.SystemBackup;
import com.ess.modules.admin.repository.SystemBackupRepository;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.auth.service.AuthSessionRestoreGate;
import com.ess.modules.auth.service.AuthSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Files and processes in this suite are synthetic, with no real DB client invocation. */
class SystemAdminBackupCoverageTest {

    private static final String ACTOR = "qa-backup-admin";
    private static final String PASSWORD = "synthetic-password";
    private static final String SQL = "-- synthetic backup fixture\nSELECT 1;\n";
    private static final String TOKEN = SystemAdminService.REQUIRED_CONFIRMATION_TOKEN;

    @TempDir
    Path scratch;
    private CoverageService service;
    private SystemBackupRepository catalog;
    private AuditLogService audit;
    private Path placeholder;

    @BeforeEach
    void setUp() throws Exception {
        service = new CoverageService(scratch.toFile());
        catalog = mock(SystemBackupRepository.class);
        audit = mock(AuditLogService.class);
        service.setSystemBackupRepository(catalog);
        service.setAuditLogService(audit);
        AuthSessionService auth = mock(AuthSessionService.class);
        when(auth.pauseIssuanceForRestore()).thenReturn(mock(AuthSessionRestoreGate.RestorePermit.class));
        service.setAuthSessionService(auth);
        when(catalog.save(any(SystemBackup.class))).thenAnswer(call -> call.getArgument(0));
        when(catalog.findAllByOrderByCreatedAtDesc()).thenReturn(List.of());
        placeholder = Files.createFile(scratch.resolve("not-a-db-client.fixture"));
        ReflectionTestUtils.setField(service, "mysqldumpPath", placeholder.toString());
        ReflectionTestUtils.setField(service, "mysqlClientPath", placeholder.toString());
        ReflectionTestUtils.setField(service, "configuredDbName", "");
        ReflectionTestUtils.setField(service, "datasourceUrl", "jdbc:mysql://127.0.0.1:1/ess_backup_fixture?sslMode=DISABLED");
        ReflectionTestUtils.setField(service, "dbPassword", PASSWORD);
        UserRepository users = mock(UserRepository.class);
        when(users.findByUsername(ACTOR)).thenReturn(Optional.of(User.builder().username(ACTOR).passwordHash("mock").build()));
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.matches(PASSWORD, "mock")).thenReturn(true);
        service.setUserRepository(users);
        service.setPasswordEncoder(encoder);
    }

    @Test
    void scheduledBackupBuildsSafeArgumentsAndSavesRealFixtureMetadata() throws Exception {
        Process process = fakeDump(0, true, new byte[0]);
        AtomicReference<Path> output = new AtomicReference<>();
        Map<String, String> environment = new HashMap<>();
        try (var capture = interceptDump(process, output, environment, false)) {
            assertInterceptedBeforeUse(capture);
            service.runScheduledDailyBackup();
            assertEquals(2, capture.constructed().size());
        }
        var metadata = ArgumentCaptor.forClass(SystemBackup.class);
        verify(catalog).save(metadata.capture());
        assertEquals("SCHEDULED", metadata.getValue().getBackupType());
        assertEquals("system", metadata.getValue().getCreatedBy());
        assertTrue(Files.readString(output.get()).startsWith(SQL));
        assertTrue(SystemBackupFiles.hasSessionlessAttestation(output.get().toFile()));
        assertEquals(service.calculateSHA256(output.get().toFile()), metadata.getValue().getSha256Checksum());
        assertEquals(Files.size(output.get()), metadata.getValue().getFileSize());
        assertEquals(PASSWORD, environment.get("MYSQL_PWD"));
        verify(audit).recordAuditEntry(isNull(), eq("DATABASE_BACKUP"), eq(metadata.getValue().getFileName()),
                isNull(), contains("\"type\":\"SCHEDULED\""), isNull());
    }

    @Test
    void backupTimeoutStopsProcessAndRejectsPartialFixtureWithoutCreatingCatalogRow() throws Exception {
        Process process = fakeDump(0, false, new byte[0]);
        AtomicReference<Path> output = new AtomicReference<>();
        try (var capture = interceptDump(process, output, new HashMap<>(), false)) {
            assertInterceptedBeforeUse(capture);
            assertThrows(BusinessException.class, () -> service.createBackup("MANUAL", ACTOR, null));
        }
        verify(process).destroyForcibly();
        assertNotNull(output.get());
        assertFalse(Files.exists(output.get()));
        verify(catalog, never()).save(any());
        verifyNoInteractions(audit);
    }

    @Test
    void nonzeroDumpWithDiagnosticsDoesNotPublishBackupMetadata() throws Exception {
        Process process = fakeDump(4, true, "synthetic dump diagnostic".getBytes(StandardCharsets.UTF_8));
        AtomicReference<Path> output = new AtomicReference<>();
        try (var capture = interceptDump(process, output, new HashMap<>(), false)) {
            assertInterceptedBeforeUse(capture);
            assertThrows(BusinessException.class, () -> service.performDatabaseBackup());
        }
        assertFalse(Files.exists(output.get()));
        verify(catalog, never()).save(any());
    }

    @Test
    void backupLauncherFailureDoesNotPublishBackupMetadata() throws Exception {
        AtomicReference<Path> output = new AtomicReference<>();
        try (var capture = interceptDump(null, output, new HashMap<>(), true)) {
            assertInterceptedBeforeUse(capture);
            assertThrows(BusinessException.class, () -> service.performDatabaseBackup());
        }
        assertFalse(Files.exists(output.get()));
        verify(catalog, never()).save(any());
    }

    @Test
    void missingDumpDiagnosticsDoNotInvalidateSuccessfulNonemptyFixture() throws Exception {
        Process process = fakeDump(0, true, new byte[0]);
        when(process.getErrorStream()).thenReturn(new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("synthetic diagnostics reader");
            }
        });
        AtomicReference<Path> output = new AtomicReference<>();
        try (var capture = interceptDump(process, output, new HashMap<>(), false)) {
            assertInterceptedBeforeUse(capture);
            assertNotNull(service.createBackup("MANUAL", ACTOR, null).getSha256());
        }
        assertTrue(Files.exists(output.get()));
        verify(catalog).save(any(SystemBackup.class));
    }

    @Test
    void uploadRestoresFixtureAndResynchronizesExistingAndMissingCatalogRows() throws Exception {
        service.mockSnapshot = true;
        Path uploaded = fixture("upload.sql");
        when(catalog.existsBySha256ChecksumIgnoreCase(service.calculateSHA256(uploaded.toFile()))).thenReturn(true);
        Path retainedFile = fixture("retained.sql");
        Path restoredFile = fixture("restored.sql");
        SystemBackup retained = backup(1L, retainedFile);
        SystemBackup restored = backup(2L, restoredFile);
        SystemBackup orphan = SystemBackup.builder().id(3L).fileName("missing.sql")
                .filePath(scratch.resolve("not-found.sql").toString()).build();
        when(catalog.findAllByOrderByCreatedAtDesc()).thenReturn(
                List.of(), List.of(retained, restored), List.of(retained, orphan), List.of());

        service.restores.add(exited(0));
        service.restoreFromUploadedSql(uploaded.toFile(), null, ACTOR, PASSWORD, TOKEN);

        assertFalse(service.isMaintenanceMode());
        assertVerifiedStage(uploaded);
        verify(catalog).delete(orphan);
        verify(catalog).save(argThat(row -> restoredFile.toString().equals(row.getFilePath())
                && restored.getSha256Checksum().equals(row.getSha256Checksum())
                && restored.getFileSize() == row.getFileSize()));
        verify(catalog, never()).save(argThat(row -> row != null && retainedFile.toString().equals(row.getFilePath())));
        verify(audit).recordAuditEntry(isNull(), eq("DATABASE_RESTORE"), eq("upload.sql"), anyString(), anyString(), isNull());
    }

    @Test
    void snapshotRetentionProtectsSelectedFileBeforeFirstImport() throws Exception {
        service.mockSnapshot = true;
        List<SystemBackup> ordered = new ArrayList<>();
        for (long i = 1; i <= 8; i++) {
            ordered.add(backup(i, fixture("catalog-" + i + ".sql")));
        }
        SystemBackup selected = ordered.get(7);
        SystemBackup oldestUnprotected = ordered.get(6);
        when(catalog.findById(8L)).thenReturn(Optional.of(selected));
        when(catalog.findAllByOrderByCreatedAtDesc()).thenReturn(
                ordered, List.of(selected), List.of(selected), List.of());

        service.restores.add(exited(0));
        service.restoreFromBackupId(8L, ACTOR, PASSWORD, TOKEN);

        verify(catalog).delete(oldestUnprotected);
        verify(catalog, never()).delete(selected);
        assertTrue(Files.exists(Path.of(selected.getFilePath())));
        assertFalse(Files.exists(Path.of(oldestUnprotected.getFilePath())));
        assertVerifiedStage(Path.of(selected.getFilePath()));
    }

    @Test
    void recoverySnapshotTamperingStopsRollbackBeforeSecondProcess() throws Exception {
        service.mockSnapshot = true;
        Path source = fixture("valid.sql");
        when(catalog.findById(9L)).thenReturn(Optional.of(backup(9L, source)));
        Process failedImport = exited(1);
        when(failedImport.waitFor(120, TimeUnit.SECONDS)).thenAnswer(call -> {
            Files.writeString(service.rollbackSnapshot, "-- changed synthetic recovery file\n");
            return true;
        });
        service.restores.add(failedImport);

        assertThrows(BusinessException.class, () -> service.restoreFromBackupId(9L, ACTOR, PASSWORD, TOKEN));

        assertTrue(service.isMaintenanceMode());
        assertVerifiedStage(source);
        verify(audit).recordAuditEntry(isNull(), eq("DATABASE_RESTORE_ROLLBACK"), eq("valid.sql"),
                anyString(), contains("\"rollbackSucceeded\":false"), isNull());
    }

    @Test
    void repositoryMissingFilesAndRequiredCredentialsStopBeforeTakingSnapshot() throws Exception {
        Path missing = scratch.resolve("missing.sql");
        when(catalog.findById(3L)).thenReturn(Optional.of(SystemBackup.builder().id(3L)
                .fileName("missing.sql").filePath(missing.toString()).build()));
        assertThrows(ResourceNotFoundException.class, () -> service.restoreFromBackupId(404L, ACTOR, PASSWORD, TOKEN));
        assertThrows(BusinessException.class, () -> service.restoreFromBackupId(3L, ACTOR, PASSWORD, TOKEN));
        assertEquals(400, assertThrows(BusinessException.class, () -> service.restoreFromBackupId(3L, ACTOR, " ", TOKEN)).getCode());
        assertEquals(403, assertThrows(BusinessException.class, () -> service.restoreFromBackupId(3L, "unknown", PASSWORD, TOKEN)).getCode());
        assertEquals(400, assertThrows(BusinessException.class, () -> service.restoreFromUploadedSql(
                Files.createFile(scratch.resolve("empty.sql")).toFile(), "empty.sql", ACTOR, PASSWORD, TOKEN)).getCode());
        assertThrows(BusinessException.class, () -> service.calculateSHA256(missing.toFile()));
        service.setSystemBackupRepository(null);
        assertThrows(BusinessException.class, () -> service.restoreFromBackupId(3L, ACTOR, PASSWORD, TOKEN));
        assertTrue(service.restoreInputs.isEmpty());
        assertFalse(service.isMaintenanceMode());
        verifyNoInteractions(audit);
    }

    @Test
    void databaseTargetUsesMockMetadataAndClosesConnectionThenFallsBackToConfiguration() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData meta = mock(DatabaseMetaData.class);
        when(connection.getMetaData()).thenReturn(meta);
        when(meta.getURL()).thenReturn("jdbc:mysql://127.0.0.1:1/ess_mock_metadata?schemaHint=unused");
        when(dataSource.getConnection()).thenReturn(connection).thenThrow(new SQLException("synthetic unavailable"));
        service.setDataSource(dataSource);

        assertEquals("ess_mock_metadata", service.resolveDatabaseName());
        verify(connection).close();
        assertEquals("ess_backup_fixture", service.resolveDatabaseName());
        service.setDataSource(null);
        ReflectionTestUtils.setField(service, "datasourceUrl", "");
        String envName = System.getenv("DB_NAME");
        assertEquals(envName == null || envName.isBlank() ? "exam_scheduling" : envName.trim(),
                service.resolveDatabaseName());
    }

    @Test
    void overviewPreservesRecentEntriesAndFormatsSizeBeyondKilobytes() {
        when(catalog.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(
                SystemBackup.builder().fileName("newest.sql").fileSize(2_097_152L)
                        .createdAt(LocalDateTime.of(2026, 12, 21, 19, 0)).build(),
                SystemBackup.builder().fileName("old.sql").fileSize(16L).build()));

        var overview = service.getBackupOverview();

        assertEquals(List.of("newest.sql", "old.sql"), overview.getItems().stream().map(BackupRecordDTO::getFileName).toList());
        assertTrue(overview.getItems().get(0).getSizeLabel().endsWith(" MB"));
        assertEquals("", overview.getItems().get(1).getCreatedAt());
    }

    private void assertVerifiedStage(Path source) throws IOException {
        assertEquals(1, service.restoreInputs.size());
        assertNotEquals(source, service.restoreInputs.getFirst());
        assertFalse(Files.exists(service.restoreInputs.getFirst()));
        assertEquals(List.of(Files.readString(source)), service.restoreContents);
    }

    private Path fixture(String name) throws IOException {
        Path path = Files.writeString(scratch.resolve(name), SQL);
        BackupSchemaFingerprintTest.attestFixture(path.toFile());
        return path;
    }

    private SystemBackup backup(long id, Path file) throws IOException {
        return SystemBackup.builder().id(id).fileName(file.getFileName().toString())
                .filePath(file.toString()).fileSize(Files.size(file)).backupType("MANUAL")
                .createdBy(ACTOR).sha256Checksum(service.calculateSHA256(file.toFile()))
                .createdAt(LocalDateTime.of(2026, 12, 21, 19, 0).minusDays(id)).build();
    }

    private static Process fakeDump(int exitCode, boolean finished, byte[] diagnostics) throws InterruptedException {
        Process process = mock(Process.class);
        when(process.waitFor(30, TimeUnit.SECONDS)).thenReturn(finished);
        when(process.exitValue()).thenReturn(exitCode);
        when(process.getErrorStream()).thenAnswer(call -> new ByteArrayInputStream(diagnostics));
        return process;
    }

    private static Process exited(int exitCode) throws InterruptedException {
        Process process = mock(Process.class);
        when(process.waitFor(120, TimeUnit.SECONDS)).thenReturn(true);
        when(process.exitValue()).thenReturn(exitCode);
        return process;
    }

    private MockedConstruction<ProcessBuilder> interceptDump(Process process, AtomicReference<Path> output,
            Map<String, String> environment, boolean throwOnStart) {
        return mockConstruction(ProcessBuilder.class, (builder, context) -> {
            if (context.getCount() == 1) {
                return; // preflight sentinel: never started
            }
            String[] args = (String[]) context.arguments().get(0);
            assertEquals(placeholder.toString(), args[0]);
            assertTrue(List.of(args).containsAll(List.of("--protocol=tcp", "127.0.0.1", "1",
                    "--single-transaction", "--no-tablespaces", "ess_backup_fixture")));
            assertFalse(List.of(args).contains(PASSWORD));
            when(builder.environment()).thenReturn(environment);
            when(builder.redirectOutput(any(File.class))).thenAnswer(call -> {
                output.set(((File) call.getArgument(0)).toPath());
                return builder;
            });
            when(builder.start()).thenAnswer(call -> {
                // Write only to the target selected by the production method inside @TempDir.
                assertNotNull(output.get());
                assertTrue(output.get().startsWith(scratch));
                if (throwOnStart) throw new IOException("synthetic process startup failure");
                Files.writeString(output.get(), SQL);
                return process;
            });
        });
    }

    private void assertInterceptedBeforeUse(MockedConstruction<ProcessBuilder> capture) {
        ProcessBuilder sentinel = new ProcessBuilder(placeholder.toString());
        assertTrue(mockingDetails(sentinel).isMock(), "No launch attempted without verified process interception");
        assertTrue(capture.constructed().contains(sentinel));
    }

    private static final class CoverageService extends SystemAdminService {

        @Override
        protected String captureBackupSchemaFingerprint() {
            return BackupSchemaFingerprintTest.FIXTURE;
        }

        private final File root;
        private final Queue<Process> restores = new ArrayDeque<>();
        private final List<Path> restoreInputs = new ArrayList<>();
        private final List<String> restoreContents = new ArrayList<>();
        private boolean mockSnapshot;
        private Path rollbackSnapshot;

        private CoverageService(File root) {
            this.root = root;
        }

        @Override
        protected File resolveBackupDir() {
            return root;
        }

        @Override
        protected boolean tryRunMysqldump(File targetFile) {
            if (!mockSnapshot) return super.tryRunMysqldump(targetFile);
            try {
                rollbackSnapshot = Files.writeString(targetFile.toPath(), SQL);
                return true;
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }

        @Override
        protected Process startRestoreProcess(ProcessBuilder builder) throws IOException {
            Path input = builder.redirectInput().file().toPath();
            restoreInputs.add(input);
            restoreContents.add(Files.readString(input));
            if (restores.isEmpty()) throw new AssertionError("No real process launch or unexpected second restore");
            return restores.remove();
        }
    }
}

