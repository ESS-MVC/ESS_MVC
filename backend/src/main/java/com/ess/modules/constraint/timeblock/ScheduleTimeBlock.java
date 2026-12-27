package com.ess.modules.constraint.timeblock;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

@Entity
@Table(name = "schedule_time_blocks")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ScheduleTimeBlock {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY)
    private Long id;
    @Column(name="faculty_id")
    private Long facultyId;
    @Column(name="room_id")
    private Long roomId;
    @Column(name="invigilator_id")
    private Long invigilatorId;
    @Column(name="starts_at", nullable=false)
    private LocalDateTime startsAt;
    @Column(name="ends_at", nullable=false)
    private LocalDateTime endsAt;
    @Column(nullable=false, length=255)
    private String reason;
    @Column(name="created_by_user_id", nullable=false, updatable=false)
    private Long createdByUserId;
    @Column(name="created_at", nullable=false, updatable=false)
    private LocalDateTime createdAt;
    @Column(name="cleared_by_user_id")
    private Long clearedByUserId;
    @Column(name="cleared_at")
    private LocalDateTime clearedAt;

    ScheduleTimeBlock(Long facultyId, Long roomId, Long invigilatorId, LocalDateTime startsAt,
                      LocalDateTime endsAt, String reason, Long actor, LocalDateTime now) {
        this.facultyId=facultyId; this.roomId=roomId; this.invigilatorId=invigilatorId;
        this.startsAt=startsAt; this.endsAt=endsAt; this.reason=reason;
        this.createdByUserId=actor; this.createdAt=now;
    }
    void clear(Long actor, LocalDateTime now) {
        if (clearedAt != null) throw new IllegalStateException("Time block already cleared");
        if (now.isBefore(createdAt)) throw new IllegalStateException("Clear precedes creation");
        clearedByUserId=actor; clearedAt=now;
    }
    public boolean isActive() { return clearedAt == null; }
    public ScheduleTimeBlockRule rule() {
        return new ScheduleTimeBlockRule(id, facultyId, roomId, invigilatorId, startsAt, endsAt, reason);
    }
}
