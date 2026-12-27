package com.ess.modules.schedule.proposal;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.service.ReplacementCandidateService;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.solver.optimizer.SectionMutationGuard;
import com.ess.modules.solver.optimizer.SectionScheduleGuard;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Design C integration. Outer proposal transaction must hold the shared
 * policy/time-block mutation gate FIRST, then parent/session and proposal locks.
 * Activated only when all V2 mutation paths are integrated and verified.
 */
@Component
@ConditionalOnProperty(name="app.section-policy.mutation-ready", havingValue="true")
@RequiredArgsConstructor
public class SectionCoProposalApplication implements CoProposalApplication {
    private final SectionMutationGuard guard;
    private final InvigilatorRepository invigilators;
    private final ReplacementCandidateService availability;

    @Override
    @Transactional(propagation=Propagation.MANDATORY,rollbackFor=Exception.class)
    public void applyLocked(ExamSession session,long retainedDirectTeacherId,long replacementInvigilatorId) {
        List<Invigilator> next=qualifiedTeam(session,retainedDirectTeacherId,replacementInvigilatorId);
        session.getInvigilators().removeIf(i->!Objects.equals(i.getId(),retainedDirectTeacherId));
        session.getInvigilators().add(next.get(1));
        session.setStatus("ADJUSTED");
    }
    @Override
    @Transactional(propagation=Propagation.MANDATORY,rollbackFor=Exception.class)
    public void validateLocked(ExamSession session,long retainedDirectTeacherId,long replacementInvigilatorId) {
        qualifiedTeam(session,retainedDirectTeacherId,replacementInvigilatorId);
    }
    private List<Invigilator> qualifiedTeam(ExamSession session,long retainedDirectTeacherId,long replacementInvigilatorId) {
        if (!SectionScheduleGuard.isSectionPolicy(session.getExamSchedule())
                || !"DRAFT".equals(session.getExamSchedule().getStatus()) || session.getExamSchedule().isLocked()
                || !Objects.equals(session.getDirectTeacherIdSnapshot(),retainedDirectTeacherId)
                || session.getInvigilators()==null || session.getInvigilators().size()!=2
                || retainedDirectTeacherId==replacementInvigilatorId)
            throw conflict("Ca TH/VĐ không còn phù hợp để áp dụng đề xuất.");
        var oldTeam=session.getInvigilators();
        Invigilator direct=oldTeam.stream().filter(i->i!=null && Objects.equals(i.getId(),retainedDirectTeacherId))
                .findFirst().orElseThrow(()->conflict("Không còn giảng viên trực tiếp trong ca."));
        Invigilator leaving=oldTeam.stream().filter(i->i!=null && !Objects.equals(i.getId(),retainedDirectTeacherId))
                .findFirst().orElseThrow(()->conflict("Không xác định được người đồng coi cũ."));
        if (Objects.equals(leaving.getId(),replacementInvigilatorId)) throw conflict("Người được đề xuất đã có trong ca.");
        // A current candidate row lock is also used by the legacy replacement service.
        Invigilator candidate=invigilators.findByIdForUpdate(replacementInvigilatorId)
                .orElseThrow(()->conflict("Không còn giảng viên được đề xuất."));
        // Preserve the existing effective-schedule availability rule as well as the
        // V2 actual-time, interval-block, cross-scope quota and all-nine checks.
        if (!candidate.isActive() || !availability.isEligibleForSession(candidate,session,leaving))
            throw conflict("Người đồng coi không đủ điều kiện về chuyên môn, lịch bận hoặc định mức.");
        List<Invigilator> prospective=List.of(direct,candidate);
        Long anchor=guard.validateReplacement(session,prospective);
        if (!Objects.equals(anchor,retainedDirectTeacherId))
            throw conflict("Không được thay đổi giảng viên trực tiếp đã xác nhận.");
        // Only after complete validation; no independent save/commit, no change of
        // exam room, slot, date, student registrations or seat numbers.
        return prospective;
    }
    private static BusinessException conflict(String detail) {return new BusinessException(409,detail);}
}
