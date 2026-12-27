package com.ess.modules.schedule.repository;

import com.ess.modules.schedule.entity.ExamRoomStudent;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ExamRoomStudentRepository extends JpaRepository<ExamRoomStudent, Long> {
    List<ExamRoomStudent> findByExamSessionIdOrderBySeatNumberAsc(Long examSessionId);

    @Query(value = "SELECT e.sbd_code FROM exam_room_students e WHERE e.exam_schedule_id = :scheduleId " +
            "AND e.exam_session_id <> :excludeSessionId FOR UPDATE", nativeQuery = true)
    List<String> findPeerSbdCodesByScheduleIdForUpdate(
            @Param("scheduleId") Long scheduleId,
            @Param("excludeSessionId") Long excludeSessionId
    );

    // Include legacy rows whose denormalized exam_schedule_id is NULL or disagrees with their actual session.
    @Query(value = "SELECT e.sbd_code FROM exam_room_students e JOIN exam_sessions es ON es.id = e.exam_session_id " +
            "WHERE es.exam_schedule_id = :scheduleId AND es.id <> :excludeSessionId FOR UPDATE",
            nativeQuery = true)
    List<String> findPeerSbdCodesByOwningScheduleIdForUpdate(
            @Param("scheduleId") Long scheduleId,
            @Param("excludeSessionId") Long excludeSessionId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM ExamRoomStudent e WHERE e.examSessionId = :sessionId AND UPPER(e.mssv) = UPPER(:mssv)")
    List<ExamRoomStudent> lockRowsForRegistration(@Param("sessionId") Long sessionId, @Param("mssv") String mssv);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ExamRoomStudent e WHERE e.examSessionId = :examSessionId")
    void deleteByExamSessionId(@Param("examSessionId") Long examSessionId);
}
