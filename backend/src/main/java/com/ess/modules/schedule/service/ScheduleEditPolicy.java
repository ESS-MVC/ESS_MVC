package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class ScheduleEditPolicy {

    public static final String DEFAULT_CONFLICT_MESSAGE =
            "Lịch thi không ở trạng thái bản nháp (DRAFT) hoặc đã bị khóa, không thể chỉnh sửa dữ liệu.";

    public static final String DEFAULT_FORBIDDEN_MESSAGE =
            "Lịch thi đang chờ phê duyệt, đã phê duyệt, đã công bố, đã lưu trữ hoặc đã khóa cứng (Read-only), không thể chỉnh sửa.";

    public boolean isEditable(ExamSchedule schedule) {
        if (schedule == null) {
            return true;
        }
        return isEditable(schedule.getStatus(), schedule.isLocked());
    }

    public boolean isEditable(String status, boolean locked) {
        return !locked && "DRAFT".equalsIgnoreCase(status);
    }

    public boolean isNonEditable(String status, boolean locked) {
        return !isEditable(status, locked);
    }

    public void requireEditable(ExamSchedule schedule) {
        requireEditable(schedule, HttpStatus.CONFLICT.value(), DEFAULT_CONFLICT_MESSAGE);
    }

    public void requireEditable(ExamSchedule schedule, int httpStatus, String message) {
        if (schedule == null) {
            return;
        }
        requireEditable(schedule.getStatus(), schedule.isLocked(), httpStatus, message);
    }

    public void requireEditable(String status, boolean locked, int httpStatus, String message) {
        if (!isEditable(status, locked)) {
            throw new BusinessException(httpStatus, message != null ? message : DEFAULT_CONFLICT_MESSAGE);
        }
    }

    public ExamSchedule lockAndRequireEditable(
            ExamScheduleRepository repository,
            Long scheduleId,
            int httpStatus,
            String message
    ) {
        if (repository == null || scheduleId == null) {
            return null;
        }
        Optional<ExamSchedule> locked = repository.findByIdForUpdate(scheduleId);
        ExamSchedule schedule = (locked != null && locked.isPresent())
                ? locked.get()
                : repository.findById(scheduleId)
                        .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lịch thi với mã: " + scheduleId));
        requireEditable(schedule, httpStatus, message);
        return schedule;
    }
}
