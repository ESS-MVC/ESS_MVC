package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.lecturer.dto.EligibleReplacementOptionDTO;
import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import com.ess.modules.lecturer.dto.WithdrawDTO;
import com.ess.modules.lecturer.dto.WithdrawalApprovalItemDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Cổng nghiệp vụ coi thi cho Khảo thí và giảng viên.
 * Ủy quyền tạo đơn, duyệt đơn, chọn người thay thế và xử lý tệp minh chứng cho các service chuyên trách.
 */
@Service
@RequiredArgsConstructor
public class InvigilatorDutyService {

    public static final long MAX_ATTACHMENT_BYTES = WithdrawalAttachmentService.MAX_ATTACHMENT_BYTES;

    private final InvigilatorRepository invigilatorRepository;
    private final ExamSessionRepository examSessionRepository;
    private final WithdrawRequestRepository withdrawRequestRepository;
    private final TeacherDutyPortalService teacherDutyPortalService;
    private final TeacherDutyExportPortalService teacherDutyExportPortalService;
    private final WithdrawalSubmissionService withdrawalSubmissionService;
    private final ReplacementCandidateService replacementCandidateService;
    private final WithdrawalApprovalService withdrawalApprovalService;
    private final WithdrawalAttachmentService withdrawalAttachmentService;

    /**
     * Giữ lại ảnh đồng bộ của thư mục upload cho các test cũ dùng reflection;
     * nguồn sự thật vẫn là {@link WithdrawalEvidenceStorage}.
     */
    @SuppressWarnings("unused")
    private String uploadDir = "./uploads";

    public void setUploadDir(String uploadDir) {
        this.uploadDir = uploadDir;
        withdrawalSubmissionService.setUploadDir(uploadDir);
        withdrawalAttachmentService.setUploadDir(uploadDir);
    }

    void setClock(Clock clock) {
        withdrawalSubmissionService.setClock(clock);
        withdrawalAttachmentService.setClock(clock);
    }

    public List<TeacherDutyDTO> getTeachingDutySchedule(Long teacherId) {
        return getTeachingDutySchedule(teacherId, null);
    }

    public List<TeacherDutyDTO> getTeachingDutySchedule(
            Long teacherId,
            TeacherDutyFilter filter
    ) {
        Invigilator inv = invigilatorRepository.findById(teacherId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giảng viên với ID: " + teacherId));
        return teacherDutyPortalService.getMyDuties(inv.getTeacherCode(), filter);
    }

    public void verifyTeacherOwnership(String authenticatedUsername, Long teacherId) {
        if (authenticatedUsername == null || teacherId == null) {
            throw new BusinessException(HttpStatus.FORBIDDEN.value(),
                    "Bạn không có quyền truy cập thông tin của giảng viên khác (403 Forbidden).");
        }
        Invigilator inv = invigilatorRepository.findById(teacherId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giảng viên với ID: " + teacherId));
        boolean matchesCode = inv.getTeacherCode() != null
                && inv.getTeacherCode().equalsIgnoreCase(authenticatedUsername.trim());
        boolean matchesEmail = inv.getEmail() != null
                && inv.getEmail().equalsIgnoreCase(authenticatedUsername.trim());
        if (!matchesCode && !matchesEmail) {
            throw new BusinessException(HttpStatus.FORBIDDEN.value(),
                    "Bạn chỉ được phép thao tác trên dữ liệu coi thi của chính mình (403 Forbidden).");
        }
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void submitWithdrawRequest(WithdrawDTO req) {
        withdrawalSubmissionService.submitLegacy(req);
    }

    @Transactional(readOnly = true)
    public List<WithdrawalApprovalItemDTO> listWithdrawRequests(String faculty, String status) {
        return listWithdrawRequests(faculty, status, null);
    }

    @Transactional(readOnly = true)
    public List<WithdrawalApprovalItemDTO> listWithdrawRequests(String faculty, String status, String academicTerm) {
        return listWithdrawRequests(faculty, status, academicTerm, false);
    }

    /** Administrative overview includes peer-pending requests as read-only records, not approval candidates. */
    @Transactional(readOnly = true)
    public List<WithdrawalApprovalItemDTO> listWithdrawRequestsForReview(
            String faculty, String status, String academicTerm) {
        return listWithdrawRequests(faculty, status, academicTerm, true);
    }

    private List<WithdrawalApprovalItemDTO> listWithdrawRequests(
            String faculty, String status, String academicTerm, boolean includePeerPending) {
        List<WithdrawRequest> all = withdrawRequestRepository.findAll();
        List<WithdrawalApprovalItemDTO> result = new ArrayList<>();
        for (WithdrawRequest req : all) {
            // ESS-56: đơn đang chờ giảng viên thay thế xác nhận không được vào hàng đợi duyệt của Khảo thí.
            if (!includePeerPending && "PENDING_PEER".equalsIgnoreCase(req.getStatus())) {
                continue;
            }
            // ESS-178: nháp chỉ tồn tại trong lịch sử cá nhân của giảng viên.
            if ("DRAFT".equalsIgnoreCase(req.getStatus())) {
                continue;
            }
            if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)
                    && !status.equalsIgnoreCase(req.getStatus())) {
                continue;
            }
            Invigilator lecturer = invigilatorRepository.findById(req.getTeacherId()).orElse(null);
            ExamSession session = examSessionRepository.findById(req.getSessionId()).orElse(null);
            String term = (session != null && session.getExamSchedule() != null
                    && session.getExamSchedule().getAcademicTerm() != null)
                    ? session.getExamSchedule().getAcademicTerm() : "N/A";
            if (academicTerm != null && !academicTerm.isBlank() && !"ALL".equalsIgnoreCase(academicTerm)
                    && !term.toLowerCase(Locale.ROOT).contains(academicTerm.trim().toLowerCase(Locale.ROOT))) {
                continue;
            }
            String subjFaculty = (session != null && session.getSubject() != null && session.getSubject().getFaculty() != null)
                    ? session.getSubject().getFaculty() : "Chung";
            if (faculty != null && !faculty.isBlank()
                    && !subjFaculty.toLowerCase(Locale.ROOT).contains(faculty.trim().toLowerCase(Locale.ROOT))) {
                continue;
            }
            String suggestedName = req.getProposedSubstituteId() != null
                    ? invigilatorRepository.findById(req.getProposedSubstituteId())
                            .map(Invigilator::getFullName)
                            .orElse("GV #" + req.getProposedSubstituteId())
                    : null;
            String assignedName = null;
            if (req.getAssignedInvigilatorId() != null) {
                assignedName = req.getAssignedInvigilatorId().equals(req.getProposedSubstituteId()) ? suggestedName
                        : invigilatorRepository.findById(req.getAssignedInvigilatorId())
                                .map(Invigilator::getFullName)
                                .orElse("GV #" + req.getAssignedInvigilatorId());
            }
            result.add(WithdrawalRequestMapper.toApprovalItem(
                    req, lecturer, session, suggestedName, assignedName, term, subjFaculty));
        }
        return result;
    }

    /**
     * ESS-255: Gợi ý danh sách giảng viên thay thế hợp lệ thỏa đủ 3 điều kiện bắt buộc:
     * (1) Rảnh ca & không trùng lịch bận (HC-05),
     * (2) Cùng Khoa (và cùng Bộ môn nếu môn Thực hành/Vấn đáp - HC-06/HC-07),
     * (3) Chưa đạt định mức tối đa COUNT(assigned) < max_duty_slots (HC-05).
     */
    @Transactional(readOnly = true)
    public List<EligibleReplacementOptionDTO> getEligibleReplacements(Long requestId) {
        return replacementCandidateService.getEligibleReplacements(requestId);
    }

    /**
     * ESS-255: Phê duyệt đơn đổi ca & thay thế giảng viên một chiều trong giao dịch ACID.
     * Chặn cứng (HTTP 400/409) nếu GV thay thế đã hết quota max_slots, trùng lịch bận/ca thi hoặc khác Bộ môn.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public void approveWithdrawRequest(Long requestId, Long replacementInvigilatorId, String reviewerUsername) {
        withdrawalApprovalService.approve(requestId, replacementInvigilatorId, reviewerUsername);
    }

    @Transactional(rollbackFor = Exception.class)
    public void rejectWithdrawRequest(Long requestId, String reason, String reviewerUsername) {
        withdrawalApprovalService.reject(requestId, reason, reviewerUsername);
    }

    /**
     * ESS-58: Upload tệp minh chứng (PDF/PNG/JPG, <= 5MB) kiểm tra magic bytes MIME thật và chống path traversal.
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, String> uploadWithdrawAttachment(Long requestId, String originalFilename, byte[] bytes) {
        return uploadWithdrawAttachment(requestId, originalFilename, bytes, null, true);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, String> uploadWithdrawAttachment(
            Long requestId,
            String originalFilename,
            byte[] bytes,
            String actorUsername,
            boolean isPrivileged
    ) {
        return withdrawalAttachmentService.upload(requestId, originalFilename, bytes, actorUsername, isPrivileged);
    }

    @Transactional(readOnly = true)
    public AttachmentContent loadWithdrawAttachment(Long requestId) {
        return loadWithdrawAttachment(requestId, null, true);
    }

    @Transactional(readOnly = true)
    public AttachmentContent loadWithdrawAttachment(Long requestId, String actorUsername, boolean isPrivileged) {
        WithdrawalAttachmentService.LoadedAttachment loaded =
                withdrawalAttachmentService.load(requestId, actorUsername, isPrivileged);
        return new AttachmentContent(loaded.bytes(), loaded.mimeType(), loaded.fileName());
    }

    public record AttachmentContent(byte[] bytes, String mimeType, String fileName) {}

    public String detectRealMimeType(byte[] bytes) {
        return withdrawalAttachmentService.detectRealMimeType(bytes);
    }

    @Transactional
    public void reviewWithdrawAndReassign(Long reqId, Long substituteId) {
        // Chỉ dùng nghiệp vụ duyệt có khóa; không fallback về xử lý theo sessionId.
        withdrawalApprovalService.approve(reqId, substituteId, "exam_officer");
    }

    public byte[] generateICSFile(Long teacherId) {
        if (teacherId == null) {
            return new byte[0];
        }
        Invigilator inv = invigilatorRepository.findById(teacherId).orElse(null);
        if (inv == null) {
            return new byte[0];
        }
        return teacherDutyExportPortalService.exportMyDutiesIcs(inv.getTeacherCode(), null);
    }
}
