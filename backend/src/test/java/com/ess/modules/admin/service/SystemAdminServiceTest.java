package com.ess.modules.admin.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class SystemAdminServiceTest {

    private static final Pattern BACKUP_FILE_PATTERN = Pattern.compile("(backup_ess_\\d+_\\d+\\.sql)");
    private SystemAdminService systemAdminService;
    private Path createdBackupFile;

    @BeforeEach
    void setUp() {
        systemAdminService = new SystemAdminService() {
            @Override
            protected String captureBackupSchemaFingerprint() {
                return BackupSchemaFingerprintTest.FIXTURE;
            }

            @Override
            protected boolean tryRunMysqldump(java.io.File targetFile) {
                try {
                    Files.writeString(targetFile.toPath(), "-- MOCK SQL DUMP FOR UNIT TEST\nCREATE TABLE IF NOT EXISTS dummy(id INT);\n");
                    return true;
                } catch (Exception e) {
                    return false;
                }
            }
        };
    }

    @AfterEach
    void tearDown() throws IOException {
        if (createdBackupFile != null) {
            Files.deleteIfExists(createdBackupFile);
            Path backupsDir = createdBackupFile.getParent();
            if (backupsDir != null && Files.isDirectory(backupsDir)) {
                try (var entries = Files.list(backupsDir)) {
                    if (entries.findAny().isEmpty()) {
                        Files.deleteIfExists(backupsDir);
                    }
                }
                Path dbDir = backupsDir.getParent();
                if (dbDir != null && Files.isDirectory(dbDir)) {
                    try (var entries = Files.list(dbDir)) {
                        if (entries.findAny().isEmpty()) {
                            Files.deleteIfExists(dbDir);
                        }
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("ESS-31 / ESS-70: Kích hoạt sao lưu CSDL thành công và trả về mã SHA-256")
    void testPerformDatabaseBackup() {
        String result = systemAdminService.performDatabaseBackup();
        assertNotNull(result);
        assertTrue(result.contains("Sao lưu CSDL thành công"));
        assertTrue(result.contains("SHA-256"));

        Matcher matcher = BACKUP_FILE_PATTERN.matcher(result);
        assertTrue(matcher.find());
        createdBackupFile = Path.of("database", "backups", matcher.group(1));
        assertTrue(Files.exists(createdBackupFile));
    }

    @Test
    @DisplayName("ESS-31: Bật/tắt chế độ bảo trì (Maintenance Mode) thành công")
    void testMaintenanceMode() {
        assertFalse(systemAdminService.isMaintenanceMode());
        systemAdminService.setMaintenanceMode(true);
        assertTrue(systemAdminService.isMaintenanceMode());
        systemAdminService.setMaintenanceMode(false);
        assertFalse(systemAdminService.isMaintenanceMode());
    }
}

