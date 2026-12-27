package com.ess;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PendingWithdrawMigrationTest {

    @Test
    @DisplayName("Migration PENDING withdraw duplicate protection exists with unique generated key")
    void pendingWithdrawDuplicateProtectionMigrationExists() throws IOException {
        var migration = getClass().getClassLoader()
                .getResourceAsStream("db/migration/V22__prevent_duplicate_pending_withdraw_requests.sql");
        assertNotNull(migration, "V22 migration must exist");

        String sql = new String(migration.readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(sql.contains("pending_key"), "Migration must define pending_key");
        assertTrue(sql.contains("WHEN status = 'PENDING'"), "pending_key must only be set for PENDING");
        assertTrue(sql.contains("ADD UNIQUE KEY uk_withdraw_pending"), "Migration must create a unique index");
    }

    @Test
    @DisplayName("V24 migration extends unique pending key to PENDING_PEER and keeps legacy PENDING rows compatible")
    void pendingPeerDuplicateProtectionMigrationExists() throws IOException {
        var migration = getClass().getClassLoader()
                .getResourceAsStream("db/migration/V24__prevent_duplicate_peer_pending_withdraw_requests.sql");
        assertNotNull(migration, "V24 migration must exist");

        String sql = new String(migration.readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(sql.contains("DROP INDEX uk_withdraw_pending"), "V24 must replace the V22 unique index");
        assertTrue(sql.contains("status IN ('PENDING', 'PENDING_PEER')"),
                "pending_key must cover both PENDING and PENDING_PEER");
        assertTrue(sql.contains("ADD UNIQUE KEY uk_withdraw_pending"),
                "V24 must recreate the unique pending index");
        assertFalse(sql.contains("UPDATE withdraw_requests"),
                "Legacy PENDING rows with proposed_substitute_id must remain approvable");
    }
}
