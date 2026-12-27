package com.ess.modules.admin.service;

import com.ess.common.exception.BusinessException;
import com.ess.config.MaintenanceModeFilter;
import com.ess.modules.admin.dto.BackupOverviewDTO;
import com.ess.modules.admin.dto.BackupRecordDTO;
import com.ess.modules.admin.entity.SystemBackup;
import com.ess.modules.admin.repository.SystemBackupRepository;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.auth.service.AuthSessionRestoreGate;
import com.ess.modules.auth.service.AuthSessionService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.io.File;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * ESS-200: Unit Tests cho Backup/Restore đa bước (2FA CONFIRM_RESTORE), Checksum SHA-256 & MaintenanceModeFilter.
 */
@ExtendWith(MockitoExtension.class)
class SystemAdminBackupAndMaintenanceTest {

    @Mock private SystemBackupRepository backupRepository;
    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private AuditLogService auditLogService;

    private SystemAdminService service;
    private MaintenanceModeFilter filter;

    @BeforeEach
    void setUp() {
        service = new SystemAdminService() {
            @Override
            protected String captureBackupSchemaFingerprint() {
                return BackupSchemaFingerprintTest.FIXTURE;
            }

            @Override
            protected boolean tryRunMysqldump(File targetFile) {
                try {
                    Files.writeString(targetFile.toPath(), "-- MOCK SQL DUMP FOR UNIT TEST\nCREATE TABLE IF NOT EXISTS dummy(id INT);\n");
                    return true;
                } catch (Exception e) {
                    return false;
                }
            }
        };
        service.setSystemBackupRepository(backupRepository);
        service.setUserRepository(userRepository);
        service.setPasswordEncoder(passwordEncoder);
        service.setAuditLogService(auditLogService);
        filter = new MaintenanceModeFilter(service);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        service.setMaintenanceMode(false);
    }

    @Test
    @DisplayName("ESS-200: Tạo bản sao lưu thành công có mã băm SHA-256 hợp lệ 64 ký tự hex")
    void createBackupGeneratesValidSha256() {
        when(backupRepository.save(any(SystemBackup.class))).thenAnswer(inv -> {
            SystemBackup b = inv.getArgument(0);
            b.setId(10L);
            return b;
        });
        when(backupRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of());

        BackupRecordDTO record = service.createBackup("MANUAL", "admin", "Trước khi xếp lịch");

        assertNotNull(record.getSha256());
        assertEquals(64, record.getSha256().length());
        assertEquals("MANUAL", record.getBackupType());
        assertTrue(record.getFileName().endsWith(".sql"));
    }

    @Test
    @DisplayName("ESS-200: Chính sách giữ tối đa 7 bản sao lưu tự động xóa bản thứ 8 trở đi")
    void retentionPolicyDeletesBackupsBeyondSeven() {
        List<SystemBackup> eight = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            eight.add(SystemBackup.builder().id((long) i).fileName("b" + i + ".sql").filePath("nonexistent_" + i + ".sql").sha256Checksum("abc").createdAt(LocalDateTime.now().minusDays(i)).build());
        }
        when(backupRepository.save(any(SystemBackup.class))).thenAnswer(inv -> inv.getArgument(0));
        when(backupRepository.findAllByOrderByCreatedAtDesc()).thenReturn(eight);

        service.createBackup("SCHEDULED", "system", "Auto 00:00");
        verify(backupRepository, times(1)).delete(eight.get(7));
    }

    @Test
    @DisplayName("ESS-200: Từ chối Restore khi sai chuỗi xác nhận CONFIRM_RESTORE")
    void restoreRejectsWrongConfirmationToken() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.restoreFromBackupId(1L, "admin", "123456", "WRONG_TOKEN"));
        assertEquals(400, ex.getCode());
    }

    @Test
    @DisplayName("ESS-200: Từ chối Restore khi mật khẩu Admin không khớp BCrypt")
    void restoreRejectsWrongAdminPassword() {
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(User.builder().username("admin").passwordHash("$hashed").build()));
        when(passwordEncoder.matches("wrongpass", "$hashed")).thenReturn(false);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.restoreFromBackupId(1L, "admin", "wrongpass", "CONFIRM_RESTORE"));
        assertEquals(403, ex.getCode());
    }

    @Test
    void restoreRejectsOverlengthUtf8PasswordBeforeBackupLookupOrPipeline() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.restoreFromBackupId(1L, "admin", "€".repeat(25), "CONFIRM_RESTORE"));
        assertEquals(403, ex.getCode());
        assertFalse(service.isMaintenanceMode());
        verifyNoInteractions(userRepository, passwordEncoder, backupRepository, auditLogService);
    }

    @Test
    @DisplayName("ESS-200: Từ chối Restore khi file sao lưu bị thay đổi (Checksum SHA-256 không khớp)")
    void restoreRejectsCorruptedChecksumFile() throws Exception {
        File temp = Files.createTempFile("corrupted_backup_", ".sql").toFile();
        Files.writeString(temp.toPath(), "SELECT 1;");
        try {
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(User.builder().username("admin").passwordHash("$hashed").build()));
            when(passwordEncoder.matches("123456", "$hashed")).thenReturn(true);
            when(backupRepository.findById(1L)).thenReturn(Optional.of(
                    SystemBackup.builder().id(1L).fileName(temp.getName()).filePath(temp.getAbsolutePath()).sha256Checksum("0000000000000000000000000000000000000000000000000000000000000000").build()
            ));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.restoreFromBackupId(1L, "admin", "123456", "CONFIRM_RESTORE"));
            assertTrue(ex.getMessage().contains("SHA-256"));
            assertFalse(service.isMaintenanceMode());
        } finally {
            Files.deleteIfExists(temp.toPath());
        }
    }

    @Test
    @DisplayName("ESS-200: Restore thành công với 2FA đúng, SHA-256 khớp, tự tạo Snapshot Rollback và tắt Maintenance Mode")
    void restoreSucceedsCreatesRollbackSnapshotAndResetsMaintenanceMode() throws Exception {
        File temp = Files.createTempFile("valid_backup_", ".sql").toFile();
        Files.writeString(temp.toPath(), "-- VALID BACKUP\nSELECT 1;");
        BackupSchemaFingerprintTest.attestFixture(temp);
        AuthSessionService auth = mock(AuthSessionService.class);
        when(auth.pauseIssuanceForRestore()).thenReturn(mock(AuthSessionRestoreGate.RestorePermit.class));
        service.setAuthSessionService(auth);
        try {
            String validSha = service.calculateSHA256(temp);
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(User.builder().username("admin").passwordHash("$hashed").build()));
            when(passwordEncoder.matches("123456", "$hashed")).thenReturn(true);
            when(backupRepository.findById(1L)).thenReturn(Optional.of(
                    SystemBackup.builder().id(1L).fileName(temp.getName()).filePath(temp.getAbsolutePath()).sha256Checksum(validSha).build()
            ));
            when(backupRepository.save(any(SystemBackup.class))).thenAnswer(inv -> inv.getArgument(0));
            when(backupRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of());

            SystemAdminService spyService = spy(service);
            doNothing().when(spyService).performDatabaseRestore(anyString());
            spyService.restoreFromBackupId(1L, "admin", "123456", "CONFIRM_RESTORE");

            assertFalse(spyService.isMaintenanceMode(), "Maintenance Mode phải được tắt sau khi restore xong");
            verify(backupRepository, atLeastOnce()).save(any(SystemBackup.class));
            verify(spyService).performDatabaseRestore(anyString());
        } finally {
            Files.deleteIfExists(temp.toPath());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectsTrustedLegacyFlywayHistoryBeforeAnyRestoreSideEffect(boolean upload) throws Exception {
        File sql = Files.createTempFile("legacy_flyway_history_", ".sql").toFile();
        try {
            Files.writeString(sql.toPath(), "DROP TABLE IF EXISTS " + (char) 96
                    + "FLyway_Schema_History" + (char) 96 + ";\n");
            BackupSchemaFingerprintTest.attestFixture(sql);
            String checksum = service.calculateSHA256(sql);
            byte[] original = Files.readAllBytes(sql.toPath());
            when(userRepository.findByUsername("admin")).thenReturn(Optional.of(
                    User.builder().username("admin").passwordHash("$hashed").build()));
            when(passwordEncoder.matches("123456", "$hashed")).thenReturn(true);
            if (upload) {
                when(backupRepository.existsBySha256ChecksumIgnoreCase(checksum)).thenReturn(true);
            } else {
                when(backupRepository.findById(1L)).thenReturn(Optional.of(
                        SystemBackup.builder().id(1L).fileName(sql.getName()).filePath(sql.getAbsolutePath())
                                .sha256Checksum(checksum).build()));
            }
            AuthSessionService auth = mock(AuthSessionService.class);
            service.setAuthSessionService(auth);
            SystemAdminService observed = spy(service);

            BusinessException failure = assertThrows(BusinessException.class, () -> {
                if (upload) {
                    observed.restoreFromUploadedSql(sql, sql.getName(), "admin", "123456", "CONFIRM_RESTORE");
                } else {
                    observed.restoreFromBackupId(1L, "admin", "123456", "CONFIRM_RESTORE");
                }
            });

            assertEquals(409, failure.getCode());
            assertTrue(failure.getMessage().contains("flyway_schema_history"));
            assertFalse(observed.isMaintenanceMode());
            assertArrayEquals(original, Files.readAllBytes(sql.toPath()));
            verify(observed, never()).performDatabaseRestore(anyString());
            verify(observed, never()).tryRunMysqldump(any(File.class));
            verify(backupRepository, never()).save(any(SystemBackup.class));
            verifyNoInteractions(auditLogService, auth);
        } finally {
            Files.deleteIfExists(sql.toPath());
        }
    }

    @Test
    @DisplayName("ESS-200: MaintenanceModeFilter chặn người dùng thường bằng HTTP 503 khi đang bảo trì")
    void maintenanceFilterBlocksNonAdminWith503() throws Exception {
        service.setMaintenanceMode(true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("GV001", null, List.of(new SimpleGrantedAuthority("ROLE_TEACHER")))
        );

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/exam-schedules");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, res, chain);

        assertEquals(503, res.getStatus());
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    @DisplayName("ESS-200: MaintenanceModeFilter cho phép ROLE_ADMIN đi qua bình thường khi đang bảo trì")
    void maintenanceFilterAllowsAdmin() throws Exception {
        service.setMaintenanceMode(true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")))
        );

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/admin/backups");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, res, chain);

        assertEquals(200, res.getStatus());
        verify(chain, times(1)).doFilter(req, res);
    }

    @Test
    @DisplayName("ESS-200: Người dùng chỉ được tiếp tục truy cập khi hệ thống đã hết bảo trì")
    void maintenanceFilterResumesOfficerTrafficWhenMaintenanceEnds() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "officer", null, List.of(new SimpleGrantedAuthority("ROLE_EXAM_OFFICER"))));
        FilterChain chain = mock(FilterChain.class);

        service.setMaintenanceMode(true);
        MockHttpServletRequest blocked = new MockHttpServletRequest("GET", "/api/v1/exam-schedules");
        blocked.setContextPath("/api/v1");
        MockHttpServletResponse blockedResponse = new MockHttpServletResponse();

        filter.doFilter(blocked, blockedResponse, chain);
        assertEquals(503, blockedResponse.getStatus());
        verify(chain, never()).doFilter(any(), any());

        service.setMaintenanceMode(false);
        MockHttpServletRequest resumed = new MockHttpServletRequest("GET", "/api/v1/exam-schedules");
        resumed.setContextPath("/api/v1");
        MockHttpServletResponse resumedResponse = new MockHttpServletResponse();

        filter.doFilter(resumed, resumedResponse, chain);
        assertEquals(200, resumedResponse.getStatus());
        verify(chain, times(1)).doFilter(resumed, resumedResponse);
    }

    @ParameterizedTest
    @CsvSource({"POST,/auth/login", "POST,/auth/refresh-token", "POST,/auth/logout",
            "GET,/actuator/health", "HEAD,/actuator/health"})
    @DisplayName("ESS-200: Các thao tác duy trì xác thực và health check được chuyển tiếp khi bảo trì")
    void maintenanceFilterAllowsAuthEndpoints(String method, String path) throws Exception {
        service.setMaintenanceMode(true);
        MockHttpServletRequest req = new MockHttpServletRequest(method, "/api/v1" + path);
        req.setContextPath("/api/v1");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, res, chain);

        assertEquals(200, res.getStatus());
        verify(chain, times(1)).doFilter(req, res);
    }

    @ParameterizedTest
    @CsvSource({"GET,/auth/login", "POST,/actuator/health"})
    @DisplayName("ESS-200: Ngoại lệ bảo trì chỉ áp dụng với phương thức HTTP được hỗ trợ")
    void maintenanceFilterDoesNotAllowUnsupportedServiceMethods(String method, String path) throws Exception {
        service.setMaintenanceMode(true);
        MockHttpServletRequest req = new MockHttpServletRequest(method, path);
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, res, chain);

        assertEquals(503, res.getStatus());
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    @DisplayName("ESS-200: getBackupOverview trả đúng trạng thái maintenanceMode và danh sách bản backup")
    void getBackupOverviewReturnsItems() {
        when(backupRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(
                SystemBackup.builder().id(1L).fileName("b1.sql").fileSize(2048L).backupType("MANUAL").createdBy("admin").sha256Checksum("abc").createdAt(LocalDateTime.now()).build()
        ));
        BackupOverviewDTO overview = service.getBackupOverview();
        assertFalse(overview.isMaintenanceMode());
        assertEquals(1, overview.getItems().size());
        assertEquals("2.0 KB", overview.getItems().get(0).getSizeLabel());
    }
}
