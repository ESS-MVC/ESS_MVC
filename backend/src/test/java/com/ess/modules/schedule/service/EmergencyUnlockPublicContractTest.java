package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ScheduleUnlockRequest;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EmergencyUnlockPublicContractTest {
    private final ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
    private final ScheduleUnlockRequestRepository requests = mock(ScheduleUnlockRequestRepository.class);
    private final LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
    private final ScheduleLifecycleService service = new ScheduleLifecycleService(schedules, requests, audit);

    @Test
    void blankReasonFailsBeforeAnyQueryWithOriginalMessage() {
        var failure = assertThrows(BusinessException.class,
                () -> service.createUnlockRequest(7L, "qa-officer", " \t "));
        assertEquals(400, failure.getCode());
        assertEquals("Vui lòng nhập lý do bắt buộc khi gửi yêu cầu mở khóa lịch thi khẩn cấp.", failure.getMessage());
        verifyNoInteractions(schedules, requests, audit);
    }

    @Test
    void alreadyReviewedTakesPriorityOverInvalidDecisionWithoutWrites() {
        var request = ScheduleUnlockRequest.builder().id(9L).scheduleId(7L).status("APPROVED").build();
        when(requests.findByIdForUpdate(9L)).thenReturn(Optional.of(request));

        var failure = assertThrows(BusinessException.class,
                () -> service.reviewUnlockRequest(9L, "INVALID", null, "qa-admin"));
        assertEquals(400, failure.getCode());
        assertEquals("Yêu cầu mở khóa này đã được xử lý trước đó (Trạng thái: APPROVED).", failure.getMessage());
        verify(requests).findByIdForUpdate(9L);
        verifyNoMoreInteractions(requests);
        verifyNoInteractions(schedules, audit);
    }

    @Test
    void invalidDecisionDoesNotTrimAndDoesNotReadTheSchedule() {
        var request = ScheduleUnlockRequest.builder().id(9L).scheduleId(7L).status("pEnDiNg").build();
        when(requests.findByIdForUpdate(9L)).thenReturn(Optional.of(request));

        var failure = assertThrows(BusinessException.class,
                () -> service.reviewUnlockRequest(9L, " APPROVE ", null, "qa-admin"));
        assertEquals(400, failure.getCode());
        assertEquals("Quyết định duyệt không hợp lệ. Chỉ chấp nhận APPROVE hoặc REJECT.", failure.getMessage());
        verify(requests).findByIdForUpdate(9L);
        verifyNoMoreInteractions(requests);
        verifyNoInteractions(schedules, audit);
    }

    @Test
    void staleApprovalChecksRequestThenScheduleAndKeepsTheOriginalConflict() {
        var request = ScheduleUnlockRequest.builder().id(9L).scheduleId(7L).status("PENDING").build();
        var draft = ExamSchedule.builder().id(7L).status("DRAFT").isLocked(false).build();
        when(requests.findByIdForUpdate(9L)).thenReturn(Optional.of(request));
        when(schedules.findByIdForUpdate(7L)).thenReturn(Optional.of(draft));

        var failure = assertThrows(BusinessException.class,
                () -> service.reviewUnlockRequest(9L, "aPpRoVe", null, "qa-admin"));
        assertEquals(409, failure.getCode());
        assertEquals("Lịch thi hiện không còn ở trạng thái cần mở khóa. Yêu cầu chưa được áp dụng.", failure.getMessage());
        var ordered = inOrder(requests, schedules);
        ordered.verify(requests).findByIdForUpdate(9L);
        ordered.verify(schedules).findByIdForUpdate(7L);
        verifyNoMoreInteractions(requests, schedules);
        verifyNoInteractions(audit);
        assertEquals("PENDING", request.getStatus());
        assertEquals("DRAFT", draft.getStatus());
        assertFalse(draft.isLocked());
    }

    @Test
    void unlockedPublishedScheduleStillAcceptsRequestAndKeepsTrimmedReasonAndAudit() {
        var published = ExamSchedule.builder().id(7L).academicTerm("2026-2027_HK1")
                .status("pUbLiShEd").isLocked(false).build();
        when(schedules.findByIdForUpdate(7L)).thenReturn(Optional.of(published));
        when(requests.findByStatusOrderByCreatedAtDesc("PENDING")).thenReturn(List.of());
        when(requests.save(any(ScheduleUnlockRequest.class))).thenAnswer(call -> {
            ScheduleUnlockRequest saved = call.getArgument(0);
            saved.setId(9L);
            return saved;
        });
        var dto = service.createUnlockRequest(7L, "qa-officer", "  Demo reason  ");

        assertEquals("PENDING", dto.getStatus());
        assertEquals("Demo reason", dto.getReason());
        assertEquals("pUbLiShEd", published.getStatus());
        var ordered = inOrder(schedules, requests, audit);
        ordered.verify(schedules).findByIdForUpdate(7L);
        ordered.verify(requests).findByStatusOrderByCreatedAtDesc("PENDING");
        ordered.verify(requests).save(any(ScheduleUnlockRequest.class));
        ordered.verify(audit).record("REQUEST_UNLOCK_SCHEDULE", "ExamSchedule#7", null,
                "{\"unlockRequestId\":9,\"requestedBy\":\"qa-officer\"}");
        verifyNoMoreInteractions(schedules, requests, audit);
    }
}
