package com.ess.modules.solver.optimizer;
import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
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
        var subject = Subject.builder().id(1L).subjectCode("CS01").subjectName("Tin học").faculty("CNTT").examFormat("ESSAY")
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

    @Test void roomWarningNamesRequiredCampusTypeAndKeepsMeasuredDeficit() {
        var request=ScheduleRequestDTO.builder().academicTerm("QA-ROOM").build();
        for (var format : List.of("COMPUTER_PRACTICE","ORAL","MULTIPLE_CHOICE")) {
            var planning=mock(SectionAwarePlanningService.class);
            var hard=mock(HardConstraintValidator.class);
            var roomRepository=mock(RoomRepository.class);
            boolean computer="MULTIPLE_CHOICE".equals(format);
            var subject=Subject.builder().id(1L).subjectCode("QA-ROOM").subjectName("QA room")
                    .faculty("CNTT").examFormat(format)
                    .specialRoomRequirement(computer ? "COMPUTER_ROOM" : "NONE").build();
            var snapshot=new SectionSnapshot(7L,request.getAcademicTerm(),1L,"QA-LHP",1L,1,true,
                    Set.of(),Set.of("S1"));
            when(planning.demand(request)).thenReturn(List.of(new SectionDemandCompiler.Demand(snapshot,subject,
                    List.of(Student.builder().studentCode("S1").build()),Set.of())));
            when(hard.resolveHc07Requirements(List.of(subject))).thenReturn(Map.of(subject,Hc07DepartmentPolicy.NOT_APPLICABLE));
            when(roomRepository.findAll()).thenReturn(List.of(Room.builder().id(9L).isActive(true)
                    .roomType("STANDARD").capacity(100).build()));
            var preflight=new SectionAwarePreflight(planning,mock(InvigilatorRepository.class),roomRepository,hard);
            var warning=preflight.inspect(request).stream().filter(a->"ROOM_CAPACITY".equals(a.getCategory()))
                    .findFirst().orElseThrow();
            String requirement=computer?"phòng máy tính (COMPUTER_ROOM)":"phòng TH (LAB)";
            assertTrue(warning.getMessage().contains(requirement));
            assertTrue(warning.getRecommendation().contains(requirement));
            assertEquals("ERROR",warning.getSeverity());
            assertEquals(1,warning.getDeficitCount());
            assertEquals("chỗ ngồi",warning.getDeficitUnit());
            assertEquals("/dashboard/rooms",warning.getTargetRoute());
        }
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
    @Test void mcq2PreflightCountsDistinctEligibleTeachersAndDoesNotRequireDifferentDepartments() {
        var planning = mock(SectionAwarePlanningService.class);
        var hard = mock(HardConstraintValidator.class);
        var teachers = mock(InvigilatorRepository.class);
        var rooms = mock(RoomRepository.class);
        var request = ScheduleRequestDTO.builder().academicTerm("QA-MCQ").build();
        var subject = Subject.builder().id(21L).subjectCode("QA-MCQ").subjectName("QA MCQ").isGeneral(true)
                .faculty("CNTT").examFormat("MULTIPLE_CHOICE").defaultDuration(90).build();
        var snapshot = new SectionSnapshot(7L, request.getAcademicTerm(), subject.getId(), "LHP-MCQ", 1L, 1,
                true, Set.of(), Set.of("S1"));
        when(planning.demand(any())).thenReturn(List.of(new SectionDemandCompiler.Demand(snapshot, subject,
                List.of(Student.builder().studentCode("S1").build()), Set.of())));
        when(hard.resolveHc07Requirements(List.of(subject)))
                .thenReturn(Map.of(subject, Hc07DepartmentPolicy.NOT_APPLICABLE));
        when(rooms.findAll()).thenReturn(List.of(Room.builder().id(31L).capacity(40)
                .roomType("COMPUTER_ROOM").isActive(true).build()));
        var teacher = Invigilator.builder().id(1L).facultyId(1L).departmentId(77L).isActive(true).build();
        var wrongFaculty = Invigilator.builder().id(2L).facultyId(2L).departmentId(77L).isActive(true).build();
        var sameDepartmentSecond = Invigilator.builder().id(3L).facultyId(1L).departmentId(77L)
                .isActive(true).build();
        when(teachers.findAll()).thenReturn(List.of(teacher, teacher, wrongFaculty));
        var preflight = new SectionAwarePreflight(planning, teachers, rooms, hard);
        assertTrue(preflight.inspect(request).isEmpty()); // Unspecified/default MCQ1.
        request.setMcqProctors(2);
        var errors = preflight.inspect(request);
        assertEquals(1, errors.size());
        assertEquals("STAFFING", errors.getFirst().getCategory());
        assertEquals("QA-MCQ", errors.getFirst().getSubjectCode());
        assertEquals(1, errors.getFirst().getDeficitCount());
        when(teachers.findAll()).thenReturn(List.of(teacher, sameDepartmentSecond, wrongFaculty));
        assertTrue(preflight.inspect(request).isEmpty());
    }

    @Test void invalidMcqModeProducesActionableStaffingPolicyErrorBeforeAnyDataReads() {
        var planning = mock(SectionAwarePlanningService.class);
        var hard = mock(HardConstraintValidator.class);
        var teachers = mock(InvigilatorRepository.class);
        var rooms = mock(RoomRepository.class);
        var preflight = new SectionAwarePreflight(planning, teachers, rooms, hard);
        for (int invalid : List.of(0, -1, 3)) {
            var alerts = preflight.inspect(ScheduleRequestDTO.builder().academicTerm("QA-MCQ").mcqProctors(invalid).build());
            assertEquals(1, alerts.size());
            assertEquals("STAFFING_POLICY", alerts.getFirst().getCategory());
            assertEquals("ERROR", alerts.getFirst().getSeverity());
        }
        verifyNoInteractions(planning, teachers, rooms, hard);
    }

    @Test void unresolvedFacultyIsActionableEvenWhenOrganizingFacultyAndStaffExist() {
        var planning = mock(SectionAwarePlanningService.class);
        var hard = mock(HardConstraintValidator.class);
        var request = ScheduleRequestDTO.builder().academicTerm("QA-HC06").organizingFacultyId(1L).build();
        var subject = Subject.builder().id(41L).subjectCode("QA-UNRESOLVED").subjectName("Unknown general")
                .faculty("Chung").isGeneral(true).examFormat("MULTIPLE_CHOICE").build();
        var snapshot = new SectionSnapshot(7L, request.getAcademicTerm(), 41L, "LHP-01", 1L, 1, true,
                Set.of(), Set.of("1"));
        when(planning.demand(request)).thenReturn(List.of(new SectionDemandCompiler.Demand(snapshot, subject,
                List.of(Student.builder().studentCode("1").build()), Set.of())));
        var alerts = new SectionAwarePreflight(planning, mock(InvigilatorRepository.class),
                mock(RoomRepository.class), hard).inspect(request);
        assertEquals(1, alerts.size());
        assertEquals("HC06_FACULTY_UNRESOLVED", alerts.getFirst().getCategory());
        assertEquals("ERROR", alerts.getFirst().getSeverity());
        assertEquals("QA-UNRESOLVED", alerts.getFirst().getSubjectCode());
        assertEquals("/dashboard/subjects", alerts.getFirst().getTargetRoute());
        verifyNoInteractions(hard);
    }

    @Test void essayStaffingPreflightUsesActualDepartmentAndFacultyPolicy() {
        var planning = mock(SectionAwarePlanningService.class);
        var teachers = mock(InvigilatorRepository.class);
        var rooms = mock(RoomRepository.class);
        var request = ScheduleRequestDTO.builder().academicTerm("QA-HC07").build();
        var subject = Subject.builder().id(51L).subjectCode("QA-ESSAY").faculty("CNTT")
                .examFormat("ESSAY").specialRoomRequirement("NONE").build();
        var snapshot = new SectionSnapshot(7L, request.getAcademicTerm(), 51L, "QA-LHP", 1L, 1, true, Set.of(), Set.of("S1"));
        when(planning.demand(request)).thenReturn(List.of(new SectionDemandCompiler.Demand(snapshot, subject,
                List.of(Student.builder().studentCode("S1").build()), Set.of())));
        when(rooms.findAll()).thenReturn(List.of(Room.builder().id(55L).capacity(20).roomType("STANDARD").isActive(true).build()));
        var one = Invigilator.builder().id(1L).facultyId(1L).departmentId(10L).isActive(true).build();
        var sameDepartment = Invigilator.builder().id(2L).facultyId(1L).departmentId(10L).isActive(true).build();
        var wrongFaculty = Invigilator.builder().id(3L).facultyId(2L).departmentId(20L).isActive(true).build();
        var valid = Invigilator.builder().id(4L).facultyId(1L).departmentId(20L).isActive(true).build();
        when(teachers.findAll()).thenReturn(List.of(one, sameDepartment, wrongFaculty));
        var preflight = new SectionAwarePreflight(planning, teachers, rooms, new HardConstraintValidator());
        var warnings = preflight.inspect(request);
        assertEquals(1, warnings.size());
        assertEquals("STAFFING", warnings.getFirst().getCategory());
        assertEquals(2, warnings.getFirst().getDeficitCount());
        when(teachers.findAll()).thenReturn(List.of(one, sameDepartment, wrongFaculty, valid));
        assertTrue(preflight.inspect(request).isEmpty());
    }

    @Test void explicitLegacyAuditoriumRequirementCannotBeRescuedByExistingAuditorium() {
        var planning = mock(SectionAwarePlanningService.class);
        var teachers = mock(InvigilatorRepository.class);
        var rooms = mock(RoomRepository.class);
        var request = ScheduleRequestDTO.builder().academicTerm("QA-LEGACY").build();
        var subject = Subject.builder().id(61L).subjectCode("QA-LEGACY").faculty("CNTT")
                .examFormat("MULTIPLE_CHOICE").specialRoomRequirement("AUDITORIUM").build();
        var snapshot = new SectionSnapshot(7L, request.getAcademicTerm(), 61L, "QA-LHP", 1L, 1, true, Set.of(), Set.of("S1"));
        when(planning.demand(request)).thenReturn(List.of(new SectionDemandCompiler.Demand(snapshot, subject,
                List.of(Student.builder().studentCode("S1").build()), Set.of())));
        when(rooms.findAll()).thenReturn(List.of(Room.builder().id(55L).capacity(200).roomType("AUDITORIUM").isActive(true).build(),
                Room.builder().id(56L).capacity(20).roomType("STANDARD").isActive(true).build()));
        when(teachers.findAll()).thenReturn(List.of(Invigilator.builder().id(1L).facultyId(1L).isActive(true).build()));
        var preflight = new SectionAwarePreflight(planning, teachers, rooms, new HardConstraintValidator());
        var warnings = preflight.inspect(request);
        assertEquals(1, warnings.size());
        assertEquals("ROOM_REQUIREMENT", warnings.getFirst().getCategory());
        assertEquals("ERROR", warnings.getFirst().getSeverity());
        assertEquals("/dashboard/subjects", warnings.getFirst().getTargetRoute());
    }

}
