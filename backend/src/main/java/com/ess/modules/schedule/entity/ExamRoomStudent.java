package com.ess.modules.schedule.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "exam_room_students")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ExamRoomStudent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "exam_session_id", nullable = false)
    private Long examSessionId;

    @Column(name = "exam_schedule_id")
    private Long examScheduleId;

    @Column(name = "student_id")
    private Long studentId;

    @Column(name = "mssv", nullable = false, length = 50)
    private String mssv;

    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;

    @Column(name = "class_group", length = 100)
    private String classGroup;

    @Column(name = "seat_number", nullable = false)
    private int seatNumber;

    @Column(name = "sbd_code", nullable = false, length = 50)
    private String sbdCode;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = LocalDateTime.now();
        }
    }
}

