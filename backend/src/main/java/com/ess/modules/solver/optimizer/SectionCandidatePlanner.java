package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.service.ExamRoomPolicy;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockRule;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.section.SectionSnapshot;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.*;
import java.util.*;

/** Searches a complete, atomic batch for one subject. Search failure is not a proof of impossibility. */
public final class SectionCandidatePlanner {
    private static final Logger LOG = LoggerFactory.getLogger(SectionCandidatePlanner.class);
    public record Window(LocalDate date, int slot, LocalTime start, int minutes, int buffer) {
        public LocalDateTime begin() { return date.atTime(start); }
        public LocalDateTime end(int duration) { return begin().plusMinutes(duration).plusMinutes(buffer); }
    }
    public record Occupancy(LocalDateTime start, LocalDateTime end, Long room, Set<Long> teachers,
                            Set<String> students) {
        public Occupancy { teachers = Set.copyOf(teachers); students = Set.copyOf(students); }
        boolean overlaps(LocalDateTime a, LocalDateTime b) { return a.isBefore(end) && b.isAfter(start); }
    }
    private record Part(SectionSnapshot section, Long faculty, List<Student> students, Set<Long> courseTeachers) {}
    private record Team(List<Invigilator> staff, Long direct, int preference) {}
    private record Chosen(ExamSession session, Occupancy occupation) {}
    private enum CapacityCheck { PASS, SEATS, STAFF_PAIRS, STAFF_SINGLE }
    private record PairCapacity(int eligible, Map<Long, Integer> departments, int pairs) {}
    private final List<Window> windows;
    private final List<Room> rooms;
    private final List<Invigilator> staff;
    private final List<ScheduleTimeBlockRule> blocks;
    private final Set<String> busy;
    private final Runnable deadline;
    private final List<Occupancy> reserved;
    private final Map<Long, Integer> dutyCounts;
    private final List<Chosen> placed = new ArrayList<>();
    private static final int MAX_EXPLORED = 120000;
    private int explored;
    private int residualPruned, backtracks;

    public SectionCandidatePlanner(List<Window> windows, List<Room> rooms, List<Invigilator> staff,
            List<ScheduleTimeBlockRule> blocks, List<BusyTimeDTO> busy, List<Occupancy> reserved,
            Map<Long, Integer> dutyCounts, Runnable deadline) {
        this.windows = List.copyOf(windows);
        this.rooms = rooms.stream().filter(Room::isActive).filter(r -> r.getId()!=null && r.getCapacity()>0)
                .sorted(Comparator.comparingInt(Room::getCapacity).reversed().thenComparing(Room::getId)).toList();
        this.staff = staff.stream().filter(Invigilator::isActive).filter(i -> i.getId()!=null).toList();
        this.blocks = List.copyOf(blocks);
        this.busy = new HashSet<>();
        for (var item : busy) this.busy.add(item.getTeacherId()+"|"+item.getBusyDate()+"|"+item.getBusySlot());
        this.reserved = new ArrayList<>(reserved);
        this.dutyCounts = new HashMap<>(dutyCounts);
        this.deadline = deadline;
    }

    public Optional<List<ExamSession>> planSubject(ExamSchedule draft, List<SectionDemandCompiler.Demand> demands,
            Hc07DepartmentPolicy.Requirement requirement) {
        if (demands.isEmpty()) return Optional.empty();
        Subject subject = demands.getFirst().subject();
        if (!com.ess.common.util.ExamDurationPolicy.allowed(subject.getDefaultDuration())
                || ExamStaffingPolicy.hasUnspecifiedFormat(subject) || requirement.unresolved()
                || demands.stream().anyMatch(d -> !Objects.equals(subject.getId(), d.subject().getId())))
            return Optional.empty();
        int required = ExamStaffingPolicy.requiredForSchedule(subject, draft);
        boolean mcqBound = requirement.rule() == Hc07DepartmentPolicy.Rule.NONE
                && "MULTIPLE_CHOICE".equals(SubjectPolicy.parseExamFormat(subject.getExamFormat()));
        boolean practice = SubjectPolicy.isPracticalOrOral(subject);
        List<Part> parts = new ArrayList<>();
        if (practice) {
            // Never combine classes with different direct lecturers.
            for (var d : demands) parts.add(new Part(d.section(), d.section().organizingFacultyId(), d.students(), d.sameSubjectTeachers()));
        } else {
            // Retain same-subject/same-slot semantics; faculty groups occupy distinct rooms.
            Map<Long,List<Student>> merged = new LinkedHashMap<>();
            for (var d : demands) merged.computeIfAbsent(d.section().organizingFacultyId(), x -> new ArrayList<>()).addAll(d.students());
            merged.forEach((faculty, roster) -> parts.add(new Part(null, faculty, roster, Set.of())));
        }
        // Stable sort preserves capacity preference within a room preference group.
        List<Room> preferredRooms = rooms.stream().sorted(Comparator.comparingInt(r -> ExamRoomPolicy.roomPreference(subject,r))).toList();
        boolean ok = false;
        int capacityPruned = 0, staffPairPruned = 0, singleStaffPruned = 0;
        Window lastFixed = null, checkingWindow = null;
        try {
            if (practice) ok = place(draft, subject, requirement, parts, preferredRooms, 0, 0, null, true, 0, required, mcqBound);
            else {
                // Written/MCQ rooms share one slot: an already-booked student makes the entire window impossible.
                Set<String> allStudents = new HashSet<>();
                parts.forEach(part -> part.students().forEach(student -> allStudents.add(SectionDemandCompiler.norm(student.getStudentCode()))));
                for (Window window : windows) {
                    deadline.run();
                    if (explored >= MAX_EXPLORED) break;
                    if (window.start() == null || window.minutes() < subject.getDefaultDuration()) continue;
                    if (reserved.stream().anyMatch(o -> o.overlaps(window.begin(), window.end(subject.getDefaultDuration()))
                            && !Collections.disjoint(allStudents, o.students()))) continue;
                    checkingWindow = window;
                    CapacityCheck check = optimisticCapacity(subject, requirement, parts, preferredRooms, window, required, mcqBound);
                    if (check != CapacityCheck.PASS) {
                        if (check == CapacityCheck.SEATS) capacityPruned++;
                        else if (check == CapacityCheck.STAFF_PAIRS) staffPairPruned++;
                        else singleStaffPruned++;
                        continue;
                    }
                    lastFixed = window;
                    LOG.debug("SECTION_WINDOW_SEARCH subject={} date={} slot={} explored={}",
                            subject.getSubjectCode(), window.date(), window.slot(), explored);
                    if (place(draft, subject, requirement, parts, preferredRooms, 0, 0, window, false, 0, required, mcqBound)) { ok=true; break; }
                }
            }
        } catch (RuntimeException ex) {
            LOG.info("SECTION_SEARCH_ABORT subject={} practical={} explored={} capacityPruned={} staffPairPruned={} residualPruned={} backtracks={} singleStaffPruned={} checkingWindow={} lastFixed={} reason={}",
                    subject.getSubjectCode(), practice, explored, capacityPruned, staffPairPruned, residualPruned, backtracks, singleStaffPruned, checkingWindow, lastFixed,
                    ex.getClass().getSimpleName());
            throw ex;
        }
        LOG.info("SECTION_SEARCH subject={} practical={} outcome={} explored={} capacityPruned={} staffPairPruned={} residualPruned={} backtracks={} singleStaffPruned={} lastFixed={}",
                subject.getSubjectCode(), practice, ok ? "COMPLETE" : explored >= MAX_EXPLORED ? "NODE_CAP" : "NO_BATCH",
                explored, capacityPruned, staffPairPruned, residualPruned, backtracks, singleStaffPruned, lastFixed);
        if (!ok) return Optional.empty();
        return Optional.of(placed.stream().map(Chosen::session).toList());
    }

    /** A necessary condition only: even if every eligible free room could be used by this part,
     * it must have enough seats. Parts may share this optimistic pool; DFS still assigns distinct
     * rooms and valid staff. Lecturer-specific blocks cannot rule out a room before team selection.
     */
    private CapacityCheck optimisticCapacity(Subject subject, Hc07DepartmentPolicy.Requirement requirement,
            List<Part> parts, List<Room> preferredRooms, Window window, int required, boolean mcqBound) {
        LocalDateTime start = window.begin(), end = window.end(subject.getDefaultDuration());
        var roomNeed = ExamRoomPolicy.roomNeed(subject);
        boolean staffBound = requirement.rule() == Hc07DepartmentPolicy.Rule.DIFFERENT_DEPARTMENTS
                && required == 2;
        Set<Long> occupiedRooms = new HashSet<>(), occupiedTeachers = new HashSet<>();
        for (Occupancy o : reserved) {
            deadline.run();
            if (o.overlaps(start, end)) {
                occupiedRooms.add(o.room());
                if (staffBound || mcqBound) occupiedTeachers.addAll(o.teachers());
            }
        }
        for (Part part : parts) {
            Map<Long, Integer> capacityByRoom = new HashMap<>();
            for (Room room : preferredRooms) {
                deadline.run();
                if (occupiedRooms.contains(room.getId()) || !ExamRoomPolicy.roomMatches(roomNeed, room)
                        || blocks.stream().anyMatch(b -> b.matches(start, end, part.faculty(), room.getId(), List.of())))
                    continue;
                capacityByRoom.merge(room.getId(), room.getCapacity(), Math::max);
            }
            long capacity = capacityByRoom.values().stream().mapToLong(Integer::longValue).sum();
            if (capacity < part.students().size()) {
                LOG.debug("SECTION_CAPACITY_PRUNE subject={} date={} slot={} faculty={} capacity={} needed={}",
                        subject.getSubjectCode(), window.date(), window.slot(), part.faculty(), capacity, part.students().size());
                return CapacityCheck.SEATS;
            }
            if (mcqBound) {
                OptionalInt eligible = optimisticMcqStaffCapacity(subject, requirement, window, occupiedTeachers);
                if (eligible.isPresent()) {
                    // Each room consumes exactly `required` disjoint staff; same department is allowed for MCQ.
                    int maxRooms = eligible.getAsInt() / required;
                    long topCapacity = capacityByRoom.values().stream().sorted(Comparator.reverseOrder())
                            .limit(maxRooms).mapToLong(Integer::longValue).sum();
                    if (topCapacity < part.students().size()) {
                        LOG.debug("SECTION_SINGLE_STAFF_PRUNE subject={} date={} slot={} faculty={} eligible={} capacity={} needed={} required={} reason=MCQ_DISTINCT_STAFF_PER_ROOM",
                                subject.getSubjectCode(), window.date(), window.slot(), part.faculty(),
                                eligible.getAsInt(), topCapacity, part.students().size(), required);
                        return CapacityCheck.STAFF_SINGLE;
                    }
                }
            }
            if (staffBound) {
                Optional<PairCapacity> bound = optimisticPairCapacity(subject, requirement, window, occupiedTeachers);
                if (bound.isPresent()) {
                    PairCapacity pair = bound.get();
                    // Every disjoint pair can cover at most one room. Ignore inter-part contention
                    // and all room-dependent/lecturer-only blocks: this is an upper bound, not a placement.
                    long topCapacity = capacityByRoom.values().stream().sorted(Comparator.reverseOrder())
                            .limit(pair.pairs()).mapToLong(Integer::longValue).sum();
                    if (topCapacity < part.students().size()) {
                        LOG.debug("SECTION_STAFF_PAIR_PRUNE subject={} date={} slot={} faculty={} eligible={} departments={} pairs={} capacity={} needed={} reason=HC07_DISJOINT_PAIRS",
                                subject.getSubjectCode(), window.date(), window.slot(), part.faculty(), pair.eligible(),
                                pair.departments(), pair.pairs(), topCapacity, part.students().size());
                        return CapacityCheck.STAFF_PAIRS;
                    }
                }
            }
        }
        return CapacityCheck.PASS;
    }

    /** MCQ staff: count distinct available teachers without department restrictions.
     * Ignore lecturer/room-dependent blocks here; actual DFS remains authoritative.
     */
    private OptionalInt optimisticMcqStaffCapacity(Subject subject, Hc07DepartmentPolicy.Requirement requirement,
            Window window, Set<Long> occupiedTeachers) {
        Map<Long, Invigilator> distinct = new HashMap<>();
        for (Invigilator i : staff) {
            deadline.run();
            Invigilator previous = distinct.putIfAbsent(i.getId(), i);
            if (previous != null && (!Objects.equals(previous.getDepartmentId(), i.getDepartmentId())
                    || !Objects.equals(previous.getFacultyId(), i.getFacultyId())
                    || !Objects.equals(previous.getMaxDutySlots(), i.getMaxDutySlots()))) {
                LOG.debug("SECTION_SINGLE_STAFF_BOUND_SKIPPED subject={} date={} slot={} reason=CONFLICTING_STAFF_METADATA",
                        subject.getSubjectCode(), window.date(), window.slot());
                return OptionalInt.empty();
            }
        }
        int eligible = 0;
        for (Invigilator i : distinct.values()) {
            deadline.run();
            if (!requirement.matches(i) || !SubjectPolicy.matchesResponsibleFaculty(subject, i)
                    || (i.getMaxDutySlots() > 0 && dutyCounts.getOrDefault(i.getId(), 0) >= i.getMaxDutySlots())
                    || busy.contains(i.getId()+"|"+window.date()+"|"+window.slot())
                    || occupiedTeachers.contains(i.getId())) continue;
            eligible++;
        }
        return OptionalInt.of(eligible);
    }

    private Optional<PairCapacity> optimisticPairCapacity(Subject subject, Hc07DepartmentPolicy.Requirement requirement,
            Window window, Set<Long> occupiedTeachers) {
        // Inspect conflicting metadata before filtering/deduplication. A contradictory active
        // duplicate could otherwise undercount a department and discard a valid DFS branch.
        Map<Long, Invigilator> distinct = new HashMap<>();
        for (Invigilator i : staff) {
            deadline.run();
            Invigilator previous = distinct.putIfAbsent(i.getId(), i);
            if (previous != null && (!Objects.equals(previous.getDepartmentId(), i.getDepartmentId())
                    || !Objects.equals(previous.getFacultyId(), i.getFacultyId())
                    || !Objects.equals(previous.getMaxDutySlots(), i.getMaxDutySlots()))) {
                LOG.debug("SECTION_STAFF_PAIR_BOUND_SKIPPED subject={} date={} slot={} reason=CONFLICTING_STAFF_METADATA",
                        subject.getSubjectCode(), window.date(), window.slot());
                return Optional.empty();
            }
        }
        int eligible = 0, largest = 0;
        Map<Long, Integer> byDepartment = new TreeMap<>();
        for (Invigilator i : distinct.values()) {
            deadline.run();
            if (!requirement.matches(i) || !SubjectPolicy.matchesResponsibleFaculty(subject, i)
                    || (i.getMaxDutySlots() > 0 && dutyCounts.getOrDefault(i.getId(), 0) >= i.getMaxDutySlots())
                    || busy.contains(i.getId()+"|"+window.date()+"|"+window.slot())
                    || occupiedTeachers.contains(i.getId())) continue;
            eligible++;
            largest = Math.max(largest, byDepartment.merge(i.getDepartmentId(), 1, Integer::sum));
        }
        return Optional.of(new PairCapacity(eligible, byDepartment, Math.min(eligible / 2, eligible - largest)));
    }

    /** Upper bound for this child only, after its parent's actual placement. No mutation or
     * assumed allocation of shared resources; the caller retains ordinary DFS rollback.
     */
    private boolean insufficientResidualCapacity(Subject subject, Hc07DepartmentPolicy.Requirement requirement,
            Part part, int remaining, List<Room> preferredRooms, Window slot,
            LocalDateTime start, LocalDateTime end, Set<Long> occupiedRooms, Set<Long> occupiedTeachers) {
        var bound = optimisticPairCapacity(subject, requirement, slot, occupiedTeachers);
        if (bound.isEmpty()) return false; // conflicting metadata: leave actual eligibility to DFS
        var pair = bound.get();
        var roomNeed = ExamRoomPolicy.roomNeed(subject);
        Map<Long, Integer> capacityByRoom = new HashMap<>();
        for (Room room : preferredRooms) {
            deadline.run();
            if (occupiedRooms.contains(room.getId()) || !ExamRoomPolicy.roomMatches(roomNeed, room)
                    || blocks.stream().anyMatch(b -> b.matches(start, end, part.faculty(), room.getId(), List.of())))
                continue;
            capacityByRoom.merge(room.getId(), room.getCapacity(), Math::max);
        }
        long capacity = capacityByRoom.values().stream().sorted(Comparator.reverseOrder())
                .limit(pair.pairs()).mapToLong(Integer::longValue).sum();
        if (capacity >= remaining) return false;
        residualPruned++;
        LOG.debug("SECTION_RESIDUAL_PRUNE subject={} date={} slot={} faculty={} eligible={} departments={} pairs={} capacity={} remaining={} explored={} reason=HC07_RESIDUAL_CAPACITY",
                subject.getSubjectCode(), slot.date(), slot.slot(), part.faculty(), pair.eligible(),
                pair.departments(), pair.pairs(), capacity, remaining, explored);
        return true;
    }

    /** The MCQ staff bound is also necessary in a fixed-window child after real placements. */
    private boolean insufficientMcqResidualCapacity(Subject subject, Hc07DepartmentPolicy.Requirement requirement,
            Part part, int remaining, List<Room> preferredRooms, Window slot,
             LocalDateTime start, LocalDateTime end, Set<Long> occupiedRooms, Set<Long> occupiedTeachers, int required) {
        OptionalInt bound = optimisticMcqStaffCapacity(subject, requirement, slot, occupiedTeachers);
        if (bound.isEmpty()) return false;
        var roomNeed = ExamRoomPolicy.roomNeed(subject);
        Map<Long, Integer> capacityByRoom = new HashMap<>();
        for (Room room : preferredRooms) {
            deadline.run();
            if (occupiedRooms.contains(room.getId()) || !ExamRoomPolicy.roomMatches(roomNeed, room)
                    || blocks.stream().anyMatch(b -> b.matches(start, end, part.faculty(), room.getId(), List.of())))
                continue;
            capacityByRoom.merge(room.getId(), room.getCapacity(), Math::max);
        }
        long capacity = capacityByRoom.values().stream().sorted(Comparator.reverseOrder())
                .limit(bound.getAsInt() / required).mapToLong(Integer::longValue).sum();
        if (capacity >= remaining) return false;
        residualPruned++;
        LOG.debug("SECTION_SINGLE_RESIDUAL_PRUNE subject={} date={} slot={} faculty={} eligible={} capacity={} remaining={} explored={} required={} reason=MCQ_DISTINCT_STAFF_PER_ROOM",
                subject.getSubjectCode(), slot.date(), slot.slot(), part.faculty(), bound.getAsInt(),
                capacity, remaining, explored, required);
        return true;
    }

    private boolean place(ExamSchedule draft, Subject subject, Hc07DepartmentPolicy.Requirement requirement,
            List<Part> parts, List<Room> preferredRooms, int index, int offset, Window fixed, boolean practical, int depth,
            int required, boolean mcqBound) {
        deadline.run();
        // Prevent stack/resource exhaustion: this is explicitly a bounded heuristic search.
        if (depth > 400 || ++explored > MAX_EXPLORED) return false;
        if (index == parts.size()) return true;
        Part part = parts.get(index);
        if (offset == part.students().size()) return place(draft, subject, requirement, parts, preferredRooms, index+1, 0, fixed, practical, depth+1, required, mcqBound);
        int duration = subject.getDefaultDuration();
        if (!com.ess.common.util.ExamDurationPolicy.allowed(duration)) return false;
        var roomNeed = ExamRoomPolicy.roomNeed(subject);
        for (Window slot : fixed == null ? windows : List.of(fixed)) {
            deadline.run();
            if (explored >= MAX_EXPLORED) return false;
            if (!com.ess.common.util.ExamDurationPolicy.allowed(slot.minutes()) || slot.minutes() < duration || slot.start() == null) continue;
            LocalDateTime start = slot.begin(), end = slot.end(duration);
            // Exact same half-open occupancy test, unioned once per window.
            Set<Long> occupiedRooms = new HashSet<>(), occupiedTeachers = new HashSet<>();
            Set<String> occupiedStudents = new HashSet<>();
            for (Occupancy o : reserved) if (o.overlaps(start,end)) {
                occupiedRooms.add(o.room()); occupiedTeachers.addAll(o.teachers()); occupiedStudents.addAll(o.students());
            }
            if (!practical && fixed != null && !placed.isEmpty()
                    && requirement.rule() == Hc07DepartmentPolicy.Rule.DIFFERENT_DEPARTMENTS
                    && required == 2
                    && insufficientResidualCapacity(subject, requirement, part, part.students().size()-offset,
                            preferredRooms, slot, start, end, occupiedRooms, occupiedTeachers)) return false;
            if (!practical && fixed != null && !placed.isEmpty() && mcqBound
                    && insufficientMcqResidualCapacity(subject, requirement, part, part.students().size()-offset,
                            preferredRooms, slot, start, end, occupiedRooms, occupiedTeachers, required)) return false;
            for (Room room : preferredRooms) {
                deadline.run();
                if (occupiedRooms.contains(room.getId()) || !ExamRoomPolicy.roomMatches(roomNeed, room)) continue;
                int take = Math.min(room.getCapacity(), part.students().size()-offset);
                List<Student> roster = part.students().subList(offset, offset+take);
                Set<String> studentIds = new HashSet<>();
                roster.forEach(s -> studentIds.add(SectionDemandCompiler.norm(s.getStudentCode())));
                if (!Collections.disjoint(studentIds,occupiedStudents)
                        || blocks.stream().anyMatch(b -> b.matches(start,end,part.faculty(),room.getId(),List.of()))) continue;
                for (Team team : teams(subject, requirement, part, slot, start, end, room.getId(), occupiedTeachers, required)) {
                    Set<Long> teacherIds = new HashSet<>();
                    team.staff().forEach(i -> teacherIds.add(i.getId()));
                    if (!Collections.disjoint(teacherIds,occupiedTeachers)) continue;
                    if (blocks.stream().anyMatch(b -> b.matches(start,end,part.faculty(),room.getId(),teacherIds))) continue;
                    var occurrence = new Occupancy(start,end,room.getId(),teacherIds,studentIds);
                    ExamSession session = session(draft, subject, part, slot, duration, room, roster, team, requirement);
                    reserved.add(occurrence); placed.add(new Chosen(session,occurrence));
                    teacherIds.forEach(id -> dutyCounts.merge(id,1,Integer::sum));
                    if (place(draft,subject,requirement,parts,preferredRooms,index,offset+take,fixed,practical,depth+1,required,mcqBound)) return true;
                    teacherIds.forEach(id -> dutyCounts.compute(id,(k,v)->v-1));
                    reserved.removeLast(); placed.removeLast();
                    backtracks++;
                    if (explored >= MAX_EXPLORED) return false;
                }
            }
        }
        return false;
    }

    private List<Team> teams(Subject subject, Hc07DepartmentPolicy.Requirement requirement, Part part,
            Window slot, LocalDateTime start, LocalDateTime end, Long room, Set<Long> occupiedTeachers, int needed) {
        List<Invigilator> eligible = staff.stream().filter(requirement::matches)
                .filter(i -> SubjectPolicy.matchesResponsibleFaculty(subject,i))
                .filter(i -> i.getMaxDutySlots()<=0 || dutyCounts.getOrDefault(i.getId(),0)<i.getMaxDutySlots())
                .filter(i -> !busy.contains(i.getId()+"|"+slot.date()+"|"+slot.slot()))
                .filter(i -> !occupiedTeachers.contains(i.getId()))
                .filter(i -> blocks.stream().noneMatch(b -> b.matches(start,end,part.faculty(),room,List.of(i.getId()))))
                .sorted(Comparator.comparingInt((Invigilator i)->dutyCounts.getOrDefault(i.getId(),0))
                        .thenComparing(Invigilator::getId)).toList();
        if (needed==1) return eligible.stream().map(i -> new Team(List.of(i),null,0)).toList();
        var teams = new ArrayList<Team>();
        for (int a=0;a<eligible.size();a++) for(int b=a+1;b<eligible.size();b++) {
            deadline.run();
            var first=eligible.get(a); var second=eligible.get(b);
            if (Objects.equals(first.getId(),second.getId()) || !requirement.matchesPair(first,second)
                    || !SubjectPolicy.matchesPairFaculty(subject,first,second)) continue;
            if (part.section()==null) { teams.add(new Team(List.of(first,second),null,0)); continue; }
            boolean direct1=part.section().teacherIds().contains(first.getId());
            boolean direct2=part.section().teacherIds().contains(second.getId());
            if (!direct1&&!direct2) continue;
            var anchor=direct1?first:second; var peer=direct1?second:first;
            // Soft preference only; retain fallback candidates for backtracking.
            int preference=part.courseTeachers().contains(peer.getId())?0:1;
            teams.add(new Team(List.of(anchor,peer),anchor.getId(),preference));
        }
        teams.sort(Comparator.comparingInt(Team::preference));
        return teams;
    }

    private ExamSession session(ExamSchedule draft, Subject subject, Part part, Window slot, int duration,
            Room room,List<Student> roster,Team team,Hc07DepartmentPolicy.Requirement requirement) {
        var section=part.section();
        var session=ExamSession.builder().examSchedule(draft).subject(subject).room(room)
                .examDate(slot.date()).timeSlot(slot.slot()).durationMinutes(duration)
                .organizingFacultyIdSnapshot(part.faculty())
                .courseSectionId(section==null?null:section.id())
                .directTeacherIdSnapshot(team.direct())
                .responsibleDepartmentIdSnapshot(section==null?null:requirement.departmentId())
                .teachingRevisionSnapshot(section==null?null:section.teachingRevision())
                .status("SCHEDULED").invigilators(new ArrayList<>(team.staff())).build();
        for (Student s:roster) session.getRegistrations().add(StudentRegistration.builder().examSession(session)
                .mssv(s.getStudentCode()).fullName(s.getFullName()).dateOfBirth(s.getDateOfBirth())
                .classGroup(s.getClassName()!=null?s.getClassName():"N/A").major(s.getFaculty()).faculty(s.getFaculty()).build());
        return session;
    }
}
