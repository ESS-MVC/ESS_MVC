package com.ess.modules.admin.service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.UUID;

/**
 * Process-interruption witness in the existing backup directory, outside the restored schema.
 * Scope: one process and the same persistent working directory. No auto-repair or auto-clear.
 */
public final class RestoreRecoveryMarker {
    static final String FILE_NAME = ".ess-restore-in-progress";
    private static final String RECOVERY_REQUIRED =
            "ESS_RESTORE_RECOVERY_REQUIRED: unresolved or unreadable restore state in backup storage.";

    private final Path path;
    private final byte[] owner;

    private RestoreRecoveryMarker(Path path, byte[] owner) {
        this.path = path;
        this.owner = owner;
    }

    /** Run before Spring starts, including Flyway, HTTP filters and scheduled writers. */
    public static void requireSafeStartup(String workingDirectory) {
        try {
            Path workdir = Path.of(workingDirectory).toAbsolutePath().normalize();
            if (!Files.readAttributes(workdir, BasicFileAttributes.class).isDirectory()) {
                throw new IOException("Working directory is not accessible");
            }
            requireAbsent(SystemBackupFiles.directoryPath(workdir.toString()));
        } catch (IOException | RuntimeException uncertain) {
            // Do not print directory contents or private paths at process startup.
            throw new IllegalStateException(RECOVERY_REQUIRED);
        }
    }

    static void requireAbsent(Path backupDirectory) throws IOException {
        try {
            if (!Files.readAttributes(backupDirectory, BasicFileAttributes.class).isDirectory()) {
                throw new IOException("Backup location is not a directory");
            }
        } catch (NoSuchFileException missingDirectory) {
            // A clean first boot may not have created the default backup directory yet.
            // Validate its nearest configured parents. A replaced/lost volume is not covered.
            Path parent = backupDirectory.getParent();
            while (parent != null) {
                try {
                    if (!Files.readAttributes(parent, BasicFileAttributes.class).isDirectory()) {
                        throw new IOException("Backup parent is not a directory");
                    }
                    return;
                } catch (NoSuchFileException missingParent) {
                    parent = parent.getParent();
                }
            }
            throw new IOException("Backup directory ancestry could not be read");
        }
        try {
            Files.readAttributes(backupDirectory.resolve(FILE_NAME), BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return;
        }
        // Presence blocks startup even if the file is empty, invalid, unreadable, or a link.
        throw new IOException("Unresolved restore state");
    }

    static RestoreRecoveryMarker begin(Path backupDirectory) throws IOException {
        Path path = backupDirectory.resolve(FILE_NAME);
        byte[] owner = ("ESS restore in progress v1\n" + UUID.randomUUID() + "\n")
                .getBytes(StandardCharsets.US_ASCII);
        // Atomic pathname reservation, never overwrite. A crash during the write leaves a marker
        // whose mere presence blocks startup. Do not remove it if forcing the write fails.
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ByteBuffer bytes = ByteBuffer.wrap(owner);
            while (bytes.hasRemaining()) channel.write(bytes);
            channel.force(true);
        }
        return new RestoreRecoveryMarker(path, owner);
    }

    void clearVerified() throws IOException {
        if (!Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile()) {
            throw new IOException("Restore marker is not a regular file");
        }
        // Never clear a missing, partial, replaced, or malformed marker.
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            ByteBuffer bytes = ByteBuffer.allocate(owner.length);
            while (bytes.hasRemaining() && channel.read(bytes) > 0) { }
            if (bytes.hasRemaining() || channel.read(ByteBuffer.allocate(1)) != -1
                    || !Arrays.equals(owner, bytes.array())) {
                throw new IOException("Restore marker ownership cannot be confirmed");
            }
        }
        Files.delete(path);
    }
}
