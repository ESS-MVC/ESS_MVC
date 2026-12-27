package com.ess.modules.lecturer.service;

/** Xuất lịch coi thi cá nhân ra Excel/PDF/ICS. */
public interface TeacherDutyExportPortalService {

    default byte[] exportMyDutiesExcel(String teacherCode) {
        return exportMyDutiesExcel(teacherCode, TeacherDutyFilter.all());
    }

    byte[] exportMyDutiesExcel(String teacherCode, TeacherDutyFilter filter);

    byte[] exportMyDutiesPdf(String teacherCode, TeacherDutyFilter filter);

    byte[] exportMyDutiesIcs(String teacherCode, TeacherDutyFilter filter);
}
