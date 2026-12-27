package com.ess.modules.lecturer.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TeacherDutyDTO {
    private Long sessionId;
    private Long examScheduleId;
    private String academicTerm;
    private String subjectCode;
    private String subjectName;
    private String faculty;
    private String roomCode;
    private String building;
    private String examDate;
    private int timeSlot;
    private String timeRange;
    private String startTime;
    private String endTime;
    private int studentCount;
    /** Cán bộ cùng coi đầu tiên (giữ tương thích với giao diện hiện tại). */
    private String coProctorName;
    private String coProctorCode;
    private String coProctorDepartment;
    private String coProctorPhone;
    private String coProctorEmail;
    /** Toàn bộ cán bộ cùng coi trong ca thi. */
    private List<CoProctor> coProctors;
    private String status;
    private String statusLabel;
    private long hoursUntilExam;

    @Getter
    @Setter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CoProctor {
        private String teacherCode;
        private String fullName;
        private String department;
        private String phone;
        private String email;
    }
}
