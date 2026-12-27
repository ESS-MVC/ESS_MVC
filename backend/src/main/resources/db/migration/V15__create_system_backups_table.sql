-- V15: Tạo bảng quản lý sao lưu CSDL system_backups (ESS-70, ESS-198, ESS-199)

CREATE TABLE IF NOT EXISTS `system_backups` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `file_name` VARCHAR(255) NOT NULL,
    `file_path` VARCHAR(500) NOT NULL,
    `file_size` BIGINT NOT NULL DEFAULT 0,
    `backup_type` VARCHAR(30) NOT NULL DEFAULT 'MANUAL',
    `created_by` VARCHAR(100) NOT NULL DEFAULT 'system',
    `sha256_checksum` VARCHAR(128) NOT NULL,
    `note` VARCHAR(500) NULL DEFAULT NULL,
    `created_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_system_backup_filename` (`file_name`),
    KEY `idx_system_backups_created_at` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Lịch sử sao lưu CSDL và mã băm SHA-256';
