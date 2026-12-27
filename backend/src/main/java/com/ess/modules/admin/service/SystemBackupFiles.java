package com.ess.modules.admin.service;

import com.ess.common.exception.BusinessException;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Locale;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.function.LongSupplier;

/** Backup artifact location, naming and checksum, independent of the catalog and recovery pipeline. */
final class SystemBackupFiles {
    private static final byte[] SESSIONLESS_TRAILER =
            "\n-- ESS managed backup: auth_sessions excluded (v1)\n".getBytes(StandardCharsets.US_ASCII);

    private static final byte[] FLYWAY_SCHEMA_HISTORY =
            "flyway_schema_history".getBytes(StandardCharsets.US_ASCII);

    private static final String SCHEMA_PREFIX = "\n-- ESS managed backup schema (v1): ";

    static void attestBackupSchema(File dump, String fingerprint) throws IOException {
        if (fingerprint == null || !fingerprint.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid backup schema fingerprint");
        }
        Files.writeString(dump.toPath(), SCHEMA_PREFIX + fingerprint + "\n", StandardCharsets.US_ASCII,
                StandardOpenOption.APPEND);
    }

    /** Schema comment must immediately precede the independently verified sessionless trailer. */
    static String backupSchemaFingerprint(File dump) {
        try (RandomAccessFile input = new RandomAccessFile(dump, "r")) {
            int schemaLen = SCHEMA_PREFIX.length() + 64 + 1;
            int trailerLen = schemaLen + SESSIONLESS_TRAILER.length;
            if (input.length() <= trailerLen) return null;
            byte[] trailer = new byte[trailerLen];
            input.seek(input.length() - trailerLen);
            input.readFully(trailer);
            if (!Arrays.equals(trailer, schemaLen, trailerLen, SESSIONLESS_TRAILER, 0,
                    SESSIONLESS_TRAILER.length)) return null;
            String schema = new String(trailer, 0, schemaLen, StandardCharsets.US_ASCII);
            if (!schema.startsWith(SCHEMA_PREFIX) || !schema.endsWith("\n")) return null;
            String digest = schema.substring(SCHEMA_PREFIX.length(), schemaLen - 1);
            return digest.matches("[0-9a-f]{64}") ? digest : null;
        } catch (IOException failure) {
            return null;
        }
    }

    private SystemBackupFiles() {}

    static void attestSessionlessDump(File completedDump) throws IOException {
        Files.write(completedDump.toPath(), SESSIONLESS_TRAILER, StandardOpenOption.APPEND);
    }

    /** Provenance also requires a verified digest from the locally generated backup catalog. */
    static boolean hasSessionlessAttestation(File dump) {
        try (RandomAccessFile input = new RandomAccessFile(dump, "r")) {
            long bytes = input.length();
            if (bytes <= SESSIONLESS_TRAILER.length) return false;
            input.seek(bytes - SESSIONLESS_TRAILER.length);
            byte[] trailer = new byte[SESSIONLESS_TRAILER.length];
            input.readFully(trailer);
            return Arrays.equals(trailer, SESSIONLESS_TRAILER);
        } catch (IOException failure) {
            return false;
        }
    }

    /**
     * Conservative filter for trusted native SQL dumps; never rewrite a legacy archive.
     * Even a literal or comment mentioning this identifier is incompatible.
     */
    static boolean mentionsFlywaySchemaHistory(File dump) throws IOException {
        try (InputStream input = Files.newInputStream(dump.toPath())) {
            byte[] chunk = new byte[8192];
            int matched = 0;
            int count;
            while ((count = input.read(chunk)) != -1) {
                for (int i = 0; i < count; i++) {
                    int symbol = chunk[i] & 0xff;
                    if (symbol >= 'A' && symbol <= 'Z') symbol += 'a' - 'A';
                    if (symbol == FLYWAY_SCHEMA_HISTORY[matched]) {
                        if (++matched == FLYWAY_SCHEMA_HISTORY.length) return true;
                    } else {
                        // The initial 'f' occurs only at the start of this fixed identifier.
                        matched = symbol == FLYWAY_SCHEMA_HISTORY[0] ? 1 : 0;
                    }
                }
            }
            return false;
        }
    }

    static StagedRestore stageRestore(File original) {
        Path stage = null;
        try {
            stage = Files.createTempFile("ess_verified_restore_", ".sql");
            Files.copy(original.toPath(), stage, StandardCopyOption.REPLACE_EXISTING);
            return new StagedRestore(stage);
        } catch (IOException | RuntimeException failure) {
            deleteStage(stage);
            throw new BusinessException("Không thể đọc tệp sao lưu để xác minh và khôi phục.");
        }
    }

    private static void deleteStage(Path stage) {
        if (stage == null) return;
        try {
            Files.deleteIfExists(stage);
        } catch (IOException ignored) {
            // On Windows a not-yet-terminated native process may still hold the staging file.
        }
    }

    static final class StagedRestore implements AutoCloseable {
        private final Path stage;

        private StagedRestore(Path stage) {
            this.stage = stage;
        }

        File file() {
            return stage.toFile();
        }

        @Override
        public void close() {
            deleteStage(stage);
        }
    }

    static Path directoryPath(String workingDirectory) {
        return Path.of(workingDirectory, "database", "backups").toAbsolutePath().normalize();
    }

    static File directory(String workingDirectory) {
        File directory = directoryPath(workingDirectory).toFile();
        if (!directory.exists()) {
            directory.mkdirs();
        }
        return directory;
    }

    static String timestamp(LocalDateTime time) {
        return time.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
    }

    static File nextFile(File directory, String timestamp, LongSupplier nanoTime) {
        String prefix = "backup_ess_" + timestamp;
        Path root = directory.toPath();
        try {
            if (reserve(root.resolve(prefix + ".sql"))) return root.resolve(prefix + ".sql").toFile();

            // CREATE_NEW is atomic across threads/JVMs sharing this storage. Probe every legacy
            // four-digit suffix at most once, even if two callers supply identical nano times.
            int firstSuffix = (int) Math.abs(nanoTime.getAsLong() % 10_000);
            for (int offset = 0; offset < 10_000; offset++) {
                String suffix = String.format(Locale.ROOT, "%04d", (firstSuffix + offset) % 10_000);
                Path file = root.resolve(prefix + suffix + ".sql");
                if (reserve(file)) return file.toFile();
            }
            throw new IOException("No managed backup filename available for " + timestamp);
        } catch (IOException failure) {
            throw new BusinessException("Could not reserve a managed backup file: " + failure.getMessage());
        }
    }

    private static boolean reserve(Path file) throws IOException {
        try {
            Files.createFile(file);
            return true;
        } catch (FileAlreadyExistsException collision) {
            return false;
        }
    }

    static String calculateSha256(File file) {
        try (InputStream is = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = is.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
            byte[] hash = digest.digest();
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1)
                    hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            throw new BusinessException("Không thể tính mã băm SHA-256 cho file sao lưu: " + e.getMessage());
        }
    }
}
