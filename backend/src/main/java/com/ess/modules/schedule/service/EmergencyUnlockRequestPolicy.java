package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ScheduleUnlockRequest;
import org.springframework.http.HttpStatus;

import static com.ess.modules.schedule.service.ScheduleLifecycleService.STATUS_PUBLISHED;

/** Validation rules shared by creation and review of an emergency unlock request. */
final class EmergencyUnlockRequestPolicy {
    private EmergencyUnlockRequestPolicy() {}

    static void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Vui lòng nhập lý do bắt buộc khi gửi yêu cầu mở khóa lịch thi khẩn cấp.");
        }
    }

    static boolean requiresEmergencyUnlock(ExamSchedule schedule) {
        return schedule.isLocked() || STATUS_PUBLISHED.equalsIgnoreCase(schedule.getStatus());
    }

    static boolean isApprovalOfPendingRequest(ScheduleUnlockRequest req, String decision) {
        if (!"PENDING".equalsIgnoreCase(req.getStatus())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Yêu cầu mở khóa này đã được xử lý trước đó (Trạng thái: " + req.getStatus() + ").");
        }
        if (decision == null || (!"APPROVE".equalsIgnoreCase(decision) && !"REJECT".equalsIgnoreCase(decision))) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Quyết định duyệt không hợp lệ. Chỉ chấp nhận APPROVE hoặc REJECT.");
        }

        return "APPROVE".equalsIgnoreCase(decision);
    }
}
