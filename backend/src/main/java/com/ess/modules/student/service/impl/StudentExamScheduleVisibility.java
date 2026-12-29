package com.ess.modules.student.service.impl;

import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.student.dto.StudentDTO;

import java.util.List;

import java.util.Locale;

/** Quy tắc công bố lịch thi cho sinh viên dùng chung giữa truy vấn, hồ sơ và chọn kỳ mặc định. */
public final class StudentExamScheduleVisibility {

    private StudentExamScheduleVisibility() {
    }

    public static boolean isHiddenFromStudent(ExamSchedule schedule) {
        return schedule == null || isHiddenStatus(schedule.getStatus());
    }

    static boolean isHiddenStatus(String value) {
        if (value == null) {
            return true;
        }
        String status = value.trim().toUpperCase(Locale.ROOT);
        return !"PUBLISHED".equals(status) && !"LOCKED".equals(status) && !"ADJUSTED".equals(status);
    }

    /** Student-visible projection; enrollment IDs cannot establish visibility of a roster. */
    public static List<StudentDTO> studentFacingRegistrations(List<StudentDTO> rows) {
        return rows.stream().map(StudentExamScheduleVisibility::studentFacingRegistration).toList();
    }

    private static StudentDTO studentFacingRegistration(StudentDTO dto) {
        if ("REGISTRATION".equals(dto.getSource()) && dto.getRegistrationId() != null
                && !isHiddenStatus(dto.getScheduleStatus())) {
            return dto;
        }
        Long enrollmentId = dto.getEnrollmentId();
        return StudentDTO.builder()
                .id(enrollmentId)
                .source(enrollmentId == null ? null : "ENROLLMENT")
                .enrollmentId(enrollmentId)
                .semesterId(dto.getSemesterId())
                .mssv(dto.getMssv())
                .fullName(dto.getFullName())
                .middleName(dto.getMiddleName())
                .firstName(dto.getFirstName())
                .classGroup(dto.getClassGroup())
                .cohort(dto.getCohort())
                .faculty(dto.getFaculty())
                .major(dto.getMajor())
                .subjectCode(dto.getSubjectCode())
                .subjectName(dto.getSubjectName())
                .enrollmentType(dto.getEnrollmentType())
                .isRetake(dto.isRetake())
                .isAccelerated(dto.isAccelerated())
                .isCrossEnrolled(dto.isCrossEnrolled())
                .note(dto.getNote())
                .build();
    }
}
