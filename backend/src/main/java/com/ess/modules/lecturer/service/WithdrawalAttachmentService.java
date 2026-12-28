package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Kiểm tra quyền, lưu trữ và đọc tệp minh chứng của đơn rút/đổi ca (ESS-58/FR-11).
 * Tách khỏi luồng duyệt đơn và dùng chung bộ phát hiện MIME với luồng tạo đơn portal.
 */
@Service
@RequiredArgsConstructor
public class WithdrawalAttachmentService {

    static final long MAX_ATTACHMENT_BYTES = 5L * 1024 * 1024;

    private final WithdrawRequestRepository withdrawRequestRepository;
    private final InvigilatorRepository invigilatorRepository;
    private final ExamSessionRepository examSessionRepository;
    private final ExamTimeframeConfigRepository examTimeframeConfigRepository;
    private final ReplacementCandidateService replacementCandidateService;
    private final WithdrawalEvidenceStorage evidenceStorage;

    @PersistenceContext
    private EntityManager entityManager;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ess.modules.solver.optimizer.SectionMutationGuard sectionMutation;
    private Clock clock = Clock.systemDefaultZone();

    void setClock(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
    }

    public String detectRealMimeType(byte[] bytes) {
        return evidenceStorage.detectRealMimeType(bytes);
    }

    public void setUploadDir(String uploadDir) {
        evidenceStorage.setUploadDir(uploadDir);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, String> upload(
            Long requestId,
            String originalFilename,
            byte[] bytes,
            String actorUsername,
            boolean isPrivileged
    ) {
        WithdrawalSectionPolicy.lockBeforeReads(sectionMutation);
        // Read only scalars before locking; a managed request could retain stale fields
        // when the locking query runs after concurrent peer confirmation.
        String initialStatus = withdrawRequestRepository.findStatusById(requestId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy đơn xin rút ca với ID: " + requestId));
        ExamSession draftSession = null;
        if ("DRAFT".equalsIgnoreCase(initialStatus)) {
            // Same lock order as JSON draft submission: session -> request.
            Long sessionId = withdrawRequestRepository.findSessionIdByRequestId(requestId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Không tìm thấy đơn xin rút ca với ID: " + requestId));
            draftSession = examSessionRepository.findByIdForUpdate(sessionId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Không tìm thấy ca thi với ID: " + sessionId));
        }
        WithdrawRequest req = withdrawRequestRepository.findByIdForUpdate(requestId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy đơn xin rút ca với ID: " + requestId));
        refreshLockedRequest(req);
        assertAccess(req, actorUsername, isPrivileged);
        boolean isDraft = "DRAFT".equalsIgnoreCase(req.getStatus());
        if (!isDraft && !"PENDING".equalsIgnoreCase(req.getStatus())
                && !"PENDING_PEER".equalsIgnoreCase(req.getStatus())) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Chỉ được phép tải lên hoặc thay đổi tệp minh chứng khi đơn đang chờ xử lý.");
        }

        if (bytes == null || bytes.length == 0) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(), "Tệp minh chứng không được để trống.");
        }
        if (bytes.length > MAX_ATTACHMENT_BYTES) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(), "Tệp minh chứng vượt quá dung lượng tối đa 5MB.");
        }
        if (originalFilename == null || originalFilename.isBlank()
                || originalFilename.trim().length() > 255
                || originalFilename.contains("..")
                || originalFilename.contains("/")
                || originalFilename.contains("\\")
                || originalFilename.indexOf('\0') >= 0) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Tên tệp minh chứng không hợp lệ (chứa ký tự đường dẫn hoặc path traversal).");
        }

        String detectedMime = evidenceStorage.detectRealMimeType(bytes);
        if (detectedMime == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Định dạng tệp minh chứng không hợp lệ. Chỉ chấp nhận tệp PDF, PNG hoặc JPG đúng chuẩn nội dung MIME.");
        }
        if (isDraft) {
            // ESS-178: hoàn tất nháp phải kiểm tra lại phân công hiện tại và mốc 48 giờ CAO MỚI.
            if (draftSession == null || !Objects.equals(draftSession.getId(), req.getSessionId())) {
                throw new BusinessException(HttpStatus.CONFLICT.value(),
                        "Đơn xin rút ca đã thay đổi, vui lòng tải lại.");
            }
            ExamSession session = draftSession;
            WithdrawalSectionPolicy.requireWithdrawable(session, req.getTeacherId(), sectionMutation);
            Invigilator original = invigilatorRepository.findById(req.getTeacherId())
                    .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giảng viên với ID: " + req.getTeacherId()));
            boolean originalAssigned = session.getInvigilators() != null
                    && session.getInvigilators().stream()
                            .anyMatch(i -> i != null && Objects.equals(i.getId(), original.getId()));
            if (!originalAssigned) {
                throw new BusinessException(HttpStatus.CONFLICT.value(),
                        "Giảng viên không còn được phân công coi ca này, không thể hoàn tất nháp.");
            }
            WithdrawalRosterPolicy.requireCompatibleLegacyRoster(session);
            if (req.getProposedSubstituteId() != null) {
                Invigilator substitute = invigilatorRepository.findById(req.getProposedSubstituteId())
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "Không tìm thấy giảng viên đề xuất với ID: " + req.getProposedSubstituteId()));
                if (!replacementCandidateService.isEligibleForSession(substitute, session, original)) {
                    throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                            "Giảng viên " + substitute.getFullName()
                                    + " không còn phù hợp để hoàn tất đơn đổi ca (HC-05/HC-06/HC-07).");
                }
                WithdrawalSectionPolicy.validateProspective(session, req.getTeacherId(), substitute, sectionMutation);
            }
            WithdrawalDeadlinePolicy.assertAtLeast48HoursBeforeExamByExamDate(
                    session, examTimeframeConfigRepository, LocalDateTime.now(clock));
        }

        String extension = evidenceStorage.extensionForMime(detectedMime);
        Path targetPath = evidenceStorage.saveAttachmentFile(requestId, bytes, extension);
        // Lưu đường dẫn tương đối để môi trường deploy/backup không phụ thuộc absolute path.
        String relativePath = evidenceStorage.uploadRoot().relativize(targetPath).toString().replace('\\', '/');
        registerEvidenceRollbackCleanup(relativePath);

        req.setAttachmentPath(relativePath);
        req.setAttachmentName(originalFilename.trim());
        req.setAttachmentMimeType(detectedMime);
        if (isDraft) {
            // Đơn nháp (đường JSON cũ) chỉ được chuyển sang chờ xử lý khi đã có minh chứng hợp lệ.
            req.setStatus(req.getProposedSubstituteId() != null ? "PENDING_PEER" : "PENDING");
        }
        withdrawRequestRepository.save(req);

        Map<String, String> info = new LinkedHashMap<>();
        info.put("fileName", req.getAttachmentName());
        info.put("mimeType", detectedMime);
        info.put("evidenceUrl", "/api/v1/mvc/withdrawals/" + requestId + "/evidence");
        return info;
    }

    private void refreshLockedRequest(WithdrawRequest request) {
        if (entityManager == null) {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException("Cannot verify the current withdrawal request in this transaction.");
            }
            // Direct, non-transactional unit instances do not have a persistence context.
            return;
        }
        // An outer transaction may already manage this object. A lock query can reuse
        // that identity without replacing old field values. Refresh while holding the
        // write lock before validation or any file/DB writes.
        entityManager.refresh(request, LockModeType.PESSIMISTIC_WRITE);
    }

    private void registerEvidenceRollbackCleanup(String relativePath) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == TransactionSynchronization.STATUS_ROLLED_BACK) {
                    evidenceStorage.deleteEvidence(relativePath);
                }
            }
        });
    }

    public LoadedAttachment load(Long requestId, String actorUsername, boolean isPrivileged) {
        WithdrawRequest req = withdrawRequestRepository.findById(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn xin rút ca với ID: " + requestId));
        assertAccess(req, actorUsername, isPrivileged);
        String rawPath = (req.getAttachmentPath() != null && !req.getAttachmentPath().isBlank())
                ? req.getAttachmentPath()
                : req.getEvidencePath();
        if (rawPath == null || rawPath.isBlank()) {
            throw new ResourceNotFoundException("Đơn xin rút ca #" + requestId + " chưa có tệp minh chứng đính kèm.");
        }
        try {
            // Path comes only from the authorized request record, never a GET parameter.
            Path uploadRoot = evidenceStorage.uploadRoot();
            Path raw = Paths.get(rawPath);
            Path stored = (raw.isAbsolute() ? raw : uploadRoot.resolve(raw)).normalize();
            if (!stored.startsWith(uploadRoot)) {
                throw missingEvidence();
            }
            Path realRoot = uploadRoot.toRealPath();
            Path resolved = stored.toRealPath();
            if (!resolved.startsWith(realRoot) || !Files.isRegularFile(resolved, LinkOption.NOFOLLOW_LINKS)) {
                throw missingEvidence();
            }
            byte[] content;
            try (var in = Files.newInputStream(resolved, LinkOption.NOFOLLOW_LINKS)) {
                content = in.readNBytes((int) MAX_ATTACHMENT_BYTES + 1);
            }
            if (content.length > MAX_ATTACHMENT_BYTES) {
                throw new BusinessException(HttpStatus.PAYLOAD_TOO_LARGE.value(),
                        "Tệp minh chứng vượt quá dung lượng tối đa 5MB.");
            }
            String mime = evidenceStorage.detectRealMimeType(content);
            String fileName = req.getAttachmentName();
            if (fileName == null || fileName.isBlank() || fileName.indexOf('/') >= 0
                    || fileName.indexOf('\\') >= 0 || fileName.chars().anyMatch(Character::isISOControl)) {
                fileName = resolved.getFileName().toString();
            }
            return new LoadedAttachment(content, mime != null ? mime : "application/octet-stream", fileName);
        } catch (InvalidPathException | NoSuchFileException ex) {
            throw missingEvidence();
        } catch (IOException ioe) {
            throw new BusinessException("Không thể đọc tệp minh chứng.");
        }
    }

    private ResourceNotFoundException missingEvidence() {
        return new ResourceNotFoundException("Tệp minh chứng không tồn tại trên hệ thống.");
    }

    private void assertAccess(WithdrawRequest req, String actorUsername, boolean isPrivileged) {
        if (isPrivileged) {
            return;
        }
        if (actorUsername == null || actorUsername.isBlank() || req.getTeacherId() == null) {
            throw new AccessDeniedException(
                    "Bạn không có quyền truy cập tệp minh chứng của đơn rút ca này.");
        }
        Invigilator owner = invigilatorRepository.findById(req.getTeacherId()).orElse(null);
        boolean isOwner = owner != null && (
                (owner.getTeacherCode() != null && owner.getTeacherCode().equalsIgnoreCase(actorUsername.trim()))
                        || (owner.getEmail() != null && owner.getEmail().equalsIgnoreCase(actorUsername.trim()))
        );
        if (!isOwner) {
            throw new AccessDeniedException(
                    "Bạn không có quyền truy cập tệp minh chứng của đơn rút ca thuộc giảng viên khác.");
        }
    }

    public record LoadedAttachment(byte[] bytes, String mimeType, String fileName) {
    }
}
