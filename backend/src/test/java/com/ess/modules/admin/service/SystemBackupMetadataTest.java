package com.ess.modules.admin.service;

import com.ess.modules.admin.entity.SystemBackup;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class SystemBackupMetadataTest {
    @Test
    void preservesTheDisplayFieldsAndASeparateIdentityFreeRecoveryEntry() {
        var timestamp = LocalDateTime.of(2026, 12, 20, 9, 15, 24);
        var original = SystemBackup.builder().id(56L).fileName("fixture.sql").filePath("test/fixture.sql")
                .fileSize(2048).createdAt(timestamp).backupType("MANUAL").createdBy("fixture")
                .sha256Checksum("existing-catalog-value").note("fixture note").build();

        var record = SystemBackupMetadata.toRecord(original);
        assertEquals(56L, record.getId());
        assertEquals("fixture.sql", record.getFileName());
        assertEquals("2026-12-20T09:15:24", record.getCreatedAt());
        assertEquals(String.format("%.1f KB", 2.0), record.getSizeLabel());
        assertEquals("MANUAL", record.getBackupType());
        assertEquals("fixture", record.getCreatedBy());
        assertEquals("existing-catalog-value", record.getSha256());
        assertEquals("fixture note", record.getNote());

        var recovery = SystemBackupMetadata.copyForRestore(original);
        assertNotSame(original, recovery);
        assertNull(recovery.getId());
        assertEquals(original.getFilePath(), recovery.getFilePath());
        assertEquals(original.getFileSize(), recovery.getFileSize());
        assertEquals(original.getCreatedAt(), recovery.getCreatedAt());
        assertEquals(original.getSha256Checksum(), recovery.getSha256Checksum());
        assertEquals(original.getNote(), recovery.getNote());
        assertEquals(56L, original.getId());
    }

    @Test
    void retainsExistingNullTimestampAndFileSizeUnits() {
        assertEquals("", SystemBackupMetadata.toRecord(SystemBackup.builder().fileSize(0).build()).getCreatedAt());
        assertEquals("1023 B", SystemBackupMetadata.displaySize(1023));
        assertEquals(String.format("%.1f KB", 1.0), SystemBackupMetadata.displaySize(1024));
        assertEquals(String.format("%.2f MB", 1.0), SystemBackupMetadata.displaySize(1024L * 1024));
    }
}
