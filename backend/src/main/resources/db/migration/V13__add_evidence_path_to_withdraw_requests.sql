ALTER TABLE withdraw_requests
    ADD COLUMN evidence_path VARCHAR(500) NULL AFTER review_note;
