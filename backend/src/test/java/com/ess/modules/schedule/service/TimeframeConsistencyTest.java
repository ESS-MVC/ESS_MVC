package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.TimeframePolicy;

import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import com.ess.modules.solver.optimizer.ScheduleOptimizationService;
import com.ess.modules.solver.validator.Conflict;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TimeframeConsistencyTest {

    private final TimeframePolicy policy = new TimeframePolicy();

    @Mock private ExamScheduleRepository examScheduleRepository;
    @Mock private ScheduleUnlockRequestRepository unlockRequestRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private ExamTimeframeConfigRepository timeframeConfigRepository;
    @Mock private PublicationNotificationOutbox emailNotificationService;

    private ExamTimeframeConfig sampleTimeframe() {
        return ExamTimeframeConfig.builder()
                .id(1L)
                .startDate(LocalDate.of(2026, 12, 21))
                .endDate(LocalDate.of(2027, 1, 3))
                .excludedDates(Set.of(LocalDate.of(2027, 1, 1)))
                .requiredSlots(12)
                .slots(List.of(
                        ExamSlotConfig.builder().slotNumber(1).label("Ca 1")
                                .startTime(LocalTime.of(7, 30)).durationMinutes(90).bufferMinutes(15).enabled(true).build(),
                        ExamSlotConfig.builder().slotNumber(2).label("Ca 2")
                                .startTime(LocalTime.of(9, 30)).durationMinutes(90).bufferMinutes(15).enabled(true).build(),
                        ExamSlotConfig.builder().slotNumber(3).label("Ca 3")
                                .startTime(LocalTime.of(13, 30)).durationMinutes(90).bufferMinutes(15).enabled(true).build(),
                        ExamSlotConfig.builder().slotNumber(4).label("Ca 4")
                                .startTime(LocalTime.of(15, 30)).durationMinutes(90).bufferMinutes(15).enabled(false).build()
                ))
                .build();
    }

    @Test
    @DisplayName("Phase 2.1: Kiểm tra ngày 01/12, ngày đầu/cuối, ngày nghỉ 01/01, ca tắt và thiếu thời gian đệm")
    void validateSlotCoversRangeBoundariesHolidaysDisabledSlotAndBuffer() {
        ExamTimeframeConfig cfg = sampleTimeframe();

        List<Conflict> outOfRange = policy.validateSlot(LocalDate.of(2026, 12, 1), 1, cfg);
        assertFalse(outOfRange.isEmpty());
        assertEquals("TIMEFRAME_OUT_OF_RANGE", outOfRange.getFirst().getConflictType());

        assertTrue(policy.validateSlot(LocalDate.of(2026, 12, 21), 1, cfg).isEmpty());
        assertTrue(policy.validateSlot(LocalDate.of(2027, 1, 3), 2, cfg).isEmpty());

        List<Conflict> holiday = policy.validateSlot(LocalDate.of(2027, 1, 1), 1, cfg);
        assertFalse(holiday.isEmpty());
        assertEquals("TIMEFRAME_EXCLUDED_DATE", holiday.getFirst().getConflictType());

        List<Conflict> disabled = policy.validateSlot(LocalDate.of(2026, 12, 22), 4, cfg);
        assertFalse(disabled.isEmpty());
        assertEquals("TIMEFRAME_SLOT_DISABLED", disabled.getFirst().getConflictType());

        ExamTimeframeConfig tightBuffer = ExamTimeframeConfig.builder()
                .startDate(LocalDate.of(2026, 12, 21))
                .endDate(LocalDate.of(2027, 1, 3))
                .slots(List.of(
                        ExamSlotConfig.builder().slotNumber(1).label("Ca 1")
                                .startTime(LocalTime.of(7, 30)).durationMinutes(90).bufferMinutes(30).enabled(true).build(),
                        ExamSlotConfig.builder().slotNumber(2).label("Ca 2")
                                .startTime(LocalTime.of(9, 10)).durationMinutes(90).bufferMinutes(15).enabled(true).build()
                ))
                .build();
        List<Conflict> bufferConflict = policy.validateSlot(LocalDate.of(2026, 12, 22), 1, tightBuffer);
        assertFalse(bufferConflict.isEmpty());
        assertEquals("TIMEFRAME_BUFFER_INSUFFICIENT", bufferConflict.getFirst().getConflictType());
    }

    @Test
    @DisplayName("Phase 2.1: Chặn gửi duyệt và công bố lịch có ca ngoài khung, không gửi email công bố")
    void publishBlocksOutOfRangeScheduleAndNeverSendsPublicationEmail() {
        ExamTimeframeConfig cfg = sampleTimeframe();
        ExamSchedule approved = ExamSchedule.builder()
                .id(29L)
                .academicTerm("HK1_2026")
                .status("APPROVED")
                .isLocked(false)
                .build();
        ExamSession invalidSession = ExamSession.builder()
                .id(101L)
                .examSchedule(approved)
                .examDate(LocalDate.of(2026, 12, 1))
                .timeSlot(1)
                .build();

        var row = SchedulePublicationTermGuardTest.state(29L, "HK1_2026", "APPROVED");
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(row));
        when(examScheduleRepository.lockPublicationState(29L)).thenReturn(Optional.of(row));
        when(examScheduleRepository.findById(29L)).thenReturn(Optional.of(approved));
        when(examSessionRepository.findByExamScheduleId(29L)).thenReturn(List.of(invalidSession));
        when(timeframeConfigRepository.findTopByOrderByIdDesc()).thenReturn(Optional.of(cfg));

        ScheduleLifecycleService lifecycleService = new ScheduleLifecycleService(
                examScheduleRepository, unlockRequestRepository,
                org.mockito.Mockito.mock(LifecycleSuccessAuditWriter.class));
        lifecycleService.setExamSessionRepository(examSessionRepository);
        lifecycleService.setExamTimeframeConfigRepository(timeframeConfigRepository);
        lifecycleService.setEmailNotificationService(emailNotificationService);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> lifecycleService.publishSchedule(29L, "admin"));
        assertEquals(409, ex.getCode());
        assertEquals("APPROVED", approved.getStatus());
        assertFalse(approved.isLocked());
        verify(emailNotificationService, never()).sendPublicationNotification(anyLong());
    }

    @Test
    @DisplayName("Phase 2.1: Yêu cầu sinh lịch ngoài khung 01-15/12 bị chặn trước khi tạo job")
    void queueAutoSchedulingRejectsOutOfRangeDatesBeforeCreatingJob() {
        ExamTimeframeConfig cfg = sampleTimeframe();
        when(timeframeConfigRepository.findTopByOrderByIdDesc()).thenReturn(Optional.of(cfg));

        ScheduleOptimizationService optimizationService = new ScheduleOptimizationService(
                null, null, null, null, null, null, null, null);
        optimizationService.setExamTimeframeConfigRepository(timeframeConfigRepository);

        ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                .academicTerm("HK1_2026")
                .startDate(LocalDate.of(2026, 12, 1))
                .endDate(LocalDate.of(2026, 12, 15))
                .build();

        BusinessException ex = assertThrows(BusinessException.class,
                () -> optimizationService.queueAutoScheduling(req));
        assertEquals(400, ex.getCode());
        assertTrue(ex.getMessage().contains("ngoài khung thời gian"));
    }
}
