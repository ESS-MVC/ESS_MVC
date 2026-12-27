package com.ess.modules.solver.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "solver_jobs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SolverJob {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_id", nullable = false, unique = true, length = 64)
    private String jobId;

    @Column(name = "academic_term", nullable = false, length = 50)
    private String academicTerm;

    @Column(name = "status", nullable = false, length = 30)
    @Builder.Default
    private String status = "PROCESSING";

    @Column(name = "progress_percent", nullable = false)
    @Builder.Default
    private int progressPercent = 0;

    @Column(name = "fitness_score", nullable = false)
    @Builder.Default
    private double fitnessScore = 0.0;

    @Column(name = "hard_violations", nullable = false)
    @Builder.Default
    private int hardViolations = 0;

    @Column(name = "soft_penalties", nullable = false)
    @Builder.Default
    private double softPenalties = 0.0;

    @Column(name = "execution_time_millis", nullable = false)
    @Builder.Default
    private long executionTimeMillis = 0L;

    @Column(name = "schedule_id")
    private Long scheduleId;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "started_at", updatable = false)
    private LocalDateTime startedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        this.startedAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}

