CREATE TABLE IF NOT EXISTS exam_schedule_slot_snapshots (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    schedule_id BIGINT NOT NULL,
    slot_number INT NOT NULL,
    label VARCHAR(100),
    start_time TIME NOT NULL,
    duration_minutes INT NOT NULL DEFAULT 90,
    buffer_minutes INT NOT NULL DEFAULT 15,
    enabled TINYINT(1) NOT NULL DEFAULT 1,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_schedule_slot_snapshot UNIQUE (schedule_id, slot_number),
    CONSTRAINT fk_slot_snapshot_schedule FOREIGN KEY (schedule_id)
        REFERENCES exam_schedules(id) ON DELETE CASCADE
);

CREATE INDEX idx_slot_snapshot_schedule_id ON exam_schedule_slot_snapshots (schedule_id);
