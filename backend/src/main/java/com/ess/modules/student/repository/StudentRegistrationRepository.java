package com.ess.modules.student.repository;

import com.ess.modules.student.entity.StudentRegistration;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface StudentRegistrationRepository extends JpaRepository<StudentRegistration, Long> {

    List<StudentRegistration> findByMssv(String mssv);

    // Management list only: scalar fields avoid lazy roster/session hydration.
    // Keep all sources/terms for the service's global merge and classification.
    @Query("""
            SELECT r.id, r.mssv, r.fullName, r.classGroup, r.faculty, r.major,
                   sub.subjectCode, sub.subjectName, schedule.academicTerm, schedule.id,
                   schedule.status, r.sbd, r.seatNumber
            FROM StudentRegistration r
            LEFT JOIN r.examSession session
            LEFT JOIN session.subject sub
            LEFT JOIN session.examSchedule schedule
            ORDER BY r.id
            """)
    List<Object[]> findManagementRows();

    // Scalar locking current read: avoids stale managed registrations and loading peer rosters.
    @Query(value = "SELECT r.sbd FROM student_registrations r JOIN exam_sessions es ON es.id = r.exam_session_id " +
            "WHERE es.exam_schedule_id = :scheduleId AND es.id <> :excludeSessionId AND r.sbd IS NOT NULL FOR UPDATE",
            nativeQuery = true)
    List<String> findPeerSbdCodesByScheduleIdForUpdate(
            @Param("scheduleId") Long scheduleId,
            @Param("excludeSessionId") Long excludeSessionId
    );

    @EntityGraph(attributePaths = {
            "examSession.examSchedule",
            "examSession.room",
            "examSession.subject",
            "examSession.invigilators"
    })
    List<StudentRegistration> findWithInvigilatorsByMssv(String mssv);

    /**
     * Đếm sĩ số của nhiều ca thi trong một truy vấn, tránh tải toàn bộ danh sách đăng ký chỉ để đếm.
     * Mỗi phần tử trả về gồm [examSessionId, count].
     */
    @Query("SELECT r.examSession.id, COUNT(r) FROM StudentRegistration r " +
            "WHERE r.examSession.id IN :sessionIds GROUP BY r.examSession.id")
    List<Object[]> countByExamSessionIdIn(@Param("sessionIds") Collection<Long> sessionIds);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE StudentRegistration r SET r.examSession.id = :sessionId WHERE r.id = :regId")
    int reassignExamSession(@Param("regId") Long regId, @Param("sessionId") Long sessionId);

    @Modifying(clearAutomatically = false, flushAutomatically = true)
    @Query("UPDATE StudentRegistration r SET r.sbd = NULL WHERE r.examSession.id = :sessionId")
    int clearSbdsByExamSessionId(@Param("sessionId") Long sessionId);

    @Query("SELECT se.id, se.academicTerm, se.status FROM ExamSchedule se ORDER BY se.academicTerm DESC, se.id DESC")
    List<Object[]> findResourceWarningScopes();

    @Query("SELECT s.subject.id, COUNT(DISTINCT r.mssv) FROM StudentRegistration r "
            + "JOIN r.examSession s JOIN s.examSchedule se "
            + "WHERE s.subject.id IN :subjectIds AND se.id = :scheduleId "
            + "AND se.academicTerm = :academicTerm GROUP BY s.subject.id")
    List<Object[]> countRegistrationsBySubjectIdsInSchedule(@Param("subjectIds") Collection<Long> subjectIds,
            @Param("academicTerm") String academicTerm, @Param("scheduleId") Long scheduleId);
}
