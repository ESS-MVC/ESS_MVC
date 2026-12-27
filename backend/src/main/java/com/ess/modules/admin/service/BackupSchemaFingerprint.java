package com.ess.modules.admin.service;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HexFormat;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Read-only identity of the Flyway ledger and the actual native backup schema. */
final class BackupSchemaFingerprint {
    private static final Pattern NEXT_ID = Pattern.compile("(?m)^(\\) ENGINE=[A-Za-z0-9_]+) AUTO_INCREMENT=[0-9]+(?=\\s|$)");

    // mysqldump can make this already implied charset explicit on VARCHAR/TEXT columns.
    // Consume quoted SQL and comments as whole tokens before matching a native column prefix.
    private static final Pattern NATIVE_REDUNDANT_CHARSET = Pattern.compile(
            "'(?:\\\\(?s:.)|''|[^'\\\\])*+'"
            + "|\"(?:\\\\(?s:.)|\"\"|[^\"\\\\])*+\""
            + "|/\\*[\\s\\S]*?\\*/|--[ \\t][^\\r\\n]*|#[^\\r\\n]*"
            + "|(?m)^(?<column>  `(?:``|[^`\\r\\n])+` (?:varchar\\([0-9]+\\)|text)) CHARACTER SET utf8mb4"
            + "(?= COLLATE utf8mb4_unicode_ci(?:[\\s,]|$))"
            + "|`(?:``|[^`])*+`");

    private BackupSchemaFingerprint() {}

    static String capture(DataSource source, String expectedCatalog) throws SQLException {
        if (source == null) throw new SQLException("Missing backup datasource");
        try (Connection connection = source.getConnection();
             Statement statement = connection.createStatement()) {
            if (!Objects.equals(expectedCatalog, connection.getCatalog())) {
                throw new SQLException("Backup target does not match the active datasource catalog");
            }
            MessageDigest digest = sha256();
            add(digest, "ESS_BACKUP_SCHEMA_V1");
            add(digest, "flyway");
            try (ResultSet ledger = statement.executeQuery("""
                    SELECT version, description, type, script, checksum, success
                    FROM flyway_schema_history ORDER BY installed_rank
                    """)) {
                boolean nonEmpty = false;
                while (ledger.next()) {
                    if (!ledger.getBoolean(6)) throw new SQLException("Failed migration in the current schema");
                    nonEmpty = true;
                    for (int col = 1; col <= 5; col++) add(digest, ledger.getString(col));
                }
                if (!nonEmpty) throw new SQLException("No verified Flyway history for backup");
            }

            var objects = new TreeMap<String, String>();
            try (ResultSet rows = statement.executeQuery("SHOW FULL TABLES")) {
                while (rows.next()) {
                    String kind = rows.getString(2);
                    if (!"BASE TABLE".equals(kind) && !"VIEW".equals(kind)) {
                        throw new SQLException("Unexpected object in backup catalog");
                    }
                    objects.put(rows.getString(1), kind);
                }
            }
            if (objects.isEmpty()) throw new SQLException("No objects in backup catalog");
            for (var object : objects.entrySet()) {
                boolean table = "BASE TABLE".equals(object.getValue());
                add(digest, object.getValue());
                add(digest, object.getKey());
                String show = table ? "SHOW CREATE TABLE " : "SHOW CREATE VIEW ";
                try (ResultSet definition = statement.executeQuery(show + quoted(object.getKey()))) {
                    String create = ddl(definition, 2);
                    add(digest, table ? stableCreateTable(create) : create);
                }
            }

            var triggers = new TreeSet<String>();
            try (ResultSet rows = statement.executeQuery("""
                    SELECT TRIGGER_NAME FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE()
                    """)) {
                while (rows.next()) triggers.add(rows.getString(1));
            }
            for (String trigger : triggers) {
                add(digest, "trigger");
                add(digest, trigger);
                try (ResultSet definition = statement.executeQuery("SHOW CREATE TRIGGER " + quoted(trigger))) {
                    add(digest, ddl(definition, 3));
                    add(digest, definition.getString(2)); // Native trigger SQL mode, not creation time.
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        }
    }

    static String stableCreateTable(String ddl) {
        // Exclude only the table's changing next-row ID, not AUTO_INCREMENT column semantics.
        int options = ddl.indexOf("\n) ENGINE=");
        if (options < 0) throw new IllegalArgumentException("Unrecognized table DDL");
        String withoutNextId = NEXT_ID.matcher(ddl).replaceFirst("$1"); // Match only the engine option prefix.
        return NATIVE_REDUNDANT_CHARSET.matcher(withoutNextId).replaceAll(match -> {
            String column = match.group(1);
            return Matcher.quoteReplacement(column == null ? match.group() : column);
        });
    }

    private static String ddl(ResultSet rows, int column) throws SQLException {
        if (!rows.next()) throw new SQLException("Missing native schema definition");
        String value = rows.getString(column);
        if (value == null || value.isBlank()) throw new SQLException("Missing native schema DDL");
        return value;
    }

    private static String quoted(String identifier) {
        return "\u0060" + identifier.replace("\u0060", "\u0060\u0060") + "\u0060";
    }

    private static void add(MessageDigest digest, String value) {
        // Length framing preserves boundaries and distinguishes null from the empty string.
        byte[] bytes = value == null ? null : value.getBytes(StandardCharsets.UTF_8);
        int size = bytes == null ? -1 : bytes.length;
        digest.update((byte) (size >>> 24));
        digest.update((byte) (size >>> 16));
        digest.update((byte) (size >>> 8));
        digest.update((byte) size);
        if (bytes != null) digest.update(bytes);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 required by Java", failure);
        }
    }
}
