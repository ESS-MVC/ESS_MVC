package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import com.ess.modules.lecturer.dto.TeacherPortalSummaryDTO;

import java.util.List;

/** Truy vấn tổng quan và lịch coi thi dành cho giảng viên/khảo thí. */
public interface TeacherDutyPortalService {

    TeacherPortalSummaryDTO getMySummary(String teacherCode);

    default List<TeacherDutyDTO> getMyDuties(String teacherCode, String range, String date) {
        return getMyDuties(teacherCode, TeacherDutyFilter.of(range, date));
    }

    List<TeacherDutyDTO> getMyDuties(String teacherCode, TeacherDutyFilter filter);
}
