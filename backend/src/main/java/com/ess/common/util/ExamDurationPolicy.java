package com.ess.common.util;

import java.util.List;
import java.util.Objects;

/** Permitted exam durations for all new campus catalog entries and scheduling. */
public final class ExamDurationPolicy {
    private static final List<Integer> OPTIONS = List.of(60, 90, 120);
    public static final String ERROR = "Thời lượng thi chỉ được 60, 90 hoặc 120 phút.";

    private ExamDurationPolicy() {}

    public static boolean allowed(Integer duration) {
        return duration != null && OPTIONS.contains(duration);
    }

    public static List<Integer> options() { return OPTIONS; }

    /** Allow metadata edits without modifying an existing historical duration. */
    public static boolean validChange(Integer existing, Integer proposed) {
        return proposed != null && (allowed(proposed) || Objects.equals(existing, proposed));
    }
}
