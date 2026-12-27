package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.DragDropDTO;
import com.ess.modules.schedule.dto.DragDropResultDTO;
import com.ess.modules.schedule.dto.ScheduleMatrixDTO;
import com.ess.modules.schedule.dto.ScheduleSummaryDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.mapper.ScheduleMatrixMapper;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExamScheduleServiceImplTest {

    @Mock
    private ExamScheduleRepository examScheduleRepository;
    @Mock
    private ExamSessionRepository examSessionRepository;
    @Mock
    private RoomRepository roomRepository;
    @Mock
    private HardConstraintValidator hardConstraintValidator;

    private ExamScheduleService examScheduleService;

    @BeforeEach
    void setUp() {
        examScheduleService = new ExamScheduleServiceImpl(
                examScheduleRepository,
                examSessionRepository,
                roomRepository,
                hardConstraintValidator,
                new ScheduleMatrixMapper()
        );
    }

    @Test
    void moveReadsLockedParentBeforeSessionAndRejectsRecentlyPublishedSchedule() {
        ExamSchedule staleDraft = ExamSchedule.builder().id(8L).status("DRAFT").build();
        ExamSchedule current = ExamSchedule.builder().id(8L).status("PUBLISHED").isLocked(true).build();
        ExamSession moving = ExamSession.builder().id(100L).examSchedule(staleDraft).build();
        when(examSessionRepository.findScheduleIdBySessionId(100L)).thenReturn(Optional.of(8L));
        when(examScheduleRepository.findByIdForUpdate(8L)).thenReturn(Optional.of(current));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(moving));

        var request = DragDropDTO.builder().sessionId(100L).targetRoomId(2L)
                .targetDate(LocalDate.of(2027, 1, 4)).targetTimeSlot(1).build();
        BusinessException exception = assertThrows(BusinessException.class, () -> examScheduleService.moveSession(request));

        assertEquals(403, exception.getCode());
        var order = inOrder(examSessionRepository, examScheduleRepository);
        order.verify(examSessionRepository).findScheduleIdBySessionId(100L);
        order.verify(examScheduleRepository).findByIdForUpdate(8L);
        order.verify(examSessionRepository).findById(100L);
        verify(examSessionRepository, never()).save(any());
        verifyNoInteractions(roomRepository, hardConstraintValidator);
    }

    @Test
    void listSchedules_returnsMappedSummaries() {
        ExamSchedule schedule = ExamSchedule.builder()
                .id(1L)
                .academicTerm("HK1 2026-2027")
                .status("DRAFT")
                .fitnessScore(92.5)
                .isLocked(false)
                .startDate(LocalDate.of(2026, 12, 15))
                .endDate(LocalDate.of(2026, 12, 22))
                .build();
        when(examScheduleRepository.findAll()).thenReturn(List.of(schedule));
        when(examSessionRepository.countByExamScheduleId(1L)).thenReturn(12L);

        List<ScheduleSummaryDTO> result = examScheduleService.listSchedules();

        assertEquals(1, result.size());
        assertEquals("HK1 2026-2027", result.get(0).getAcademicTerm());
        assertEquals(12L, result.get(0).getTotalSessions());
    }

    @Test
    void getScheduleMatrix_groupsSortedSlotsRoomsAndSessions() {
        ExamSchedule schedule = ExamSchedule.builder()
                .id(10L)
                .academicTerm("HK1 2026-2027")
                .status("DRAFT")
                .isLocked(false)
                .build();
        Room roomB = Room.builder().id(2L).roomCode("B201").building("B").floor(2).capacity(50).roomType("THEORY").isActive(true).build();
        Room roomA = Room.builder().id(1L).roomCode("A101").building("A").floor(1).capacity(40).roomType("THEORY").isActive(true).build();
        Subject subject = Subject.builder().id(100L).subjectCode("IT101").subjectName("Cấu trúc dữ liệu").isGeneral(false).defaultDuration(90).build();
        Invigilator inv1 = Invigilator.builder().id(11L).teacherCode("GV01").fullName("Nguyễn Văn A").build();
        Invigilator inv2 = Invigilator.builder().id(12L).teacherCode("GV02").fullName("Trần Thị B").build();

        ExamSession session = ExamSession.builder()
                .id(501L)
                .examSchedule(schedule)
                .examDate(LocalDate.of(2026, 12, 16))
                .timeSlot(2)
                .durationMinutes(90)
                .room(roomB)
                .subject(subject)
                .invigilators(List.of(inv1, inv2))
                .registrations(List.of(new StudentRegistration(), new StudentRegistration()))
                .status("SCHEDULED")
                .build();

        // Legacy DTO includes both registration rows (not distinct students).
        var oldDto = new ScheduleMatrixMapper().toMatrixSession(session);
        var lazy = spy(session);
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(lazy));
        when(examSessionRepository.countMatrixRegistrations(List.of(501L)))
                .thenReturn(List.<Object[]>of(new Object[]{501L, 2L}));
        when(roomRepository.findAll()).thenReturn(List.of(roomB, roomA));

        ScheduleMatrixDTO matrix = examScheduleService.getScheduleMatrix(10L);

        assertEquals(10L, matrix.getScheduleId());
        assertEquals(1, matrix.getSlots().size());
        assertEquals(LocalDate.of(2026, 12, 16), matrix.getSlots().get(0).getExamDate());
        assertEquals(2, matrix.getSlots().get(0).getTimeSlot());
        assertEquals(2, matrix.getRooms().size());
        assertEquals("A101", matrix.getRooms().get(0).getRoomCode());
        assertEquals("B201", matrix.getRooms().get(1).getRoomCode());
        assertEquals(1, matrix.getSessions().size());
        assertEquals(2, matrix.getSessions().get(0).getStudentCount());
        assertEquals(2, matrix.getSessions().get(0).getInvigilators().size());
        assertEquals(oldDto, matrix.getSessions().getFirst(), "all returned matrix fields remain identical");
        verify(examSessionRepository).fetchMatrixMetadata(10L);
        verify(examSessionRepository).countMatrixRegistrations(List.of(501L));
        verify(lazy, never()).getRegistrations();
    }

    @Test
    void getScheduleMatrixIncludesEmptyEnabledTargetsButNotDisabledSlots() {
        LocalDate first = LocalDate.of(2027, 1, 4);
        LocalDate later = first.plusDays(2);
        ExamSchedule draft = ExamSchedule.builder().id(44L).status("DRAFT").startDate(first).endDate(later).build();
        ExamTimeframeConfigRepository timeframeRepository = mock(ExamTimeframeConfigRepository.class);
        ((ExamScheduleServiceImpl) examScheduleService).setExamTimeframeConfigRepository(timeframeRepository);
        ExamTimeframeConfig timeframe = ExamTimeframeConfig.builder().id(1L).startDate(first).endDate(later)
                .slots(List.of(
                        ExamSlotConfig.builder().slotNumber(3).startTime(LocalTime.of(13, 0))
                                .durationMinutes(90).enabled(false).build(),
                        ExamSlotConfig.builder().slotNumber(2).startTime(LocalTime.of(9, 25))
                                .durationMinutes(60).enabled(true).build(),
                        ExamSlotConfig.builder().slotNumber(1).startTime(LocalTime.of(7, 10))
                                .durationMinutes(90).enabled(true).build()))
                .build();
        Room room = Room.builder().id(3L).roomCode("A101").capacity(40).isActive(true).build();
        ExamSession laterSession = ExamSession.builder().id(502L).examSchedule(draft).examDate(later)
                .timeSlot(2).durationMinutes(60).room(room).build();
        ExamSession firstSession = ExamSession.builder().id(501L).examSchedule(draft).examDate(first)
                .timeSlot(2).durationMinutes(60).room(room).build();
        when(examScheduleRepository.findById(44L)).thenReturn(Optional.of(draft));
        when(timeframeRepository.findAll()).thenReturn(List.of(timeframe));
        when(examSessionRepository.findByExamScheduleId(44L)).thenReturn(List.of(laterSession, firstSession));
        when(roomRepository.findAll()).thenReturn(List.of(room));

        ScheduleMatrixDTO matrix = examScheduleService.getScheduleMatrix(44L);

        assertEquals(List.of(
                first + "/1/07:10 – 08:40", first + "/2/09:25 – 10:25",
                later + "/1/07:10 – 08:40", later + "/2/09:25 – 10:25"),
                matrix.getSlots().stream()
                        .map(s -> s.getExamDate() + "/" + s.getTimeSlot() + "/" + s.getTimeRange()).toList());
        assertEquals(2, matrix.getSessions().size());
        assertEquals(List.of(501L, 502L),
                matrix.getSessions().stream().map(s -> s.getSessionId()).sorted().toList());
        assertEquals(List.of(502L, 501L), matrix.getSessions().stream().map(s -> s.getSessionId()).toList());
        assertTrue(matrix.getSessions().stream().allMatch(s -> s.getTimeSlot() == 2 && s.getStudentCount() == 0));
    }

    @Test
    void getScheduleMatrix_throwsNotFoundWhenScheduleMissing() {
        when(examScheduleRepository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> examScheduleService.getScheduleMatrix(999L));
    }

    @Test
    void moveSession_returnsConflictAndDoesNotSaveWhenHardConstraintViolated() {
        ExamSchedule schedule = ExamSchedule.builder().id(10L).status("DRAFT").isLocked(false).build();
        Room oldRoom = Room.builder().id(1L).roomCode("A101").capacity(40).isActive(true).build();
        Room targetRoom = Room.builder().id(2L).roomCode("A102").capacity(30).isActive(true).build();
        Subject subject = Subject.builder().id(100L).subjectCode("IT101").subjectName("Cấu trúc dữ liệu").build();

        ExamSession moving = ExamSession.builder()
                .id(501L)
                .examSchedule(schedule)
                .examDate(LocalDate.of(2026, 12, 16))
                .timeSlot(1)
                .room(oldRoom)
                .subject(subject)
                .build();

        Conflict conflict = Conflict.builder()
                .conflictType("ROOM_CAPACITY")
                .sessionId1(501L)
                .description("Số thí sinh vượt quá sức chứa phòng A102")
                .isHardConstraint(true)
                .build();

        when(examSessionRepository.findById(501L)).thenReturn(Optional.of(moving));
        when(roomRepository.findById(2L)).thenReturn(Optional.of(targetRoom));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(moving));
        when(hardConstraintValidator.validateDragDrop(
                eq(moving),
                eq(LocalDate.of(2026, 12, 17)),
                eq(2),
                eq(targetRoom),
                any()
        )).thenReturn(List.of(conflict));

        DragDropDTO req = DragDropDTO.builder()
                .sessionId(501L)
                .targetRoomId(2L)
                .targetDate(LocalDate.of(2026, 12, 17))
                .targetTimeSlot(2)
                .build();

        DragDropResultDTO result = examScheduleService.moveSession(req);

        assertFalse(result.isMoved());
        assertEquals(1, result.getConflicts().size());
        verify(examSessionRepository, never()).save(any());
    }

    @Test
    void moveSession_rejectsInactiveDestinationBeforeValidatingOrMutatingPlacement() {
        var date = LocalDate.of(2026, 12, 17);
        var schedule = ExamSchedule.builder().id(10L).status("DRAFT").isLocked(false).build();
        var source = Room.builder().id(1L).roomCode("A101").isActive(true).build();
        var inactive = Room.builder().id(2L).roomCode("A102").isActive(false).build();
        var moving = ExamSession.builder().id(501L).examSchedule(schedule).room(source)
                .examDate(date).timeSlot(1).build();
        when(examSessionRepository.findScheduleIdBySessionId(501L)).thenReturn(Optional.of(10L));
        when(examScheduleRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findById(501L)).thenReturn(Optional.of(moving));
        when(roomRepository.findById(2L)).thenReturn(Optional.of(inactive));

        var result = examScheduleService.moveSession(DragDropDTO.builder().sessionId(501L)
                .targetRoomId(2L).targetDate(date.plusDays(1)).targetTimeSlot(2).build());

        assertFalse(result.isMoved());
        assertEquals(1, result.getConflicts().size());
        var conflict = result.getConflicts().getFirst();
        assertEquals("ROOM_INACTIVE", conflict.getConflictType());
        assertEquals(501L, conflict.getSessionId1());
        assertTrue(conflict.isHardConstraint());
        assertTrue(conflict.getDescription().contains("A102"));
        assertSame(source, moving.getRoom());
        assertEquals(date, moving.getExamDate());
        assertEquals(1, moving.getTimeSlot());
        verify(examSessionRepository, never()).save(any());
        verifyNoInteractions(hardConstraintValidator);
    }

    @Test
    void moveSession_allowsExactNoOpInInactiveRoomButRejectsNewSlot() {
        var date = LocalDate.of(2026, 12, 17);
        var schedule = ExamSchedule.builder().id(10L).status("DRAFT").isLocked(false).build();
        var room = Room.builder().id(2L).roomCode("A102").isActive(false).build();
        var subject = Subject.builder().id(100L).subjectCode("IT101").subjectName("Cấu trúc dữ liệu").build();
        var moving = ExamSession.builder().id(501L).examSchedule(schedule).room(room).subject(subject)
                .examDate(date).timeSlot(1).durationMinutes(90).build();
        when(examSessionRepository.findById(501L)).thenReturn(Optional.of(moving));
        when(roomRepository.findById(2L)).thenReturn(Optional.of(room));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(moving));
        when(hardConstraintValidator.validateDragDrop(moving, date, 1, room, List.of())).thenReturn(List.of());

        var noOp = examScheduleService.moveSession(DragDropDTO.builder().sessionId(501L)
                .targetRoomId(2L).targetDate(date).targetTimeSlot(1).build());
        var moved = examScheduleService.moveSession(DragDropDTO.builder().sessionId(501L)
                .targetRoomId(2L).targetDate(date).targetTimeSlot(2).build());

        assertTrue(noOp.isMoved());
        assertEquals("A102", noOp.getSession().getRoomCode());
        assertFalse(moved.isMoved());
        assertEquals("ROOM_INACTIVE", moved.getConflicts().getFirst().getConflictType());
        assertEquals(date, moving.getExamDate());
        assertEquals(1, moving.getTimeSlot());
        verify(examSessionRepository, never()).save(any());
        verify(hardConstraintValidator).validateDragDrop(moving, date, 1, room, List.of());
        verifyNoMoreInteractions(hardConstraintValidator);
    }

    @Test
    void moveSession_rejectsLockedSchedule() {
        ExamSchedule lockedSchedule = ExamSchedule.builder().id(10L).status("PUBLISHED").isLocked(true).build();
        Room room = Room.builder().id(1L).roomCode("A101").capacity(40).isActive(true).build();
        ExamSession moving = ExamSession.builder().id(501L).examSchedule(lockedSchedule).room(room).build();

        when(examSessionRepository.findById(501L)).thenReturn(Optional.of(moving));

        DragDropDTO req = DragDropDTO.builder()
                .sessionId(501L)
                .targetRoomId(2L)
                .targetDate(LocalDate.of(2026, 12, 17))
                .targetTimeSlot(2)
                .build();

        assertThrows(BusinessException.class, () -> examScheduleService.moveSession(req));
        verify(examSessionRepository, never()).save(any());
    }

    @Test
    void moveSession_persistsAndReturnsUpdatedSessionWhenValid() {
        ExamSchedule schedule = ExamSchedule.builder().id(10L).status("DRAFT").isLocked(false).build();
        Room oldRoom = Room.builder().id(1L).roomCode("A101").capacity(40).isActive(true).build();
        Room targetRoom = Room.builder().id(2L).roomCode("B201").capacity(50).isActive(true).build();
        Subject subject = Subject.builder().id(100L).subjectCode("IT101").subjectName("Cấu trúc dữ liệu").build();

        ExamSession moving = ExamSession.builder()
                .id(501L)
                .examSchedule(schedule)
                .examDate(LocalDate.of(2026, 12, 16))
                .timeSlot(1)
                .durationMinutes(90)
                .room(oldRoom)
                .subject(subject)
                .build();

        when(examSessionRepository.findById(501L)).thenReturn(Optional.of(moving));
        when(roomRepository.findById(2L)).thenReturn(Optional.of(targetRoom));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(moving));
        when(hardConstraintValidator.validateDragDrop(any(), any(), anyInt(), any(), any())).thenReturn(List.of());
        when(examSessionRepository.save(any(ExamSession.class))).thenAnswer(inv -> inv.getArgument(0));

        DragDropDTO req = DragDropDTO.builder()
                .sessionId(501L)
                .targetRoomId(2L)
                .targetDate(LocalDate.of(2026, 12, 17))
                .targetTimeSlot(3)
                .build();

        DragDropResultDTO result = examScheduleService.moveSession(req);

        assertTrue(result.isMoved());
        assertNotNull(result.getSession());
        assertEquals("B201", result.getSession().getRoomCode());
        assertEquals(3, result.getSession().getTimeSlot());
        verify(examSessionRepository).save(moving);
    }
}
