ALTER TABLE `students`
    ADD COLUMN `middle_name` VARCHAR(100) NULL DEFAULT NULL AFTER `full_name`,
    ADD COLUMN `first_name` VARCHAR(50) NULL DEFAULT NULL AFTER `middle_name`,
    ADD INDEX `idx_students_name_parts` (`first_name`, `middle_name`);

