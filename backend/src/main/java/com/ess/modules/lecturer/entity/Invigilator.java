package com.ess.modules.lecturer.entity;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "invigilators")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Invigilator {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "teacher_code", nullable = false, unique = true, length = 50)
    private String teacherCode;

    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;

    @Column(name = "email", length = 150)
    private String email;

    @Column(name = "phone", length = 20)
    private String phone;

    @Column(name = "max_duty_slots", nullable = false)
    @Builder.Default
    private int maxDutySlots = 8;

    /** Khoa truc thuoc. */
    @Column(name = "faculty_id")
    private Long facultyId;

    /** Bo mon truc thuoc (V6). */
    @Column(name = "department_id")
    private Long departmentId;

    @Column(name = "is_active", nullable = false)
    @Builder.Default
    private boolean isActive = true;
}
