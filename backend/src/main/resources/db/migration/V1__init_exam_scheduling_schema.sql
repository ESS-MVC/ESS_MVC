-- ==============================================================================
-- FLYWAY MIGRATION V1: INITIAL DATABASE SCHEMA
-- Hệ thống: Exam Scheduling System (ESS)
-- DBMS: MySQL 8.0+ / MariaDB 10.4+
-- Encoding: UTF-8 Unicode (utf8mb4)
-- Description: Khởi tạo toàn bộ cấu trúc 12 bảng chuẩn hóa 3NF, khóa chính,
--              khóa ngoại, chỉ mục (Index) và ràng buộc toàn vẹn.
-- ==============================================================================

SET FOREIGN_KEY_CHECKS = 0;

-- ------------------------------------------------------------------------------
-- 1. BẢNG PHÒNG THI (rooms)
-- ------------------------------------------------------------------------------
DROP TABLE IF EXISTS `rooms`;
CREATE TABLE `rooms` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT 'Khóa chính phòng thi',
    `room_code` VARCHAR(50) NOT NULL COMMENT 'Mã phòng (VD: A1-201, C2-105)',
    `capacity` INT NOT NULL DEFAULT 40 COMMENT 'Sức chứa tối đa của phòng',
    `room_type` VARCHAR(50) NOT NULL DEFAULT 'STANDARD' COMMENT 'Loại phòng: STANDARD, LAB, AUDITORIUM, COMPUTER_ROOM',
    `building` VARCHAR(50) NULL DEFAULT NULL COMMENT 'Tòa nhà (VD: Nhà A, Nhà B)',
    `floor` INT NULL DEFAULT 1 COMMENT 'Tầng',
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE COMMENT 'Trạng thái hoạt động',
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_room_code` (`room_code`),
    KEY `idx_room_type_capacity` (`room_type`, `capacity`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Danh mục phòng thi';

-- ------------------------------------------------------------------------------
-- 2. BẢNG MÔN THI / HỌC PHẦN (subjects)
-- ------------------------------------------------------------------------------
DROP TABLE IF EXISTS `subjects`;
CREATE TABLE `subjects` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT 'Khóa chính môn thi',
    `subject_code` VARCHAR(50) NOT NULL COMMENT 'Mã môn học (VD: IT001, MATH102)',
    `subject_name` VARCHAR(255) NOT NULL COMMENT 'Tên môn học',
    `is_general` BOOLEAN NOT NULL DEFAULT FALSE COMMENT 'Môn đại cương (TRUE) hoặc chuyên ngành (FALSE)',
    `default_duration` INT NOT NULL DEFAULT 90 COMMENT 'Thời lượng thi mặc định (phút)',
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_subject_code` (`subject_code`),
    KEY `idx_is_general` (`is_general`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Danh mục môn học';

-- ------------------------------------------------------------------------------
-- 3. BẢNG GIẢNG VIÊN / CÁN BỘ COI THI (invigilators)
-- ------------------------------------------------------------------------------
DROP TABLE IF EXISTS `invigilators`;
CREATE TABLE `invigilators` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT 'Khóa chính cán bộ coi thi',
    `teacher_code` VARCHAR(50) NOT NULL COMMENT 'Mã cán bộ/giảng viên (VD: GV001)',
    `full_name` VARCHAR(150) NOT NULL COMMENT 'Họ và tên giảng viên',
    `email` VARCHAR(150) NULL DEFAULT NULL COMMENT 'Email liên hệ',
    `phone` VARCHAR(20) NULL DEFAULT NULL COMMENT 'Số điện thoại',
    `max_duty_slots` INT NOT NULL DEFAULT 8 COMMENT 'Số ca coi thi tối đa được phân công',
    `faculty_id` BIGINT NULL DEFAULT NULL COMMENT 'Mã khoa trực thuộc',
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE COMMENT 'Trạng thái công tác',
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_teacher_code` (`teacher_code`),
    KEY `idx_faculty_id` (`faculty_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Danh sách giảng viên coi thi';

-- ------------------------------------------------------------------------------
-- 4. BẢNG ĐỢT THI / LỊCH THI TỔNG THỂ (exam_schedules)
-- ------------------------------------------------------------------------------
DROP TABLE IF EXISTS `exam_schedules`;
CREATE TABLE `exam_schedules` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT 'Khóa chính đợt thi',
    `academic_term` VARCHAR(50) NOT NULL COMMENT 'Học kỳ áp dụng (VD: HK1_2026-2027)',
    `status` VARCHAR(50) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT, OPTIMIZING, COMPLETED, APPROVED, PUBLISHED, LOCKED',
    `fitness_score` DOUBLE NOT NULL DEFAULT 0.0 COMMENT 'Điểm thích nghi tính từ giải thuật GA/CSP',
    `is_locked` BOOLEAN NOT NULL DEFAULT FALSE COMMENT 'Đã khóa phê duyệt, cấm sửa đổi',
    `start_date` DATE NULL COMMENT 'Ngày bắt đầu kỳ thi',
    `end_date` DATE NULL COMMENT 'Ngày kết thúc kỳ thi',
    `approved_by` VARCHAR(100) NULL COMMENT 'Người phê duyệt',
    `approved_at` DATETIME NULL COMMENT 'Thời điểm phê duyệt',
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_academic_term` (`academic_term`),
    KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Kế hoạch và đợt lập lịch thi tổng thể';

-- ------------------------------------------------------------------------------
-- 5. BẢNG CHI TIẾT CA THI (exam_sessions)
-- ------------------------------------------------------------------------------
DROP TABLE IF EXISTS `exam_sessions`;
CREATE TABLE `exam_sessions` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT 'Khóa chính ca thi',
    `exam_schedule_id` BIGINT NOT NULL COMMENT 'Liên kết đợt thi',
    `room_id` BIGINT NOT NULL COMMENT 'Liên kết phòng thi',
    `subject_id` BIGINT NOT NULL COMMENT 'Liên kết môn thi',
    `exam_date` DATE NOT NULL COMMENT 'Ngày thi',
    `time_slot` INT NOT NULL COMMENT 'Ca thi trong ngày (1: Sáng sớm, 2: Giữa sáng, 3: Đầu chiều, 4: Cuối chiều)',
    `duration_minutes` INT NOT NULL DEFAULT 90 COMMENT 'Thời lượng thi (phút)',
    `status` VARCHAR(30) DEFAULT 'SCHEDULED' COMMENT 'SCHEDULED, IN_PROGRESS, FINISHED, CANCELLED',
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_schedule_id` (`exam_schedule_id`),
    KEY `idx_room_slot` (`room_id`, `exam_date`, `time_slot`),
    KEY `idx_subject_date` (`subject_id`, `exam_date`),
    CONSTRAINT `fk_session_schedule` FOREIGN KEY (`exam_schedule_id`) REFERENCES `exam_schedules` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_session_room` FOREIGN KEY (`room_id`) REFERENCES `rooms` (`id`),
    CONSTRAINT `fk_session_subject` FOREIGN KEY (`subject_id`) REFERENCES `subjects` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Chi tiết từng ca thi trong kỳ thi';

-- ------------------------------------------------------------------------------
-- 6. BẢNG LIÊN KẾT PHÂN CÔNG GIẢNG VIÊN COI THI (session_invigilators)
-- Mỗi ca thi có tối thiểu 2 giám thị coi thi
-- ------------------------------------------------------------------------------
DROP TABLE IF EXISTS `session_invigilators`;
CREATE TABLE `session_invigilators` (
    `session_id` BIGINT NOT NULL COMMENT 'Khóa ngoại ca thi',
    `invigilator_id` BIGINT NOT NULL COMMENT 'Khóa ngoại giảng viên',
    `duty_role` VARCHAR(50) DEFAULT 'MAIN_INVIGILATOR' COMMENT 'Vai trò: MAIN_INVIGILATOR (Giám thị 1), ASSISTANT_INVIGILATOR (Giám thị 2)',
    `is_confirmed` BOOLEAN NOT NULL DEFAULT FALSE COMMENT 'Giảng viên đã xác nhận ca coi thi',
    PRIMARY KEY (`session_id`, `invigilator_id`),
    KEY `idx_invigilator_duty` (`invigilator_id`),
    CONSTRAINT `fk_si_session` FOREIGN KEY (`session_id`) REFERENCES `exam_sessions` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_si_invigilator` FOREIGN KEY (`invigilator_id`) REFERENCES `invigilators` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Bảng phân công giám thị cho ca thi';

-- ------------------------------------------------------------------------------
-- 7. BẢNG ĐĂNG KÝ VÀ DANH SÁCH THÍ SINH (student_registrations)
-- ------------------------------------------------------------------------------
DROP TABLE IF EXISTS `student_registrations`;
CREATE TABLE `student_registrations` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT 'Khóa chính đăng ký thi',
    `exam_session_id` BIGINT NOT NULL COMMENT 'Liên kết ca thi',
    `mssv` VARCHAR(50) NOT NULL COMMENT 'Mã số sinh viên',
    `full_name` VARCHAR(150) NOT NULL COMMENT 'Họ và tên thí sinh',
    `sbd` VARCHAR(50) NULL DEFAULT NULL COMMENT 'Số báo danh được sinh tự động',
    `seat_number` INT NULL DEFAULT NULL COMMENT 'Số thứ tự vị trí ngồi trong phòng',
    `is_attended` BOOLEAN NOT NULL DEFAULT FALSE COMMENT 'Điểm danh có mặt',
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_student_mssv` (`mssv`),
    KEY `idx_session_seat` (`exam_session_id`, `seat_number`),
    KEY `idx_sbd` (`sbd`),
    CONSTRAINT `fk_reg_session` FOREIGN KEY (`exam_session_id`) REFERENCES `exam_sessions` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Danh sách thí sinh đăng ký dự thi theo ca';

-- ------------------------------------------------------------------------------
-- 8. BẢNG CẤU HÌNH RÀNG BUỘC THUẬT TOÁN (constraint_configs)
-- Quản trị 9 ràng buộc cứng và các ràng buộc mềm
-- ------------------------------------------------------------------------------
DROP TABLE IF EXISTS `constraint_configs`;
CREATE TABLE `constraint_configs` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `constraint_code` VARCHAR(50) NOT NULL COMMENT 'Mã quy tắc: C1_ROOM_CONFLICT, C2_TEACHER_CONFLICT,...',
    `description` VARCHAR(255) NOT NULL COMMENT 'Mô tả chi tiết quy tắc',
    `is_hard` BOOLEAN NOT NULL DEFAULT TRUE COMMENT 'TRUE: Ràng buộc cứng, FALSE: Ràng buộc mềm',
    `penalty_weight` INT NOT NULL DEFAULT 100 COMMENT 'Trọng số phạt khi vi phạm',
    `is_enabled` BOOLEAN NOT NULL DEFAULT TRUE COMMENT 'Bật/tắt kiểm tra',
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_constraint_code` (`constraint_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Cấu hình các ràng buộc thuật toán tối ưu';

-- ------------------------------------------------------------------------------
-- 9. BẢNG ĐƠN XIN RÚT / ĐỔI CA COI THI (withdraw_requests)
-- ------------------------------------------------------------------------------
DROP TABLE IF EXISTS `withdraw_requests`;
CREATE TABLE `withdraw_requests` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `teacher_id` BIGINT NOT NULL COMMENT 'Giảng viên nộp đơn',
    `session_id` BIGINT NOT NULL COMMENT 'Ca thi xin rút',
    `proposed_substitute_id` BIGINT NULL COMMENT 'Giảng viên thay thế đề xuất',
    `reason` TEXT NOT NULL COMMENT 'Lý do xin rút ca',
    `status` VARCHAR(30) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING, APPROVED, REJECTED',
    `reviewed_by` VARCHAR(100) NULL COMMENT 'Cán bộ khảo thí phê duyệt',
    `review_note` VARCHAR(255) NULL COMMENT 'Ghi chú duyệt',
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_withdraw_teacher` (`teacher_id`),
    KEY `idx_withdraw_session` (`session_id`),
    CONSTRAINT `fk_withdraw_teacher` FOREIGN KEY (`teacher_id`) REFERENCES `invigilators` (`id`),
    CONSTRAINT `fk_withdraw_session` FOREIGN KEY (`session_id`) REFERENCES `exam_sessions` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Đơn xin rút hoặc đổi ca coi thi';

-- ------------------------------------------------------------------------------
-- 10. BẢNG VAI TRÒ NGƯỜI DÙNG (roles)
-- ------------------------------------------------------------------------------
DROP TABLE IF EXISTS `roles`;
CREATE TABLE `roles` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `role_name` VARCHAR(50) NOT NULL COMMENT 'ROLE_ADMIN, ROLE_EXAM_OFFICER, ROLE_TEACHER, ROLE_STUDENT',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_role_name` (`role_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Danh mục vai trò người dùng';

-- ------------------------------------------------------------------------------
-- 11. BẢNG TÀI KHOẢN NGƯỜI DÙNG (users)
-- ------------------------------------------------------------------------------
DROP TABLE IF EXISTS `users`;
CREATE TABLE `users` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `username` VARCHAR(100) NOT NULL COMMENT 'Tên đăng nhập (MSSV/Mã GV/Email)',
    `password_hash` VARCHAR(255) NOT NULL COMMENT 'Mật khẩu băm BCrypt',
    `full_name` VARCHAR(150) NOT NULL,
    `email` VARCHAR(150) NOT NULL,
    `failed_attempts` INT NOT NULL DEFAULT 0,
    `is_locked` BOOLEAN NOT NULL DEFAULT FALSE,
    `locked_until` DATETIME NULL DEFAULT NULL,
    `role_id` BIGINT NOT NULL,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_username` (`username`),
    UNIQUE KEY `uk_user_email` (`email`),
    CONSTRAINT `fk_user_role` FOREIGN KEY (`role_id`) REFERENCES `roles` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Tài khoản người dùng hệ thống';

-- ------------------------------------------------------------------------------
-- 12. BẢNG NHẬT KÝ KIỂM TOÁN (audit_logs - Lưu vết tối thiểu 5 năm dạng Diff JSON)
-- ------------------------------------------------------------------------------
DROP TABLE IF EXISTS `audit_logs`;
CREATE TABLE `audit_logs` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `user_id` BIGINT NOT NULL,
    `action` VARCHAR(100) NOT NULL COMMENT 'DRAG_DROP_MOVE, LOCK_SCHEDULE, APPROVE_WITHDRAW, INLINE_EDIT',
    `target_entity` VARCHAR(100) NOT NULL,
    `before_state_json` TEXT NULL,
    `after_state_json` TEXT NULL,
    `ip_address` VARCHAR(50) NULL,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_audit_user` (`user_id`),
    KEY `idx_audit_action_time` (`action`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Nhật ký thanh tra và thay đổi lịch thi';

-- Bật lại kiểm tra khóa ngoại
SET FOREIGN_KEY_CHECKS = 1;

