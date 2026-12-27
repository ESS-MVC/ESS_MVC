-- ESS: Lich ban cua giang vien (HC-05: khong xep giam thi vao ngay/ca da dang ky ban)
CREATE TABLE IF NOT EXISTS `lecturer_busy_times` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `teacher_id` BIGINT NOT NULL COMMENT 'Khoa ngoai giang vien (invigilators.id)',
    `busy_date` DATE NOT NULL COMMENT 'Ngay ban',
    `busy_slot` INT NOT NULL COMMENT 'Ca ban trong ngay (1: Sang som, 2: Giua sang, 3: Dau chieu, 4: Cuoi chieu)',
    `reason` VARCHAR(255) NULL DEFAULT NULL COMMENT 'Ly do ban',
    `created_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_busy_teacher_date_slot` (`teacher_id`, `busy_date`, `busy_slot`),
    KEY `idx_busy_date` (`busy_date`),
    CONSTRAINT `fk_busy_invigilator` FOREIGN KEY (`teacher_id`) REFERENCES `invigilators` (`id`) ON DELETE CASCADE,
    CONSTRAINT `ck_busy_slot_range` CHECK (`busy_slot` BETWEEN 1 AND 4)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
