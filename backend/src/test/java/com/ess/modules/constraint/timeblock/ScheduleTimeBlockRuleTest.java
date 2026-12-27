package com.ess.modules.constraint.timeblock;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.dto.ExamSlotConfigDTO;
import com.ess.modules.constraint.dto.ExamTimeframeConfigDTO;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ScheduleTimeBlockRuleTest {
    private final LocalDate date=LocalDate.of(2027,1,6);
    private LocalDateTime t(int hour,int min){return date.atTime(hour,min);}
    @Test void halfOpenBoundariesAndSystemScope(){
        var system=new ScheduleTimeBlockRule(1L,null,null,null,t(8,0),t(9,0),"Bảo trì");
        assertTrue(system.matches(t(7,45),t(8,15),7L,8L,List.of(9L)));
        assertFalse(system.matches(t(7,0),t(8,0),7L,8L,List.of(9L)));
        assertFalse(system.matches(t(9,0),t(10,0),7L,8L,List.of(9L)));
    }
    @Test void matchesOnlyActualTargetAndIndependentOverlappingRules(){
        var faculty=new ScheduleTimeBlockRule(1L,7L,null,null,t(8,0),t(10,0),"Khoa");
        var room=new ScheduleTimeBlockRule(2L,null,8L,null,t(8,0),t(10,0),"Phòng");
        var teacher=new ScheduleTimeBlockRule(3L,null,null,9L,t(8,0),t(10,0),"GV");
        assertFalse(faculty.matches(t(9,0),t(9,30),6L,8L,List.of(9L)));
        assertTrue(room.matches(t(9,0),t(9,30),6L,8L,List.of(9L)));
        assertTrue(teacher.matches(t(9,0),t(9,30),6L,8L,List.of(11L,9L)));
        assertFalse(teacher.matches(t(9,0),t(9,30),7L,8L,List.of(11L)));
        assertThrows(IllegalArgumentException.class,()->new ScheduleTimeBlockRule(4L,7L,8L,null,t(8,0),t(9,0),"Bad"));
    }
    @Test void derivesActualSlotAndIncludesBuffer(){
        var morning=slot(1,8,0,90,15,true);
        var second=slot(2,10,0,60,20,true);
        var disabled=slot(3,11,40,60,15,false);
        var after=slot(4,13,0,120,30,true);
        var config=ExamTimeframeConfigDTO.builder().slots(List.of(morning,second,disabled,after)).build();
        var one=TimeBlockInterval.choice("SLOT",date,1,null,null,config);
        assertEquals(t(8,0),one.start());assertEquals(t(9,45),one.end());
        var am=TimeBlockInterval.choice("MORNING",date,null,null,null,config);
        assertEquals(t(8,0),am.start());assertEquals(t(11,20),am.end());
        var pm=TimeBlockInterval.choice("AFTERNOON",date,null,null,null,config);
        assertEquals(t(13,0),pm.start());assertEquals(t(15,30),pm.end());
        assertThrows(BusinessException.class,()->TimeBlockInterval.choice("SLOT",date,3,null,null,config));
    }
    @Test void dayAndCustomRequireValidAbsoluteInterval(){
        var day=TimeBlockInterval.choice("DAY",date,null,null,null,null);
        assertEquals(date.atStartOfDay(),day.start());assertEquals(date.plusDays(1).atStartOfDay(),day.end());
        assertThrows(BusinessException.class,()->TimeBlockInterval.choice("CUSTOM",null,null,t(12,0),t(11,0),null));
        assertThrows(BusinessException.class,()->TimeBlockInterval.choice("SLOT",date,1,null,null,null));
    }
    private ExamSlotConfigDTO slot(int no,int h,int m,int duration,int buffer,boolean enabled) {
        return ExamSlotConfigDTO.builder().slotNumber(no).startTime(LocalTime.of(h,m)).durationMinutes(duration)
            .bufferMinutes(buffer).enabled(enabled).build();
    }
}
