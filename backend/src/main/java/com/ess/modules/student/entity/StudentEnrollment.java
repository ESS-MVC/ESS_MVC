package com.ess.modules.student.entity;

import com.ess.common.enums.EnrollmentType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "student_enrollments",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_enrollments_student_subject_semester",
                        columnNames = {"student_code", "subject_code", "semester_id"}
                )
        },
        indexes = {
                @Index(name = "idx_enrollments_semester_id", columnList = "semester_id"),
                @Index(name = "idx_enrollments_student_code", columnList = "student_code"),
                @Index(name = "idx_enrollments_type", columnList = "enrollment_type")
        }
)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StudentEnrollment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "student_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_student_enrollments_students")
    )
    private Student student;

    @Column(name = "student_code", nullable = false, length = 20)
    private String studentCode;

    @Column(name = "subject_code", nullable = false, length = 20)
    private String subjectCode;

    @Column(name = "subject_name", length = 150)
    private String subjectName;

    @Column(name = "subject_faculty", length = 100)
    private String subjectFaculty;

    @Column(name = "course_class_code", nullable = false, length = 50)
    private String courseClassCode;

    @Column(name = "semester_id", nullable = false, length = 20)
    private String semesterId;

    @Enumerated(EnumType.STRING)
    @Column(name = "enrollment_type", nullable = false, length = 20)
    @Builder.Default
    private EnrollmentType enrollmentType = EnrollmentType.REGULAR;

    @Column(name = "flag_reason")
    private String flagReason;

    @Column(name = "is_manually_overridden", nullable = false)
    @Builder.Default
    private Boolean isManuallyOverridden = false;

    @Column(name = "is_eligible", nullable = false)
    @Builder.Default
    private Boolean isEligible = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
        if (this.enrollmentType == null) {
            this.enrollmentType = EnrollmentType.REGULAR;
        }
        if (this.isManuallyOverridden == null) {
            this.isManuallyOverridden = false;
        }
        if (this.isEligible == null) {
            this.isEligible = true;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
