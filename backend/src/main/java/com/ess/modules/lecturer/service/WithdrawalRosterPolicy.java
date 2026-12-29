package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.schedule.entity.ExamSession;
import java.util.Objects;
import org.springframework.http.HttpStatus;

/** A one-for-one replacement cannot repair an invalid number of distinct assigned proctors. */
final class WithdrawalRosterPolicy {

    private WithdrawalRosterPolicy() {
    }

    static void requireCompatibleLegacyRoster(ExamSession session) {
        int needed = ExamStaffingPolicy.requiredForSession(session); // rejects unsupported persisted policy
        if (ExamStaffingPolicy.hasUnspecifiedFormat(session.getSubject())) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    ExamStaffingPolicy.unspecifiedFormatMessage(session.getSubject()));
        }
        if (!hasRequiredRoster(session)) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "[HC-04] Ca thi cần đúng " + needed
                            + " giám thị khác nhau. Liên hệ cán bộ khảo thí để điều chỉnh hoặc sinh lại lịch "
                            + "trước khi gửi hoặc xử lý đơn thay thế.");
        }
    }

    static boolean hasRequiredRoster(ExamSession session) {
        if (session.getSubject() == null || ExamStaffingPolicy.hasUnspecifiedFormat(session.getSubject())
                || session.getInvigilators() == null) return false;
        if (session.getExamSchedule() != null
                && !ExamStaffingPolicy.isSupportedPolicyVersion(session.getExamSchedule().getPolicyVersion())) return false;
        int needed = ExamStaffingPolicy.requiredForSession(session);
        return session.getInvigilators().size() == needed && session.getInvigilators().stream()
                .filter(Objects::nonNull).map(Invigilator::getId).filter(Objects::nonNull).distinct().count() == needed;
    }
}
