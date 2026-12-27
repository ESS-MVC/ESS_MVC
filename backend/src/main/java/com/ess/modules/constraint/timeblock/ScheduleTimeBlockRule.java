package com.ess.modules.constraint.timeblock;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Objects;

/** An immutable active-rule projection. Caller supplies the actual occupied interval, including configured buffer. */
public record ScheduleTimeBlockRule(Long id, Long facultyId, Long roomId, Long invigilatorId,
                                    LocalDateTime startsAt, LocalDateTime endsAt, String reason) {
    public ScheduleTimeBlockRule {
        requireInterval(startsAt, endsAt);
        if (targetCount(facultyId, roomId, invigilatorId) > 1) throw new IllegalArgumentException("Multiple time block targets");
    }

    public boolean matches(LocalDateTime start, LocalDateTime end, Long examFacultyId, Long examRoomId,
                           Collection<Long> invigilatorIds) {
        requireInterval(start,end);
        if (!startsAt.isBefore(end) || !start.isBefore(endsAt)) return false;
        if (facultyId != null) return Objects.equals(facultyId, examFacultyId);
        if (roomId != null) return Objects.equals(roomId, examRoomId);
        if (invigilatorId != null) return invigilatorIds != null && invigilatorIds.contains(invigilatorId);
        return true;
    }
    static int targetCount(Long f,Long r,Long i) { return (f==null?0:1)+(r==null?0:1)+(i==null?0:1); }
    static void requireInterval(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null || !start.isBefore(end) || start.getYear()<1000 || end.getYear()>9999
                || start.getNano()%1000!=0 || end.getNano()%1000!=0)
            throw new IllegalArgumentException("Invalid [start, end) interval");
    }
}
