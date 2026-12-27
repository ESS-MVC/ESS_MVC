package com.ess.modules.admin.service;

import java.io.File;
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
