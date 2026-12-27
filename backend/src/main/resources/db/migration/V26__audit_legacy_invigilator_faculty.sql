-- ESS-50 / HC-06: audit legacy invigilator faculty_id=2 before any manual conversion to KTKT (3).
-- V23 defines Kinh tế & Kế toán as id 3; id 2 is still Toán. Do NOT run a blind 2 -> 3 update.
-- Review the rows below (name, department, quota, teaching history), then run a targeted UPDATE
-- only for records confirmed as Kinh tế & Kế toán.
CREATE OR REPLACE VIEW v_invigilator_faculty_legacy_audit AS
SELECT id, teacher_code, full_name, faculty_id, department_id, is_active
FROM invigilators
WHERE faculty_id = 2;