package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.entity.ExamScheduleSlotSnapshot;
import com.ess.modules.schedule.repository.ExamScheduleSlotSnapshotRepository;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CoreReplacementIntervalTest {
    private final ExamTimeframeConfigRepository configs=mock(ExamTimeframeConfigRepository.class);
    private final ExamScheduleSlotSnapshotRepository snapshots=mock(ExamScheduleSlotSnapshotRepository.class);
    private final SectionMutationGuard guard=new SectionMutationGuard(null,null,null,null,configs,snapshots,null,null,null,null);
    private final LocalDate day=LocalDate.of(2035,1,4);
    private ExamSession target(int id) {
        return ExamSession.builder().id(1L).examSchedule(ExamSchedule.builder().id(10L).status("DRAFT").policyVersion(2).build())
            .examDate(day).timeSlot(id).durationMinutes(60).build();
    }
    private ExamSession existing(int id) {
        return ExamSession.builder().id(2L).examSchedule(ExamSchedule.builder().id(20L).status("PUBLISHED").policyVersion(1).build())
            .examDate(day).timeSlot(id).durationMinutes(60).build();
    }
    private void current(int slot,LocalTime start) {
        when(configs.findTopByOrderByIdDesc()).thenReturn(Optional.of(ExamTimeframeConfig.builder()
            .slots(List.of(ExamSlotConfig.builder().slotNumber(slot).startTime(start).durationMinutes(90).bufferMinutes(15).build())).build()));
    }
    private void historical(int slot,LocalTime start) {
        when(snapshots.findByScheduleIdOrderBySlotNumberAsc(20L)).thenReturn(List.of(ExamScheduleSlotSnapshot.builder()
            .slotNumber(slot).startTime(start).durationMinutes(90).bufferMinutes(15).build()));
    }
    @Test void sameOrdinalDifferentClockDoesNotOverlap() {
        current(1,LocalTime.of(10,0));historical(1,LocalTime.of(8,0));
        assertFalse(guard.replacementIntervalsOverlap(target(1),existing(1)));
    }
    @Test void distinctSlotsOverlapIncludingBufferButNotAtExactBoundary() {
        historical(2,LocalTime.of(8,0));current(1,LocalTime.of(9,14));
        assertTrue(guard.replacementIntervalsOverlap(target(1),existing(2)));
        current(1,LocalTime.of(9,15));
        assertFalse(guard.replacementIntervalsOverlap(target(1),existing(2)));
    }
    @Test void missingHistoricalClockMustNeverGuessAndClockFingerprintChanges() {
        current(1,LocalTime.of(10,0));when(snapshots.findByScheduleIdOrderBySlotNumberAsc(20L)).thenReturn(List.of());
        assertThrows(BusinessException.class,()->guard.replacementIntervalsOverlap(target(1),existing(1)));
        String before=guard.actualClockFingerprint(target(1));current(1,LocalTime.of(11,0));
        assertNotEquals(before,guard.actualClockFingerprint(target(1)));
    }
}
