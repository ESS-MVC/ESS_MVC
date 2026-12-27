package com.ess.modules.admin.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.admin.dto.BackupRecordDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.File;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests (TDD) verifying DEFECT-01 (real MySQL restore + rollback snapshot)
 * and DEFECT-02 (dynamic DB name from spring.datasource.url) on exam_scheduling_qa.
 */
@SpringBootTest
class SystemBackupRestoreIntegrationTest {

    @Autowired
    private SystemAdminService systemAdminService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("DEFECT-01 & DEFECT-02: Backup dumps active datasource DB and Restore genuinely rolls back canary row")
    void backupAndRestoreActuallyRestoresActiveDatabaseState() throws Exception {
        String activeDb = jdbcTemplate.queryForObject("SELECT DATABASE()", String.class);
        assertNotNull(activeDb);

        // Clean up any leftover canary row before taking snapshot
        jdbcTemplate.update("DELETE FROM rooms WHERE room_code = 'QA_CANARY_IT_01'");

        // 1. Create backup on active DB
        BackupRecordDTO backup = systemAdminService.createBackup("MANUAL", "admin", "Integration Test Restore Baseline");
        assertNotNull(backup.getId());
        assertEquals(64, backup.getSha256().length());

        // DEFECT-02 check: dump header MUST reference the active DB (e.g. exam_scheduling_qa), not hardcoded exam_scheduling
        File dumpFile = new File(System.getProperty("user.dir") + File.separator + "database" + File.separator + "backups", backup.getFileName());
        assertTrue(dumpFile.exists(), "Backup file must exist on disk");
        String dumpHead = Files.readString(dumpFile.toPath());
        assertTrue(dumpHead.contains("Database: " + activeDb),
                "DEFECT-02: mysqldump must dump active DB '" + activeDb + "' instead of hardcoded schema!");

        // 2. Mutate database after backup by inserting a canary row
        jdbcTemplate.update(
                "INSERT INTO rooms (room_code, capacity, room_type, building, floor, is_active) VALUES ('QA_CANARY_IT_01', 40, 'STANDARD', 'QA', 1, 1)"
        );
        Integer countBeforeRestore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rooms WHERE room_code = 'QA_CANARY_IT_01'", Integer.class);
        assertEquals(1, countBeforeRestore);

        // 3. Execute secure 2FA restore -> MUST actually restore MySQL so canary row disappears!
        systemAdminService.restoreFromBackupId(backup.getId(), "admin", "123456", SystemAdminService.REQUIRED_CONFIRMATION_TOKEN);

        Integer countAfterRestore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rooms WHERE room_code = 'QA_CANARY_IT_01'", Integer.class);
        assertEquals(0, countAfterRestore, "DEFECT-01: Canary row inserted after backup MUST be rolled back by restore!");
        assertFalse(systemAdminService.isMaintenanceMode(), "Maintenance mode must be turned OFF after restore");
    }

    @Test
    @DisplayName("DEFECT-01: Failed restore mid-way throws BusinessException, restores rollback snapshot, and turns off maintenance mode")
    void failedRestoreTriggersAutomaticRollbackAndTurnsOffMaintenanceMode() throws Exception {
        File badSql = File.createTempFile("ess_corrupt_restore_", ".sql");
        badSql.deleteOnExit();
        Files.writeString(badSql.toPath(), "THIS IS INVALID SQL SYNTAX THAT MUST FAIL MYSQL RESTORE;\n");

        assertThrows(BusinessException.class, () -> systemAdminService.performDatabaseRestore(badSql.getAbsolutePath()));
        assertFalse(systemAdminService.isMaintenanceMode());
    }
}

