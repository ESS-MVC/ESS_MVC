package com.ess.modules.constraint.timeblock;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.admin.service.AuditLogService;
import com.ess.modules.constraint.service.ExamTimeframeService;
import com.ess.modules.lecturer.repository.FacultyRepository;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScheduleTimeBlockServiceTest {
    private final ScheduleTimeBlockRepository blocks=mock(ScheduleTimeBlockRepository.class);
    private final FacultyRepository faculties=mock(FacultyRepository.class);
    private final RoomRepository rooms=mock(RoomRepository.class);
    private final InvigilatorRepository teachers=mock(InvigilatorRepository.class);
    private final AuditLogService auditContext=mock(AuditLogService.class);
    private final LifecycleSuccessAuditWriter audit=mock(LifecycleSuccessAuditWriter.class);
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final ScheduleTimeBlockService service=new ScheduleTimeBlockService(blocks,faculties,teachers,rooms,
            mock(ExamTimeframeService.class),auditContext,audit,jdbc);
    private final LocalDate date=LocalDate.of(2027,1,6);
    @BeforeEach void tx(){
        TransactionSynchronizationManager.setActualTransactionActive(true);
        when(jdbc.queryForList(anyString(),eq(Long.class),eq("ROLE_EXAM_OFFICER"))).thenReturn(List.of(2L));
        when(auditContext.resolveCurrentUserId()).thenReturn(5L);
    }
    @AfterEach void finish(){TransactionSynchronizationManager.clear();}
    @Test void rejectsUnknownTargetsOrInvalidTargetCombinationBeforeWrite(){
        assertThrows(ResourceNotFoundException.class,()->service.create(ScheduleTimeBlockService.Target.FACULTY,99L,
                "DAY",date,null,null,null,"Reason"));
        assertThrows(BusinessException.class,()->service.create(ScheduleTimeBlockService.Target.SYSTEM,99L,
                "DAY",date,null,null,null,"Reason"));
        verify(blocks,never()).saveAndFlush(any());
        verifyNoInteractions(audit);
    }
    @Test void clearsOnlySelectedBlockAndAuditsReason(){
        var first=new ScheduleTimeBlock(null,8L,null,date.atStartOfDay(),date.plusDays(1).atStartOfDay(),
                "First",5L,LocalDateTime.now().minusDays(1));
        var second=new ScheduleTimeBlock(null,8L,null,date.atStartOfDay(),date.plusDays(1).atStartOfDay(),
                "Second",5L,LocalDateTime.now().minusDays(1));
        ReflectionTestUtils.setField(first,"id",10L);
        ReflectionTestUtils.setField(second,"id",11L);
        when(blocks.findForUpdate(10L)).thenReturn(Optional.of(first));
        service.clear(10L,"Repair finished");
        assertFalse(first.isActive());assertTrue(second.isActive());
        verify(blocks).saveAndFlush(first);
        verify(blocks,never()).saveAndFlush(second);
        verify(audit).recordDiff(eq("CLEAR_TIME_BLOCK"),eq("schedule_time_blocks:10"),any(),
                argThat(value->value instanceof Map<?,?> m && "Repair finished".equals(m.get("clearReason"))));
        assertThrows(BusinessException.class,()->service.clear(10L,"Repeat"));
    }
    @Test void refusesGuardWithoutWritableTransaction(){
        TransactionSynchronizationManager.clear();
        assertThrows(IllegalStateException.class,service::lockForMutation);
    }
}
