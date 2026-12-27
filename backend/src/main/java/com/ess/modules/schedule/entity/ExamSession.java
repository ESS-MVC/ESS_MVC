package com.ess.modules.schedule.entity;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "exam_sessions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ExamSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "exam_date", nullable = false)
    private LocalDate examDate;

    @Column(name = "time_slot", nullable = false)
    private int timeSlot;

    @Column(name = "duration_minutes", nullable = false)
    private int durationMinutes;

    @Column(name = "status", length = 30)
    @Builder.Default
    private String status = "SCHEDULED";

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "exam_schedule_id", nullable = false)
    private ExamSchedule examSchedule;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "room_id", nullable = false)
    private Room room;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "subject_id", nullable = false)
    private Subject subject;

    @Column(name = "course_section_id")
    private Long courseSectionId;

    @Column(name = "direct_teacher_id_snapshot")
    private Long directTeacherIdSnapshot;

    @Column(name = "responsible_department_id_snapshot")
    private Long responsibleDepartmentIdSnapshot;

    @Column(name = "teaching_revision_snapshot", columnDefinition = "INT UNSIGNED")
    private Long teachingRevisionSnapshot;

    @Column(name = "organizing_faculty_id_snapshot")
    private Long organizingFacultyIdSnapshot;

    @ManyToMany
    @JoinTable(
        name = "session_invigilators",
        joinColumns = @JoinColumn(name = "session_id"),
        inverseJoinColumns = @JoinColumn(name = "invigilator_id")
    )
    @Builder.Default
    private List<Invigilator> invigilators = new ArrayList<>();

    @OneToMany(mappedBy = "examSession", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<StudentRegistration> registrations = new ArrayList<>();
}
