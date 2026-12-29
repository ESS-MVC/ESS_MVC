package com.ess.modules.admin.service;

import com.ess.modules.admin.dto.BackupOverviewDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.DriverManager;
import java.time.Clock;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "ESS_MVC_BACKUP_HTTP_ORACLE", matches = "dedicated-mvc-backup-33382")
@SpringBootTest(properties = {
        "spring.jpa.open-in-view=true", "spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false",
        "spring.sql.init.mode=never", "spring.mail.host=127.0.0.1", "spring.mail.port=33383",
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33382/ess_mvc_test?useSSL=false&serverTimezone=Asia/Ho_Chi_Minh&allowPublicKeyRetrieval=true&characterEncoding=UTF-8",
        "spring.datasource.username=ess_mvc", "app.backup.db-name=ess_mvc_test",
        "app.mvc.scale-qa=false", "server.address=127.0.0.1", "server.port=15267"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(SystemAdminCatalogAfterRestoreHttpIntegrationTest.NoScheduledJobs.class)
class SystemAdminCatalogAfterRestoreHttpIntegrationTest {
    private static final int QA_PORT = 33382;
    private static final String BACKUPS = "/mvc/admin/backups";
    // Exactly the default local MVC guard contract; the distinct canonical QA datadir,
    // not a guard override or a new arbitrary URL, identifies the disposable server.
    private static final String QA_SCHEMA = "ess_mvc_test";
    private static final String QA_ACCOUNT = "ess_mvc";
    private static final String QA_URL = "jdbc:mysql://127.0.0.1:33382/ess_mvc_test?useSSL=false"
            + "&serverTimezone=Asia/Ho_Chi_Minh&allowPublicKeyRetrieval=true&characterEncoding=UTF-8";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean SystemAdminService systemAdminService;
    @TempDir Path backupDirectory;

    @TestConfiguration(proxyBeanMethods = false)
    static class NoScheduledJobs {
        // The application explicitly enables scheduling. Keep unrelated jobs and production backup
        // storage out of this opt-in cross-database-boundary HTTP regression.
        @Bean(name = "taskScheduler")
        TaskScheduler taskScheduler() {
            var scheduler = mock(TaskScheduler.class);
            when(scheduler.getClock()).thenReturn(Clock.systemUTC());
            return scheduler;
        }
    }

    @DynamicPropertySource
    static void useOnlyAnExplicitlyNamedLocalTestDatabase(DynamicPropertyRegistry registry) throws Exception {
        String schema = QA_SCHEMA;
        String databaseUser = QA_ACCOUNT;
        if (!schema.equals(required("ESS_MVC_BACKUP_HTTP_SCHEMA"))
                || !databaseUser.equals(required("ESS_MVC_BACKUP_HTTP_DB_USER"))) {
            throw new IllegalStateException("Expected exactly the MVC guard's schema and account");
        }
        String password = required("ESS_MVC_BACKUP_HTTP_DB_PASSWORD");
        String url = QA_URL;

        // Verify the MariaDB identity before the Spring application is permitted to connect.
        // There is no fallback to a normal ESS_MVC or original ESS database.
        try (var connection = DriverManager.getConnection(url, databaseUser, password);
                var statement = connection.createStatement();
                var result = statement.executeQuery("SELECT DATABASE(), @@port, @@datadir, CURRENT_USER()")) {
            if (!result.next() || !schema.equals(result.getString(1)) || result.getInt(2) != QA_PORT
                    || !expectedDataDirectory().equals(Path.of(result.getString(3)).toRealPath())
                    || !result.getString(4).startsWith(databaseUser + "@")) {
                throw new IllegalStateException("Refusing start: database does not match the reserved isolated QA instance");
            }
        }

        // Retain the preselected Windows clients; never fall back to a PATH installation.
        Path client = Path.of("C:\\xampp\\mysql\\bin\\mysql.exe");
        Path dump = Path.of("C:\\xampp\\mysql\\bin\\mysqldump.exe");
        if (!Files.isRegularFile(client) || !Files.isRegularFile(dump)) {
            throw new IllegalStateException("Expected the preselected fixture MariaDB clients");
        }
        byte[] qaSigningKey = new byte[64];
        new SecureRandom().nextBytes(qaSigningKey);
        String testJwtSecret = Base64.getEncoder().encodeToString(qaSigningKey);
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> databaseUser);
        registry.add("spring.datasource.password", () -> password);
        registry.add("app.jwt.secret", () -> testJwtSecret);
        registry.add("app.backup.db-name", () -> schema);
        registry.add("app.backup.mysql-path", client::toString);
        registry.add("app.backup.mysqldump-path", dump::toString);
    }

    @Test
    void reRegistersBothBackupFilesWhenTheImportedCatalogReusesAnIdInTheSameRequest() throws Exception {
        assertEquals(required("ESS_MVC_BACKUP_HTTP_SCHEMA"), jdbc.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(QA_PORT, jdbc.queryForObject("SELECT @@port", Integer.class));
        Path actualData = Path.of(jdbc.queryForObject("SELECT @@datadir", String.class)).toRealPath();
        assertEquals(expectedDataDirectory(), actualData, "Only the reserved test datadir is permitted");
        assertEquals(31, count("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema=DATABASE() AND table_type='BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """));
        assertEquals(32, count("SELECT COUNT(*) FROM flyway_schema_history WHERE success=1 AND version IS NOT NULL"));
        assertEquals("33", jdbc.queryForObject(
                "SELECT version FROM flyway_schema_history WHERE success=1 ORDER BY installed_rank DESC LIMIT 1",
                String.class));
        assertEquals(0, count("SELECT COUNT(*) FROM system_backups"), "Fixture must start with an empty backup catalog");
        assertEquals(0, count("SELECT COUNT(*) FROM rooms"), "Use a fresh schema with no rooms");
        assertEquals(1, count("SELECT COUNT(*) FROM users"), "Only the synthetic admin may exist");
        String admin = required("ESS_MVC_BACKUP_HTTP_ADMIN");
        String password = required("ESS_MVC_BACKUP_HTTP_PASSWORD");
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM users u JOIN roles r ON r.id=u.role_id
                WHERE u.username=? AND u.email LIKE '%@example.test' AND r.role_name='ROLE_ADMIN'
                """, Integer.class, admin), "Server must have the opted-in synthetic admin");
        doReturn(backupDirectory.toFile()).when(systemAdminService).resolveBackupDir();

        var login = mvc.perform(post("/mvc/login").with(csrf())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", admin).param("password", password))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/mvc/dashboard"))
                .andReturn();
        var session = assertInstanceOf(MockHttpSession.class, login.getRequest().getSession(false));

        jdbc.update("""
                INSERT INTO rooms(room_code,capacity,room_type,building,floor,is_active)
                VALUES ('QA_BACKUP63_HTTP',12,'STANDARD','QA',1,1)
                """);
        mvc.perform(post(BACKUPS).session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("note", "isolated test fixture"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(BACKUPS))
                .andExpect(flash().attributeExists("success"));

        var catalog = mvc.perform(get(BACKUPS).session(session))
                .andExpect(status().isOk())
                .andExpect(view().name("mvc/admin/backups"))
                .andReturn();
        var overview = assertInstanceOf(BackupOverviewDTO.class, catalog.getModelAndView().getModel().get("overview"));
        assertEquals(1, overview.getItems().size());
        var record = overview.getItems().getFirst();
        long id = record.getId();
        assertEquals(1L, id, "The restore intentionally rewinds the catalog identity to its first ID");
        assertEquals("isolated test fixture", record.getNote());
        String fileName = record.getFileName();
        assertTrue(Files.isRegularFile(backupDirectory.resolve(fileName)));
        jdbc.update("UPDATE rooms SET capacity=13 WHERE room_code='QA_BACKUP63_HTTP'");

        var restore = mvc.perform(post(BACKUPS + "/{backupId}/restore", id).session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("adminPassword", password)
                        .param("confirmationToken", SystemAdminService.REQUIRED_CONFIRMATION_TOKEN))
                .andReturn();

        assertEquals(12, jdbc.queryForObject("SELECT capacity FROM rooms WHERE room_code='QA_BACKUP63_HTTP'", Integer.class));
        assertEquals(200, restore.getResponse().getStatus(), "Database restore and catalog writes must both succeed");
        assertNotNull(restore.getModelAndView());
        assertEquals("mvc/admin/operation-result", restore.getModelAndView().getViewName());
        assertEquals(true, restore.getModelAndView().getModel().get("success"));
        assertEquals(2, count("SELECT COUNT(DISTINCT file_name) FROM system_backups"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM system_backups WHERE file_name=?", Integer.class, fileName));
        for (String path : jdbc.queryForList("SELECT file_path FROM system_backups", String.class)) {
            Path backupPath = Path.of(path).toRealPath();
            assertTrue(backupPath.startsWith(backupDirectory.toRealPath()));
            assertTrue(Files.isRegularFile(backupPath));
        }
        assertEquals(1, count("SELECT COUNT(*) FROM audit_logs WHERE action='DATABASE_RESTORE'"));
        assertFalse(systemAdminService.isMaintenanceMode());
        mvc.perform(get(BACKUPS).session(session))
                .andExpect(status().isFound())
                .andExpect(redirectedUrlPattern("**/mvc/login"));
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private static Path expectedDataDirectory() throws java.io.IOException {
        Path cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        Path project = cwd.getFileName().toString().equals("backend") ? cwd.getParent() : cwd;
        if (!project.getFileName().toString().equals("ESS_MVC")) {
            throw new IllegalStateException("Expected execution inside ESS_MVC");
        }
        Path expected = project.toRealPath().resolve("mvc-runtime").resolve("backup-http-qa-db").normalize();
        Path supplied = Path.of(required("ESS_MVC_BACKUP_HTTP_DATADIR")).toAbsolutePath().normalize();
        if (!expected.equals(supplied) || !expected.equals(supplied.toRealPath())) {
            throw new IllegalStateException("Expected a dedicated real QA datadir, not the ordinary MVC database");
        }
        return expected;
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing opt-in parameter: " + key);
        return value;
    }
}
