package com.ess.modules.constraint.repository;

import com.ess.modules.constraint.entity.ConstraintConfig;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ConstraintConfigRepository extends JpaRepository<ConstraintConfig, Long> {
    Optional<ConstraintConfig> findByConstraintCode(String constraintCode);

    List<ConstraintConfig> findByIsHardTrueOrderByConstraintCodeAsc();

    List<ConstraintConfig> findByIsHardFalseOrderByConstraintCodeAsc();
}
