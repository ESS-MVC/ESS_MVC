package com.ess.mvc;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
/** Refuse accidental startup against the original/shared DB or real SMTP. */
public final class MvcIsolationGuard implements EnvironmentPostProcessor, Ordered {
    static final String DATABASE = "jdbc:mysql://127.0.0.1:33382/ess_mvc_test?useSSL=false&serverTimezone=Asia/Ho_Chi_Minh&allowPublicKeyRetrieval=true&characterEncoding=UTF-8";
    static final String SCALE_SCHEMA = "ess_mvc_scale_qa";
    static final String SCALE_DATABASE = DATABASE.replace("/ess_mvc_test?", "/" + SCALE_SCHEMA + "?");
    @Override public int getOrder() { return Ordered.LOWEST_PRECEDENCE; }
    @Override public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        validate(environment, java.nio.file.Path.of(System.getProperty("user.dir")));
    }
    static void validate(ConfigurableEnvironment environment, java.nio.file.Path workingDirectory) {
        boolean scaleQa = environment.getProperty("app.mvc.scale-qa", Boolean.class, false);
        String expectedDatabase = scaleQa ? SCALE_DATABASE : DATABASE;
        String expectedUser = scaleQa ? SCALE_SCHEMA : "ess_mvc";
        String expectedSchema = scaleQa ? SCALE_SCHEMA : "ess_mvc_test";
        // Scale mode has a separate working directory, backup catalog and uploads.
        // Never accept arbitrary schemas, ports or usernames, even in QA.
        if (scaleQa && (!workingDirectory.toAbsolutePath().normalize().endsWith(java.nio.file.Path.of("ESS_MVC", "mvc-runtime", "scale-qa"))
                || !"./uploads".equals(environment.getProperty("app.file.upload-dir", ""))))
            throw new IllegalStateException("Scale QA requires its own scale-qa directory and uploads.");
        String url = environment.getProperty("spring.datasource.url", "");
        if (!url.equals(expectedDatabase)
                || !environment.getProperty("spring.datasource.username", "").equals(expectedUser))
            throw new IllegalStateException("ESS_MVC requires its isolated database: 127.0.0.1:33382/ess_mvc_test.");
        String flywayUrl = environment.getProperty("spring.flyway.url", url);
        String flywayUser = environment.getProperty("spring.flyway.user", expectedUser);
        if (!expectedDatabase.equals(flywayUrl) || !expectedUser.equals(flywayUser))
            throw new IllegalStateException("ESS_MVC Flyway must use isolated datasource.");
        if (!environment.getProperty("spring.mail.host", "").equals("127.0.0.1")
                || !environment.getProperty("spring.mail.port", "").equals("33383"))
            throw new IllegalStateException("ESS_MVC permits local-only SMTP test target.");
        if (!expectedSchema.equals(environment.getProperty("app.backup.db-name", "ess_mvc_test")))
            throw new IllegalStateException("Backup/restore must target ESS_MVC database.");
        if (!environment.getProperty("server.address", "").equals("127.0.0.1")
                || !environment.getProperty("server.port", "").equals("15267"))
            throw new IllegalStateException("ESS_MVC is local only.");
    }
}
