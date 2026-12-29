package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import com.ess.modules.room.entity.Room;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.ess.modules.solver.optimizer.SectionMutationGuard;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class WithdrawalApprovalRosterRegressionTest {

    @Test
    void approvalForALockedPublishedScheduleLeavesTwoAssignmentsIntact() {
        assertApprovalRejectedByScheduleState("PUBLISHED", true);
    }

    @Test
    void approvalForLegacyPublishedScheduleWithFalseLockFlagLeavesTwoAssignmentsIntact() {
        assertApprovalRejectedByScheduleState("PUBLISHED", false);
    }

    @Test
    void approvalForDraftScheduleWithoutExplicitLockFlagLeavesTwoAssignmentsIntact() {
        assertApprovalRejectedByScheduleState("DRAFT", null);
    }

    private void assertApprovalRejectedByScheduleState(String status, Boolean locked) {
        Fixture f = fixture(List.of(1L, 2L));
        f.session.setExamSchedule(ExamSchedule.builder().id(7L).status(status).isLocked(Boolean.TRUE.equals(locked)).build());
        when(f.schedules.lockAndFetchScheduleState(7L)).thenReturn(List.<Object[]>of(new Object[]{status, locked}));

        BusinessException ex = assertThrows(BusinessException.class, () -> f.service.approve(20L, 9L, "officer"));

        assertEquals(409, ex.getCode());
        assertEquals(List.of(1L, 2L), f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("SCHEDULED", f.session.getStatus());
        assertEquals("PENDING", f.request.getStatus());
        assertNull(f.request.getAssignedInvigilatorId());
        assertNull(f.request.getReviewedBy());
        verify(f.schedules).lockAndFetchScheduleState(7L);
        verify(f.sessions, never()).findByIdForUpdate(anyLong());
        verify(f.requests, never()).findByIdForUpdate(any());
        verify(f.sessions, never()).save(any());
        verify(f.requests, never()).save(any());
        verifyNoInteractions(f.audit, f.mail);
    }

    @Test
    void v2ApprovalWithoutSectionMutationGuardFailsClosed() {
        Fixture f = fixture(List.of(1L, 2L));
        f.session.getExamSchedule().setPolicyVersion(2);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> f.service.approve(20L, 9L, "officer"));
        assertEquals(409, ex.getCode());
        assertEquals(List.of(1L, 2L), f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("SCHEDULED", f.session.getStatus());
        assertEquals("PENDING", f.request.getStatus());
        assertNull(f.request.getAssignedInvigilatorId());
        assertNull(f.request.getReviewedBy());
        verify(f.sessions, never()).save(any());
        verify(f.requests, never()).save(any());
        verifyNoInteractions(f.audit, f.mail);
    }

    @Test
    void selectingTheOtherAlreadyAssignedProctorLeavesTheValidPairIntact() {
        assertRejected(List.of(1L, 9L));
    }

    @Test
    void oneAssignedProctorCannotBePreservedAsAnInvalidApproval() {
        assertRejected(List.of(1L));
    }

    @Test
    void threeAssignedProctorsCannotBePreservedAsAnInvalidApproval() {
        assertRejected(List.of(1L, 2L, 3L));
    }

    @Test
    void twoEntriesWithTheSameProctorDoNotCountAsTwoDistinctAssignments() {
        assertRejected(List.of(1L, 1L));
    }

    @Test
    void generalWrittenSingleProctorCanBeReplacedOneWay() {
        Fixture f = fixture(List.of(1L));
        f.session.setSubject(Subject.builder().subjectCode("GENERAL").subjectName("Môn đại cương giả lập")
                .isGeneral(true).faculty("CNTT").examFormat("MULTIPLE_CHOICE").build());

        f.service.approve(20L, 9L, "officer");

        assertEquals(List.of(9L), f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("APPROVED", f.request.getStatus());
        verify(f.audit).recordDiff(eq("APPROVE_WITHDRAW"), eq("WithdrawRequest#20"), any(), any());
    }

    @Test
    void historicalGeneralWrittenPairIsNotSilentlyShrunkDuringReplacement() {
        Fixture f = fixture(List.of(1L, 2L));
        f.session.setSubject(Subject.builder().subjectCode("GENERAL").subjectName("Môn đại cương giả lập")
                .isGeneral(true).faculty("CNTT").examFormat("MULTIPLE_CHOICE").build());

        BusinessException ex = assertThrows(BusinessException.class, () -> f.service.approve(20L, 9L, "officer"));

        assertEquals(409, ex.getCode());
        assertTrue(ex.getMessage().contains("HC-04"));
        assertEquals(List.of(1L, 2L), f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("PENDING", f.request.getStatus());
        verify(f.sessions, never()).save(any());
        verify(f.requests, never()).save(any());
        verifyNoInteractions(f.audit, f.mail);
    }

    private SectionMutationGuard configureMcq(Fixture f, int version) {
        f.session.getExamSchedule().setPolicyVersion(version);
        f.session.setSubject(Subject.builder().subjectCode("GENERAL").subjectName("Môn trắc nghiệm")
                .isGeneral(true).faculty("CNTT").examFormat("MULTIPLE_CHOICE").defaultDuration(60).build());
        f.session.getInvigilators().forEach(inv -> inv.setDepartmentId(9L));
        var guard = mock(SectionMutationGuard.class);
        when(guard.enabled()).thenReturn(true);
        ReflectionTestUtils.setField(f.service, "sectionMutation", guard);
        return guard;
    }

    @ParameterizedTest
    @CsvSource({"2,1", "3,2"})
    void campusMcqApprovalRetainsSnapshotCountAndAllowsSameDepartment(int version, int expected) {
        Fixture f = fixture(expected == 1 ? List.of(1L) : List.of(1L, 2L));
        var guard = configureMcq(f, version);
        // Non-practical SectionScheduleGuard.requireTeachingTeam returns null (not Mockito's default Long 0).
        when(guard.validateReplacement(eq(f.session), anyList())).thenReturn((Long) null);
        assertNull(f.session.getDirectTeacherIdSnapshot());
        assertTrue(WithdrawalRosterPolicy.hasRequiredRoster(f.session));
        f.service.approve(20L, 9L, "officer");
        assertNull(f.session.getDirectTeacherIdSnapshot());

        var expectedTeam = expected == 1 ? List.of(9L) : List.of(2L, 9L);
        assertEquals(expectedTeam, f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals(expected, f.session.getInvigilators().stream().map(Invigilator::getId).distinct().count());
        assertTrue(f.session.getInvigilators().stream().allMatch(i -> Long.valueOf(9L).equals(i.getDepartmentId())));
        assertEquals(version, f.session.getExamSchedule().getPolicyVersion());
        assertEquals("APPROVED", f.request.getStatus());
        verify(guard).validateReplacement(eq(f.session), argThat(team ->
                team.stream().map(Invigilator::getId).toList().equals(expectedTeam)));
        verify(f.sessions).save(f.session);
        verify(f.requests).save(f.request);
        verify(f.audit).recordDiff(eq("APPROVE_WITHDRAW"), eq("WithdrawRequest#20"), any(), any());
        verify(f.mail).sendApprovalEmails(eq(f.request), eq(f.session), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "1,1", "1,2,3", "1,9"})
    void mcq2CannotApproveMissingDuplicateOrAlreadyAssignedRoster(String ids) {
        var before = java.util.Arrays.stream(ids.split(",")).map(Long::valueOf).toList();
        Fixture f = fixture(before);
        var guard = configureMcq(f, 3);
        var ex = assertThrows(BusinessException.class, () -> f.service.approve(20L, 9L, "officer"));
        assertEquals(409, ex.getCode());
        assertTrue(ex.getMessage().contains("HC-04"));
        assertEquals(before, f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("PENDING", f.request.getStatus());
        verify(guard, never()).validateReplacement(any(), any());
        verify(f.sessions, never()).save(any());
        verify(f.requests, never()).save(any());
        verifyNoInteractions(f.audit, f.mail);
    }

    @Test
    void mcq2DoesNotWaiveFacultyRequirementForReplacement() {
        Fixture f = fixture(List.of(1L, 2L));
        var guard = configureMcq(f, 3);
        f.session.getSubject().setGeneral(false);
        f.session.getSubject().setFaculty("Công nghệ Thông tin");
        f.session.getInvigilators().forEach(i -> i.setFacultyId(1L));
        f.nominee.setFacultyId(2L);
        var ex = assertThrows(BusinessException.class, () -> f.service.approve(20L, 9L, "officer"));
        assertTrue(ex.getMessage().contains("HC-06"));
        assertEquals(List.of(1L, 2L), f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        verify(guard, never()).validateReplacement(any(), any());
        verify(f.sessions, never()).save(any());
        verify(f.requests, never()).save(any());
        verifyNoInteractions(f.audit, f.mail);
    }

    @Test
    void unsupportedPolicyDoesNotBecomeMcq1DuringWithdrawal() {
        Fixture f = fixture(List.of(1L));
        configureMcq(f, 99);
        assertFalse(WithdrawalRosterPolicy.hasRequiredRoster(f.session));
        assertEquals(409, assertThrows(BusinessException.class,
                () -> WithdrawalRosterPolicy.requireCompatibleLegacyRoster(f.session)).getCode());
        assertEquals(409, assertThrows(BusinessException.class,
                () -> f.service.approve(20L, 9L, "officer")).getCode());
        verify(f.sessions, never()).save(any());
        verify(f.requests, never()).save(any());
        verifyNoInteractions(f.audit, f.mail);
    }

    @Test
    void validTwoProctorApprovalReplacesOnlyTheRequesterAndRecordsOneDecision() {
        Fixture f = fixture(List.of(1L, 2L));

        f.service.approve(20L, 9L, "officer");

        assertEquals(List.of(2L, 9L), f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("ADJUSTED", f.session.getStatus());
        assertEquals("APPROVED", f.request.getStatus());
        assertEquals(9L, f.request.getAssignedInvigilatorId());
        var order = inOrder(f.requests, f.sessions, f.schedules);
        order.verify(f.requests).findSessionIdByRequestId(20L);
        order.verify(f.sessions).findScheduleIdBySessionId(100L);
        order.verify(f.schedules).lockAndFetchScheduleState(7L);
        order.verify(f.sessions).findByIdForUpdate(100L);
        order.verify(f.requests).findByIdForUpdate(20L);
        order.verify(f.sessions).findByIdForUpdate(100L);
        verify(f.sessions, never()).findByIdForUpdate(20L);
        verify(f.sessions).save(f.session);
        verify(f.requests).save(f.request);
        verify(f.audit).recordDiff(eq("APPROVE_WITHDRAW"), eq("WithdrawRequest#20"), any(), any());
        verify(f.mail).sendApprovalEmails(eq(f.request), eq(f.session), any(), any());
    }

    @Test
    void requestRepointedAfterScalarLookupCannotModifyEitherSession() {
        Fixture f = fixture(List.of(1L, 2L));
        // The initially observed scalar still points to 100; the locked request now points to 101.
        f.request.setSessionId(101L);

        BusinessException ex = assertThrows(BusinessException.class, () -> f.service.approve(20L, 9L, "officer"));

        assertEquals(409, ex.getCode());
        assertEquals(101L, f.request.getSessionId());
        assertEquals("PENDING", f.request.getStatus());
        assertNull(f.request.getReviewedBy());
        assertNull(f.request.getAssignedInvigilatorId());
        assertEquals(List.of(1L, 2L), f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("SCHEDULED", f.session.getStatus());
        var order = inOrder(f.requests, f.sessions, f.schedules);
        order.verify(f.requests).findSessionIdByRequestId(20L);
        order.verify(f.sessions).findScheduleIdBySessionId(100L);
        order.verify(f.schedules).lockAndFetchScheduleState(7L);
        order.verify(f.sessions).findByIdForUpdate(100L);
        order.verify(f.requests).findByIdForUpdate(20L);
        verify(f.sessions, never()).findByIdForUpdate(101L);
        verify(f.sessions, never()).findById(anyLong());
        verify(f.sessions, never()).save(any());
        verify(f.requests, never()).save(any());
        verifyNoInteractions(f.audit, f.mail);
    }


    @Test
    void staleParentAfterRouteLookupCannotModifyAssignments() {
        Fixture f = fixture(List.of(1L, 2L));
        f.session.setExamSchedule(ExamSchedule.builder().id(8L).build());

        BusinessException ex = assertThrows(BusinessException.class, () -> f.service.approve(20L, 9L, "officer"));

        assertEquals(409, ex.getCode());
        assertEquals(List.of(1L, 2L), f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("PENDING", f.request.getStatus());
        verify(f.sessions, never()).save(any());
        verify(f.requests, never()).save(any());
        verifyNoInteractions(f.audit, f.mail);
    }

    @Test
    void missingLockedStateFailsClosedBeforeRequestRowLock() {
        Fixture f = fixture(List.of(1L, 2L));
        when(f.schedules.lockAndFetchScheduleState(7L)).thenReturn(List.of());

        assertEquals(409, assertThrows(BusinessException.class, () -> f.service.approve(20L, 9L, "officer")).getCode());

        verify(f.requests, never()).findByIdForUpdate(any());
        verify(f.sessions, never()).save(any());
        verify(f.requests, never()).save(any());
        verifyNoInteractions(f.audit, f.mail);
    }


    @Test
    void peerConfirmationTakesTheSameChildBeforeTheRequestAndPersistsConsent() {
        Fixture f = fixture(List.of(1L, 2L));
        f.request.setStatus("PENDING_PEER");
        f.request.setProposedSubstituteId(9L);
        Invigilator original = f.session.getInvigilators().getFirst();
        Invigilator substitute = Invigilator.builder().id(9L).teacherCode("TEST09").isActive(true).build();
        InvigilatorRepository invigilators = mock(InvigilatorRepository.class);
        when(invigilators.findByTeacherCode("TEST09")).thenReturn(Optional.of(substitute));
        when(invigilators.findById(1L)).thenReturn(Optional.of(original));
        ReplacementCandidateService candidates = mock(ReplacementCandidateService.class);
        when(candidates.isEligibleForSession(substitute, f.session, original)).thenReturn(true);
        when(f.requests.save(f.request)).thenReturn(f.request);
        var service = new WithdrawalRequestService(invigilators, f.sessions, f.requests,
                mock(WithdrawalSubmissionService.class), candidates);

        var confirmed = service.confirmPeerSwap("TEST09", 20L);

        assertEquals("PENDING", confirmed.getStatus());
        assertEquals(100L, confirmed.getSessionId());
        assertNotNull(f.request.getPeerConfirmedAt());
        assertEquals(List.of(1L, 2L), f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        var order = inOrder(f.requests, f.sessions);
        order.verify(f.requests).findSessionIdByRequestId(20L);
        order.verify(f.sessions).findByIdForUpdate(100L);
        order.verify(f.requests).findByIdForUpdate(20L);
        order.verify(f.requests).save(f.request);
        verify(f.sessions, never()).save(any());
    }

    @Test
    void attachmentWithNoInitialRouteDoesNotLockAnUnroutedRequest() {
        Fixture f = fixture(List.of(1L, 2L));
        var service = new WithdrawalAttachmentService(f.requests, mock(InvigilatorRepository.class),
                f.sessions, mock(com.ess.modules.constraint.repository.ExamTimeframeConfigRepository.class),
                mock(ReplacementCandidateService.class), mock(WithdrawalEvidenceStorage.class));

        assertThrows(ResourceNotFoundException.class,
                () -> service.upload(20L, "fixture.pdf", new byte[]{1}, "teacher", false));

        verify(f.requests).findStatusById(20L);
        verify(f.requests, never()).findById(anyLong());
        verify(f.requests, never()).findByIdForUpdate(anyLong());
        verifyNoInteractions(f.sessions, f.audit, f.mail);
    }


    @ParameterizedTest
    @CsvSource({
            "true, true, 120, ngày nghỉ",
            "false, false, 120, bị tắt",
            "false, true, 90, không đủ thời lượng"
    })
    void approvalRejectsInvalidConfiguredPlacementWithoutChangingTheAssignment(
            boolean holiday, boolean enabled, int slotMinutes, String reason) {
        Fixture f = fixture(List.of(1L, 2L));
        configureTimeframe(f, holiday, enabled, slotMinutes);

        BusinessException ex = assertThrows(BusinessException.class, () -> f.service.approve(20L, 9L, "officer"));

        assertEquals(409, ex.getCode());
        assertTrue(ex.getMessage().contains("[HC-09]"));
        assertTrue(ex.getMessage().contains(reason));
        assertEquals(List.of(1L, 2L), f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("SCHEDULED", f.session.getStatus());
        assertEquals("PENDING", f.request.getStatus());
        assertNull(f.request.getAssignedInvigilatorId());
        assertNull(f.request.getReviewedBy());
        verify(f.sessions, never()).save(any());
        verify(f.requests, never()).save(any());
        verifyNoInteractions(f.audit, f.mail);
    }

    @Test
    void approvalWithValidConfiguredPlacementRetainsTheOneWayDecision() {
        Fixture f = fixture(List.of(1L, 2L));
        configureTimeframe(f, false, true, 120);

        f.service.approve(20L, 9L, "officer");

        assertEquals(List.of(2L, 9L), f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("APPROVED", f.request.getStatus());
        verify(f.audit).recordDiff(eq("APPROVE_WITHDRAW"), eq("WithdrawRequest#20"), any(), any());
        verify(f.mail).sendApprovalEmails(eq(f.request), eq(f.session), any(), any());
    }

    private void configureTimeframe(Fixture f, boolean holiday, boolean enabled, int slotMinutes) {
        LocalDate examDate = f.session.getExamDate();
        f.session.setSubject(Subject.builder().subjectCode("THEORY120").subjectName("Môn lý thuyết")
                .examFormat("ESSAY").faculty("CNTT").defaultDuration(120).build());
        // Even a stale recorded duration must not permit a slot shorter than the subject.
        f.session.setDurationMinutes(90);
        when(f.timeframes.findTopByOrderByIdDesc()).thenReturn(Optional.of(ExamTimeframeConfig.builder()
                .startDate(examDate.minusDays(1)).endDate(examDate.plusDays(1))
                .excludedDates(holiday ? Set.of(examDate) : Set.of())
                .slots(List.of(ExamSlotConfig.builder().slotNumber(2).enabled(enabled)
                        .durationMinutes(slotMinutes).build()))
                .build()));
    }

    private void assertRejected(List<Long> oldRoster) {
        Fixture f = fixture(oldRoster);

        BusinessException ex = assertThrows(BusinessException.class, () -> f.service.approve(20L, 9L, "officer"));

        assertEquals(409, ex.getCode());
        assertTrue(ex.getMessage().contains("HC-04"));
        assertEquals(oldRoster, f.session.getInvigilators().stream().map(Invigilator::getId).toList());
        assertEquals("SCHEDULED", f.session.getStatus());
        assertEquals("PENDING", f.request.getStatus());
        assertNull(f.request.getAssignedInvigilatorId());
        assertNull(f.request.getReviewedBy());
        verify(f.sessions, never()).save(any());
        verify(f.requests, never()).save(any());
        verifyNoInteractions(f.audit, f.mail);
    }

    private Fixture fixture(List<Long> ids) {
        InvigilatorRepository invigilators = mock(InvigilatorRepository.class);
        WithdrawRequestRepository requests = mock(WithdrawRequestRepository.class);
        ExamSessionRepository sessions = mock(ExamSessionRepository.class);
        ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
        LecturerBusyTimeRepository busyTimes = mock(LecturerBusyTimeRepository.class);
        ExamTimeframeConfigRepository timeframes = mock(ExamTimeframeConfigRepository.class);
        LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
        WithdrawalEmailService mail = mock(WithdrawalEmailService.class);
        ReplacementCandidateService candidates = mock(ReplacementCandidateService.class);
        when(candidates.isAvailableForSession(any(), any(), any())).thenReturn(true);

        ExamSession session = ExamSession.builder().id(100L).status("SCHEDULED")
                .room(Room.builder().id(1L).roomCode("SYN-R1").roomType("STANDARD").capacity(40).build())
                .subject(Subject.builder().id(9900L).subjectCode("SYN-WITHDRAW").subjectName("Synthetic written exam").isGeneral(true).examFormat("ESSAY").faculty("CNTT").build())
                .examSchedule(ExamSchedule.builder().id(7L).status("DRAFT").isLocked(false).build())
                .examDate(LocalDate.now().plusDays(10)).timeSlot(2)
                .invigilators(new ArrayList<>(ids.stream()
                        .map(id -> Invigilator.builder().id(id).facultyId(1L).departmentId(id).isActive(true).build()).toList()))
                .build();
        WithdrawRequest request = WithdrawRequest.builder().id(20L).teacherId(1L).sessionId(100L)
                .status("PENDING").build();
        Invigilator nominee = Invigilator.builder().id(9L).facultyId(1L).departmentId(9L).maxDutySlots(8).isActive(true).build();

        when(requests.findSessionIdByRequestId(20L)).thenReturn(Optional.of(100L));
        when(sessions.findScheduleIdBySessionId(100L)).thenReturn(Optional.of(7L));
        when(schedules.lockAndFetchScheduleState(7L)).thenReturn(List.<Object[]>of(new Object[]{"DRAFT", false}));
        when(requests.findByIdForUpdate(20L)).thenReturn(Optional.of(request));
        when(sessions.findByIdForUpdate(100L)).thenReturn(Optional.of(session));
        when(invigilators.findByIdForUpdate(9L)).thenReturn(Optional.of(nominee));
        when(invigilators.findById(1L)).thenReturn(Optional.of(session.getInvigilators().getFirst()));
        return new Fixture(new WithdrawalApprovalService(requests, sessions, invigilators, busyTimes,
                audit, mail, candidates, new WithdrawalApprovalScheduleLock(requests, sessions, schedules), timeframes),
                requests, sessions, schedules, audit, mail, session, request, timeframes, nominee);
    }

    private record Fixture(WithdrawalApprovalService service, WithdrawRequestRepository requests,
                           ExamSessionRepository sessions, ExamScheduleRepository schedules,
                           LifecycleSuccessAuditWriter audit, WithdrawalEmailService mail,
                           ExamSession session, WithdrawRequest request,
                           ExamTimeframeConfigRepository timeframes, Invigilator nominee) {}
}
