package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeatingCandidateDTO {
    private Long sessionId;
    private String subjectCode;
    private int seatNumber;
    private String sbd;
    private String mssv;
    private String fullName;
    private String classGroup;
}

