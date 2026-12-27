package com.ess.modules.lecturer.repository;

import com.ess.modules.lecturer.entity.Faculty;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface FacultyRepository extends JpaRepository<Faculty, Long> {
    Optional<Faculty> findByCodeIgnoreCase(String code);
}
