package com.ess.modules.student.dto;

import com.ess.common.enums.EnrollmentType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StudentPersonalExamDTO {
    private Long sessionId;
    private String subjectCode;
    private String subjectName;
    private String sbd;
    private int seatNumber;
    private String roomCode;
    private String building;
    private String examDate;
    private int timeSlot;
    private String timeRange;
    private String status;
    private EnrollmentType enrollmentType;
    private int studentCount;
    private String invigilators;
    private String examFormat;
    private String note;
    private String faculty;
    private String academicTerm;
    private Integer durationMinutes;
    private String examBatchCode;
    private Long scheduleId;
}
