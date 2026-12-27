package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamRoomStudent;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamRoomStudentRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

class SeatingBalancedCapacityRegressionTest {

    private final ExamSessionRepository sessions = mock(ExamSessionRepository.class);
    private final StudentRegistrationRepository registrations = mock(StudentRegistrationRepository.class);
    private final SeatingRollCallService service = new SeatingRollCallService(sessions, registrations);

    @Test
    void unequalCapacityDoesNotDumpAllRemainderIntoFirstRoomWithSpace() {
        List<StudentRegistration> reversed = new ArrayList<>(roster(12));
        Collections.reverse(reversed);
        List<Room> rooms = List.of(room(3L, "QA-C", 1), room(1L, "QA-A", 8), room(2L, "QA-B", 8));

        Map<Long, List<StudentRegistration>> actual = service.distributeStudentsAcrossRooms(reversed, rooms);

        assertEquals(List.of(1, 6, 5), actual.values().stream().map(List::size).toList());
        assertEquals(List.of(3L, 1L, 2L), List.copyOf(actual.keySet()));
        assertEquals(ids(roster(12)), ids(actual.values().stream().flatMap(List::stream).toList()));
        assertEquals("SV12", reversed.get(0).getMssv(), "The supplied roster must not be mutated");
    }

    @Test
    void originalIssue60AllocatesTwelveAcrossOneTwentyTwentyInVietnameseRosterOrder() {
        // Small room, then residual capacity split across the two large rooms.
        // IDs 02/03 share a DOB; ID 01 sorts later despite its smaller MSSV.
        var students = new ArrayList<>(List.of(
                literalStudent(2, "Phạm Bình An", 1),
                literalStudent(3, "Phạm Bình An", 1),
                literalStudent(1, "Phạm Bình An", 2),
                literalStudent(4, "Phạm Minh An", 1),
                literalStudent(5, "Phạm Văn An", 1)));
        IntStream.rangeClosed(6, 12)
                .mapToObj(i -> literalStudent(i, "Phạm Văn Bình", 1))
                .forEach(students::add);
        List<String> expectedOrder = ids(students);
        Collections.reverse(students);
        List<String> before = ids(students);
        var rooms = List.of(room(3L, "QA-R3", 1), room(1L, "QA-R1", 20), room(2L, "QA-R2", 20));

        Map<Long, List<StudentRegistration>> actual = service.distributeStudentsAcrossRooms(students, rooms);

        assertEquals(List.of(1, 6, 5), actual.values().stream().map(List::size).toList());
        assertEquals(expectedOrder, ids(actual.values().stream().flatMap(List::stream).toList()));
        assertEquals(before, ids(students), "The original roster must be preserved");
        assertTrue(rooms.stream().allMatch(room -> actual.get(room.getId()).size() <= room.getCapacity()));
        assertThrows(BusinessException.class,
                () -> service.distributeStudentsAcrossRooms(students,
                        List.of(room(3L, "QA-R3", 1), room(1L, "QA-R1", 3), room(2L, "QA-R2", 7))));
    }

    private static StudentRegistration literalStudent(int id, String name, int dayOfBirth) {
        return StudentRegistration.builder().id((long) id).mssv("QA-S%02d".formatted(id))
                .fullName(name).dateOfBirth(LocalDate.of(2000, 1, dayOfBirth)).classGroup("QA").build();
    }

    @Test
    void allocationHandlesZeroCapacityExactFitAndEmptyRoster() {
        var choices = List.of(room(1L, "QA-A", 0), room(2L, "QA-B", 2), room(3L, "QA-C", 1));
        assertEquals(List.of(0, 2, 1), service.distributeStudentsAcrossRooms(roster(3), choices)
                .values().stream().map(List::size).toList());
        assertEquals(List.of(0, 0, 0), service.distributeStudentsAcrossRooms(List.of(), choices)
                .values().stream().map(List::size).toList());
        assertThrows(BusinessException.class, () -> service.distributeStudentsAcrossRooms(roster(4), choices));
    }

    @Test
    void oneRoomMaintainsExistingOrderingAndCapacityBound() {
        var selected = List.of(room(1L, "QA-A", 10));
        assertEquals(ids(roster(10)), ids(service.distributeStudentsAcrossRooms(roster(10), selected).get(1L)));
        assertThrows(BusinessException.class, () -> service.distributeStudentsAcrossRooms(roster(11), selected));
    }

    @Test
    void duplicateRoomsAreRejectedRatherThanSilentlyLosingCandidates() {
        var invalid = List.of(room(1L, "QA-A", 10), room(1L, "QA-B", 10));
        assertThrows(BusinessException.class, () -> service.distributeStudentsAcrossRooms(roster(8), invalid));
    }

    @Test
    void capacitySumCannotOverflowOnAValidPartition() {
        var choices = List.of(room(1L, "QA-A", Integer.MAX_VALUE), room(2L, "QA-B", Integer.MAX_VALUE));
        assertEquals(List.of(3, 2), service.distributeStudentsAcrossRooms(roster(5), choices)
                .values().stream().map(List::size).toList());
    }

    @Test
    void generateExistingMultiRoomSessionKeepsBothRepresentationsAndMergedSbdFormat() {
        var roomRows = mock(ExamRoomStudentRepository.class);
        service.setExamRoomStudentRepository(roomRows);
        var draft = ExamSchedule.builder().id(101L).status("DRAFT").academicTerm("2026.1").build();
        var subject = Subject.builder().id(1L).subjectCode("QA-SUB").build();
        List<ExamSession> peers = List.of(
                session(901L, draft, subject, room(1L, "A", 1)),
                session(902L, draft, subject, room(2L, "B", 8)),
                session(903L, draft, subject, room(3L, "C", 8))
        );
        Map<Long, StudentRegistration> lookup = new LinkedHashMap<>();
        for (StudentRegistration row : roster(12)) {
            ExamSession source = peers.get(row.getId() == 1 ? 0 : row.getId() < 10 ? 1 : 2);
            source.getRegistrations().add(row);
            row.setExamSession(source);
            lookup.put(row.getId(), row);
        }
        when(sessions.findByExamScheduleId(101L)).thenReturn(peers);
        for (ExamSession peer : peers) when(sessions.findById(peer.getId())).thenReturn(Optional.of(peer));

        // Same repository method the real service calls; emulate the row move and reload without an SQL engine.
        when(registrations.reassignExamSession(anyLong(), anyLong())).thenAnswer(call -> {
            StudentRegistration row = lookup.get((Long) call.getArgument(0));
            long id = call.getArgument(1);
            ExamSession destination = peers.stream().filter(peer -> peer.getId() == id).findFirst().orElseThrow();
            row.getExamSession().getRegistrations().remove(row);
            row.setExamSession(destination);
            destination.getRegistrations().add(row);
            return 1;
        });
        when(registrations.save(any(StudentRegistration.class))).thenAnswer(call -> call.getArgument(0));
        when(roomRows.save(any(ExamRoomStudent.class))).thenAnswer(call -> call.getArgument(0));

        var selectedRoom = service.generateSeatingForScheduleRoom(101L, 1L);

        assertEquals(List.of(1, 6, 5), peers.stream().map(peer -> peer.getRegistrations().size()).toList());
        assertEquals("HK126_A_001", selectedRoom.getFirst().getSbd());
        assertEquals("HK126_B_006", lookup.get(7L).getSbd());
        assertEquals("HK126_C_001", lookup.get(8L).getSbd());
        assertEquals("HK126_C_005", lookup.get(12L).getSbd());
        assertEquals(12, lookup.values().stream().map(StudentRegistration::getSbd).distinct().count());

        var persisted = ArgumentCaptor.forClass(ExamRoomStudent.class);
        verify(roomRows, times(12)).save(persisted.capture());
        assertTrue(persisted.getAllValues().stream().allMatch(row -> 101L == row.getExamScheduleId()));
        assertEquals(lookup.values().stream().map(StudentRegistration::getSbd).collect(java.util.stream.Collectors.toSet()),
                persisted.getAllValues().stream().map(ExamRoomStudent::getSbdCode).collect(java.util.stream.Collectors.toSet()));
    }

    private static Room room(long id, String code, int capacity) {
        return Room.builder().id(id).roomCode(code).capacity(capacity).build();
    }

    private static List<StudentRegistration> roster(int count) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(i -> StudentRegistration.builder().id((long) i).mssv("SV%02d".formatted(i))
                        .fullName("Fixture An").classGroup("QA").build())
                .toList();
    }

    private static List<String> ids(List<StudentRegistration> roster) {
        return roster.stream().map(StudentRegistration::getMssv).toList();
    }

    private static ExamSession session(long id, ExamSchedule schedule, Subject subject, Room room) {
        return ExamSession.builder().id(id).examSchedule(schedule).subject(subject).room(room)
                .examDate(LocalDate.of(2027, 1, 12)).timeSlot(1).registrations(new ArrayList<>()).build();
    }
}

