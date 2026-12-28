package com.ess.modules.lecturer.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WithdrawalApprovalItemDTO {
    private Long id;
    private Long sessionId;
    private String academicTerm;
    private String faculty;
    private String lecturerName;
    private String subjectName;
    private String roomCode;
    private String examDate;
    private int timeSlot;
    private String reason;
    private String evidenceUrl;
    private String evidenceType;
    private String suggestedReplacement;
    private String status;
    private String statusLabel;
    private String peerConfirmedAt;
    private String createdAt;
    private Long proposedSubstituteId;
    private String assignedReplacement;
    private String reviewNote;
    private String reviewedBy;
}

