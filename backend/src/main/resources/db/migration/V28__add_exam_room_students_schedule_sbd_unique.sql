DROP PROCEDURE IF EXISTS sp_v24_validate_published_sbd;

DELIMITER //
CREATE PROCEDURE sp_v24_validate_published_sbd()
BEGIN
    DECLARE v_conflicts TEXT DEFAULT NULL;
    DECLARE v_message VARCHAR(128);

    SELECT GROUP_CONCAT(detail ORDER BY detail SEPARATOR '; ')
    INTO v_conflicts
    FROM (
        SELECT CONCAT(
                   'sched#', es.exam_schedule_id,
                   ' dup_room_sbd=', MIN(UPPER(TRIM(ers.sbd_code))),
                   '(', GROUP_CONCAT(DISTINCT ers.mssv ORDER BY ers.exam_session_id, ers.id SEPARATOR '/'), ')'
               ) AS detail
        FROM exam_room_students ers
        JOIN exam_sessions es ON es.id = ers.exam_session_id
        JOIN exam_schedules sch ON sch.id = es.exam_schedule_id
        WHERE UPPER(sch.status) = 'PUBLISHED' OR sch.is_locked = 1
        GROUP BY es.exam_schedule_id, UPPER(TRIM(ers.sbd_code))
        HAVING COUNT(*) > 1

        UNION ALL

        SELECT CONCAT(
                   'sched#', es.exam_schedule_id,
                   ' dup_reg_sbd=', MIN(UPPER(TRIM(sr.sbd))),
                   '(', GROUP_CONCAT(DISTINCT sr.mssv ORDER BY sr.exam_session_id, sr.id SEPARATOR '/'), ')'
               ) AS detail
        FROM student_registrations sr
        JOIN exam_sessions es ON es.id = sr.exam_session_id
        JOIN exam_schedules sch ON sch.id = es.exam_schedule_id
        WHERE (UPPER(sch.status) = 'PUBLISHED' OR sch.is_locked = 1)
          AND sr.sbd IS NOT NULL
          AND TRIM(sr.sbd) <> ''
        GROUP BY es.exam_schedule_id, UPPER(TRIM(sr.sbd))
        HAVING COUNT(*) > 1

        UNION ALL

        SELECT CONCAT(
                   'sched#', es.exam_schedule_id,
                   ' mismatch_mssv=', ers.mssv,
                   '(', ers.sbd_code, '<>', sr.sbd, ')'
               ) AS detail
        FROM exam_room_students ers
        JOIN exam_sessions es ON es.id = ers.exam_session_id
        JOIN exam_schedules sch ON sch.id = es.exam_schedule_id
        JOIN student_registrations sr
          ON sr.exam_session_id = ers.exam_session_id
         AND UPPER(TRIM(sr.mssv)) COLLATE utf8mb4_unicode_ci = UPPER(TRIM(ers.mssv)) COLLATE utf8mb4_unicode_ci
        WHERE (UPPER(sch.status) = 'PUBLISHED' OR sch.is_locked = 1)
          AND sr.sbd IS NOT NULL
          AND TRIM(sr.sbd) <> ''
          AND UPPER(TRIM(ers.sbd_code)) COLLATE utf8mb4_unicode_ci <> UPPER(TRIM(sr.sbd)) COLLATE utf8mb4_unicode_ci
    ) conflicts;

    IF v_conflicts IS NOT NULL AND CHAR_LENGTH(v_conflicts) > 0 THEN
        SET v_message = LEFT(CONCAT('V28 blocked published SBD conflicts: ', v_conflicts), 128);
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = v_message;
    END IF;
END //
DELIMITER ;

CALL sp_v24_validate_published_sbd();
DROP PROCEDURE IF EXISTS sp_v24_validate_published_sbd;

ALTER TABLE exam_room_students
    ADD COLUMN exam_schedule_id BIGINT NULL AFTER exam_session_id;

UPDATE exam_room_students ers
JOIN exam_sessions es ON es.id = ers.exam_session_id
SET ers.exam_schedule_id = es.exam_schedule_id
WHERE ers.exam_schedule_id IS NULL;

-- Reconcile editable schedule snapshots with authoritative student_registrations before deduplication
UPDATE exam_room_students ers
JOIN exam_schedules sch ON sch.id = ers.exam_schedule_id
JOIN student_registrations sr
  ON sr.exam_session_id = ers.exam_session_id
 AND UPPER(TRIM(sr.mssv)) COLLATE utf8mb4_unicode_ci = UPPER(TRIM(ers.mssv)) COLLATE utf8mb4_unicode_ci
SET ers.sbd_code = LEFT(TRIM(sr.sbd), 50)
WHERE UPPER(sch.status) <> 'PUBLISHED'
  AND sch.is_locked = 0
  AND sr.sbd IS NOT NULL
  AND TRIM(sr.sbd) <> ''
  AND UPPER(TRIM(ers.sbd_code)) COLLATE utf8mb4_unicode_ci <> UPPER(TRIM(sr.sbd)) COLLATE utf8mb4_unicode_ci;

-- Deterministically normalize duplicate (exam_schedule_id, sbd_code) rows on editable schedules
UPDATE exam_room_students ers
JOIN (
    SELECT r.id,
           ROW_NUMBER() OVER (
               PARTITION BY r.exam_schedule_id, UPPER(TRIM(r.sbd_code))
               ORDER BY r.exam_session_id ASC, r.seat_number ASC, r.id ASC
           ) AS rn
    FROM exam_room_students r
    JOIN exam_schedules sch ON sch.id = r.exam_schedule_id
    WHERE r.exam_schedule_id IS NOT NULL
      AND UPPER(sch.status) <> 'PUBLISHED'
      AND sch.is_locked = 0
) dup ON dup.id = ers.id
SET ers.sbd_code = CONCAT(
    LEFT(TRIM(ers.sbd_code), GREATEST(1, 50 - CHAR_LENGTH(CONCAT('_DUP_', ers.id)))),
    '_DUP_',
    ers.id
)
WHERE dup.rn > 1;

-- Propagate reconciled SBDs back to student_registrations so portal, reminders, and preview stay identical
UPDATE student_registrations sr
JOIN exam_room_students ers
  ON ers.exam_session_id = sr.exam_session_id
 AND UPPER(TRIM(sr.mssv)) COLLATE utf8mb4_unicode_ci = UPPER(TRIM(ers.mssv)) COLLATE utf8mb4_unicode_ci
JOIN exam_schedules sch ON sch.id = ers.exam_schedule_id
SET sr.sbd = ers.sbd_code
WHERE UPPER(sch.status) <> 'PUBLISHED'
  AND sch.is_locked = 0
  AND (sr.sbd IS NULL OR sr.sbd COLLATE utf8mb4_unicode_ci <> ers.sbd_code COLLATE utf8mb4_unicode_ci);

-- Deduplicate any remaining duplicate SBDs in student_registrations for editable sessions without room snapshots
UPDATE student_registrations sr
JOIN (
    SELECT r.id,
           ROW_NUMBER() OVER (
               PARTITION BY es.exam_schedule_id, UPPER(TRIM(r.sbd))
               ORDER BY CASE WHEN ers.id IS NOT NULL THEN 0 ELSE 1 END ASC,
                        r.exam_session_id ASC,
                        COALESCE(r.seat_number, 2147483647) ASC,
                        r.id ASC
           ) AS rn
    FROM student_registrations r
    JOIN exam_sessions es ON es.id = r.exam_session_id
    JOIN exam_schedules sch ON sch.id = es.exam_schedule_id
    LEFT JOIN exam_room_students ers
      ON ers.exam_session_id = r.exam_session_id
     AND UPPER(TRIM(ers.mssv)) COLLATE utf8mb4_unicode_ci = UPPER(TRIM(r.mssv)) COLLATE utf8mb4_unicode_ci
    WHERE UPPER(sch.status) <> 'PUBLISHED'
      AND sch.is_locked = 0
      AND r.sbd IS NOT NULL
      AND TRIM(r.sbd) <> ''
) dup ON dup.id = sr.id
SET sr.sbd = CONCAT(
    LEFT(TRIM(sr.sbd), GREATEST(1, 50 - CHAR_LENGTH(CONCAT('_DUP_', sr.id)))),
    '_DUP_',
    sr.id
)
WHERE dup.rn > 1;

ALTER TABLE exam_room_students
    ADD UNIQUE KEY uk_room_student_schedule_sbd (exam_schedule_id, sbd_code),
    ADD KEY idx_room_student_schedule (exam_schedule_id);

ALTER TABLE student_registrations
    ADD COLUMN exam_schedule_id BIGINT NULL AFTER exam_session_id;

UPDATE student_registrations sr
JOIN exam_sessions es ON es.id = sr.exam_session_id
SET sr.exam_schedule_id = es.exam_schedule_id,
    sr.sbd = CASE WHEN sr.sbd IS NOT NULL AND TRIM(sr.sbd) = '' THEN NULL ELSE sr.sbd END
WHERE sr.exam_schedule_id IS NULL OR (sr.sbd IS NOT NULL AND TRIM(sr.sbd) = '');

ALTER TABLE student_registrations
    ADD UNIQUE KEY uk_student_reg_schedule_sbd (exam_schedule_id, sbd),
    ADD KEY idx_student_reg_schedule (exam_schedule_id);

DROP TRIGGER IF EXISTS trg_student_reg_sync_schedule_ins;
DROP TRIGGER IF EXISTS trg_student_reg_sync_schedule_upd;

DELIMITER //
CREATE TRIGGER trg_student_reg_sync_schedule_ins
BEFORE INSERT ON student_registrations
FOR EACH ROW
BEGIN
    DECLARE v_sched_id BIGINT;
    SELECT exam_schedule_id INTO v_sched_id FROM exam_sessions WHERE id = NEW.exam_session_id;
    SET NEW.exam_schedule_id = v_sched_id;
    IF NEW.sbd IS NOT NULL AND TRIM(NEW.sbd) = '' THEN
        SET NEW.sbd = NULL;
    END IF;
END //

CREATE TRIGGER trg_student_reg_sync_schedule_upd
BEFORE UPDATE ON student_registrations
FOR EACH ROW
BEGIN
    DECLARE v_sched_id BIGINT;
    IF NEW.exam_session_id <> OLD.exam_session_id OR NEW.exam_schedule_id IS NULL THEN
        SELECT exam_schedule_id INTO v_sched_id FROM exam_sessions WHERE id = NEW.exam_session_id;
        SET NEW.exam_schedule_id = v_sched_id;
    END IF;
    IF NEW.sbd IS NOT NULL AND TRIM(NEW.sbd) = '' THEN
        SET NEW.sbd = NULL;
    END IF;
END //
DELIMITER ;
