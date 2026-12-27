package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ScheduleUnlockRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EmergencyUnlockRequestPolicyTest {

    @Test
    void unlockPredicateSeparatesLockedPublishedAndEditableSchedules() {
        assertTrue(EmergencyUnlockRequestPolicy.requiresEmergencyUnlock(schedule("DRAFT", true)));
        assertTrue(EmergencyUnlockRequestPolicy.requiresEmergencyUnlock(schedule("pUbLiShEd", false)));
        assertFalse(EmergencyUnlockRequestPolicy.requiresEmergencyUnlock(schedule("APPROVED", false)));
        assertFalse(EmergencyUnlockRequestPolicy.requiresEmergencyUnlock(schedule(null, false)));
    }

    @Test
    void nonPendingStatusPrecedesDecisionChecks() {
        var reviewed = request("REJECTED");
        var failure = assertThrows(BusinessException.class,
                () -> EmergencyUnlockRequestPolicy.isApprovalOfPendingRequest(reviewed, null));
        assertEquals(400, failure.getCode());
        assertEquals("Yêu cầu mở khóa này đã được xử lý trước đó (Trạng thái: REJECTED).", failure.getMessage());
    }

    @Test
    void acceptsCaseInsensitiveDecisionsButNotAdditionalWhitespace() {
        var pending = request("Pending");
        assertTrue(EmergencyUnlockRequestPolicy.isApprovalOfPendingRequest(pending, "approve"));
        assertFalse(EmergencyUnlockRequestPolicy.isApprovalOfPendingRequest(pending, "ReJeCt"));
        assertThrows(BusinessException.class,
                () -> EmergencyUnlockRequestPolicy.isApprovalOfPendingRequest(pending, " approve "));
    }

    @Test
    void acceptsTextAndRejectsNullOrWhitespaceWithoutMutation() {
        assertDoesNotThrow(() -> EmergencyUnlockRequestPolicy.requireReason(" source reason "));
        assertEquals(400, assertThrows(BusinessException.class,
                () -> EmergencyUnlockRequestPolicy.requireReason(null)).getCode());
        assertEquals(400, assertThrows(BusinessException.class,
                () -> EmergencyUnlockRequestPolicy.requireReason("\t ")).getCode());
    }

    private static ExamSchedule schedule(String status, boolean locked) {
        return ExamSchedule.builder().id(7L).status(status).isLocked(locked).build();
    }

    private static ScheduleUnlockRequest request(String status) {
        return ScheduleUnlockRequest.builder().id(9L).scheduleId(7L).status(status).build();
    }
}
