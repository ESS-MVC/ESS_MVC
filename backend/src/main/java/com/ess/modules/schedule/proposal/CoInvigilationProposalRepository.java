package com.ess.modules.schedule.proposal;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface CoInvigilationProposalRepository extends JpaRepository<CoInvigilationProposal,Long> {
    @Query("select p.examSessionId from CoInvigilationProposal p where p.id=:id")
    Optional<Long> findSessionRoute(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from CoInvigilationProposal p where p.id=:id")
    Optional<CoInvigilationProposal> lockById(@Param("id") Long id);

    boolean existsByExamSessionIdAndStatusIn(Long sessionId, List<CoInvigilationProposal.Status> statuses);
    List<CoInvigilationProposal> findTop200ByRequestedByInvigilatorIdOrProposedInvigilatorIdOrderByCreatedAtDesc(Long requester, Long nominee);
    List<CoInvigilationProposal> findTop200ByOrderByCreatedAtDesc();

    // Read only routed IDs while the parent schedule and shared policy gate are held.
    @Query(value="SELECT DISTINCT p.exam_session_id FROM co_invigilation_proposals p JOIN exam_sessions s ON s.id=p.exam_session_id WHERE s.exam_schedule_id=:scheduleId AND p.status IN ('PENDING_PEER','PENDING_OFFICER') ORDER BY p.exam_session_id",nativeQuery=true)
    List<Long> findOpenSessionIdsBySchedule(@Param("scheduleId") Long scheduleId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from CoInvigilationProposal p where p.examSessionId=:sessionId order by p.id")
    List<CoInvigilationProposal> lockBySession(@Param("sessionId") Long sessionId);
}
