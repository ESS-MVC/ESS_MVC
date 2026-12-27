package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.service.ExamSlotTimeResolver;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Map;

/**
 * ESS-56: Quy tắc thời hạn gửi đơn xin rút/đổi ca.
 * Mốc 48 giờ được tính theo giờ bắt đầu ca thi đã cấu hình (ExamTimeframeConfig/ExamSlotConfig),
 * không dùng giờ mặc định của giao diện để tránh lệch khi cấu hình ca thi thay đổi.
 */
final class WithdrawalDeadlinePolicy {

    static final long MIN_HOURS_BEFORE_EXAM = 48L;

    private WithdrawalDeadlinePolicy() {
    }

    static LocalDateTime resolveExamStart(
            ExamSession session,
            ExamTimeframeConfigRepository timeframeConfigRepository
    ) {
        if (session == null || session.getExamDate() == null) {
            return null;
        }
        Map<Integer, ExamSlotConfig> slotConfigs = ExamSlotTimeResolver.resolveSlotConfigs(
                timeframeConfigRepository, session.getExamSchedule());
        LocalTime[] bounds = ExamSlotTimeResolver.resolveTimeBounds(
                session.getTimeSlot(), session.getDurationMinutes(), slotConfigs);
        LocalTime startTime = bounds[0];
        if (startTime == null) {
            return null;
        }
        return LocalDateTime.of(session.getExamDate(), startTime);
    }

    static void assertAtLeast48HoursBeforeExam(
            ExamSession session,
            ExamTimeframeConfigRepository timeframeConfigRepository,
            LocalDateTime now
    ) {
        if (session == null || session.getExamDate() == null || now == null) {
            return;
        }
        LocalDateTime examStart = resolveExamStart(session, timeframeConfigRepository);
        if (examStart == null) {
            // Không có khung giờ xác định: không chặn ở mức kiểm tra chung;
            // submitPortal dùng biến thể theo ngày để vẫn fail-closed.
            return;
        }
        Duration remaining = Duration.between(now, examStart);
        if (remaining.compareTo(Duration.ofHours(MIN_HOURS_BEFORE_EXAM)) < 0) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Chỉ được gửi đơn xin rút/đổi ca trước giờ thi tối thiểu 48 giờ");
        }
    }

    public static void assertAtLeast48HoursBeforeExamByExamDate(
            ExamSession session,
            ExamTimeframeConfigRepository timeframeConfigRepository,
            LocalDateTime now
    ) {
        if (session == null || session.getExamDate() == null || now == null) {
            return;
        }
        LocalDateTime examStart = resolveExamStart(session, timeframeConfigRepository);
        if (examStart == null) {
            // Không có khung giờ: dùng 00:00 của ngày thi, vẫn fail-closed.
            examStart = session.getExamDate().atStartOfDay();
        }
        Duration remaining = Duration.between(now, examStart);
        if (remaining.compareTo(Duration.ofHours(MIN_HOURS_BEFORE_EXAM)) < 0) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Chỉ được gửi đơn xin rút/đổi ca trước giờ thi tối thiểu 48 giờ");
        }
    }
}
