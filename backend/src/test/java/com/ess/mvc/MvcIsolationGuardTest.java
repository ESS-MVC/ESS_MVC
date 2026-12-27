package com.ess.mvc;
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
}
