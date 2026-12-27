package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.dto.SeatingCandidateDTO;
import com.ess.modules.schedule.entity.ExamRoomStudent;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamRoomStudentRepository;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("[ESS-66][ESS-239] SBD Generator & Room Preview Unit Tests")
class SbdGeneratorAndPreviewTest {

    @Mock
    private ExamSessionRepository examSessionRepository;

    @Mock
    private StudentRegistrationRepository studentRegistrationRepository;

    @Mock
    private ExamRoomStudentRepository examRoomStudentRepository;

    private SeatingRollCallService service;

    @BeforeEach
    void setUp() {
        service = new SeatingRollCallService(examSessionRepository, studentRegistrationRepository);
        service.setExamRoomStudentRepository(examRoomStudentRepository);
    }

    private StudentRegistration reg(Long id, String mssv, String fullName, String classGroup) {
        return StudentRegistration.builder()
                .id(id)
                .mssv(mssv)
                .fullName(fullName)
                .classGroup(classGroup)
                .build();
    }

    @Test
    @DisplayName("[ESS-239] formatStandardSbd formats [Ma_Dot]_[Phong]_[STT] with 3-digit zero-padding (001..999)")
    void formatStandardSbd_FormatsNormalizedTermRoomAnd3DigitPadding() {
        assertEquals("HK126_A201_001", service.formatStandardSbd("HK1 2026-2027", "A201", 1));
        assertEquals("HK126_A201_042", service.formatStandardSbd("HK126", "A-201", 42));
        assertEquals("HK226_B102_999", service.formatStandardSbd("2026.2", "B102", 999));
        assertEquals("HK125_C305_010", service.formatStandardSbd("HK1_2025", "C 305", 10));
    }

    @Test
    @DisplayName("[ESS-239] autoSortAndGenerateSbd generates unique [Ma_Dot]_[Phong]_[STT] sorted A-Z and persists to exam_room_students")
    void autoSortAndGenerateSbd_GeneratesStandardizedFormatAndPersistsBothTables() {
        ExamSchedule schedule = ExamSchedule.builder().id(10L).academicTerm("HK1 2026-2027").status("DRAFT").isLocked(false).build();
        Room room = Room.builder().id(1L).roomCode("A201").capacity(40).build();
        ExamSession session = ExamSession.builder()
                .id(100L)
                .examSchedule(schedule)
                .room(room)
                .examDate(LocalDate.of(2026, 12, 20))
                .timeSlot(1)
                .registrations(new ArrayList<>(List.of(
                        reg(1L, "4651050003", "Nguyễn Văn Cường", "CNTT46A"),
                        reg(2L, "4651050001", "Lê Thị An", "CNTT46A"),
                        reg(3L, "4651050002", "Trần Minh Bình", "CNTT46B")
                )))
                .build();

        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        when(studentRegistrationRepository.save(any(StudentRegistration.class))).thenAnswer(inv -> inv.getArgument(0));
        when(examRoomStudentRepository.save(any(ExamRoomStudent.class))).thenAnswer(inv -> inv.getArgument(0));

        List<SeatingCandidateDTO> result = service.autoSortAndGenerateSbd(100L);

        assertEquals(3, result.size());
        assertEquals("HK126_A201_001", result.get(0).getSbd());
        assertEquals("Lê Thị An", result.get(0).getFullName());
        assertEquals(1, result.get(0).getSeatNumber());

        assertEquals("HK126_A201_002", result.get(1).getSbd());
        assertEquals("Trần Minh Bình", result.get(1).getFullName());
        assertEquals(2, result.get(1).getSeatNumber());

        assertEquals("HK126_A201_003", result.get(2).getSbd());
        assertEquals("Nguyễn Văn Cường", result.get(2).getFullName());
        assertEquals(3, result.get(2).getSeatNumber());

        ArgumentCaptor<ExamRoomStudent> roomStudentCaptor = ArgumentCaptor.forClass(ExamRoomStudent.class);
        verify(examRoomStudentRepository, times(3)).save(roomStudentCaptor.capture());
        List<String> savedSbds = roomStudentCaptor.getAllValues().stream().map(ExamRoomStudent::getSbdCode).toList();
        assertEquals(List.of("HK126_A201_001", "HK126_A201_002", "HK126_A201_003"), savedSbds);
    }

    @Test
    @DisplayName("[ESS-239] SBD remains 100% unique when dividing students across multiple rooms in the same schedule")
    void autoSortAndGenerateSbd_AcrossMultipleRooms_Guarantees100PercentUniqueSbds() {
        ExamSchedule schedule = ExamSchedule.builder().id(11L).academicTerm("HK126").status("DRAFT").isLocked(false).build();
        Room room1 = Room.builder().id(1L).roomCode("A201").capacity(30).build();
        Room room2 = Room.builder().id(2L).roomCode("A202").capacity(30).build();

        List<StudentRegistration> r1Regs = new ArrayList<>();
        List<StudentRegistration> r2Regs = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            r1Regs.add(reg((long) i, String.format("465105%04d", i), "Nguyễn Văn " + (char) ('A' + (i % 26)), "CNTT46A"));
            r2Regs.add(reg((long) (100 + i), String.format("465106%04d", i), "Trần Thị " + (char) ('A' + (i % 26)), "CNTT46B"));
        }

        ExamSession s1 = ExamSession.builder().id(201L).examSchedule(schedule).room(room1)
                .examDate(LocalDate.of(2026, 12, 20)).timeSlot(1).registrations(r1Regs).build();
        ExamSession s2 = ExamSession.builder().id(202L).examSchedule(schedule).room(room2)
                .examDate(LocalDate.of(2026, 12, 20)).timeSlot(1).registrations(r2Regs).build();

        when(examSessionRepository.findById(201L)).thenReturn(Optional.of(s1));
        when(examSessionRepository.findById(202L)).thenReturn(Optional.of(s2));
        when(studentRegistrationRepository.save(any(StudentRegistration.class))).thenAnswer(inv -> inv.getArgument(0));
        when(examRoomStudentRepository.save(any(ExamRoomStudent.class))).thenAnswer(inv -> inv.getArgument(0));

        List<SeatingCandidateDTO> c1 = service.autoSortAndGenerateSbd(201L);
        List<SeatingCandidateDTO> c2 = service.autoSortAndGenerateSbd(202L);

        Set<String> allSbds = new HashSet<>();
        c1.forEach(c -> {
            assertTrue(c.getSbd().matches("^HK126_A201_\\d{3}$"), "Invalid SBD format: " + c.getSbd());
            assertTrue(allSbds.add(c.getSbd()), "Duplicate SBD detected: " + c.getSbd());
        });
        c2.forEach(c -> {
            assertTrue(c.getSbd().matches("^HK126_A202_\\d{3}$"), "Invalid SBD format: " + c.getSbd());
            assertTrue(allSbds.add(c.getSbd()), "Duplicate SBD detected: " + c.getSbd());
        });
        assertEquals(50, allSbds.size());
    }

    @Test
    @DisplayName("[ESS-239] SBD remains 100% unique across multiple sessions sharing the SAME room in one schedule")
    void autoSortAndGenerateSbd_SameRoomMultipleSessions_AvoidsSbdCollisionAcrossSchedule() {
        ExamSchedule schedule = ExamSchedule.builder().id(12L).academicTerm("HK126").status("DRAFT").isLocked(false).build();
        Room room = Room.builder().id(1L).roomCode("A201").capacity(30).build();

        ExamSession s1 = ExamSession.builder().id(301L).examSchedule(schedule).room(room)
                .examDate(LocalDate.of(2026, 12, 20)).timeSlot(1)
                .registrations(new ArrayList<>(List.of(
                        reg(1L, "4651050001", "Nguyễn Văn An", "CNTT46A"),
                        reg(2L, "4651050002", "Trần Thị Bình", "CNTT46A")
                ))).build();
        ExamSession s2 = ExamSession.builder().id(302L).examSchedule(schedule).room(room)
                .examDate(LocalDate.of(2026, 12, 20)).timeSlot(2)
                .registrations(new ArrayList<>(List.of(
                        reg(3L, "4651050003", "Lê Hoàng Cường", "CNTT46B"),
                        reg(4L, "4651050004", "Phạm Minh Đức", "CNTT46B")
                ))).build();

        when(examSessionRepository.findById(301L)).thenReturn(Optional.of(s1));
        when(examSessionRepository.findById(302L)).thenReturn(Optional.of(s2));
        // Simulate the freshly committed peer SBDs read under the same schedule lock.
        when(studentRegistrationRepository.findPeerSbdCodesByScheduleIdForUpdate(eq(12L), anyLong()))
                .thenAnswer(inv -> (Long.valueOf(302L).equals(inv.getArgument(1)) ? s1 : s2)
                        .getRegistrations().stream().map(StudentRegistration::getSbd)
                        .filter(Objects::nonNull).toList());
        when(studentRegistrationRepository.save(any(StudentRegistration.class))).thenAnswer(inv -> inv.getArgument(0));
        when(examRoomStudentRepository.save(any(ExamRoomStudent.class))).thenAnswer(inv -> inv.getArgument(0));

        List<SeatingCandidateDTO> c1 = service.autoSortAndGenerateSbd(301L);
        List<SeatingCandidateDTO> c2 = service.autoSortAndGenerateSbd(302L);

        assertEquals(List.of("HK126_A201_001", "HK126_A201_002"), c1.stream().map(SeatingCandidateDTO::getSbd).toList());
        assertEquals(List.of("HK126_A201_003", "HK126_A201_004"), c2.stream().map(SeatingCandidateDTO::getSbd).toList());
    }

    @Test
    @DisplayName("[ESS-239] autoSortAndGenerateSbd blocks regenerating SBD on PUBLISHED/LOCKED schedule with 403")
    void autoSortAndGenerateSbd_WhenScheduleLocked_ThrowsForbidden403() {
        ExamSchedule locked = ExamSchedule.builder().id(13L).academicTerm("HK126").status("PUBLISHED").isLocked(true).build();
        Room room = Room.builder().id(1L).roomCode("A201").capacity(30).build();
        ExamSession session = ExamSession.builder().id(401L).examSchedule(locked).room(room)
                .registrations(List.of(reg(1L, "4651050001", "Nguyễn Văn An", "CNTT46A"))).build();

        when(examSessionRepository.findById(401L)).thenReturn(Optional.of(session));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.autoSortAndGenerateSbd(401L));
        assertEquals(403, ex.getCode());
    }

    @Test
    @DisplayName("[ESS-239] previewSessionStudents returns persisted exam_room_students when in sync with registrations")
    void previewSessionStudents_WhenPersistedInExamRoomStudents_ReturnsOrderedList() {
        ExamSession session = ExamSession.builder().id(501L).registrations(List.of(
                StudentRegistration.builder().mssv("4651050002").fullName("Trần Minh Bình").classGroup("CNTT46A")
                        .sbd("HK126_A201_002").seatNumber(2).build(),
                StudentRegistration.builder().mssv("4651050001").fullName("Lê Thị An").classGroup("CNTT46A")
                        .sbd("HK126_A201_001").seatNumber(1).build()
        )).build();
        when(examSessionRepository.findById(501L)).thenReturn(Optional.of(session));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(501L)).thenReturn(List.of(
                ExamRoomStudent.builder().examSessionId(501L).seatNumber(1).sbdCode("HK126_A201_001")
                        .mssv("4651050001").fullName("Lê Thị An").classGroup("CNTT46A").build(),
                ExamRoomStudent.builder().examSessionId(501L).seatNumber(2).sbdCode("HK126_A201_002")
                        .mssv("4651050002").fullName("Trần Minh Bình").classGroup("CNTT46A").build()
        ));

        List<SeatingCandidateDTO> preview = service.previewSessionStudents(501L);

        assertEquals(2, preview.size());
        assertEquals("HK126_A201_001", preview.get(0).getSbd());
        assertEquals("Lê Thị An", preview.get(0).getFullName());
        assertEquals("HK126_A201_002", preview.get(1).getSbd());
    }

    @Test
    @DisplayName("[ESS-239][Review #3] previewSessionStudents rebuilds from registrations when DRAFT adds or removes students")
    void previewSessionStudents_WhenSnapshotStaleWithAddedOrRemovedStudent_RebuildsFromRegistrations() {
        ExamSession session = ExamSession.builder().id(503L).registrations(List.of(
                StudentRegistration.builder().mssv("4651050001").fullName("Lê Thị An").classGroup("CNTT46A")
                        .sbd("HK126_A201_001").seatNumber(1).build(),
                StudentRegistration.builder().mssv("4651050003").fullName("Phạm Quốc Cường").classGroup("CNTT46B")
                        .sbd(null).seatNumber(null).build()
        )).build();
        when(examSessionRepository.findById(503L)).thenReturn(Optional.of(session));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(503L)).thenReturn(List.of(
                ExamRoomStudent.builder().examSessionId(503L).seatNumber(1).sbdCode("HK126_A201_001")
                        .mssv("4651050001").fullName("Lê Thị An").classGroup("CNTT46A").build(),
                ExamRoomStudent.builder().examSessionId(503L).seatNumber(2).sbdCode("HK126_A201_002")
                        .mssv("4651050002").fullName("Trần Minh Bình").classGroup("CNTT46A").build()
        ));

        List<SeatingCandidateDTO> preview = service.previewSessionStudents(503L);

        assertEquals(2, preview.size());
        assertEquals(List.of("4651050001", "4651050003"), preview.stream().map(SeatingCandidateDTO::getMssv).toList());
        assertNull(preview.get(1).getSbd());
    }

    @Test
    @DisplayName("[ESS-239][Review #3] previewSessionStudents rebuilds when SBD or seatNumber changed in registrations")
    void previewSessionStudents_WhenSnapshotHasStaleSbdOrSeat_RebuildsFromRegistrations() {
        ExamSession session = ExamSession.builder().id(504L).registrations(List.of(
                StudentRegistration.builder().mssv("4651050001").fullName("Lê Thị An").classGroup("CNTT46A")
                        .sbd("HK126_A201_099").seatNumber(1).build()
        )).build();
        when(examSessionRepository.findById(504L)).thenReturn(Optional.of(session));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(504L)).thenReturn(List.of(
                ExamRoomStudent.builder().examSessionId(504L).seatNumber(1).sbdCode("HK126_A201_001")
                        .mssv("4651050001").fullName("Lê Thị An").classGroup("CNTT46A").build()
        ));

        List<SeatingCandidateDTO> preview = service.previewSessionStudents(504L);

        assertEquals(1, preview.size());
        assertEquals("HK126_A201_099", preview.get(0).getSbd());
    }

    @Test
    @DisplayName("[ESS-239][Review #3] previewSessionStudents returns empty when all students were removed from DRAFT session")
    void previewSessionStudents_WhenRegistrationsEmptied_DoesNotReturnStaleSnapshot() {
        ExamSession session = ExamSession.builder().id(505L).registrations(List.of()).build();
        when(examSessionRepository.findById(505L)).thenReturn(Optional.of(session));

        List<SeatingCandidateDTO> preview = service.previewSessionStudents(505L);

        assertTrue(preview.isEmpty());
    }

    @Test
    @DisplayName("[ESS-239][Review #2] autoSortAndGenerateSbd locks schedule row before reading peers and persists examScheduleId")
    void autoSortAndGenerateSbd_LocksScheduleBeforeReadingPeersAndSetsScheduleId() {
        com.ess.modules.schedule.repository.ExamScheduleRepository scheduleRepo =
                mock(com.ess.modules.schedule.repository.ExamScheduleRepository.class);
        service.setExamScheduleRepository(scheduleRepo);

        ExamSchedule schedule = ExamSchedule.builder().id(20L).academicTerm("HK126").status("DRAFT").isLocked(false).build();
        Room room = Room.builder().id(1L).roomCode("A201").capacity(30).build();
        ExamSession session = ExamSession.builder().id(801L).examSchedule(schedule).room(room)
                .registrations(new ArrayList<>(List.of(reg(1L, "4651050001", "Lê Thị An", "CNTT46A")))).build();

        when(examSessionRepository.findById(801L)).thenReturn(Optional.of(session));
        when(scheduleRepo.findByIdForUpdate(20L)).thenReturn(Optional.of(schedule));
        when(studentRegistrationRepository.save(any(StudentRegistration.class))).thenAnswer(inv -> inv.getArgument(0));
        when(examRoomStudentRepository.save(any(ExamRoomStudent.class))).thenAnswer(inv -> inv.getArgument(0));

        service.autoSortAndGenerateSbd(801L);

        org.mockito.InOrder inOrder = inOrder(scheduleRepo, examSessionRepository, studentRegistrationRepository, examRoomStudentRepository);
        inOrder.verify(scheduleRepo).findByIdForUpdate(20L);
        inOrder.verify(examSessionRepository).findByIdForUpdate(801L);
        inOrder.verify(studentRegistrationRepository).findPeerSbdCodesByScheduleIdForUpdate(20L, 801L);
        inOrder.verify(examRoomStudentRepository).findPeerSbdCodesByScheduleIdForUpdate(20L, 801L);
        inOrder.verify(examRoomStudentRepository).findPeerSbdCodesByOwningScheduleIdForUpdate(20L, 801L);
        verify(examSessionRepository, never()).findByExamScheduleId(anyLong());

        ArgumentCaptor<ExamRoomStudent> ersCaptor = ArgumentCaptor.forClass(ExamRoomStudent.class);
        verify(examRoomStudentRepository).save(ersCaptor.capture());
        assertEquals(20L, ersCaptor.getValue().getExamScheduleId());
        assertEquals("HK126_A201_001", ersCaptor.getValue().getSbdCode());
    }

    @Test
    @DisplayName("SBD allocation protects both stored and owning schedule scope without loading peer rosters")
    void allocationCombinesLockedCurrentReadsIncludingLegacyRoomRows() {
        ExamSchedule schedule = ExamSchedule.builder().id(30L).academicTerm("HK126").status("DRAFT").isLocked(false).build();
        Room room = Room.builder().id(1L).roomCode("A201").capacity(30).build();
        ExamSession session = ExamSession.builder().id(801L).examSchedule(schedule).room(room)
                .registrations(new ArrayList<>(List.of(reg(1L, "SV01", "Nguyen Van An", "CNTT")))).build();

        when(examSessionRepository.findById(801L)).thenReturn(Optional.of(session));
        when(studentRegistrationRepository.findPeerSbdCodesByScheduleIdForUpdate(30L, 801L))
                .thenReturn(List.of(" hk126_a201_001 "));
        when(examRoomStudentRepository.findPeerSbdCodesByScheduleIdForUpdate(30L, 801L))
                .thenReturn(List.of("HK126_A201_002"));
        when(examRoomStudentRepository.findPeerSbdCodesByOwningScheduleIdForUpdate(30L, 801L))
                .thenReturn(List.of("HK126_A201_003", "HK126_A201_004", "HK126_A201_002"));

        List<SeatingCandidateDTO> result = service.autoSortAndGenerateSbd(801L);
        assertEquals("HK126_A201_005", result.get(0).getSbd());
        verify(examSessionRepository, never()).findByExamScheduleId(anyLong());
        verify(examRoomStudentRepository, never()).findByExamSessionIdOrderBySeatNumberAsc(anyLong());
    }

    @Test
    @DisplayName("[ESS-239] previewSessionStudents falls back to A-Z sorted registrations when exam_room_students is empty")
    void previewSessionStudents_WhenNotYetPersisted_ReturnsSortedRegistrations() {
        ExamSession session = ExamSession.builder().id(502L).registrations(List.of(
                StudentRegistration.builder().mssv("4651050002").fullName("Nguyễn Văn Đức").classGroup("CNTT46A").sbd("HK126_A201_002").seatNumber(2).build(),
                StudentRegistration.builder().mssv("4651050001").fullName("Lê Thị An").classGroup("CNTT46A").sbd("HK126_A201_001").seatNumber(1).build()
        )).build();
        when(examSessionRepository.findById(502L)).thenReturn(Optional.of(session));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(502L)).thenReturn(List.of());

        List<SeatingCandidateDTO> preview = service.previewSessionStudents(502L);

        assertEquals(2, preview.size());
        assertEquals("Lê Thị An", preview.get(0).getFullName());
        assertEquals("HK126_A201_001", preview.get(0).getSbd());
        assertEquals("Nguyễn Văn Đức", preview.get(1).getFullName());
    }

    @Test
    @DisplayName("[ESS-239] previewSessionStudents throws ResourceNotFoundException for nonexistent session")
    void previewSessionStudents_WhenSessionNotFound_ThrowsResourceNotFoundException() {
        when(examSessionRepository.findById(999L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.previewSessionStudents(999L));
    }

    @Test
    @DisplayName("[ESS-239] generateSBD(sessionId, roomCode) delegates to standardized SBD persistence")
    void generateSbd_WithRoomCode_PersistsStandardizedSbds() {
        ExamSchedule schedule = ExamSchedule.builder().id(14L).academicTerm("HK1 2026-2027").status("DRAFT").isLocked(false).build();
        Room room = Room.builder().id(1L).roomCode("B205").capacity(30).build();
        ExamSession session = ExamSession.builder().id(601L).examSchedule(schedule).room(room)
                .registrations(new ArrayList<>(List.of(reg(1L, "4651050001", "Lê Thị An", "CNTT46A")))).build();
        when(examSessionRepository.findById(601L)).thenReturn(Optional.of(session));
        when(studentRegistrationRepository.save(any(StudentRegistration.class))).thenAnswer(inv -> inv.getArgument(0));
        when(examRoomStudentRepository.save(any(ExamRoomStudent.class))).thenAnswer(inv -> inv.getArgument(0));

        service.generateSBD(601L, "B205");

        assertEquals("HK126_B205_001", session.getRegistrations().get(0).getSbd());
        verify(examRoomStudentRepository, times(1)).save(any(ExamRoomStudent.class));
    }

    @Test
    @DisplayName("[ESS-239] ensureUniqueSbdsBeforeLock assigns standardized [Ma_Dot]_[Phong]_[STT] SBDs without duplicates")
    void ensureUniqueSbdsBeforeLock_AssignsUniqueStandardizedSbdsAcrossSessions() {
        ExamSchedule schedule = ExamSchedule.builder().id(15L).academicTerm("HK1 2026-2027").status("APPROVED").isLocked(false).build();
        Room room = Room.builder().id(1L).roomCode("A201").capacity(30).build();
        ExamSession s1 = ExamSession.builder().id(701L).examSchedule(schedule).room(room)
                .examDate(LocalDate.of(2026, 12, 20)).timeSlot(1)
                .registrations(new ArrayList<>(List.of(reg(1L, "4651050001", "Nguyễn Văn An", "CNTT46A")))).build();
        ExamSession s2 = ExamSession.builder().id(702L).examSchedule(schedule).room(room)
                .examDate(LocalDate.of(2026, 12, 20)).timeSlot(2)
                .registrations(new ArrayList<>(List.of(reg(2L, "4651050002", "Trần Thị Bình", "CNTT46A")))).build();

        when(examSessionRepository.findByExamScheduleId(15L)).thenReturn(List.of(s1, s2));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(anyLong())).thenReturn(List.of());

        service.ensureUniqueSbdsBeforeLock(15L);

        assertEquals("HK126_A201_001", s1.getRegistrations().get(0).getSbd());
        assertEquals("HK126_A201_002", s2.getRegistrations().get(0).getSbd());
    }

    @Test
    @DisplayName("[ESS-239][Review #5] formatStandardSbd rejects sequenceNumber outside 001..999 with HTTP 409")
    void formatStandardSbd_WhenSequenceOutOfBounds_ThrowsHttp409Conflict() {
        assertEquals("HK126_A201_999", service.formatStandardSbd("HK126", "A201", 999));

        BusinessException over = assertThrows(BusinessException.class,
                () -> service.formatStandardSbd("HK126", "A201", 1000));
        assertEquals(409, over.getCode());

        BusinessException zero = assertThrows(BusinessException.class,
                () -> service.formatStandardSbd("HK126", "A201", 0));
        assertEquals(409, zero.getCode());
    }

    @Test
    @DisplayName("[ESS-239][Review #5] autoSortAndGenerateSbd throws HTTP 409 when 001..999 SBDs are exhausted for the room")
    void autoSortAndGenerateSbd_When999SbdsAlreadyExhausted_ThrowsHttp409Conflict() {
        ExamSchedule schedule = ExamSchedule.builder().id(16L).academicTerm("HK126").status("DRAFT").isLocked(false).build();
        Room room = Room.builder().id(1L).roomCode("A201").capacity(40).build();

        List<StudentRegistration> peerRegs = new ArrayList<>();
        for (int i = 1; i <= 999; i++) {
            peerRegs.add(StudentRegistration.builder()
                    .id((long) i)
                    .mssv("PEER" + i)
                    .fullName("SV Peer " + i)
                    .sbd(String.format("HK126_A201_%03d", i))
                    .build());
        }
        ExamSession peerSession = ExamSession.builder().id(901L).examSchedule(schedule).room(room)
                .registrations(peerRegs).build();
        ExamSession targetSession = ExamSession.builder().id(902L).examSchedule(schedule).room(room)
                .registrations(new ArrayList<>(List.of(reg(2000L, "4651059999", "Lê Thị Quá Giới Hạn", "CNTT46A"))))
                .build();

        when(examSessionRepository.findById(902L)).thenReturn(Optional.of(targetSession));
        when(studentRegistrationRepository.findPeerSbdCodesByScheduleIdForUpdate(16L, 902L))
                .thenReturn(peerSession.getRegistrations().stream().map(StudentRegistration::getSbd).toList());

        BusinessException ex = assertThrows(BusinessException.class, () -> service.autoSortAndGenerateSbd(902L));
        assertEquals(409, ex.getCode());
        assertTrue(ex.getMessage().contains("999"));
        verify(studentRegistrationRepository, never()).save(any(StudentRegistration.class));
    }

    @Test
    @DisplayName("[ESS-239][Review P2-#6] formatStandardSbd caps length at 50 chars and avoids collision across 50-char room codes")
    void formatStandardSbd_WhenRoomCodeIs45Or50Chars_StaysWithin50CharsWithoutCollision() {
        String room45 = "Z".repeat(45);
        String sbd45 = service.formatStandardSbd("HK1 2026", room45, 1);
        assertTrue(sbd45.length() <= 50, "SBD length must be <= 50, got " + sbd45.length() + ": " + sbd45);
        assertTrue(sbd45.startsWith("HK126_"));
        assertTrue(sbd45.endsWith("_001"));

        String room50A = "Z".repeat(49) + "1";
        String room50B = "Z".repeat(49) + "2";
        String sbd50A = service.formatStandardSbd("HK1 2026", room50A, 1);
        String sbd50B = service.formatStandardSbd("HK1 2026", room50B, 1);
        assertTrue(sbd50A.length() <= 50);
        assertTrue(sbd50B.length() <= 50);
        assertNotEquals(sbd50A, sbd50B, "Two distinct 50-char room codes must not collide after shortening");

        String noTermSbdA = service.formatStandardSbd("", room50A, 1);
        String noTermSbdB = service.formatStandardSbd("", room50B, 1);
        assertTrue(noTermSbdA.length() <= 50);
        assertTrue(noTermSbdB.length() <= 50);
        assertNotEquals(noTermSbdA, noTermSbdB);
    }

    @Test
    @DisplayName("[ESS-239][Review P1-#1] autoSortAndGenerateSbd checks fresh DB state under schedule lock and rejects 403 when published concurrently")
    void autoSortAndGenerateSbd_WhenLockedStateBecomesPublished_Rejects403WithoutMutating() {
        ExamScheduleRepository scheduleRepo = mock(ExamScheduleRepository.class);
        service.setExamScheduleRepository(scheduleRepo);

        when(examSessionRepository.findScheduleIdBySessionId(950L)).thenReturn(Optional.of(50L));
        List<Object[]> publishedState = new ArrayList<>();
        publishedState.add(new Object[]{"PUBLISHED", 1});
        when(scheduleRepo.lockAndFetchScheduleState(50L)).thenReturn(publishedState);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.autoSortAndGenerateSbd(950L));
        assertEquals(403, ex.getCode());
        verify(scheduleRepo).lockAndFetchScheduleState(50L);
        verify(studentRegistrationRepository, never()).save(any(StudentRegistration.class));
        verify(examRoomStudentRepository, never()).save(any(ExamRoomStudent.class));
    }

    @Test
    @DisplayName("[ESS-239][Review P1-ESS-66] ensureUniqueSbdsBeforeLock reserves later session SBD before assigning earlier blank session")
    void ensureUniqueSbdsBeforeLock_WhenLaterSessionAlreadyHas001_PreservesItAndAssigns002ToEarlierSession() {
        ExamSchedule schedule = ExamSchedule.builder().id(17L).academicTerm("HK2 2028").status("APPROVED").isLocked(false).build();
        Room room = Room.builder().id(1L).roomCode("A1101").capacity(30).build();
        StudentRegistration s1Reg = reg(1L, "4651050001", "Nguyễn Văn An", "CNTT46A");
        s1Reg.setSbd(null);
        StudentRegistration s2Reg = reg(2L, "4651050002", "Trần Thị Bình", "CNTT46A");
        s2Reg.setSbd("HK228_A1101_001");
        s2Reg.setSeatNumber(1);

        ExamSession s1 = ExamSession.builder().id(961L).examSchedule(schedule).room(room)
                .examDate(LocalDate.of(2028, 6, 10)).timeSlot(1)
                .registrations(new ArrayList<>(List.of(s1Reg))).build();
        ExamSession s2 = ExamSession.builder().id(962L).examSchedule(schedule).room(room)
                .examDate(LocalDate.of(2028, 6, 10)).timeSlot(2)
                .registrations(new ArrayList<>(List.of(s2Reg))).build();

        when(examSessionRepository.findByExamScheduleId(17L)).thenReturn(List.of(s1, s2));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(anyLong())).thenReturn(List.of());

        service.ensureUniqueSbdsBeforeLock(17L);

        assertEquals("HK228_A1101_001", s2Reg.getSbd(), "Previously assigned SBD in later session must be preserved");
        assertEquals("HK228_A1101_002", s1Reg.getSbd(), "Earlier blank session must skip reserved 001 and receive 002");
    }

    @Test
    @DisplayName("[ESS-239][Review P2-ESS-66] exportRollCallExcel on single-session schedule generates standardized FR-12 SBD with term prefix")
    void exportRollCallExcel_SingleSessionScheduleWithTerm_GeneratesStandardizedSbdWithTermPrefix() {
        ExamSchedule schedule = ExamSchedule.builder().id(18L).academicTerm("HK1 2029").status("DRAFT").isLocked(false).build();
        Room room = Room.builder().id(1L).roomCode("A1101").capacity(30).build();
        StudentRegistration student = reg(1L, "4651050001", "Nguyễn Văn An", "CNTT46A");
        student.setSbd(null);
        ExamSession singleSession = ExamSession.builder().id(971L).examSchedule(schedule).room(room)
                .examDate(LocalDate.of(2029, 1, 15)).timeSlot(1).durationMinutes(90)
                .registrations(new ArrayList<>(List.of(student))).build();

        ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
        service.setExamScheduleRepository(schedules);
        when(examSessionRepository.findScheduleIdBySessionId(971L)).thenReturn(Optional.of(18L));
        when(schedules.lockAndFetchScheduleState(18L)).thenReturn(
                Collections.singletonList(new Object[]{"DRAFT", false}));
        when(examSessionRepository.findById(971L)).thenReturn(Optional.of(singleSession));

        byte[] excel = service.exportRollCallExcel(971L);
        assertTrue(excel.length > 0);
        assertEquals("HK129_A1101_001", student.getSbd(),
                "Single-session export before seating must persist standardized [Ma_Dot]_[Phong]_[STT] SBD");
    }

    @Test
    @DisplayName("[ESS-239][Review P2-#7] previewSeatingForScheduleRoom handles null seatNumber without NullPointerException or DB writes")
    void previewSeatingForScheduleRoom_WhenSeatNumberIsNull_ReturnsFallbackOrderWithoutNpeOrDbWrite() {
        ExamSchedule schedule = ExamSchedule.builder().id(19L).academicTerm("HK1 2029").status("DRAFT").isLocked(false).build();
        Room room = Room.builder().id(5L).roomCode("A201").capacity(30).build();
        StudentRegistration r1 = StudentRegistration.builder().id(1L).mssv("SV02").fullName("Trần Văn Bình").seatNumber(null).sbd(null).build();
        StudentRegistration r2 = StudentRegistration.builder().id(2L).mssv("SV01").fullName("Lê Thị An").seatNumber(null).sbd(null).build();
        ExamSession session = ExamSession.builder().id(981L).examSchedule(schedule).room(room)
                .registrations(new ArrayList<>(List.of(r1, r2))).build();

        when(examSessionRepository.findByExamScheduleId(19L)).thenReturn(List.of(session));

        List<SeatingCandidateDTO> preview = service.previewSeatingForScheduleRoom(19L, 5L, null);

        assertEquals(2, preview.size());
        assertEquals("SV01", preview.get(0).getMssv());
        assertEquals(1, preview.get(0).getSeatNumber());
        assertEquals("SV02", preview.get(1).getMssv());
        assertEquals(2, preview.get(1).getSeatNumber());
        verify(studentRegistrationRepository, never()).save(any(StudentRegistration.class));
        verify(examRoomStudentRepository, never()).save(any(ExamRoomStudent.class));
    }

    @Test
    @DisplayName("[ESS-239][V24 Check] ensureUniqueSbdsBeforeLock replaces temporary V24 _DUP_ placeholders with standardized FR-12 SBDs")
    void ensureUniqueSbdsBeforeLock_ReplacesTemporaryV24DupPlaceholdersWithStandardizedSbd() {
        ExamSchedule schedule = ExamSchedule.builder().id(20L).academicTerm("HK1 2029").status("APPROVED").isLocked(false).build();
        Room room = Room.builder().id(6L).roomCode("A101").capacity(30).build();
        StudentRegistration kept = reg(1L, "SV01", "Nguyễn Văn An", "CNTT46A");
        kept.setSbd("HK129_A101_001");
        kept.setSeatNumber(1);
        StudentRegistration dupPlaceholder = reg(2L, "SV02", "Trần Thị Bình", "CNTT46A");
        dupPlaceholder.setSbd("A101-001_DUP_20");
        dupPlaceholder.setSeatNumber(1);

        ExamSession s1 = ExamSession.builder().id(991L).examSchedule(schedule).room(room)
                .examDate(LocalDate.of(2029, 1, 10)).timeSlot(1).registrations(new ArrayList<>(List.of(kept))).build();
        ExamSession s2 = ExamSession.builder().id(992L).examSchedule(schedule).room(room)
                .examDate(LocalDate.of(2029, 1, 10)).timeSlot(2).registrations(new ArrayList<>(List.of(dupPlaceholder))).build();

        when(examSessionRepository.findByExamScheduleId(20L)).thenReturn(List.of(s1, s2));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(anyLong())).thenReturn(List.of());

        service.ensureUniqueSbdsBeforeLock(20L);

        assertEquals("HK129_A101_001", kept.getSbd());
        assertEquals("HK129_A101_002", dupPlaceholder.getSbd(),
                "Temporary _DUP_ placeholder from V24 must be replaced by standardized FR-12 SBD");
    }

    @Test
    @DisplayName("[ESS-239][Review P2-#2] Preview never assigns duplicate seat when one student has seat 2 and another has null seat")
    void previewSeating_WhenOneHasSeat2AndAnotherHasNullSeat_AssignsDistinctFreeSeatWithoutCollision() {
        ExamSchedule schedule = ExamSchedule.builder().id(21L).academicTerm("HK1 2033").status("DRAFT").isLocked(false).build();
        Room room = Room.builder().id(7L).roomCode("A2.110").capacity(30).build();
        StudentRegistration seatedAt2 = StudentRegistration.builder()
                .id(1L).mssv("SV01").fullName("Lê Thị An").classGroup("CNTT46A").seatNumber(2).sbd("HK133_A2110_002").build();
        StudentRegistration unseated = StudentRegistration.builder()
                .id(2L).mssv("SV02").fullName("Trần Văn Bình").classGroup("CNTT46A").seatNumber(null).sbd(null).build();
        ExamSession session = ExamSession.builder().id(995L).examSchedule(schedule).room(room)
                .registrations(new ArrayList<>(List.of(seatedAt2, unseated))).build();

        when(examSessionRepository.findByExamScheduleId(21L)).thenReturn(List.of(session));
        when(examSessionRepository.findById(995L)).thenReturn(Optional.of(session));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(995L)).thenReturn(List.of());

        List<SeatingCandidateDTO> roomPreview = service.previewSeatingForScheduleRoom(21L, 7L, null);
        assertEquals(2, roomPreview.size());
        assertEquals(Set.of(1, 2), Set.of(roomPreview.get(0).getSeatNumber(), roomPreview.get(1).getSeatNumber()),
                "Room preview must assign unused seat 1 instead of duplicating seat 2");

        List<SeatingCandidateDTO> sessionPreview = service.previewSessionStudents(995L);
        assertEquals(2, sessionPreview.size());
        assertEquals(Set.of(1, 2), Set.of(sessionPreview.get(0).getSeatNumber(), sessionPreview.get(1).getSeatNumber()),
                "Session preview must assign unused seat 1 instead of duplicating seat 2");
    }

    @Test
    @DisplayName("[ESS-239][Review P1-#1] ensureUniqueSbdsBeforeLock updates stale room-code SBD after session moves to a different room")
    void ensureUniqueSbdsBeforeLock_WhenSessionMovedToNewRoom_UpdatesStaleRoomPrefixSbd() {
        ExamSchedule schedule = ExamSchedule.builder().id(22L).academicTerm("HK1 2033").status("APPROVED").isLocked(false).build();
        Room newRoom = Room.builder().id(2L).roomCode("A2.110").capacity(30).build();
        StudentRegistration reg = reg(1L, "4651050001", "Nguyễn Văn An", "CNTT46A");
        reg.setSbd("HK133_A1101_001");
        reg.setSeatNumber(1);
        ExamSession movedSession = ExamSession.builder().id(996L).examSchedule(schedule).room(newRoom)
                .examDate(LocalDate.of(2033, 1, 10)).timeSlot(1)
                .registrations(new ArrayList<>(List.of(reg))).build();

        when(examSessionRepository.findByExamScheduleId(22L)).thenReturn(List.of(movedSession));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(996L)).thenReturn(List.of());

        service.ensureUniqueSbdsBeforeLock(22L);

        assertEquals("HK133_A2110_001", reg.getSbd(),
                "Stale room prefix HK133_A1101_001 must be updated to HK133_A2110_001 for new room A2.110");
    }

    @Test
    @DisplayName("[ESS-239][Review P2-#4] locked schedule preview returns saved exam_room_students even when student_registrations is empty")
    void previewLockedSchedule_WhenExamRoomStudentsPresentButRegistrationsMissing_ReturnsSavedSeats() {
        ExamSchedule lockedSchedule = ExamSchedule.builder().id(23L).academicTerm("HK1 2033")
                .status("PUBLISHED").isLocked(true).build();
        Room room = Room.builder().id(8L).roomCode("A1.101").capacity(30).build();
        Subject subject = Subject.builder().id(1L).subjectCode("IT101").build();
        ExamSession lockedSession = ExamSession.builder().id(997L).examSchedule(lockedSchedule)
                .room(room).subject(subject).registrations(new ArrayList<>()).build();

        List<ExamRoomStudent> savedRows = List.of(
                ExamRoomStudent.builder().examSessionId(997L).examScheduleId(23L)
                        .mssv("SV_LOCKED_1").fullName("Nguyễn Văn An").classGroup("CNTT46A")
                        .seatNumber(1).sbdCode("HK133_A1101_001").build()
        );
        when(examSessionRepository.findById(997L)).thenReturn(Optional.of(lockedSession));
        when(examSessionRepository.findByExamScheduleId(23L)).thenReturn(List.of(lockedSession));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(997L)).thenReturn(savedRows);

        List<SeatingCandidateDTO> sessionPreview = service.previewSessionStudents(997L);
        assertEquals(1, sessionPreview.size());
        assertEquals("HK133_A1101_001", sessionPreview.get(0).getSbd());
        assertEquals(1, sessionPreview.get(0).getSeatNumber());

        List<SeatingCandidateDTO> roomPreview = service.previewSeatingForScheduleRoom(23L, 8L, 997L);
        assertEquals(1, roomPreview.size());
        assertEquals("HK133_A1101_001", roomPreview.get(0).getSbd());
        assertEquals(1, roomPreview.get(0).getSeatNumber());
    }

    @Test
    @DisplayName("[ESS-239][Review P2-#3] ensureUniqueSbdsBeforeLock assigns smallest free seat 1 (not 3) matching preview")
    void ensureUniqueSbdsBeforeLock_WhenSeat2OccupiedAndOtherUnseated_AssignsSeat1MatchingPreview() {
        ExamSchedule schedule = ExamSchedule.builder().id(24L).academicTerm("HK1 2035")
                .status("DRAFT").isLocked(false).build();
        Room room = Room.builder().id(9L).roomCode("A1.101").capacity(30).build();
        StudentRegistration unseated = StudentRegistration.builder()
                .id(1L).mssv("SV01").fullName("Lê Thị An").classGroup("CNTT46A").seatNumber(null).sbd(null).build();
        StudentRegistration seatedAt2 = StudentRegistration.builder()
                .id(2L).mssv("SV02").fullName("Trần Văn Bình").classGroup("CNTT46A").seatNumber(2).sbd("HK135_A1101_002").build();
        ExamSession session = ExamSession.builder().id(998L).examSchedule(schedule).room(room)
                .examDate(LocalDate.of(2035, 1, 10)).timeSlot(1)
                .registrations(new ArrayList<>(List.of(unseated, seatedAt2))).build();

        when(examSessionRepository.findByExamScheduleId(24L)).thenReturn(List.of(session));
        when(examSessionRepository.findById(998L)).thenReturn(Optional.of(session));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(998L)).thenReturn(List.of());

        List<SeatingCandidateDTO> preview = service.previewSessionStudents(998L);
        int previewSeatForUnseated = preview.stream().filter(c -> "SV01".equals(c.getMssv())).findFirst().orElseThrow().getSeatNumber();
        assertEquals(1, previewSeatForUnseated);

        service.ensureUniqueSbdsBeforeLock(24L);

        assertEquals(1, unseated.getSeatNumber(), "Locked seat must match preview seat 1 (not maxSeat + 1 = 3)");
        assertEquals(2, seatedAt2.getSeatNumber());
    }
}
