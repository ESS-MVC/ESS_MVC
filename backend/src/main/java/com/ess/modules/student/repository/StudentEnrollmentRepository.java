package com.ess.modules.student.repository;

import com.ess.common.enums.EnrollmentType;
import com.ess.modules.student.entity.StudentEnrollment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface StudentEnrollmentRepository extends JpaRepository<StudentEnrollment, Long> {

    List<StudentEnrollment> findByStudentCode(String studentCode);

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
