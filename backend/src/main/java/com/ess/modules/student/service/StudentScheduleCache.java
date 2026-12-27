package com.ess.modules.student.service;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Cache in-memory 15 phút cho lịch thi đã công bố (NFR-S04).
 * Khóa cache luôn chứa MSSV để bảo đảm cô lập dữ liệu theo từng người dùng.
 */
@Component
public class StudentScheduleCache {

    public static final long TTL_MILLIS = 15L * 60L * 1000L;

    private record CacheEntry(Object value, long expiresAt) {
    }

    private final Map<String, CacheEntry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private final long ttlMillis;
    private final int maxEntries;
    private long generation;

    public StudentScheduleCache() {
        this(TTL_MILLIS, 1000);
    }

    public StudentScheduleCache(long ttlMillis) {
        this(ttlMillis, 1000);
    }

    public StudentScheduleCache(long ttlMillis, int maxEntries) {
        this.ttlMillis = ttlMillis;
        this.maxEntries = maxEntries > 0 ? maxEntries : 1000;
    }

    private synchronized void pruneExpired() {
        long now = System.currentTimeMillis();
        entries.values().removeIf(entry -> entry.expiresAt() <= now);
    }

    private synchronized void put(String key, Object value) {
        pruneExpired();
        if (entries.size() >= maxEntries) {
            Iterator<String> eldest = entries.keySet().iterator();
            if (eldest.hasNext()) {
                entries.remove(eldest.next());
            }
        }
        entries.put(key, new CacheEntry(value, System.currentTimeMillis() + ttlMillis));
    }

    @SuppressWarnings("unchecked")
    public <T> List<T> get(String key) {
        if (key == null) {
            return null;
        }
        synchronized (this) {
            pruneExpired();
            CacheEntry entry = entries.get(key);
            if (entry == null) {
                return null;
            }
            if (entry.expiresAt() <= System.currentTimeMillis()) {
                entries.remove(key, entry);
                return null;
            }
            return (List<T>) entry.value();
        }
    }

    public <T> List<T> getOrCompute(String key, Supplier<List<T>> supplier) {
        // Generation guard: nếu một thao tác ghi/evict xảy ra trong lúc compute, bỏ kết quả
        // cũ và tính lại thay vì ghi đè cache bằng dữ liệu snapshot cũ.
        for (int attempt = 0; attempt < 5; attempt++) {
            long observedGeneration = generation;
            List<T> cached = get(key);
            if (cached != null) {
                return new ArrayList<>(cached);
            }
            List<T> computed = supplier.get();
            List<T> snapshot = computed == null ? List.of() : List.copyOf(computed);
            synchronized (this) {
                if (observedGeneration == generation) {
                    put(key, snapshot);
                    generation++;
                    return new ArrayList<>(snapshot);
                }
            }
        }
        // Write storm: không lấy snapshot cũ; trả kết quả mới nhất và để lần gọi sau cache.
        return new ArrayList<>(supplier.get());
    }

    public void evictAll() {
        synchronized (this) {
            entries.clear();
            generation++;
        }
    }

    /** Evict sau commit (và cũng dọn khi rollback) để không dùng dữ liệu cũ tới 15 phút. */
    public void evictAfterCommit() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            evictAll();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                evictAll();
            }

            @Override
            public void afterCompletion(int status) {
                if (status != TransactionSynchronization.STATUS_COMMITTED) {
                    evictAll();
                }
            }
        });
    }

    public void evictUser(String mssv) {
        if (mssv == null) {
            return;
        }
        String prefix = mssv.trim() + "|";
        synchronized (this) {
            pruneExpired();
            entries.keySet().removeIf(key -> key.startsWith(prefix));
            generation++;
        }
    }

    public int size() {
        synchronized (this) {
            pruneExpired();
            return entries.size();
        }
    }
}
