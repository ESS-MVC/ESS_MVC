package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
@RequiredArgsConstructor
class WithdrawalApprovalScheduleLock {

    private final WithdrawRequestRepository requests;
    private final ExamSessionRepository sessions;
    private final ExamScheduleRepository schedules;

    // Called inside the approval transaction. Resolve the route without hydrating stale entities;
    // schedule writers/delete hold the parent row before sessions or cascading withdrawal rows.
    LockedRoute lock(Long requestId) {
        Long sessionId = requests.findSessionIdByRequestId(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn xin rút ca với ID: " + requestId));
        Long scheduleId = sessions.findScheduleIdBySessionId(sessionId)
                .orElseThrow(WithdrawalApprovalScheduleLock::staleRoute);
        var rows = schedules.lockAndFetchScheduleState(scheduleId);
        // A published schedule needs the official unlock workflow even if its lock flag is stale.
        if (rows.size() != 1 || rows.getFirst() == null || rows.getFirst().length < 2
                || "PUBLISHED".equalsIgnoreCase(Objects.toString(rows.getFirst()[0], ""))
                || !explicitlyUnlocked(rows.getFirst()[1])) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Lịch thi đang khóa hoặc chưa thể xác nhận đã mở khóa; không thể duyệt đổi ca.");
        }
        // Hold the original child until transaction end before the caller locks the request.
        // Approval may later re-read the same already-held row only after rechecking the request route.
        var route = new LockedRoute(sessionId, scheduleId);
        ExamSession lockedSession = sessions.findByIdForUpdate(sessionId)
                .orElseThrow(WithdrawalApprovalScheduleLock::staleRoute);
        route.requireParent(lockedSession);
        return route;
    }

    private static boolean explicitlyUnlocked(Object value) {
        if (value instanceof Number number) {
            return number.intValue() == 0;
        }
        if (value instanceof byte[] bytes) {
            return bytes.length == 1 && bytes[0] == 0;
        }
        return Boolean.FALSE.equals(value)
                || value instanceof String text && ("0".equals(text) || "false".equalsIgnoreCase(text));
    }

    private static BusinessException staleRoute() {
        return new BusinessException(HttpStatus.CONFLICT.value(), "Đơn rút ca không còn thuộc lịch thi đã chọn.");
    }

    record LockedRoute(Long sessionId, Long scheduleId) {
        void requireRequestSession(Long actualSessionId) {
            if (!Objects.equals(sessionId, actualSessionId)) {
                throw staleRoute();
            }
        }

        void requireParent(ExamSession session) {
            if (session.getExamSchedule() == null || !Objects.equals(scheduleId, session.getExamSchedule().getId())) {
                throw staleRoute();
            }
        }
    }
}
