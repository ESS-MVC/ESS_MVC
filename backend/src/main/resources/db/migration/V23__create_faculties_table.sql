-- V23: Danh mục Khoa dùng chung, thay cho danh sách hardcode trong TeacherPortalServiceImpl (ESS-54)
-- Tên hiển thị đồng bộ với danh mục QNU_FACULTIES của frontend.

CREATE TABLE IF NOT EXISTS `faculties` (
    `id` BIGINT NOT NULL,
    `code` VARCHAR(20) NOT NULL,
    `name` VARCHAR(150) NOT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_faculties_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Danh mục Khoa trực thuộc';

INSERT INTO `faculties` (`id`, `code`, `name`) VALUES
    (1, 'CNTT', 'Công nghệ Thông tin'),
    (2, 'TOAN', 'Toán & Thống kê'),
    (3, 'KTKT', 'Kinh tế & Kế toán'),
    (4, 'KT',   'Kỹ thuật'),
    (5, 'NN',   'Ngoại ngữ')
ON DUPLICATE KEY UPDATE `code` = VALUES(`code`), `name` = VALUES(`name`);
