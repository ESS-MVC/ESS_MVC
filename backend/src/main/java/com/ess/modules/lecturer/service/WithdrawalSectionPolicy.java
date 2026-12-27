package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.solver.optimizer.SectionMutationGuard;
import com.ess.modules.solver.optimizer.SectionScheduleGuard;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.Objects;

/** V2 one-way withdrawals preserve the explicit direct-teacher snapshot.
 * Until the group approves a separate anchor-transfer policy, the direct teacher
 * cannot withdraw even if another direct teacher happens to be on the roster.
 */
final class WithdrawalSectionPolicy {
    private WithdrawalSectionPolicy() {}

    static void lockBeforeReads(SectionMutationGuard guard) {
        // Active V2 policy uses the same global gate as scheduling and data writers.
        // Do this before any reads/locks even when the target's policy is still unknown.
        if (guard != null && guard.enabled()) guard.lockBeforeReads();
    }

    static boolean mayWithdraw(ExamSession session, Long leavingId, SectionMutationGuard guard) {
        if (session == null) return true; // optional candidate lookup without a target
        if (!SectionScheduleGuard.isSectionPolicy(session.getExamSchedule())) return guard == null;
        if (guard == null || !guard.enabled() || leavingId == null || session.getSubject() == null) return false;
        if (!SubjectPolicy.isPracticalOrOral(session.getSubject())) return true;
        Long anchor = session.getDirectTeacherIdSnapshot();
        return anchor != null && !Objects.equals(anchor, leavingId) && session.getInvigilators() != null
                && session.getInvigilators().stream()
                    .anyMatch(i -> i != null && Objects.equals(i.getId(), anchor));
    }

    static void requireWithdrawable(ExamSession session, Long leavingId, SectionMutationGuard guard) {
        if (session == null || !mayWithdraw(session, leavingId, guard)) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Không thể điều động: ca thi V2 thiếu thông tin hoặc chưa mở guard, hoặc giảng viên trực tiếp giảng dạy đang được bảo toàn. Cần xếp lại ca theo quy trình được phê duyệt.");
        }
    }

    /** Must be invoked in the mutation transaction after the common gate and session lock.
     * Existing HC checks are still required; this adds all V2 roster/time/snapshot checks.
     */
    static void validateProspective(ExamSession session, Long leavingId, Invigilator replacement,
            SectionMutationGuard guard) {
        requireWithdrawable(session, leavingId, guard);
        if (!SectionScheduleGuard.isSectionPolicy(session.getExamSchedule())) return;
        if (replacement == null) return;
        var team = new ArrayList<>(session.getInvigilators().stream()
                .filter(i -> !Objects.equals(i.getId(), leavingId)).toList());
        team.add(replacement);
        Long anchor = guard.validateReplacement(session, team);
        if (!Objects.equals(anchor, session.getDirectTeacherIdSnapshot())) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Điều động không được thay đổi giảng viên trực tiếp đã chốt.");
        }
    }
}
