package com.ess.modules.lecturer.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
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
@JsonInclude(JsonInclude.Include.NON_NULL)
public class MyWithdrawalRequestDTO {
    private Long id;
    private Long sessionId;
    private String subjectCode;
    private String subjectName;
    private String examDate;
    private int timeSlot;
    private String roomCode;
    private String reason;
    private String status;
    private String statusLabel;
    private String reviewNote;
    private String substituteName;
    private String substituteCode;
    private Long proposedSubstituteId;
    private Long assignedInvigilatorId;
    private String requesterName;
    private String requesterCode;
    private String peerConfirmedAt;
    private String createdAt;
}
