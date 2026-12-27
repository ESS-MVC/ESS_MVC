package com.ess.modules.constraint.timeblock;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.dto.ExamSlotConfigDTO;
import com.ess.modules.constraint.dto.ExamTimeframeConfigDTO;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;

/** Converts UI choices to absolute intervals, not slot ordinals. Buffer is included in occupied slot interval. */
public record TimeBlockInterval(LocalDateTime start, LocalDateTime end) {
    public TimeBlockInterval {
        try { ScheduleTimeBlockRule.requireInterval(start,end); }
        catch (IllegalArgumentException ex) { throw new BusinessException("Khoảng khóa thời gian không hợp lệ."); }
    }

    public static TimeBlockInterval choice(String mode, LocalDate date, Integer slot,
            LocalDateTime from, LocalDateTime to, ExamTimeframeConfigDTO cfg) {
        if ("CUSTOM".equals(mode)) return new TimeBlockInterval(from, to);
        if (date == null || date.getYear() < 1000 || date.getYear() >= 9999)
            throw new BusinessException("Chọn ngày hợp lệ.");
        if ("DAY".equals(mode)) return new TimeBlockInterval(date.atStartOfDay(),date.plusDays(1).atStartOfDay());
        if (mode==null || !List.of("SLOT","MORNING","AFTERNOON").contains(mode) || cfg == null || cfg.getSlots()==null)
            throw new BusinessException("Chọn ca hoặc buổi theo khung giờ đã cấu hình.");
        var selected=cfg.getSlots().stream().filter(s->s!=null && s.isEnabled() && s.getStartTime()!=null)
            .filter(s->switch(mode) {
                case "SLOT" -> slot!=null && s.getSlotNumber()==slot;
                case "MORNING" -> s.getStartTime().isBefore(LocalTime.NOON);
                default -> !s.getStartTime().isBefore(LocalTime.NOON);
            }).toList();
        if (selected.isEmpty()) throw new BusinessException("Không có ca đang bật cho lựa chọn này.");
        var intervals=selected.stream().map(s -> occupied(date,s)).toList();
        return new TimeBlockInterval(intervals.stream().map(TimeBlockInterval::start)
                .min(Comparator.naturalOrder()).orElseThrow(), intervals.stream().map(TimeBlockInterval::end)
                .max(Comparator.naturalOrder()).orElseThrow());
    }

    public static TimeBlockInterval occupied(LocalDate date, ExamSlotConfigDTO slot) {
        if (date==null || slot==null || slot.getStartTime()==null || slot.getDurationMinutes()<=0 || slot.getBufferMinutes()<0)
            throw new BusinessException("Giờ ca thi, thời lượng hoặc khoảng đệm không hợp lệ.");
        LocalDateTime start=date.atTime(slot.getStartTime());
        return new TimeBlockInterval(start,start.plusMinutes((long)slot.getDurationMinutes()+slot.getBufferMinutes()));
    }
}
