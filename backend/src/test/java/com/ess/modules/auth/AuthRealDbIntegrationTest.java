package com.ess.modules.auth;

import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Real SQL authentication coverage. The two issue #62 fixture alignments below retain the
 * historical method IDs for comparison, but use isolated synthetic users and normal sign-in.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthRealDbIntegrationTest {

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private UserRepository userRepository;

        @Autowired
        private InvigilatorRepository invigilatorRepository;

        @Autowired
        private ObjectMapper objectMapper;

        @Autowired
        private RoleRepository roleRepository;

        @Autowired
        private PasswordEncoder passwordEncoder;

        @Autowired
        private JdbcTemplate database;

        @Autowired
        private Environment environment;

        @Test
        @DisplayName("[REAL-DB-01] Đăng nhập thành công với tài khoản Admin có sẵn trong MySQL (200 OK)")
        void testLogin_AdminFromDb_Success() throws Exception {
                Map<String, String> body = Map.of(
                                "username", "admin",
                                "password", "123456");

                mockMvc.perform(post("/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(body)))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.accessToken").isString())
                                .andExpect(jsonPath("$.data.role").value("ROLE_ADMIN"))
                                .andExpect(jsonPath("$.data.tokenType").value("Bearer"));
        }

        @Test
        @DisplayName("[REAL-DB-02] Đăng nhập không phân biệt chữ hoa thường: 'ADMIN', 'admin@qnu.edu.vn'")
        void testLogin_CaseInsensitive_Success() throws Exception {
                Map<String, String> body = Map.of(
                                "username", "ADMIN",
                                "password", "123456");

                mockMvc.perform(post("/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(body)))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.role").value("ROLE_ADMIN"));
        }

        @Test
        @DisplayName("[REAL-DB-03] Kiểm tra Brute-force trên MySQL: Nhập sai mật khẩu liên tiếp tăng failed_attempts và khóa tài khoản")
        void testBruteForce_RealDbLockout() throws Exception {
                // Tạo một user tạm thời để test Brute-force riêng biệt
                String testUsername = "bf_test_user_" + System.currentTimeMillis();
                User testUser = User.builder()
                                .username(testUsername)
                                .fullName("Test Brute Force")
                                .email(testUsername + "@qnu.edu.vn")
                                .passwordHash("$2a$10$Nv4ZZtMqxIF9o61aFkm1Ce8tC2fGUyYuMVRTnlRPIhXYE1tN6OyUe") // 123456
                                .role(userRepository.findById(1L).get().getRole())
                                .failedAttempts(0)
                                .isLocked(false)
                                .build();
                userRepository.save(testUser);

                Map<String, String> wrongPassBody = Map.of(
                                "username", testUsername,
                                "password", "wrongpassword");

                // 4 lần đầu nhập sai: Trả về HTTP 401
                for (int i = 1; i <= 4; i++) {
                        mockMvc.perform(post("/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(wrongPassBody)))
                                        .andExpect(status().isUnauthorized());
                }

                // Lần thứ 5 nhập sai: Trả về HTTP 423 (Locked)
                mockMvc.perform(post("/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(wrongPassBody)))
                                .andExpect(status().isLocked());

                // Kiểm tra trực tiếp bảng users trong MySQL: failedAttempts = 5, isLocked =
                // true, lockedUntil != null
                User lockedDbUser = userRepository.findByUsername(testUsername).orElseThrow();
                assertEquals(5, lockedDbUser.getFailedAttempts());
                assertTrue(lockedDbUser.isLocked());
                assertNotNull(lockedDbUser.getLockedUntil());

                // Lần thứ 6 thử nhập ĐÚNG mật khẩu 123456 khi đang bị khóa: Hệ thống VẪN PHẢI
                // CHẶN với HTTP 423
                Map<String, String> correctPassBody = Map.of(
                                "username", testUsername,
                                "password", "123456");
                mockMvc.perform(post("/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(correctPassBody)))
                                .andExpect(status().isLocked());

                // Dọn dẹp bản ghi test
                userRepository.delete(lockedDbUser);
        }

        @Test
        @DisplayName("[REAL-DB-04] Officer creates lecturer account; Admin resets explicitly before normal sign-in")
        void testBugInt20_CreateLecturer_AutoCreatesUser_CanLogin() throws Exception {
                requireIsolatedFixtureDatabase();
                String code = fixtureCode("GVQA");
                String email = code.toLowerCase(Locale.ROOT) + "@qnu.edu.vn";
                String fullName = "Synthetic Lecturer Auth";
                String officerCode = fixtureCode("OFFQA");
                String adminCode = fixtureCode("ADMQA");
                String officerPassword = privateFixturePassword();
                String adminPassword = privateFixturePassword();
                String resetPassword = privateFixturePassword();

                try {
                        provisionRoleFixture(officerCode, officerPassword, "ROLE_EXAM_OFFICER");
                        provisionRoleFixture(adminCode, adminPassword, "ROLE_ADMIN");
                        String officer = loginAndReadAccess(officerCode, officerPassword, "ROLE_EXAM_OFFICER");
                        String admin = loginAndReadAccess(adminCode, adminPassword, "ROLE_ADMIN");
                        assertFalse(userRepository.existsByUsername(code));

                        Map<String, Object> lecturerReq = Map.of(
                                "teacherCode", code, "fullName", fullName, "email", email,
                                "maxDutySlots", 10, "facultyId", 1L, "departmentId", 1L);
                        mockMvc.perform(post("/lecturers")
                                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + officer)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(lecturerReq)))
                                        .andExpect(status().isCreated())
                                        .andExpect(jsonPath("$.success").value(true));

                        var lecturer = invigilatorRepository.findByTeacherCode(code).orElseThrow();
                        var user = userRepository.findByUsername(code).orElseThrow();
                        assertTrue(lecturer.isActive());
                        assertEquals("ROLE_TEACHER", user.getRole().getRoleName());
                        assertEquals(email, user.getEmail());
                        assertFalse(user.isLocked());
                        assertEquals(0, sessionCount(user.getId()));
                        String initialHash = user.getPasswordHash();
                        assertTrue(initialHash != null && initialHash.startsWith("$2"));
                        assertFalse(passwordEncoder.matches(resetPassword, initialHash));

                        mockMvc.perform(post("/users/{id}/reset-password", user.getId())
                                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(Map.of("newPassword", resetPassword))))
                                        .andExpect(status().isOk())
                                        .andExpect(jsonPath("$.success").value(true));

                        var replaced = userRepository.findByUsername(code).orElseThrow();
                        assertEquals(user.getId(), replaced.getId());
                        assertFalse(initialHash.equals(replaced.getPasswordHash()), "Explicit reset must replace the bootstrap hash");
                        assertTrue(passwordEncoder.matches(resetPassword, replaced.getPasswordHash()));
                        assertEquals(0, sessionCount(user.getId()), "Reset does not issue a session");

                        loginAndReadAccess(code, resetPassword, "ROLE_TEACHER");
                        assertEquals(fullName, userRepository.findByUsername(code).orElseThrow().getFullName());
                        assertEquals(1, sessionCount(user.getId()), "A normal login must persist one session");
                } finally {
                        userRepository.findByUsername(code).ifPresent(userRepository::delete);
                        invigilatorRepository.findByTeacherCode(code).ifPresent(invigilatorRepository::delete);
                        userRepository.findByUsername(officerCode).ifPresent(userRepository::delete);
                        userRepository.findByUsername(adminCode).ifPresent(userRepository::delete);
                }
        }

        @Test
        @DisplayName("[REAL-DB-05] Body rỗng {} trả về 400 Bad Request kèm ApiResponse chuẩn (Fix BUG-INT-02)")
        void testLogin_EmptyBody_ReturnsBadRequest() throws Exception {
                mockMvc.perform(post("/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.success").value(false));
        }

        @Test
        @DisplayName("[REAL-DB-06] Existing lecturer profile alone cannot create an account or session at sign-in")
        void testLogin_GV002_AutoProvisioned_OnFirstLogin() throws Exception {
                requireIsolatedFixtureDatabase();
                String code = fixtureCode("GVQANO");
                String email = code.toLowerCase(Locale.ROOT) + "@qnu.edu.vn";
                // Keep the original test identity for raw-suite comparison; GV002 and historical
                // passwords are intentionally not used. This profile has never had a user.
                var profile = invigilatorRepository.saveAndFlush(Invigilator.builder()
                                .teacherCode(code).fullName("Synthetic Profile Without Account").email(email)
                                .facultyId(1L).departmentId(1L).maxDutySlots(4).isActive(true).build());
                try {
                        assertFalse(userRepository.existsByUsername(code));
                        assertFalse(userRepository.existsByEmail(email));
                        Long sessionsBefore = database.queryForObject("SELECT COUNT(*) FROM auth_sessions", Long.class);

                        mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(Map.of(
                                                        "username", code, "password", privateFixturePassword()))))
                                        .andExpect(status().isUnauthorized())
                                        .andExpect(jsonPath("$.success").value(false))
                                        .andExpect(jsonPath("$.data.accessToken").doesNotExist());

                        assertFalse(userRepository.existsByUsername(code), "No implicit account creation");
                        assertFalse(userRepository.existsByEmail(email), "No alternate account for the same email");
                        assertTrue(invigilatorRepository.findById(profile.getId()).orElseThrow().isActive());
                        assertEquals(sessionsBefore, database.queryForObject("SELECT COUNT(*) FROM auth_sessions", Long.class));
                } finally {
                        // Only these unique fixtures may be cleaned up, even on a regression.
                        userRepository.findByUsername(code).ifPresent(userRepository::delete);
                        invigilatorRepository.deleteById(profile.getId());
                }
        }

        private void requireIsolatedFixtureDatabase() {
                URI url = requireFixtureJdbcUrl(
                                environment.getRequiredProperty("spring.datasource.url"), System.getenv());
                String schema = database.queryForObject("SELECT DATABASE()", String.class);
                assertEquals(url.getPath().substring(1), schema);
                assertEquals(url.getPort(), database.queryForObject("SELECT @@port", Integer.class));
        }

        // Tests run against either a dedicated local QA server or the MySQL service
        // declared by the existing GitHub-hosted Backend CI/CD workflows.
        // Local and self-hosted runners must never use the default database port.
        static URI requireFixtureJdbcUrl(String jdbc, Map<String, String> runnerEnvironment) {
                assertTrue(jdbc != null && jdbc.startsWith("jdbc:mysql://"), "MySQL fixture URL required");
                URI url = URI.create(jdbc.substring("jdbc:".length()));
                assertNull(url.getUserInfo(), "Fixture URL must not contain user info");
                assertNull(url.getFragment(), "Fixture URL must not contain a fragment");

                boolean hostedLinuxCi = "true".equals(runnerEnvironment.get("GITHUB_ACTIONS"))
                                && "true".equals(runnerEnvironment.get("CI"))
                                && "github-hosted".equals(runnerEnvironment.get("RUNNER_ENVIRONMENT"))
                                && "Linux".equals(runnerEnvironment.get("RUNNER_OS"))
                                && ("Backend CI".equals(runnerEnvironment.get("GITHUB_WORKFLOW"))
                                    || "Backend CD (Azure App Service & Flyway DB)"
                                                    .equals(runnerEnvironment.get("GITHUB_WORKFLOW")));

                if (hostedLinuxCi && ("localhost".equals(url.getHost()) || "127.0.0.1".equals(url.getHost()))
                                && url.getPort() == 3306 && "/ess_db".equals(url.getPath())) {
                        return url;
                }

                assertEquals("127.0.0.1", url.getHost(), "Loopback-only integration fixture");
                assertTrue(url.getPort() > 1024 && url.getPort() <= 65535 && url.getPort() != 3306,
                                "Dedicated test DB port required");
                assertTrue(url.getPath() != null && url.getPath().matches("/ess_[a-z0-9_]+_test"),
                                "Dedicated synthetic schema required");
                return url;
        }

        private String fixtureCode(String prefix) {
                return prefix + UUID.randomUUID().toString().substring(0, 10).replace("-", "").toUpperCase(Locale.ROOT);
        }

        private String privateFixturePassword() {
                return "QAf#" + UUID.randomUUID();
        }

        private void provisionRoleFixture(String code, String password, String role) {
                userRepository.saveAndFlush(User.builder().username(code).fullName("Synthetic Operator")
                                .email(code.toLowerCase(Locale.ROOT) + "@example.test")
                                .passwordHash(passwordEncoder.encode(password))
                                .role(roleRepository.findByRoleName(role).orElseThrow())
                                .isLocked(false).failedAttempts(0).build());
        }

        private String loginAndReadAccess(String code, String password, String role) throws Exception {
                var res = mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("username", code, "password", password))))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.success").value(true))
                                .andExpect(jsonPath("$.data.role").value(role))
                                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                                .andReturn();
                String token = objectMapper.readTree(res.getResponse().getContentAsByteArray()).path("data").path("accessToken").asText();
                assertFalse(token.isBlank());
                return token;
        }

        private int sessionCount(Long userId) {
                return database.queryForObject("SELECT COUNT(*) FROM auth_sessions WHERE user_id=?", Integer.class, userId);
        }
}
