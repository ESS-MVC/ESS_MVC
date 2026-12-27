package com.ess.modules.constraint.service;

import com.ess.modules.schedule.entity.ExamSession;
import java.util.*;
import java.util.function.Supplier;

/** Counts all events and keeps at most 20 privacy-safe examples per criterion. */
final class SoftPenaltyCaseCollector {
    record Case(String message, List<Long> sessionIds, int affectedSessions) {}
    record Summary(int totalCases, List<Case> examples) {}

    private static final class Bucket {
        int total;
        final List<Case> examples = new ArrayList<>();
    }
    private final Map<String, Bucket> buckets = new HashMap<>();

    void add(String code, String message, Supplier<List<ExamSession>> source) {
        var bucket = buckets.computeIfAbsent(code, ignored -> new Bucket());
        bucket.total++;
        if (bucket.examples.size() >= 20) return;
        var ids = source.get().stream().map(ExamSession::getId).filter(Objects::nonNull).distinct().sorted().toList();
        bucket.examples.add(new Case(message, ids.stream().limit(6).toList(), ids.size()));
    }
    Summary summary(String code) {
        var b = buckets.get(code);
        return b == null ? new Summary(0, List.of()) : new Summary(b.total, List.copyOf(b.examples));
    }
}
