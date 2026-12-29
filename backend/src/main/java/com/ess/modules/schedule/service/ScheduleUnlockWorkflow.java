package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.schedule.dto.UnlockRequestItemDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ScheduleUnlockRequest;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import com.ess.modules.solver.optimizer.SectionScheduleGuard;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** Applies emergency-unlock request changes in the caller's transaction, preserving lock and audit order. */
final class ScheduleUnlockWorkflow {

    private final ExamScheduleRepository examScheduleRepository;
    private final ScheduleUnlockRequestRepository unlockRequestRepository;
    private final LifecycleSuccessAuditWriter auditWriter;

    ScheduleUnlockWorkflow(ExamScheduleRepository schedules, ScheduleUnlockRequestRepository requests,
            LifecycleSuccessAuditWriter auditWriter) {
        this.examScheduleRepository = schedules;
        this.unlockRequestRepository = requests;
        this.auditWriter = auditWriter;
    }

    UnlockRequestItemDTO createUnlockRequest(Long scheduleId, String requestedBy, String reason) {
        EmergencyUnlockRequestPolicy.requireReason(reason);
        // Khóa bi quan (SELECT ... FOR UPDATE) trên ExamSchedule để tuần tự hóa các yêu
        // cầu mở khóa đồng thời (ESS-63)
        ExamSchedule schedule = examScheduleRepository.findByIdForUpdate(scheduleId)
                .or(() -> examScheduleRepository.findById(scheduleId))
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lịch thi với mã: " + scheduleId));
        SectionScheduleGuard.requireSupportedPolicy(schedule);
        if (!EmergencyUnlockRequestPolicy.requiresEmergencyUnlock(schedule)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Lịch thi hiện chưa bị khóa, không cần gửi yêu cầu mở khóa khẩn cấp.");
        }
        boolean hasPending = unlockRequestRepository.findByStatusOrderByCreatedAtDesc("PENDING").stream()
                .anyMatch(existing -> java.util.Objects.equals(existing.getScheduleId(), schedule.getId()));
        if (hasPending) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Lịch thi này đang có yêu cầu mở khóa khẩn cấp chờ xử lý (PENDING).");
        }

        ScheduleUnlockRequest req = unlockRequestRepository.save(ScheduleUnlockRequest.builder()
                .scheduleId(schedule.getId())
                .academicTerm(schedule.getAcademicTerm())
                .requestedBy(requestedBy != null ? requestedBy : "exam_officer")
                .reason(reason.trim())
                .status("PENDING")
                .createdAt(LocalDateTime.now())
                .build());

        auditWriter.record("REQUEST_UNLOCK_SCHEDULE", "ExamSchedule#" + scheduleId, null,
                "{\"unlockRequestId\":" + req.getId() + ",\"requestedBy\":\"" + req.getRequestedBy() + "\"}");
        return toDto(req);
    }

    List<UnlockRequestItemDTO> listUnlockRequests(String status) {
        List<ScheduleUnlockRequest> list = (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status))
                ? unlockRequestRepository.findByStatusOrderByCreatedAtDesc(status.toUpperCase(Locale.ROOT))
                : unlockRequestRepository.findAllByOrderByCreatedAtDesc();
        return list.stream().map(this::toDto).toList();
    }

    UnlockRequestItemDTO reviewUnlockRequest(Long requestId, String decision, String note,
            String adminUsername, Runnable invalidateStudentScheduleCache) {
        ScheduleUnlockRequest req = unlockRequestRepository.findByIdForUpdate(requestId)
                .or(() -> unlockRequestRepository.findById(requestId))
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy yêu cầu mở khóa lịch thi với ID: " + requestId));

        boolean approve = EmergencyUnlockRequestPolicy.isApprovalOfPendingRequest(req, decision);
        ExamSchedule schedule = approve ? findScheduleForUpdateOrThrow(req.getScheduleId()) : null;
        SectionScheduleGuard.requireSupportedPolicy(schedule);
        if (schedule != null && !EmergencyUnlockRequestPolicy.requiresEmergencyUnlock(schedule)) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Lịch thi hiện không còn ở trạng thái cần mở khóa. Yêu cầu chưa được áp dụng.");
        }
        req.setStatus(approve ? "APPROVED" : "REJECTED");
        req.setReviewedBy(adminUsername);
        req.setReviewNote(note);
        req.setReviewedAt(LocalDateTime.now());
        ScheduleUnlockRequest savedReq = unlockRequestRepository.save(req);

        if (approve) {
            String before = "{\"status\":\"" + schedule.getStatus() + "\",\"isLocked\":" + schedule.isLocked() + "}";
            ScheduleStateTransitions.reopen(schedule);
            examScheduleRepository.save(schedule);
            invalidateStudentScheduleCache.run();
            auditWriter.record("APPROVE_UNLOCK_SCHEDULE", "ExamSchedule#" + schedule.getId(), before,
                    "{\"status\":\"DRAFT\",\"isLocked\":false,\"reviewedBy\":\"" + adminUsername + "\"}");
        } else {
            auditWriter.record("REJECT_UNLOCK_SCHEDULE", "ExamSchedule#" + req.getScheduleId(), null,
                    "{\"unlockRequestId\":" + req.getId() + ",\"decision\":\"REJECT\",\"reviewedBy\":\"" + adminUsername
                            + "\"}");
        }

        return toDto(savedReq);
    }

    private ExamSchedule findScheduleForUpdateOrThrow(Long scheduleId) {
        return examScheduleRepository.findByIdForUpdate(scheduleId)
                .or(() -> examScheduleRepository.findById(scheduleId))
                .orElseThrow(
                        () -> new ResourceNotFoundException("Không tìm thấy phương án lịch thi với mã: " + scheduleId));
    }

    private UnlockRequestItemDTO toDto(ScheduleUnlockRequest r) {
        return UnlockRequestItemDTO.builder()
                .id(r.getId())
                .scheduleId(r.getScheduleId())
                .academicTerm(r.getAcademicTerm())
                .requestedBy(r.getRequestedBy())
                .reason(r.getReason())
                .status(r.getStatus())
                .createdAt(
                        r.getCreatedAt() != null ? r.getCreatedAt().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) : "")
                .build();
    }

}
