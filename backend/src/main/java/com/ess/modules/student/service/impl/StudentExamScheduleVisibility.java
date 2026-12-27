package com.ess.modules.student.service.impl;

import com.ess.modules.schedule.entity.ExamSchedule;

import java.util.Locale;

/** Quy tắc công bố lịch thi cho sinh viên dùng chung giữa truy vấn, hồ sơ và chọn kỳ mặc định. */
public final class StudentExamScheduleVisibility {

    private StudentExamScheduleVisibility() {
    }

    public static boolean isHiddenFromStudent(ExamSchedule schedule) {
        if (schedule == null || schedule.getStatus() == null) {
            return true;
        }
        String status = schedule.getStatus().trim().toUpperCase(Locale.ROOT);
        return !"PUBLISHED".equals(status) && !"LOCKED".equals(status) && !"ADJUSTED".equals(status);
    }
}
