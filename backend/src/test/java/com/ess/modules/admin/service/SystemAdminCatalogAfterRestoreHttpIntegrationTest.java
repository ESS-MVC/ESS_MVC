package com.ess.modules.admin.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@EnabledIfEnvironmentVariable(named = "ESS_A_BACKUP_HTTP_ORACLE", matches = "sandbox-33364")
@SpringBootTest(properties = {
        "spring.jpa.open-in-view=true", "spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false",
        "spring.task.scheduling.enabled=false", "spring.mail.host=127.0.0.1", "spring.mail.port=1"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
class SystemAdminCatalogAfterRestoreHttpIntegrationTest {
    private static final Pattern SAFE_SCHEMA = Pattern.compile("ess_[a-z0-9_]+_recovery_web[a-z0-9_]*_test");
    private static final Pattern SAFE_ACCOUNT = Pattern.compile("ess_[a-z0-9_]+_recovery_web[a-z0-9_]*");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @MockitoSpyBean SystemAdminService systemAdminService;
    @TempDir Path backupDirectory;

    @DynamicPropertySource
    static void useOnlyAnExplicitlyNamedLocalTestDatabase(DynamicPropertyRegistry registry) {
        String schema = required("ESS_A_BACKUP_HTTP_SCHEMA");
        String databaseUser = required("ESS_A_BACKUP_HTTP_DB_USER");
        if (!SAFE_SCHEMA.matcher(schema).matches() || !SAFE_ACCOUNT.matcher(databaseUser).matches()) {
            throw new IllegalStateException("Expected an isolated backup regression schema and account");
        }
        String password = required("ESS_A_BACKUP_HTTP_DB_PASSWORD");
        registry.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:33364/" + schema
                + "?useSSL=false&serverTimezone=Asia/Ho_Chi_Minh&characterEncoding=UTF-8");
        registry.add("spring.datasource.username", () -> databaseUser);
        registry.add("spring.datasource.password", () -> password);
        registry.add("app.backup.db-name", () -> schema);
        // This platform-specific test must not fall back to an unrelated local installation.
        Path client = Path.of("C:\\xampp\\mysql\\bin\\mysql.exe");
        Path dump = Path.of("C:\\xampp\\mysql\\bin\\mysqldump.exe");
        if (!Files.isRegularFile(client) || !Files.isRegularFile(dump)) {
            throw new IllegalStateException("Expected the preselected fixture MariaDB clients");
        }
        registry.add("app.backup.mysql-path", client::toString);
        registry.add("app.backup.mysqldump-path", dump::toString);
    }

    @Test
    void reRegistersBothBackupFilesWhenTheImportedCatalogReusesAnIdInTheSameRequest() throws Exception {
        assertEquals(required("ESS_A_BACKUP_HTTP_SCHEMA"), jdbc.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(33364, jdbc.queryForObject("SELECT @@port", Integer.class));
        Path expectedData = Path.of(required("ESS_A_BACKUP_HTTP_DATADIR")).toRealPath();
        Path actualData = Path.of(jdbc.queryForObject("SELECT @@datadir", String.class)).toRealPath();
        assertEquals(expectedData, actualData, "Only the reserved test datadir is permitted");
        assertEquals(27, count("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema=DATABASE() AND table_type='BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """));
        assertEquals(31, count("SELECT COUNT(*) FROM flyway_schema_history WHERE success=1 AND version IS NOT NULL"));
        assertEquals("32", jdbc.queryForObject(
                "SELECT version FROM flyway_schema_history WHERE success=1 ORDER BY installed_rank DESC LIMIT 1",
                String.class));
        assertEquals(0, count("SELECT COUNT(*) FROM system_backups"), "Fixture must start with an empty backup catalog");
        assertEquals(0, count("SELECT COUNT(*) FROM rooms"), "Use a fresh schema with no rooms");
        assertEquals(1, count("SELECT COUNT(*) FROM users"), "Only the synthetic admin may exist");
        String admin = required("ESS_A_BACKUP_HTTP_ADMIN");
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM users u JOIN roles r ON r.id=u.role_id
                WHERE u.username=? AND u.email LIKE '%@example.test' AND r.role_name='ROLE_ADMIN'
                """, Integer.class, admin), "Server must have the opted-in synthetic admin");
        doReturn(backupDirectory.toFile()).when(systemAdminService).resolveBackupDir();

        jdbc.update("""
                INSERT INTO rooms(room_code,capacity,room_type,building,floor,is_active)
                VALUES ('QA_BACKUP63_HTTP',12,'STANDARD','QA',1,1)
                """);
        var backup = mvc.perform(post("/admin/backup").with(user(admin).roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"isolated test fixture\"}"))
                .andReturn().getResponse();
        assertEquals(200, backup.getStatus());
        var record = mapper.readTree(backup.getContentAsString()).path("data");
        long id = record.path("id").asLong();
        assertEquals(1, id, "The restore intentionally rewinds the catalog identity to its first ID");
        String fileName = record.path("fileName").asText();
        assertTrue(Files.isRegularFile(backupDirectory.resolve(fileName)));
        jdbc.update("UPDATE rooms SET capacity=13 WHERE room_code='QA_BACKUP63_HTTP'");

        var restore = mvc.perform(post("/admin/backups/{backupId}/restore", id)
                .with(user(admin).roles("ADMIN")).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                        "adminPassword", required("ESS_A_BACKUP_HTTP_PASSWORD"),
                        "confirmationToken", SystemAdminService.REQUIRED_CONFIRMATION_TOKEN))))
                .andReturn().getResponse();

        assertEquals(12, jdbc.queryForObject("SELECT capacity FROM rooms WHERE room_code='QA_BACKUP63_HTTP'", Integer.class));
        assertEquals(200, restore.getStatus(), "Database restore and catalog writes must both succeed");
        assertEquals(2, count("SELECT COUNT(DISTINCT file_name) FROM system_backups"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM system_backups WHERE file_name=?", Integer.class, fileName));
        for (String path : jdbc.queryForList("SELECT file_path FROM system_backups", String.class)) {
            Path backupPath = Path.of(path).toRealPath();
            assertTrue(backupPath.startsWith(backupDirectory.toRealPath()));
            assertTrue(Files.isRegularFile(backupPath));
        }
        assertEquals(1, count("SELECT COUNT(*) FROM audit_logs WHERE action='DATABASE_RESTORE'"));
        assertFalse(systemAdminService.isMaintenanceMode());
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing opt-in parameter: " + key);
        return value;
    }
}
