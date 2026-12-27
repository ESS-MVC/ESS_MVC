package com.ess.modules.schedule.proposal;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;

/** Thin integration boundary for existing scheduling lifecycle transactions. */
@Component
@RequiredArgsConstructor
public class CoProposalLifecycleHook {
    private final ScheduleTimeBlockService timeBlocks;
    private final ExamScheduleRepository schedules;
    private final ExamSessionRepository sessions;
    private final CoInvigilationProposalRepository proposals;
    private final CoInvigilationProposalService workflow;

    /**
     * Caller MUST invoke this before any existing parent/session/resource lock
     * or ordinary DB reads, even for a legacy DRAFT. Then retain gate to commit.
     */
    @Transactional(propagation=Propagation.MANDATORY)
    public void lockBeforeReads() { timeBlocks.lockForMutation(); }

    /** Parent already locked by deleteSession; lock child before proposal rows. */
    @Transactional(propagation=Propagation.MANDATORY,rollbackFor=Exception.class)
    public ExamSession beforeDeleteLockedSession(Long scheduleId,Long sessionId) {
        requireDraft(scheduleId);
        var session=lockChild(scheduleId,sessionId);
        workflow.beforeDeleteLockedDraftSession(session);
        return session;
    }

    /**
     * Parent already locked by official-selection or submission workflow.
     * No deletion of archived schedules or terminal proposals. Only open
     * proposals are made stale, retaining rows and audit.
     */
    @Transactional(propagation=Propagation.MANDATORY,rollbackFor=Exception.class)
    public void beforeCloseLockedDraft(Long scheduleId,String resultingState) {
        if (!"ARCHIVED".equals(resultingState) && !"PENDING_APPROVAL".equals(resultingState))
            throw conflict("Trạng thái đóng nháp không được hỗ trợ.");
        requireDraft(scheduleId);
        var ids=proposals.findOpenSessionIdsBySchedule(scheduleId).stream().distinct().sorted().toList();
        for (Long id:ids) {
            var session=lockChild(scheduleId,id);
            workflow.beforeCloseLockedDraftSession(session,resultingState);
        }
    }

    private void requireDraft(Long id) {
        if (id==null) throw conflict("Thiếu mã phương án.");
        var state=schedules.lockPublicationState(id).orElseThrow(()->conflict("Phương án đã thay đổi."));
        if (!"DRAFT".equalsIgnoreCase(state.getStatus()) || state.getLockedFlag()==null || state.getLockedFlag().intValue()!=0)
            throw conflict("Không được dọn đề xuất của lịch đã khóa hoặc không phải bản nháp.");
    }
    private ExamSession lockChild(Long scheduleId,Long sessionId) {
        var child=sessions.findByIdForUpdate(sessionId).orElseThrow(()->conflict("Ca thi đã thay đổi."));
        if (child.getExamSchedule()==null || !Objects.equals(scheduleId,child.getExamSchedule().getId())
                || child.getExamSchedule().isLocked() || !"DRAFT".equalsIgnoreCase(child.getExamSchedule().getStatus()))
            throw conflict("Ca thi không còn thuộc phương án nháp đang khóa.");
        return child;
    }
    private static BusinessException conflict(String message) {return new BusinessException(409,message);}
}
