package com.ess.modules.lecturer.service;

/** Bộ lọc lịch coi thi theo AC PBI-05.2, dùng chung cho truy vấn và xuất file. */
public record TeacherDutyFilter(
        String range,
        String date,
        String academicTerm,
        Long examScheduleId,
        Integer timeSlot,
        String subjectCode,
        String roomCode,
        String faculty
) {
    public static TeacherDutyFilter all() {
        return new TeacherDutyFilter("ALL", null, null, null, null, null, null, null);
    }

    public static TeacherDutyFilter of(String range, String date) {
        return new TeacherDutyFilter(range, date, null, null, null, null, null, null);
    }

    public static TeacherDutyFilter of(
            String range,
            String date,
            String academicTerm,
            Long examScheduleId,
            Integer timeSlot,
            String subjectCode,
            String roomCode,
            String faculty
    ) {
        return new TeacherDutyFilter(range, date, academicTerm, examScheduleId, timeSlot,
                subjectCode, roomCode, faculty);
    }
}
