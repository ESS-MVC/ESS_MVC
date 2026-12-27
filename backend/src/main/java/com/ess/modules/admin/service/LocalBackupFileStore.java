package com.ess.modules.admin.service;

import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.function.LongSupplier;

/** Local filesystem adapter. Keep staging, attestation and checksum semantics in SystemBackupFiles. */
@Component
final class LocalBackupFileStore implements BackupFileStore {
    @Override
    public File directory(String workingDirectory) {
        return SystemBackupFiles.directory(workingDirectory);
    }

    @Override
    public String timestamp(LocalDateTime time) {
        return SystemBackupFiles.timestamp(time);
    }

    @Override
    public File nextFile(File directory, String timestamp, LongSupplier nanoTime) {
        return SystemBackupFiles.nextFile(directory, timestamp, nanoTime);
    }

    @Override
    public void attestBackupSchema(File completedDump, String fingerprint) throws IOException {
        SystemBackupFiles.attestBackupSchema(completedDump, fingerprint);
    }

    @Override
    public String backupSchemaFingerprint(File dump) {
        return SystemBackupFiles.backupSchemaFingerprint(dump);
    }

    @Override
    public void attestSessionlessDump(File completedDump) throws IOException {
        SystemBackupFiles.attestSessionlessDump(completedDump);
    }

    @Override
    public boolean hasSessionlessAttestation(File dump) {
        return SystemBackupFiles.hasSessionlessAttestation(dump);
    }

    @Override
    public boolean mentionsFlywaySchemaHistory(File dump) throws IOException {
        return SystemBackupFiles.mentionsFlywaySchemaHistory(dump);
    }

    @Override
    public StagedRestore stageRestore(File original) {
        SystemBackupFiles.StagedRestore staged = SystemBackupFiles.stageRestore(original);
        return new StagedRestore() {
            @Override
            public File file() {
                return staged.file();
            }

            @Override
            public void close() {
                staged.close();
            }
        };
    }

    @Override
    public String calculateSha256(File file) {
        return SystemBackupFiles.calculateSha256(file);
    }

    @Override
    public boolean exists(File file) {
        return file.exists();
    }

    @Override
    public boolean isFile(File file) {
        return file.isFile();
    }

    @Override
    public long size(File file) {
        return file.length();
    }

    @Override
    public void deleteIfExists(File file) throws IOException {
        Files.deleteIfExists(file.toPath());
    }
}
