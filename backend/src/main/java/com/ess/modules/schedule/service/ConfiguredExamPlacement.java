package com.ess.modules.schedule.service;

import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.solver.validator.Conflict;

import java.time.LocalDate;
import com.ess.modules.constraint.service.TimeframePolicy;
import java.util.List;

/** Shared HC-09 placement check for the current configured timeframe, used before scheduling writes. */
public final class ConfiguredExamPlacement {
    private static final TimeframePolicy POLICY = new TimeframePolicy();
    private ConfiguredExamPlacement() {}

    /** Validates the retained date and slot when only other session details are changed. */
    public static List<Conflict> conflictsForExistingSession(ExamTimeframeConfig timeframe, ExamSession session) {
        return conflicts(timeframe, session.getId(), session.getExamDate(), session.getTimeSlot(),
                requiredDuration(session));
    }

    static int requiredDuration(ExamSession session) {
        int declared = session.getSubject() == null ? 0 : session.getSubject().getDefaultDuration();
        return Math.max(declared, session.getDurationMinutes());
    }

    static List<Conflict> conflicts(ExamTimeframeConfig tf, Long sessionId, LocalDate targetDate,
            int targetSlot, int examDurationMinutes) {
        // Same date, holiday, slot and buffer invariants as solver/drag; also reject too-short slots.
        return POLICY.validateSlot(targetDate, targetSlot, tf, sessionId, examDurationMinutes);
    }

}
