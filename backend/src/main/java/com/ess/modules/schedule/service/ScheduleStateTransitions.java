package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.entity.ExamSchedule;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;

import static com.ess.modules.schedule.service.ScheduleLifecycleService.*;

/** State transition rules shared by publication/approval and emergency reopen. Owns no transactions. */
final class ScheduleStateTransitions {
    private ScheduleStateTransitions() {}

    static void requireDraftForSubmission(ExamSchedule schedule) {
        if (!STATUS_DRAFT.equalsIgnoreCase(schedule.getStatus())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Chỉ lịch thi ở trạng thái DRAFT mới được gửi phê duyệt. Trạng thái hiện tại: "
                            + schedule.getStatus());
        }
    }

    static void requirePendingForApproval(ExamSchedule schedule) {
        if (!STATUS_PENDING.equalsIgnoreCase(schedule.getStatus())
                && !"PENDING".equalsIgnoreCase(schedule.getStatus())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Không thể phê duyệt nhảy cóc! Lịch thi phải ở trạng thái PENDING_APPROVAL. Hiện tại: "
                            + schedule.getStatus());
        }
    }

    static void submit(ExamSchedule schedule) {
        schedule.setStatus(STATUS_PENDING);
    }

    static void approve(ExamSchedule schedule, String admin) {
        schedule.setStatus(STATUS_APPROVED);
        schedule.setApprovedBy(admin);
        schedule.setApprovedAt(LocalDateTime.now());
    }

    static void publish(ExamSchedule schedule, String admin) {
        schedule.setStatus(STATUS_PUBLISHED);
        schedule.setLocked(true);
        if (schedule.getApprovedBy() == null || schedule.getApprovedBy().isBlank()) {
            schedule.setApprovedBy(admin);
        }
        if (schedule.getApprovedAt() == null) {
            schedule.setApprovedAt(LocalDateTime.now());
        }
    }

    static void reopen(ExamSchedule schedule) {
        schedule.setLocked(false);
        schedule.setStatus(STATUS_DRAFT);
    }
}
