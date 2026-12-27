ALTER TABLE notification_dispatch_logs
    MODIFY COLUMN subject VARCHAR(512) NOT NULL,
    ADD COLUMN notification_type VARCHAR(30) NOT NULL DEFAULT 'PUBLISH',
    ADD COLUMN session_id BIGINT NULL,
    ADD COLUMN exam_label VARCHAR(512) NULL,
    ADD COLUMN body TEXT NULL,
    ADD COLUMN retry_count INT NOT NULL DEFAULT 0,
    ADD COLUMN lease_version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP;

UPDATE notification_dispatch_logs
SET updated_at = dispatched_at;

UPDATE notification_dispatch_logs
SET notification_type = 'REMINDER_24H',
    exam_label = COALESCE(NULLIF(exam_label, ''), subject),
    recipient_role = CASE
        WHEN UPPER(recipient_role) = 'REMINDER_24H_INVIGILATOR' THEN 'INVIGILATOR'
        WHEN UPPER(recipient_role) = 'REMINDER_24H_STUDENT' THEN 'STUDENT'
        ELSE recipient_role
    END,
    updated_at = dispatched_at
WHERE UPPER(recipient_role) LIKE 'REMINDER_24H%';

UPDATE notification_dispatch_logs n
JOIN (
    SELECT matched.log_id,
           matched.matched_session_id,
           ROW_NUMBER() OVER (
               PARTITION BY matched.matched_session_id, UPPER(matched.recipient)
               ORDER BY CASE WHEN UPPER(matched.status) = 'SENT' THEN 0 ELSE 1 END, matched.log_id DESC
           ) AS rn
    FROM (
        SELECT l.id AS log_id,
               l.recipient,
               l.status,
               MIN(es.id) AS matched_session_id
        FROM notification_dispatch_logs l
        JOIN exam_sessions es ON es.exam_schedule_id = l.schedule_id
        LEFT JOIN subjects sub ON sub.id = es.subject_id
        LEFT JOIN rooms r ON r.id = es.room_id
        WHERE l.notification_type = 'REMINDER_24H'
          AND l.session_id IS NULL
          AND l.exam_label = CONVERT(CONCAT(
              COALESCE(sub.subject_name, sub.subject_code, CONCAT('Ca thi #', es.id)),
              ' • ',
              es.exam_date,
              ' • Ca ',
              es.time_slot,
              ' • Phòng ',
              COALESCE(r.room_code, 'N/A')
          ) USING utf8mb4) COLLATE utf8mb4_unicode_ci
        GROUP BY l.id, l.recipient, l.status
        HAVING COUNT(DISTINCT es.id) = 1
    ) matched
) resolved ON resolved.log_id = n.id
SET n.session_id = resolved.matched_session_id,
    n.updated_at = n.dispatched_at
WHERE resolved.rn = 1;

ALTER TABLE notification_dispatch_logs
    ADD KEY idx_notif_logs_type_status (notification_type, status),
    ADD UNIQUE KEY uk_notif_logs_reminder_dedup (notification_type, session_id, recipient);
