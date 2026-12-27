CREATE TABLE exam_timeframe_configs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    required_slots INT NOT NULL DEFAULT 1,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT ck_timeframe_date_range CHECK (end_date >= start_date),
    CONSTRAINT ck_timeframe_required_slots CHECK (required_slots >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE exam_excluded_dates (
    timeframe_id BIGINT NOT NULL,
    excluded_date DATE NOT NULL,
    PRIMARY KEY (timeframe_id, excluded_date),
    CONSTRAINT fk_excluded_dates_timeframe
        FOREIGN KEY (timeframe_id) REFERENCES exam_timeframe_configs(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE exam_slot_configs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    timeframe_id BIGINT NOT NULL,
    slot_number INT NOT NULL,
    label VARCHAR(100) NOT NULL,
    start_time TIME NOT NULL,
    duration_minutes INT NOT NULL,
    buffer_minutes INT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT fk_slot_configs_timeframe
        FOREIGN KEY (timeframe_id) REFERENCES exam_timeframe_configs(id) ON DELETE CASCADE,
    CONSTRAINT uq_timeframe_slot UNIQUE (timeframe_id, slot_number),
    CONSTRAINT ck_slot_number CHECK (slot_number BETWEEN 1 AND 4),
    CONSTRAINT ck_slot_duration CHECK (duration_minutes IN (60, 90, 120)),
    CONSTRAINT ck_slot_buffer CHECK (buffer_minutes BETWEEN 15 AND 30)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;