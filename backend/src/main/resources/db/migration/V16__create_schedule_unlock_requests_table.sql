-- V16: Tạo bảng yêu cầu mở khóa lịch thi khẩn cấp schedule_unlock_requests (ESS-63, ESS-217)

CREATE TABLE IF NOT EXISTS `schedule_unlock_requests` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `schedule_id` BIGINT NOT NULL,
    `academic_term` VARCHAR(50) NOT NULL,
    `requested_by` VARCHAR(100) NOT NULL,
    `reason` TEXT NOT NULL,
    `status` VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    `reviewed_by` VARCHAR(100) NULL DEFAULT NULL,
    `review_note` VARCHAR(500) NULL DEFAULT NULL,
    `created_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `reviewed_at` TIMESTAMP NULL DEFAULT NULL,
    PRIMARY KEY (`id`),
    KEY `idx_unlock_req_schedule` (`schedule_id`),
    KEY `idx_unlock_req_status` (`status`),
    CONSTRAINT `fk_unlock_req_schedule` FOREIGN KEY (`schedule_id`) REFERENCES `exam_schedules` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Yêu cầu mở khóa lịch thi khẩn cấp từ CBKT gửi Admin';
