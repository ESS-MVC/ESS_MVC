package com.ess.modules.student.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.DynamicUpdate;

@Entity
// An edit of other fields must not write a stale responsible department from its snapshot.
@DynamicUpdate
@Table(name = "subjects")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Subject {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "subject_code", nullable = false, unique = true, length = 50)
    private String subjectCode;

    @Column(name = "subject_name", nullable = false, length = 255)
    private String subjectName;

    @Column(name = "faculty", nullable = false, length = 150)
    @Builder.Default
    private String faculty = "Chung";

    @Column(name = "exam_format", nullable = false, length = 30)
    @Builder.Default
    private String examFormat = "THEORY";

    // Explicit DRAWING is a strict room requirement, not a new exam format.
    @Column(name = "special_room_requirement", nullable = false, length = 30)
    @Builder.Default
    private String specialRoomRequirement = "NONE";

    @Column(name = "is_general", nullable = false)
    private boolean isGeneral;

    @Column(name = "default_duration", nullable = false)
    @Builder.Default
    private int defaultDuration = 90;

    @Column(name = "expected_students", nullable = false)
    @Builder.Default
    private int expectedStudents = 0;

    @Column(name = "responsible_department_id")
    private Long responsibleDepartmentId;

    @Column(name = "target_week")
    private Integer targetWeek;
}
