package com.ess.modules.admin.service;

import java.io.File;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.function.LongSupplier;

/** Local artifact operations required by backup/restore orchestration. */
interface BackupFileStore {
    File directory(String workingDirectory);

    String timestamp(LocalDateTime time);

    /** Atomically reserves a new empty SQL file; the caller owns this reservation. */
    File nextFile(File directory, String timestamp, LongSupplier nanoTime);

    void attestBackupSchema(File completedDump, String fingerprint) throws IOException;
    String backupSchemaFingerprint(File dump);

    void attestSessionlessDump(File completedDump) throws IOException;

    boolean hasSessionlessAttestation(File dump);
    boolean mentionsFlywaySchemaHistory(File dump) throws IOException;

    StagedRestore stageRestore(File original);

    String calculateSha256(File file);

    boolean exists(File file);

    boolean isFile(File file);

    long size(File file);

    void deleteIfExists(File file) throws IOException;

    interface StagedRestore extends AutoCloseable {
        File file();

        @Override
        void close();
    }
}
