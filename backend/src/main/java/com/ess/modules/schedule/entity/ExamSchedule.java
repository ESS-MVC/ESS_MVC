package com.ess.modules.schedule.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "exam_schedules")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ExamSchedule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "academic_term", nullable = false, length = 50)
    private String academicTerm;

    @Column(name = "status", nullable = false, length = 50)
    private String status;

    @Column(name = "fitness_score", nullable = false)
    private double fitnessScore;

    @Column(name = "is_locked", nullable = false)
    private boolean isLocked;

    @Column(name = "start_date")
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Column(name = "approved_by", length = 100)
    private String approvedBy;

    @Column(name = "approved_at")
    private LocalDateTime approvedAt;

    @Column(name = "organizing_faculty_id")
    private Long organizingFacultyId;

    @Column(name = "policy_version", nullable = false, columnDefinition = "INT UNSIGNED")
    @Builder.Default
    private int policyVersion = 1;

    @Column(name = "requested_subject_codes", columnDefinition = "TEXT")
    private String requestedSubjectCodes;

    @OneToMany(mappedBy = "examSchedule", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<ExamSession> examSessions = new ArrayList<>();
}
