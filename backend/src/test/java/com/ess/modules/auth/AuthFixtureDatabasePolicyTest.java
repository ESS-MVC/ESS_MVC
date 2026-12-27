package com.ess.modules.auth;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AuthFixtureDatabasePolicyTest {
    private static final String CI_DB = "jdbc:mysql://localhost:3306/ess_db";
    private static final String LOCAL_DB = "jdbc:mysql://127.0.0.1:33476/ess_ci_oracle_test";
    private static final Map<String, String> HOSTED_CI = Map.of(
            "CI", "true", "GITHUB_ACTIONS", "true",
            "RUNNER_ENVIRONMENT", "github-hosted", "RUNNER_OS", "Linux",
            "GITHUB_WORKFLOW", "Backend CI");

    @Test
    void acceptsDedicatedLocalQaWithoutGithubFlags() {
        URI fixture = AuthRealDbIntegrationTest.requireFixtureJdbcUrl(LOCAL_DB, Map.of());
        assertEquals("127.0.0.1", fixture.getHost());
        assertEquals(33476, fixture.getPort());
        assertEquals("/ess_ci_oracle_test", fixture.getPath());
    }

    @Test
    void acceptsExactHostedCiAndCdServiceTuples() {
        assertEquals(3306, AuthRealDbIntegrationTest.requireFixtureJdbcUrl(
                CI_DB + "?useSSL=false&serverTimezone=Asia/Ho_Chi_Minh", HOSTED_CI).getPort());
        assertEquals("/ess_db", AuthRealDbIntegrationTest.requireFixtureJdbcUrl(
                "jdbc:mysql://127.0.0.1:3306/ess_db", HOSTED_CI).getPath());
        Map<String, String> cd = new HashMap<>(HOSTED_CI);
        cd.put("GITHUB_WORKFLOW", "Backend CD (Azure App Service & Flyway DB)");
        assertEquals("/ess_db", AuthRealDbIntegrationTest.requireFixtureJdbcUrl(CI_DB, cd).getPath());
    }

    @Test
    void everyRunnerMarkerIsRequiredForDefaultPortException() {
        for (String marker : HOSTED_CI.keySet()) {
            Map<String, String> incomplete = new HashMap<>(HOSTED_CI);
            incomplete.remove(marker);
            assertThrows(AssertionError.class,
                    () -> AuthRealDbIntegrationTest.requireFixtureJdbcUrl(CI_DB, incomplete), marker);
        }
    }

    @Test
    void selfHostedWrongOsAndUnrelatedWorkflowCannotUseDefaultPort() {
        for (Map<String, String> override : List.of(
                Map.of("RUNNER_ENVIRONMENT", "self-hosted"),
                Map.of("RUNNER_OS", "Windows"),
                Map.of("GITHUB_WORKFLOW", "Frontend CI"),
                Map.of("GITHUB_ACTIONS", "false"), Map.of("CI", "false"))) {
            Map<String, String> invalid = new HashMap<>(HOSTED_CI);
            invalid.putAll(override);
            assertThrows(AssertionError.class,
                    () -> AuthRealDbIntegrationTest.requireFixtureJdbcUrl(CI_DB, invalid), override.toString());
        }
    }

    @Test
    void rejectsDefaultPortOrWrongDatabaseOnLocal() {
        for (String url : List.of(CI_DB,
                "jdbc:mysql://127.0.0.1:3306/ess_safe_test",
                "jdbc:mysql://127.0.0.1:33476/exam_scheduling",
                "jdbc:mysql://127.0.0.1:1000/ess_ci_oracle_test",
                "jdbc:mysql://127.0.0.1:70000/ess_ci_oracle_test",
                "jdbc:mysql://localhost:33476/ess_ci_oracle_test")) {
            assertThrows(AssertionError.class,
                    () -> AuthRealDbIntegrationTest.requireFixtureJdbcUrl(url, Map.of()), url);
        }
    }

    @Test
    void hostedCiStillRejectsRemoteWrongSchemaOrUnmatchedPort() {
        for (String url : List.of(
                "jdbc:mysql://mysql.example.test:3306/ess_db",
                "jdbc:mysql://localhost:3306/exam_scheduling",
                "jdbc:mysql://localhost:3307/ess_db",
                "jdbc:mysql://127.0.0.1:3306/ess_other_test",
                "jdbc:mysql://127.0.0.1:33476/ess_db")) {
            assertThrows(AssertionError.class,
                    () -> AuthRealDbIntegrationTest.requireFixtureJdbcUrl(url, HOSTED_CI), url);
        }
    }

    @Test
    void rejectsUserInfoFragmentsAndNonMysqlUrls() {
        for (String url : List.of(
                "jdbc:mysql://127.0.0.1:33476@mysql.example.test:33476/ess_ci_oracle_test",
                LOCAL_DB + "#fragment",
                "jdbc:postgresql://127.0.0.1:33476/ess_ci_oracle_test")) {
            assertThrows(AssertionError.class,
                    () -> AuthRealDbIntegrationTest.requireFixtureJdbcUrl(url, HOSTED_CI), url);
        }
    }
}
