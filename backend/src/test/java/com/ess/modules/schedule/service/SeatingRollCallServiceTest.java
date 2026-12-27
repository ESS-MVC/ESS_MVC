package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.dto.SeatingCandidateDTO;
import com.ess.modules.schedule.entity.ExamRoomStudent;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamRoomStudentRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * ESS-236: Unit Tests cho thuật toán Sort A-Z tiếng Việt (Collator vi-VN) & Chia đều SV vào phòng thi (FR-12).
 */
@ExtendWith(MockitoExtension.class)
class SeatingRollCallServiceTest {

    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private StudentRegistrationRepository studentRegistrationRepository;
    @Mock private ExamRoomStudentRepository examRoomStudentRepository;

    private SeatingRollCallService service;

    @BeforeEach
    void setUp() {
        service = new SeatingRollCallService(examSessionRepository, studentRegistrationRepository);
        service.setExamRoomStudentRepository(examRoomStudentRepository);
    }

    @Test
    @DisplayName("ESS-236: Tách tên tiếng Việt chính xác [Tên, Họ & Đệm]")
    void splitVietnameseNameWorksCorrectly() {
        String[] parts = service.splitVietnameseName("Trương Văn Khôi");
        assertEquals("Khôi", parts[0]);
        assertEquals("Trương Văn", parts[1]);
    }

    @Test
    @DisplayName("ESS-236: Sắp xếp chuẩn A-Z tiếng Việt cho bộ tên 'An', 'Ánh', 'Bình', 'Cường', 'Đạt'")
    void sortVietnameseAZExactOrder() {
        List<StudentRegistration> input = List.of(
                reg("SV05", "Nguyễn Văn Đạt"),
                reg("SV02", "Trần Thị Ánh"),
                reg("SV04", "Lê Văn Cường"),
                reg("SV01", "Phạm Văn An"),
                reg("SV03", "Hoàng Văn Bình")
        );

        List<StudentRegistration> sorted = service.sortVietnameseAZ(input);
        List<String> names = sorted.stream().map(StudentRegistration::getFullName).toList();

        assertEquals(List.of(
                "Phạm Văn An",
                "Trần Thị Ánh",
                "Hoàng Văn Bình",
                "Lê Văn Cường",
                "Nguyễn Văn Đạt"
        ), names);
    }

    @Test
    @DisplayName("ESS-236: Trùng Tên thì xét tiếp Họ & Tên đệm, trùng tiếp thì xét MSSV")
    void sortVietnameseAZTieBreaksByMiddleLastAndMssv() {
        List<StudentRegistration> input = List.of(
                reg("4651050002", "Nguyễn Văn An"),
                reg("4651050001", "Nguyễn Văn An"),
                reg("4651050003", "Bùi Văn An")
        );

        List<StudentRegistration> sorted = service.sortVietnameseAZ(input);
        assertEquals("4651050003", sorted.get(0).getMssv()); // Bùi Văn An trước
        assertEquals("4651050001", sorted.get(1).getMssv()); // Nguyễn Văn An - MSSV nhỏ hơn
        assertEquals("4651050002", sorted.get(2).getMssv());
    }

    @Test
    @DisplayName("ESS-236: Chia đều 100% thí sinh vào nhiều phòng, không vượt capacity, không sót hay trùng")
    void distributeStudentsEvenlyAcrossRooms() {
        List<StudentRegistration> students = new ArrayList<>();
        for (int i = 1; i <= 55; i++) {
            students.add(reg(String.format("SV%03d", i), "Nguyễn Văn " + (char) ('A' + (i % 26))));
        }
        List<Room> rooms = List.of(
                Room.builder().id(1L).roomCode("A101").capacity(30).build(),
                Room.builder().id(2L).roomCode("A102").capacity(30).build()
        );

        Map<Long, List<StudentRegistration>> map = service.distributeStudentsAcrossRooms(students, rooms);
        assertEquals(28, map.get(1L).size());
        assertEquals(27, map.get(2L).size());

        Set<String> allAssigned = new HashSet<>();
        map.values().forEach(list -> list.forEach(s -> assertTrue(allAssigned.add(s.getMssv()))));
        assertEquals(55, allAssigned.size());
    }

    @Test
    @DisplayName("ESS-236: Chặn chia phòng khi tổng sức chứa nhỏ hơn số thí sinh")
    void distributeThrowsWhenCapacityInsufficient() {
        List<StudentRegistration> students = List.of(reg("SV1", "An"), reg("SV2", "Bình"), reg("SV3", "Cường"));
        List<Room> rooms = List.of(Room.builder().id(1L).roomCode("A101").capacity(2).build());

        assertThrows(BusinessException.class, () -> service.distributeStudentsAcrossRooms(students, rooms));
    }

    @Test
    @DisplayName("ESS-236: Chia phòng không đồng đều capacity vẫn phân bổ đủ 100% không vượt sức chứa")
    void distributeHandlesUnevenRoomCapacities() {
        List<StudentRegistration> students = new ArrayList<>();
        for (int i = 1; i <= 35; i++) {
            students.add(reg("SV" + i, "Trần Văn " + i));
        }
        List<Room> rooms = List.of(
                Room.builder().id(1L).roomCode("P1").capacity(10).build(),
                Room.builder().id(2L).roomCode("P2").capacity(30).build()
        );

        Map<Long, List<StudentRegistration>> map = service.distributeStudentsAcrossRooms(students, rooms);
        assertEquals(10, map.get(1L).size());
        assertEquals(25, map.get(2L).size());
    }

    @Test
    @DisplayName("ESS-236: generateSeatingForScheduleRoom đánh SBD chuẩn, lưu exam_room_students và trả DTO")
    void generateSeatingForScheduleRoomPersistsAndReturnsSortedDtos() {
        Room room = Room.builder().id(10L).roomCode("A1-201").capacity(40).build();
        ExamSession session = ExamSession.builder().id(100L).room(room).registrations(List.of(
                reg("SV02", "Nguyễn Văn Đạt"),
                reg("SV01", "Phạm Văn An")
        )).build();

        when(examSessionRepository.findByExamScheduleId(1L)).thenReturn(List.of(session));
        when(studentRegistrationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(examRoomStudentRepository.save(any(ExamRoomStudent.class))).thenAnswer(inv -> inv.getArgument(0));

        List<SeatingCandidateDTO> result = service.generateSeatingForScheduleRoom(1L, 10L);

        assertEquals(2, result.size());
        assertEquals("Phạm Văn An", result.get(0).getFullName());
        assertEquals(1, result.get(0).getSeatNumber());
        assertEquals("A1201-001", result.get(0).getSbd());
        assertEquals("Nguyễn Văn Đạt", result.get(1).getFullName());
        assertEquals("A1201-002", result.get(1).getSbd());
        verify(examRoomStudentRepository).deleteByExamSessionId(100L);
        verify(examRoomStudentRepository).flush();
        verify(examRoomStudentRepository, times(2)).save(any(ExamRoomStudent.class));
    }

    @Test
    @DisplayName("QA BUG-03: Chặn xếp chỗ ngồi khi số thí sinh vượt sức chứa tối đa của phòng thi (HTTP 409)")
    void generateSeatingRejectsWhenExceedingRoomCapacity() {
        Room smallRoom = Room.builder().id(10L).roomCode("A1-101").capacity(2).build();
        ExamSession session = ExamSession.builder().id(100L).room(smallRoom).registrations(List.of(
                reg("SV01", "Nguyễn Văn An"),
                reg("SV02", "Trần Thị Bình"),
                reg("SV03", "Lê Văn Cường")
        )).build();
        when(examSessionRepository.findByExamScheduleId(1L)).thenReturn(List.of(session));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.generateSeatingForScheduleRoom(1L, 10L));
        assertEquals(409, ex.getCode());
        verify(examRoomStudentRepository, never()).save(any());
    }

    @Test
    @DisplayName("ESS-57 DOB Tie-break: Trùng cả Tên và Họ & Đệm -> sắp xếp theo Ngày sinh tăng dần rồi mới tới MSSV")
    void sortVietnameseAZTieBreaksByDateOfBirthThenMssv() {
        StudentRegistration sYounger = StudentRegistration.builder()
                .mssv("4651050001").fullName("Nguyễn Văn An").dateOfBirth(java.time.LocalDate.of(2005, 8, 20)).build();
        StudentRegistration sOlder = StudentRegistration.builder()
                .mssv("4651050099").fullName("Nguyễn Văn An").dateOfBirth(java.time.LocalDate.of(2004, 3, 10)).build();
        StudentRegistration sSameDobLowMssv = StudentRegistration.builder()
                .mssv("4651050002").fullName("Nguyễn Văn An").dateOfBirth(java.time.LocalDate.of(2005, 8, 20)).build();
        StudentRegistration sNullDob = StudentRegistration.builder()
                .mssv("4651050000").fullName("Nguyễn Văn An").dateOfBirth(null).build();

        List<StudentRegistration> sorted = service.sortVietnameseAZ(List.of(sNullDob, sSameDobLowMssv, sYounger, sOlder));

        assertEquals(List.of("4651050099", "4651050001", "4651050002", "4651050000"),
                sorted.stream().map(StudentRegistration::getMssv).toList());
    }


    @Test
    @DisplayName("ESS-57: Preview chỗ ngồi trên lịch đã khóa chỉ đọc dữ liệu đã lưu")
    void previewSeatingForLockedScheduleReadsSavedSeating() {
        ExamSession session = ExamSession.builder()
                .id(5L)
                .room(Room.builder().id(20L).roomCode("A201").build())
                .subject(Subject.builder().id(1L).subjectCode("IT101").build())
                .build();
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(session));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(5L)).thenReturn(List.of(
                ExamRoomStudent.builder()
                        .examSessionId(5L)
                        .mssv("123456")
                        .fullName("Nguyễn Văn A")
                        .classGroup("CNTT-K62")
                        .seatNumber(1)
                        .sbdCode("A201-001")
                        .build()
        ));

        List<SeatingCandidateDTO> result = service.previewSeatingForScheduleRoom(10L, 20L, null);

        assertEquals(1, result.size());
        assertEquals(1, result.get(0).getSeatNumber());
        assertEquals("A201-001", result.get(0).getSbd());
        assertEquals("123456", result.get(0).getMssv());
        assertEquals("Nguyễn Văn A", result.get(0).getFullName());
        assertEquals(5L, result.get(0).getSessionId());
        assertEquals("IT101", result.get(0).getSubjectCode());
    }

    @Test
    @DisplayName("ESS-57: Preview fallback sang registrations khi bảng exam_room_students rỗng")
    void previewSeatingFallsBackToRegistrationsWhenRoomStudentsEmpty() {
        ExamSession session = ExamSession.builder()
                .id(5L)
                .room(Room.builder().id(20L).roomCode("A201").build())
                .subject(Subject.builder().id(1L).subjectCode("IT101").build())
                .registrations(List.of(
                        StudentRegistration.builder().mssv("123456").fullName("Nguyễn Văn A")
                                .classGroup("CNTT-K62").seatNumber(1).sbd("A201-001").build(),
                        StudentRegistration.builder().mssv("123457").fullName("Trần Thị B")
                                .classGroup("CNTT-K62").seatNumber(2).sbd("A201-002").build()
                ))
                .build();
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(session));
        when(examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(5L)).thenReturn(List.of());

        List<SeatingCandidateDTO> result = service.previewSeatingForScheduleRoom(10L, 20L, null);

        assertEquals(2, result.size());
        assertEquals("A201-001", result.get(0).getSbd());
        assertEquals(5L, result.get(0).getSessionId());
        assertEquals("IT101", result.get(0).getSubjectCode());
        assertEquals("A201-002", result.get(1).getSbd());
    }

    private StudentRegistration reg(String mssv, String fullName) {
        return StudentRegistration.builder().mssv(mssv).fullName(fullName).classGroup("46D").build();
    }
}

