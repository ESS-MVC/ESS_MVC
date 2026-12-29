package com.ess.modules.lecturer.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Ca ban da khai bao cua giang vien (bang lecturer_busy_times). */
@Entity
@Table(name = "lecturer_busy_times",
        uniqueConstraints = @UniqueConstraint(name = "uk_busy_teacher_date_slot",
                columnNames = {"teacher_id", "busy_date", "busy_slot"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LecturerBusyTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "teacher_id", nullable = false)
    private Long teacherId;

    @Column(name = "busy_date", nullable = false)
    private LocalDate busyDate;

    @Column(name = "busy_slot", nullable = false)
    private int busySlot;

    @Column(name = "reason", length = 255)
    private String reason;

    // V7 supplies the value; never include a client timestamp in an INSERT or UPDATE.
    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private LocalDateTime createdAt;
}
