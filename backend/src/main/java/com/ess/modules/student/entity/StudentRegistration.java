package com.ess.modules.student.entity;

import com.ess.modules.schedule.entity.ExamSession;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;

@Entity
@Table(name = "student_registrations")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudentRegistration {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "mssv", nullable = false, length = 50)
    private String mssv;

    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;

    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Column(name = "class_group", length = 50)
    private String classGroup;

    @Column(name = "faculty", length = 100)
    private String faculty;

    @Column(name = "major", length = 100)
    private String major;

    @Column(name = "sbd", length = 50)
    private String sbd;

    @Column(name = "seat_number")
    private Integer seatNumber;

    @Column(name = "is_attended", nullable = false)
    @Builder.Default
    private boolean isAttended = false;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "exam_session_id", nullable = false)
    private ExamSession examSession;
}
