package com.ess.modules.admin.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class RestoreRecoveryMarkerTest {
    @TempDir
    Path workingDirectory;

    @Test
    void cleanFirstBootDoesNotWriteToTheBackupLocation() {
        assertDoesNotThrow(() -> RestoreRecoveryMarker.requireSafeStartup(workingDirectory.toString()));
        assertFalse(Files.exists(SystemBackupFiles.directoryPath(workingDirectory.toString())));
    }

    @Test
    void armIsExclusiveAndVerifiedClearAllowsCleanStartup() throws IOException {
        Path backupDirectory = backupDirectory();
        var active = RestoreRecoveryMarker.begin(backupDirectory);
        Path witness = backupDirectory.resolve(RestoreRecoveryMarker.FILE_NAME);
        byte[] original = Files.readAllBytes(witness);
        assertTrue(Files.readString(witness).matches("ESS restore in progress v1\\n[0-9a-f-]{36}\\n"));
        assertThrows(FileAlreadyExistsException.class, () -> RestoreRecoveryMarker.begin(backupDirectory));
        assertArrayEquals(original, Files.readAllBytes(witness));

        assertRecoveryRequired();
        assertArrayEquals(original, Files.readAllBytes(witness));
        active.clearVerified();
        assertFalse(Files.exists(witness));
        assertDoesNotThrow(() -> RestoreRecoveryMarker.requireSafeStartup(workingDirectory.toString()));
    }

    @Test
    void partialAndNonRegularMarkerFailClosedWithoutModification() throws IOException {
        Path backupDirectory = backupDirectory();
        Path witness = backupDirectory.resolve(RestoreRecoveryMarker.FILE_NAME);
        Files.createFile(witness);
        assertRecoveryRequired();
        assertEquals(0, Files.size(witness));

        Files.delete(witness);
        Files.createDirectory(witness);
        assertRecoveryRequired();
        assertTrue(Files.isDirectory(witness));
    }

    @Test
    void invalidBackupDirectoryAndMissingWorkdirCannotBeTreatedAsClean() throws IOException {
        Files.createFile(workingDirectory.resolve("database"));
        assertRecoveryRequired();
        assertThrows(IllegalStateException.class, () -> RestoreRecoveryMarker.requireSafeStartup(
                workingDirectory.resolve("missing").toString()));
    }

    @Test
    void ownedHandleDoesNotClearDifferentMarkerContent() throws IOException {
        Path backupDirectory = backupDirectory();
        var active = RestoreRecoveryMarker.begin(backupDirectory);
        Path witness = Files.writeString(backupDirectory.resolve(RestoreRecoveryMarker.FILE_NAME), "unknown state");
        assertThrows(IOException.class, active::clearVerified);
        assertRecoveryRequired();
        assertEquals("unknown state", Files.readString(witness));
    }

    private Path backupDirectory() throws IOException {
        return Files.createDirectories(SystemBackupFiles.directoryPath(workingDirectory.toString()));
    }

    private void assertRecoveryRequired() {
        var error = assertThrows(IllegalStateException.class,
                () -> RestoreRecoveryMarker.requireSafeStartup(workingDirectory.toString()));
        assertTrue(error.getMessage().startsWith("ESS_RESTORE_RECOVERY_REQUIRED:"));
    }
}
