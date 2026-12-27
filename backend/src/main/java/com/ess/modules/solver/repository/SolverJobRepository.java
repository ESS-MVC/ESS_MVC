package com.ess.modules.solver.repository;

import com.ess.modules.solver.entity.SolverJob;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SolverJobRepository extends JpaRepository<SolverJob, Long> {
    Optional<SolverJob> findByJobId(String jobId);

    boolean existsByAcademicTermAndStatus(String academicTerm, String status);

    List<SolverJob> findByStatus(String status);
}
