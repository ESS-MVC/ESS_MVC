package com.ess.mvc;
import com.ess.modules.auth.service.UserService;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Profiles;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
/** Keep QA isolated and require a standalone, fail-closed deployment contract for production. */
public final class MvcIsolationGuard implements EnvironmentPostProcessor, Ordered {
    static final String DATABASE = "jdbc:mysql://127.0.0.1:33382/ess_mvc_test?useSSL=false&serverTimezone=Asia/Ho_Chi_Minh&allowPublicKeyRetrieval=true&characterEncoding=UTF-8";
    static final String SCALE_SCHEMA = "ess_mvc_scale_qa";
    static final String SCALE_DATABASE = DATABASE.replace("/ess_mvc_test?", "/" + SCALE_SCHEMA + "?");
    @Override public int getOrder() { return Ordered.LOWEST_PRECEDENCE; }
    @Override public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        validateStartup(environment, Path.of(System.getProperty("user.dir")),
                System.getProperty("javax.net.ssl.trustStore", ""));
    }

    static void validateStartup(ConfigurableEnvironment environment, Path workingDirectory, String trustStorePath) {
        validate(environment, workingDirectory, trustStorePath);
        if (environment.acceptsProfiles(Profiles.of("production"))) {
            validateBootstrapContract(environment);
        }
    }
    // This is only the environment/bootstrap wiring precondition, not proof of database readiness.
    // The eager production component invokes the transactional service against the actual DataSource
    // and must finish its seed retirement, ledger and admin checks before the web lifecycle starts.
    private static void validateBootstrapContract(ConfigurableEnvironment environment) {
        expect(environment, "app.mvc.bootstrap.seed-provenance-attested", "true");
        Class<?> startup = UserService.ProductionAccountStartup.class;
        var profile = startup.getAnnotation(org.springframework.context.annotation.Profile.class);
        var lazy = startup.getAnnotation(org.springframework.context.annotation.Lazy.class);
        require(startup.isAnnotationPresent(org.springframework.stereotype.Component.class)
                        && java.lang.reflect.Modifier.isStatic(startup.getModifiers())
                        && org.springframework.beans.factory.SmartInitializingSingleton.class.isAssignableFrom(startup)
                        && profile != null && profile.value().length == 1 && "production".equals(profile.value()[0])
                        && lazy != null && !lazy.value(),
                "required eager production account startup component is unavailable");
        String admin = setting(environment, "app.mvc.bootstrap.admin-username");
        require(admin.matches("[a-zA-Z][a-zA-Z0-9._-]{2,49}")
                        && !UserService.ProductionAccountStartup.isReservedIdentifier(admin),
                "named administrator must be a distinct nonseed identifier");
        String provision = setting(environment, "app.mvc.bootstrap.provision-initial-admin");
        require("true".equals(provision) || "false".equals(provision), "explicit initial administrator provisioning policy");
        String passwordFile = setting(environment, "app.mvc.bootstrap.password-file");
        if (!passwordFile.isEmpty()) {
            require("true".equals(provision), "password file only allowed for explicit initial provisioning");
            // A completed first run no longer needs the one-time file. Validate its path shape here;
            // the eager service checks existence, canonical path and credential only if creating the admin.
            absolutePath(passwordFile, "initial administrator password file");
        }
    }

    static void validate(ConfigurableEnvironment environment, Path workingDirectory) {
        validate(environment, workingDirectory, System.getProperty("javax.net.ssl.trustStore", ""));
    }

    static void validate(ConfigurableEnvironment environment, Path workingDirectory, String trustStorePath) {
        boolean production = environment.acceptsProfiles(Profiles.of("production"));
        boolean staging = environment.acceptsProfiles(Profiles.of("staging"));
        if (production || staging) {
            String protectedProfile = production ? "production" : "staging";
            String[] active = environment.getActiveProfiles();
            require(active.length == 1 && protectedProfile.equals(active[0])
                    && !Boolean.TRUE.equals(environment.getProperty("app.mvc.scale-qa", Boolean.class, false)),
                    "protected profile must be explicit and standalone");
            if (production) {
                validateProduction(environment, workingDirectory, trustStorePath);
                return;
            }
            validatePrivateWeb(environment);
        }
        validateIsolatedQa(environment, workingDirectory);
    }

    private static void validateIsolatedQa(ConfigurableEnvironment environment, Path workingDirectory) {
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

    private static final String LOOPBACK = "127.0.0.1";
    private static final String PROD_SCHEMA = "ess_mvc_prod";
    private static final int MAX_CONTRACT_BYTES = 4096;
    private static final Set<String> CONTRACT_KEYS =
            Set.of("version", "db-port", "smtp-port", "http-port", "work-dir");
    private static final Set<Integer> EXCLUDED_PORTS = Set.of(3306, 8080, 33382, 33383, 15267);
    private static final Set<String> HIKARI_KEYS =
            Set.of("connection-timeout", "validation-timeout", "maximum-pool-size", "minimum-idle");
    private static final Set<String> SMTP_KEYS = Set.of("mail.smtp.auth", "mail.smtp.starttls.enable",
            "mail.smtp.starttls.required", "mail.smtp.ssl.enable", "mail.smtp.ssl.protocols",
            "mail.smtp.ssl.checkserveridentity", "mail.smtp.localhost", "mail.smtp.connectiontimeout",
            "mail.smtp.timeout", "mail.smtp.writetimeout");

    private record ProductionContract(int dbPort, int smtpPort, int httpPort, Path workDir) {}

    static String productionJdbcUrl(int dbPort) {
        return "jdbc:mysql://" + LOOPBACK + ":" + dbPort + "/" + PROD_SCHEMA
                + "?sslMode=VERIFY_IDENTITY&tlsVersions=TLSv1.3&serverTimezone=Asia/Ho_Chi_Minh&characterEncoding=UTF-8";
    }

    private static void validateProduction(ConfigurableEnvironment environment, Path workingDirectory, String trustStorePath) {
        ProductionContract contract = readProductionContract(setting(environment, "app.mvc.production-contract"));
        Path state = canonicalDirectory(workingDirectory, "working directory");
        require(state.equals(contract.workDir()), "working directory");
        expect(environment, "server.address", LOOPBACK);
        expect(environment, "server.port", Integer.toString(contract.httpPort()));
        expect(environment, "server.servlet.context-path", "/api/v1");
        validatePrivateWeb(environment);
        expect(environment, "server.http2.enabled", "false");
        expect(environment, "spring.main.lazy-initialization", "false");
        expect(environment, "debug", "false");
        expect(environment, "trace", "false");
        require(boundSettings(environment, "logging.level").values().stream()
                .allMatch(level -> Set.of("INFO", "WARN", "ERROR", "OFF").contains(level.toUpperCase(java.util.Locale.ROOT))),
                "debug/trace logging is not allowed");
        expect(environment, "app.cors.allowed-origins", "");
        expect(environment, "app.file.upload-dir", "uploads");
        canonicalDirectory(state.resolve("uploads"), "uploads");
        Path databaseDir = canonicalDirectory(state.resolve("database"), "backup database directory");
        canonicalDirectory(databaseDir.resolve("backups"), "backup directory");
        expect(environment, "logging.file.name", "logs/ess-mvc.log");
        canonicalDirectory(state.resolve("logs"), "logs");
        if (Files.exists(state.resolve("logs/ess-mvc.log"), LinkOption.NOFOLLOW_LINKS)) {
            canonicalFile(state.resolve("logs/ess-mvc.log"), "log file");
        }

        Path trustStore = canonicalFile(trustStorePath, "JVM service truststore");
        Path keyStore = tlsKeyStore(environment);
        require(!trustStore.equals(keyStore), "service truststore must be separate from the HTTPS key store");
        expect(environment, "spring.datasource.url", productionJdbcUrl(contract.dbPort()));
        expect(environment, "spring.datasource.username", PROD_SCHEMA);
        expect(environment, "spring.datasource.driver-class-name", "com.mysql.cj.jdbc.Driver");
        rejectPresent(environment, "spring.datasource.jndi-name", "spring.datasource.type",
                "spring.flyway.url", "spring.flyway.user", "spring.flyway.password");
        require(HIKARI_KEYS.containsAll(boundKeys(environment, "spring.datasource.hikari")), "Hikari pool allowlist");
        int connectionTimeout = boundedInteger(setting(environment, "spring.datasource.hikari.connection-timeout"),
                250, 2000, "connection timeout");
        int validationTimeout = boundedInteger(setting(environment, "spring.datasource.hikari.validation-timeout"),
                250, 1000, "validation timeout");
        require(validationTimeout < connectionTimeout, "validation timeout must be shorter than connection timeout");
        int maxPool = boundedInteger(setting(environment, "spring.datasource.hikari.maximum-pool-size"), 1, 32, "maximum pool size");
        boundedInteger(setting(environment, "spring.datasource.hikari.minimum-idle"), 0, maxPool, "minimum pool size");
        expect(environment, "spring.sql.init.mode", "never");
        expect(environment, "spring.jpa.generate-ddl", "false");
        expect(environment, "spring.jpa.hibernate.ddl-auto", "validate");
        expect(environment, "spring.jpa.show-sql", "false");
        require(Set.of("hibernate.dialect", "hibernate.format_sql", "hibernate[format_sql]").containsAll(
                boundKeys(environment, "spring.jpa.properties")), "JPA property allowlist");
        expect(environment, "spring.flyway.enabled", "false");
        expect(environment, "spring.flyway.baseline-on-migrate", "false");
        expect(environment, "spring.flyway.clean-disabled", "true");
        expect(environment, "spring.flyway.create-schemas", "false");
        expect(environment, "app.backup.db-name", PROD_SCHEMA);
        canonicalFile(setting(environment, "app.backup.native-tls-ca"), "native backup CA");
        pinBinary(environment, "app.backup.mysql-path", "app.backup.native-mysql-sha256");
        pinBinary(environment, "app.backup.mysqldump-path", "app.backup.native-mysqldump-sha256");
        require(setting(environment, "app.backup.native-client-version").matches("[1-9][0-9]{0,2}\\.[0-9]{1,3}\\.[0-9]{1,3}"),
                "native MariaDB client version");

        expect(environment, "spring.mail.host", LOOPBACK);
        expect(environment, "spring.mail.port", Integer.toString(contract.smtpPort()));
        expect(environment, "spring.mail.protocol", "smtp");
        expect(environment, "spring.mail.test-connection", "false");
        require(!setting(environment, "spring.mail.username").isBlank(), "SMTP username");
        require(setting(environment, "spring.mail.from").matches("[^\\s<>@]+@[^\\s<>@]+"), "SMTP sender");
        rejectPresent(environment, "spring.mail.jndi-name");
        require(SMTP_KEYS.containsAll(boundKeys(environment, "spring.mail.properties")), "SMTP property allowlist");
        expect(environment, "spring.mail.properties.mail.smtp.auth", "true");
        expect(environment, "spring.mail.properties.mail.smtp.starttls.enable", "true");
        expect(environment, "spring.mail.properties.mail.smtp.starttls.required", "true");
        expect(environment, "spring.mail.properties.mail.smtp.ssl.enable", "false");
        expect(environment, "spring.mail.properties.mail.smtp.ssl.checkserveridentity", "true");
        expect(environment, "spring.mail.properties.mail.smtp.ssl.protocols", "TLSv1.3");

        String dbSecret = externalSecret(environment, "spring.datasource.password");
        String mailSecret = externalSecret(environment, "spring.mail.password");
        String tlsSecret = externalSecret(environment, "server.ssl.key-store-password");
        String jwt = externalSecret(environment, "app.jwt.secret");
        require(!jwt.matches("[a-fA-F0-9]+"), "JWT secret must be independent random Base64");
        try {
            byte[] value = Base64.getDecoder().decode(jwt);
            require(value.length >= 32 && Base64.getEncoder().encodeToString(value).equals(jwt),
                    "JWT secret must be canonical Base64 (32+ bytes)");
        } catch (IllegalArgumentException invalidEncoding) {
            throw rejected("JWT secret encoding");
        }
        require(!dbSecret.equals(mailSecret) && !dbSecret.equals(tlsSecret) && !dbSecret.equals(jwt)
                && !mailSecret.equals(tlsSecret) && !mailSecret.equals(jwt) && !tlsSecret.equals(jwt),
                "credentials must be independent");
    }

    private static void validatePrivateWeb(ConfigurableEnvironment environment) {
        expect(environment, "server.shutdown", "graceful");
        expect(environment, "server.ssl.enabled", "true");
        expect(environment, "server.ssl.enabled-protocols", "TLSv1.3");
        expect(environment, "server.ssl.key-store-type", "PKCS12");
        rejectPresent(environment, "server.ssl.bundle");
        tlsKeyStore(environment);
        require(!setting(environment, "server.ssl.key-store-password").isBlank(), "HTTPS key store password");
        expect(environment, "server.servlet.session.cookie.secure", "true");
        expect(environment, "server.servlet.session.cookie.http-only", "true");
        expect(environment, "server.servlet.session.cookie.same-site", "lax");
        expect(environment, "server.forward-headers-strategy", "none");
        expect(environment, "app.audit.trusted-proxies", "");
        expect(environment, "springdoc.api-docs.enabled", "false");
        expect(environment, "springdoc.swagger-ui.enabled", "false");
    }

    private static Path tlsKeyStore(ConfigurableEnvironment environment) {
        try {
            return canonicalFile(Path.of(URI.create(setting(environment, "server.ssl.key-store"))), "HTTPS key store");
        } catch (IllegalArgumentException | java.nio.file.FileSystemNotFoundException invalidUri) {
            throw rejected("HTTPS key store URI");
        }
    }

    private static void pinBinary(ConfigurableEnvironment environment, String pathKey, String digestKey) {
        Path executable = canonicalFile(setting(environment, pathKey), pathKey);
        String expected = setting(environment, digestKey);
        require(expected.matches("[0-9a-f]{64}"), digestKey);
        try (var stream = Files.newInputStream(executable, LinkOption.NOFOLLOW_LINKS)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[16384];
            for (int count; (count = stream.read(buffer)) != -1;) digest.update(buffer, 0, count);
            require(expected.equals(HexFormat.of().formatHex(digest.digest())), digestKey);
        } catch (IOException | NoSuchAlgorithmException | UnsupportedOperationException invalidBinary) {
            throw rejected("unreadable pinned native client");
        }
    }

    private static ProductionContract readProductionContract(String fileName) {
        Path file = canonicalFile(fileName, "production contract");
        Map<String, String> entries = new HashMap<>();
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = input.readNBytes(MAX_CONTRACT_BYTES + 1);
            require(data.length > 0 && data.length <= MAX_CONTRACT_BYTES, "production contract size");
            String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString();
            for (String line : text.lines().toList()) {
                int split = line.indexOf('=');
                require(split > 0 && split < line.length() - 1 && line.trim().equals(line)
                        && line.chars().noneMatch(Character::isISOControl), "production contract syntax");
                String name = line.substring(0, split);
                String value = line.substring(split + 1);
                require(CONTRACT_KEYS.contains(name) && entries.putIfAbsent(name, value) == null,
                        "production contract field");
            }
        } catch (IOException | UnsupportedOperationException invalidFile) {
            throw rejected("production contract is unreadable");
        }
        require(entries.keySet().equals(CONTRACT_KEYS) && "1".equals(entries.get("version")), "production contract version/fields");
        int db = port(entries.get("db-port"));
        int smtp = port(entries.get("smtp-port"));
        int https = port(entries.get("http-port"));
        require(db != smtp && db != https && smtp != https, "ports must be distinct");
        return new ProductionContract(db, smtp, https, canonicalDirectory(
                absolutePath(entries.get("work-dir"), "contract working directory"), "contract working directory"));
    }

    private static int port(String value) {
        int port = boundedInteger(value, 1024, 65535, "production port");
        require(!EXCLUDED_PORTS.contains(port), "production port conflicts with a protected instance");
        return port;
    }

    private static int boundedInteger(String value, int min, int max, String label) {
        require(value.matches("0|[1-9][0-9]{0,5}"), label);
        int parsed = Integer.parseInt(value);
        require(parsed >= min && parsed <= max, label);
        return parsed;
    }

    private static String externalSecret(ConfigurableEnvironment env, String key) {
        String value = setting(env, key);
        require(value.length() >= 24 && value.length() <= 512 && value.strip().equals(value)
                && value.chars().distinct().count() >= 10L && value.chars().noneMatch(Character::isISOControl),
                "external secret for " + key);
        return value;
    }

    private static Set<String> boundKeys(ConfigurableEnvironment environment, String prefix) {
        return boundSettings(environment, prefix).keySet();
    }

    private static Map<String, String> boundSettings(ConfigurableEnvironment environment, String prefix) {
        try {
            return Binder.get(environment).bind(prefix, Bindable.mapOf(String.class, String.class))
                    .orElseGet(Map::of);
        } catch (RuntimeException invalidBinding) {
            throw rejected("invalid " + prefix + " settings");
        }
    }

    private static Path absolutePath(String input, String label) {
        try {
            Path path = Path.of(input);
            require(!input.isBlank() && path.isAbsolute() && path.equals(path.normalize()), label);
            return path;
        } catch (IllegalArgumentException invalidPath) {
            throw rejected(label);
        }
    }

    private static Path canonicalFile(String input, String label) {
        return canonicalFile(absolutePath(input, label), label);
    }

    private static Path canonicalFile(Path input, String label) {
        try {
            require(input.isAbsolute() && input.equals(input.normalize())
                    && Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS) && Files.isReadable(input)
                    && input.equals(input.toRealPath()), label);
            return input;
        } catch (IOException | SecurityException invalidPath) {
            throw rejected(label);
        }
    }

    private static Path canonicalDirectory(Path input, String label) {
        try {
            require(input.isAbsolute() && input.equals(input.normalize())
                    && Files.isDirectory(input, LinkOption.NOFOLLOW_LINKS)
                    && input.equals(input.toRealPath()), label);
            return input;
        } catch (IOException | SecurityException invalidPath) {
            throw rejected(label);
        }
    }

    private static void rejectPresent(ConfigurableEnvironment environment, String... keys) {
        for (String key : keys) require(setting(environment, key).isEmpty(), "unsupported override: " + key);
    }

    private static String setting(ConfigurableEnvironment environment, String key) {
        try {
            return environment.getProperty(key, "");
        } catch (IllegalArgumentException invalidProperty) {
            throw rejected("invalid setting: " + key);
        }
    }

    private static void expect(ConfigurableEnvironment environment, String key, String value) {
        require(environment.containsProperty(key) && value.equals(setting(environment, key)), "required setting: " + key);
    }

    private static void require(boolean condition, String label) {
        if (!condition) throw rejected(label);
    }

    private static IllegalStateException rejected(String label) {
        // Do not send any configured value, path, URL or secret into log output.
        return new IllegalStateException("ESS_MVC protected profile rejected: " + label + ".");
    }
}
