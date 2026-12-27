package com.ess.modules.schedule.repository;

import com.ess.modules.schedule.entity.ExamScheduleSlotSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ExamScheduleSlotSnapshotRepository extends JpaRepository<ExamScheduleSlotSnapshot, Long> {

    List<ExamScheduleSlotSnapshot> findByScheduleIdOrderBySlotNumberAsc(Long scheduleId);

    boolean existsByScheduleId(Long scheduleId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ExamScheduleSlotSnapshot s WHERE s.scheduleId = :scheduleId")
    void deleteByScheduleId(@Param("scheduleId") Long scheduleId);
}
