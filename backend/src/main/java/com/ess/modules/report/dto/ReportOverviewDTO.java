package com.ess.modules.report.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportOverviewDTO {
    private Long scheduleId;
    private String academicTerm;
    private int totalSessions;
    private int totalStudentTurns;
    private int usedRoomsCount;
    private int totalActiveRoomsCount;
    private double averageRoomUtilization;
    private int activeInvigilatorsCount;
    private double invigilatorLoadDeviation;
    private int theorySessionsCount;
    private int labSessionsCount; // legacy combined LAB + COMPUTER_ROOM subtotal
    private int practicalLabSessionsCount;
    private int computerRoomSessionsCount;
    private int drawingSessionsCount;
    private int otherRoomSessionsCount;
    private List<BuildingUtilizationDTO> buildingStats;
    private List<DailySlotStatDTO> dailySlotStats;
    private List<InvigilatorWorkloadDTO> invigilatorWorkload;
    private List<TopSubjectStatDTO> topSubjects;
}
