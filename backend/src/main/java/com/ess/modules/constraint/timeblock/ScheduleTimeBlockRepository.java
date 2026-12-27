package com.ess.modules.constraint.timeblock;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface ScheduleTimeBlockRepository extends JpaRepository<ScheduleTimeBlock,Long> {
    @Query("select b from ScheduleTimeBlock b where b.clearedAt is null and b.startsAt < :to and b.endsAt > :from order by b.startsAt,b.id")
    List<ScheduleTimeBlock> activeOverlapping(@Param("from") LocalDateTime from,@Param("to") LocalDateTime to);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from ScheduleTimeBlock b where b.id = :id")
    Optional<ScheduleTimeBlock> findForUpdate(@Param("id") Long id);
    List<ScheduleTimeBlock> findAllByOrderByStartsAtDescIdDesc();
}
