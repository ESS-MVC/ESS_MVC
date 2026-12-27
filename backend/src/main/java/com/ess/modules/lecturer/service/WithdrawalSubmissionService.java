package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.MyWithdrawalRequestDTO;
import com.ess.modules.lecturer.dto.WithdrawDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.List;

/**
 * Một luồng duy nhất để tạo đơn rút/đổi ca cho cả portal (multipart + minh chứng)
 * và API legacy (JSON, tạo DRAFT). Dùng chung kiểm tra phân công, mốc 48 giờ và chống trùng.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WithdrawalSubmissionService {

    private final InvigilatorRepository invigilatorRepository;
    private final ExamSessionRepository examSessionRepository;
    private final WithdrawRequestRepository withdrawRequestRepository;
    private final ExamTimeframeConfigRepository examTimeframeConfigRepository;
    @SuppressWarnings("unused")
    private final LecturerBusyTimeRepository lecturerBusyTimeRepository;
    private final WithdrawalEvidenceStorage evidenceStorage;
    private final ReplacementCandidateService replacementCandidateService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ess.modules.solver.optimizer.SectionMutationGuard sectionMutation;
    private Clock clock = Clock.systemDefaultZone();

    void setClock(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
    }

    void setUploadDir(String uploadDir) {
        evidenceStorage.setUploadDir(uploadDir);
    }

    @Transactional(rollbackFor = Exception.class)
    public MyWithdrawalRequestDTO submitPortal(
            String teacherCode,
            Long sessionId,
            String reason,
            String suggestedReplacement,
            MultipartFile evidence
    ) {
        WithdrawalSectionPolicy.lockBeforeReads(sectionMutation);
        if (sessionId == null) {
            throw new BusinessException("Thiếu mã ca thi cần xin rút");
        }
        if (reason == null || reason.isBlank()) {
            throw new BusinessException("Lý do xin rút ca coi thi không được để trống");
        }
        Invigilator inv = invigilatorRepository.findByTeacherCode(DutyFormats.normalizeCode(teacherCode))
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy hồ sơ giảng viên: " + teacherCode));
        // Khoá ca thi trước các đọc đơn để tránh snapshot cũ che PENDING; upload dùng
        // cùng thứ tự session -> request. (Giữ kiểm tra giảng viên trước để lỗi 404 khớp API cũ.)
        ExamSession lockedSession = examSessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy ca thi với ID: " + sessionId));
        SubmissionContext context = validateSubmission(
                inv, sessionId,
                HttpStatus.BAD_REQUEST.value(),
                "Ca thi này không thuộc danh sách ca thi được phân công cho giảng viên của bạn",
                HttpStatus.BAD_REQUEST.value(),
                "Bạn đã gửi đơn xin rút/đổi ca cho ca thi này và đơn đang chờ duyệt hoặc chờ giảng viên thay thế xác nhận",
                lockedSession);

        Invigilator substitute = resolvePortalSubstitute(suggestedReplacement, inv);
        if (substitute != null
                && !replacementCandidateService.isEligibleForSession(substitute, context.session(), inv)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Giảng viên " + substitute.getFullName()
                            + " không còn phù hợp để được đề xuất cho ca thi này (HC-05/HC-06/HC-07).");
        }
        // ESS-178: đơn nháp cũ của cùng (giảng viên, ca thi) được thay thế, không chặn gửi lại.
        WithdrawalSectionPolicy.validateProspective(context.session(), inv.getId(), substitute, sectionMutation);
        withdrawRequestRepository.deleteByTeacherIdAndSessionIdAndStatus(inv.getId(), sessionId, "DRAFT");
        String initialStatus = substitute != null ? "PENDING_PEER" : "PENDING";
        String evidencePath = evidenceStorage.savePortalEvidence(evidence);
        // Tệp đã được ghi ra đĩa trước khi DB commit; nếu transaction rollback thì phải dọn file.
        registerEvidenceRollbackCleanup(evidencePath);

        WithdrawRequest saved = withdrawRequestRepository.save(WithdrawRequest.builder()
                .teacherId(inv.getId())
                .sessionId(sessionId)
                .proposedSubstituteId(substitute != null ? substitute.getId() : null)
                .reason(reason.trim())
                .status(initialStatus)
                .evidencePath(evidencePath)
                .build());
        return WithdrawalRequestMapper.toDto(saved, inv, context.session(), substitute);
    }

    @Transactional(rollbackFor = Exception.class)
    public void submitLegacy(WithdrawDTO req) {
        WithdrawalSectionPolicy.lockBeforeReads(sectionMutation);
        if (req == null || req.getTeacherId() == null || req.getSessionId() == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Dữ liệu yêu cầu rút ca (giảng viên và ca thi) không được để trống");
        }
        // Khoá ca thi trước mọi đọc không khoá; nếu upload đã commit PENDING,
        // snapshot sẽ được tạo sau khi commit và thấy đơn chờ xử lý.
        ExamSession lockedSession = examSessionRepository.findByIdForUpdate(req.getSessionId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy ca thi với ID: " + req.getSessionId()));
        Invigilator inv = invigilatorRepository.findById(req.getTeacherId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy giảng viên với ID: " + req.getTeacherId()));
        SubmissionContext context = validateSubmission(
                inv, req.getSessionId(),
                HttpStatus.BAD_REQUEST.value(),
                "Giảng viên không được phân công coi ca thi này, không thể gửi đơn xin rút ca.",
                HttpStatus.CONFLICT.value(),
                "Giảng viên đã có đơn xin rút/đổi ca đang chờ xử lý cho ca thi này.",
                lockedSession);

        Long proposedSubstituteId = req.getProposedSubstituteId();
        Invigilator substitute = null;
        if (proposedSubstituteId != null) {
            substitute = invigilatorRepository.findById(proposedSubstituteId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Không tìm thấy giảng viên đề xuất đổi ca với ID: " + proposedSubstituteId));
            assertNotSelf(substitute, inv, HttpStatus.BAD_REQUEST.value());
            if (!replacementCandidateService.isEligibleForSession(substitute, context.session(), inv)) {
                throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                        "Giảng viên " + substitute.getFullName()
                                + " không còn phù hợp để được đề xuất cho ca thi này (HC-05/HC-06/HC-07).");
            }
        }
        // ESS-178: đơn nháp cũ của cùng (giảng viên, ca thi) được thay thế, không chặn gửi lại.
        // Kiểm tra lại cả danh sách đơn, không chỉ existsBy, để đường JSON cũ không thể
        // thay một đơn PENDING/PENDING_PEER đang chờ xử lý bằng nháp.
        WithdrawalSectionPolicy.validateProspective(context.session(), inv.getId(), substitute, sectionMutation);
        List<WithdrawRequest> existing = withdrawRequestRepository
                .findByTeacherIdAndSessionIdOrderByCreatedAtDesc(inv.getId(), req.getSessionId());
        boolean hasBlockingRequest = existing.stream()
                .anyMatch(req0 -> WithdrawalRequestService.BLOCKING_STATUSES.contains(
                        req0.getStatus() != null ? req0.getStatus().toUpperCase(java.util.Locale.ROOT) : ""));
        if (hasBlockingRequest) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Giảng viên đã có đơn xin rút/đổi ca đang chờ xử lý cho ca thi này.");
        }
        // Ưu tiên cập nhật nháp hiện có để giữ attachment/path cũ; chỉ tạo mới khi chưa có DRAFT.
        // Cách này tránh xoá file minh chứng khi giảng viên gửi lại JSON trong khi đang upload.
        WithdrawRequest existingDraft = existing.stream()
                .filter(item -> "DRAFT".equalsIgnoreCase(item.getStatus()))
                .findFirst()
                .orElse(null);
        if (existingDraft != null) {
            existingDraft.setProposedSubstituteId(substitute != null ? substitute.getId() : null);
            existingDraft.setReason(req.getReason() != null && !req.getReason().isBlank()
                    ? req.getReason() : "Xin đổi ca coi thi");
            withdrawRequestRepository.save(existingDraft);
        } else {
            withdrawRequestRepository.deleteByTeacherIdAndSessionIdAndStatus(inv.getId(), req.getSessionId(), "DRAFT");
            // ESS-56/FR-11: đường JSON cũ không có file minh chứng nên giữ DRAFT đến khi upload hợp lệ.
            withdrawRequestRepository.save(WithdrawRequest.builder()
                    .teacherId(inv.getId())
                    .sessionId(req.getSessionId())
                    .proposedSubstituteId(substitute != null ? substitute.getId() : null)
                    .reason(req.getReason() != null && !req.getReason().isBlank()
                            ? req.getReason() : "Xin đổi ca coi thi")
                    .status("DRAFT")
                    .build());
        }
        log.info("Tiếp nhận đơn xin rút ca từ giảng viên {} (Mã: {}) cho ca thi ID: {}",
                inv.getFullName(), inv.getTeacherCode(), req.getSessionId());
    }

    void registerEvidenceRollbackCleanup(String evidencePath) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == TransactionSynchronization.STATUS_ROLLED_BACK) {
                    evidenceStorage.deleteEvidence(evidencePath);
                }
            }
        });
    }

    private SubmissionContext validateSubmission(
            Invigilator inv,
            Long sessionId,
            int notAssignedCode,
            String notAssignedMessage,
            int duplicateCode,
            String duplicateMessage,
            ExamSession lockedSession
    ) {
        // lockedSession đã được khoá trước khi đọc bất kỳ snapshot nào ở caller.
        ExamSession session = lockedSession;
        if (!isAssigned(inv, session)) {
            throw new BusinessException(notAssignedCode, notAssignedMessage);
        }
        WithdrawalSectionPolicy.requireWithdrawable(session, inv.getId(), sectionMutation);
        if (session.getExamDate() != null && session.getExamDate().isBefore(LocalDate.now(clock))) {
            throw new BusinessException(400, "Ca thi đã bắt đầu hoặc đã kết thúc");
        }
        WithdrawalRosterPolicy.requireCompatibleLegacyRoster(session);
        WithdrawalDeadlinePolicy.assertAtLeast48HoursBeforeExamByExamDate(
                session, examTimeframeConfigRepository, LocalDateTime.now(clock));
        if (withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(
                inv.getId(), sessionId, WithdrawalRequestService.BLOCKING_STATUSES)) {
            throw new BusinessException(duplicateCode, duplicateMessage);
        }
        return new SubmissionContext(inv, session);
    }

    private boolean isAssigned(Invigilator invigilator, ExamSession session) {
        return invigilator.getId() != null
                && session.getInvigilators() != null
                && session.getInvigilators().stream()
                        .anyMatch(i -> i != null && invigilator.getId().equals(i.getId()));
    }

    private Invigilator resolvePortalSubstitute(String suggestedReplacement, Invigilator inv) {
        if (suggestedReplacement == null || suggestedReplacement.isBlank()) {
            return null;
        }
        String targetCode = DutyFormats.normalizeCode(suggestedReplacement);
        Invigilator substitute = invigilatorRepository.findByTeacherCode(targetCode)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy giảng viên đề xuất đổi ca với mã: " + targetCode));
        assertNotSelf(substitute, inv, HttpStatus.BAD_REQUEST.value());
        return substitute;
    }

    private void assertNotSelf(Invigilator substitute, Invigilator owner, int errorCode) {
        if (Objects.equals(substitute.getId(), owner.getId())) {
            throw new BusinessException(errorCode, "Không thể đề xuất đổi ca với chính bản thân");
        }
    }

    private record SubmissionContext(Invigilator invigilator, ExamSession session) {
    }
}
