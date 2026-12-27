package com.ess.modules.admin.service;

import com.ess.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class SystemBackupFilesTest {
    @TempDir Path directory;

    @Test
    void createsTheSameBackupSubdirectoryAndUsesTimestampPlusCollisionSuffix() throws Exception {
        var date = LocalDateTime.of(2026, 12, 21, 9, 10, 11);
        var artifactDirectory = SystemBackupFiles.directory(directory.toString());
        assertEquals(directory.resolve("database").resolve("backups"), artifactDirectory.toPath());
        assertTrue(artifactDirectory.isDirectory());
        assertEquals(artifactDirectory, SystemBackupFiles.directory(directory.toString()));

        var first = SystemBackupFiles.nextFile(artifactDirectory, SystemBackupFiles.timestamp(date),
                () -> { throw new AssertionError("Unused without collision"); });
        assertEquals("backup_ess_20261221_091011.sql", first.getName());
        assertTrue(first.isFile());
        assertEquals(0, first.length());
        Files.writeString(first.toPath(), "-- existing fixture");
        var second = SystemBackupFiles.nextFile(artifactDirectory, SystemBackupFiles.timestamp(date), () -> -31);
        assertEquals("backup_ess_20261221_0910110031.sql", second.getName());
        assertTrue(second.isFile());
        assertEquals(0, second.length());
        assertEquals("-- existing fixture", Files.readString(first.toPath()));
    }

    @Test
    void simultaneousReservationsWithIdenticalSuffixNeverOverwriteExistingOrCompetingBackups() throws Exception {
        String stamp = "20261221_091011";
        Path unsuffixed = Files.writeString(directory.resolve("backup_ess_" + stamp + ".sql"), "existing");
        Path firstSuffix = Files.writeString(directory.resolve("backup_ess_" + stamp + "0031.sql"), "existing suffix");
        int writers = 12;
        var ready = new CountDownLatch(writers);
        var start = new CountDownLatch(1);
        var futures = new ArrayList<Future<Path>>();
        try (var workers = Executors.newFixedThreadPool(writers)) {
            for (int i = 0; i < writers; i++) {
                final int writer = i;
                Callable<Path> work = () -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("Missing start signal");
                    Path output = SystemBackupFiles.nextFile(directory.toFile(), stamp, () -> -31).toPath();
                    assertEquals(0, Files.size(output), "New path must be reserved and empty");
                    Files.writeString(output, "writer " + writer);
                    return output;
                };
                futures.add(workers.submit(work));
            }
            boolean allReady = ready.await(10, TimeUnit.SECONDS);
            start.countDown();
            assertTrue(allReady, "All competing writers must start together");

            var distinct = new HashSet<Path>();
            for (int i = 0; i < writers; i++) {
                Path output = futures.get(i).get(10, TimeUnit.SECONDS);
                assertTrue(distinct.add(output), "Each writer owns a distinct path");
                assertTrue(output.getFileName().toString().matches("backup_ess_" + stamp + "[0-9]{4}[.]sql"));
                assertEquals("writer " + i, Files.readString(output));
            }
        }
        assertEquals("existing", Files.readString(unsuffixed));
        assertEquals("existing suffix", Files.readString(firstSuffix));
    }

    @Test
    void scansTheFullDumpForMixedCaseFlywayHistoryAcrossBufferBoundaries() throws Exception {
        Path archive = directory.resolve("verified.sql");
        Files.writeString(archive, "x".repeat(8189) + "FlYwAy_ScHeMa_HiStOrY" + "x".repeat(8192));
        assertTrue(SystemBackupFiles.mentionsFlywaySchemaHistory(archive.toFile()));

        Files.writeString(archive, "x".repeat(16384) + "FLYWAY_SCHEMA" + "x".repeat(8192));
        assertFalse(SystemBackupFiles.mentionsFlywaySchemaHistory(archive.toFile()));
        assertThrows(java.io.IOException.class,
                () -> SystemBackupFiles.mentionsFlywaySchemaHistory(directory.resolve("missing.sql").toFile()));
    }

    @Test
    void hashesAllBytesAndRetainsTheExistingErrorContract() throws Exception {
        byte[] artifact = new byte[17001];
        for (int i=0; i<artifact.length; i++) artifact[i] = (byte) i;
        Path file = Files.write(directory.resolve("fixture.sql"), artifact);
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(artifact)),
                SystemBackupFiles.calculateSha256(file.toFile()));
        var missing = directory.resolve("missing.sql").toFile();
        var failure = assertThrows(BusinessException.class, () -> SystemBackupFiles.calculateSha256(missing));
        assertTrue(failure.getMessage().startsWith("Không thể tính mã băm SHA-256 cho file sao lưu: "));
        assertFalse(missing.exists());
    }
}
