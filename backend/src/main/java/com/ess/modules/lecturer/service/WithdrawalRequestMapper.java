package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.dto.IncomingSwapRequestDTO;
import com.ess.modules.lecturer.dto.MyWithdrawalRequestDTO;
import com.ess.modules.lecturer.dto.WithdrawalApprovalItemDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.Subject;

import java.util.Locale;

/** Dựng DTO cho các màn hình đơn rút/đổi ca, tách khỏi luồng chuyển trạng thái. */
final class WithdrawalRequestMapper {

    private WithdrawalRequestMapper() {
    }

    static String formatStatusLabel(String status) {
        if (status == null || status.isBlank()) {
            return "";
        }
        return switch (status.trim().toUpperCase(Locale.ROOT)) {
            case "DRAFT" -> "Nháp";
            case "PENDING_PEER" -> "Chờ GV xác nhận";
            case "PENDING" -> "Chờ Khảo thí duyệt";
            case "APPROVED" -> "Đã duyệt";
            case "REJECTED" -> "Từ chối";
            default -> status;
        };
    }

    static IncomingSwapRequestDTO toIncomingDto(
            WithdrawRequest req,
            Invigilator requester,
            ExamSession session
    ) {
        Subject subject = session != null ? session.getSubject() : null;
        Room room = session != null ? session.getRoom() : null;
        return IncomingSwapRequestDTO.builder()
                .id(req.getId())
                .sessionId(req.getSessionId())
                .subjectCode(subject != null ? subject.getSubjectCode() : "")
                .subjectName(subject != null ? subject.getSubjectName() : "Ca thi #" + req.getSessionId())
                .examDate(session != null && session.getExamDate() != null ? session.getExamDate().toString() : "")
                .timeSlot(session != null ? session.getTimeSlot() : 0)
                .roomCode(room != null ? room.getRoomCode() : "")
                .reason(req.getReason())
                .status(req.getStatus())
                .statusLabel(formatStatusLabel(req.getStatus()))
                .requesterName(requester != null ? requester.getFullName() : null)
                .requesterCode(requester != null ? requester.getTeacherCode() : null)
                .build();
    }

    static MyWithdrawalRequestDTO toDto(
            WithdrawRequest req,
            Invigilator requester,
            ExamSession session,
            Invigilator substitute
    ) {
        Subject subject = session != null ? session.getSubject() : null;
        Room room = session != null ? session.getRoom() : null;
        return MyWithdrawalRequestDTO.builder()
                .id(req.getId())
                .sessionId(req.getSessionId())
                .subjectCode(subject != null ? subject.getSubjectCode() : "")
                .subjectName(subject != null ? subject.getSubjectName() : "Ca thi #" + req.getSessionId())
                .examDate(session != null && session.getExamDate() != null ? session.getExamDate().toString() : "")
                .timeSlot(session != null ? session.getTimeSlot() : 0)
                .roomCode(room != null ? room.getRoomCode() : "")
                .reason(req.getReason())
                .status(req.getStatus())
                .statusLabel(formatStatusLabel(req.getStatus()))
                .reviewNote(req.getReviewNote())
                .substituteName(substitute != null ? substitute.getFullName() : null)
                .substituteCode(substitute != null ? substitute.getTeacherCode() : null)
                .proposedSubstituteId(req.getProposedSubstituteId())
                .assignedInvigilatorId(req.getAssignedInvigilatorId())
                .requesterName(requester != null ? requester.getFullName() : null)
                .requesterCode(requester != null ? requester.getTeacherCode() : null)
                .peerConfirmedAt(req.getPeerConfirmedAt() != null ? req.getPeerConfirmedAt().toString() : null)
                .createdAt(req.getCreatedAt() != null ? req.getCreatedAt().toString() : null)
                .build();
    }

    static WithdrawalApprovalItemDTO toApprovalItem(
            WithdrawRequest req,
            Invigilator lecturer,
            ExamSession session,
            String suggestedName,
            String assignedName,
            String academicTerm,
            String faculty
    ) {
        boolean hasAttachment = (req.getAttachmentPath() != null && !req.getAttachmentPath().isBlank())
                || (req.getEvidencePath() != null && !req.getEvidencePath().isBlank());
        String evidenceUrl = hasAttachment
                ? "/api/v1/mvc/withdrawals/" + req.getId() + "/evidence" : null;
        String evidenceType = resolveEvidenceTypeLabel(req.getAttachmentMimeType(),
                hasAttachment && req.getAttachmentPath() != null && !req.getAttachmentPath().isBlank()
                        ? req.getAttachmentPath() : req.getEvidencePath());
        return WithdrawalApprovalItemDTO.builder()
                .id(req.getId())
                .sessionId(req.getSessionId())
                .academicTerm(academicTerm)
                .faculty(faculty)
                .lecturerName(lecturer != null ? lecturer.getFullName() : "GV #" + req.getTeacherId())
                .subjectName(session != null && session.getSubject() != null ? session.getSubject().getSubjectName() : "N/A")
                .roomCode(session != null && session.getRoom() != null ? session.getRoom().getRoomCode() : "N/A")
                .examDate(session != null && session.getExamDate() != null ? session.getExamDate().toString() : "")
                .timeSlot(session != null ? session.getTimeSlot() : 0)
                .reason(req.getReason())
                .evidenceUrl(evidenceUrl)
                .evidenceType(evidenceType)
                .suggestedReplacement(suggestedName)
                .proposedSubstituteId(req.getProposedSubstituteId())
                .assignedReplacement(assignedName)
                .createdAt(req.getCreatedAt() != null ? req.getCreatedAt().toString() : null)
                .reviewNote(req.getReviewNote())
                .reviewedBy(req.getReviewedBy())
                .status(req.getStatus())
                .statusLabel(formatStatusLabel(req.getStatus()))
                .peerConfirmedAt(req.getPeerConfirmedAt() != null ? req.getPeerConfirmedAt().toString() : null)
                .build();
    }

    static String resolveEvidenceTypeLabel(String mimeType, String rawPath) {
        if (mimeType != null && !mimeType.isBlank()) {
            return mimeType.trim().toLowerCase(Locale.ROOT);
        }
        if (rawPath != null) {
            String lower = rawPath.trim().toLowerCase(Locale.ROOT);
            if (lower.endsWith(".pdf")) return "application/pdf";
            if (lower.endsWith(".png")) return "image/png";
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        }
        return null;
    }
}
