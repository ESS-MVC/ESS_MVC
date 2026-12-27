package com.ess.modules.solver.optimizer;

import java.util.Set;

/** Supplies the legacy in-process subject-scope projection when persisted scope is absent. */
@FunctionalInterface
public interface SolverDraftScope {
    Set<String> getRequestedSubjectCodes(Long scheduleId);
}
