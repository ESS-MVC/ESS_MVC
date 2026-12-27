CREATE TABLE IF NOT EXISTS `students` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `student_code` VARCHAR(20) NOT NULL,
    `full_name` VARCHAR(100) NOT NULL,
    `date_of_birth` DATE NULL DEFAULT NULL,
    `gender` VARCHAR(10) NULL DEFAULT NULL,
    `class_name` VARCHAR(50) NULL DEFAULT NULL,
    `faculty` VARCHAR(100) NULL DEFAULT NULL,
    `cohort_year` INT NULL DEFAULT NULL,
    `created_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_students_student_code` (`student_code`),
    KEY `idx_students_student_code` (`student_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `student_enrollments` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `student_id` BIGINT NOT NULL,
    `student_code` VARCHAR(20) NOT NULL,
    `subject_code` VARCHAR(20) NOT NULL,
    `subject_name` VARCHAR(150) NULL DEFAULT NULL,
    `subject_faculty` VARCHAR(100) NULL DEFAULT NULL,
    `course_class_code` VARCHAR(50) NOT NULL,
    `semester_id` VARCHAR(20) NOT NULL,
    `enrollment_type` VARCHAR(20) NOT NULL DEFAULT 'REGULAR',
    `flag_reason` VARCHAR(255) NULL DEFAULT NULL,
    `is_manually_overridden` BOOLEAN NOT NULL DEFAULT FALSE,
    `is_eligible` BOOLEAN NOT NULL DEFAULT TRUE,
    `created_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_enrollments_student_subject_semester` (`student_code`, `subject_code`, `semester_id`),
    KEY `idx_enrollments_semester_id` (`semester_id`),
    KEY `idx_enrollments_student_code` (`student_code`),
    KEY `idx_enrollments_type` (`enrollment_type`),
    CONSTRAINT `fk_student_enrollments_students` FOREIGN KEY (`student_id`) REFERENCES `students` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

