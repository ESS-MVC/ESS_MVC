package com.ess.modules.lecturer.dto;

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
public class TeacherPortalSummaryDTO {
    private Long teacherId;
    private String teacherCode;
    private String fullName;
    private int maxDutySlots;
    private int assignedDutiesCount;
    private int busySlotsCount;
    private int pendingWithdrawalsCount;
}
