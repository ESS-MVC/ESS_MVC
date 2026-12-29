package com.ess.modules.schedule.service;

import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.dto.ConstraintDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.DragDropDTO;
import com.ess.modules.schedule.dto.DragPeerRegistrationRow;
import com.ess.modules.schedule.dto.DragDropResultDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.mapper.ScheduleMatrixMapper;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DragDropCollisionPublicBoundaryTest {
    private static final LocalDate FIRST = LocalDate.of(2027, 1, 4);
    private static final LocalDate LAST = FIRST.plusDays(5);

    @ParameterizedTest(name = "{0} must surface {1} before a write")
    @CsvSource({
            "student, STUDENT_TIME_CONFLICT",
            "room, ROOM_DUPLICATE",
            "capacity, ROOM_CAPACITY_OVERFLOW",
            "lab, SPECIAL_ROOM_MISMATCH"
    })
    void publicDragPropagatesRealHardConstraintAndDoesNotSave(String collision, String conflictType) {
        var scenario = new Scenario("capacity".equals(collision) ? 1 : 25,
                "lab".equals(collision) ? "COMPUTER_ROOM" : "NONE");
        if ("student".equals(collision) || "room".equals(collision)) {
            boolean sharedStudent = "student".equals(collision);
            var parallelRoom = sharedStudent ? room(3, 25, "STANDARD") : scenario.target;
            var parallel = ExamSession.builder().id(201L).examSchedule(scenario.parent).examDate(FIRST).timeSlot(2)
                    .durationMinutes(90).subject(subject(11, "NONE")).room(parallelRoom)
                    .invigilators(teachers(21, 22)).registrations(List.of(enrollment(sharedStudent ? "SYN-1" : "SYN-3")))
                    .build();
            scenario.stubPeerMetadata(List.of(parallel));
            when(scenario.sessions.findDragPeerRegistrationRows(Set.of(201L))).thenReturn(
                    List.of(new DragPeerRegistrationRow(201L, 7001L, parallel.getRegistrations().getFirst().getMssv())));
        }

        scenario.assertRejected(scenario.move(FIRST), conflictType);
    }

    @Test
    void lockedDragValidatesGlobalPeerConflictsInExactlyThePriorOrderWithoutHydratingPeerRegistrations() {
        var scenario = new Scenario(25, "NONE");
        var peerRoom = room(3, 1, "STANDARD");
        var r1 = StudentRegistration.builder().id(9001L).mssv("SYN-1").fullName("first duplicate").build();
        var r2 = StudentRegistration.builder().id(9002L).mssv("SYN-1").fullName("second duplicate").build();
        var fullPeer = ExamSession.builder().id(201L).examSchedule(scenario.parent).examDate(FIRST).timeSlot(2)
                .durationMinutes(90).subject(subject(11, "NONE")).room(peerRoom)
                .invigilators(teachers(21, 22)).registrations(List.of(r1, r2,
                        StudentRegistration.builder().id(9003L).fullName("no MSSV").build())).build();
        var emptyPeer = ExamSession.builder().id(202L).examSchedule(scenario.parent).examDate(FIRST).timeSlot(3)
                .durationMinutes(90).subject(subject(12, "NONE")).room(room(4, 25, "STANDARD"))
                .invigilators(teachers(23, 24)).registrations(List.of()).build();
        var expected = new HardConstraintValidator().validateDragDrop(
                scenario.exam, FIRST, 2, scenario.target, List.of(fullPeer, emptyPeer));
        assertEquals(List.of("ROOM_CAPACITY_OVERFLOW", "STUDENT_TIME_CONFLICT", "STUDENT_TIME_CONFLICT"),
                expected.stream().map(Conflict::getConflictType).toList());

        var lazyPeer = spy(fullPeer);
        doThrow(new AssertionError("peer registration collection must not be loaded")).when(lazyPeer).getRegistrations();
        scenario.stubPeerMetadata(List.of(lazyPeer, emptyPeer));
        when(scenario.sessions.findDragPeerRegistrationRows(Set.of(201L, 202L))).thenReturn(List.of(
                new DragPeerRegistrationRow(201L, r2.getId(), r2.getMssv()),
                new DragPeerRegistrationRow(201L, r1.getId(), r1.getMssv()),
                new DragPeerRegistrationRow(201L, 9003L, null)));
        when(scenario.sessions.findDragConflictNames(Set.of(r2.getId()))).thenReturn(
                List.<Object[]>of(new Object[]{r2.getId(), r2.getFullName()}));

        var result = scenario.move(FIRST);
        assertFalse(result.isMoved());
        assertEquals(expected, result.getConflicts(), "full ordered conflict details, not just types");
        verify(scenario.sessions).findDragPeerMetadataRows(1L, 101L);
        verify(scenario.sessions).findDragConflictNames(Set.of(r2.getId()));
        verify(scenario.sessions, never()).save(any(ExamSession.class));
    }

    @Test
    void lockedDragChecksMandatoryPeerMetadataAndAllConflictsEvenWithLegacyDisabledFlags() {
        var scenario = new Scenario(25, "NONE");
        var config = mock(ConstraintConfigService.class);
        when(config.getHardConstraints()).thenReturn(List.of(
                ConstraintDTO.builder().constraintCode("HC-02").isEnabled(false).build(),
                ConstraintDTO.builder().constraintCode("HC-04").isEnabled(false).build(),
                ConstraintDTO.builder().constraintCode("HC-09").isEnabled(false).build()));
        scenario.validator.setConstraintConfigService(config);

        var badSlot = ExamSession.builder().id(201L).examSchedule(scenario.parent).examDate(FIRST).timeSlot(5)
                .durationMinutes(90).subject(subject(11, "NONE")).room(room(3, 25, "STANDARD"))
                .invigilators(List.of()).build();
        var wrongRoom = ExamSession.builder().id(202L).examSchedule(scenario.parent).examDate(FIRST).timeSlot(2)
                .durationMinutes(90).subject(subject(12, "DRAWING")).room(scenario.target)
                .invigilators(teachers(21, 22)).build();
        var wrongFaculty = ExamSession.builder().id(203L).examSchedule(scenario.parent).examDate(FIRST).timeSlot(2)
                .durationMinutes(90).subject(Subject.builder().id(13L).subjectCode("SYN-CNTT")
                        .subjectName("Môn thử").faculty("CNTT").examFormat("ESSAY").isGeneral(false).build())
                .room(room(4, 25, "STANDARD")).invigilators(List.of(
                        Invigilator.builder().id(21L).facultyId(2L).fullName("SYN-21").build(),
                        Invigilator.builder().id(23L).facultyId(2L).fullName("SYN-23").build())).build();
        var peers = List.of(badSlot, wrongRoom, wrongFaculty);
        var expected = new HardConstraintValidator().validateDragDrop(
                scenario.exam, FIRST, 2, scenario.target, peers);
        var types = expected.stream().map(Conflict::getConflictType).toList();
        assertTrue(types.containsAll(List.of("HC09_INVALID_TIME_SLOT", "ROOM_DUPLICATE",
                "HC04_INVIGILATOR_COUNT", "INVIGILATOR_DUPLICATE", "HC06_FACULTY_MISMATCH", "SPECIAL_ROOM_MISMATCH")));
        scenario.stubPeerMetadata(peers);
        var result = scenario.move(FIRST);
        assertFalse(result.isMoved());
        assertEquals(expected, result.getConflicts());
        verifyNoInteractions(config);
        verify(scenario.sessions, never()).findDragConflictNames(any());
        verify(scenario.sessions, never()).save(any(ExamSession.class));
    }

    @ParameterizedTest(name = "{0} days from first, enabled={1}, expected={2}")
    @CsvSource({
            "-1, true, TIMEFRAME_OUT_OF_RANGE",
            "6, true, TIMEFRAME_OUT_OF_RANGE",
            "2, true, TIMEFRAME_EXCLUDED_DATE",
            "3, false, TIMEFRAME_SLOT_DISABLED",
            "0, true, ACCEPTED",
            "5, true, ACCEPTED"
    })
    void publicDragRespectsConfiguredDateAndSlotBoundaries(int offset, boolean enabled, String expected) {
        var scenario = new Scenario(25, "NONE");
        var timeframes = mock(ExamTimeframeConfigRepository.class);
        scenario.service.setExamTimeframeConfigRepository(timeframes);
        var slot = ExamSlotConfig.builder().slotNumber(2).startTime(LocalTime.of(10, 0))
                .durationMinutes(90).bufferMinutes(15).enabled(enabled).build();
        when(timeframes.findTopByOrderByIdDesc()).thenReturn(Optional.of(ExamTimeframeConfig.builder()
                .startDate(FIRST).endDate(LAST).excludedDates(Set.of(FIRST.plusDays(2))).slots(List.of(slot)).build()));
        if ("ACCEPTED".equals(expected)) {
            when(scenario.sessions.save(any(ExamSession.class))).thenAnswer(call -> call.getArgument(0));
        }

        LocalDate destinationDate = FIRST.plusDays(offset);
        var result = scenario.move(destinationDate);
        if ("ACCEPTED".equals(expected)) {
            assertTrue(result.isMoved());
            assertTrue(result.getConflicts().isEmpty());
            assertEquals(destinationDate, scenario.exam.getExamDate());
            assertEquals(2, scenario.exam.getTimeSlot());
            assertEquals(scenario.target.getId(), scenario.exam.getRoom().getId());
            verify(scenario.sessions).save(scenario.exam);
        } else {
            scenario.assertRejected(result, expected);
        }
    }

    @ParameterizedTest(name = "own range offset={0}, has a wider global config={1}")
    @CsvSource({"-1, false", "6, false", "-1, true", "6, true"})
    void dragNeverMovesOutsideItsOwnSavedScheduleRange(int offset, boolean hasWiderConfig) {
        var scenario = new Scenario(25, "NONE");
        scenario.parent.setStartDate(FIRST);
        scenario.parent.setEndDate(LAST);
        if (hasWiderConfig) {
            var timeframes = mock(ExamTimeframeConfigRepository.class);
            when(timeframes.findTopByOrderByIdDesc()).thenReturn(Optional.of(ExamTimeframeConfig.builder()
                    .startDate(FIRST.minusDays(10)).endDate(LAST.plusDays(10))
                    .slots(List.of(ExamSlotConfig.builder().slotNumber(2).startTime(LocalTime.of(10, 0))
                            .durationMinutes(90).bufferMinutes(15).enabled(true).build())).build()));
            scenario.service.setExamTimeframeConfigRepository(timeframes);
        }
        when(scenario.sessions.save(any(ExamSession.class))).thenAnswer(call -> call.getArgument(0));

        scenario.assertRejected(scenario.move(FIRST.plusDays(offset)), "TIMEFRAME_OUT_OF_RANGE");
    }

    @ParameterizedTest
    @CsvSource({"0, true, true", "5, true, true", "-1, false, true", "6, true, false"})
    void dragOwnExactBoundaryAndUnboundedLegacyRemainLegal(int offset, boolean start, boolean end) {
        var scenario = new Scenario(25, "NONE");
        scenario.parent.setStartDate(start ? FIRST : null);
        scenario.parent.setEndDate(end ? LAST : null);
        when(scenario.sessions.save(any(ExamSession.class))).thenAnswer(call -> call.getArgument(0));

        var result = scenario.move(FIRST.plusDays(offset));
        assertTrue(result.isMoved());
        assertTrue(result.getConflicts().isEmpty());
        assertEquals(FIRST.plusDays(offset), scenario.exam.getExamDate());
        verify(scenario.sessions).save(scenario.exam);
    }


    @Test
    void historicalDraftCannotMoveWhenMvcGuardIsWiredEvenIfLegacyModeIsSelected() {
        var scenario = new Scenario(25, "NONE");
        scenario.parent.setPolicyVersion(1);
        var guard=mock(com.ess.modules.solver.optimizer.SectionMutationGuard.class);
        org.springframework.test.util.ReflectionTestUtils.setField(scenario.service,"sectionMutation",guard);
        assertEquals(409,assertThrows(com.ess.common.exception.BusinessException.class,
                () -> scenario.move(FIRST)).getCode());
        verify(scenario.rooms,never()).findById(anyLong());
        verify(scenario.sessions,never()).save(any(ExamSession.class));
        assertEquals(1,scenario.exam.getTimeSlot());
    }

    @Test
    void historicalDraftSessionDeleteFailsBeforeSessionMutation() {
        var scenario=new Scenario(25,"NONE");
        scenario.parent.setPolicyVersion(1);
        org.springframework.test.util.ReflectionTestUtils.setField(scenario.service,"sectionMutation",
                mock(com.ess.modules.solver.optimizer.SectionMutationGuard.class));
        assertEquals(409,assertThrows(com.ess.common.exception.BusinessException.class,
                ()->scenario.service.deleteSession(1L,101L)).getCode());
        verify(scenario.sessions,never()).findById(101L);
        verify(scenario.sessions,never()).delete(any(ExamSession.class));
    }

    private static final class Scenario {
        private final ExamSessionRepository sessions = mock(ExamSessionRepository.class);
        private final ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
        private final RoomRepository rooms = mock(RoomRepository.class);
        private final HardConstraintValidator validator = new HardConstraintValidator();
        private final ExamScheduleServiceImpl service = new ExamScheduleServiceImpl(
                schedules, sessions, rooms, validator, new ScheduleMatrixMapper());
        private final ExamSchedule parent = ExamSchedule.builder().id(1L).status("DRAFT").build();
        private final Room home = room(1, 25, "STANDARD");
        private final Room target;
        private final ExamSession exam;

        Scenario(int destinationCapacity, String specialRoom) {
            target = room(2, destinationCapacity, "STANDARD");
            exam = ExamSession.builder().id(101L).examSchedule(parent).examDate(FIRST).timeSlot(1)
                    .durationMinutes(90).room(home).subject(subject(10, specialRoom))
                    .invigilators(teachers(11, 12)).registrations(List.of(enrollment("SYN-1"), enrollment("SYN-2")))
                    .build();
            when(sessions.findScheduleIdBySessionId(101L)).thenReturn(Optional.of(1L));
            when(schedules.findByIdForUpdate(1L)).thenReturn(Optional.of(parent));
            when(sessions.findById(101L)).thenReturn(Optional.of(exam));
            when(sessions.findDragPeerMetadataRows(1L, 101L)).thenReturn(List.of());
            when(rooms.findById(2L)).thenReturn(Optional.of(target));
        }

        void stubPeerMetadata(List<ExamSession> peers) {
            var rows = new java.util.ArrayList<Object[]>();
            for (ExamSession peer : peers) {
                var invigilators = peer.getInvigilators();
                if (invigilators == null || invigilators.isEmpty()) {
                    rows.add(peerMetadataRow(peer, null));
                } else {
                    for (var invigilator : invigilators) {
                        rows.add(peerMetadataRow(peer, invigilator));
                    }
                }
            }
            when(sessions.findDragPeerMetadataRows(1L, 101L)).thenReturn(rows);
        }

        private Object[] peerMetadataRow(ExamSession p, Invigilator i) {
            Room r = p.getRoom();
            Subject s = p.getSubject();
            return new Object[]{p.getId(), p.getExamDate(), p.getTimeSlot(), p.getDurationMinutes(), p.getStatus(),
                    r == null ? null : r.getId(), r == null ? null : r.getRoomCode(),
                    r == null ? null : r.getCapacity(), r == null ? null : r.getRoomType(),
                    r == null ? null : r.getBuilding(), r == null ? null : r.getFloor(), r == null ? null : r.isActive(),
                    s == null ? null : s.getId(), s == null ? null : s.getSubjectCode(), s == null ? null : s.getSubjectName(),
                    s == null ? null : s.getFaculty(), s == null ? null : s.getExamFormat(),
                    s == null ? null : s.getSpecialRoomRequirement(), s == null ? null : s.isGeneral(),
                    s == null ? null : s.getDefaultDuration(), s == null ? null : s.getExpectedStudents(),
                    s == null ? null : s.getResponsibleDepartmentId(), s == null ? null : s.getTargetWeek(),
                    i == null ? null : i.getId(), i == null ? null : i.getTeacherCode(), i == null ? null : i.getFullName(),
                    i == null ? null : i.getMaxDutySlots(), i == null ? null : i.getFacultyId(),
                    i == null ? null : i.getDepartmentId(), i == null ? null : i.isActive()};
        }

        DragDropResultDTO move(LocalDate date) {
            return service.moveSession(DragDropDTO.builder().sessionId(101L).targetRoomId(2L)
                    .targetDate(date).targetTimeSlot(2).build());
        }

        void assertRejected(DragDropResultDTO result, String expected) {
            assertFalse(result.isMoved());
            assertEquals(List.of(expected), result.getConflicts().stream().map(Conflict::getConflictType).toList());
            assertTrue(result.getConflicts().getFirst().isHardConstraint());
            assertEquals(FIRST, exam.getExamDate());
            assertEquals(1, exam.getTimeSlot());
            assertEquals(home.getId(), exam.getRoom().getId());
            verify(sessions, never()).save(any(ExamSession.class));
        }
    }

    private static StudentRegistration enrollment(String code) {
        return StudentRegistration.builder().mssv(code).fullName("Synthetic student " + code).build();
    }

    private static Room room(long id, int capacity, String roomType) {
        return Room.builder().id(id).roomCode("SYN-ROOM-" + id).capacity(capacity).roomType(roomType)
                .isActive(true).build();
    }

    private static Subject subject(long id, String roomRequirement) {
        return Subject.builder().id(id).subjectCode("SYN-SUBJECT-" + id).subjectName("Synthetic theory").faculty("CNTT")
                .isGeneral(false).examFormat("ESSAY").specialRoomRequirement(roomRequirement).build();
    }

    private static List<Invigilator> teachers(long firstId, long secondId) {
        return List.of(
                Invigilator.builder().id(firstId).fullName("Synthetic " + firstId).facultyId(1L).departmentId(7L).build(),
                Invigilator.builder().id(secondId).fullName("Synthetic " + secondId).facultyId(1L).departmentId(8L).build());
    }
}
