package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.portal.service.EmailNotificationService;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.DragDropDTO;
import com.ess.modules.schedule.dto.DragDropResultDTO;
import com.ess.modules.schedule.dto.UnlockRequestItemDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.entity.ScheduleUnlockRequest;
import com.ess.modules.schedule.mapper.ScheduleMatrixMapper;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * ESS-210, ESS-214, ESS-218: Unit Tests cho Drag-Drop 9 HC + Audit Log,
 * State Machine vòng đời lịch thi (DRAFT->PENDING->APPROVED->PUBLISHED) & Yêu cầu mở khóa khẩn cấp.
 */
@ExtendWith(MockitoExtension.class)
class ScheduleLifecycleAndDragDropTest {

    @Mock private ExamScheduleRepository scheduleRepository;
    @Mock private ExamSessionRepository sessionRepository;
    @Mock private RoomRepository roomRepository;
    @Mock private ScheduleUnlockRequestRepository unlockRequestRepository;
    @Mock private LecturerBusyTimeRepository busyTimeRepository;
    @Mock private LifecycleSuccessAuditWriter lifecycleAuditWriter;
    @Mock private EmailNotificationService emailNotificationService;

    private ScheduleLifecycleService lifecycleService;
    private ExamScheduleServiceImpl scheduleService;

    @BeforeEach
    void setUp() {
        lifecycleService = new ScheduleLifecycleService(scheduleRepository, unlockRequestRepository, lifecycleAuditWriter);
        lifecycleService.setEmailNotificationService(emailNotificationService);

        scheduleService = new ExamScheduleServiceImpl(
                scheduleRepository, sessionRepository, roomRepository,
                new HardConstraintValidator(), new ScheduleMatrixMapper()
        );
        scheduleService.setLecturerBusyTimeRepository(busyTimeRepository);
        scheduleService.setMutationAuditWriter(lifecycleAuditWriter);
    }

    @Test
    @DisplayName("ESS-214: Luồng chuyển trạng thái hợp lệ DRAFT -> PENDING_APPROVAL -> APPROVED -> PUBLISHED & khóa cứng")
    void validStateMachineLifecycleAndLockOnPublish() {
        ExamSchedule sched = ExamSchedule.builder().id(1L).academicTerm("2026.1").status("DRAFT").isLocked(false).build();
        when(scheduleRepository.findById(1L)).thenReturn(Optional.of(sched));
        when(scheduleRepository.save(any(ExamSchedule.class))).thenAnswer(inv -> inv.getArgument(0));

        ExamSchedule s1 = lifecycleService.submitForApproval(1L, "khaothi");
        assertEquals("PENDING_APPROVAL", s1.getStatus());
        assertFalse(s1.isLocked());

        ExamSchedule s2 = lifecycleService.approveSchedule(1L, "admin");
        assertEquals("APPROVED", s2.getStatus());
        assertEquals("admin", s2.getApprovedBy());

        when(scheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(
                List.of(SchedulePublicationTermGuardTest.state(1L, sched.getAcademicTerm(), sched.getStatus())));
        when(scheduleRepository.lockPublicationState(1L)).thenReturn(Optional.of(
                SchedulePublicationTermGuardTest.state(1L, sched.getAcademicTerm(), sched.getStatus())));
        ExamSchedule s3 = lifecycleService.publishSchedule(1L, "admin");
        assertEquals("PUBLISHED", s3.getStatus());
        assertTrue(s3.isLocked(), "PUBLISHED phải tự động khóa cứng isLocked = true");
        verify(emailNotificationService, times(1)).sendPublicationNotification(1L);
    }

    @Test
    @DisplayName("ESS-214: Chặn chuyển nhảy cóc từ DRAFT thẳng sang APPROVED (HTTP 400)")
    void blockJumpFromDraftToApproved() {
        ExamSchedule sched = ExamSchedule.builder().id(1L).status("DRAFT").build();
        when(scheduleRepository.findById(1L)).thenReturn(Optional.of(sched));

        BusinessException ex = assertThrows(BusinessException.class, () -> lifecycleService.approveSchedule(1L, "admin"));
        assertEquals(400, ex.getCode());
    }

    @Test
    @DisplayName("ESS-214: Chặn chuyển nhảy cóc từ DRAFT thẳng sang PUBLISHED (HTTP 400)")
    void blockJumpFromDraftToPublished() {
        ExamSchedule sched = ExamSchedule.builder().id(1L).status("DRAFT").build();

        when(scheduleRepository.lockPublicationState(1L)).thenReturn(Optional.of(
                SchedulePublicationTermGuardTest.state(1L, null, sched.getStatus())));
        BusinessException ex = assertThrows(BusinessException.class, () -> lifecycleService.publishSchedule(1L, "admin"));
        assertEquals(400, ex.getCode());
    }

    @Test
    @DisplayName("ESS-218: Gửi yêu cầu mở khóa khẩn cấp thiếu lý do bị chặn HTTP 400")
    void createUnlockRequestMissingReasonThrows400() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> lifecycleService.createUnlockRequest(1L, "khaothi", "   "));
        assertEquals(400, ex.getCode());
    }

    @Test
    @DisplayName("ESS-218: Admin duyệt mở khóa khẩn cấp -> chuyển isLocked = false & trạng thái về DRAFT + ghi Audit Log")
    void approveUnlockRequestUnlocksSchedule() {
        ExamSchedule sched = ExamSchedule.builder().id(1L).academicTerm("2026.1").status("PUBLISHED").isLocked(true).build();
        ScheduleUnlockRequest req = ScheduleUnlockRequest.builder().id(10L).scheduleId(1L).academicTerm("2026.1").requestedBy("khaothi").reason("Sửa phòng thi sự cố điện").status("PENDING").build();

        when(unlockRequestRepository.findById(10L)).thenReturn(Optional.of(req));
        when(unlockRequestRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(scheduleRepository.findById(1L)).thenReturn(Optional.of(sched));
        when(scheduleRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UnlockRequestItemDTO reviewed = lifecycleService.reviewUnlockRequest(10L, "APPROVE", "Đồng ý sửa khẩn cấp", "admin");

        assertEquals("APPROVED", reviewed.getStatus());
        assertFalse(sched.isLocked());
        assertEquals("DRAFT", sched.getStatus());
        verify(lifecycleAuditWriter).record(eq("APPROVE_UNLOCK_SCHEDULE"), anyString(), any(), any());
    }

    @Test
    @DisplayName("ESS-218: Admin từ chối mở khóa khẩn cấp -> giữ nguyên trạng thái khóa cứng")
    void rejectUnlockRequestKeepsScheduleLocked() {
        ScheduleUnlockRequest req = ScheduleUnlockRequest.builder().id(11L).scheduleId(1L).academicTerm("2026.1").requestedBy("khaothi").reason("Lý do chưa rõ").status("PENDING").build();
        when(unlockRequestRepository.findById(11L)).thenReturn(Optional.of(req));
        when(unlockRequestRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UnlockRequestItemDTO reviewed = lifecycleService.reviewUnlockRequest(11L, "REJECT", "Không đủ cơ sở", "admin");
        assertEquals("REJECTED", reviewed.getStatus());
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    @DisplayName("ESS-210: Chặn kéo-thả khi lịch thi đã PUBLISHED/isLocked (HTTP 403)")
    void dragDropBlockedWhenScheduleLocked() {
        ExamSchedule locked = ExamSchedule.builder().id(1L).status("PUBLISHED").isLocked(true).build();
        ExamSession session = ExamSession.builder().id(5L).examSchedule(locked).build();
        when(sessionRepository.findById(5L)).thenReturn(Optional.of(session));

        DragDropDTO dto = DragDropDTO.builder().sessionId(5L).targetDate(LocalDate.of(2026, 12, 12)).targetTimeSlot(2).targetRoomId(2L).build();
        BusinessException ex = assertThrows(BusinessException.class, () -> scheduleService.moveSession(dto));
        assertEquals(403, ex.getCode());
    }

    @Test
    @DisplayName("ESS-210: Kéo-thả phát hiện xung đột lịch bận GV từ DB -> trả moved=false và không lưu DB")
    void dragDropDetectsInvigilatorBusyTimeConflictFromDb() {
        LocalDate targetDate = LocalDate.of(2026, 12, 12);
        ExamSchedule draft = ExamSchedule.builder().id(1L).status("DRAFT").isLocked(false).build();
        Room targetRoom = Room.builder().id(2L).roomCode("A102").capacity(40).roomType("STANDARD").build();
        Invigilator gv = Invigilator.builder().id(99L).fullName("Nguyễn Văn B").facultyId(2L).maxDutySlots(8).build();
        Subject subj = Subject.builder().id(1L).subjectCode("MATH1").subjectName("Giải tích").faculty("Toán").isGeneral(true).examFormat("MULTIPLE_CHOICE").specialRoomRequirement("NONE").build();
        ExamSession moving = ExamSession.builder().id(5L).examSchedule(draft).examDate(LocalDate.of(2026, 12, 10)).timeSlot(1).room(targetRoom).subject(subj).invigilators(List.of(gv)).registrations(List.of()).build();

        when(sessionRepository.findById(5L)).thenReturn(Optional.of(moving));
        when(roomRepository.findById(2L)).thenReturn(Optional.of(targetRoom));
        when(sessionRepository.findByExamScheduleId(1L)).thenReturn(List.of(moving));
        when(busyTimeRepository.findAll()).thenReturn(List.of(
                LecturerBusyTime.builder().id(1L).teacherId(99L).busyDate(targetDate).busySlot(3).reason("Đi công tác").build()
        ));

        DragDropDTO dto = DragDropDTO.builder().sessionId(5L).targetDate(targetDate).targetTimeSlot(3).targetRoomId(2L).build();
        DragDropResultDTO result = scheduleService.moveSession(dto);

        assertFalse(result.isMoved());
        assertFalse(result.getConflicts().isEmpty());
        assertEquals("INVIGILATOR_BUSY_TIME", result.getConflicts().get(0).getConflictType());
        verify(sessionRepository, never()).save(any());
    }

    @Test
    @DisplayName("ESS-210: Kéo-thả hợp lệ (< 500ms) -> lưu DB và ghi Audit Log Diff JSON")
    void dragDropSuccessPersistsAndLogsAudit() {
        LocalDate targetDate = LocalDate.of(2026, 12, 14);
        ExamSchedule draft = ExamSchedule.builder().id(1L).status("DRAFT").isLocked(false).build();
        Room oldRoom = Room.builder().id(1L).roomCode("A101").capacity(40).roomType("STANDARD").build();
        Room targetRoom = Room.builder().id(2L).roomCode("A102").capacity(40).roomType("STANDARD").build();
        Subject subj = Subject.builder().id(1L).subjectCode("MATH1").subjectName("Giải tích").faculty("Toán").isGeneral(true).examFormat("MULTIPLE_CHOICE").specialRoomRequirement("NONE").build();
        Invigilator gv1 = Invigilator.builder().id(10L).fullName("Nguyễn Văn A").facultyId(2L).maxDutySlots(8).build();
        ExamSession moving = ExamSession.builder().id(5L).examSchedule(draft).examDate(LocalDate.of(2026, 12, 10)).timeSlot(1).room(oldRoom).subject(subj).invigilators(List.of(gv1)).registrations(List.of()).build();

        when(sessionRepository.findById(5L)).thenReturn(Optional.of(moving));
        when(roomRepository.findById(2L)).thenReturn(Optional.of(targetRoom));
        when(sessionRepository.findByExamScheduleId(1L)).thenReturn(List.of(moving));
        when(busyTimeRepository.findAll()).thenReturn(List.of());
        when(sessionRepository.save(any(ExamSession.class))).thenAnswer(inv -> inv.getArgument(0));

        // Warm-up HardConstraintValidator classloading before measuring NFR-P02 latency
        new HardConstraintValidator().validateDragDrop(moving, targetDate, 2, targetRoom, List.of(), List.of());

        DragDropDTO dto = DragDropDTO.builder().sessionId(5L).targetDate(targetDate).targetTimeSlot(2).targetRoomId(2L).build();
        // Warm-up Mockito/bytecode proxy before timing steady-state NFR-P02 collision check
        scheduleService.moveSession(dto);
        clearInvocations(sessionRepository, lifecycleAuditWriter);
        moving.setExamDate(LocalDate.of(2026, 12, 10));
        moving.setTimeSlot(1);
        moving.setRoom(oldRoom);

        long t0 = System.nanoTime();
        DragDropResultDTO result = scheduleService.moveSession(dto);
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;

        assertTrue(result.isMoved());
        assertTrue(elapsedMs < 500, "Collision check phải < 500ms (NFR-P02), thực tế=" + elapsedMs + "ms");
        var repeated = scheduleService.moveSession(dto);
        assertTrue(repeated.isMoved(), "Identical valid placement remains a successful response");
        assertEquals(2, repeated.getSession().getTimeSlot());
        verify(sessionRepository).save(moving);
        var before = Map.of("examDate", "2026-12-10", "timeSlot", 1,
                "roomId", oldRoom.getId(), "roomCode", oldRoom.getRoomCode());
        var after = Map.of("examDate", targetDate.toString(), "timeSlot", 2,
                "roomId", targetRoom.getId(), "roomCode", targetRoom.getRoomCode());
        verify(lifecycleAuditWriter).recordDiff("DRAG_DROP_MOVE", "ExamSession#5", before, after);
    }


    @Test
    void blockedMoveDoesNotWriteAnyMutationAudit() {
        var day = LocalDate.of(2027, 1, 4);
        var draft = ExamSchedule.builder().id(1L).status("DRAFT").build();
        var old = Room.builder().id(1L).roomCode("A").capacity(20).isActive(true).build();
        var occupied = Room.builder().id(2L).roomCode("B").capacity(20).isActive(true).build();
        var source = ExamSession.builder().id(51L).examSchedule(draft).examDate(day)
                .timeSlot(1).room(old).registrations(List.of()).build();
        var peer = ExamSession.builder().id(52L).examSchedule(draft).examDate(day)
                .timeSlot(2).room(occupied).registrations(List.of()).build();
        when(sessionRepository.findById(51L)).thenReturn(Optional.of(source));
        when(sessionRepository.findByExamScheduleId(1L)).thenReturn(List.of(source, peer));
        when(roomRepository.findById(2L)).thenReturn(Optional.of(occupied));

        var blocked = scheduleService.moveSession(DragDropDTO.builder().sessionId(51L)
                .targetDate(day).targetTimeSlot(2).targetRoomId(2L).build());

        assertFalse(blocked.isMoved());
        assertTrue(blocked.getConflicts().stream().anyMatch(c -> "ROOM_DUPLICATE".equals(c.getConflictType())));
        assertEquals(1L, source.getRoom().getId());
        assertEquals(1, source.getTimeSlot());
        verify(sessionRepository, never()).save(any());
        verifyNoInteractions(lifecycleAuditWriter);
    }

    @Test
    @DisplayName("ESS-48 Hard Lock: Xóa ca thi bị chặn HTTP 403 khi lịch đã PUBLISHED/khóa cứng")
    void deleteSessionBlockedWith403WhenSchedulePublished() {
        ExamSchedule published = ExamSchedule.builder().id(1L).status("PUBLISHED").isLocked(true).build();
        when(scheduleRepository.findById(1L)).thenReturn(Optional.of(published));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> scheduleService.deleteSession(1L, 5L));
        assertEquals(403, ex.getCode());
        verify(sessionRepository, never()).delete(any());
    }

    @Test
    @DisplayName("ESS-48: Xóa ca thi thành công khi lịch ở trạng thái DRAFT")
    void deleteSessionSucceedsWhenScheduleDraft() {
        ExamSchedule draft = ExamSchedule.builder().id(1L).status("DRAFT").isLocked(false).build();
        ExamSession session = ExamSession.builder().id(5L).examSchedule(draft).build();
        when(scheduleRepository.findById(1L)).thenReturn(Optional.of(draft));
        when(sessionRepository.findById(5L)).thenReturn(Optional.of(session));

        scheduleService.deleteSession(1L, 5L);

        verify(sessionRepository).delete(session);
        verify(lifecycleAuditWriter).record("DELETE_SESSION", "ExamSession#5", "{\"scheduleId\":1,\"sessionId\":5}", "{\"deleted\":true}");
    }
}
