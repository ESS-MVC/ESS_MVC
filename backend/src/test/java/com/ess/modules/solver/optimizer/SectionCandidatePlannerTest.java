package com.ess.modules.solver.optimizer;

import com.ess.common.enums.RoomType;
import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockRule;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.section.SectionSnapshot;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.util.stream.IntStream;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class SectionCandidatePlannerTest {
    private final LocalDate day=LocalDate.of(2027,1,6);
    private final Subject java=Subject.builder().id(1L).subjectCode("JAVA").subjectName("Java")
            .faculty("Chung").examFormat("COMPUTER_PRACTICE").responsibleDepartmentId(7L).defaultDuration(60).build();
    private final Hc07DepartmentPolicy.Requirement hc07=new Hc07DepartmentPolicy.Requirement(
            Hc07DepartmentPolicy.Rule.RESPONSIBLE_DEPARTMENT,7L);
    private final ExamSchedule schedule=ExamSchedule.builder().academicTerm("HK1").policyVersion(2).build();
    private final List<SectionCandidatePlanner.Window> windows=List.of(
            new SectionCandidatePlanner.Window(day,1,LocalTime.of(7,30),90,20),
            new SectionCandidatePlanner.Window(day,2,LocalTime.of(9,30),90,20));
    private final List<Room> rooms=List.of(room(11L),room(12L));
    private final List<Invigilator> staff=List.of(teacher(101L,7L),teacher(102L,7L),teacher(103L,7L),teacher(104L,8L));

    private Room room(long id){return Room.builder().id(id).roomCode("R"+id).capacity(2).roomType(RoomType.LAB.name()).isActive(true).build();}
    private Invigilator teacher(long id,long dept){return Invigilator.builder().id(id).departmentId(dept).maxDutySlots(4).facultyId(1L).isActive(true).build();}
    private Student student(String code){return Student.builder().studentCode(code).fullName(code).faculty("CNTT").build();}
    private SectionDemandCompiler.Demand demand(long id,Set<Long> direct,List<Student> roster) {
        var section=new SectionSnapshot(id,"HK1",1L,"JAVA"+id,1L,1L,true,direct,
                new HashSet<>(roster.stream().map(Student::getStudentCode).toList()));
        return new SectionDemandCompiler.Demand(section,java,roster,Set.of(101L,102L));
    }
    private SectionCandidatePlanner planner(List<ScheduleTimeBlockRule> rules) {
        return new SectionCandidatePlanner(windows,rooms,staff,rules,List.of(),List.of(),Map.of(),()->{});
    }

    @Test void currentPlannerRejectsNoncanonicalDurationAndShortWindows(){
        var part=demand(1L,Set.of(101L),List.of(student("S1")));
        for(int value: new int[]{59,75,105,121}) {
            java.setDefaultDuration(value);
            assertTrue(planner(List.of()).planSubject(schedule,List.of(part),hc07).isEmpty());
        }
        java.setDefaultDuration(120);
        assertTrue(planner(List.of()).planSubject(schedule,List.of(part),hc07).isEmpty());
        var longWindow=new SectionCandidatePlanner(List.of(new SectionCandidatePlanner.Window(day,3,LocalTime.of(13,0),120,20)),
                rooms,staff,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertEquals(120,longWindow.planSubject(schedule,List.of(part),hc07).orElseThrow().getFirst().getDurationMinutes());
    }

    @Test void sameDirectTeacherAcrossTwoSectionsMustUseDistinctSlots(){
        var a=demand(1L,Set.of(101L),List.of(student("S1")));
        var b=demand(2L,Set.of(101L),List.of(student("S2")));
        var plan=planner(List.of()).planSubject(schedule,List.of(a,b),hc07).orElseThrow();
        assertEquals(2,plan.size());
        assertNotEquals(plan.get(0).getTimeSlot(),plan.get(1).getTimeSlot());
        assertTrue(plan.stream().allMatch(s->s.getInvigilators().stream().anyMatch(t->t.getId().equals(101L))));
        assertTrue(plan.stream().allMatch(s->s.getInvigilators().size()==2
                && s.getInvigilators().stream().allMatch(t->t.getDepartmentId().equals(7L))));
        SectionScheduleGuard.requireComplete(schedule,List.of(a,b),plan);
    }

    @Test void facultyIntervalBlockMovesToLaterSlotAndPreferenceDoesNotExcludeFallback(){
        var a=demand(1L,Set.of(101L),List.of(student("S1"),student("S2")));
        var rule=new ScheduleTimeBlockRule(1L,1L,null,null,day.atTime(7,0),day.atTime(9,0),"bận khoa");
        var sameTeacherBlocked=new ScheduleTimeBlockRule(2L,null,null,102L,day.atTime(9,30),day.atTime(11,0),"bận GV");
        var plan=planner(List.of(rule,sameTeacherBlocked)).planSubject(schedule,List.of(a),hc07).orElseThrow();
        assertEquals(2,plan.getFirst().getTimeSlot());
        assertEquals(Set.of(101L,103L),new HashSet<>(plan.getFirst().getInvigilators().stream().map(Invigilator::getId).toList()));
    }

    @Test void splitClassCannotScheduleSameTeacherInTwoRoomsAtOnce(){
        var a=demand(1L,Set.of(101L),List.of(student("S1"),student("S2"),student("S3")));
        var plan=planner(List.of()).planSubject(schedule,List.of(a),hc07).orElseThrow();
        assertEquals(2,plan.size());
        assertNotEquals(plan.get(0).getTimeSlot(),plan.get(1).getTimeSlot());
        assertEquals(3,plan.stream().mapToInt(s->s.getRegistrations().size()).sum());
    }

    @Test void missingOrIneligibleDirectTeacherFailsClosed(){
        var bad=demand(1L,Set.of(104L),List.of(student("S1")));
        assertTrue(planner(List.of()).planSubject(schedule,List.of(bad),hc07).isEmpty());
    }

    @Test void eligibleRegistrationWithoutExplicitLinkCannotBeSilentlyExcludedByFaculty(){
        var s=student("S1");
        var e=StudentEnrollment.builder().studentCode("S1").subjectCode("JAVA").semesterId("HK1")
                .courseClassCode("JAVA1").isEligible(true).build();
        assertThrows(BusinessException.class,()->SectionDemandCompiler.compile("HK1",1L,List.of(1L),
                List.of(java),List.of(s),List.of(e),List.of()));
    }
    @Test void writtenSubjectSkipsWholeWindowWhenLastStudentAlreadyBooked() {
        var essay=Subject.builder().id(2L).subjectCode("ESSAY").subjectName("Essay")
            .faculty("Chung").examFormat("ESSAY").defaultDuration(60).build();
        var roster=List.of(student("S1"),student("S2"),student("S3"));
        var section=new SectionSnapshot(9L,"HK1",2L,"ESSAY9",1L,1L,true,Set.of(),Set.of("S1","S2","S3"));
        var demand=new SectionDemandCompiler.Demand(section,essay,roster,Set.of());
        var people=IntStream.range(0,12).mapToObj(i->teacher(200L+i,i%2==0?7L:8L)).toList();
        var busyStudent=new SectionCandidatePlanner.Occupancy(day.atTime(7,30),day.atTime(8,50),99L,Set.of(),Set.of("S3"));
        var visits=new AtomicInteger();
        var planner=new SectionCandidatePlanner(windows,rooms,people,List.of(),List.of(),List.of(busyStudent),Map.of(),
            ()->{if(visits.incrementAndGet()>250) throw new AssertionError("enumerated teams for impossible slot");});
        var plan=planner.planSubject(schedule,List.of(demand),new Hc07DepartmentPolicy.Requirement(
            Hc07DepartmentPolicy.Rule.DIFFERENT_DEPARTMENTS,null)).orElseThrow();
        assertEquals(2,plan.size());
        assertTrue(plan.stream().allMatch(s->s.getTimeSlot()==2));
        assertEquals(3,plan.stream().mapToInt(s->s.getRegistrations().size()).sum());
        assertTrue(plan.stream().allMatch(s->s.getInvigilators().size()==2 &&
            s.getInvigilators().stream().map(Invigilator::getDepartmentId).distinct().count()==2));
    }

    @Test void campusMcqPrefersComputerButFallsBackWhenOccupied() {
        var subject=Subject.builder().id(2L).subjectCode("MCQ").subjectName("MCQ").faculty("Chung")
            .examFormat("MULTIPLE_CHOICE").defaultDuration(60).build();
        var demand=new SectionDemandCompiler.Demand(new SectionSnapshot(8L,"HK1",2L,"MCQ8",1L,1L,true,Set.of(),Set.of("S1")),subject,List.of(student("S1")),Set.of());
        var standard=Room.builder().id(20L).roomCode("LT").capacity(80).roomType("STANDARD").isActive(true).build();
        var computer=Room.builder().id(21L).roomCode("MAY").capacity(40).roomType("COMPUTER_ROOM").isActive(true).build();
        var preferred=new SectionCandidatePlanner(windows,List.of(standard,computer),staff,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertEquals(21L,preferred.planSubject(schedule,List.of(demand),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow().getFirst().getRoom().getId());
        var occupied=new SectionCandidatePlanner.Occupancy(day.atTime(7,30),day.atTime(9,0),21L,Set.of(),Set.of());
        var fallback=new SectionCandidatePlanner(windows,List.of(standard,computer),staff,List.of(),List.of(),List.of(occupied),Map.of(),()->{});
        assertEquals(20L,fallback.planSubject(schedule,List.of(demand),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow().getFirst().getRoom().getId());
    }

    @Test void campusDedicatedLabNeverFallsBackToComputerRoom() {
        java.setSpecialRoomRequirement("LAB");
        var d=demand(1L,Set.of(101L),List.of(student("S1")));
        var computer=Room.builder().id(21L).roomCode("MAY").capacity(40).roomType("COMPUTER_ROOM").isActive(true).build();
        var bad=new SectionCandidatePlanner(windows,List.of(computer),staff,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(bad.planSubject(schedule,List.of(d),hc07).isEmpty());
        var good=new SectionCandidatePlanner(windows,List.of(computer,rooms.getFirst()),staff,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertEquals("LAB",good.planSubject(schedule,List.of(d),hc07).orElseThrow().getFirst().getRoom().getRoomType());
    }
}
