package com.ess.mvc;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class MvcIsolationGuardTest {
    private MockEnvironment valid() {
        return new MockEnvironment().withProperty("spring.datasource.url", MvcIsolationGuard.DATABASE)
            .withProperty("spring.datasource.username","ess_mvc")
            .withProperty("spring.mail.host","127.0.0.1").withProperty("spring.mail.port","33383")
            .withProperty("server.address","127.0.0.1").withProperty("server.port","15267");
    }
    @Test void allowsExactIsolatedEnvironment() {
        assertDoesNotThrow(() -> new MvcIsolationGuard().postProcessEnvironment(valid(), null));
    }
    @Test void deniesOriginalAndSharedDatabase() {
        assertThrows(IllegalStateException.class, () -> new MvcIsolationGuard().postProcessEnvironment(
            valid().withProperty("spring.datasource.url","jdbc:mysql://127.0.0.1:3306/exam_scheduling_5942"), null));
    }
    @Test void deniesFlywayOverride() {
        assertThrows(IllegalStateException.class, () -> new MvcIsolationGuard().postProcessEnvironment(
            valid().withProperty("spring.flyway.url","jdbc:mysql://localhost:3306/exam_scheduling"), null));
    }
    @Test void deniesRealEmail() {
        assertThrows(IllegalStateException.class, () -> new MvcIsolationGuard().postProcessEnvironment(
            valid().withProperty("spring.mail.host","smtp.example.org"), null));
    }
    @Test void deniesOriginalBackupDatabase() {
        assertThrows(IllegalStateException.class, () -> new MvcIsolationGuard().postProcessEnvironment(
            valid().withProperty("app.backup.db-name","exam_scheduling"), null));
    }
    @Test void deniesOriginalPort() {
        assertThrows(IllegalStateException.class, () -> new MvcIsolationGuard().postProcessEnvironment(
            valid().withProperty("server.port","8080"), null));
    }
    @Test void deniesRemoteListener() {
        assertThrows(IllegalStateException.class, () -> new MvcIsolationGuard().postProcessEnvironment(
            valid().withProperty("server.address","0.0.0.0"), null));
    }
    @Test void deniesScaleSchemaWithoutExplicitOptIn() {
        assertThrows(IllegalStateException.class, () -> new MvcIsolationGuard().postProcessEnvironment(
            valid().withProperty("spring.datasource.url", MvcIsolationGuard.SCALE_DATABASE)
                .withProperty("spring.datasource.username", MvcIsolationGuard.SCALE_SCHEMA), null));
    }
    @Test void scaleModeRejectsDemoDatabaseAndSharedStorage() {
        assertThrows(IllegalStateException.class, () -> new MvcIsolationGuard().postProcessEnvironment(
            valid().withProperty("app.mvc.scale-qa", "true"), null));
    }
    private MockEnvironment scale() {
        return valid().withProperty("app.mvc.scale-qa", "true")
            .withProperty("spring.datasource.url", MvcIsolationGuard.SCALE_DATABASE)
            .withProperty("spring.datasource.username", MvcIsolationGuard.SCALE_SCHEMA)
            .withProperty("app.backup.db-name", MvcIsolationGuard.SCALE_SCHEMA)
            .withProperty("app.file.upload-dir", "./uploads");
    }
    @Test void scaleAcceptsOnlyBoundSchemaAndStorage() {
        var work = java.nio.file.Path.of("ESS_MVC", "mvc-runtime", "scale-qa");
        assertDoesNotThrow(() -> MvcIsolationGuard.validate(scale(), work));
        assertThrows(IllegalStateException.class, () -> MvcIsolationGuard.validate(scale().withProperty("spring.flyway.url", MvcIsolationGuard.DATABASE), work));
        assertThrows(IllegalStateException.class, () -> MvcIsolationGuard.validate(scale().withProperty("app.backup.db-name", "ess_mvc_test"), work));
        assertThrows(IllegalStateException.class, () -> MvcIsolationGuard.validate(scale().withProperty("app.file.upload-dir", "../uploads"), work));
        assertThrows(IllegalStateException.class, () -> MvcIsolationGuard.validate(scale(), java.nio.file.Path.of("scale-qa")));
    }

    private static final String DB_PORT = "34311";
    private static final String SMTP_PORT = "34312";
    private static final String HTTPS_PORT = "34313";
    @TempDir Path deployment;

    private record Provisioned(MockEnvironment environment, Path work, Path contract, Path trustStore) {
        void validate() {
            MvcIsolationGuard.validate(environment, work, trustStore.toString());
        }
    }

    private static String secret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static MockEnvironment privateWeb(MockEnvironment env, Path keyStore) {
        return env.withProperty("server.shutdown", "graceful")
                .withProperty("server.ssl.enabled", "true").withProperty("server.ssl.enabled-protocols", "TLSv1.3")
                .withProperty("server.ssl.key-store-type", "PKCS12")
                .withProperty("server.ssl.key-store", keyStore.toUri().toString())
                .withProperty("server.ssl.key-store-password", secret())
                .withProperty("server.servlet.session.cookie.secure", "true")
                .withProperty("server.servlet.session.cookie.http-only", "true")
                .withProperty("server.servlet.session.cookie.same-site", "lax")
                .withProperty("server.forward-headers-strategy", "none")
                .withProperty("app.audit.trusted-proxies", "")
                .withProperty("springdoc.api-docs.enabled", "false")
                .withProperty("springdoc.swagger-ui.enabled", "false");
    }

    private static String sha256(Path file) throws IOException {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(file)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private Provisioned production() throws IOException {
        Path root = deployment.toRealPath();
        Path work = Files.createDirectory(root.resolve("production-work"));
        Files.createDirectory(work.resolve("uploads"));
        Files.createDirectory(work.resolve("logs"));
        Files.createDirectory(work.resolve("database"));
        Files.createDirectory(work.resolve("database").resolve("backups"));
        Path contract = root.resolve("deployment.properties");
        Files.writeString(contract, String.join("\n", "version=1", "db-port=" + DB_PORT, "smtp-port=" + SMTP_PORT,
                "http-port=" + HTTPS_PORT, "work-dir=" + work) + "\n");
        // The guard tests verify path/configuration shape without opening credentials or network connections.
        Path keyStore = Files.createFile(root.resolve("endpoint.p12"));
        Path trustStore = Files.createFile(root.resolve("trust.p12"));
        Path backupCa = Files.createFile(root.resolve("native-ca.pem"));
        Path mysql = Files.createFile(root.resolve("mariadb.exe"));
        Path mysqlDump = Files.createFile(root.resolve("mariadb-dump.exe"));
        MockEnvironment env = privateWeb(valid(), keyStore);
        env.setActiveProfiles("production");
        env.withProperty("app.mvc.production-contract", contract.toString())
                .withProperty("app.mvc.bootstrap.seed-provenance-attested", "true")
                .withProperty("app.mvc.bootstrap.admin-username", "qa-ops-admin")
                .withProperty("app.mvc.bootstrap.provision-initial-admin", "false")
                .withProperty("server.port", HTTPS_PORT)
                .withProperty("server.servlet.context-path", "/api/v1")
                .withProperty("server.http2.enabled", "false")
                .withProperty("spring.main.lazy-initialization", "false")
                .withProperty("debug", "false").withProperty("trace", "false")
                .withProperty("app.cors.allowed-origins", "")
                .withProperty("app.file.upload-dir", "uploads")
                .withProperty("logging.file.name", "logs/ess-mvc.log")
                .withProperty("spring.datasource.url", MvcIsolationGuard.productionJdbcUrl(Integer.parseInt(DB_PORT)))
                .withProperty("spring.datasource.username", "ess_mvc_prod")
                .withProperty("spring.datasource.password", secret())
                .withProperty("spring.datasource.driver-class-name", "com.mysql.cj.jdbc.Driver")
                .withProperty("spring.datasource.hikari.connection-timeout", "2000")
                .withProperty("spring.datasource.hikari.validation-timeout", "1000")
                .withProperty("spring.datasource.hikari.maximum-pool-size", "8")
                .withProperty("spring.datasource.hikari.minimum-idle", "1")
                .withProperty("spring.flyway.enabled", "false")
                .withProperty("spring.flyway.baseline-on-migrate", "false")
                .withProperty("spring.flyway.clean-disabled", "true")
                .withProperty("spring.flyway.create-schemas", "false")
                .withProperty("spring.sql.init.mode", "never")
                .withProperty("spring.jpa.generate-ddl", "false")
                .withProperty("spring.jpa.hibernate.ddl-auto", "validate")
                .withProperty("spring.jpa.show-sql", "false")
                .withProperty("app.backup.db-name", "ess_mvc_prod")
                .withProperty("app.backup.native-tls-ca", backupCa.toString())
                .withProperty("app.backup.mysql-path", mysql.toString())
                .withProperty("app.backup.mysqldump-path", mysqlDump.toString())
                .withProperty("app.backup.native-mysql-sha256", sha256(mysql))
                .withProperty("app.backup.native-mysqldump-sha256", sha256(mysqlDump))
                .withProperty("app.backup.native-client-version", "10.4.32")
                .withProperty("spring.mail.port", SMTP_PORT)
                .withProperty("spring.mail.protocol", "smtp")
                .withProperty("spring.mail.test-connection", "false")
                .withProperty("spring.mail.username", "synthetic-test")
                .withProperty("spring.mail.from", "synthetic@example.invalid")
                .withProperty("spring.mail.password", secret())
                .withProperty("spring.mail.properties.mail.smtp.auth", "true")
                .withProperty("spring.mail.properties.mail.smtp.starttls.enable", "true")
                .withProperty("spring.mail.properties.mail.smtp.starttls.required", "true")
                .withProperty("spring.mail.properties.mail.smtp.ssl.enable", "false")
                .withProperty("spring.mail.properties.mail.smtp.ssl.checkserveridentity", "true")
                .withProperty("spring.mail.properties.mail.smtp.ssl.protocols", "TLSv1.3")
                .withProperty("app.jwt.secret", secret());
        return new Provisioned(env, work, contract, trustStore);
    }

    @Test void acceptsOnlyExplicitProductionContract() throws IOException {
        Provisioned fixture = production();
        assertDoesNotThrow(fixture::validate);
        fixture.environment().setActiveProfiles("qa");
        assertThrows(IllegalStateException.class, fixture::validate);
        fixture.environment().setActiveProfiles("production", "qa");
        assertThrows(IllegalStateException.class, fixture::validate);
        fixture.environment().setActiveProfiles("production");
        fixture.environment().setProperty("app.mvc.scale-qa", "true");
        assertThrows(IllegalStateException.class, fixture::validate);
    }

    @Test void stagingKeepsQaIsolationAndRequiresPrivateHttps() throws IOException {
        MockEnvironment stage = privateWeb(valid(), Files.createFile(deployment.resolve("staging.p12")));
        stage.setActiveProfiles("staging");
        assertDoesNotThrow(() -> MvcIsolationGuard.validate(stage, deployment));
        stage.setProperty("server.ssl.enabled-protocols", "TLSv1.2");
        assertThrows(IllegalStateException.class, () -> MvcIsolationGuard.validate(stage, deployment));
        stage.setProperty("server.ssl.enabled-protocols", "TLSv1.3");
        stage.setProperty("spring.mail.port", SMTP_PORT);
        assertThrows(IllegalStateException.class, () -> MvcIsolationGuard.validate(stage, deployment));
    }

    @Test void rejectsUnsafeProductionManifest() throws IOException {
        Provisioned fixture = production();
        String manifest = Files.readString(fixture.contract());
        for (String change : List.of(manifest + "db-port=34317\n", manifest + "unknown-key=value\n",
                manifest + "x".repeat(4096), manifest.replace("db-port=" + DB_PORT, "db-port=3306"),
                manifest.replace("smtp-port=" + SMTP_PORT, "smtp-port=" + HTTPS_PORT), manifest.replace("version=1", "version=2"))) {
            Files.writeString(fixture.contract(), change);
            assertThrows(IllegalStateException.class, fixture::validate);
        }
        Files.writeString(fixture.contract(), manifest);
        fixture.environment().setProperty("app.mvc.production-contract", fixture.contract().getParent()
                .resolve("production-work").resolve("..").resolve(fixture.contract().getFileName()).toString());
        assertThrows(IllegalStateException.class, fixture::validate);
        fixture.environment().setProperty("app.mvc.production-contract", "");
        assertThrows(IllegalStateException.class, fixture::validate);
    }

    @Test void rejectsLegacyApiPortForEveryProductionService() throws IOException {
        Provisioned fixture = production();
        String manifest = Files.readString(fixture.contract());
        for (String field : List.of("db-port=" + DB_PORT, "smtp-port=" + SMTP_PORT, "http-port=" + HTTPS_PORT)) {
            Files.writeString(fixture.contract(), manifest.replace(field, field.substring(0, field.indexOf('=') + 1) + "8080"));
            IllegalStateException failure = assertThrows(IllegalStateException.class, fixture::validate);
            assertTrue(failure.getMessage().contains("production port conflicts with a protected instance"));
        }
        Files.writeString(fixture.contract(), manifest);
        assertDoesNotThrow(fixture::validate);
    }

    @Test void productionBackupPathsMustExistAndStayInsideState() throws IOException {
        Provisioned fixture = production();
        Path database = fixture.work().resolve("database");
        Path backups = database.resolve("backups");
        assertDoesNotThrow(fixture::validate);

        Files.delete(backups);
        assertTrue(assertThrows(IllegalStateException.class, fixture::validate).getMessage().contains("backup directory"));
        Files.delete(database);
        assertTrue(assertThrows(IllegalStateException.class, fixture::validate).getMessage().contains("backup database directory"));
        Files.createDirectory(database);
        Files.createDirectory(backups);
        assertDoesNotThrow(fixture::validate);

        Path outside = Files.createDirectory(deployment.toRealPath().resolve("external-state"));
        Files.createDirectory(outside.resolve("backups"));
        // Link creation can be unavailable on Windows without an appropriate local privilege.
        Files.delete(backups);
        if (tryCreateDirectoryLink(backups, outside.resolve("backups"))) {
            try {
                assertTrue(assertThrows(IllegalStateException.class, fixture::validate).getMessage().contains("backup directory"));
            } finally {
                Files.delete(backups);
            }
        }
        Files.delete(database);
        if (tryCreateDirectoryLink(database, outside)) {
            try {
                assertTrue(assertThrows(IllegalStateException.class, fixture::validate).getMessage().contains("backup database directory"));
            } finally {
                Files.delete(database);
            }
        }
        Files.createDirectory(database);
        Files.createDirectory(backups);
        assertDoesNotThrow(fixture::validate);
    }

    private static boolean tryCreateDirectoryLink(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
            return true;
        } catch (IOException | UnsupportedOperationException linkUnavailable) {
            return false; // Missing-path checks are mandatory even when the OS denies symlinks.
        }
    }

    @ParameterizedTest
    @CsvSource({
            "spring.datasource.url,jdbc:mysql://127.0.0.1:3306/ess_api",
            "spring.datasource.hikari.jdbc-url,jdbc:mysql://127.0.0.1:3306/ess_api",
            "spring.datasource.hikari.data-source-properties.socketFactory,other",
            "spring.datasource.hikari.connection-init-sql,SELECT 1",
            "spring.datasource.jndi-name,java:comp/env/jdbc/other",
            "spring.datasource.type,javax.sql.DataSource",
            "spring.flyway.enabled,true",
            "spring.flyway.url,jdbc:mysql://127.0.0.1:3306/ess_api",
            "spring.sql.init.mode,always",
            "spring.jpa.generate-ddl,true",
            "spring.jpa.hibernate.ddl-auto,update",
            "spring.jpa.properties.hibernate.hbm2ddl.auto,create",
            "spring.jpa.properties.jakarta.persistence.schema-generation.database.action,create",
            "spring.main.lazy-initialization,true",
            "app.backup.db-name,ess_api",
            "app.backup.native-tls-ca,missing.pem",
            "app.backup.mysql-path,missing.exe",
            "app.backup.native-mysql-sha256,0000000000000000000000000000000000000000000000000000000000000000",
            "app.backup.native-client-version,unvalidated",
            "spring.mail.test-connection,true",
            "app.file.upload-dir,../uploads",
            "spring.mail.host,smtp.invalid",
            "spring.mail.jndi-name,java:comp/env/mail",
            "spring.mail.properties.mail.smtp.ssl.trust,*",
            "spring.mail.properties.mail.smtp.starttls.required,false",
            "spring.mail.properties.mail.smtp.ssl.checkserveridentity,false",
            "server.address,0.0.0.0",
            "server.ssl.enabled,false",
            "server.ssl.enabled-protocols,TLSv1.2",
            "server.servlet.session.cookie.secure,false",
            "server.forward-headers-strategy,framework",
            "app.audit.trusted-proxies,127.0.0.1",
            "springdoc.api-docs.enabled,true",
            "debug,true",
            "spring.datasource.password,known-default"})
    void rejectsInsecureProductionOverrides(String key, String value) throws IOException {
        Provisioned fixture = production();
        fixture.environment().setProperty(key, value);
        IllegalStateException failure = assertThrows(IllegalStateException.class, fixture::validate);
        assertTrue(failure.getMessage().startsWith("ESS_MVC protected profile rejected:"));
        if (!value.equals("true") && !value.equals("false") && !value.equals("*")) {
            assertFalse(failure.getMessage().contains(value), "no configured value in error");
        }
    }

    @Test void validContractWithExplicitBootstrapPassesOnlyStartupConfigurationGate() throws IOException {
        Provisioned fixture = production();
        assertDoesNotThrow(fixture::validate);
        // No Spring application, servlet listener or DataSource is started by this structural test.
        assertDoesNotThrow(() -> MvcIsolationGuard.validateStartup(
                fixture.environment(), fixture.work(), fixture.trustStore().toString()));
    }

    @ParameterizedTest
    @CsvSource({
            "app.mvc.bootstrap.seed-provenance-attested,false",
            "app.mvc.bootstrap.seed-provenance-attested,''",
            "app.mvc.bootstrap.admin-username,''",
            "app.mvc.bootstrap.admin-username,ADMIN",
            "app.mvc.bootstrap.admin-username,GV001",
            "app.mvc.bootstrap.admin-username,bad username",
            "app.mvc.bootstrap.provision-initial-admin,maybe"})
    void startupRequiresExplicitSeedAttestationAndNonseedNamedAdministrator(String key, String value)
            throws IOException {
        Provisioned fixture = production();
        fixture.environment().setProperty(key, value);
        assertThrows(IllegalStateException.class, () -> MvcIsolationGuard.validateStartup(
                fixture.environment(), fixture.work(), fixture.trustStore().toString()));
    }

    @Test void passwordFileOnlyAllowedForExplicitInitialProvision() throws IOException {
        Provisioned fixture = production();
        Path oneTimePassword = Files.createFile(deployment.toRealPath().resolve("test-provision.secret"));
        fixture.environment().setProperty("app.mvc.bootstrap.password-file", oneTimePassword.toString());
        assertThrows(IllegalStateException.class, () -> MvcIsolationGuard.validateStartup(
                fixture.environment(), fixture.work(), fixture.trustStore().toString()));
        fixture.environment().setProperty("app.mvc.bootstrap.provision-initial-admin", "true");
        // The eager service decides whether to create an admin and validates the protected one-time file.
        assertDoesNotThrow(() -> MvcIsolationGuard.validateStartup(
                fixture.environment(), fixture.work(), fixture.trustStore().toString()));
        Files.delete(oneTimePassword);
        // Existing eligible admins may restart after the one-time file was removed, even if the flag remains.
        // This asserts only structural startup validation, not first-run database readiness.
        assertDoesNotThrow(() -> MvcIsolationGuard.validateStartup(
                fixture.environment(), fixture.work(), fixture.trustStore().toString()));
        fixture.environment().setProperty("app.mvc.bootstrap.password-file", "");
        assertDoesNotThrow(() -> MvcIsolationGuard.validateStartup(
                fixture.environment(), fixture.work(), fixture.trustStore().toString()));
        fixture.environment().setProperty("app.mvc.bootstrap.password-file", "not-an-absolute-file");
        assertThrows(IllegalStateException.class, () -> MvcIsolationGuard.validateStartup(
                fixture.environment(), fixture.work(), fixture.trustStore().toString()));
        fixture.environment().setProperty("app.mvc.bootstrap.password-file", fixture.work()
                .resolve("..").resolve(oneTimePassword.getFileName()).toString());
        assertThrows(IllegalStateException.class, () -> MvcIsolationGuard.validateStartup(
                fixture.environment(), fixture.work(), fixture.trustStore().toString()));
    }

    @Test void rejectsWrongWorkingDirectoryAndMissingTrustStore() throws IOException {
        Provisioned fixture = production();
        assertThrows(IllegalStateException.class, () -> MvcIsolationGuard.validate(
                fixture.environment(), fixture.work(), ""));
        assertThrows(IllegalStateException.class, () -> MvcIsolationGuard.validate(
                fixture.environment(), fixture.contract().getParent(), fixture.trustStore().toString()));
    }
}
