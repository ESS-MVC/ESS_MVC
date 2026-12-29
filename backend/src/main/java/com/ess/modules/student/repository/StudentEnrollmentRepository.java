package com.ess.modules.student.repository;

import com.ess.common.enums.EnrollmentType;
import com.ess.modules.student.entity.StudentEnrollment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface StudentEnrollmentRepository extends JpaRepository<StudentEnrollment, Long> {

    List<StudentEnrollment> findByStudentCode(String studentCode);

    // Select the relation's ID as well: absent Student and a null Student field differ.
    @Query("""
            SELECT e.id, e.studentCode, e.subjectCode, e.subjectName, e.semesterId,
                   e.courseClassCode, e.subjectFaculty, e.enrollmentType, e.flagReason,
                   s.id, s.fullName, s.middleName, s.firstName, s.className, s.faculty, s.cohortYear
            FROM StudentEnrollment e
            LEFT JOIN e.student s
            ORDER BY e.id
            """)
    List<Object[]> findManagementRows();

    List<StudentEnrollment> findBySemesterId(String semesterId);

    List<StudentEnrollment> findBySemesterIdAndEnrollmentTypeNot(String semesterId, EnrollmentType type);

    Page<StudentEnrollment> findBySemesterId(String semesterId, Pageable pageable);

    Page<StudentEnrollment> findBySemesterIdAndEnrollmentType(String semesterId, EnrollmentType type, Pageable pageable);

    Page<StudentEnrollment> findBySemesterIdAndEnrollmentTypeNot(String semesterId, EnrollmentType type, Pageable pageable);

    List<StudentEnrollment> findBySemesterIdAndStudentCodeIn(String semesterId, Collection<String> studentCodes);

    long countBySemesterId(String semesterId);

    long countBySemesterIdAndEnrollmentType(String semesterId, EnrollmentType type);

    long countBySemesterIdAndIsManuallyOverriddenTrue(String semesterId);
}
