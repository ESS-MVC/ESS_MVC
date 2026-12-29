package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockRule;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.section.SectionSnapshot;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;

/** Independent exhaustive oracle for a deliberately tiny, fully enumerable domain.
 * No call to production validator, room/staffing policy or planner helpers in the oracle.
 * The planner is a bounded heuristic in general: these tests assert exactness only for
 * this domain (capacity one, two/three students, at most three rooms/windows, four staff).
 */
class SectionPlannerIndependentOracleTest {
    private static final LocalDate DAY=LocalDate.of(2038,1,4);
    private static final int DURATION=60, BUFFER=20;
    private record W(int slot, int minute) {}
    private record R(long id,String type,int capacity) { R(long id,String type){this(id,type,1);} }
    private record T(long id,long dept,int quota) {}
    private record Demand(String student,long section,long direct) {}
    private record Booking(int start,int end,long room,Set<Long> teachers,Set<String> students) {}
    private record Block(int start,int end,Long room,Long teacher) {}
    private record Busy(long teacher,int slot) {}
    private record Case(String format,List<W> windows,List<R> rooms,List<T> staff,List<Demand> demands,
                        List<Booking> reserved,List<Block> blocks,Set<Busy> busy,Map<Long,Integer> priorQuota,
                        int mcqProctors) {
        Case(String format,List<W> windows,List<R> rooms,List<T> staff,List<Demand> demands,
             List<Booking> reserved,List<Block> blocks,Set<Busy> busy,Map<Long,Integer> priorQuota) {
            this(format,windows,rooms,staff,demands,reserved,blocks,busy,priorQuota,1);
        }
    }
    private record Pick(Demand demand,W w,R room,List<T> team) {}
    private static LocalDateTime at(int m){return DAY.atStartOfDay().plusMinutes(m);}
    private static boolean overlaps(int a,int b,int c,int d){return a<d && c<b;}
    private static boolean practical(Case c){return c.format.equals("ORAL") || c.format.equals("COMPUTER_PRACTICE");}
    private static int size(Case c){return c.format.equals("MULTIPLE_CHOICE")?c.mcqProctors:2;}
    private static Set<Long> ids(List<T> team){return team.stream().map(T::id).collect(Collectors.toSet());}
    private static List<List<T>> teams(Case c){
        var out=new ArrayList<List<T>>();
        for(int i=0;i<c.staff.size();i++) {
            T a=c.staff.get(i);
            if(size(c)==1)out.add(List.of(a));
            else for(int j=i+1;j<c.staff.size();j++)out.add(List.of(a,c.staff.get(j)));
        }
        return out;
    }
    private static boolean admissible(Case c,Pick next,List<Pick> chosen){
        if(next.team.size()!=size(c) || ids(next.team).size()!=size(c))return false;
        if(practical(c)) {
            if(!next.room.type.equals("LAB") || !ids(next.team).contains(next.demand.direct)
                    || next.team.stream().anyMatch(t->t.dept!=7))return false;
        }else if(c.format.equals("ESSAY") && (next.team.get(0).dept<=0 || next.team.get(1).dept<=0
                || next.team.get(0).dept==next.team.get(1).dept))return false;
        if(!practical(c) && chosen.stream().anyMatch(p->p.w.slot!=next.w.slot))return false;
        int start=next.w.minute,end=start+DURATION+BUFFER;
        Set<Long> teachers=ids(next.team);
        for(T t:next.team){
            long duties=c.priorQuota.getOrDefault(t.id,0)+chosen.stream().filter(p->ids(p.team).contains(t.id)).count();
            if((t.quota>0 && duties>=t.quota) || c.busy.contains(new Busy(t.id,next.w.slot)))return false;
        }
        for(Block b:c.blocks)if(overlaps(start,end,b.start,b.end)
                && (b.room==null && b.teacher==null || Objects.equals(next.room.id,b.room) || teachers.contains(b.teacher)))return false;
        for(Booking b:c.reserved)if(overlaps(start,end,b.start,b.end)
                &&(b.room==next.room.id || !Collections.disjoint(teachers,b.teachers) || b.students.contains(next.demand.student)))return false;
        for(Pick p:chosen)if(overlaps(start,end,p.w.minute,p.w.minute+DURATION+BUFFER)
                && (p.room.id==next.room.id || !Collections.disjoint(teachers,ids(p.team)) || p.demand.student.equals(next.demand.student)))return false;
        return true;
    }
    private static boolean exact(Case c,int n,List<Pick> chosen){
        if(n==c.demands.size())return true;
        for(W w:c.windows)for(R r:c.rooms)for(List<T> t:teams(c)){
            Pick p=new Pick(c.demands.get(n),w,r,t);
            if(!admissible(c,p,chosen))continue;
            chosen.add(p);
            if(exact(c,n+1,chosen))return true;
            chosen.removeLast();
        }
        return false;
    }
    private static List<ExamSession> plan(Case c){
        var subject=Subject.builder().id(1L).subjectCode("ORACLE").subjectName("Oracle")
                .faculty("Chung").examFormat(c.format).responsibleDepartmentId(7L).defaultDuration(DURATION)
                .specialRoomRequirement(practical(c)?"LAB":"NONE").build();
        var windows=c.windows.stream().map(w->new SectionCandidatePlanner.Window(DAY,w.slot,at(w.minute).toLocalTime(),90,BUFFER)).toList();
        var rooms=c.rooms.stream().map(r->Room.builder().id(r.id).roomCode("R"+r.id).roomType(r.type).capacity(r.capacity).isActive(true).build()).toList();
        var staff=c.staff.stream().map(t->Invigilator.builder().id(t.id).facultyId(1L).departmentId(t.dept).maxDutySlots(t.quota).isActive(true).build()).toList();
        var occupied=c.reserved.stream().map(b->new SectionCandidatePlanner.Occupancy(at(b.start),at(b.end),b.room,b.teachers,b.students)).toList();
        var busy=c.busy.stream().map(b->BusyTimeDTO.builder().teacherId(b.teacher).busyDate(DAY).busySlot(b.slot).build()).toList();
        var blocks=c.blocks.stream().map(b->new ScheduleTimeBlockRule(1L,null,b.room,b.teacher,at(b.start),at(b.end),"Oracle")).toList();
        var grouped=new LinkedHashMap<Long,List<Demand>>();
        c.demands.forEach(d->grouped.computeIfAbsent(d.section,x->new ArrayList<>()).add(d));
        var demands=new ArrayList<SectionDemandCompiler.Demand>();
        for(var group:grouped.entrySet()){
            var row=group.getValue();long id=group.getKey();
            Set<String> roster=row.stream().map(Demand::student).collect(Collectors.toSet());
            Set<Long> direct=practical(c)?Set.of(row.getFirst().direct):Set.of();
            var section=new SectionSnapshot(id,"ORACLE-HK1",1L,"C"+id,1L,1L,true,direct,roster);
            var students=row.stream().map(d->Student.builder().studentCode(d.student).fullName(d.student).faculty("CNTT").build()).toList();
            demands.add(new SectionDemandCompiler.Demand(section,subject,students,Set.of(1L,2L)));
        }
        var req=practical(c)?new Hc07DepartmentPolicy.Requirement(Hc07DepartmentPolicy.Rule.RESPONSIBLE_DEPARTMENT,7L)
                :c.format.equals("ESSAY")?new Hc07DepartmentPolicy.Requirement(Hc07DepartmentPolicy.Rule.DIFFERENT_DEPARTMENTS,null)
                :Hc07DepartmentPolicy.NOT_APPLICABLE;
        var planner=new SectionCandidatePlanner(windows,rooms,staff,blocks,busy,occupied,c.priorQuota,()->{});
        return planner.planSubject(ExamSchedule.builder().academicTerm("ORACLE-HK1")
                .policyVersion(c.mcqProctors==2?3:2).build(),demands,req).orElse(List.of());
    }
    private static void assertWitness(Case c,List<ExamSession> plan,String label){
        List<Pick> seen=new ArrayList<>();Set<String> students=new HashSet<>();
        assertEquals(c.demands.size(),plan.size(),label);
        for(var s:plan){
            assertEquals(DAY,s.getExamDate(),label);assertEquals(DURATION,s.getDurationMinutes(),label);
            assertEquals(1,s.getRegistrations().size(),label);
            String student=s.getRegistrations().getFirst().getMssv();assertTrue(students.add(student),label);
            Demand d=c.demands.stream().filter(x->x.student.equals(student)).findFirst().orElseThrow();
            if(practical(c)){
                assertEquals(d.section,s.getCourseSectionId(),label);assertEquals(d.direct,s.getDirectTeacherIdSnapshot(),label);
            }
            W w=c.windows.stream().filter(x->x.slot==s.getTimeSlot()).findFirst().orElseThrow();
            R room=c.rooms.stream().filter(x->x.id==s.getRoom().getId()).findFirst().orElseThrow();
            List<T> team=s.getInvigilators().stream().map(i->c.staff.stream().filter(x->x.id==i.getId()).findFirst().orElseThrow()).toList();
            Pick p=new Pick(d,w,room,team);assertTrue(admissible(c,p,seen),label+" invalid returned witness "+p);seen.add(p);
        }
        assertEquals(c.demands.stream().map(Demand::student).collect(Collectors.toSet()),students,label);
    }
    @Test void compareTinyExactSolverAgainstPrunedPlannerAcrossDeterministicCases(){
        int yes=0,no=0;
        for(String format:List.of("MULTIPLE_CHOICE","ESSAY","COMPUTER_PRACTICE","ORAL"))for(int seed=0;seed<24;seed++){
            var random=new Random(seed);boolean p=format.equals("ORAL")||format.equals("COMPUTER_PRACTICE");
            var windows=List.of(new W(1,450),new W(2,seed%2==0?530:520),new W(3,660)); // boundary / overlap
            var rooms=List.of(new R(11,"LAB"),new R(12,seed%3==0?"LAB":"COMPUTER_ROOM"),new R(13,"STANDARD"));
            var staff=List.of(new T(1,7,seed%3==0?1:3),new T(2,7,3),new T(3,p?7:8,3),new T(4,8,3));
            var demands=p?List.of(new Demand("S1",10,1),new Demand("S2",10,1),new Demand("S3",20,seed%2==0?1:2))
                    :List.of(new Demand("S1",10,0),new Demand("S2",20,0));
            var reserved=seed%3==0?List.of(new Booking(450,530,11,Set.of(2L),Set.of("S2")))
                    :List.of(new Booking(490,520,13,Set.of(3L),Set.of("S1")));
            var busy=new HashSet<Busy>();for(T t:staff)for(W w:windows)if(random.nextInt(7)==0)busy.add(new Busy(t.id,w.slot));
            var blocks=seed%4==0?List.of(new Block(450,530,12L,null)):List.of(new Block(520,540,null,2L));
            Case c=new Case(format,windows,rooms,staff,demands,reserved,blocks,busy,Map.of(1L,seed%5==0?1:0));
            boolean expected=exact(c,0,new ArrayList<>());if(expected)yes++;else no++;
            String label=format+" seed="+seed;var produced=plan(c);
            assertEquals(expected,!produced.isEmpty(),label+" exhaustive tiny-domain feasibility differs");
            if(expected)assertWitness(c,produced,label);
        }
        assertTrue(yes>0 && no>0,"Need both feasible and mathematically infeasible cases: "+yes+"/"+no);
        System.out.println("Independent exact tiny-domain witness: "+yes+" feasible, "+no+" infeasible, 96 total");
    }

    @Test void exhaustiveEssayPairBoundAcrossSmallDepartmentDistributionsAndAvailability() {
        int yes=0,no=0,total=0;
        // Exhaust every assignment of 4 eligible/invalid department labels to 4 staff (3^4).
        for(int mask=0;mask<81;mask++) for(int availability=0;availability<4;availability++) {
            int code=mask;
            var staff=new ArrayList<T>();
            for(int i=1;i<=4;i++) {
                long department=switch(code%3){case 0->0;case 1->7;default->8;}; code/=3;
                staff.add(new T(i,department,i==1&&availability==1?1:0));
            }
            var c=new Case("ESSAY",List.of(new W(1,450),new W(2,530)),
                    List.of(new R(11,"STANDARD"),new R(12,"LAB")),staff,
                    List.of(new Demand("S1",10,0),new Demand("S2",20,0)),
                    availability==2?List.of(new Booking(480,530,99,Set.of(3L),Set.of())):List.of(),
                    availability==3?List.of(new Block(450,530,null,4L)):List.of(),
                    availability==1?Set.of(new Busy(2,1)):Set.of(),
                    availability==1?Map.of(1L,1):Map.of());
            boolean expected=exact(c,0,new ArrayList<>());if(expected)yes++;else no++;
            String label="essay-distribution="+mask+" availability="+availability;var produced=plan(c);
            assertEquals(expected,!produced.isEmpty(),label);
            if(expected)assertWitness(c,produced,label);
            total++;
        }
        assertEquals(324,total);assertTrue(yes>0&&no>0);
        System.out.println("Independent exhaustive essay pair capacity: "+yes+" feasible, "+no+" infeasible, "+total+" total");
    }

    // Independent enumeration: choose any remaining room and any disjoint admissible pair.
    // No N/M/K formula, no production helper, no assumption about which pair is preferred.
    private static boolean capacityWitness(Case c,W w,int remaining,Set<Long> usedRooms,Set<Long> usedStaff) {
        if(remaining<=0)return true;
        for(R r:c.rooms)if(!usedRooms.contains(r.id))for(List<T> pair:teams(c)) {
            if(!Collections.disjoint(ids(pair),usedStaff))continue;
            var pick=new Pick(c.demands.getFirst(),w,r,pair);
            if(!admissible(c,pick,List.of()))continue;
            usedRooms.add(r.id);usedStaff.addAll(ids(pair));
            if(capacityWitness(c,w,remaining-r.capacity,usedRooms,usedStaff))return true;
            usedRooms.remove(r.id);usedStaff.removeAll(ids(pair));
        }
        return false;
    }

    @Test void exhaustiveUnevenCapacityResidualFeasibility() {
        int yes=0,no=0;
        // Uneven room capacities, four staff across three departments, variable exact roster.
        // 6^? is bounded: at most two rooms are staffable; 324 deterministic cases.
        for(int mask=0;mask<81;mask++)for(int scenario=0;scenario<4;scenario++){
            int code=mask;
            var staff=new ArrayList<T>();
            for(int i=1;i<=4;i++){staff.add(new T(i,7+code%3,scenario==2&&i==1?1:0));code/=3;}
            var windows=List.of(new W(1,450));
            var rooms=List.of(new R(11,"STANDARD",3),new R(12,"STANDARD",2),new R(13,"STANDARD",1));
            int need=scenario+2;
            var demands=new ArrayList<Demand>();
            for(int i=0;i<need;i++)demands.add(new Demand("S"+i,10,0));
            var c=new Case("ESSAY",windows,rooms,staff,demands,
                    scenario==3?List.of(new Booking(450,530,13,Set.of(),Set.of())):List.of(),
                    scenario==1?List.of(new Block(450,530,null,4L)):List.of(),
                    Set.of(),scenario==2?Map.of(1L,1):Map.of());
            boolean expected=capacityWitness(c,windows.getFirst(),need,new HashSet<>(),new HashSet<>());
            var produced=plan(c);String label="uneven mask="+mask+" scenario="+scenario;
            assertEquals(expected,!produced.isEmpty(),label);
            if(expected){
                yes++;
                var usedRooms=new HashSet<Long>();var usedStaff=new HashSet<Long>();var found=new HashSet<String>();
                for(var session:produced){
                    R r=rooms.stream().filter(x->x.id==session.getRoom().getId()).findFirst().orElseThrow();
                    var pair=session.getInvigilators().stream().map(i->staff.stream().filter(t->t.id==i.getId()).findFirst().orElseThrow()).toList();
                    assertTrue(usedRooms.add(r.id),label);assertTrue(Collections.disjoint(usedStaff,ids(pair)),label);
                    usedStaff.addAll(ids(pair));
                    assertTrue(admissible(c,new Pick(demands.getFirst(),windows.getFirst(),r,pair),List.of()),label);
                    assertEquals(1,session.getTimeSlot(),label);
                    assertTrue(session.getRegistrations().size()<=r.capacity,label);
                    for(var reg:session.getRegistrations())assertTrue(found.add(reg.getMssv()),label);
                }
                assertEquals(demands.stream().map(Demand::student).collect(Collectors.toSet()),found,label);
            }else no++;
        }
        assertEquals(324,yes+no);assertTrue(yes>0&&no>0);
        System.out.println("Independent uneven capacity residual oracle: "+yes+" feasible, "+no+" infeasible, "+(yes+no)+" total");
    }


    @Test void exhaustiveSingleStaffUnevenRoomCapacity() {
        exhaustiveMcqStaffUnevenRoomCapacity(1);
    }

    @Test void exhaustiveMcqTwoStaffUnevenRoomCapacity() {
        exhaustiveMcqStaffUnevenRoomCapacity(2);
    }

    private void exhaustiveMcqStaffUnevenRoomCapacity(int mode) {
        int yes=0,no=0;
        for(int mask=0;mask<16;mask++)for(int scenario=0;scenario<4;scenario++)for(int need=1;need<=5;need++){
            var staff=new ArrayList<T>();for(int i=1;i<=4;i++)if((mask&(1<<(i-1)))!=0)staff.add(new T(i,i%2==0?0:7,scenario==2&&i==1?1:0));
            var windows=List.of(new W(1,450)); var rooms=List.of(new R(11,"COMPUTER_ROOM",3),new R(12,"STANDARD",2),new R(13,"LAB",1));
            var demands=new ArrayList<Demand>();for(int i=0;i<need;i++)demands.add(new Demand("S"+i,10,0));
            var c=new Case("MULTIPLE_CHOICE",windows,rooms,staff,demands,
                    scenario==3?List.of(new Booking(480,530,13,Set.of(3L),Set.of())):List.of(),
                    scenario==1?List.of(new Block(450,530,null,4L)):List.of(),
                    scenario==2?Set.of(new Busy(2,1)):Set.of(),scenario==2?Map.of(1L,1):Map.of(),mode);
            boolean expected=capacityWitness(c,windows.getFirst(),need,new HashSet<>(),new HashSet<>());
            var produced=plan(c);String label="MCQ"+mode+" mask="+mask+" scenario="+scenario+" roster="+need;
            assertEquals(expected,!produced.isEmpty(),label);
            if(expected){
                yes++;var usedRooms=new HashSet<Long>();var usedStaff=new HashSet<Long>();var found=new HashSet<String>();
                for(var session:produced){
                    R room=rooms.stream().filter(x->x.id==session.getRoom().getId()).findFirst().orElseThrow();
                    var team=session.getInvigilators().stream().map(i->staff.stream().filter(t->t.id==i.getId()).findFirst().orElseThrow()).toList();
                    assertTrue(usedRooms.add(room.id),label);assertTrue(Collections.disjoint(usedStaff,ids(team)),label);usedStaff.addAll(ids(team));
                    assertTrue(admissible(c,new Pick(demands.getFirst(),windows.getFirst(),room,team),List.of()),label);
                    assertEquals(1,session.getTimeSlot(),label);assertTrue(session.getRegistrations().size()<=room.capacity,label);
                    for(var reg:session.getRegistrations())assertTrue(found.add(reg.getMssv()),label);
                }
                assertEquals(demands.stream().map(Demand::student).collect(Collectors.toSet()),found,label);
            }else no++;
        }
        assertEquals(320,yes+no);assertTrue(yes>0&&no>0);
        System.out.println("Independent MCQ"+mode+" staff capacity oracle: "+yes+" feasible, "+no+" infeasible, "+(yes+no)+" total");
    }

}
