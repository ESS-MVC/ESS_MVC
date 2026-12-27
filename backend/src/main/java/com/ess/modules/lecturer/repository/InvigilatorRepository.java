package com.ess.modules.lecturer.repository;

import com.ess.modules.lecturer.entity.Invigilator;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface InvigilatorRepository extends JpaRepository<Invigilator, Long>, JpaSpecificationExecutor<Invigilator> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Invigilator i WHERE i.id = :id")
    Optional<Invigilator> findByIdForUpdate(@Param("id") Long id);

    Optional<Invigilator> findByTeacherCode(String teacherCode);

    Optional<Invigilator> findByEmail(String email);

    boolean existsByTeacherCode(String teacherCode);

    List<Invigilator> findByDepartmentIdAndIsActiveTrue(Long departmentId);

    @Query("SELECT i FROM Invigilator i WHERE (:facultyId IS NULL OR i.facultyId = :facultyId) AND i.maxDutySlots >= :slot")
    List<Invigilator> findAvailableInvigilators(@Param("facultyId") Long facultyId, @Param("slot") int slot);
}
