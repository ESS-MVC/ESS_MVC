package com.ess.modules.admin.service;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Builds the existing backup and restore commands; starting and supervising them remains the caller's job. */
final class MysqlBackupCommand {
    private MysqlBackupCommand() {}

    static ProcessBuilder forDump(File executable, String host, String port, String username,
            String database, String configuredPassword, File target) {
        ProcessBuilder builder = new ProcessBuilder(
                executable.getAbsolutePath(), "--protocol=tcp", "-h", host, "-P", port, "-u", username,
                "--default-character-set=utf8mb4", "--single-transaction", "--no-tablespaces",
                "--ignore-table=" + database + ".auth_sessions",
                "--ignore-table=" + database + ".login_ip_attempts",
                // Flyway history belongs to the deployed schema, not to restored application data.
                "--ignore-table=" + database + ".flyway_schema_history", database);
        configurePassword(builder, configuredPassword);
        builder.redirectOutput(target);
        return builder;
    }

    static ProcessBuilder forRestore(File executable, String host, String port, String username,
            String database, String configuredPassword, File source) {
        ProcessBuilder builder = new ProcessBuilder(
                executable.getAbsolutePath(), "--protocol=tcp", "-h", host, "-P", port, "-u", username,
                "--default-character-set=utf8mb4", database);
        configurePassword(builder, configuredPassword);
        builder.redirectInput(source);
        builder.redirectErrorStream(true);
        // Do not retain diagnostics that may contain data from the SQL file.
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        return builder;
    }

    /** Production only: use a pinned local MariaDB executable, never a PATH/config fallback. */
    static File requirePinnedMariaDbClient(String configuredPath, String expectedSha256, String expectedVersion) {
        try {
            Path path = canonicalRegularFile(configuredPath);
            if (expectedSha256 == null || !expectedSha256.matches("[0-9a-f]{64}")
                    || expectedVersion == null || !expectedVersion.matches("[0-9]+\\.[0-9]+\\.[0-9]+"))
                throw new IllegalStateException("Native client identity not configured.");
            try (var in = Files.newInputStream(path)) {
                var md = MessageDigest.getInstance("SHA-256");
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) != -1;) md.update(buffer, 0, n);
                if (!MessageDigest.isEqual(HexFormat.of().parseHex(expectedSha256), md.digest()))
                    throw new IllegalStateException("Native client fingerprint mismatch.");
            }
            ProcessBuilder version = new ProcessBuilder(path.toString(), "--no-defaults", "--version");
            clearClientVariables(version);
            version.redirectErrorStream(true);
            Process process = version.start();
            try {
                if (!process.waitFor(3, TimeUnit.SECONDS)) throw new IllegalStateException("Native client version timeout.");
                // Bound diagnostics and never log vendor stdout or environment.
                String output = new String(process.getInputStream().readNBytes(513), java.nio.charset.StandardCharsets.UTF_8);
                String expected = "Distrib " + expectedVersion + "-MariaDB";
                if (process.exitValue() != 0 || output.length() > 512 || !output.contains(expected)
                        || !output.matches("(?s).*" + java.util.regex.Pattern.quote(expected) + "(?:\\s|,|$).*"))
                    throw new IllegalStateException("Native MariaDB client version not verified.");
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly();
                    process.waitFor(2, TimeUnit.SECONDS);
                }
            }
            return path.toFile();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Native client verification interrupted.");
        } catch (IOException | java.security.NoSuchAlgorithmException | IllegalArgumentException e) {
            throw new IllegalStateException("Native client identity not verified.");
        }
    }

    static Path canonicalRegularFile(String value) throws IOException {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Required local native file missing.");
        Path path = Path.of(value);
        if (!path.isAbsolute() || !path.equals(path.normalize()) || !path.equals(path.toRealPath())
                || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path))
            throw new IllegalArgumentException("Required local native file not canonical.");
        return path;
    }

    /** Read-only native TLS connection attestation before production backup/restore mutation. */
    static ProcessBuilder verifiedTlsProbe(File executable, String host, String port, String username,
            String database, String configuredPassword, Path ca) {
        var builder = new ProcessBuilder(executable.getAbsolutePath(), "--protocol=tcp", "-h", host, "-P", port,
                "-u", username, "--connect-timeout=3", "--batch", "--skip-column-names", "--raw",
                "--execute=SELECT DATABASE(),@@port,SUBSTRING_INDEX(CURRENT_USER(),'@',1); SHOW SESSION STATUS LIKE 'Ssl_version';",
                database);
        secureMariaDbCommand(builder, ca, configuredPassword);
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        return builder;
    }

    static void requireVerifiedTlsConnection(File executable, String host, String port, String username,
            String database, String configuredPassword, Path ca) {
        Process process = null;
        try {
            process = verifiedTlsProbe(executable, host, port, username, database, configuredPassword, ca).start();
            if (!process.waitFor(6, TimeUnit.SECONDS)) throw new IllegalStateException("Native TLS probe timeout.");
            String output = new String(process.getInputStream().readNBytes(513), java.nio.charset.StandardCharsets.UTF_8);
            String expected = database + "\t" + port + "\t" + username + "\nSsl_version\tTLSv1.3";
            // The CLI emits two row lines, no labels except the constant status variable.
            if (process.exitValue() != 0 || output.length() > 512
                    || !output.replace("\r\n", "\n").strip().equals(expected))
                throw new IllegalStateException("Native TLS connection not verified.");
        } catch (IOException e) {
            throw new IllegalStateException("Native TLS connection not verified.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Native TLS verification interrupted.");
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    static ProcessBuilder verifiedTlsDump(File executable, String host, String port, String username,
            String database, String configuredPassword, File target, Path ca) {
        var builder = forDump(executable, host, port, username, database, configuredPassword, target);
        secureMariaDbCommand(builder, ca, configuredPassword);
        // Do not retain potentially sensitive native diagnostic output in production.
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        return builder;
    }

    static ProcessBuilder verifiedTlsRestore(File executable, String host, String port, String username,
            String database, String configuredPassword, File source, Path ca) {
        var builder = forRestore(executable, host, port, username, database, configuredPassword, source);
        secureMariaDbCommand(builder, ca, configuredPassword);
        return builder;
    }

    private static void secureMariaDbCommand(ProcessBuilder builder, Path ca, String configuredPassword) {
        if (configuredPassword == null || configuredPassword.isBlank() || ca == null)
            throw new IllegalArgumentException("Native TLS configuration missing.");
        try {
            canonicalRegularFile(ca.toString());
        } catch (IOException e) {
            throw new IllegalArgumentException("Native TLS CA not verified.");
        }
        // MariaDB options: --no-defaults MUST be first to avoid other local client configuration.
        builder.command().addAll(1, List.of("--no-defaults", "--ssl", "--ssl-ca=" + ca,
                "--ssl-verify-server-cert", "--tls-version=TLSv1.3"));
        clearClientVariables(builder);
        builder.environment().put("MYSQL_PWD", configuredPassword);
    }

    private static void clearClientVariables(ProcessBuilder builder) {
        builder.environment().keySet().removeIf(key -> {
            String upper = key.toUpperCase(Locale.ROOT);
            return upper.startsWith("MYSQL_") || upper.startsWith("MARIADB_");
        });
    }

    private static void configurePassword(ProcessBuilder builder, String configuredPassword) {
        String effectivePassword = (configuredPassword != null && !configuredPassword.isEmpty())
                ? configuredPassword : System.getenv("DB_PASSWORD");
        if (effectivePassword != null && !effectivePassword.isEmpty()) {
            builder.environment().put("MYSQL_PWD", effectivePassword);
        }
    }

    static File resolveExecutable(String configuredPath, String fallbackName) {
        if (configuredPath != null && !configuredPath.isBlank()) {
            File executable = new File(configuredPath);
            if (executable.exists() && executable.isFile()) {
                return executable;
            }
        }
        if (fallbackName != null && !fallbackName.isBlank()) {
            boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
            String binaryName = windows && !fallbackName.endsWith(".exe") ? fallbackName + ".exe" : fallbackName;
            List<String> candidates = new ArrayList<>(List.of(
                    "/usr/bin/" + fallbackName,
                    "/usr/local/bin/" + fallbackName,
                    "C:/xampp/mysql/bin/" + binaryName));
            String path = System.getenv("PATH");
            if (path != null) {
                for (String dir : path.split(File.pathSeparator)) {
                    if (dir != null && !dir.isBlank()) {
                        candidates.add(dir + File.separator + binaryName);
                    }
                }
            }
            for (String candidate : candidates) {
                File file = new File(candidate);
                if (file.exists() && file.isFile()) {
                    return file;
                }
            }
        }
        return null;
    }
}
