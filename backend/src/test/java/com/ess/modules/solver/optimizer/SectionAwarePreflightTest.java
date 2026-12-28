package com.ess.modules.solver.optimizer;
import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.section.SectionSnapshot;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.Subject;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.solver.validator.HardConstraintValidator;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class SectionAwarePreflightTest {
    @Test void missingCompatibleRoomAndProctorsShowSectionAndMeasuredDeficits() {
        var planning = mock(SectionAwarePlanningService.class);
        var hard = mock(HardConstraintValidator.class);
        var request = ScheduleRequestDTO.builder().academicTerm("2028-2029_HK1").build();
        var subject = Subject.builder().id(1L).subjectCode("CS01").subjectName("Tin học").examFormat("ESSAY")
                .specialRoomRequirement("NONE").build();
        var snapshot = new SectionSnapshot(7L, request.getAcademicTerm(), 1L, "LHP-01", 1L, 1, true,
                Set.of(), Set.of("1", "2", "3"));
        var students = List.of(Student.builder().studentCode("1").build(), Student.builder().studentCode("2").build(),
                Student.builder().studentCode("3").build());
        when(planning.demand(request)).thenReturn(List.of(new SectionDemandCompiler.Demand(snapshot, subject, students, Set.of())));
        when(hard.resolveHc07Requirements(List.of(subject))).thenReturn(Map.of(subject, new Hc07DepartmentPolicy().resolve(subject)));
        var alerts = new SectionAwarePreflight(planning, mock(InvigilatorRepository.class), mock(RoomRepository.class), hard)
                .inspect(request);
        assertEquals(2, alerts.size());
        var capacity = alerts.stream().filter(a -> a.getCategory().equals("ROOM_CAPACITY")).findFirst().orElseThrow();
        assertEquals("CS01", capacity.getSubjectCode());
        assertEquals("Tin học", capacity.getSubjectName());
        assertEquals("Lớp LHP-01", capacity.getSlotLabel());
        assertEquals(3, capacity.getDeficitCount());
        assertEquals("chỗ ngồi", capacity.getDeficitUnit());
        var staffing = alerts.stream().filter(a -> a.getCategory().equals("STAFFING")).findFirst().orElseThrow();
        assertEquals(2, staffing.getDeficitCount());
        assertEquals("giám thị đủ điều kiện", staffing.getDeficitUnit());
        assertEquals("/dashboard/lecturers", staffing.getTargetRoute());
    }

    @Test void missingSectionIsActionableWarningRatherThanUnexpectedRollback() {
        SectionAwarePlanningService planning=mock(SectionAwarePlanningService.class);
        var request=ScheduleRequestDTO.builder().academicTerm("2028-2029_HK1").organizingFacultyId(1L).build();
        when(planning.demand(request)).thenThrow(new BusinessException(409,"Sinh viên chưa liên kết lớp học phần"));
        var preflight=new SectionAwarePreflight(planning,mock(InvigilatorRepository.class),mock(RoomRepository.class),mock(HardConstraintValidator.class));
        var alerts=preflight.inspect(request);
        assertEquals(1,alerts.size());
        assertEquals("SECTION_DATA",alerts.getFirst().getCategory());
        assertEquals("/dashboard/course-sections",alerts.getFirst().getTargetRoute());
    }
}
