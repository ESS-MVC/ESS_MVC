package com.ess.modules.schedule.proposal;

import com.ess.modules.schedule.entity.ExamSession;

/**
 * Integration boundary for the authoritative Design C schedule mutation.
 * Implementation must execute in the caller transaction (MANDATORY).
 * Recheck complete 9 HC, teaching assignment snapshot, quota, busy/interval blocks,
 * shared resources and conflict constraints, flush the roster and preserve immutable
 * published/locked schedules. Lock resources consistently with all other writers.
 * Throw on any invalid condition; never use a fallback or invoke withdrawal approval.
 */
public interface CoProposalApplication {
    /** Read-only eligibility check under the shared writable transaction and locks. */
    void validateLocked(ExamSession session, long retainedDirectTeacherId, long replacementInvigilatorId);
    void applyLocked(ExamSession session, long retainedDirectTeacherId, long replacementInvigilatorId);
}
