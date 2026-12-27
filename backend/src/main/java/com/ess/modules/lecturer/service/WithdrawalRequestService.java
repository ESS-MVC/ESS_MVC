package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.lecturer.dto.EligibleReplacementOptionDTO;
import com.ess.modules.lecturer.dto.IncomingSwapRequestDTO;
import com.ess.modules.lecturer.dto.MyWithdrawalRequestDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Nghiệp vụ đơn xin rút/đổi ca: hủy, lịch sử, hộp thư đến và xác nhận giữa hai giảng viên.
 * Việc tạo đơn, kiểm tra ứng viên và lưu minh chứng được giao cho các thành phần chuyên trách.
 */
@Service
@RequiredArgsConstructor
public class WithdrawalRequestService {

    public static final List<String> ACTIVE_STATUSES = List.of("PENDING", "PENDING_PEER");
    /** Trạng thái chặn gửi đơn mới cho cùng (giảng viên, ca thi): đơn đang chờ xử lý. Đơn nháp được thay thế. */
    static final List<String> BLOCKING_STATUSES = List.of("PENDING", "PENDING_PEER");
    /** Trạng thái người gửi được phép hủy. */
    static final List<String> CANCELLABLE_STATUSES = List.of("DRAFT", "PENDING", "PENDING_PEER");

    private final InvigilatorRepository invigilatorRepository;
    private final ExamSessionRepository examSessionRepository;
    private final WithdrawRequestRepository withdrawRequestRepository;
    private final WithdrawalSubmissionService submissionService;
    private final ReplacementCandidateService replacementCandidateService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ess.modules.solver.optimizer.SectionMutationGuard sectionMutation;
    private Clock clock = Clock.systemDefaultZone();

    public void setUploadDir(String uploadDir) {
        submissionService.setUploadDir(uploadDir);
    }

    void setClock(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
        submissionService.setClock(this.clock);
    }

    public List<MyWithdrawalRequestDTO> getMyRequests(String teacherCode) {
        Invigilator inv = invigilatorRepository.findByTeacherCode(DutyFormats.normalizeCode(teacherCode)).orElse(null);
        if (inv == null) {
            return List.of();
        }

        List<WithdrawRequest> requests = withdrawRequestRepository.findByTeacherIdOrderByCreatedAtDesc(inv.getId());
        if (requests.isEmpty()) {
            return List.of();
        }

        Map<Long, ExamSession> sessionMap = new HashMap<>();
        examSessionRepository.findAllById(requests.stream().map(WithdrawRequest::getSessionId).toList())
                .forEach(s -> sessionMap.put(s.getId(), s));

        Map<Long, Invigilator> substituteMap = new HashMap<>();
        List<Long> subIds = requests.stream()
                .flatMap(req -> java.util.stream.Stream.of(
                        req.getProposedSubstituteId(), req.getAssignedInvigilatorId()))
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (!subIds.isEmpty()) {
            invigilatorRepository.findAllById(subIds).forEach(i -> substituteMap.put(i.getId(), i));
        }

        return requests.stream()
                .map(req -> {
                    // ESS-56: ưu tiên giảng viên thực tế được Khảo thí phân công; nếu chưa duyệt thì hiển thị người được đề xuất.
                    Long effectiveSubstituteId = req.getAssignedInvigilatorId() != null
                            ? req.getAssignedInvigilatorId()
                            : req.getProposedSubstituteId();
                    return WithdrawalRequestMapper.toDto(
                            req,
                            inv,
                            sessionMap.get(req.getSessionId()),
                            substituteMap.get(effectiveSubstituteId));
                })
                .toList();
    }

    public MyWithdrawalRequestDTO submit(
            String teacherCode,
            Long sessionId,
            String reason,
            String suggestedReplacement,
            MultipartFile evidence
    ) {
        return submissionService.submitPortal(teacherCode, sessionId, reason, suggestedReplacement, evidence);
    }

    public void cancel(String teacherCode, Long requestId) {
        Invigilator inv = invigilatorRepository.findByTeacherCode(DutyFormats.normalizeCode(teacherCode))
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy hồ sơ giảng viên: " + teacherCode));

        // Khóa dòng đơn để không hủy nhầm đơn vừa được duyệt/từ chối bởi luồng khác.
        WithdrawRequest request = withdrawRequestRepository.findByIdAndTeacherIdForUpdate(requestId, inv.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn xin rút với ID: " + requestId));

        String status = request.getStatus() != null ? request.getStatus().toUpperCase(Locale.ROOT) : "";
        if (!CANCELLABLE_STATUSES.contains(status)) {
            throw new BusinessException(
                    "Chỉ có thể hủy đơn đang ở trạng thái Nháp, Chờ duyệt hoặc Chờ GV xác nhận");
        }

        // Xóa có điều kiện theo người gửi + trạng thái: nếu đơn vừa đổi trạng thái, không xóa.
        int deleted = withdrawRequestRepository.deleteByIdAndTeacherIdAndStatusIn(
                requestId, inv.getId(), CANCELLABLE_STATUSES);
        if (deleted == 0) {
            throw new BusinessException("Đơn đã được xử lý bởi thao tác khác, không thể hủy");
        }
    }

    public List<EligibleReplacementOptionDTO> getSwapCandidates(String teacherCode, Long sessionId) {
        return replacementCandidateService.getSwapCandidates(teacherCode, sessionId);
    }

    public List<IncomingSwapRequestDTO> getIncomingSwapRequests(String teacherCode) {
        Invigilator current = invigilatorRepository.findByTeacherCode(DutyFormats.normalizeCode(teacherCode))
                .orElse(null);
        if (current == null) {
            return List.of();
        }
        // ESS-56: hộp thư đến của người được đề xuất là các đơn PENDING_PEER
        List<WithdrawRequest> requests = withdrawRequestRepository
                .findByProposedSubstituteIdAndStatusOrderByCreatedAtDesc(current.getId(), "PENDING_PEER");
        if (requests.isEmpty()) {
            return List.of();
        }
        Map<Long, ExamSession> sessionMap = new HashMap<>();
        examSessionRepository.findAllById(requests.stream().map(WithdrawRequest::getSessionId).toList())
                .forEach(s -> sessionMap.put(s.getId(), s));
        Map<Long, Invigilator> requesterMap = new HashMap<>();
        invigilatorRepository.findAllById(requests.stream()
                        .map(WithdrawRequest::getTeacherId).filter(Objects::nonNull).distinct().toList())
                .forEach(i -> requesterMap.put(i.getId(), i));

        return requests.stream()
                .map(req -> WithdrawalRequestMapper.toIncomingDto(req, requesterMap.get(req.getTeacherId()),
                        sessionMap.get(req.getSessionId())))
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public MyWithdrawalRequestDTO confirmPeerSwap(String teacherCode, Long requestId) {
        WithdrawalSectionPolicy.lockBeforeReads(sectionMutation);
        Invigilator peer = invigilatorRepository.findByTeacherCode(DutyFormats.normalizeCode(teacherCode))
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giảng viên: " + teacherCode));
        Long sessionId = withdrawRequestRepository.findSessionIdByRequestId(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn đổi ca với ID: " + requestId));
        ExamSession session = examSessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy ca thi với ID: " + sessionId));
        WithdrawRequest req = lockRequestForUpdate(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn đổi ca với ID: " + requestId));
        if (!Objects.equals(sessionId, req.getSessionId())) {
            throw new BusinessException(HttpStatus.CONFLICT.value(), "Đơn đổi ca không còn thuộc ca thi đã chọn.");
        }
        validatePeerSwapRequest(req, peer.getId());
        if (session.getExamDate() != null && session.getExamDate().isBefore(LocalDate.now(clock))) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(), "Ca thi đã diễn ra, không thể xác nhận đổi ca.");
        }
        WithdrawalRosterPolicy.requireCompatibleLegacyRoster(session);
        Invigilator requester = invigilatorRepository.findById(req.getTeacherId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giảng viên với ID: " + req.getTeacherId()));
        if (!replacementCandidateService.isEligibleForSession(peer, session, requester)) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Giảng viên " + peer.getFullName()
                            + " không còn phù hợp để xác nhận đổi ca này (HC-05/HC-06/HC-07).");
        }

        WithdrawalSectionPolicy.validateProspective(session, req.getTeacherId(), peer, sectionMutation);
        req.setStatus("PENDING");
        req.setPeerConfirmedAt(LocalDateTime.now(clock));
        WithdrawRequest saved = withdrawRequestRepository.save(req);

        return WithdrawalRequestMapper.toDto(saved, requester, session, peer);
    }

    public MyWithdrawalRequestDTO rejectPeerSwap(String teacherCode, Long requestId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException("Vui lòng nhập lý do từ chối đổi ca");
        }
        Invigilator peer = invigilatorRepository.findByTeacherCode(DutyFormats.normalizeCode(teacherCode))
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giảng viên: " + teacherCode));
        WithdrawRequest req = lockRequestForUpdate(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn đổi ca với ID: " + requestId));

        validatePeerSwapRequest(req, peer.getId());

        req.setStatus("REJECTED");
        req.setReviewNote("GV đổi chéo từ chối: " + reason.trim());
        WithdrawRequest saved = withdrawRequestRepository.save(req);

        ExamSession session = examSessionRepository.findById(saved.getSessionId()).orElse(null);
        Invigilator requester = invigilatorRepository.findById(saved.getTeacherId()).orElse(null);
        return WithdrawalRequestMapper.toDto(saved, requester, session, peer);
    }

    private void validatePeerSwapRequest(WithdrawRequest req, Long peerId) {
        if (!Objects.equals(req.getProposedSubstituteId(), peerId)) {
            throw new BusinessException("Bạn không phải là giảng viên được đề xuất đổi ca cho đơn này");
        }
        if (!"PENDING_PEER".equalsIgnoreCase(req.getStatus())) {
            throw new BusinessException("Đơn không ở trạng thái Chờ giảng viên xác nhận");
        }
    }

    private java.util.Optional<WithdrawRequest> lockRequestForUpdate(Long requestId) {
        java.util.Optional<WithdrawRequest> locked = withdrawRequestRepository.findByIdForUpdate(requestId);
        return locked != null && locked.isPresent() ? locked : withdrawRequestRepository.findById(requestId);
    }

    static String formatStatusLabel(String status) {
        return WithdrawalRequestMapper.formatStatusLabel(status);
    }
}
