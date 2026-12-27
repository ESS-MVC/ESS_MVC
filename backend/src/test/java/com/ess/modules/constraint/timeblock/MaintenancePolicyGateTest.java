package com.ess.modules.constraint.timeblock;

import com.ess.common.exception.BusinessException;
import com.ess.modules.admin.service.AuditLogService;
import com.ess.modules.admin.service.SystemAdminService;
import com.ess.modules.constraint.service.ExamTimeframeService;
import com.ess.modules.lecturer.repository.FacultyRepository;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MaintenancePolicyGateTest {
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final SystemAdminService admin=mock(SystemAdminService.class);
    private final ScheduleTimeBlockService gate=new ScheduleTimeBlockService(mock(ScheduleTimeBlockRepository.class),
        mock(FacultyRepository.class),mock(InvigilatorRepository.class),mock(RoomRepository.class),
        mock(ExamTimeframeService.class),mock(AuditLogService.class),mock(LifecycleSuccessAuditWriter.class),jdbc);

    @BeforeEach void setup(){
        TransactionSynchronizationManager.setActualTransactionActive(true);
        ReflectionTestUtils.setField(gate,"systemAdmin",admin);
        when(jdbc.queryForList(anyString(),eq(Long.class),eq("ROLE_EXAM_OFFICER"))).thenReturn(List.of(1L));
    }
    @AfterEach void finish(){TransactionSynchronizationManager.clear();}

    @Test void newMutationRejectedDuringMaintenanceBeforeWaiting(){
        when(admin.isMaintenanceMode()).thenReturn(true);
        var error=assertThrows(BusinessException.class,gate::lockForMutation);
        assertEquals(503,error.getCode());
        verifyNoInteractions(jdbc);
    }

    @Test void queuedMutationRejectedIfMaintenanceStartsWhileWaiting(){
        when(admin.isMaintenanceMode()).thenReturn(false,true);
        var error=assertThrows(BusinessException.class,gate::lockForMutation);
        assertEquals(503,error.getCode());
        var order=inOrder(admin,jdbc);
        order.verify(admin).isMaintenanceMode();
        order.verify(jdbc).queryForList(anyString(),eq(Long.class),eq("ROLE_EXAM_OFFICER"));
        order.verify(admin).isMaintenanceMode();
    }

    @Test void restoreDrainUsesSameAnchorOnlyWhenRestoreInProgress(){
        when(admin.isRestoreInProgress()).thenReturn(false);
        assertThrows(BusinessException.class,gate::drainForRestore);
        verifyNoInteractions(jdbc);
        when(admin.isRestoreInProgress()).thenReturn(true);
        assertDoesNotThrow(gate::drainForRestore);
        verify(jdbc).queryForList(anyString(),eq(Long.class),eq("ROLE_EXAM_OFFICER"));
    }
}
