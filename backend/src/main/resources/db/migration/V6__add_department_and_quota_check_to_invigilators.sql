-- ESS: API quan ly giang vien (PBI-01.3, HC-06)
-- 1) Them cot Bo mon (departmentId); faculty_id da co san la Khoa
ALTER TABLE `invigilators`
    ADD COLUMN `department_id` BIGINT NULL DEFAULT NULL COMMENT 'Ma bo mon truc thuoc' AFTER `faculty_id`;

ALTER TABLE `invigilators`
    ADD KEY `idx_department_id` (`department_id`);

-- 2) Chuan hoa du lieu mau (V2) de khop quy tac email giang vien phai co duoi @qnu.edu.vn
UPDATE `invigilators`
SET `email` = REPLACE(`email`, '@university.edu.vn', '@qnu.edu.vn')
WHERE `email` LIKE '%@university.edu.vn';

-- 3) Dinh muc ca coi thi phai > 0 (chuan hoa du lieu cu truoc khi them rang buoc)
UPDATE `invigilators` SET `max_duty_slots` = 8 WHERE `max_duty_slots` <= 0;

ALTER TABLE `invigilators`
    ADD CONSTRAINT `ck_invigilators_max_duty_slots` CHECK (`max_duty_slots` > 0);
