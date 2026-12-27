-- ESS-53: Prevent duplicate PENDING requests for the same teacher and session.
-- MySQL has no partial index, so pending_key is populated only for PENDING requests.
ALTER TABLE withdraw_requests
    ADD COLUMN pending_key VARCHAR(64)
        GENERATED ALWAYS AS (
            CASE
                WHEN status = 'PENDING' THEN CONCAT(teacher_id, ':', session_id)
                ELSE NULL
            END
        ) VIRTUAL;

ALTER TABLE withdraw_requests
    ADD UNIQUE KEY uk_withdraw_pending (pending_key);
