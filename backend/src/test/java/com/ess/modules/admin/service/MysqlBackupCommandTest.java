package com.ess.modules.admin.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MysqlBackupCommandTest {
    @TempDir Path directory;

    @Test
    void dumpRetainsArgumentsCredentialChannelAndOutputRedirect() throws Exception {
        File executable = Files.createFile(directory.resolve("a client.exe")).toFile();
        File dump = directory.resolve("fixture.sql").toFile();
        var command = MysqlBackupCommand.forDump(executable, "127.0.0.1", "33364", "fixture-user",
                "fixture_database", "synthetic-test-only", dump);

        assertEquals(List.of(executable.getAbsolutePath(), "--protocol=tcp", "-h", "127.0.0.1", "-P", "33364",
                "-u", "fixture-user", "--default-character-set=utf8mb4", "--single-transaction",
                "--no-tablespaces", "--ignore-table=fixture_database.auth_sessions",
                "--ignore-table=fixture_database.login_ip_attempts",
                "--ignore-table=fixture_database.flyway_schema_history", "fixture_database"), command.command());
        assertEquals("synthetic-test-only", command.environment().get("MYSQL_PWD"));
        assertEquals(ProcessBuilder.Redirect.to(dump), command.redirectOutput());
        assertEquals(ProcessBuilder.Redirect.PIPE, command.redirectInput());
        assertEquals(ProcessBuilder.Redirect.PIPE, command.redirectError());
        assertFalse(command.redirectErrorStream());
        assertFalse(dump.exists(), "Constructing the command must not launch or write");
    }

    @Test
    void restoreKeepsInputAndDiscardsCombinedDiagnosticsWithoutDumpOnlyOptions() throws Exception {
        File executable = Files.createFile(directory.resolve("fixture-client.exe")).toFile();
        File source = Files.writeString(directory.resolve("restore.sql"), "-- fixture").toFile();
        var command = MysqlBackupCommand.forRestore(executable, "127.0.0.1", "33364", "fixture-user",
                "fixture_database", "synthetic-test-only", source);

        assertEquals(List.of(executable.getAbsolutePath(), "--protocol=tcp", "-h", "127.0.0.1", "-P", "33364",
                "-u", "fixture-user", "--default-character-set=utf8mb4", "fixture_database"), command.command());
        assertEquals("synthetic-test-only", command.environment().get("MYSQL_PWD"));
        assertEquals(ProcessBuilder.Redirect.from(source), command.redirectInput());
        assertSame(ProcessBuilder.Redirect.DISCARD, command.redirectOutput());
        assertTrue(command.redirectErrorStream());
        assertEquals("-- fixture", Files.readString(source.toPath()));
    }

    @Test
    void usesExistingConfiguredFileAndDoesNotTreatDirectoryAsAnExecutable() throws Exception {
        File configured = Files.createFile(directory.resolve("fixture-client.exe")).toFile();
        assertEquals(configured, MysqlBackupCommand.resolveExecutable(configured.getPath(), "unused-fallback"));
        assertNull(MysqlBackupCommand.resolveExecutable(directory.toString(), null));
        assertNull(MysqlBackupCommand.resolveExecutable(directory.resolve("missing").toString(), null));
    }
}
