package com.ess.modules.auth;

import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.hasProperty;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Real SQL authentication coverage. The two issue #62 fixture alignments below retain the
 * historical method IDs for comparison, but use isolated synthetic users and normal sign-in.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ContextConfiguration(initializers = AuthRealDbIntegrationTest.IsolatedQaOnly.class)
@EnabledIfEnvironmentVariable(named = "ESS_MVC_AUTH_DB_ORACLE", matches = "isolated-mvc-33382")
class AuthRealDbIntegrationTest {

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private UserRepository userRepository;

        @Autowired
        private InvigilatorRepository invigilatorRepository;

        @Autowired
        private AuthSessionService authSessions;

        @Autowired
        private RoleRepository roleRepository;

        @Autowired
        private PasswordEncoder passwordEncoder;

        @Autowired
        private JdbcTemplate database;

        @Autowired
        private Environment environment;
        private String peer;
        private final List<MockHttpSession> seededAccountSessions = new ArrayList<>();

        @Test
        @DisplayName("[REAL-DB-01] Đăng nhập thành công với tài khoản Admin có sẵn trong MySQL (MVC redirect)")
        void testLogin_AdminFromDb_Success() throws Exception {
                loginAndReadSession("admin", seededAdminPassword(), "ROLE_ADMIN", "admin");
        }

        @Test
        @DisplayName("[REAL-DB-02] Đăng nhập không phân biệt chữ hoa thường: 'ADMIN', 'admin@qnu.edu.vn'")
        void testLogin_CaseInsensitive_Success() throws Exception {
                String password = seededAdminPassword();
                loginAndReadSession("ADMIN", password, "ROLE_ADMIN", "admin");
                loginAndReadSession("admin@qnu.edu.vn", password, "ROLE_ADMIN", "admin");
        }

        @Test
        @DisplayName("[REAL-DB-03] Kiểm tra Brute-force trên MySQL: Nhập sai mật khẩu liên tiếp tăng failed_attempts và khóa tài khoản")
        void testBruteForce_RealDbLockout() throws Exception {
                String testUsername = fixtureCode("BFQA");
                String correctPassword = privateFixturePassword();
                provisionRoleFixture(testUsername, correctPassword, "ROLE_ADMIN");
                try {
                        for (int i = 1; i <= 4; i++) {
                                mockMvc.perform(login(testUsername, "wrong-synthetic-password"))
                                                .andExpect(status().isUnauthorized()).andExpect(view().name("mvc/login"));
                        }
                        mockMvc.perform(login(testUsername, "wrong-synthetic-password"))
                                        .andExpect(status().isUnauthorized()).andExpect(view().name("mvc/login"))
                                        .andExpect(model().attribute("error", "Tên đăng nhập hoặc mật khẩu không chính xác."))
                                        .andExpect(model().attributeDoesNotExist("retryAfterSeconds"))
                                        .andExpect(header().doesNotExist("Retry-After"))
                                        .andExpect(result -> assertTrue(MvcSessionAuthenticationFilter.currentAccessToken(
                                                result.getRequest().getSession(false)).isEmpty()));

                        User lockedDbUser = userRepository.findByUsername(testUsername).orElseThrow();
                        assertEquals(5, lockedDbUser.getFailedAttempts());
                        assertTrue(lockedDbUser.isLocked());
                        assertNotNull(lockedDbUser.getLockedUntil());

                        mockMvc.perform(login(testUsername, correctPassword))
                                        .andExpect(status().isUnauthorized()).andExpect(view().name("mvc/login"))
                                        .andExpect(model().attribute("error", "Tên đăng nhập hoặc mật khẩu không chính xác."))
                                        .andExpect(model().attributeDoesNotExist("retryAfterSeconds"))
                                        .andExpect(header().doesNotExist("Retry-After"))
                                        .andExpect(result -> assertTrue(MvcSessionAuthenticationFilter.currentAccessToken(
                                                result.getRequest().getSession(false)).isEmpty()));
                } finally {
                        userRepository.findByUsername(testUsername).ifPresent(userRepository::delete);
                }
        }

        @Test
        @DisplayName("[REAL-DB-04] Officer creates lecturer account; Admin resets explicitly before normal sign-in")
        void testBugInt20_CreateLecturer_AutoCreatesUser_CanLogin() throws Exception {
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
                        var officer = loginAndReadSession(officerCode, officerPassword, "ROLE_EXAM_OFFICER", officerCode);
                        var admin = loginAndReadSession(adminCode, adminPassword, "ROLE_ADMIN", adminCode);
                        assertFalse(userRepository.existsByUsername(code));

                        mockMvc.perform(post("/mvc/catalog/lecturers")
                                        .session(officer).with(csrf())
                                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                                        .param("teacherCode", code).param("fullName", fullName).param("email", email)
                                        .param("maxDutySlots", "10").param("facultyId", "1")
                                        .param("departmentId", "1").param("active", "true"))
                                        .andExpect(status().is3xxRedirection())
                                        .andExpect(redirectedUrl("/mvc/catalog/lecturers"))
                                        .andExpect(flash().attributeExists("notice"));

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

                        mockMvc.perform(post("/mvc/users/{id}/reset-password", user.getId())
                                        .session(admin).with(csrf())
                                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                                        .param("newPassword", resetPassword))
                                        .andExpect(status().is3xxRedirection())
                                        .andExpect(redirectedUrl("/mvc/users/" + user.getId() + "?page=0&size=10"))
                                        .andExpect(flash().attributeExists("success"));

                        var replaced = userRepository.findByUsername(code).orElseThrow();
                        assertEquals(user.getId(), replaced.getId());
                        assertFalse(initialHash.equals(replaced.getPasswordHash()), "Explicit reset must replace the bootstrap hash");
                        assertTrue(passwordEncoder.matches(resetPassword, replaced.getPasswordHash()));
                        assertEquals(0, sessionCount(user.getId()), "Reset does not issue a session");

                        loginAndReadSession(code, resetPassword, "ROLE_TEACHER", code);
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
        @DisplayName("[REAL-DB-05] Empty native login form gives 400 and issues no session")
        void testLogin_EmptyBody_ReturnsBadRequest() throws Exception {
                mockMvc.perform(post("/mvc/login").with(csrf()).contentType(MediaType.APPLICATION_FORM_URLENCODED))
                                .andExpect(status().isBadRequest()).andExpect(view().name("mvc/login"))
                                .andExpect(model().attributeHasFieldErrors("form", "username", "password"))
                                .andExpect(model().attributeExists("error"))
                                .andExpect(result -> assertTrue(MvcSessionAuthenticationFilter.currentAccessToken(
                                                result.getRequest().getSession(false)).isEmpty()));
        }

        @Test
        @DisplayName("[REAL-DB-06] Existing lecturer profile alone cannot create an account or session at sign-in")
        void testLogin_GV002_AutoProvisioned_OnFirstLogin() throws Exception {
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

                        mockMvc.perform(login(code, privateFixturePassword()))
                                        .andExpect(status().isUnauthorized()).andExpect(view().name("mvc/login"))
                                        .andExpect(model().attributeExists("error"))
                                        .andExpect(model().attribute("form", hasProperty("password", nullValue())))
                                        .andExpect(result -> assertTrue(MvcSessionAuthenticationFilter.currentAccessToken(
                                                        result.getRequest().getSession(false)).isEmpty()));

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

        /** Run before context refresh, so a wrong target cannot be migrated by Flyway. */
        public static class IsolatedQaOnly implements ApplicationContextInitializer<ConfigurableApplicationContext> {
                @Override
                public void initialize(ConfigurableApplicationContext context) {
                        requireQaConfiguration(context.getEnvironment());
                }
        }

        private static void requireQaConfiguration(Environment env) {
                assertTrue(env.getProperty("app.mvc.scale-qa", Boolean.class, false),
                                "The real DB oracle requires scale QA mode");
                String jdbc = env.getRequiredProperty("spring.datasource.url");
                String qa = "jdbc:mysql://127.0.0.1:33382/ess_mvc_scale_qa";
                assertTrue(jdbc.equals(qa) || jdbc.startsWith(qa + "?"), "Isolated MVC QA datasource required");
                assertEquals("ess_mvc_scale_qa", env.getRequiredProperty("spring.datasource.username"));
                assertEquals(jdbc, env.getProperty("spring.flyway.url", jdbc));
                assertEquals("ess_mvc_scale_qa", env.getProperty("spring.flyway.user", "ess_mvc_scale_qa"));
        }

        @BeforeEach
        void requireIsolatedFixtureDatabase() {
                // Recheck the configuration and live selected server before fixture writes.
                requireQaConfiguration(environment);
                assertEquals("ess_mvc_scale_qa", database.queryForObject("SELECT DATABASE()", String.class));
                assertEquals(33382, database.queryForObject("SELECT @@port", Integer.class));
                String suffix = UUID.randomUUID().toString().replace("-", "");
                peer = "2001:db8::" + suffix.substring(0, 4) + ":" + suffix.substring(4, 8)
                                + ":" + suffix.substring(8, 12) + ":" + suffix.substring(12, 16);
        }

        @AfterEach
        void cleanupFixturePeerAndSeededSessions() throws Exception {
                if (peer == null) return;
                try {
                        for (MockHttpSession session : seededAccountSessions) {
                                mockMvc.perform(post("/mvc/logout").session(session).with(csrf()))
                                                .andExpect(redirectedUrl("/mvc/login?logout"));
                        }
                } finally {
                        database.update("DELETE FROM login_ip_attempts WHERE peer_address=INET6_ATON(?)", peer);
                }
        }

        // Retain the historical API fixture URL parser solely for AuthFixtureDatabasePolicyTest.
        // This native MVC integration suite does not use that parser to authorize DB access.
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

        private String seededAdminPassword() {
                // Only the explicitly opted-in isolated DB suite may use the local QA demo credential.
                // No password fallback, logging, account reset or persistent credential change.
                String password = System.getenv("ESS_MVC_AUTH_QA_ADMIN_PASSWORD");
                assertTrue(password != null && !password.isBlank(),
                                "Isolated seeded admin fixture credential must be supplied");
                User seeded = userRepository.findByUsername("admin").orElseThrow();
                assertEquals("admin", seeded.getUsername());
                assertEquals("admin@qnu.edu.vn", seeded.getEmail());
                assertEquals("ROLE_ADMIN", seeded.getRole().getRoleName());
                assertTrue(passwordEncoder.matches(password, seeded.getPasswordHash()),
                                "Configured seeded admin fixture credential does not match the isolated DB");
                return password;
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

        private MockHttpServletRequestBuilder login(String code, String password) {
                return post("/mvc/login").with(csrf()).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                                .param("username", code).param("password", password)
                                .with(request -> { request.setRemoteAddr(peer); return request; });
        }

        private MockHttpSession loginAndReadSession(String code, String password, String role, String canonical)
                        throws Exception {
                var res = mockMvc.perform(login(code, password)).andExpect(status().is3xxRedirection())
                                .andExpect(redirectedUrl(switch (role) {
                                        case "ROLE_TEACHER" -> "/mvc/teacher";
                                        case "ROLE_STUDENT" -> "/mvc/student";
                                        default -> "/mvc/dashboard";
                                })).andReturn();
                var session = (MockHttpSession) res.getRequest().getSession(false);
                assertNotNull(session);
                if ("admin".equals(canonical)) seededAccountSessions.add(session);
                String access = MvcSessionAuthenticationFilter.currentAccessToken(session).orElseThrow();
                assertFalse(access.isBlank());
                List<TokenDTO> pairs = Collections.list(session.getAttributeNames()).stream()
                                .map(session::getAttribute).filter(TokenDTO.class::isInstance).map(TokenDTO.class::cast).toList();
                assertEquals(1, pairs.size());
                var pair = pairs.get(0);
                assertEquals(access, pair.getAccessToken());
                assertEquals("Bearer", pair.getTokenType());
                assertEquals(role, pair.getRole());
                assertFalse(pair.getRefreshToken().isBlank());
                var principal = authSessions.authenticateAccess(access).orElseThrow();
                assertEquals(role, principal.role());
                assertEquals(canonical, principal.username());
                return session;
        }

        private int sessionCount(Long userId) {
                return database.queryForObject("SELECT COUNT(*) FROM auth_sessions WHERE user_id=?", Integer.class, userId);
        }
}
