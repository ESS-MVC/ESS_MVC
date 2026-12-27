package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.solver.optimizer.SectionMutationGuard;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class WithdrawalSectionPolicyTest {
    private final SectionMutationGuard guard = mock(SectionMutationGuard.class);
    private final Invigilator direct = Invigilator.builder().id(101L).build();
    private final Invigilator other = Invigilator.builder().id(102L).build();
    private final Invigilator candidate = Invigilator.builder().id(103L).build();

    @Test void directTeacherCannotWithdrawEvenWithAnotherPotentialTeacher() {
        when(guard.enabled()).thenReturn(true);
        var session = session(2, 101L, "PRACTICAL", List.of(direct, other));
        assertThatThrownBy(() -> WithdrawalSectionPolicy.validateProspective(session, 101L, candidate, guard))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("giảng viên trực tiếp");
        verify(guard, never()).validateReplacement(any(), any());
    }

    @Test void secondTeacherReplacementMustPassAuthoritativeGuardWithSameAnchor() {
        when(guard.enabled()).thenReturn(true);
        var session = session(2, 101L, "ORAL", List.of(direct, other));
        when(guard.validateReplacement(session, List.of(direct, candidate))).thenReturn(101L);
        WithdrawalSectionPolicy.validateProspective(session, 102L, candidate, guard);
        verify(guard).validateReplacement(session, List.of(direct, candidate));
    }

    @Test void guardCannotChangeAnchorOrAcceptItsLoss() {
        when(guard.enabled()).thenReturn(true);
        var session = session(2, 101L, "ORAL", List.of(direct, other));
        when(guard.validateReplacement(session, List.of(direct, candidate))).thenReturn(103L);
        assertThatThrownBy(() -> WithdrawalSectionPolicy.validateProspective(session, 102L, candidate, guard))
                .isInstanceOf(BusinessException.class).hasMessageContaining("không được thay đổi");
        assertThat(WithdrawalSectionPolicy.mayWithdraw(session(2, 999L, "PRACTICAL", List.of(direct, other)), 102L, guard))
                .isFalse();
    }

    @Test void v2DisabledOrMissingDirectTeacherFailsClosedButV1RemainsCompatible() {
        var v2 = session(2, 101L, "PRACTICAL", List.of(direct, other));
        assertThat(WithdrawalSectionPolicy.mayWithdraw(v2, 102L, null)).isFalse();
        assertThat(WithdrawalSectionPolicy.mayWithdraw(v2, 102L, guard)).isFalse();
        when(guard.enabled()).thenReturn(true);
        assertThat(WithdrawalSectionPolicy.mayWithdraw(session(2, null, "PRACTICAL", List.of(direct, other)), 102L, guard))
                .isFalse();
        var legacy = session(1, null, "PRACTICAL", List.of(direct, other));
        assertThat(WithdrawalSectionPolicy.mayWithdraw(legacy, 101L, null)).isTrue();
        WithdrawalSectionPolicy.validateProspective(legacy, 101L, candidate, null);
    }

    @Test void mutationLockParticipatesOnlyWhenFeatureEnabled() {
        WithdrawalSectionPolicy.lockBeforeReads(guard);
        verify(guard, never()).lockBeforeReads();
        when(guard.enabled()).thenReturn(true);
        WithdrawalSectionPolicy.lockBeforeReads(guard);
        verify(guard).lockBeforeReads();
    }

    @Test void historicalScheduleCannotAcquireReplacementInWiredMvcRuntime() {
        var legacy = session(1, null, "ORAL", List.of(direct, other));
        assertThat(WithdrawalSectionPolicy.mayWithdraw(legacy, 101L, guard)).isFalse();
        assertThatThrownBy(() -> WithdrawalSectionPolicy.validateProspective(legacy, 101L, candidate, guard))
                .isInstanceOf(BusinessException.class);
        verify(guard, never()).validateReplacement(any(),any());
    }

    private ExamSession session(int policy, Long directTeacher, String format, List<Invigilator> team) {
        return ExamSession.builder().examSchedule(ExamSchedule.builder().policyVersion(policy).build())
                .subject(Subject.builder().examFormat(format).build())
                .directTeacherIdSnapshot(directTeacher).invigilators(team).build();
    }
}
