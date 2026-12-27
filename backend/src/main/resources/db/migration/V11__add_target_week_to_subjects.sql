ALTER TABLE `subjects`
    ADD COLUMN `target_week` INT NULL DEFAULT NULL;

UPDATE `subjects`
SET `target_week` = CASE WHEN `is_general` = TRUE THEN 1 ELSE 2 END
WHERE `target_week` IS NULL;
