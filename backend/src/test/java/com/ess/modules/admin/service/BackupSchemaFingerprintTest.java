package com.ess.modules.admin.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class BackupSchemaFingerprintTest {
    @TempDir Path directory;
    static final String FIXTURE = "ac".repeat(32);

    static void attestFixture(File file) throws java.io.IOException {
        SystemBackupFiles.attestBackupSchema(file, FIXTURE);
        SystemBackupFiles.attestSessionlessDump(file);
    }

    @Test
    void autoIncrementCounterIsIgnoredButSchemaIsNot() {
        String base = "CREATE TABLE example (\n id BIGINT AUTO_INCREMENT PRIMARY KEY,\n val BIGINT NULL\n) ENGINE=InnoDB";
        assertEquals(BackupSchemaFingerprint.stableCreateTable(base + " AUTO_INCREMENT=19 DEFAULT CHARSET=utf8mb4"),
                BackupSchemaFingerprint.stableCreateTable(base + " AUTO_INCREMENT=83 DEFAULT CHARSET=utf8mb4"));
        assertNotEquals(BackupSchemaFingerprint.stableCreateTable(base),
                BackupSchemaFingerprint.stableCreateTable(base.replace("val BIGINT", "val INT")));
        assertTrue(BackupSchemaFingerprint.stableCreateTable(base).contains("BIGINT AUTO_INCREMENT"));
    }

    @Test
    void nativeMysqlDumpExplicitCharsetWithSameUnicodeCollationDoesNotChangeFingerprint() {
        String original = "CREATE TABLE `t` (\n"
                + "  `name` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL,\n"
                + "  `escaped``identifier` text COLLATE utf8mb4_unicode_ci\n"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci";
        String roundTripped = original.replace(") COLLATE utf8mb4_unicode_ci",
                        ") CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci")
                .replace("text COLLATE utf8mb4_unicode_ci", "text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        assertNotEquals(original, roundTripped);
        String identity = BackupSchemaFingerprint.stableCreateTable(original);
        assertEquals(identity, BackupSchemaFingerprint.stableCreateTable(roundTripped));
        assertNotEquals(identity, BackupSchemaFingerprint.stableCreateTable(
                roundTripped.replace("varchar(100)", "varchar(99)")));
        assertNotEquals(identity, BackupSchemaFingerprint.stableCreateTable(
                roundTripped.replace("text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci",
                        "text CHARACTER SET latin1 COLLATE latin1_swedish_ci")));
        assertNotEquals(identity, BackupSchemaFingerprint.stableCreateTable(
                roundTripped.replace("text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci",
                        "text CHARACTER SET utf8mb4 COLLATE utf8mb4_bin")));
        assertNotEquals(identity, BackupSchemaFingerprint.stableCreateTable(
                roundTripped.replace(") ENGINE=InnoDB", ") ENGINE=MyISAM")));
    }

    @Test
    void charsetSignatureInSqlLiteralCommentOrIdentifierIsNotCanonicalized() {
        String signature = "  `spoof` varchar(19) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci";
        String table = "CREATE TABLE `t` (\n"
                + "  `a` text COMMENT 'literal with ''quote'' and \\' slash\n" + signature + "',\n"
                + "  `b` varchar(200) DEFAULT 'literal\n" + signature + "',\n"
                + "/* block comment\n" + signature + " */\n"
                + "  `id` bigint NOT NULL\n"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";
        assertEquals(table, BackupSchemaFingerprint.stableCreateTable(table));
        assertNotEquals(BackupSchemaFingerprint.stableCreateTable(table),
                BackupSchemaFingerprint.stableCreateTable(table.replace("varchar(19)", "varchar(18)")));
    }

    @Test
    void knownTrailerRequiresFingerprintAndExistingSessionlessMarkerInOrder() throws Exception {
        File file = Files.writeString(directory.resolve("managed.sql"), "SELECT 1;\n").toFile();
        SystemBackupFiles.attestBackupSchema(file, FIXTURE);
        assertNull(SystemBackupFiles.backupSchemaFingerprint(file));
        SystemBackupFiles.attestSessionlessDump(file);
        assertEquals(FIXTURE, SystemBackupFiles.backupSchemaFingerprint(file));
        assertTrue(SystemBackupFiles.hasSessionlessAttestation(file));
        Files.writeString(file.toPath(), "\n-- appended", java.nio.file.StandardOpenOption.APPEND);
        assertNull(SystemBackupFiles.backupSchemaFingerprint(file));
    }

    @Test
    void legacyMarkerAloneNeverCertifiesItsSchema() throws Exception {
        File file = Files.writeString(directory.resolve("legacy.sql"), "SELECT 1;\n").toFile();
        SystemBackupFiles.attestSessionlessDump(file);
        assertTrue(SystemBackupFiles.hasSessionlessAttestation(file));
        assertNull(SystemBackupFiles.backupSchemaFingerprint(file));
        assertThrows(IllegalArgumentException.class,
                () -> SystemBackupFiles.attestBackupSchema(file, "bad digest"));
    }
}
