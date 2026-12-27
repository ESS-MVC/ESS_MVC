package com.ess.mvc.timeblock;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService.Target;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TimeBlockScopeSelectionTest {
    @Test void preservesTypedTargetAndExactBigint() {
        var chosen=TimeBlockMvcController.selection("FACULTY:9007199254740993",null,null);
        assertEquals(Target.FACULTY,chosen.target());
        assertEquals(9007199254740993L,chosen.id());
        assertNull(TimeBlockMvcController.selection("SYSTEM",null,null).id());
        assertEquals(Target.ROOM,TimeBlockMvcController.selection("ROOM:17",null,null).target());
        assertEquals(Target.LECTURER,TimeBlockMvcController.selection(null,Target.LECTURER,17L).target());
    }
    @Test void historyRowUsesTypedCatalogLabelAndPreservesUnknownFallback() {
        var room=mock(ScheduleTimeBlock.class);when(room.getId()).thenReturn(6L);when(room.getRoomId()).thenReturn(3L);
        var faculty=mock(ScheduleTimeBlock.class);when(faculty.getId()).thenReturn(7L);when(faculty.getFacultyId()).thenReturn(3L);
        var unknown=mock(ScheduleTimeBlock.class);when(unknown.getId()).thenReturn(8L);when(unknown.getInvigilatorId()).thenReturn(3L);
        var system=mock(ScheduleTimeBlock.class);when(system.getId()).thenReturn(9L);
        when(room.getFacultyId()).thenReturn((Long)null);when(room.getInvigilatorId()).thenReturn((Long)null);
        when(faculty.getRoomId()).thenReturn((Long)null);when(faculty.getInvigilatorId()).thenReturn((Long)null);
        when(unknown.getFacultyId()).thenReturn((Long)null);when(unknown.getRoomId()).thenReturn((Long)null);
        when(system.getFacultyId()).thenReturn((Long)null);when(system.getRoomId()).thenReturn((Long)null);
        when(system.getInvigilatorId()).thenReturn((Long)null);
        var rows=TimeBlockMvcController.historyViews(List.of(room,faculty,unknown,system),
                Map.of("ROOM:3","Phòng - 4T.201","FACULTY:3","Khoa - CNTT","SYSTEM","Toàn hệ thống"));
        assertEquals(List.of(6L,7L,8L,9L),rows.stream().map(r->r.block().getId()).toList());
        assertEquals(List.of("Phòng - 4T.201","Khoa - CNTT","LECTURER:3","Toàn hệ thống"),
                rows.stream().map(TimeBlockMvcController.BlockView::scopeLabel).toList());
    }
    @Test void rejectsTamperedAndAmbiguousScope() {
        for(String raw:new String[]{"ROOM:0","LECTURER:9223372036854775808","SYSTEM:1","INVALID:3","ROOM:1:2","FACULTY:1.2"})
            assertThrows(BusinessException.class,()->TimeBlockMvcController.selection(raw,null,null));
        assertThrows(BusinessException.class,()->TimeBlockMvcController.selection("ROOM:5",Target.FACULTY,5L));
    }
}
