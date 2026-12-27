package com.ess.modules.schedule.repository;


import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.dto.DragPeerRegistrationRow;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ExamSessionRepository extends JpaRepository<ExamSession, Long> {

    // HC-05: định mức chỉ tính ca thuộc lịch còn hiệu lực; lịch ARCHIVED không tính vào quota.
    @Query("SELECT COUNT(s) FROM ExamSession s JOIN s.invigilators i WHERE i.id = :invigilatorId "
            + "AND (s.examSchedule IS NULL OR s.examSchedule.status IS NULL OR UPPER(s.examSchedule.status) <> 'ARCHIVED')")
    long countByInvigilatorId(@Param("invigilatorId") Long invigilatorId);

    @Query("SELECT COUNT(s) FROM ExamSession s JOIN s.invigilators i WHERE s.examSchedule.id = :scheduleId AND i.id = :invigilatorId "
            + "AND (s.examSchedule.status IS NULL OR UPPER(s.examSchedule.status) <> 'ARCHIVED')")
    long countByExamScheduleIdAndInvigilatorId(@Param("scheduleId") Long scheduleId, @Param("invigilatorId") Long invigilatorId);

    @EntityGraph(attributePaths = {"subject", "room", "examSchedule", "invigilators"})
    @Query("SELECT DISTINCT s FROM ExamSession s JOIN s.invigilators i WHERE i.id = :invigilatorId ORDER BY s.examDate ASC, s.timeSlot ASC")
    List<ExamSession> findByInvigilatorId(@Param("invigilatorId") Long invigilatorId);

    List<ExamSession> findByExamScheduleId(Long examScheduleId);

    // Full scalar peer read model: preserve every session/team and all Room/Subject fields
    // used by the hard-rule policies without managing peer master-data entities.
    @Query("SELECT s.id, s.examDate, s.timeSlot, s.durationMinutes, s.status, "
            + "r.id, r.roomCode, r.capacity, r.roomType, r.building, r.floor, r.isActive, "
            + "su.id, su.subjectCode, su.subjectName, su.faculty, su.examFormat, su.specialRoomRequirement, "
            + "su.isGeneral, su.defaultDuration, su.expectedStudents, su.responsibleDepartmentId, su.targetWeek, "
            + "i.id, i.teacherCode, i.fullName, i.maxDutySlots, i.facultyId, i.departmentId, i.isActive "
            + "FROM ExamSession s LEFT JOIN s.room r LEFT JOIN s.subject su LEFT JOIN s.invigilators i "
            + "WHERE s.examSchedule.id = :scheduleId AND s.id <> :movingId ORDER BY s.id, i.id")
    List<Object[]> findDragPeerMetadataRows(@Param("scheduleId") Long scheduleId, @Param("movingId") Long movingId);

    // HC01 and HC03 need the exact individual rows and MSSV; full names are only used in
    // conflict descriptions. Load those names in one batch only if a collision occurs.
    @Query("SELECT new com.ess.modules.schedule.dto.DragPeerRegistrationRow(r.examSession.id, r.id, r.mssv) "
            + "FROM StudentRegistration r WHERE r.examSession.id IN :peerIds")
    List<DragPeerRegistrationRow> findDragPeerRegistrationRows(@Param("peerIds") Collection<Long> peerIds);

    @Query("SELECT r.id, r.fullName FROM StudentRegistration r WHERE r.id IN :registrationIds")
    List<Object[]> findDragConflictNames(@Param("registrationIds") Collection<Long> registrationIds);

    // Matrix read only: prefetch metadata without loading any registration collections.
    // The caller keeps the original findByExamScheduleId ordering.
    @Query("SELECT DISTINCT s FROM ExamSession s LEFT JOIN FETCH s.room LEFT JOIN FETCH s.subject "
            + "LEFT JOIN FETCH s.invigilators i WHERE s.examSchedule.id = :scheduleId ORDER BY s.id, i.id")
    List<ExamSession> fetchMatrixMetadata(@Param("scheduleId") Long scheduleId);

    // COUNT(r), not DISTINCT MSSV: identical to the size of the old registration collection.
    @Query("SELECT r.examSession.id, COUNT(r) FROM StudentRegistration r "
            + "WHERE r.examSession.id IN :sessionIds GROUP BY r.examSession.id")
    List<Object[]> countMatrixRegistrations(@Param("sessionIds") Collection<Long> sessionIds);

    long countByExamScheduleId(Long examScheduleId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM ExamSession s WHERE s.id = :id")
    Optional<ExamSession> findByIdForUpdate(@Param("id") Long id);

    @Query("SELECT s.examSchedule.id FROM ExamSession s WHERE s.id = :sessionId")
    Optional<Long> findScheduleIdBySessionId(@Param("sessionId") Long sessionId);

    @Query("SELECT DISTINCT s FROM ExamSession s WHERE UPPER(s.examSchedule.status) = 'PUBLISHED' AND s.examDate BETWEEN :startDate AND :endDate ORDER BY s.examDate ASC, s.timeSlot ASC")
    List<ExamSession> findPublishedSessionsBetweenDates(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);
}
