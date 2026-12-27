package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WithdrawalDeadlinePolicyTest {

    @Mock
    private ExamTimeframeConfigRepository repository;

    @Test
    @DisplayName("ESS-56: Ca thi thiểu/slot không xác định giờ thì bỏ qua kiểm tra 48h an toàn")
    void resolveExamStart_NullSessionOrUnknownSlot_ReturnsNullAndDoesNotBlock() {
        assertNull(WithdrawalDeadlinePolicy.resolveExamStart(null, repository));
        ExamSession noDate = ExamSession.builder().id(1L).timeSlot(1).build();
        assertNull(WithdrawalDeadlinePolicy.resolveExamStart(noDate, repository));
        assertDoesNotThrow(() -> WithdrawalDeadlinePolicy.assertAtLeast48HoursBeforeExam(
                noDate, repository, LocalDateTime.of(2026, 12, 20, 0, 0)));

        ExamSession slot5 = ExamSession.builder().id(2L).examDate(LocalDate.of(2026, 12, 25)).timeSlot(5).build();
        when(repository.findAll()).thenReturn(List.of());
        when(repository.findTopByOrderByIdDesc()).thenReturn(java.util.Optional.empty());
        assertNull(WithdrawalDeadlinePolicy.resolveExamStart(slot5, repository));
        assertDoesNotThrow(() -> WithdrawalDeadlinePolicy.assertAtLeast48HoursBeforeExam(
                slot5, repository, LocalDateTime.of(2026, 12, 25, 0, 0)));
    }

    @Test
    @DisplayName("ESS-56: Giờ bắt đầu lấy theo cấu hình ca thi, now null không chặn")
    void resolveExamStart_UsesConfiguredSlotTime_AndNowNullIsNoop() {
        ExamSlotConfig slot = ExamSlotConfig.builder()
                .slotNumber(2).label("Ca 2").startTime(LocalTime.of(10, 15)).durationMinutes(90).build();
        ExamTimeframeConfig timeframe = ExamTimeframeConfig.builder()
                .id(1L).startDate(LocalDate.of(2026, 12, 1)).endDate(LocalDate.of(2026, 12, 31))
                .slots(new ArrayList<>(List.of(slot))).build();
        when(repository.findAll()).thenReturn(List.of(timeframe));

        ExamSchedule schedule = ExamSchedule.builder()
                .id(7L).startDate(LocalDate.of(2026, 12, 1)).endDate(LocalDate.of(2026, 12, 31)).build();
        ExamSession session = ExamSession.builder()
                .id(88L).examDate(LocalDate.of(2026, 12, 25)).timeSlot(2).durationMinutes(90)
                .examSchedule(schedule).build();

        assertEquals(LocalDateTime.of(2026, 12, 25, 10, 15),
                WithdrawalDeadlinePolicy.resolveExamStart(session, repository));
        assertDoesNotThrow(() -> WithdrawalDeadlinePolicy.assertAtLeast48HoursBeforeExam(
                session, repository, null));

        BusinessException blocked = assertThrows(BusinessException.class,
                () -> WithdrawalDeadlinePolicy.assertAtLeast48HoursBeforeExam(
                        session, repository, LocalDateTime.of(2026, 12, 23, 10, 15, 1)));
        assertEquals(400, blocked.getCode());
        assertDoesNotThrow(() -> WithdrawalDeadlinePolicy.assertAtLeast48HoursBeforeExam(
                session, repository, LocalDateTime.of(2026, 12, 23, 10, 15)));
    }
}
