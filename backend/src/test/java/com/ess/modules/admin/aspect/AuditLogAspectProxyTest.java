package com.ess.modules.admin.aspect;

import com.ess.modules.admin.dto.AuditDiffPayload;
import com.ess.modules.admin.repository.AuditLogRepository;
import com.ess.modules.admin.service.AuditLogService;
import com.ess.modules.admin.service.SystemAdminService;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.dto.DragDropDTO;
import com.ess.modules.schedule.dto.DragDropResultDTO;
import com.ess.modules.schedule.dto.MatrixSessionDTO;
import com.ess.modules.schedule.dto.SelectOfficialResultDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.mapper.ScheduleMatrixMapper;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.service.ExamScheduleService;
import com.ess.modules.schedule.service.ExamScheduleServiceImpl;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import com.ess.modules.schedule.service.ScheduleComparisonService;
import com.ess.modules.schedule.service.ScheduleComparisonServiceImpl;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.room.repository.RoomRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("[ESS-51][P2] AuditLogAspect Real Spring AOP Proxy & Durable Retry Tests")
class AuditLogAspectProxyTest {

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private AuditLogRepository auditEntries;

    @Mock
    private ExamSessionRepository examSessionRepository;

    @Mock
    private ExamScheduleRepository examScheduleRepository;

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private HardConstraintValidator hardConstraintValidator;

    @Mock
    private ScheduleMatrixMapper matrixMapper;

    @Test
    @DisplayName("Real service proxy records one DRAG_DROP_MOVE through the transaction writer, with no duplicate advice")
    void springProxy_InterceptsMoveSession_RecordsDragDropMoveAudit() {
        AuditLogAspect aspect = new AuditLogAspect(auditLogService);
        ExamScheduleServiceImpl target = new ExamScheduleServiceImpl(
                examScheduleRepository, examSessionRepository, roomRepository, hardConstraintValidator, matrixMapper
        );
        target.setMutationAuditWriter(new LifecycleSuccessAuditWriter(auditEntries, auditLogService));
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(aspect);
        ExamScheduleService proxy = factory.getProxy();

        ExamSchedule schedule = ExamSchedule.builder().id(1L).status("DRAFT").isLocked(false).build();
        Room oldRoom = Room.builder().id(1L).roomCode("A101").capacity(40).build();
        Room newRoom = Room.builder().id(2L).roomCode("B201").capacity(40).build();
        ExamSession session = ExamSession.builder()
                .id(501L).examSchedule(schedule).examDate(LocalDate.of(2026, 12, 16)).timeSlot(1).room(oldRoom).build();

        when(examSessionRepository.findById(501L)).thenReturn(Optional.of(session));
        when(roomRepository.findById(2L)).thenReturn(Optional.of(newRoom));
        when(examSessionRepository.findByExamScheduleId(1L)).thenReturn(List.of(session));
        when(hardConstraintValidator.validateDragDrop(any(), any(), anyInt(), any(), anyList())).thenReturn(List.of());
        when(examSessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(matrixMapper.toMatrixSession(any())).thenReturn(MatrixSessionDTO.builder()
                .sessionId(501L).examDate(LocalDate.of(2026, 12, 17)).timeSlot(2).roomId(2L).roomCode("B201").build());

        DragDropDTO req = new DragDropDTO();
        req.setSessionId(501L);
        req.setTargetDate(LocalDate.of(2026, 12, 17));
        req.setTargetTimeSlot(2);
        req.setTargetRoomId(2L);

        var before = Map.of("examDate", "2026-12-16", "timeSlot", 1, "roomId", 1L, "roomCode", "A101");
        var after = Map.of("examDate", "2026-12-17", "timeSlot", 2, "roomId", 2L, "roomCode", "B201");
        String beforeJson = "{\"roomCode\":\"A101\"}";
        String afterJson = "{\"roomCode\":\"B201\"}";
        when(auditLogService.buildDiffJson(before, after)).thenReturn(new AuditDiffPayload(beforeJson, afterJson));
        when(auditLogService.resolveCurrentUserId()).thenReturn(17L);

        DragDropResultDTO result = proxy.moveSession(req);
        DragDropResultDTO replay = proxy.moveSession(req);

        assertTrue(result.isMoved());
        assertTrue(replay.isMoved());
        assertEquals(2L, replay.getSession().getRoomId());
        verify(examSessionRepository, times(1)).save(session);
        verify(auditLogService, times(1)).buildDiffJson(before, after);
        verify(auditEntries, times(1)).save(argThat(entry -> "DRAG_DROP_MOVE".equals(entry.getAction())
                && "ExamSession#501".equals(entry.getTargetEntity())
                && Long.valueOf(17L).equals(entry.getUserId())
                && beforeJson.equals(entry.getBeforeStateJson())
                && afterJson.equals(entry.getAfterStateJson())));
        verify(auditLogService, never()).recordDiffAudit(eq("DRAG_DROP_MOVE"), any(), any(), any());
        verify(auditLogService, never()).recordAuditEntry(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Real service proxy records one official-selection audit through the transaction writer, without an outer audit")
    void springProxy_InterceptsSelectOfficialSchedule_RecordsSelectOfficialAction() {
        AuditLogAspect aspect = new AuditLogAspect(auditLogService);
        var writer = new LifecycleSuccessAuditWriter(auditEntries, auditLogService);
        var target = new ScheduleComparisonServiceImpl(examScheduleRepository, examSessionRepository, writer);
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(aspect);
        ScheduleComparisonService proxy = factory.getProxy();

        String term = "SYNTHETIC 2027";
        var draft1 = lockedSchedule(10L, term);
        var draft2 = lockedSchedule(11L, term);
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(draft1, draft2));
        when(examScheduleRepository.findOfficialSelectionTermIds(10L)).thenReturn(List.of(10L, 11L));
        when(examScheduleRepository.lockPublicationState(10L)).thenReturn(Optional.of(draft1));
        when(examScheduleRepository.lockPublicationState(11L)).thenReturn(Optional.of(draft2));
        when(examScheduleRepository.archiveByOfficialSelection(11L)).thenReturn(1);
        var after = Map.of("officialScheduleId", 10L, "academicTerm", term, "status", "DRAFT",
                "archivedScheduleIds", List.of(11L));
        String afterJson = "{\"officialScheduleId\":10,\"academicTerm\":\"SYNTHETIC 2027\","
                + "\"status\":\"DRAFT\",\"archivedScheduleIds\":[11]}";
        when(auditLogService.buildDiffJson(null, after)).thenReturn(new AuditDiffPayload(null, afterJson));
        when(auditLogService.resolveCurrentUserId()).thenReturn(17L);

        // This AspectJ-only test intentionally has no Spring transaction interceptor.
        var oldIsolation = org.springframework.transaction.support.TransactionSynchronizationManager
                .getCurrentTransactionIsolationLevel();
        SelectOfficialResultDTO result;
        org.springframework.transaction.support.TransactionSynchronizationManager
                .setCurrentTransactionIsolationLevel(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
        try {
            result = proxy.selectOfficialSchedule(10L);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager
                    .setCurrentTransactionIsolationLevel(oldIsolation);
        }

        assertEquals(10L, result.getOfficialScheduleId());
        assertEquals(List.of(11L), result.getArchivedScheduleIds());
        verify(auditEntries).save(argThat(entry -> "SELECT_OFFICIAL_SCHEDULE".equals(entry.getAction())
                && "ExamSchedule#10".equals(entry.getTargetEntity())
                && Long.valueOf(17L).equals(entry.getUserId())
                && entry.getBeforeStateJson() == null && afterJson.equals(entry.getAfterStateJson())));
        verifyNoMoreInteractions(auditEntries);
        verify(auditLogService, never()).recordDiffAudit(any(), any(), any(), any());
        verify(auditLogService, never()).recordAuditEntry(any(), any(), any(), any(), any(), any());
    }

    private ExamScheduleRepository.PublicationState lockedSchedule(long id, String term) {
        return new ExamScheduleRepository.PublicationState() {
            public Long getId() { return id; }
            public String getAcademicTerm() { return term; }
            public String getStatus() { return "DRAFT"; }
            public Number getLockedFlag() { return 0; }
        };
    }

    @Test
    @DisplayName("Real Spring AOP proxy retries transient failure on setMaintenanceMode and succeeds without losing audit")
    void springProxy_WhenTransientAuditErrorOnMaintenanceMode_RetriesAndSucceeds() {
        AuditLogAspect aspect = new AuditLogAspect(auditLogService);
        SystemAdminService target = new SystemAdminService();
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(aspect);
        SystemAdminService proxy = factory.getProxy();

        when(auditLogService.recordDiffAudit(eq("MAINTENANCE_MODE"), eq("System#MaintenanceMode"), any(), any()))
                .thenThrow(new RuntimeException("Transient DB timeout #1"))
                .thenThrow(new RuntimeException("Transient DB timeout #2"))
                .thenReturn(null);

        proxy.setMaintenanceMode(true);

        assertTrue(proxy.isMaintenanceMode());
        verify(auditLogService, times(3)).recordDiffAudit(
                eq("MAINTENANCE_MODE"), eq("System#MaintenanceMode"), any(Map.class), any(Map.class));
        assertEquals(0, aspect.getPendingAuditCount(), "Succeeded on retry so queue must be empty");
    }

    @Test
    @DisplayName("Real Spring AOP proxy buffers persistent audit failure into durable queue and flushes once DB recovers")
    void springProxy_WhenPersistentAuditErrorOnMaintenanceMode_BuffersAndFlushesOnRecovery() {
        AuditLogAspect aspect = new AuditLogAspect(auditLogService);
        SystemAdminService target = new SystemAdminService();
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(aspect);
        SystemAdminService proxy = factory.getProxy();

        when(auditLogService.buildDiffJson(any(), any()))
                .thenReturn(new com.ess.modules.admin.dto.AuditDiffPayload(
                        "{\"maintenanceMode\":false}", "{\"maintenanceMode\":true}"));
        when(auditLogService.extractClientIp(any())).thenReturn("127.0.0.1");
        when(auditLogService.recordDiffAudit(eq("MAINTENANCE_MODE"), eq("System#MaintenanceMode"), any(), any()))
                .thenThrow(new RuntimeException("DB connection down"));

        proxy.setMaintenanceMode(true);

        assertTrue(proxy.isMaintenanceMode());
        assertEquals(1, aspect.getPendingAuditCount(),
                "Failed non-transactional audit must be buffered for recovery instead of silently dropped");

        int flushed = aspect.flushPendingAudits();

        assertEquals(1, flushed, "Pending audit must be persisted when DB recovers");
        assertEquals(0, aspect.getPendingAuditCount());
        verify(auditLogService).recordAuditEntry(
                anyLong(),
                eq("MAINTENANCE_MODE"),
                eq("System#MaintenanceMode"),
                eq("{\"maintenanceMode\":false}"),
                eq("{\"maintenanceMode\":true}"),
                eq("127.0.0.1")
        );
    }
}
