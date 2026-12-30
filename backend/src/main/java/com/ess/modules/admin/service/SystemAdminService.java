package com.ess.modules.admin.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.admin.dto.BackupOverviewDTO;
import com.ess.modules.admin.dto.BackupRecordDTO;
import com.ess.modules.admin.entity.SystemBackup;
import com.ess.modules.admin.repository.SystemBackupRepository;
import com.ess.modules.admin.service.MysqlBackupProcess.RestoreProcessUnconfirmed;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.auth.service.AuthSessionRestoreGate;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.schedule.service.SolverRestoreCacheInvalidator;
import com.ess.modules.solver.optimizer.LocalSolverRestoreGate;
import com.ess.modules.student.service.StudentScheduleCache;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Service quản trị hệ thống: Sao lưu CSDL thật (mysqldump + SHA-256 + Scheduled
 * 00:00 + giữ 7 bản)
 * và Khôi phục đa bước an toàn (2FA CONFIRM_RESTORE, Snapshot Rollback,
 * Maintenance Mode) — ESS-70, ESS-198, ESS-199.
 */
@Service
@Slf4j
public class SystemAdminService {

    public static final String REQUIRED_CONFIRMATION_TOKEN = "CONFIRM_RESTORE";
    public static final int MAX_RETAINED_BACKUPS = 7;

    private enum MaintenanceState { AVAILABLE, MANUAL, RESTORING, RECOVERY_REQUIRED }

    private final AtomicReference<MaintenanceState> maintenanceMode =
            new AtomicReference<>(MaintenanceState.AVAILABLE);
    private final MysqlBackupProcess mysqlBackupProcess;
    private final BackupFileStore backupFiles;

    // Standalone fixtures can provide only the collaborators for their selected branch.
    public SystemAdminService() {
        this(new NativeMysqlBackupProcess());
    }

    SystemAdminService(MysqlBackupProcess mysqlBackupProcess) {
        this(mysqlBackupProcess, new LocalBackupFileStore());
    }

    private SystemAdminService(MysqlBackupProcess mysqlBackupProcess, BackupFileStore backupFiles) {
        this.mysqlBackupProcess = Objects.requireNonNull(mysqlBackupProcess);
        this.backupFiles = Objects.requireNonNull(backupFiles);
    }

    @Autowired
    SystemAdminService(MysqlBackupProcess mysqlBackupProcess, BackupFileStore backupFiles,
            SystemBackupRepository backups, UserRepository users, AuthSessionService sessions,
            @Lazy PasswordEncoder passwords, AuditLogService audit, javax.sql.DataSource dataSource,
            StudentScheduleCache studentCache, SolverRestoreCacheInvalidator solverCache,
            LocalSolverRestoreGate solverRestoreGate) {
        this(mysqlBackupProcess, backupFiles);
        this.systemBackupRepository = Objects.requireNonNull(backups);
        this.userRepository = Objects.requireNonNull(users);
        this.authSessions = Objects.requireNonNull(sessions);
        this.passwordEncoder = Objects.requireNonNull(passwords);
        this.auditLogService = Objects.requireNonNull(audit);
        this.dataSource = Objects.requireNonNull(dataSource);
        this.studentScheduleCache = Objects.requireNonNull(studentCache);
        this.solverRestoreCacheInvalidator = Objects.requireNonNull(solverCache);
        this.localSolverRestoreGate = Objects.requireNonNull(solverRestoreGate);
    }

    private SystemBackupRepository systemBackupRepository;
    private UserRepository userRepository;
    private AuthSessionService authSessions;
    private PasswordEncoder passwordEncoder;
    private AuditLogService auditLogService;
    private javax.sql.DataSource dataSource;

    // Required in Spring; absent only in constructor-only REST baseline fixtures.
    @Autowired
    @Lazy
    private com.ess.modules.constraint.timeblock.ScheduleTimeBlockService schedulingPolicyGate;

    private EntityManager entityManager;
    private StudentScheduleCache studentScheduleCache;
    private SolverRestoreCacheInvalidator solverRestoreCacheInvalidator;
    private LocalSolverRestoreGate localSolverRestoreGate = new LocalSolverRestoreGate();

    @Value("${spring.datasource.url:}")
    private String datasourceUrl = "";

    @Value("${spring.datasource.username:root}")
    private String dbUsername = "root";

    @Value("${spring.datasource.password:}")
    private String dbPassword = "";

    @Value("${app.backup.db-name:}")
    private String configuredDbName = "";

    @Value("${app.backup.mysqldump-path:C:\\xampp\\mysql\\bin\\mysqldump.exe}")
    private String mysqldumpPath = "C:\\xampp\\mysql\\bin\\mysqldump.exe";

    @Value("${app.backup.mysql-path:C:\\xampp\\mysql\\bin\\mysql.exe}")
    private String mysqlClientPath = "C:\\xampp\\mysql\\bin\\mysql.exe";

    @Autowired
    private org.springframework.core.env.Environment deploymentEnvironment;

    @Value("${app.backup.native-tls-ca:}")
    private String nativeTlsCa = "";
    @Value("${app.backup.native-mysql-sha256:}")
    private String nativeMysqlSha256 = "";
    @Value("${app.backup.native-mysqldump-sha256:}")
    private String nativeMysqldumpSha256 = "";
    @Value("${app.backup.native-client-version:}")
    private String nativeClientVersion = "";

    private boolean requiresProductionNativeTls() {
        return deploymentEnvironment != null && deploymentEnvironment.acceptsProfiles(
                org.springframework.core.env.Profiles.of("production"));
    }

    private record PinnedNativeClients(File dump, File restore, Path ca) {}

    /** Validate both required native executables before any production snapshot/restore pipeline. */
    private PinnedNativeClients requireProductionNativeClients() {
        if (!requiresProductionNativeTls()) return null;
        try {
            if (dbPassword == null || dbPassword.isBlank()) throw new IllegalArgumentException("Missing credential.");
            Path ca = MysqlBackupCommand.canonicalRegularFile(nativeTlsCa);
            File dump = MysqlBackupCommand.requirePinnedMariaDbClient(mysqldumpPath, nativeMysqldumpSha256, nativeClientVersion);
            File restore = MysqlBackupCommand.requirePinnedMariaDbClient(mysqlClientPath, nativeMysqlSha256, nativeClientVersion);
            MysqlBackupCommand.requireVerifiedTlsConnection(restore, resolveDbHost(), resolveDbPort(), dbUsername,
                    resolveDatabaseName(), dbPassword, ca);
            return new PinnedNativeClients(dump, restore, ca);
        } catch (IOException | RuntimeException invalid) {
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE.value(),
                    "Native backup/restore TLS configuration or MariaDB client identity is not verified.");
        }
    }

    // Fixture hooks are deliberately not Spring injection points.
    public void setSystemBackupRepository(SystemBackupRepository systemBackupRepository) {
        this.systemBackupRepository = systemBackupRepository;
    }

    void setAuthSessionService(AuthSessionService authSessions) {
        this.authSessions = authSessions;
    }

    void setStudentScheduleCache(StudentScheduleCache studentScheduleCache) {
        this.studentScheduleCache = studentScheduleCache;
    }

    void setSolverRestoreCacheInvalidator(SolverRestoreCacheInvalidator invalidator) {
        this.solverRestoreCacheInvalidator = invalidator;
    }

    void setLocalSolverRestoreGate(LocalSolverRestoreGate gate) {
        this.localSolverRestoreGate = gate;
    }

    public void setUserRepository(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public void setPasswordEncoder(PasswordEncoder passwordEncoder) {
        this.passwordEncoder = passwordEncoder;
    }

    public void setAuditLogService(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    public void setDataSource(javax.sql.DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @PersistenceContext
    public void setEntityManager(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public String performDatabaseBackup() {
        BackupRecordDTO record = createBackup("MANUAL", "admin", null);
        return "Sao lưu CSDL thành công: " + record.getFileName() + " (SHA-256: " + record.getSha256() + ")";
    }

    public BackupRecordDTO createBackup(String backupType, String createdBy, String note) {
        requireProductionNativeClients();
        try (var backup = localSolverRestoreGate.acquireBackup()) {
            return createBackupInternal(backupType, createdBy, note, null);
        }
    }

    private BackupRecordDTO createBackupInternal(String backupType, String createdBy, String note,
            Long protectedBackupId) {
        try {
            String timestamp = backupFiles.timestamp(LocalDateTime.now());
            File dir = resolveBackupDir();
            String safeType = (backupType != null && !backupType.isBlank()) ? backupType.toUpperCase() : "MANUAL";
            File backupFile = backupFiles.nextFile(dir, timestamp, System::nanoTime);
            String backupFileName = backupFile.getName();

            log.info("Bắt đầu tiến trình sao lưu CSDL ({}) vào file: {}", safeType, backupFile.getAbsolutePath());

            String sha256;
            long sizeBytes;
            try {
                String backupSchema = captureBackupSchemaFingerprint();
                if (!tryRunMysqldump(backupFile)) {
                    throw new BusinessException(
                            "Sao lưu CSDL thất bại: không thể thực thi mysqldump để kết xuất dữ liệu thật.");
                }
                requireCurrentBackupSchema(backupSchema);
                backupFiles.attestBackupSchema(backupFile, backupSchema);
                backupFiles.attestSessionlessDump(backupFile);
                sha256 = calculateSHA256(backupFile);
                sizeBytes = backupFiles.size(backupFile);
            } catch (Exception preparationFailure) {
                // This path was atomically reserved by this call and no catalog operation ran.
                try {
                    backupFiles.deleteIfExists(backupFile);
                } catch (IOException cleanupFailure) {
                    preparationFailure.addSuppressed(cleanupFailure);
                }
                throw preparationFailure;
            }
            String actor = (createdBy != null && !createdBy.isBlank()) ? createdBy : "system";

            SystemBackup savedEntity = null;
            if (systemBackupRepository != null) {
                savedEntity = systemBackupRepository.save(SystemBackup.builder()
                        .fileName(backupFileName)
                        .filePath(backupFile.getAbsolutePath())
                        .fileSize(sizeBytes)
                        .backupType(safeType)
                        .createdBy(actor)
                        .sha256Checksum(sha256)
                        .note(note)
                        .createdAt(LocalDateTime.now())
                        .build());
                enforceBackupRetentionPolicy(protectedBackupId);
            }

            recordAudit("DATABASE_BACKUP", backupFileName, null,
                    "{\"type\":\"" + safeType + "\",\"sha256\":\"" + sha256 + "\",\"size\":" + sizeBytes + "}");

            log.info("Sao lưu CSDL thành công: {} (SHA-256: {})", backupFileName, sha256);

            return BackupRecordDTO.builder()
                    .id(savedEntity != null && savedEntity.getId() != null ? savedEntity.getId() : 0L)
                    .fileName(backupFileName)
                    .createdAt(LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
                    .sizeLabel(SystemBackupMetadata.displaySize(sizeBytes))
                    .backupType(safeType)
                    .createdBy(actor)
                    .sha256(sha256)
                    .note(note)
                    .build();
        } catch (Exception e) {
            log.error("Lỗi trong quá trình sao lưu CSDL", e);
            throw new BusinessException("Sao lưu CSDL thất bại: " + e.getMessage());
        }
    }

    /**
     * ESS-198: Sao lưu tự động lúc 00:00 hàng ngày và tự động giữ tối đa 7 bản gần
     * nhất.
     */
    @Scheduled(cron = "0 0 0 * * *", zone = "${app.timezone:Asia/Ho_Chi_Minh}")
    public void runScheduledDailyBackup() {
        log.info("[Scheduled Backup 00:00] Bắt đầu sao lưu tự động định kỳ...");
        createBackup("SCHEDULED", "system", "Sao lưu định kỳ tự động 00:00");
    }

    public BackupOverviewDTO getBackupOverview() {
        List<BackupRecordDTO> items = Collections.emptyList();
        if (systemBackupRepository != null) {
            items = systemBackupRepository.findAllByOrderByCreatedAtDesc().stream()
                    .map(SystemBackupMetadata::toRecord)
                    .toList();
        }
        return BackupOverviewDTO.builder()
                .maintenanceMode(isMaintenanceMode())
                .items(items)
                .build();
    }


    /** MVC-only download of unchanged, managed and attested catalog bytes; no SQL execution. */
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public VerifiedBackupDownload openVerifiedDownload(Long id) {
        try (var lease = localSolverRestoreGate.acquireBackup()) {
            if (isMaintenanceMode()) {
                throw new BackupEligibilityException(409, BackupEligibilityException.Reason.MAINTENANCE,
                        "Hệ thống đang bảo trì.");
            }
            if (id == null || id <= 0 || systemBackupRepository == null) {
                throw new BackupEligibilityException(404, BackupEligibilityException.Reason.CATALOG,
                        "Không tìm thấy bản sao trong danh mục.");
            }
            SystemBackup record = systemBackupRepository.findById(id).orElseThrow(() ->
                    new BackupEligibilityException(404, BackupEligibilityException.Reason.CATALOG,
                            "Không tìm thấy bản sao trong danh mục."));
            String name = record.getFileName();
            if (name == null || !name.matches("backup_ess_[0-9]{8}_[0-9]{6}(?:_?[0-9]{4})?\\.sql")) {
                throw invalidDownloadFile();
            }
            // Path comes ONLY from the managed catalog, never from an HTTP filename.
            Path root = resolveBackupDir().toPath().toAbsolutePath().normalize();
            Path file;
            try {
                file = root.resolve(name);
                Path actual = Path.of(record.getFilePath()).toAbsolutePath().normalize();
                if (!file.equals(actual) || !root.equals(root.toRealPath()) || Files.isSymbolicLink(file)
                        || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                        || !file.equals(file.toRealPath())) throw invalidDownloadFile();
            } catch (IOException | IllegalArgumentException | NullPointerException | SecurityException failure) {
                throw invalidDownloadFile();
            }
            BackupFileStore.StagedRestore stage = backupFiles.stageRestore(file.toFile());
            try {
                String digest = calculateSHA256(stage.file());
                long size = Files.size(stage.file().toPath());
                if (size != record.getFileSize() || record.getSha256Checksum() == null
                        || !digest.equalsIgnoreCase(record.getSha256Checksum())) {
                    throw new BackupEligibilityException(409, BackupEligibilityException.Reason.CHECKSUM,
                            "Tệp không còn khớp SHA-256 hoặc kích thước trong danh mục.");
                }
                // Historical schema may still be downloaded for isolated archival use.
                // Restore retains its strict current-schema equality check.
                requireRestorableBackup(stage.file());
                InputStream bytes = Files.newInputStream(stage.file().toPath());
                return new VerifiedBackupDownload(name, size, bytes, stage);
            } catch (IOException failure) {
                stage.close();
                throw invalidDownloadFile();
            } catch (RuntimeException failure) {
                stage.close();
                throw failure;
            }
        }
    }

    private BackupEligibilityException invalidDownloadFile() {
        return new BackupEligibilityException(409, BackupEligibilityException.Reason.FILE,
                "Tệp sao lưu không tồn tại hoặc không thuộc kho sao lưu của hệ thống.");
    }

    public static final class VerifiedBackupDownload implements AutoCloseable {
        private final String fileName;
        private final long size;
        private final InputStream bytes;
        private final BackupFileStore.StagedRestore stage;

        private VerifiedBackupDownload(String fileName, long size, InputStream bytes, BackupFileStore.StagedRestore stage) {
            this.fileName = fileName;
            this.size = size;
            this.bytes = bytes;
            this.stage = stage;
        }
        public String fileName() { return fileName; }
        public long size() { return size; }
        public void writeTo(OutputStream target) throws IOException { bytes.transferTo(target); }
        @Override public void close() throws IOException {
            try { bytes.close(); } finally { stage.close(); }
        }
    }

    /**
     * ESS-199: Quy trình Khôi phục đa bước an toàn:
     * 1. Xác thực 2FA: Kiểm tra mật khẩu Admin (BCrypt) + chuỗi chính xác
     * "CONFIRM_RESTORE".
     * 2. Kiểm tra toàn vẹn SHA-256 của file backup trước khi ghi đè.
     * 3. Tự động tạo Snapshot Rollback Point trước khi restore.
     * 4. Bật Maintenance Mode (HTTP 503 cho non-Admin), thực thi restore, tắt
     * Maintenance Mode chỉ khi restore hoặc hoàn tác và kiểm tra danh mục đã hoàn tất.
     */
    public void restoreFromBackupId(Long backupId, String adminUsername, String adminPassword,
            String confirmationToken) {

        validateRestoreAuthorization(adminUsername, adminPassword, confirmationToken);
        if (systemBackupRepository == null) {
            throw new BusinessException("Kho lưu trữ lịch sử sao lưu chưa sẵn sàng.");
        }
        SystemBackup backup = systemBackupRepository.findById(backupId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy bản sao lưu với ID: " + backupId));

        File backupFile = new File(backup.getFilePath());
        if (!backupFiles.exists(backupFile)) {
            throw new BackupEligibilityException(400, BackupEligibilityException.Reason.FILE, "File sao lưu không còn tồn tại trên máy chủ: " + backup.getFileName());
        }

        try (var staged = backupFiles.stageRestore(backupFile)) {
            String actualChecksum = calculateSHA256(staged.file());
            if (!actualChecksum.equalsIgnoreCase(backup.getSha256Checksum())) {
                throw new BackupEligibilityException(HttpStatus.BAD_REQUEST.value(), BackupEligibilityException.Reason.CHECKSUM,
                        "Kiểm tra toàn vẹn SHA-256 thất bại! File sao lưu đã bị thay đổi hoặc hư hỏng.");
            }
            String backupSchema = requireRestorableBackup(staged.file());
            executeSafeRestorePipeline(staged.file(), backup.getFileName(), backupId, adminUsername, actualChecksum,
                    backupSchema);
        }
    }

    public void restoreFromUploadedSql(
            File uploadedSqlFile,
            String originalFilename,
            String adminUsername,
            String adminPassword,
            String confirmationToken) {
        if (uploadedSqlFile == null || !backupFiles.exists(uploadedSqlFile) || backupFiles.size(uploadedSqlFile) == 0) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "File khôi phục cơ sở dữ liệu không hợp lệ hoặc rỗng.");
        }
        validateRestoreAuthorization(adminUsername, adminPassword, confirmationToken);
        String targetLabel = (originalFilename != null && !originalFilename.isBlank())
                ? originalFilename.trim()
                : uploadedSqlFile.getName();
        try (var staged = backupFiles.stageRestore(uploadedSqlFile)) {
            String checksum = calculateSHA256(staged.file());
            if (systemBackupRepository == null || !systemBackupRepository.existsBySha256ChecksumIgnoreCase(checksum)) {
                throw new BackupEligibilityException(HttpStatus.CONFLICT.value(), BackupEligibilityException.Reason.CATALOG, unverifiedSessionlessBackup().getMessage());
            }
            String backupSchema = requireRestorableBackup(staged.file());
            executeSafeRestorePipeline(staged.file(), targetLabel, null, adminUsername, checksum, backupSchema);
        }
    }

    private String requireRestorableBackup(File backup) {
        if (!backupFiles.hasSessionlessAttestation(backup)) throw unverifiedSessionlessBackup();
        requireFlywayHistoryFree(backup);
        String verified = backupFiles.backupSchemaFingerprint(backup);
        if (verified == null) throw incompatibleBackupSchema();
        return verified;
    }

    protected String captureBackupSchemaFingerprint() {
        try {
            return BackupSchemaFingerprint.capture(dataSource, resolveDatabaseName());
        } catch (java.sql.SQLException | IllegalArgumentException failure) {
            log.warn("Could not confirm current backup schema", failure);
            throw incompatibleBackupSchema();
        }
    }

    private void requireCurrentBackupSchema(String expected) {
        if (!expected.equals(captureBackupSchemaFingerprint())) throw incompatibleBackupSchema();
    }

    private BusinessException incompatibleBackupSchema() {
        return new BackupEligibilityException(HttpStatus.CONFLICT.value(), BackupEligibilityException.Reason.SCHEMA,
                "Không thể xác minh bản sao lưu dùng cùng phiên bản cấu trúc cơ sở dữ liệu. "
                + "Hãy tạo bản sao mới hoặc kiểm tra và chuyển đổi bản sao cũ trong môi trường cô lập.");
    }

    private void requireFlywayHistoryFree(File backup) {
        try {
            if (!backupFiles.mentionsFlywaySchemaHistory(backup)) return;
        } catch (IOException failure) {
            log.warn("Could not verify that backup omits Flyway metadata", failure);
        }
        throw new BackupEligibilityException(HttpStatus.CONFLICT.value(), BackupEligibilityException.Reason.FLYWAY,
                "Không thể khôi phục bản sao chứa hoặc chưa xác minh được metadata Flyway (flyway_schema_history). "
                + "Hãy dùng bản sao đã xác minh không chứa metadata Flyway hoặc tạo lại bản sao trong môi trường cô lập.");
    }

    private BusinessException unverifiedSessionlessBackup() {
        return new BackupEligibilityException(HttpStatus.CONFLICT.value(), BackupEligibilityException.Reason.SESSION_DATA,
                "Chưa xác minh được bản sao lưu không chứa dữ liệu phiên. Hãy chọn bản sao được tạo và xác minh trong danh mục.");
    }

    private void validateRestoreAuthorization(String adminUsername, String adminPassword, String confirmationToken) {
        if (!REQUIRED_CONFIRMATION_TOKEN.equals(confirmationToken)) {
            throw new BackupEligibilityException(HttpStatus.BAD_REQUEST.value(), BackupEligibilityException.Reason.CONFIRMATION,
                    "Chuỗi xác nhận không hợp lệ. Vui lòng nhập chính xác 'CONFIRM_RESTORE'.");
        }
        if (adminPassword == null || adminPassword.isBlank()) {
            throw new BackupEligibilityException(HttpStatus.BAD_REQUEST.value(), BackupEligibilityException.Reason.PASSWORD, "Vui lòng nhập lại mật khẩu Quản trị viên.");
        }
        if (!com.ess.modules.auth.service.PasswordInputPolicy.isWithinBcryptLimit(adminPassword)) {
            throw new BusinessException(HttpStatus.FORBIDDEN.value(),
                    "Mật khẩu Quản trị viên không chính xác. Từ chối khôi phục CSDL.");
        }
        if (userRepository != null && passwordEncoder != null) {
            User admin = userRepository.findByUsername(adminUsername)
                    .orElseThrow(() -> new BusinessException(HttpStatus.FORBIDDEN.value(),
                            "Không xác thực được tài khoản Quản trị viên."));
            if (!passwordEncoder.matches(adminPassword, admin.getPasswordHash())) {
                throw new BusinessException(HttpStatus.FORBIDDEN.value(),
                        "Mật khẩu Quản trị viên không chính xác. Từ chối khôi phục CSDL.");
            }
        }
    }

    private void executeSafeRestorePipeline(
            File sourceSqlFile,
            String targetName,
            Long protectedBackupId,
            String adminUsername,
            String sourceChecksum,
            String expectedSchema) {
        requireProductionNativeClients();
        try (var restore = localSolverRestoreGate.acquireRestore()) {
            requireCurrentBackupSchema(expectedSchema);
            try {
                restoreUnderLocalExclusion(sourceSqlFile, targetName, protectedBackupId, adminUsername, sourceChecksum,
                        expectedSchema);
            } finally {
                if (maintenanceMode.get() == MaintenanceState.RECOVERY_REQUIRED) restore.retainForRecovery();
            }
        }
    }

    private void restoreUnderLocalExclusion(
            File sourceSqlFile,
            String targetName,
            Long protectedBackupId,
            String adminUsername,
            String sourceChecksum,
            String expectedSchema) {
        BackupRecordDTO rollbackSnapshot;
        String rollbackFilePath;
        if (!maintenanceMode.compareAndSet(MaintenanceState.AVAILABLE, MaintenanceState.RESTORING)) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Hệ thống đang trong tiến trình khôi phục CSDL (Maintenance Mode). Vui lòng đợi tiến trình hiện tại hoàn tất.");
        }
        log.info("Chế độ bảo trì hệ thống (Maintenance Mode) đã chuyển sang: BẬT");
        boolean databaseVerified = true; // No import has been attempted during preparation.
        boolean nativeImportAttempted = false;
        boolean targetRestored = false;
        String rollbackAuditName = null;
        RestoreRecoveryMarker recoveryMarker = null;
        AuthSessionRestoreGate.RestorePermit permit = null;
        try {
            if (authSessions == null) {
                throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE.value(),
                        "Chưa xác nhận được kho phiên; không thực hiện khôi phục.");
            }
            // RESTORING was published above. Drain in a short REQUIRES_NEW transaction.
            // Its DB lock is released before native backup/restore/DDL begins.
            if (schedulingPolicyGate != null) schedulingPolicyGate.drainForRestore();
            // No new sessions may be issued while restore storage is being verified.
            permit = authSessions.pauseIssuanceForRestore();
            databaseVerified = false;
            Path backupDirectory;
            try {
                backupDirectory = resolveBackupDir().toPath();
                RestoreRecoveryMarker.requireAbsent(backupDirectory);
            } catch (IOException | SecurityException storageFailure) {
                throw restoreRecoveryStorageUnavailable();
            }
            // No native import has started and the configured backup storage was verified.
            databaseVerified = true;
            rollbackSnapshot = createBackupInternal("MANUAL", adminUsername,
                    "Auto Snapshot Rollback Point trước khi restore "
                            + (protectedBackupId != null ? "#" + protectedBackupId : targetName),
                    protectedBackupId);
            rollbackAuditName = rollbackSnapshot.getFileName();
            File rollbackFile = backupDirectory.resolve(rollbackAuditName).toFile();
            rollbackFilePath = rollbackFile.getAbsolutePath();
            verifyRecoverySnapshot(rollbackFile, rollbackSnapshot, expectedSchema);
            log.info("Đã tạo Snapshot Rollback Point: {}", rollbackSnapshot.getFileName());

            List<SystemBackup> preRestoreCatalog = systemBackupRepository != null
                    ? systemBackupRepository.findAllByOrderByCreatedAtDesc().stream()
                            .map(SystemBackupMetadata::copyForRestore)
                            .toList()
                    : Collections.emptyList();

            requireCurrentBackupSchema(expectedSchema);

            // Preserve the witness outside the database before any restore-phase database writes.
            try {
                recoveryMarker = RestoreRecoveryMarker.begin(backupDirectory);
            } catch (IOException | SecurityException storageFailure) {
                databaseVerified = false;
                throw restoreRecoveryStorageUnavailable();
            }
            // The original schema is still verified if pre-revocation rejects before any native import.
            confirmSessionsRevoked(targetName, "AUTH_SESSIONS_PRE_RESTORE_UNVERIFIED");
            databaseVerified = false;
            nativeImportAttempted = true;
            try {
                performDatabaseRestore(sourceSqlFile.getAbsolutePath());
                requireCurrentBackupSchema(expectedSchema);
            } catch (RestoreProcessUnconfirmed uncertain) {
                recordAudit("DATABASE_RESTORE_FAILED", targetName, null,
                        "{\"stage\":\"RESTORE_PROCESS_UNCONFIRMED\"}");
                throw uncertain;
            } catch (RuntimeException restoreFailure) {
                log.error("Restore từ {} thất bại, tiến hành khôi phục tự động về Snapshot Rollback Point {}: {}",
                        targetName, rollbackSnapshot.getFileName(), restoreFailure.getMessage());
                boolean rollbackSucceeded = false;
                try {
                    verifyRecoverySnapshot(rollbackFile, rollbackSnapshot, expectedSchema);
                    performDatabaseRestore(rollbackFilePath);
                    requireCurrentBackupSchema(expectedSchema);
                    confirmSessionsRevoked(targetName, "AUTH_SESSIONS_ROLLBACK_UNVERIFIED");
                    resyncBackupCatalogAfterRestore(preRestoreCatalog);
                    rollbackSucceeded = true;
                    databaseVerified = true;
                } catch (RuntimeException rbEx) {
                    log.error("Chưa xác nhận được hoàn tác từ snapshot; hệ thống vẫn ở chế độ bảo trì.");
                }
                if (!rollbackSucceeded) {
                    // A failed native import can already have recreated audit rows with reused IDs.
                    // Successful reconciliation normally clears these managed entities before the audit.
                    try {
                        clearRestorePersistenceContext();
                    } catch (RuntimeException unavailableContext) {
                        log.warn("Không thể làm mới trạng thái lưu audit sau hoàn tác thất bại.");
                    }
                }
                recordAudit("DATABASE_RESTORE_ROLLBACK", targetName,
                        "{\"failedTarget\":\"" + targetName + "\"}",
                        "{\"rollbackSnapshot\":\"" + rollbackSnapshot.getFileName() + "\",\"rollbackSucceeded\":"
                                + rollbackSucceeded + "}");
                throw new BusinessException("Khôi phục CSDL thất bại"
                        + (rollbackSucceeded
                                ? " và hệ thống đã tự động hoàn tác về điểm chốt " + rollbackSnapshot.getFileName()
                                : ". Chưa xác nhận hoàn tác; hệ thống vẫn bảo trì.")
                        + (rollbackSucceeded ? ": " + restoreFailure.getMessage() : ""));
            }

            confirmSessionsRevoked(targetName, "AUTH_SESSIONS_POST_RESTORE_UNVERIFIED");
            try {
                resyncBackupCatalogAfterRestore(preRestoreCatalog);
            } catch (RuntimeException catalogFailure) {
                recordAudit("DATABASE_RESTORE_FAILED", targetName, null,
                        "{\"stage\":\"CATALOG_UNVERIFIED\"}");
                throw new BusinessException("Đã áp dụng bản sao lưu nhưng chưa xác nhận danh mục. Hệ thống vẫn bảo trì.");
            }
            databaseVerified = true;
            targetRestored = true;
        } finally {
            try {
                try {
                    // Native import/rollback can reuse persisted IDs without application cache eviction.
                    // Clear local projections even when a native write could not be confirmed, before reopening.
                    if (nativeImportAttempted) {
                        try {
                            if (studentScheduleCache != null) studentScheduleCache.evictAll();
                        } finally {
                            if (solverRestoreCacheInvalidator != null) solverRestoreCacheInvalidator.evictAfterImport();
                        }
                    }
                    if (databaseVerified && recoveryMarker != null) {
                        try {
                            recoveryMarker.clearVerified();
                        } catch (IOException | SecurityException storageFailure) {
                            throw restoreRecoveryStorageUnavailable();
                        }
                    }
                    if (targetRestored) {
                        recordAudit("DATABASE_RESTORE", targetName,
                                "{\"rollbackSnapshot\":\"" + rollbackAuditName + "\"}",
                                "{\"restoredTarget\":\"" + targetName + "\",\"sha256\":\""
                                        + sourceChecksum + "\"}");
                    }
                } catch (RuntimeException | Error verificationFailure) {
                    databaseVerified = false;
                    throw verificationFailure;
                } finally {
                    if (permit != null) {
                        try {
                            permit.finish(databaseVerified);
                        } finally {
                            permit.close();
                        }
                    }
                }
            } catch (RuntimeException | Error gateFailure) {
                databaseVerified = false;
                throw gateFailure;
            } finally {
                maintenanceMode.set(databaseVerified ? MaintenanceState.AVAILABLE : MaintenanceState.RECOVERY_REQUIRED);
            }
        }
    }

    private BusinessException restoreRecoveryStorageUnavailable() {
        log.error("ESS_RESTORE_RECOVERY_REQUIRED: restore marker storage could not be confirmed.");
        return new BusinessException(HttpStatus.SERVICE_UNAVAILABLE.value(),
                "Không xác nhận được trạng thái khôi phục an toàn; hệ thống vẫn bảo trì.");
    }

    private void confirmSessionsRevoked(String targetName, String stage) {
        try {
            authSessions.revokeAllSessionsAfterRestore();
        } catch (RuntimeException failure) {
            recordAudit("DATABASE_RESTORE_FAILED", targetName, null, "{\"stage\":\"" + stage + "\"}");
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE.value(),
                    "Chưa xác nhận được việc thu hồi phiên; không thể hoàn tất khôi phục.");
        }
    }

    private void verifyRecoverySnapshot(File file, BackupRecordDTO snapshot, String expectedSchema) {
        if (!backupFiles.isFile(file) || backupFiles.size(file) == 0 || !calculateSHA256(file).equalsIgnoreCase(snapshot.getSha256())
                || !backupFiles.hasSessionlessAttestation(file)) {
            throw new BusinessException("Không xác nhận được tệp snapshot khôi phục.");
        }
        if (!expectedSchema.equals(requireRestorableBackup(file))) throw incompatibleBackupSchema();
    }

    protected void performDatabaseRestore(String backupFilePath) {
        if (!isMaintenanceMode()) {
            log.warn("Cảnh báo: Khôi phục CSDL khi hệ thống chưa bật Chế độ bảo trì (Maintenance Mode).");
        }
        File file = new File(backupFilePath);
        if (!backupFiles.exists(file)) {
            throw new BusinessException("File sao lưu không tồn tại: " + backupFilePath);
        }
        try {
            String activeDb = resolveDatabaseName();
            String host = resolveDbHost();
            String port = resolveDbPort();
            log.info("Bắt đầu khôi phục CSDL '{}' từ file: {}", activeDb, file.getAbsolutePath());

            PinnedNativeClients pinned = requireProductionNativeClients();
            File mysqlExe = pinned != null ? pinned.restore() : MysqlBackupCommand.resolveExecutable(mysqlClientPath, "mysql");
            if (mysqlExe == null) {
                throw new BusinessException("Không tìm thấy công cụ mysql client để thực thi khôi phục CSDL.");
            }
            ProcessBuilder pb = pinned == null
                    ? MysqlBackupCommand.forRestore(mysqlExe, host, port, dbUsername, activeDb, dbPassword, file)
                    : MysqlBackupCommand.verifiedTlsRestore(mysqlExe, host, port, dbUsername, activeDb, dbPassword, file, pinned.ca());
            mysqlBackupProcess.restore(pb, this::startRestoreProcess);
            log.info("Khôi phục CSDL '{}' hoàn tất thành công.", activeDb);
        } catch (BusinessException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new BusinessException("Không xác nhận được kết quả công cụ mysql.");
        }
    }

    protected Process startRestoreProcess(ProcessBuilder builder) throws IOException {
        return builder.start();
    }

    public void setMaintenanceMode(boolean enabled) {
        maintenanceMode.updateAndGet(state -> {
            if (state == MaintenanceState.RESTORING || state == MaintenanceState.RECOVERY_REQUIRED) {
                if (!enabled) {
                    throw new BusinessException(HttpStatus.CONFLICT.value(),
                            "Chưa xác nhận khôi phục an toàn; hệ thống vẫn bảo trì.");
                }
                return state;
            }
            return enabled ? MaintenanceState.MANUAL : MaintenanceState.AVAILABLE;
        });
        log.info("Chế độ bảo trì hệ thống (Maintenance Mode) đã chuyển sang: {}", enabled ? "BẬT" : "TẮT");
    }

    /** Internal local-only coordination: native restore has closed policy admission. */
    public boolean isRestoreInProgress() {
        return maintenanceMode.get() == MaintenanceState.RESTORING;
    }

    public boolean isMaintenanceMode() {
        return maintenanceMode.get() != MaintenanceState.AVAILABLE;
    }

    public String calculateSHA256(File file) {
        return backupFiles.calculateSha256(file);
    }

    private void enforceBackupRetentionPolicy(Long protectedBackupId) {
        if (systemBackupRepository == null)
            return;
        List<SystemBackup> all = systemBackupRepository.findAllByOrderByCreatedAtDesc();
        if (all.size() <= MAX_RETAINED_BACKUPS)
            return;
        int excess = all.size() - MAX_RETAINED_BACKUPS;
        for (int i = all.size() - 1; i >= 0 && excess > 0; i--) {
            SystemBackup old = all.get(i);
            if (protectedBackupId != null && protectedBackupId.equals(old.getId())) {
                continue;
            }
            try {
                backupFiles.deleteIfExists(new File(old.getFilePath()));
            } catch (Exception ignored) {
            }
            systemBackupRepository.delete(old);
            excess--;
            log.info("[Retention Policy] Đã dọn bản sao lưu cũ: {}", old.getFileName());
        }
    }

    public String resolveDatabaseName() {
        if (configuredDbName != null && !configuredDbName.isBlank()) {
            return configuredDbName.trim();
        }
        String effectiveUrl = resolveEffectiveDatasourceUrl();
        if (effectiveUrl != null && !effectiveUrl.isBlank()) {
            String stripped = effectiveUrl;
            int qIdx = stripped.indexOf('?');
            if (qIdx >= 0) {
                stripped = stripped.substring(0, qIdx);
            }
            int lastSlash = stripped.lastIndexOf('/');
            if (lastSlash >= 0 && lastSlash + 1 < stripped.length()) {
                String parsed = stripped.substring(lastSlash + 1).trim();
                if (!parsed.isBlank()) {
                    return parsed;
                }
            }
        }
        String envDb = System.getenv("DB_NAME");
        return (envDb != null && !envDb.isBlank()) ? envDb.trim() : "exam_scheduling";
    }

    private String resolveEffectiveDatasourceUrl() {
        if (dataSource != null) {
            try (java.sql.Connection conn = dataSource.getConnection()) {
                String liveUrl = conn.getMetaData().getURL();
                if (liveUrl != null && !liveUrl.isBlank()) {
                    return liveUrl;
                }
            } catch (Exception ignored) {
            }
        }
        return datasourceUrl;
    }

    private String resolveDbHost() {
        String effectiveUrl = resolveEffectiveDatasourceUrl();
        if (effectiveUrl != null && effectiveUrl.contains("://")) {
            String after = effectiveUrl.substring(effectiveUrl.indexOf("://") + 3);
            int slash = after.indexOf('/');
            String hostPort = slash > 0 ? after.substring(0, slash) : after;
            int colon = hostPort.indexOf(':');
            return colon > 0 ? hostPort.substring(0, colon) : hostPort;
        }
        return "localhost";
    }

    private String resolveDbPort() {
        String effectiveUrl = resolveEffectiveDatasourceUrl();
        if (effectiveUrl != null && effectiveUrl.contains("://")) {
            String after = effectiveUrl.substring(effectiveUrl.indexOf("://") + 3);
            int slash = after.indexOf('/');
            String hostPort = slash > 0 ? after.substring(0, slash) : after;
            int colon = hostPort.indexOf(':');
            if (colon > 0 && colon + 1 < hostPort.length()) {
                return hostPort.substring(colon + 1);
            }
        }
        return "3306";
    }

    private void clearRestorePersistenceContext() {
        // External mysql restore can replace table rows and reset AUTO_INCREMENT IDs.
        if (entityManager != null) {
            entityManager.clear();
        }
    }

    private void resyncBackupCatalogAfterRestore(List<SystemBackup> preRestoreCatalog) {
        if (systemBackupRepository == null) {
            return;
        }
        clearRestorePersistenceContext();
        // 1. Đối chiếu hai chiều: xóa mọi bản ghi trong DB trỏ tới file không còn tồn
        // tại trên đĩa
        java.util.Set<String> existingPaths = new java.util.HashSet<>();
        for (SystemBackup b : systemBackupRepository.findAllByOrderByCreatedAtDesc()) {
            if (b.getFilePath() == null || !backupFiles.exists(new File(b.getFilePath()))) {
                systemBackupRepository.delete(b);
            } else {
                existingPaths.add(b.getFilePath());
            }
        }
        // 2. Bổ sung lại các bản backup/rollback snapshot vẫn còn file thật trên đĩa
        // nhưng bị bản dump cũ ghi đè mất
        if (preRestoreCatalog != null) {
            for (SystemBackup candidate : preRestoreCatalog) {
                if (candidate.getFilePath() != null
                        && !existingPaths.contains(candidate.getFilePath())
                        && backupFiles.exists(new File(candidate.getFilePath()))) {
                    systemBackupRepository.save(candidate);
                    existingPaths.add(candidate.getFilePath());
                }
            }
        }
        // 3. Áp dụng lại chính sách giữ tối đa 7 bản sao lưu gần nhất
        enforceBackupRetentionPolicy(null);
    }

    protected boolean tryRunMysqldump(File targetFile) {
        try {
            PinnedNativeClients pinned = requireProductionNativeClients();
            File exe = pinned != null ? pinned.dump() : MysqlBackupCommand.resolveExecutable(mysqldumpPath, "mysqldump");
            if (exe == null) {
                return false;
            }
            String activeDb = resolveDatabaseName();
            ProcessBuilder pb = pinned == null
                    ? MysqlBackupCommand.forDump(exe, resolveDbHost(), resolveDbPort(), dbUsername, activeDb, dbPassword, targetFile)
                    : MysqlBackupCommand.verifiedTlsDump(exe, resolveDbHost(), resolveDbPort(), dbUsername, activeDb, dbPassword, targetFile, pinned.ca());
            return mysqlBackupProcess.dump(pb, targetFile);
        } catch (Exception e) {
            log.debug("mysqldump không khả dụng trong môi trường hiện tại, chuyển sang snapshot SQL chuẩn: {}",
                    e.getMessage());
            return false;
        }
    }

    protected File resolveBackupDir() {
        return backupFiles.directory(System.getProperty("user.dir"));
    }

    private void recordAudit(String action, String targetEntity, String beforeJson, String afterJson) {
        if (auditLogService != null) {
            try {
                auditLogService.recordAuditEntry(null, action, targetEntity, beforeJson, afterJson, null);
            } catch (Exception e) {
                log.debug("Bỏ qua ghi Audit Log trong môi trường test độc lập: {}", e.getMessage());
            }
        }
    }
}
