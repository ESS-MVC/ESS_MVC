package com.ess.modules.solver.optimizer;

import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;

import java.util.List;

/** Writes one candidate in the caller's transaction. Lease fencing and after-commit work stay in the solver. */
final class SolverDraftPersistence {
    private SolverDraftPersistence() {}

    static Long save(ExamScheduleRepository schedules, ExamSchedule draft, String status, double fitness,
            String serializedScope, List<ExamSession> sessions) {
        draft.setStatus(status);
        draft.setFitnessScore(fitness);
        draft.setRequestedSubjectCodes(serializedScope);
        draft.setExamSessions(sessions);
        ExamSchedule saved = schedules.save(draft);
        return saved != null ? saved.getId() : draft.getId();
    }
}
