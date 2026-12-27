-- V17: Tạo bảng phân bổ chỗ ngồi & SBD theo phòng thi exam_room_students (ESS-57, ESS-235)

CREATE TABLE IF NOT EXISTS `exam_room_students` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `exam_session_id` BIGINT NOT NULL,
    `student_id` BIGINT NULL DEFAULT NULL,
    `mssv` VARCHAR(50) NOT NULL,
    `full_name` VARCHAR(150) NOT NULL,
    `class_group` VARCHAR(100) NULL DEFAULT NULL,
    `seat_number` INT NOT NULL,
    `sbd_code` VARCHAR(50) NOT NULL,
    `created_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_room_student_session_mssv` (`exam_session_id`, `mssv`),
    KEY `idx_room_student_session_seat` (`exam_session_id`, `seat_number`),
    CONSTRAINT `fk_room_student_session` FOREIGN KEY (`exam_session_id`) REFERENCES `exam_sessions` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Phân bổ thí sinh theo phòng thi chuẩn sắp xếp A-Z tiếng Việt';
