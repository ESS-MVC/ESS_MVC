ALTER TABLE withdraw_requests
    ADD COLUMN peer_confirmed_at TIMESTAMP NULL AFTER evidence_path;
