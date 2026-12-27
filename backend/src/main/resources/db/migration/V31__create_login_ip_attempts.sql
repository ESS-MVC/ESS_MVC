-- Shared independent login throttle; one expiring row per canonical transport peer, not per account.
CREATE TABLE login_ip_attempts (
    peer_address BINARY(16) NOT NULL,
    failure_count INT UNSIGNED NOT NULL,
    window_started_at DATETIME(6) NOT NULL,
    blocked_until DATETIME(6) NULL,
    expires_at DATETIME(6) NOT NULL,
    PRIMARY KEY (peer_address),
    KEY idx_login_ip_attempts_expiry (expires_at)
) ENGINE=InnoDB;
