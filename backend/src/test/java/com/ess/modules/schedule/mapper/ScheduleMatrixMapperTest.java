package com.ess.modules.schedule.mapper;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.dto.MatrixRoomDTO;
import com.ess.modules.schedule.dto.MatrixSessionDTO;
import com.ess.modules.schedule.dto.MatrixSlotDTO;
import com.ess.modules.schedule.dto.ScheduleSummaryDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("[ESS-47] ScheduleMatrixMapper Enterprise Unit Tests")
class ScheduleMatrixMapperTest {

    private final ScheduleMatrixMapper mapper = new ScheduleMatrixMapper();

    @Test
    @DisplayName("toSummary_ShouldMapAllScheduleFieldsAndSessionCount")
    void toSummary_ShouldMapAllScheduleFieldsAndSessionCount() {
        ExamSchedule schedule = ExamSchedule.builder()
                .id(10L)
                .academicTerm("2026-2027-HK1")
                .status("PUBLISHED")
                .fitnessScore(95.5)
                .isLocked(true)
                .startDate(LocalDate.of(2026, 12, 1))
                .endDate(LocalDate.of(2026, 12, 15))
                .build();

        ScheduleSummaryDTO dto = mapper.toSummary(schedule, 42L);

        assertThat(dto.getId()).isEqualTo(10L);
        assertThat(dto.getAcademicTerm()).isEqualTo("2026-2027-HK1");
        assertThat(dto.getStatus()).isEqualTo("PUBLISHED");
        assertThat(dto.getFitnessScore()).isEqualTo(95.5);
        assertThat(dto.isLocked()).isTrue();
        assertThat(dto.getTotalSessions()).isEqualTo(42L);
    }

    @Test
    @DisplayName("toMatrixRoomAndSlot_ShouldMapRoomMetadataAndSlotLabel")
    void toMatrixRoomAndSlot_ShouldMapRoomMetadataAndSlotLabel() {
        Room room = Room.builder()
                .id(5L).roomCode("A201").building("Tòa A").floor(2).capacity(60).roomType("THEORY").build();

        MatrixRoomDTO roomDto = mapper.toMatrixRoom(room);
        MatrixSlotDTO slotDto = mapper.toMatrixSlot(LocalDate.of(2026, 12, 20), 3);

        assertThat(roomDto.getRoomId()).isEqualTo(5L);
        assertThat(roomDto.getRoomCode()).isEqualTo("A201");
        assertThat(roomDto.getCapacity()).isEqualTo(60);
        assertThat(slotDto.getLabel()).isEqualTo("Ca 3");
        assertThat(slotDto.getTimeSlot()).isEqualTo(3);
    }

    @Test
    @DisplayName("toMatrixSession_WhenFullyPopulated_ShouldMapRoomSubjectInvigilatorsAndStudentCount")
    void toMatrixSession_WhenFullyPopulated_ShouldMapRoomSubjectInvigilatorsAndStudentCount() {
        Room room = Room.builder().id(5L).roomCode("A201").building("Tòa A").capacity(60).build();
        Subject subject = Subject.builder().id(8L).subjectCode("IT101").subjectName("CTDL").isGeneral(true).build();
        Invigilator gv1 = Invigilator.builder().id(1L).teacherCode("GV001").fullName("TS. Nguyễn A").build();
        Invigilator gv2 = Invigilator.builder().id(2L).teacherCode("GV002").fullName("ThS. Trần B").build();
        ExamSession session = ExamSession.builder()
                .id(99L)
                .examDate(LocalDate.of(2026, 12, 20))
                .timeSlot(1)
                .durationMinutes(90)
                .room(room)
                .subject(subject)
                .status("SCHEDULED")
                .invigilators(List.of(gv1, gv2))
                .registrations(List.of(
                        StudentRegistration.builder().id(1L).mssv("22110001").build(),
                        StudentRegistration.builder().id(2L).mssv("22110002").build()
                ))
                .build();

        MatrixSessionDTO dto = mapper.toMatrixSession(session);

        assertThat(dto.getSessionId()).isEqualTo(99L);
        assertThat(dto.getRoomCode()).isEqualTo("A201");
        assertThat(dto.getSubjectCode()).isEqualTo("IT101");
        assertThat(dto.isGeneralSubject()).isTrue();
        assertThat(dto.getStudentCount()).isEqualTo(2);
        assertThat(dto.getRoomCapacity()).isEqualTo(60);
        assertThat(dto.getInvigilators()).hasSize(2);
        assertThat(mapper.toMatrixSession(session, 2)).isEqualTo(dto);
        session.setRegistrations(List.of(
                StudentRegistration.builder().id(1L).mssv("same").build(),
                StudentRegistration.builder().id(2L).mssv("same").build()));
        assertThat(mapper.toMatrixSession(session, 2)).isEqualTo(mapper.toMatrixSession(session));
    }

    @Test
    @DisplayName("toMatrixSession_WhenRoomSubjectInvigilatorsAndRegistrationsAreNull_ShouldHandleNullSafely")
    void toMatrixSession_WhenAssociationsAreNull_ShouldHandleNullSafely() {
        ExamSession bare = ExamSession.builder()
                .id(100L)
                .examDate(LocalDate.of(2026, 12, 21))
                .timeSlot(2)
                .durationMinutes(60)
                .room(null)
                .subject(null)
                .invigilators(null)
                .registrations(null)
                .build();

        MatrixSessionDTO dto = mapper.toMatrixSession(bare);

        assertThat(dto.getRoomId()).isNull();
        assertThat(dto.getRoomCapacity()).isZero();
        assertThat(dto.getSubjectId()).isNull();
        assertThat(dto.isGeneralSubject()).isFalse();
        assertThat(dto.getStudentCount()).isZero();
        assertThat(dto.getInvigilators()).isEmpty();
        assertThat(mapper.toMatrixSession(bare, 0)).isEqualTo(dto);
    }
}
