package com.ess.modules.admin.service;

import com.ess.modules.admin.dto.BackupRecordDTO;
import com.ess.modules.admin.entity.SystemBackup;

import java.time.format.DateTimeFormatter;

/** Backup catalog mappings; does not access files, run processes or decide recovery outcomes. */
final class SystemBackupMetadata {
    private SystemBackupMetadata() {}

    static BackupRecordDTO toRecord(SystemBackup backup) {
        return BackupRecordDTO.builder()
                .id(backup.getId())
                .fileName(backup.getFileName())
                .createdAt(backup.getCreatedAt() != null
                        ? backup.getCreatedAt().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) : "")
                .sizeLabel(displaySize(backup.getFileSize()))
                .backupType(backup.getBackupType())
                .createdBy(backup.getCreatedBy())
                .sha256(backup.getSha256Checksum())
                .note(backup.getNote())
                .build();
    }

    static SystemBackup copyForRestore(SystemBackup backup) {
        return SystemBackup.builder().fileName(backup.getFileName()).filePath(backup.getFilePath())
                .fileSize(backup.getFileSize()).sha256Checksum(backup.getSha256Checksum()).backupType(backup.getBackupType())
                .createdBy(backup.getCreatedBy()).createdAt(backup.getCreatedAt()).note(backup.getNote()).build();
    }

    static String displaySize(long bytes) {
        if (bytes < 1024)
            return bytes + " B";
        if (bytes < 1024 * 1024)
            return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.2f MB", bytes / (1024.0 * 1024.0));
    }
}
