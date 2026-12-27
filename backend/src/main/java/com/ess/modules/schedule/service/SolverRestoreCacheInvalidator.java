package com.ess.modules.schedule.service;

import com.ess.modules.solver.optimizer.ScheduleOptimizationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Evicts local projections keyed to records in a database image that may have been replaced. */
@Component
@RequiredArgsConstructor
public class SolverRestoreCacheInvalidator {
    private final ScheduleOptimizationService optimization;
    private final SolverProgressServiceImpl progress;

    public void evictAfterImport() {
        optimization.evictRestoredDatabaseProjections();
        progress.evictRestoredDatabaseProjections();
    }
}
