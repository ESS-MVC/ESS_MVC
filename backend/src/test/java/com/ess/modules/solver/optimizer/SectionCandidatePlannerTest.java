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
import java.util.stream.Collectors;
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

    private Subject written(String format) {
        return Subject.builder().id(2L).subjectCode("WRITTEN").subjectName("Written")
                .faculty("Chung").examFormat(format).defaultDuration(60).build();
    }

    private SectionDemandCompiler.Demand writtenDemand(Subject subject, long id, long faculty, int count) {
        var roster = IntStream.range(0, count).mapToObj(i -> student("S" + id + "-" + i)).toList();
        var codes = new HashSet<>(roster.stream().map(Student::getStudentCode).toList());
        return new SectionDemandCompiler.Demand(new SectionSnapshot(id, "HK1", subject.getId(),
                "C" + id, faculty, 1L, true, Set.of(), codes), subject, roster, Set.of());
    }

    private Room fixedRoom(long id, int capacity, String type) {
        return Room.builder().id(id).roomCode("R" + id).capacity(capacity).roomType(type).isActive(true).build();
    }

    private void assertFullWrittenPlan(List<com.ess.modules.schedule.entity.ExamSession> plan,
            List<SectionDemandCompiler.Demand> demands, int slot) {
        assertFalse(plan.isEmpty());
        assertTrue(plan.stream().allMatch(s -> s.getTimeSlot() == slot && s.getExamDate().equals(day)));
        assertEquals(plan.size(), plan.stream().map(s -> s.getRoom().getId()).distinct().count());
        SectionScheduleGuard.requireComplete(schedule, demands, plan);
        assertTrue(new com.ess.modules.solver.validator.HardConstraintValidator()
                .validateAll9HardConstraints(plan, List.of(), true).isEmpty());
    }

    @Test void fourRoomsWith232SeatsDoNotExhaustSearchBeforeLater250StudentWindow() {
        var subject = written("MULTIPLE_CHOICE");
        var d = writtenDemand(subject, 9L, 1L, 250);
        var labs = IntStream.range(0, 4).mapToObj(i -> fixedRoom(11L + i, 58, "LAB")).toList();
        var pool = new ArrayList<>(labs);
        pool.add(fixedRoom(30L, 88, "STANDARD"));
        var people = IntStream.range(0, 74).mapToObj(i -> teacher(200L + i, 7L)).toList();
        // A room occupied by another faculty/term still consumes its shared capacity.
        var occupied = new SectionCandidatePlanner.Occupancy(day.atTime(7, 30), day.atTime(8, 50),
                30L, Set.of(), Set.of());
        var visits = new AtomicInteger();
        var planner = new SectionCandidatePlanner(windows, pool, people, List.of(), List.of(),
                List.of(occupied), Map.of(), () -> {
                    if (visits.incrementAndGet() > 3000) throw new AssertionError("DFS explored the 232-seat dead end");
                });
        var plan = planner.planSubject(schedule, List.of(d), Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow();
        assertFullWrittenPlan(plan, List.of(d), 2);
        assertEquals(250, plan.stream().mapToInt(s -> s.getRegistrations().size()).sum());
    }

    @Test void exactCapacityRemainsEligibleAndDuplicateRoomIdsCannotInflateBound() {
        var subject = written("MULTIPLE_CHOICE");
        var d = writtenDemand(subject, 9L, 1L, 5);
        var a = fixedRoom(11L, 2, "LAB");
        var duplicate = fixedRoom(11L, 2, "LAB");
        var b = fixedRoom(12L, 3, "STANDARD");
        var occupied = new SectionCandidatePlanner.Occupancy(day.atTime(7, 30), day.atTime(8, 50),
                12L, Set.of(), Set.of());
        var planner = new SectionCandidatePlanner(windows, List.of(a, duplicate, b), staff, List.of(),
                List.of(), List.of(occupied), Map.of(), () -> {});
        var plan = planner.planSubject(schedule, List.of(d), Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow();
        assertFullWrittenPlan(plan, List.of(d), 2);
        assertEquals(5, plan.stream().mapToInt(s -> s.getRegistrations().size()).sum());
        var counter = new AtomicInteger();
        // With only room 11 (duplicated) and three students, bound must skip before DFS.
        var noPlan = new SectionCandidatePlanner(List.of(windows.getFirst()), List.of(a, duplicate), staff,
                List.of(), List.of(), List.of(), Map.of(), () -> {
                    if (counter.incrementAndGet() > 3) throw new AssertionError("duplicate room counted twice");
                });
        assertTrue(noPlan.planSubject(schedule, List.of(writtenDemand(subject, 10L, 1L, 3)),
                Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());
    }

    @Test void facultyPartsMayShareOptimisticPoolButDfsMustAssignDistinctRooms() {
        var subject = written("MULTIPLE_CHOICE");
        var a = writtenDemand(subject, 9L, 1L, 2);
        var b = writtenDemand(subject, 10L, 2L, 2);
        var block = new ScheduleTimeBlockRule(1L, 2L, null, null,
                day.atTime(7, 30), day.atTime(8, 50), "faculty2");
        var planners = new SectionCandidatePlanner(windows, rooms, staff, List.of(block), List.of(),
                List.of(), Map.of(), () -> {});
        var plan = planners.planSubject(schedule, List.of(a,b), Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow();
        assertFullWrittenPlan(plan, List.of(a,b), 2);
        assertEquals(Set.of(1L,2L), new HashSet<>(plan.stream().map(s -> s.getOrganizingFacultyIdSnapshot()).toList()));
        var onlyOne = new SectionCandidatePlanner(List.of(windows.getFirst()), List.of(rooms.getFirst()), staff,
                List.of(), List.of(), List.of(), Map.of(), () -> {});
        assertTrue(onlyOne.planSubject(schedule, List.of(a,b), Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());
    }

    @Test void systemAndRoomBlocksApplyButLecturerBlockCannotRemoveRoom() {
        var subject = written("MULTIPLE_CHOICE");
        var d = writtenDemand(subject, 9L, 1L, 2);
        var all = new ScheduleTimeBlockRule(1L, null, null, null, day.atTime(7,30), day.atTime(8,50), "system");
        var blockedRoom = new ScheduleTimeBlockRule(2L, null, 11L, null, day.atTime(9,30), day.atTime(10,50), "room");
        var blockedTeacher = new ScheduleTimeBlockRule(3L, null, null, 101L, day.atTime(9,30), day.atTime(10,50), "lecturer");
        var planner = new SectionCandidatePlanner(windows, rooms, staff, List.of(all, blockedRoom, blockedTeacher),
                List.of(), List.of(), Map.of(), () -> {});
        var plan = planner.planSubject(schedule, List.of(d), Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow();
        assertFullWrittenPlan(plan, List.of(d), 2);
        assertEquals(12L, plan.getFirst().getRoom().getId());
        assertNotEquals(101L, plan.getFirst().getInvigilators().getFirst().getId());
    }

    @Test void capacityUsesExamDurationPlusBufferAndHalfOpenBoundaries() {
        var subject = written("MULTIPLE_CHOICE");
        var d = writtenDemand(subject, 9L, 1L, 2);
        var room = rooms.getFirst();
        // 60-minute exam + 20-minute buffer ends at 08:50, not configured slot end 09:00.
        var withinBuffer = new SectionCandidatePlanner.Occupancy(day.atTime(8, 49), day.atTime(9, 1),
                room.getId(), Set.of(), Set.of());
        var blocked = new SectionCandidatePlanner(windows, List.of(room), staff, List.of(), List.of(),
                List.of(withinBuffer), Map.of(), () -> {});
        assertFullWrittenPlan(blocked.planSubject(schedule, List.of(d), Hc07DepartmentPolicy.NOT_APPLICABLE)
                .orElseThrow(), List.of(d), 2);
        var after = new SectionCandidatePlanner.Occupancy(day.atTime(8, 50), day.atTime(9, 10),
                room.getId(), Set.of(), Set.of());
        var before = new SectionCandidatePlanner.Occupancy(day.atTime(7,0), day.atTime(7,30),
                room.getId(), Set.of(), Set.of());
        var adjacentBlock = new ScheduleTimeBlockRule(1L,null,room.getId(),null,
                day.atTime(8,50),day.atTime(9,15),"adjacent");
        var touching = new SectionCandidatePlanner(windows, List.of(room), staff, List.of(adjacentBlock), List.of(),
                List.of(before, after), Map.of(), () -> {});
        assertFullWrittenPlan(touching.planSubject(schedule, List.of(d), Hc07DepartmentPolicy.NOT_APPLICABLE)
                .orElseThrow(), List.of(d), 1);
    }

    @Test void explicitRoomNeedExcludesWrongTypeButEssayMayUseEligibleFallback() {
        var subject = written("ESSAY");
        var d = writtenDemand(subject, 9L, 1L, 2);
        var lab = fixedRoom(11L, 2, "LAB");
        var standard = fixedRoom(12L, 20, "STANDARD");
        var computer = fixedRoom(13L, 3, "COMPUTER_ROOM");
        var requirement = new Hc07DepartmentPolicy.Requirement(Hc07DepartmentPolicy.Rule.DIFFERENT_DEPARTMENTS, null);
        var occupied = new SectionCandidatePlanner.Occupancy(day.atTime(7,30),day.atTime(8,50),
                standard.getId(),Set.of(),Set.of());
        var fallback = new SectionCandidatePlanner(windows, List.of(lab, standard, computer), staff,
                List.of(), List.of(), List.of(occupied), Map.of(), () -> {});
        var plan = fallback.planSubject(schedule, List.of(d), requirement).orElseThrow();
        assertFullWrittenPlan(plan, List.of(d), 1);
        assertNotEquals(standard.getId(), plan.getFirst().getRoom().getId());
        subject.setSpecialRoomRequirement("LAB");
        var labOccupied = new SectionCandidatePlanner.Occupancy(day.atTime(7,30),day.atTime(8,50),
                lab.getId(),Set.of(),Set.of());
        var explicit = new SectionCandidatePlanner(windows,List.of(lab,standard,computer),staff,
                List.of(),List.of(),List.of(labOccupied),Map.of(),()->{});
        var explicitPlan = explicit.planSubject(schedule, List.of(d), requirement).orElseThrow();
        assertFullWrittenPlan(explicitPlan, List.of(d), 2);
        assertEquals(lab.getId(),explicitPlan.getFirst().getRoom().getId());
    }

    @Test void optimisticCapacityDoesNotOverflowIntegerAndNeverSubstitutesForStaffing() {
        var subject = written("ESSAY");
        var d = writtenDemand(subject, 9L, 1L, 2);
        var pool = List.of(fixedRoom(11L, Integer.MAX_VALUE, "STANDARD"),
                fixedRoom(12L, Integer.MAX_VALUE, "STANDARD"));
        var req = new Hc07DepartmentPolicy.Requirement(Hc07DepartmentPolicy.Rule.DIFFERENT_DEPARTMENTS,null);
        var feasible = new SectionCandidatePlanner(windows,pool,staff,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertFullWrittenPlan(feasible.planSubject(schedule,List.of(d),req).orElseThrow(),List.of(d),1);
        var noTeam = new SectionCandidatePlanner(windows,pool,List.of(staff.getFirst()),List.of(),
                List.of(),List.of(),Map.of(),()->{});
        assertTrue(noTeam.planSubject(schedule,List.of(d),req).isEmpty());
        assertTrue(schedule.getExamSessions().isEmpty(), "planner must never persist partial plans");
    }

    private Hc07DepartmentPolicy.Requirement essayRule() {
        return new Hc07DepartmentPolicy.Requirement(Hc07DepartmentPolicy.Rule.DIFFERENT_DEPARTMENTS, null);
    }

    private int visited(SectionCandidatePlanner p) {
        return (Integer) org.springframework.test.util.ReflectionTestUtils.getField(p, "explored");
    }

    @Test void kgM047ImbalancedDepartmentsSkip180Of250AndTryLaterWindow() {
        var subject = written("ESSAY");
        subject.setSubjectCode("KG-M047"); subject.setDefaultDuration(90);
        var d = writtenDemand(subject, 9L, 1L, 250);
        var pool = IntStream.range(0, 71).mapToObj(i -> fixedRoom(100L+i,90,"STANDARD")).toList();
        var people = IntStream.range(0,30).mapToObj(i -> teacher(300L+i,7L+i/10)).toList();
        Set<Long> reservedTeachers = IntStream.range(10,30).filter(i -> i!=10 && i!=20)
                .mapToObj(i -> 300L+i).collect(Collectors.toSet());
        var occupancy = new SectionCandidatePlanner.Occupancy(day.atTime(7,30),day.atTime(9,20),
                999L,reservedTeachers,Set.of());
        var callbacks = new AtomicInteger();
        var p = new SectionCandidatePlanner(windows,pool,people,List.of(),List.of(),List.of(occupancy),Map.of(),
                () -> { if(callbacks.incrementAndGet()>5000) throw new AssertionError("entered impossible pair-search branch"); });
        var plan = p.planSubject(schedule,List.of(d),essayRule()).orElseThrow();
        assertFullWrittenPlan(plan,List.of(d),2);
        assertEquals(3,plan.size());
        assertEquals(5,visited(p),"only the successful window may enter DFS");
    }

    @Test void pairCapacityEqualityOddHeadcountAndDuplicateRoomTakeMaximum() {
        var subject = written("ESSAY"); var d = writtenDemand(subject,9L,1L,180);
        var pool = List.of(fixedRoom(11L,1,"STANDARD"),fixedRoom(11L,90,"STANDARD"),
                fixedRoom(12L,90,"STANDARD"),fixedRoom(13L,2,"STANDARD"));
        var people = List.of(teacher(201L,7L),teacher(202L,7L),teacher(203L,8L),teacher(204L,8L),teacher(205L,9L));
        var p = new SectionCandidatePlanner(windows,pool,people,List.of(),List.of(),List.of(),Map.of(),()->{});
        var plan = p.planSubject(schedule,List.of(d),essayRule()).orElseThrow();
        assertFullWrittenPlan(plan,List.of(d),1);
        assertEquals(2,plan.size()); assertEquals(Set.of(11L,12L),plan.stream().map(x->x.getRoom().getId()).collect(Collectors.toSet()));
        var reject = new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(reject.planSubject(schedule,List.of(writtenDemand(subject,10L,1L,181)),essayRule()).isEmpty());
        assertEquals(0,visited(reject),"distinct top2 room capacity only 180, although total seats >=181");
        var large = new SectionCandidatePlanner(windows,List.of(fixedRoom(11L,Integer.MAX_VALUE,"STANDARD"),
                fixedRoom(12L,Integer.MAX_VALUE,"STANDARD")),people,List.of(),List.of(),List.of(),Map.of(),()->{});
        var tiny = writtenDemand(subject,11L,1L,2);
        assertFullWrittenPlan(large.planSubject(schedule,List.of(tiny),essayRule()).orElseThrow(),List.of(tiny),1);
    }

    @Test void emptySameDepartmentAndInvalidDepartmentCannotSupplyPair() {
        var subject=written("ESSAY"); var d=writtenDemand(subject,9L,1L,2);
        var invalid=teacher(203L,0L); invalid.setDepartmentId(null);
        for(var people:List.<List<Invigilator>>of(List.of(),List.of(teacher(201L,7L),teacher(202L,7L)),
                List.of(teacher(201L,7L),teacher(202L,0L),invalid))) {
            var p=new SectionCandidatePlanner(windows,rooms,people,List.of(),List.of(),List.of(),Map.of(),()->{});
            assertTrue(p.planSubject(schedule,List.of(d),essayRule()).isEmpty());
            assertEquals(0,visited(p));
        }
    }

    @Test void duplicateStaffSameMetadataDeduplicatedButConflictFailsOpenBeforeEligibility() {
        var subject=written("ESSAY"); var d=writtenDemand(subject,9L,1L,3);
        var pool=List.of(fixedRoom(11L,2,"STANDARD"),fixedRoom(12L,2,"STANDARD"));
        var duplicated=List.of(teacher(201L,7L),teacher(201L,7L),teacher(202L,8L),teacher(202L,8L));
        var p=new SectionCandidatePlanner(windows,pool,duplicated,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(p.planSubject(schedule,List.of(d),essayRule()).isEmpty());
        assertEquals(0,visited(p));
        // The conflicting record is available; first record has invalid department.
        // Choosing either one just for the bound could wrongly discard a valid branch.
        var conflicting=List.of(teacher(201L,0L),teacher(201L,8L),teacher(202L,7L));
        var one=writtenDemand(subject,10L,1L,2);
        var failOpen=new SectionCandidatePlanner(windows,pool,conflicting,List.of(),List.of(),List.of(),Map.of(),()->{});
        var plan=failOpen.planSubject(schedule,List.of(one),essayRule()).orElseThrow();
        assertFullWrittenPlan(plan,List.of(one),1);
        assertEquals(Set.of(7L,8L),plan.getFirst().getInvigilators().stream().map(Invigilator::getDepartmentId)
                .collect(Collectors.toSet()));
        var sameIdOnly=new SectionCandidatePlanner(windows,pool,List.of(teacher(201L,7L),teacher(201L,8L)),
                List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(sameIdOnly.planSubject(schedule,List.of(one),essayRule()).isEmpty());
        assertTrue(visited(sameIdOnly)>0,"real DFS must reject repeated teacher ID after fail-open");
    }

    @Test void quotaUnlimitedExhaustedBusyAndActualIntervalAreRespected() {
        var subject=written("ESSAY"); var d=writtenDemand(subject,9L,1L,3);
        var pool=List.of(fixedRoom(11L,2,"STANDARD"),fixedRoom(12L,2,"STANDARD"));
        var unlimited=teacher(201L,7L); unlimited.setMaxDutySlots(0);
        var unlimitedNegative=teacher(202L,7L); unlimitedNegative.setMaxDutySlots(-1);
        var exhausted=teacher(205L,8L); exhausted.setMaxDutySlots(1);
        var people=List.of(unlimited,unlimitedNegative,teacher(203L,8L),teacher(204L,8L),exhausted);
        var quotas=Map.of(201L,100,202L,100,205L,1);
        var busy=List.of(com.ess.modules.lecturer.dto.BusyTimeDTO.builder().teacherId(203L).busyDate(day).busySlot(1).build());
        var overlapsBuffer=new SectionCandidatePlanner.Occupancy(day.atTime(8,49),day.atTime(9,0),99L,Set.of(204L),Set.of());
        var p=new SectionCandidatePlanner(windows,pool,people,List.of(),busy,List.of(overlapsBuffer),quotas,()->{});
        var plan=p.planSubject(schedule,List.of(d),essayRule()).orElseThrow();
        assertFullWrittenPlan(plan,List.of(d),2);
        assertEquals(2,plan.size()); assertEquals(4,visited(p));
        var adjacent=new SectionCandidatePlanner.Occupancy(day.atTime(8,50),day.atTime(9,1),99L,Set.of(204L),Set.of());
        var touching=new SectionCandidatePlanner(windows,pool,people,List.of(),List.of(),List.of(adjacent),quotas,()->{});
        assertFullWrittenPlan(touching.planSubject(schedule,List.of(d),essayRule()).orElseThrow(),List.of(d),1);
    }

    @Test void essayFacultyAndSystemRoomBlocksAndLecturerOnlyBoundRemainsOptimistic() {
        var subject=written("ESSAY"); var d=writtenDemand(subject,9L,1L,3);
        var pool=List.of(fixedRoom(11L,2,"STANDARD"),fixedRoom(12L,2,"STANDARD"),fixedRoom(13L,2,"STANDARD"));
        var people=List.of(teacher(201L,7L),teacher(202L,7L),teacher(203L,8L),teacher(204L,8L));
        var system=new ScheduleTimeBlockRule(1L,null,null,null,day.atTime(7,30),day.atTime(8,50),"system");
        var room=new ScheduleTimeBlockRule(2L,null,11L,null,day.atTime(9,30),day.atTime(10,50),"room");
        var unrelatedFaculty=new ScheduleTimeBlockRule(3L,2L,null,null,day.atTime(9,30),day.atTime(10,50),"different faculty");
        var p=new SectionCandidatePlanner(windows,pool,people,List.of(system,room,unrelatedFaculty),List.of(),List.of(),Map.of(),()->{});
        var plan=p.planSubject(schedule,List.of(d),essayRule()).orElseThrow();
        assertFullWrittenPlan(plan,List.of(d),2); assertTrue(plan.stream().noneMatch(x->x.getRoom().getId()==11L));
        var lecturer=new ScheduleTimeBlockRule(4L,null,null,203L,day.atTime(7,30),day.atTime(8,50),"lecturer");
        var dfs=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people,List.of(lecturer),
                List.of(),List.of(),Map.of(),()->{});
        assertTrue(dfs.planSubject(schedule,List.of(d),essayRule()).isEmpty());
        assertTrue(visited(dfs)>0,"optimistic staff bound must not substitute for actual lecturer block checks");
        assertTrue(schedule.getExamSessions().isEmpty());
    }

    @Test void essayFacultyPartsMayReuseOptimisticPoolsButDfsMustNotReuseResources() {
        var subject=written("ESSAY");
        var a=writtenDemand(subject,9L,1L,2);var b=writtenDemand(subject,10L,2L,2);
        var people=List.of(teacher(201L,7L),teacher(202L,7L),teacher(203L,8L),teacher(204L,8L));
        var success=new SectionCandidatePlanner(windows,rooms,people,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertFullWrittenPlan(success.planSubject(schedule,List.of(a,b),essayRule()).orElseThrow(),List.of(a,b),1);
        var insufficient=new SectionCandidatePlanner(List.of(windows.getFirst()),rooms,List.of(people.get(0),people.get(2)),
                List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(insufficient.planSubject(schedule,List.of(a,b),essayRule()).isEmpty());
        assertTrue(visited(insufficient)>0);
        assertTrue(schedule.getExamSessions().isEmpty());
    }

    @Test void subjectResponsibleFacultyIsNotReplaceableByOtherFacultyEvenWithEnoughDepartments() {
        var subject=written("ESSAY"); subject.setFaculty("CNTT"); var d=writtenDemand(subject,9L,1L,3);
        var other=teacher(204L,8L);other.setFacultyId(2L);
        var people=List.of(teacher(201L,7L),teacher(202L,7L),teacher(203L,8L),other);
        var p=new SectionCandidatePlanner(windows,rooms,people,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(p.planSubject(schedule,List.of(d),essayRule()).isEmpty());
        assertEquals(0,visited(p));
    }

    private int residualCounter(SectionCandidatePlanner planner, String field) {
        return (Integer) org.springframework.test.util.ReflectionTestUtils.getField(planner, field);
    }

    @Test void kgM167RootPassButDeadChildIsPrunedAndSiblingCompletesSameWindow() {
        var subject=written("ESSAY"); subject.setSubjectCode("KG-M167"); subject.setDefaultDuration(90);
        var d=writtenDemand(subject,9L,1L,250);
        var pool=List.of(fixedRoom(11L,88,"STANDARD"),fixedRoom(12L,73,"STANDARD"),
                fixedRoom(13L,73,"STANDARD"),fixedRoom(14L,73,"STANDARD"));
        // 8/3/1: original first pair C+B leaves 8/2, K=2, 146 seats <162.
        // C+A leaves 7/3, K=3, 219 seats: a feasible sibling in precisely the same room/window.
        var people=new ArrayList<Invigilator>();
        people.add(teacher(201L,9L));
        for(long id=202;id<=204;id++) people.add(teacher(id,8L));
        for(long id=205;id<=212;id++) people.add(teacher(id,7L));
        people.forEach(t->t.setMaxDutySlots(1));
        var planner=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people,List.of(),List.of(),
                List.of(),Map.of(),()->{});
        var plan=planner.planSubject(schedule,List.of(d),essayRule()).orElseThrow();
        assertFullWrittenPlan(plan,List.of(d),1);
        assertEquals(4,plan.size());
        assertEquals(88,plan.getFirst().getRegistrations().size());
        assertTrue(residualCounter(planner,"residualPruned")>=3);
        assertTrue(residualCounter(planner,"backtracks")>=3);
        var ids=plan.stream().flatMap(s->s.getInvigilators().stream()).map(Invigilator::getId).toList();
        assertEquals(8,new HashSet<>(ids).size());
        assertTrue(ids.contains(201L),"minority teacher from rejected child must be restored");
        @SuppressWarnings("unchecked")
        Map<Long,Integer> actual=(Map<Long,Integer>)org.springframework.test.util.ReflectionTestUtils.getField(planner,"dutyCounts");
        for (var person:people) assertEquals(ids.contains(person.getId())?1:0,actual.getOrDefault(person.getId(),0));
        var reservations=(List<?>)org.springframework.test.util.ReflectionTestUtils.getField(planner,"reserved");
        assertEquals(4,reservations.size(),"no reservations left by failed branches");
    }

    @Test void residualEqualityAndDuplicateRoomMaximumWithExactFit() {
        var subject=written("ESSAY"); var d=writtenDemand(subject,9L,1L,307);
        var pool=List.of(fixedRoom(11L,88,"STANDARD"),fixedRoom(12L,73,"STANDARD"),
                fixedRoom(12L,1,"STANDARD"),fixedRoom(13L,73,"STANDARD"),fixedRoom(14L,73,"STANDARD"));
        var people=new ArrayList<Invigilator>();
        people.add(teacher(201L,9L));
        for(long id=202;id<=204;id++) people.add(teacher(id,8L));
        for(long id=205;id<=208;id++) people.add(teacher(id,7L));
        var planner=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people,List.of(),List.of(),
                List.of(),Map.of(),()->{});
        var plan=planner.planSubject(schedule,List.of(d),essayRule()).orElseThrow();
        assertFullWrittenPlan(plan,List.of(d),1);
        assertEquals(List.of(88,73,73,73),plan.stream().map(s->s.getRegistrations().size()).toList());
        assertTrue(residualCounter(planner,"residualPruned")>0);
    }

    @Test void residualLongCapacityAndConflictingMetadataFailOpenAcrossRecursion() {
        var subject=written("ESSAY"); var d=writtenDemand(subject,9L,1L,3);
        // STANDARD preferred even though LAB fallback capacities are much larger.
        var pool=List.of(fixedRoom(11L,1,"STANDARD"),fixedRoom(12L,Integer.MAX_VALUE,"LAB"),
                fixedRoom(13L,Integer.MAX_VALUE,"LAB"));
        var people=List.of(teacher(201L,7L),teacher(202L,8L),teacher(203L,7L),
                teacher(204L,8L),teacher(205L,7L),teacher(206L,8L));
        var p=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people,List.of(),List.of(),List.of(),Map.of(),()->{});
        var plan=p.planSubject(schedule,List.of(d),essayRule()).orElseThrow();
        assertFullWrittenPlan(plan,List.of(d),1);
        assertEquals(11L,plan.getFirst().getRoom().getId());
        assertEquals(0,residualCounter(p,"residualPruned"));
        var duplicate=new ArrayList<>(people);
        duplicate.add(teacher(201L,0L)); // unsafe to collapse metadata, including inside DFS
        var failOpen=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,duplicate,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertFullWrittenPlan(failOpen.planSubject(schedule,List.of(d),essayRule()).orElseThrow(),List.of(d),1);
        assertEquals(0,residualCounter(failOpen,"residualPruned"));
    }

    @Test void residualAtNextFacultyPartUsesThatFacultyAndRollsBackOnFailure() {
        var subject=written("ESSAY"); var a=writtenDemand(subject,9L,1L,2);
        var b=writtenDemand(subject,10L,2L,2);
        var pool=List.of(fixedRoom(11L,2,"STANDARD"),fixedRoom(12L,2,"STANDARD"));
        var people=List.of(teacher(201L,7L),teacher(202L,8L),teacher(203L,7L),teacher(204L,8L));
        // Faculty 1 can use the only unblocked room 11 in window 1, faculty 2 cannot use any.
        // Root check would see the faculty block, so instead impose lecturer-only block in that window,
        // leaving root bound optimistic and actual DFS unable to finish.
        var blocked=new ScheduleTimeBlockRule(2L,null,null,204L,day.atTime(7,30),day.atTime(8,50),"teacher");
        var planner=new SectionCandidatePlanner(windows,pool,people,List.of(blocked),List.of(),List.of(),Map.of(),()->{});
        var plan=planner.planSubject(schedule,List.of(a,b),essayRule()).orElseThrow();
        assertFullWrittenPlan(plan,List.of(a,b),2);
        assertTrue(residualCounter(planner,"backtracks")>0);
        assertEquals(2,((List<?>)org.springframework.test.util.ReflectionTestUtils.getField(planner,"reserved")).size());
        var oneTeam=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people.subList(0,2),List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(oneTeam.planSubject(schedule,List.of(a,b),essayRule()).isEmpty());
        assertTrue(residualCounter(oneTeam,"residualPruned")>0);
        assertTrue(((List<?>)org.springframework.test.util.ReflectionTestUtils.getField(oneTeam,"reserved")).isEmpty());
        assertTrue(((List<?>)org.springframework.test.util.ReflectionTestUtils.getField(oneTeam,"placed")).isEmpty());
        assertTrue(((Map<?,Integer>)org.springframework.test.util.ReflectionTestUtils.getField(oneTeam,"dutyCounts")).values().stream().allMatch(n->n==0));
    }


    @Test void kgM005SingleStaffSkipsTwoUnstaffableWindowsBeforeLaterFeasibleOne() {
        var subject=written("MULTIPLE_CHOICE");subject.setSubjectCode("KG-M005");subject.setDefaultDuration(90);
        var d=writtenDemand(subject,9L,1L,250);
        var pool=IntStream.range(0,54).mapToObj(i->fixedRoom(100L+i,91,"COMPUTER_ROOM")).toList();
        var people=IntStream.range(0,30).mapToObj(i->teacher(300L+i,7L+i/10)).toList();
        var slots=List.of(new SectionCandidatePlanner.Window(day,1,LocalTime.of(7,30),90,20),
            new SectionCandidatePlanner.Window(day,2,LocalTime.of(9,30),90,20),
            new SectionCandidatePlanner.Window(day,3,LocalTime.of(13,0),120,20));
        Set<Long> unavailable=IntStream.range(2,30).mapToObj(i->300L+i).collect(Collectors.toSet());
        var occupied=new SectionCandidatePlanner.Occupancy(day.atTime(7,30),day.atTime(11,20),999L,unavailable,Set.of());
        var p=new SectionCandidatePlanner(slots,pool,people,List.of(),List.of(),List.of(occupied),Map.of(),()->{});
        var plan=p.planSubject(schedule,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow();
        assertFullWrittenPlan(plan,List.of(d),3);
        assertEquals(3,plan.size());assertEquals(5,visited(p),"two impossible windows never enter DFS");
    }

    @Test void singleStaffEqualityDistinctRoomMaxAndNullDepartment() {
        var subject=written("MULTIPLE_CHOICE");var d=writtenDemand(subject,9L,1L,182);
        var pool=List.of(fixedRoom(11L,1,"COMPUTER_ROOM"),fixedRoom(11L,91,"COMPUTER_ROOM"),
                fixedRoom(12L,91,"COMPUTER_ROOM"),fixedRoom(13L,1,"STANDARD"));
        var a=teacher(201L,0L);a.setDepartmentId(null);a.setMaxDutySlots(0);
        var b=teacher(202L,0L);b.setMaxDutySlots(-1);
        var people=List.of(a,a,b);
        var p=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people,List.of(),List.of(),List.of(),Map.of(201L,99,202L,99),()->{});
        assertFullWrittenPlan(p.planSubject(schedule,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow(),List.of(d),1);
        var reject=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(reject.planSubject(schedule,List.of(writtenDemand(subject,10L,1L,183)),Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());
        assertEquals(0,visited(reject));
        for(var staffPool:List.<List<Invigilator>>of(List.of(),List.of(a,a))) {
            var none=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,staffPool,List.of(),List.of(),List.of(),Map.of(),()->{});
            assertTrue(none.planSubject(schedule,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());
            assertEquals(0,visited(none));
        }
        var large=new SectionCandidatePlanner(List.of(windows.getFirst()),List.of(fixedRoom(11L,Integer.MAX_VALUE,"COMPUTER_ROOM"),fixedRoom(12L,Integer.MAX_VALUE,"COMPUTER_ROOM")),people,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertFullWrittenPlan(large.planSubject(schedule,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow(),List.of(d),1);
    }

    @Test void singleStaffContradictoryMetadataFailsOpenAndActualHc06Remains() {
        var subject=written("MULTIPLE_CHOICE");subject.setFaculty("CNTT");var d=writtenDemand(subject,9L,1L,2);
        var wrong=teacher(201L,0L);wrong.setFacultyId(2L);
        var correct=teacher(201L,0L);correct.setDepartmentId(null);
        var p=new SectionCandidatePlanner(List.of(windows.getFirst()),List.of(fixedRoom(11L,2,"COMPUTER_ROOM")),
                List.of(wrong,correct),List.of(),List.of(),List.of(),Map.of(),()->{});
        var plan=p.planSubject(schedule,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow();
        assertFullWrittenPlan(plan,List.of(d),1);assertEquals(1L,plan.getFirst().getInvigilators().getFirst().getFacultyId());
        var bad=new SectionCandidatePlanner(List.of(windows.getFirst()),rooms,List.of(wrong),List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(bad.planSubject(schedule,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());assertEquals(0,visited(bad));
    }

    @Test void singleStaffQuotaBusyBufferAndLecturerBlockRetainRealChecks() {
        var subject=written("MULTIPLE_CHOICE");var d=writtenDemand(subject,9L,1L,3);
        var pool=List.of(fixedRoom(11L,2,"COMPUTER_ROOM"),fixedRoom(12L,2,"COMPUTER_ROOM"));
        var a=teacher(201L,0L);var b=teacher(202L,0L);var exhausted=teacher(203L,0L);exhausted.setMaxDutySlots(1);
        var busy=List.of(com.ess.modules.lecturer.dto.BusyTimeDTO.builder().teacherId(201L).busyDate(day).busySlot(1).build());
        var overlap=new SectionCandidatePlanner.Occupancy(day.atTime(8,49),day.atTime(9,0),99L,Set.of(202L),Set.of());
        var p=new SectionCandidatePlanner(windows,pool,List.of(a,b,exhausted),List.of(),busy,List.of(overlap),Map.of(203L,1),()->{});
        assertFullWrittenPlan(p.planSubject(schedule,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow(),List.of(d),2);
        var lecture=new ScheduleTimeBlockRule(1L,null,null,202L,day.atTime(7,30),day.atTime(8,50),"lecturer");
        var actual=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,List.of(a,b),List.of(lecture),List.of(),List.of(),Map.of(),()->{});
        assertTrue(actual.planSubject(schedule,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());
        assertTrue(visited(actual)>0,"lecturer-dependent block remains a DFS check");
        var part2=writtenDemand(subject,10L,2L,3);
        var shared=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,List.of(a,b),List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(shared.planSubject(schedule,List.of(d,part2),Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());
        assertTrue(visited(shared)>0,"independent faculty pools never assume exclusive assignment");
    }


    @Test void mcqPreferredSmallRoomsDeadChildPrunedAndFallbackSiblingRestoresResources() {
        var subject=written("MULTIPLE_CHOICE");subject.setSubjectCode("KG-M085");
        var pool=List.of(fixedRoom(11L,71,"COMPUTER_ROOM"),fixedRoom(12L,71,"COMPUTER_ROOM"),
                fixedRoom(13L,91,"STANDARD"),fixedRoom(14L,90,"STANDARD"));
        var a=teacher(201L,0L);a.setDepartmentId(null);a.setMaxDutySlots(1);
        var b=teacher(202L,0L);b.setMaxDutySlots(1);
        var c=teacher(203L,7L);c.setMaxDutySlots(1);
        var people=List.of(a,b,c);
        for(int count:List.of(250,252)) {
            var d=writtenDemand(subject,9L,1L,count);
            var p=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people,List.of(),List.of(),List.of(),Map.of(),()->{});
            var plan=p.planSubject(schedule,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow();
            assertFullWrittenPlan(plan,List.of(d),1);
            assertEquals(List.of(11L,13L,14L),plan.stream().map(x->x.getRoom().getId()).toList());
            assertEquals(List.of(71,91,count-162),plan.stream().map(x->x.getRegistrations().size()).toList());
            assertTrue(residualCounter(p,"residualPruned")>=2);assertTrue(residualCounter(p,"backtracks")>=2);
            assertEquals(3,((List<?>)org.springframework.test.util.ReflectionTestUtils.getField(p,"reserved")).size());
            assertEquals(Map.of(201L,1,202L,1,203L,1),org.springframework.test.util.ReflectionTestUtils.getField(p,"dutyCounts"));
        }
    }

    @Test void mcqResidualConflictingMetadataDoesNotFalsePruneAndMultiPartRollback() {
        var subject=written("MULTIPLE_CHOICE");var a=writtenDemand(subject,9L,1L,2);var b=writtenDemand(subject,10L,2L,2);
        var pool=List.of(fixedRoom(11L,2,"COMPUTER_ROOM"),fixedRoom(12L,2,"STANDARD"));
        var t1=teacher(201L,0L);t1.setDepartmentId(null);var t2=teacher(202L,0L);
        var duplicate=teacher(201L,7L);duplicate.setMaxDutySlots(1);
        var p=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,List.of(t1,t2,duplicate),List.of(),List.of(),List.of(),Map.of(),()->{});
        assertFullWrittenPlan(p.planSubject(schedule,List.of(a,b),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow(),List.of(a,b),1);
        assertEquals(0,residualCounter(p,"residualPruned"));
        var fail=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,List.of(t1),List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(fail.planSubject(schedule,List.of(a,b),Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());
        assertTrue(residualCounter(fail,"residualPruned")>0);
        assertTrue(((List<?>)org.springframework.test.util.ReflectionTestUtils.getField(fail,"reserved")).isEmpty());
        assertTrue(((List<?>)org.springframework.test.util.ReflectionTestUtils.getField(fail,"placed")).isEmpty());
    }

    private ExamSchedule mcqTwoSchedule() {
        return ExamSchedule.builder().academicTerm("HK1").policyVersion(3).build();
    }

    private void assertMcqTwoPlan(ExamSchedule draft,List<com.ess.modules.schedule.entity.ExamSession> plan,
                                  List<SectionDemandCompiler.Demand> demands,int slot) {
        assertFalse(plan.isEmpty());
        assertTrue(plan.stream().allMatch(s->s.getExamSchedule()==draft&&s.getTimeSlot()==slot&&s.getExamDate().equals(day)));
        assertEquals(plan.size(),plan.stream().map(s->s.getRoom().getId()).distinct().count());
        assertTrue(plan.stream().allMatch(s->s.getInvigilators().size()==2&&
                s.getInvigilators().stream().map(Invigilator::getId).distinct().count()==2));
        assertEquals(2L*plan.size(),plan.stream().flatMap(s->s.getInvigilators().stream()).map(Invigilator::getId).distinct().count());
        SectionScheduleGuard.requireComplete(draft,demands,plan);
        assertTrue(new com.ess.modules.solver.validator.HardConstraintValidator()
                .validateAll9HardConstraints(plan,List.of(),true).isEmpty());
    }

    @Test void mcqTwoRootBoundUsesFloorDistinctStaffOverTwoAndExactFitNotDepartmentPairs() {
        var subject=written("MULTIPLE_CHOICE");var draft=mcqTwoSchedule();var d=writtenDemand(subject,9L,1L,180);
        var pool=List.of(fixedRoom(11L,1,"STANDARD"),fixedRoom(11L,90,"STANDARD"),
                fixedRoom(12L,90,"STANDARD"),fixedRoom(13L,1,"STANDARD"));
        var people=new ArrayList<>(List.of(teacher(201L,7L),teacher(202L,7L),teacher(203L,7L),teacher(204L,7L),teacher(205L,7L)));
        people.add(teacher(205L,7L)); // same metadata: no extra distinct staff
        var occupied=new SectionCandidatePlanner.Occupancy(day.atTime(8,49),day.atTime(9,0),99L,Set.of(204L,205L),Set.of());
        var p=new SectionCandidatePlanner(windows,pool,people,List.of(),List.of(),List.of(occupied),Map.of(),()->{});
        var plan=p.planSubject(draft,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow();
        assertMcqTwoPlan(draft,plan,List.of(d),2);
        assertEquals(2,plan.size());assertEquals(4,visited(p),"root must not DFS the first under-staffed window");
        assertTrue(plan.stream().allMatch(s->s.getInvigilators().stream().allMatch(t->t.getDepartmentId()==7L)),"MCQ2 may use same department");
        var tooMany=writtenDemand(subject,10L,1L,181);
        var reject=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(reject.planSubject(draft,List.of(tooMany),Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());
        assertEquals(0,visited(reject),"top two distinct room capacities 180, not all 181 seats");
        // Historical v1/v2 still use one proctor and can use the third room without changing room ordering.
        for(int version:List.of(1,2)) {
            var legacy=ExamSchedule.builder().academicTerm("HK1").policyVersion(version).build();
            var one=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people,List.of(),List.of(),List.of(),Map.of(),()->{});
            var legacyPlan=one.planSubject(legacy,List.of(tooMany),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow();
            assertEquals(3,legacyPlan.size());assertTrue(legacyPlan.stream().allMatch(s->s.getInvigilators().size()==1));
        }
    }

    @Test void mcqTwoResidualPrunesPreferredSmallRoomAndRestoresStaffForExactFallback() {
        var subject=written("MULTIPLE_CHOICE");var draft=mcqTwoSchedule();var d=writtenDemand(subject,9L,1L,6);
        var pool=List.of(fixedRoom(11L,1,"COMPUTER_ROOM"),fixedRoom(12L,3,"STANDARD"),fixedRoom(13L,3,"STANDARD"));
        var people=List.of(teacher(201L,7L),teacher(202L,7L),teacher(203L,7L),teacher(204L,7L));
        people.forEach(t->t.setMaxDutySlots(1));
        var p=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people,List.of(),List.of(),List.of(),Map.of(),()->{});
        var plan=p.planSubject(draft,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow();
        assertMcqTwoPlan(draft,plan,List.of(d),1);
        assertEquals(List.of(12L,13L),plan.stream().map(s->s.getRoom().getId()).toList());
        assertEquals(List.of(3,3),plan.stream().map(s->s.getRegistrations().size()).toList());
        assertTrue(residualCounter(p,"residualPruned")>=6,"six preferred-small-room pairs cannot seat remaining five with one pair");
        assertTrue(residualCounter(p,"backtracks")>=6);
        assertEquals(Map.of(201L,1,202L,1,203L,1,204L,1),org.springframework.test.util.ReflectionTestUtils.getField(p,"dutyCounts"));
        assertEquals(2,((List<?>)org.springframework.test.util.ReflectionTestUtils.getField(p,"reserved")).size());
        var large=new SectionCandidatePlanner(windows,List.of(fixedRoom(12L,Integer.MAX_VALUE,"STANDARD"),
                fixedRoom(13L,Integer.MAX_VALUE,"STANDARD")),people,List.of(),List.of(),List.of(),Map.of(),()->{});
        assertMcqTwoPlan(draft,large.planSubject(draft,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow(),List.of(d),1);
    }

    @Test void mcqTwoConflictingDuplicateMetadataFailsOpenButActualPairRejectsSameIdAndWrongFaculty() {
        var subject=written("MULTIPLE_CHOICE");subject.setFaculty("CNTT");var draft=mcqTwoSchedule();var d=writtenDemand(subject,9L,1L,2);
        var exhausted=teacher(201L,7L);exhausted.setMaxDutySlots(1);
        var unlimited=teacher(201L,0L);unlimited.setDepartmentId(null);unlimited.setMaxDutySlots(0);
        var second=teacher(202L,0L);second.setDepartmentId(null);
        var other=teacher(203L,7L);other.setFacultyId(2L);
        var p=new SectionCandidatePlanner(windows,rooms,List.of(exhausted,unlimited,second,other),List.of(),List.of(),List.of(),Map.of(201L,1),()->{});
        var plan=p.planSubject(draft,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow();
        assertMcqTwoPlan(draft,plan,List.of(d),1);
        assertEquals(Set.of(201L,202L),plan.getFirst().getInvigilators().stream().map(Invigilator::getId).collect(Collectors.toSet()));
        var sameId=new SectionCandidatePlanner(windows,rooms,List.of(exhausted,unlimited),List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(sameId.planSubject(draft,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());
        assertTrue(visited(sameId)>0,"conflicting metadata leaves actual DFS to reject identical IDs");
        var wrong=new SectionCandidatePlanner(windows,rooms,List.of(second,other),List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(wrong.planSubject(draft,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());assertEquals(0,visited(wrong));
    }

    @Test void mcqTwoBoundsUseRealQuotaBusyAndBufferAndLeaveLecturerBlockToDfs() {
        var subject=written("MULTIPLE_CHOICE");var draft=mcqTwoSchedule();var d=writtenDemand(subject,9L,1L,3);
        var pool=List.of(fixedRoom(11L,2,"STANDARD"),fixedRoom(12L,2,"STANDARD"));
        var a=teacher(201L,7L);a.setMaxDutySlots(0);var b=teacher(202L,7L);b.setMaxDutySlots(-1);
        var exhausted=teacher(203L,7L);exhausted.setMaxDutySlots(1);
        var people=List.of(a,b,exhausted,teacher(204L,7L),teacher(205L,7L),teacher(206L,7L));
        var quotas=Map.of(201L,10,202L,10,203L,1);
        var busy=List.of(com.ess.modules.lecturer.dto.BusyTimeDTO.builder().teacherId(204L).busyDate(day).busySlot(1).build());
        var overlap=new SectionCandidatePlanner.Occupancy(day.atTime(8,49),day.atTime(9,1),99L,Set.of(205L),Set.of());
        var p=new SectionCandidatePlanner(windows,pool,people,List.of(),busy,List.of(overlap),quotas,()->{});
        assertMcqTwoPlan(draft,p.planSubject(draft,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow(),List.of(d),2);
        var adjacent=new SectionCandidatePlanner.Occupancy(day.atTime(8,50),day.atTime(9,1),99L,Set.of(205L),Set.of());
        var touch=new SectionCandidatePlanner(windows,pool,people,List.of(),busy,List.of(adjacent),quotas,()->{});
        assertMcqTwoPlan(draft,touch.planSubject(draft,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow(),List.of(d),1);
        var lecture=new ScheduleTimeBlockRule(1L,null,null,205L,day.atTime(7,30),day.atTime(8,50),"lecturer");
        var blocked=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people,List.of(lecture),busy,List.of(adjacent),quotas,()->{});
        assertTrue(blocked.planSubject(draft,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());
        assertTrue(visited(blocked)>0,"room-dependent lecturer restriction must remain an actual DFS check");
    }

    @Test void mcqTwoMultiFacultyOptimisticPoolsNeverReuseActualStaffAndRollbackFailure() {
        var subject=written("MULTIPLE_CHOICE");var draft=mcqTwoSchedule();
        var a=writtenDemand(subject,9L,1L,2);var b=writtenDemand(subject,10L,2L,2);
        var pool=List.of(fixedRoom(11L,2,"STANDARD"),fixedRoom(12L,2,"STANDARD"));
        var people=List.of(teacher(201L,7L),teacher(202L,7L),teacher(203L,7L),teacher(204L,7L));
        var block=new ScheduleTimeBlockRule(1L,2L,null,null,day.atTime(7,30),day.atTime(8,50),"faculty2");
        var good=new SectionCandidatePlanner(windows,pool,people,List.of(block),List.of(),List.of(),Map.of(),()->{});
        assertMcqTwoPlan(draft,good.planSubject(draft,List.of(a,b),Hc07DepartmentPolicy.NOT_APPLICABLE).orElseThrow(),List.of(a,b),2);
        var bad=new SectionCandidatePlanner(List.of(windows.getFirst()),pool,people.subList(0,2),List.of(),List.of(),List.of(),Map.of(),()->{});
        assertTrue(bad.planSubject(draft,List.of(a,b),Hc07DepartmentPolicy.NOT_APPLICABLE).isEmpty());
        assertTrue(visited(bad)>0);assertTrue(residualCounter(bad,"residualPruned")>0);
        assertTrue(((List<?>)org.springframework.test.util.ReflectionTestUtils.getField(bad,"reserved")).isEmpty());
        assertTrue(((List<?>)org.springframework.test.util.ReflectionTestUtils.getField(bad,"placed")).isEmpty());
        assertTrue(((Map<?,Integer>)org.springframework.test.util.ReflectionTestUtils.getField(bad,"dutyCounts")).values().stream().allMatch(n->n==0));
        assertTrue(draft.getExamSessions().isEmpty());
    }

    @Test void unknownStaffingSnapshotRejectedBeforeSearchAndV3RetainsEssayAndDirectTeacherRules() {
        var mcq=written("MULTIPLE_CHOICE");var d=writtenDemand(mcq,9L,1L,2);
        var unknown=ExamSchedule.builder().academicTerm("HK1").policyVersion(99).build();
        var p=planner(List.of());assertEquals(409,assertThrows(BusinessException.class,
                ()->p.planSubject(unknown,List.of(d),Hc07DepartmentPolicy.NOT_APPLICABLE)).getCode());assertEquals(0,visited(p));
        var v3=mcqTwoSchedule();var essay=written("ESSAY");var e=writtenDemand(essay,10L,1L,2);
        var essayPlan=planner(List.of()).planSubject(v3,List.of(e),essayRule()).orElseThrow();
        assertEquals(2,essayPlan.getFirst().getInvigilators().size());assertEquals(2,essayPlan.getFirst().getInvigilators().stream().map(Invigilator::getDepartmentId).distinct().count());
        var practical=demand(1L,Set.of(101L),List.of(student("S1"),student("S2")));
        var practicalPlan=planner(List.of()).planSubject(v3,List.of(practical),hc07).orElseThrow();
        assertEquals(2,practicalPlan.getFirst().getInvigilators().size());assertEquals(101L,practicalPlan.getFirst().getDirectTeacherIdSnapshot());
        assertTrue(practicalPlan.getFirst().getInvigilators().stream().allMatch(t->t.getDepartmentId()==7L));
    }

}
