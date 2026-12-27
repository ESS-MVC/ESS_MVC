ALTER TABLE `subjects`
    ADD COLUMN `faculty` VARCHAR(150) NOT NULL DEFAULT 'Chung',
    ADD COLUMN `exam_format` VARCHAR(30) NOT NULL DEFAULT 'THEORY',
    ADD COLUMN `special_room_requirement` VARCHAR(30) NOT NULL DEFAULT 'NONE',
    ADD COLUMN `expected_students` INT NOT NULL DEFAULT 0;
