ALTER TABLE exam_schedules
    ADD COLUMN requested_subject_codes TEXT NULL;

CREATE TABLE IF NOT EXISTS notification_dispatch_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    schedule_id BIGINT NOT NULL,
    recipient VARCHAR(255) NOT NULL,
    recipient_role VARCHAR(30) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    status VARCHAR(20) NOT NULL,
    error_message TEXT NULL,
    dispatched_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_notif_logs_schedule (schedule_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

