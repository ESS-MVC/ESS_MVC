package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MasterScheduleExportFilter {

    private String faculty;
    private String department;
    private LocalDate examDate;
    private Integer timeSlot;
    private String subjectKeyword;
}
