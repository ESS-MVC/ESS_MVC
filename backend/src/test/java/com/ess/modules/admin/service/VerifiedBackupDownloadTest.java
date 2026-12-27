package com.ess.modules.admin.service;

import com.ess.modules.admin.entity.SystemBackup;
import com.ess.modules.admin.repository.SystemBackupRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VerifiedBackupDownloadTest {
    @TempDir Path temp;
    private Path root;
    private SystemAdminService service;
    private SystemBackupRepository repository;
    private SystemBackup backup;

    @BeforeEach void fixture() throws Exception {
        root=Files.createDirectory(temp.resolve("managed"));
        service=new SystemAdminService() {
            @Override protected File resolveBackupDir() {return root.toFile();}
        };
        repository=mock(SystemBackupRepository.class);
        service.setSystemBackupRepository(repository);
        Path file=root.resolve("backup_ess_20261227_120000.sql");
        Files.writeString(file,"-- synthetic backup witness\nCREATE TABLE sample (id INT);",StandardCharsets.UTF_8);
        SystemBackupFiles.attestBackupSchema(file.toFile(),"a".repeat(64));
        SystemBackupFiles.attestSessionlessDump(file.toFile());
        backup=SystemBackup.builder().id(7L).fileName(file.getFileName().toString()).filePath(file.toString())
                .fileSize(Files.size(file)).sha256Checksum(SystemBackupFiles.calculateSha256(file.toFile())).build();
        when(repository.findById(7L)).thenReturn(Optional.of(backup));
    }

    @Test void exactVerifiedBytesAreStreamedWithoutDbOrRestore() throws Exception {
        byte[] expected=Files.readAllBytes(Path.of(backup.getFilePath()));
        try(var artifact=service.openVerifiedDownload(7L)) {
            assertEquals(backup.getFileName(),artifact.fileName());
            assertEquals(expected.length,artifact.size());
            // Alter source after verification; only the verified private stage is served.
            Files.writeString(Path.of(backup.getFilePath()),"unverified");
            var output=new ByteArrayOutputStream();artifact.writeTo(output);
            assertArrayEquals(expected,output.toByteArray());
        }
    }
    @Test void corruptChecksumDenied() {
        backup.setSha256Checksum("b".repeat(64));
        var failure=assertThrows(BackupEligibilityException.class,()->service.openVerifiedDownload(7L));
        assertEquals(409,failure.getCode());assertEquals(BackupEligibilityException.Reason.CHECKSUM,failure.getReason());
    }
    @Test void arbitraryFileOutsideCatalogRootDeniedEvenWithMatchingDigest() throws Exception {
        Path outside=temp.resolve(backup.getFileName());
        Files.copy(Path.of(backup.getFilePath()),outside);backup.setFilePath(outside.toString());
        var failure=assertThrows(BackupEligibilityException.class,()->service.openVerifiedDownload(7L));
        assertEquals(BackupEligibilityException.Reason.FILE,failure.getReason());
    }
    @Test void unavailableCatalogIdNotReadFromClientFilename() {
        var failure=assertThrows(BackupEligibilityException.class,()->service.openVerifiedDownload(9L));
        assertEquals(404,failure.getCode());assertEquals(BackupEligibilityException.Reason.CATALOG,failure.getReason());
    }
    @Test void validDigestButUnattestedFileDenied() throws Exception {
        Path file=Path.of(backup.getFilePath());Files.writeString(file,"-- no attestation");
        backup.setFileSize(Files.size(file));backup.setSha256Checksum(SystemBackupFiles.calculateSha256(file.toFile()));
        var failure=assertThrows(BackupEligibilityException.class,()->service.openVerifiedDownload(7L));
        assertEquals(BackupEligibilityException.Reason.SESSION_DATA,failure.getReason());
    }
    @Test void maintenanceRejectsDownloadBeforeCatalogLookup() {
        service.setMaintenanceMode(true);
        var failure=assertThrows(BackupEligibilityException.class,()->service.openVerifiedDownload(7L));
        assertEquals(BackupEligibilityException.Reason.MAINTENANCE,failure.getReason());
        verifyNoInteractions(repository);
    }
}
