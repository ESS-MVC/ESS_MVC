package com.ess.modules.schedule.repository;


import com.ess.modules.schedule.entity.ExamSchedule;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ExamScheduleRepository extends JpaRepository<ExamSchedule, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM ExamSchedule s WHERE s.id = :id")
    Optional<ExamSchedule> findByIdForUpdate(@Param("id") Long id);

    @Query(value = "SELECT status, is_locked FROM exam_schedules WHERE id = :id FOR UPDATE", nativeQuery = true)
    List<Object[]> lockAndFetchScheduleState(@Param("id") Long id);

    interface PublicationTermKey {
        Long getId();
        String getAcademicTerm();
    }

    interface PublicationState extends PublicationTermKey {
        String getStatus();
        Number getLockedFlag();
    }

    // Official-selection only, at REPEATABLE READ (or stronger). A clustered-index
    // scan in PK order locks existing rows and their gaps, including the upper gap.
    // A term-index equality lookup cannot cover the Java-normalized term aliases.
    @Query(value = """
            SELECT id AS id, academic_term AS academicTerm
            FROM exam_schedules FORCE INDEX (PRIMARY)
            ORDER BY id FOR UPDATE
            """, nativeQuery = true)
    List<PublicationTermKey> lockOfficialSelectionTermKeyspace();

    @Query("SELECT s.id AS id, s.academicTerm AS academicTerm FROM ExamSchedule s")
    List<PublicationTermKey> findPublicationTermKeys();

    @Query(value = "SELECT id AS id, academic_term AS academicTerm, status AS status, CASE WHEN is_locked = 1 THEN 1 ELSE 0 END AS lockedFlag "
            + "FROM exam_schedules WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<PublicationState> lockPublicationState(@Param("id") Long id);


    // Keep the original database collation/equality for deciding which siblings selection archives.
    @Query(value = """
            SELECT sibling.id FROM exam_schedules chosen JOIN exam_schedules sibling
              ON sibling.academic_term = chosen.academic_term
            WHERE chosen.id = :id ORDER BY sibling.id FOR UPDATE
            """, nativeQuery = true)
    List<Long> findOfficialSelectionTermIds(@Param("id") Long id);

    @Modifying
    @Query("UPDATE ExamSchedule s SET s.status = 'ARCHIVED' WHERE s.id = :id "
            + "AND UPPER(s.status) = 'DRAFT' AND s.isLocked = false")
    int archiveByOfficialSelection(@Param("id") Long id);

    Optional<ExamSchedule> findByAcademicTerm(String term);

    List<ExamSchedule> findAllByAcademicTerm(String academicTerm);
}
