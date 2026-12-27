package com.ess.modules.report.service;

import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.report.dto.ReportOverviewDTO;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReportServiceImplTest {

    @Mock
    private ExamScheduleRepository examScheduleRepository;
    @Mock
    private ExamSessionRepository examSessionRepository;
    @Mock
    private RoomRepository roomRepository;
    @Mock
    private InvigilatorRepository invigilatorRepository;

    private ReportService reportService;

    @BeforeEach
    void setUp() {
        reportService = new ReportServiceImpl(
                examScheduleRepository,
                examSessionRepository,
                roomRepository,
                invigilatorRepository
        );
    }

    @Test
    void getOverview_aggregatesRoomsBuildingsDailySlotsWorkloadAndTopSubjects() {
        ExamSchedule schedule = ExamSchedule.builder()
                .id(10L)
                .academicTerm("HK1 2026-2027")
                .status("APPROVED")
                .build();
        Room roomA1 = Room.builder().id(1L).roomCode("A101").building("A").capacity(40).roomType("THEORY").isActive(true).build();
        Room roomLab = Room.builder().id(2L).roomCode("C201").building("C").capacity(30).roomType("LAB").isActive(true).build();
        Subject sub1 = Subject.builder().id(100L).subjectCode("IT101").subjectName("Cấu trúc dữ liệu").build();
        Invigilator gv1 = Invigilator.builder().id(11L).teacherCode("GV01").fullName("Nguyễn Văn A").maxDutySlots(2).isActive(true).build();
        Invigilator gv2 = Invigilator.builder().id(12L).teacherCode("GV02").fullName("Trần Thị B").maxDutySlots(4).isActive(true).build();

        ExamSession s1 = ExamSession.builder()
                .id(1L).examSchedule(schedule).examDate(LocalDate.of(2026, 12, 16)).timeSlot(1)
                .room(roomA1).subject(sub1).invigilators(List.of(gv1, gv2))
                .registrations(List.of(
                        StudentRegistration.builder().mssv("SV01").fullName("SV 1").build(),
                        StudentRegistration.builder().mssv("SV02").fullName("SV 2").build()
                ))
                .build();
        ExamSession s2 = ExamSession.builder()
                .id(2L).examSchedule(schedule).examDate(LocalDate.of(2026, 12, 16)).timeSlot(2)
                .room(roomLab).subject(sub1).invigilators(List.of(gv1))
                .registrations(List.of(StudentRegistration.builder().mssv("SV03").fullName("SV 3").build()))
                .build();
        ExamSession s3 = ExamSession.builder()
                .id(3L).examSchedule(schedule).examDate(LocalDate.of(2026, 12, 17)).timeSlot(1)
                .room(roomLab).subject(sub1).invigilators(List.of(gv1))
                .registrations(List.of(StudentRegistration.builder().mssv("SV04").fullName("SV 4").build()))
                .build();

        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(s1, s2, s3));
        when(roomRepository.findAll()).thenReturn(List.of(roomA1, roomLab));
        when(invigilatorRepository.findAll()).thenReturn(List.of(gv1, gv2));

        ReportOverviewDTO overview = reportService.getOverview(10L, null, null, null);

        assertEquals(10L, overview.getScheduleId());
        assertEquals(3, overview.getTotalSessions());
        assertEquals(4, overview.getTotalStudentTurns());
        assertEquals(2, overview.getUsedRoomsCount());
        assertEquals(2, overview.getTotalActiveRoomsCount());
        assertEquals(1, overview.getTheorySessionsCount());
        assertEquals(2, overview.getLabSessionsCount());
        assertEquals(2, overview.getBuildingStats().size());
        assertEquals(2, overview.getDailySlotStats().size());
        assertEquals(2, overview.getInvigilatorWorkload().size());
        assertEquals("OVERLOADED", overview.getInvigilatorWorkload().get(0).getWorkloadStatus());
        assertEquals(1, overview.getTopSubjects().size());
        assertEquals("IT101", overview.getTopSubjects().get(0).getSubjectCode());
    }

    @Test
    void getOverview_filtersByBuildingAndDateRange() {
        ExamSchedule schedule = ExamSchedule.builder().id(10L).academicTerm("HK1 2026-2027").status("DRAFT").build();
        Room roomA = Room.builder().id(1L).roomCode("A101").building("A").capacity(40).roomType("THEORY").isActive(true).build();
        Room roomB = Room.builder().id(2L).roomCode("B101").building("B").capacity(40).roomType("THEORY").isActive(true).build();
        Subject sub = Subject.builder().id(100L).subjectCode("IT101").subjectName("Toán rời rạc").build();

        ExamSession s1 = ExamSession.builder().id(1L).examSchedule(schedule).examDate(LocalDate.of(2026, 12, 16)).timeSlot(1).room(roomA).subject(sub).build();
        ExamSession s2 = ExamSession.builder().id(2L).examSchedule(schedule).examDate(LocalDate.of(2026, 12, 20)).timeSlot(2).room(roomB).subject(sub).build();

        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(s1, s2));
        when(roomRepository.findAll()).thenReturn(List.of(roomA, roomB));
        when(invigilatorRepository.findAll()).thenReturn(List.of());

        ReportOverviewDTO overview = reportService.getOverview(
                10L,
                "A",
                LocalDate.of(2026, 12, 15),
                LocalDate.of(2026, 12, 18)
        );

        assertEquals(1, overview.getTotalSessions());
        assertEquals(1, overview.getBuildingStats().size());
        assertEquals("A", overview.getBuildingStats().get(0).getBuilding());
    }

    @Test
    void getOverview_throwsNotFoundWhenScheduleIdInvalid() {
        when(examScheduleRepository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> reportService.getOverview(999L, null, null, null));
    }
}
