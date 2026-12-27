package com.ess.modules.student.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class StudentScheduleCacheTest {

    @Test
    void evictAllBumpsGenerationSoRecomputeCannotBeOverwritten() {
        StudentScheduleCache cache = new StudentScheduleCache(60_000, 100);
        AtomicInteger calls = new AtomicInteger();
        var first = cache.getOrCompute("student:1:exams", () -> {
            calls.incrementAndGet();
            return List.of("old");
        });
        assertEquals(List.of("old"), first);
        assertEquals(1, calls.get());

        // Evict buộc tính lại; kết quả mới không được overwrite bằng snapshot cũ.
        cache.evictAll();
        var second = cache.getOrCompute("student:1:exams", () -> {
            calls.incrementAndGet();
            return List.of("new");
        });

        assertEquals(2, calls.get());
        assertEquals(List.of("new"), second);
        assertEquals(List.of("new"), cache.getOrCompute("student:1:exams", () -> List.of("never")));
    }

    @Test
    void evictAfterCommitClearsCachedValues() {
        StudentScheduleCache cache = new StudentScheduleCache(60_000, 100);
        cache.getOrCompute("student:1:exams", () -> List.of("old"));

        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            cache.evictAfterCommit();
            org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                    .forEach(synchronization -> synchronization.afterCommit());
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }

        assertNull(cache.get("student:1:exams"));
    }

    @Test
    void getOrComputeRespectsMaxEntries() {
        StudentScheduleCache cache = new StudentScheduleCache(60_000, 2);

        cache.getOrCompute("student:1:exams", () -> List.of("a"));
        cache.getOrCompute("student:2:exams", () -> List.of("b"));
        cache.getOrCompute("student:3:exams", () -> List.of("c"));

        assertEquals(2, cache.size());
        assertNull(cache.get("student:1:exams"));
        assertNotNull(cache.get("student:2:exams"));
        assertNotNull(cache.get("student:3:exams"));
    }
}
