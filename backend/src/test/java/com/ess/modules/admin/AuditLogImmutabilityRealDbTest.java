package com.ess.modules.admin;

import com.ess.modules.admin.entity.AuditLog;
import com.ess.modules.admin.repository.AuditLogRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@DisplayName("[ESS-51][P2] AuditLog MySQL Trigger INSERT-ONLY RealDb Integration Test")
class AuditLogImmutabilityRealDbTest {

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("MySQL triggers allow INSERT but block native SQL UPDATE and DELETE on audit_logs")
    void auditLogsTable_AllowsInsertAndBlocksNativeUpdateAndDelete() {
        AuditLog inserted = auditLogRepository.save(AuditLog.builder()
                .userId(1L)
                .action("IMMUTABILITY_TEST")
                .targetEntity("AuditLog#RealDb")
                .beforeStateJson(null)
                .afterStateJson("{\"verified\":true}")
                .ipAddress("127.0.0.1")
                .createdAt(LocalDateTime.now())
                .build());

        assertNotNull(inserted.getId(), "INSERT into audit_logs must succeed");

        Long id = inserted.getId();

        assertThrows(DataAccessException.class,
                () -> jdbcTemplate.update("UPDATE audit_logs SET action = 'TAMPERED' WHERE id = ?", id),
                "MySQL BEFORE UPDATE trigger must block native SQL UPDATE on audit_logs");

        assertThrows(DataAccessException.class,
                () -> jdbcTemplate.update("DELETE FROM audit_logs WHERE id = ?", id),
                "MySQL BEFORE DELETE trigger must block native SQL DELETE on audit_logs");

        String persistedAction = jdbcTemplate.queryForObject(
                "SELECT action FROM audit_logs WHERE id = ?", String.class, id);
        assertEquals("IMMUTABILITY_TEST", persistedAction,
                "Audit record must remain intact after blocked UPDATE/DELETE attempts");
    }
}
