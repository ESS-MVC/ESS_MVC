-- V14: Chuẩn hóa constraint_configs (HC-01..09, SC-01..05) & tạo bảng solver_jobs (ESS-173, ESS-181, ESS-186)

INSERT IGNORE INTO `constraint_configs` (`constraint_code`, `description`, `is_hard`, `penalty_weight`, `is_enabled`) VALUES
('HC-01', '1 sinh viên không bao giờ thi 2 môn trong cùng 1 ca thi (kể cả học ghép/học lại/vượt)', TRUE, 100, TRUE),
('HC-02', '1 phòng thi chỉ xếp tối đa 1 môn thi trong 1 ca thi', TRUE, 100, TRUE),
('HC-03', 'Số lượng sinh viên phân bổ không vượt quá sức chứa tối đa của phòng', TRUE, 100, TRUE),
('HC-04', 'Mỗi phòng thi phải có cố định đúng 2 cán bộ coi thi', TRUE, 100, TRUE),
('HC-05', '1 giảng viên coi tối đa 1 phòng/ca, không trùng lịch bận và không vượt max_duty_slots', TRUE, 100, TRUE),
('HC-06', 'Giám thị thuộc đúng Khoa phụ trách môn thi (trừ môn Đại cương)', TRUE, 100, TRUE),
('HC-07', 'Môn Thực hành/Vấn đáp yêu cầu cả 2 giám thị thuộc cùng Bộ môn chuyên ngành', TRUE, 100, TRUE),
('HC-08', 'Môn đặc thù (Thực hành/Máy tính) bắt buộc xếp đúng loại phòng chuyên dụng (LAB/COMPUTER_ROOM)', TRUE, 100, TRUE),
('HC-09', 'Khung ca thi và ngày thi hợp lệ (ca 1..4 nằm trong khung kỳ thi)', TRUE, 100, TRUE),
('SC-01', 'Giãn cách 2 môn thi liên tiếp của cùng sinh viên tối thiểu 1 ca nghỉ hoặc >= 24h', FALSE, 8, TRUE),
('SC-02', 'Cân đối số ca coi thi giữa các giảng viên trong khoa/bộ môn (tối đa 2 ca/ngày)', FALSE, 7, TRUE),
('SC-03', 'Tối ưu tổng độ dài kỳ thi gọn gàng, hạn chế ngày trống', FALSE, 5, TRUE),
('SC-04', 'Phân cụm môn Đại cương và môn Chuyên ngành hợp lý', FALSE, 6, TRUE),
('SC-05', 'Tỷ lệ lấp đầy phòng thi đạt mức tối ưu 80% - 95%', FALSE, 6, TRUE);

CREATE TABLE IF NOT EXISTS `solver_jobs` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `job_id` VARCHAR(64) NOT NULL,
    `academic_term` VARCHAR(50) NOT NULL,
    `status` VARCHAR(30) NOT NULL DEFAULT 'PROCESSING',
    `progress_percent` INT NOT NULL DEFAULT 0,
    `fitness_score` DOUBLE NOT NULL DEFAULT 0.0,
    `hard_violations` INT NOT NULL DEFAULT 0,
    `soft_penalties` DOUBLE NOT NULL DEFAULT 0.0,
    `execution_time_millis` BIGINT NOT NULL DEFAULT 0,
    `schedule_id` BIGINT NULL,
    `error_message` TEXT NULL,
    `started_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `completed_at` TIMESTAMP NULL DEFAULT NULL,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_solver_job_id` (`job_id`),
    KEY `idx_solver_jobs_term_status` (`academic_term`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Hàng đợi và khóa tiến trình xếp lịch ngầm (Crash Recovery)';

