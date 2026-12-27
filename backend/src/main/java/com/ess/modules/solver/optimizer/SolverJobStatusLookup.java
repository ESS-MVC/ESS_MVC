package com.ess.modules.solver.optimizer;

import com.ess.modules.solver.validator.AlgorithmResultDTO;

/** Reads authoritative job status without granting admission or scheduling commands. */
public interface SolverJobStatusLookup {
    AlgorithmResultDTO getJobStatus(String jobId);
    boolean isTermLocked(String academicTerm);
}
