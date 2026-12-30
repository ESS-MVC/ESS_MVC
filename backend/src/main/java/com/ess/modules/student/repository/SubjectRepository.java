package com.ess.modules.student.repository;


import com.ess.modules.student.entity.Subject;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface SubjectRepository extends JpaRepository<Subject, Long> {
    Optional<Subject> findBySubjectCode(String subjectCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Subject s WHERE s.id = :id")
    Optional<Subject> findByIdForUpdate(@Param("id") Long id);

    @Query("""
            SELECT s FROM Subject s
            WHERE (:faculty IS NULL OR LOWER(s.faculty) LIKE LOWER(CONCAT('%', :faculty, '%')))
              AND (:examFormat IS NULL OR UPPER(s.examFormat) = UPPER(:examFormat))
            """)
    Page<Subject> search(@Param("faculty") String faculty,
                         @Param("examFormat") String examFormat,
                         Pageable pageable);

    @Query("""
            SELECT s FROM Subject s
            WHERE (:faculty IS NULL OR LOWER(s.faculty) LIKE LOWER(CONCAT('%', :faculty, '%')))
              AND (:examFormat IS NULL OR UPPER(s.examFormat) = UPPER(:examFormat))
              AND (LOWER(s.subjectCode) LIKE LOWER(:pattern) ESCAPE '!'
                   OR LOWER(s.subjectName) LIKE LOWER(:pattern) ESCAPE '!')
            """)
    Page<Subject> searchWithKeyword(@Param("faculty") String faculty,
                                    @Param("examFormat") String examFormat,
                                    @Param("pattern") String pattern,
                                    Pageable pageable);
}
