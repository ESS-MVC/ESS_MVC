package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.schedule.service.ConfiguredExamPlacement;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import com.ess.modules.constraint.service.ExamRoomPolicy;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.service.StudentScheduleCache;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Một luồng phê duyệt/từ chối duy nhất cho đơn rút/đổi ca (ESS-255/ESS-256/ESS-58),
 * dùng chung cho màn hình Khảo thí và API điều động cũ.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WithdrawalApprovalService {

    private final WithdrawRequestRepository withdrawRequestRepository;
    private final ExamSessionRepository examSessionRepository;
    private final InvigilatorRepository invigilatorRepository;
    private final LecturerBusyTimeRepository lecturerBusyTimeRepository;
    private final LifecycleSuccessAuditWriter decisionAuditWriter;
    private final WithdrawalEmailService withdrawalEmailService;
    private final ReplacementCandidateService replacementCandidateService;
    private final WithdrawalApprovalScheduleLock scheduleLock;
    private final ExamTimeframeConfigRepository examTimeframeConfigRepository;
    private StudentScheduleCache studentScheduleCache;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.ess.modules.solver.optimizer.SectionMutationGuard sectionMutation;

    private Hc07DepartmentPolicy hc07 = new Hc07DepartmentPolicy();

    @Autowired
    public void setHc07DepartmentPolicy(Hc07DepartmentPolicy hc07) {
        this.hc07 = hc07;
    }

    @Autowired(required = false)
    public void setStudentScheduleCache(StudentScheduleCache studentScheduleCache) {
        this.studentScheduleCache = studentScheduleCache;
    }

    private void evictStudentScheduleCacheAfterCommit() {
        if (studentScheduleCache != null) {
            studentScheduleCache.evictAfterCommit();
        }
    }

    private Clock clock = Clock.systemDefaultZone();

    void setClock(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public void approve(Long requestId, Long replacementInvigilatorId, String reviewerUsername) {
        if (sectionMutation != null && sectionMutation.enabled()) sectionMutation.lockBeforeReads();
        var lockedRoute = scheduleLock.lock(requestId);
        WithdrawRequest req = lockWithdrawRequestForUpdate(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn xin rút ca với ID: " + requestId));
        lockedRoute.requireRequestSession(req.getSessionId());
        if (!"PENDING".equalsIgnoreCase(req.getStatus())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Đơn xin rút ca này đã được xử lý trước đó (Trạng thái: " + req.getStatus() + ").");
        }
        if (replacementInvigilatorId == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(), "Vui lòng chọn giảng viên thay thế.");
        }

        // Only a no-nominee request may use the existing officer-choice flow.
        if (!hasConsistentNominationConsent(req)) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Đơn có thông tin xác nhận người thay thế không hợp lệ hoặc chưa được xác nhận.");
        }
        if (req.getProposedSubstituteId() != null
                && !Objects.equals(req.getProposedSubstituteId(), replacementInvigilatorId)) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Chỉ có thể duyệt giảng viên thay thế đã xác nhận yêu cầu này.");
        }

        // Khóa bi quan (SELECT ... FOR UPDATE) trên bản ghi GV thay thế để tuần tự hóa 2 giao dịch duyệt đồng thời cùng khung giờ (ESS-58)
        Invigilator replacement = lockInvigilatorForUpdate(replacementInvigilatorId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giảng viên thay thế với ID: " + replacementInvigilatorId));
        if (!replacement.isActive()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Giảng viên thay thế " + replacement.getFullName() + " hiện đang không hoạt động.");
        }

        ExamSession session = examSessionRepository.findByIdForUpdate(req.getSessionId())
                .or(() -> examSessionRepository.findById(req.getSessionId()))
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy ca thi với ID: " + req.getSessionId()));
        lockedRoute.requireParent(session);
        WithdrawalSectionPolicy.requireWithdrawable(session, req.getTeacherId(), sectionMutation);
        if (session.getExamDate() != null && session.getExamDate().isBefore(LocalDate.now(clock))) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(), "Ca thi đã diễn ra, không thể duyệt đơn rút ca.");
        }
        WithdrawalRosterPolicy.requireCompatibleLegacyRoster(session);
        Invigilator original = invigilatorRepository.findById(req.getTeacherId()).orElse(null);

        // Kiểm tra định mức max_duty_slots (HC-05) trong phạm vi lịch thi hiện tại
        Long scheduleId = session.getExamSchedule() != null ? session.getExamSchedule().getId() : null;
        long currentAssignedSlots = scheduleId != null
                ? examSessionRepository.countByExamScheduleIdAndInvigilatorId(scheduleId, replacementInvigilatorId)
                : examSessionRepository.countByInvigilatorId(replacementInvigilatorId);
        if (replacement.getMaxDutySlots() > 0 && currentAssignedSlots >= replacement.getMaxDutySlots()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Giảng viên " + replacement.getFullName() + " đã đạt định mức tối đa "
                            + replacement.getMaxDutySlots() + " ca coi thi (HC-05).");
        }

        // Kiểm tra trùng lịch bận (HC-05)
        boolean hasBusy = lecturerBusyTimeRepository.findAll().stream()
                .anyMatch(bt -> Objects.equals(bt.getTeacherId(), replacementInvigilatorId)
                        && Objects.equals(bt.getBusyDate(), session.getExamDate())
                        && bt.getBusySlot() == session.getTimeSlot());
        if (hasBusy) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Giảng viên " + replacement.getFullName() + " đã báo bận vào ca thi này (HC-05).");
        }

        // Không thay bằng giám thị đã có trong phòng, để giữ định mức HC-04.
        boolean alreadyInSameSession = session.getInvigilators() != null && session.getInvigilators().stream()
                .anyMatch(i -> Objects.equals(i.getId(), replacementInvigilatorId));
        if (alreadyInSameSession) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Giảng viên " + replacement.getFullName() + " hiện đang coi thi trong chính phòng này, không thể thay thế (HC-04).");
        }

        // ESS-178: trùng ca trên MỌI lịch PUBLISHED, không chỉ lịch hiện tại.
        if (!replacementCandidateService.isAvailableForSession(replacement, session, original)) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Giảng viên " + replacement.getFullName()
                            + " đang coi thi phòng khác trong cùng ca hoặc đã hết định mức (HC-05).");
        }

        // Validate the proposed complete pair against the subject, not the departing lecturer.
        Subject subject = session.getSubject();
        if (subject != null) {
            var requirement = hc07.resolve(subject);
            if (requirement.unresolved()) {
                throw new BusinessException(HttpStatus.CONFLICT.value(), requirement.unresolvedMessage(subject));
            }
            if (session.getInvigilators() != null) {
                for (Invigilator invigilator : session.getInvigilators()) {
                    if (Objects.equals(invigilator.getId(), req.getTeacherId())) {
                        continue;
                    }
                    assertReplacementCompatible(subject, original, invigilator, requirement);
                    if (!requirement.matchesPair(invigilator, replacement)) {
                        throw new BusinessException(HttpStatus.BAD_REQUEST.value(), requirement.mismatchMessage(subject));
                    }
                }
            }
            assertReplacementCompatible(subject, original, replacement, requirement);
        }

        boolean originalAssigned = session.getInvigilators() != null && session.getInvigilators().stream()
                .anyMatch(i -> Objects.equals(i.getId(), req.getTeacherId()));
        if (!originalAssigned) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Giảng viên xin rút hiện không còn trong danh sách coi thi của ca này.");
        }

        // Validate the projected HC-04 staffing before changing managed entities.
        var proposedInvigilatorIds = new ArrayList<Long>();
        for (Invigilator assigned : session.getInvigilators()) {
            if (!Objects.equals(assigned.getId(), req.getTeacherId())) {
                proposedInvigilatorIds.add(assigned.getId());
            }
        }
        proposedInvigilatorIds.add(replacement.getId());
        int requiredProctors = ExamStaffingPolicy.requiredForSession(session);
        if (proposedInvigilatorIds.size() != requiredProctors || proposedInvigilatorIds.stream()
                .filter(Objects::nonNull).distinct().count() != requiredProctors) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Ca thi phải có đúng " + requiredProctors
                            + " giám thị khác nhau sau khi thay thế (HC-04).");
        }

        requirePlacementWithinSchedule(session);
        Long priorDirectTeacher=session.getDirectTeacherIdSnapshot();
        Long nextDirectTeacher=priorDirectTeacher;
        if (com.ess.modules.solver.optimizer.SectionScheduleGuard.isSectionPolicy(session.getExamSchedule())) {
            if (sectionMutation==null || !sectionMutation.enabled())
                throw new BusinessException(HttpStatus.CONFLICT.value(),"Chưa kích hoạt guard thay giám thị V2.");
            var prospective=new ArrayList<>(session.getInvigilators().stream()
                    .filter(i->!Objects.equals(i.getId(),req.getTeacherId())).toList());
            prospective.add(replacement);
            nextDirectTeacher = sectionMutation.validateReplacement(session, prospective);
            if (!Objects.equals(nextDirectTeacher, priorDirectTeacher)) {
                throw new BusinessException(HttpStatus.CONFLICT.value(),
                        "Điều động không được thay đổi giảng viên trực tiếp đã chốt.");
            }
        }
        var beforeInvigilatorIds = session.getInvigilators().stream().map(Invigilator::getId).toList();
        // Thay thế một chiều: gỡ giám thị xin rút, gán giám thị mới trong cùng giao dịch.
        session.getInvigilators().removeIf(i -> Objects.equals(i.getId(), req.getTeacherId()));
        if (session.getInvigilators().stream().noneMatch(i -> Objects.equals(i.getId(), replacementInvigilatorId))) {
            session.getInvigilators().add(replacement);
        }
        session.setDirectTeacherIdSnapshot(nextDirectTeacher);
        session.setStatus("ADJUSTED");
        examSessionRepository.save(session);
        evictStudentScheduleCacheAfterCommit();

        req.setStatus("APPROVED");
        req.setAssignedInvigilatorId(replacementInvigilatorId);
        req.setReviewedBy(reviewerUsername != null ? reviewerUsername : "exam_officer");
        withdrawRequestRepository.save(req);

        Map<String, Object> before = new LinkedHashMap<>();
        before.put("status", "PENDING");
        before.put("teacherId", req.getTeacherId());
        before.put("proposedSubstituteId", req.getProposedSubstituteId());
        before.put("invigilatorIds", beforeInvigilatorIds);
        if (com.ess.modules.solver.optimizer.SectionScheduleGuard.isSectionPolicy(session.getExamSchedule())) before.put("directTeacherId",priorDirectTeacher);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", req.getStatus());
        after.put("teacherId", req.getTeacherId());
        after.put("assignedInvigilatorId", replacementInvigilatorId);
        after.put("sessionId", session.getId());
        after.put("invigilatorIds", List.copyOf(proposedInvigilatorIds));
        if (com.ess.modules.solver.optimizer.SectionScheduleGuard.isSectionPolicy(session.getExamSchedule())) after.put("directTeacherId",nextDirectTeacher);
        decisionAuditWriter.recordDiff("APPROVE_WITHDRAW", "WithdrawRequest#" + requestId, before, after);

        withdrawalEmailService.sendApprovalEmails(req, session, original, replacement);
    }

    @Transactional(rollbackFor = Exception.class)
    public void reject(Long requestId, String reason, String reviewerUsername) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Vui lòng nhập lý do từ chối đơn xin đổi ca coi thi.");
        }
        WithdrawRequest req = lockWithdrawRequestForUpdate(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn xin rút ca với ID: " + requestId));
        if (!"PENDING".equalsIgnoreCase(req.getStatus())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Đơn xin rút ca này đã được xử lý trước đó (Trạng thái: " + req.getStatus() + ").");
        }

        String previousReviewNote = req.getReviewNote();
        req.setStatus("REJECTED");
        req.setReviewNote(reason.trim());
        req.setReviewedBy(reviewerUsername != null ? reviewerUsername : "exam_officer");
        withdrawRequestRepository.save(req);

        Map<String, Object> before = new LinkedHashMap<>();
        before.put("status", "PENDING");
        before.put("reviewNote", previousReviewNote);
        before.put("reason", null);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", req.getStatus());
        after.put("reviewNote", req.getReviewNote());
        after.put("reason", reason.trim());
        after.put("reviewedBy", req.getReviewedBy());
        decisionAuditWriter.recordDiff("REJECT_WITHDRAW", "WithdrawRequest#" + requestId, before, after);

        ExamSession session = examSessionRepository.findById(req.getSessionId()).orElse(null);
        Invigilator original = invigilatorRepository.findById(req.getTeacherId()).orElse(null);
        withdrawalEmailService.sendRejectionEmail(req, session, original, reason.trim());
    }

    static boolean hasConsistentNominationConsent(WithdrawRequest request) {
        return (request.getProposedSubstituteId() == null) == (request.getPeerConfirmedAt() == null);
    }

    private void requirePlacementWithinSchedule(ExamSession session) {
        // Approval changes a proctor, not the original room or date. Do not preserve an invalid placement.
        var need = ExamRoomPolicy.roomNeed(session.getSubject());
        if (!ExamRoomPolicy.roomMatches(need, session.getRoom())) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "[HC-08] Phòng thi hiện tại không phù hợp với yêu cầu của môn thi.");
        }
        var schedule = session.getExamSchedule();
        var date = session.getExamDate();
        // Match drag/publication on the schedule's own persisted bounds, not a different term's calendar.
        if (schedule != null && date != null && schedule.getStartDate() != null && schedule.getEndDate() != null
                && (date.isBefore(schedule.getStartDate()) || date.isAfter(schedule.getEndDate()))) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "[HC-09] Ngày thi nằm ngoài khoảng thời gian của lịch thi.");
        }

        // Use the same official current configuration and HC-09 rules as drag/drop and publication.
        var timeframe = examTimeframeConfigRepository.findTopByOrderByIdDesc().orElse(null);
        var conflicts = ConfiguredExamPlacement.conflictsForExistingSession(timeframe, session);
        if (!conflicts.isEmpty()) {
            throw new BusinessException(HttpStatus.CONFLICT.value(), conflicts.getFirst().getDescription());
        }
    }

    private void assertReplacementCompatible(
            Subject subject,
            Invigilator original,
            Invigilator candidate,
            Hc07DepartmentPolicy.Requirement requirement
    ) {
        if (SubjectPolicy.resolveResponsibleSolverFacultyId(subject) == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(), SubjectPolicy.unresolvedFacultyMessage(subject));
        }
        if (SubjectPolicy.isRequiredFacultyUnverified(subject, candidate)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "[HC-06] Chưa xác minh được Khoa của một giám thị cho môn '" + subject.getSubjectName() + "'.");
        }
        if (!SubjectPolicy.matchesFacultyForSubject(subject, candidate, original)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Môn '" + subject.getSubjectName() + "' yêu cầu giảng viên thay thế thuộc đúng Khoa phụ trách môn (HC-06).");
        }
        if (!requirement.matches(candidate)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    requirement.mismatchMessage(subject));
        }
    }

    private Optional<WithdrawRequest> lockWithdrawRequestForUpdate(Long requestId) {
        Optional<WithdrawRequest> locked = withdrawRequestRepository.findByIdForUpdate(requestId);
        return locked.isPresent() ? locked : withdrawRequestRepository.findById(requestId);
    }

    private Optional<Invigilator> lockInvigilatorForUpdate(Long invigilatorId) {
        Optional<Invigilator> locked = invigilatorRepository.findByIdForUpdate(invigilatorId);
        return locked.isPresent() ? locked : invigilatorRepository.findById(invigilatorId);
    }

}
