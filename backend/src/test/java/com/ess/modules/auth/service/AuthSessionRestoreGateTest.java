package com.ess.modules.auth.service;

import com.ess.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class AuthSessionRestoreGateTest {
    @Test
    void unsafeRestoreFailsClosedUntilVerifiedRecovery() {
        var gate = new AuthSessionRestoreGate();
        try (var restore = gate.pauseForRestore()) {
            restore.finish(false);
        }
        assertEquals(503, assertThrows(BusinessException.class, gate::enterIssuance).getCode());
        try (var recovery = gate.pauseForRestore()) {
            recovery.finish(true);
        }
        assertDoesNotThrow(() -> {
            try (var active = gate.enterIssuance()) {
                assertNotNull(active);
            }
        });
    }

    @Test
    void restoreDrainsPreviouslyAdmittedIssuanceBeforeAcquiringExclusivePermit() throws Exception {
        var gate = new AuthSessionRestoreGate();
        var attempted = new CountDownLatch(1);
        var acquired = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var issuance = gate.enterIssuance();
            java.util.concurrent.Future<?> restore;
            try {
                restore = pool.submit(() -> {
                    attempted.countDown();
                    try (var permit = gate.pauseForRestore()) {
                        acquired.countDown();
                        permit.finish(true);
                    }
                });
                assertTrue(attempted.await(5, TimeUnit.SECONDS));
                assertFalse(acquired.await(200, TimeUnit.MILLISECONDS));
            } finally {
                issuance.close();
            }
            assertTrue(acquired.await(5, TimeUnit.SECONDS));
            restore.get(5, TimeUnit.SECONDS);
        }
    }
}

