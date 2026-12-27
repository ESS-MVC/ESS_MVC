package com.ess.modules.solver.optimizer;

import com.ess.modules.schedule.dto.ScheduleRequestDTO;

/** Submits a validated scheduling request and returns its durable job identifier. */
@FunctionalInterface
public interface SolverJobCommands {
    String queueAutoScheduling(ScheduleRequestDTO request);
}
