package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.student.entity.Student;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

/** Stages a complete same-day consecutive lab cohort before anything is committed by the Solver. */
final class LabSplitPlanner {
    private static final int MAX_WINDOW_SLOTS = 4;

    private LabSplitPlanner() {}

    record AvailableSlot(int slot, List<Room> rooms) {}
    record Placement(int slot, Room room, List<Invigilator> invigilators, List<Student> students) {}

    @FunctionalInterface
    interface CandidateRoster {
        List<Invigilator> available(int slot, List<Long> usedInSlot, Map<Long, Integer> dutyCounts);
    }

    static List<Placement> plan(List<AvailableSlot> slots, List<Student> students, int proctorsPerRoom,
            BiPredicate<Student, Integer> canAttend, CandidateRoster roster,
            BiPredicate<Invigilator, Invigilator> compatiblePair, Map<Long, Integer> existingDuties,
            Runnable checkDeadline) {
        if (proctorsPerRoom != 1 && proctorsPerRoom != ExamStaffingPolicy.DEFAULT_PROCTORS) {
            throw new IllegalArgumentException("Invalid required number of invigilators: " + proctorsPerRoom);
        }
        if (slots.size() < 2 || slots.size() > MAX_WINDOW_SLOTS || students.size() < slots.size()) {
            return List.of();
        }
        var masks = new int[students.size()];
        for (int i = 0; i < students.size(); i++) {
            if ((i & 63) == 0) checkDeadline.run();
            for (int s = 0; s < slots.size(); s++) {
                if (canAttend.test(students.get(i), slots.get(s).slot())) masks[i] |= 1 << s;
            }
            if (masks[i] == 0) return List.of();
        }
        var search = new LayoutSearch(slots, students, masks, roster, compatiblePair,
                proctorsPerRoom, existingDuties, checkDeadline);
        return search.tryNextSlot(0, 0);
    }

    private record StaffedRoom(Room room, List<Invigilator> invigilators) {}

    // A room does not constrain which eligible staffing team it receives. Enumerate
    // each disjoint set of teams once per slot, regardless of their room order.
    private record TeamKey(long first, long second) {
        static TeamKey of(Invigilator a, Invigilator b) {
            return new TeamKey(Math.min(a.getId(), b.getId()), Math.max(a.getId(), b.getId()));
        }

        boolean after(TeamKey prior) {
            return prior == null || first > prior.first || (first == prior.first && second > prior.second);
        }
    }

    private static final class LayoutSearch {
        private final List<AvailableSlot> slots;
        private final List<Student> students;
        private final int[] masks;
        private final CandidateRoster roster;
        private final BiPredicate<Invigilator, Invigilator> compatiblePair;
        private final int proctorsPerRoom;
        private final Map<Long, Integer> duties;
        private final Runnable checkDeadline;
        private final List<List<StaffedRoom>> layout = new ArrayList<>();

        LayoutSearch(List<AvailableSlot> slots, List<Student> students, int[] masks,
                CandidateRoster roster, BiPredicate<Invigilator, Invigilator> compatiblePair,
                int proctorsPerRoom, Map<Long, Integer> existingDuties, Runnable checkDeadline) {
            this.slots = slots;
            this.students = students;
            this.masks = masks;
            this.roster = roster;
            this.compatiblePair = compatiblePair;
            this.proctorsPerRoom = proctorsPerRoom;
            this.duties = new HashMap<>(existingDuties);
            this.checkDeadline = checkDeadline;
        }

        List<Placement> tryNextSlot(int offset, long stagedSeats) {
            // Budget exhaustion must propagate to the existing FAILED/timeout path; it is
            // not evidence that this cohort is infeasible.
            checkDeadline.run();
            if (stagedSeats + remainingSeatUpperBound(offset) < students.size()) {
                return List.of();
            }
            if (offset == slots.size()) {
                return placeStudents();
            }

            var staffedRooms = new ArrayList<StaffedRoom>();
            layout.add(staffedRooms);
            var result = tryRoomPrefix(offset, stagedSeats, 0, staffedRooms, new ArrayList<>(), null);
            layout.removeLast();
            return result;
        }

        private List<Placement> tryRoomPrefix(int offset, long stagedSeats, long seatsThisSlot,
                List<StaffedRoom> staffedRooms, List<Long> usedInSlot, TeamKey lastTeam) {
            checkDeadline.run();
            if (!staffedRooms.isEmpty()) {
                var nextSlot = tryNextSlot(offset + 1, stagedSeats + seatsThisSlot);
                if (!nextSlot.isEmpty()) return nextSlot;
            }
            var option = slots.get(offset);
            int roomIndex = staffedRooms.size();
            if (roomIndex >= option.rooms().size()) return List.of();

            var candidates = roster.available(option.slot(), usedInSlot, duties);
            if (candidates.size() < proctorsPerRoom) return List.of();
            long capacity = stagedSeats + seatsThisSlot + availableRoomSeats(option, roomIndex, candidates)
                    + remainingSeatUpperBound(offset + 1);
            if (capacity < students.size()) return List.of();

            Room room = option.rooms().get(roomIndex);
            for (int i = 0; i < candidates.size(); i++) {
                checkDeadline.run();
                Invigilator first = candidates.get(i);
                if (proctorsPerRoom == 1) {
                    TeamKey key = TeamKey.of(first, first);
                    if (key.after(lastTeam)) {
                        var result = tryTeam(offset, stagedSeats, seatsThisSlot, staffedRooms, usedInSlot,
                                room, key, List.of(first));
                        if (!result.isEmpty()) return result;
                    }
                    continue;
                }
                for (int j = i + 1; j < candidates.size(); j++) {
                    if ((j & 63) == 0) checkDeadline.run();
                    Invigilator second = candidates.get(j);
                    TeamKey key = TeamKey.of(first, second);
                    if (!key.after(lastTeam) || !compatiblePair.test(first, second)) continue;

                    var result = tryTeam(offset, stagedSeats, seatsThisSlot, staffedRooms, usedInSlot,
                            room, key, List.of(first, second));
                    if (!result.isEmpty()) return result;
                }
            }
            return List.of();
        }

        private List<Placement> tryTeam(int offset, long stagedSeats, long seatsThisSlot,
                List<StaffedRoom> staffedRooms, List<Long> usedInSlot,
                Room room, TeamKey key, List<Invigilator> team) {
            for (Invigilator invigilator : team) book(invigilator.getId(), usedInSlot);
            staffedRooms.add(new StaffedRoom(room, team));
            var result = tryRoomPrefix(offset, stagedSeats, seatsThisSlot + room.getCapacity(),
                    staffedRooms, usedInSlot, key);
            staffedRooms.removeLast();
            for (Invigilator invigilator : team.reversed()) undo(invigilator.getId(), usedInSlot);
            return result;
        }

        private long remainingSeatUpperBound(int offset) {
            long result = 0;
            for (int s = offset; s < slots.size(); s++) {
                var slot = slots.get(s);
                result += availableRoomSeats(slot, 0, roster.available(slot.slot(), List.of(), duties));
            }
            return result;
        }

        private long availableRoomSeats(AvailableSlot slot, int from, List<Invigilator> eligible) {
            // Across future slots allow reusing proctors optimistically; quotas
            // and pair compatibility can only reduce this upper bound.
            long distinct = eligible.stream().map(Invigilator::getId).distinct().count();
            int count = (int) Math.min(slot.rooms().size() - from, distinct / proctorsPerRoom);
            long seats = 0;
            for (int i = from; i < from + count; i++) {
                seats += slot.rooms().get(i).getCapacity();
            }
            return seats;
        }

        private void book(Long id, List<Long> usedInSlot) {
            usedInSlot.add(id);
            duties.merge(id, 1, Integer::sum);
        }

        private void undo(Long id, List<Long> usedInSlot) {
            usedInSlot.removeLast();
            duties.computeIfPresent(id, (ignored, count) -> count == 1 ? null : count - 1);
        }

        private List<Placement> placeStudents() {
            int[] capacity = layout.stream()
                    .mapToInt(rooms -> (int) Math.min(students.size(),
                            rooms.stream().mapToLong(r -> r.room().getCapacity()).sum()))
                    .toArray();
            var grouped = new StudentPartition(masks, capacity, checkDeadline).match();
            if (grouped.isEmpty()) return List.of();
            List<Placement> out = new ArrayList<>();
            for (int i = 0; i < slots.size(); i++) {
                List<Integer> cohort = grouped.get(i);
                int offset = 0;
                for (StaffedRoom room : layout.get(i)) {
                    int end = offset + Math.min(room.room().getCapacity(), cohort.size() - offset);
                    var participants = cohort.subList(offset, end).stream().map(students::get).toList();
                    out.add(new Placement(slots.get(i).slot(), room.room(), room.invigilators(), participants));
                    if (end == cohort.size()) break;
                    offset = end;
                }
            }
            return out;
        }
    }

    /** Bipartite matching of actual student identities to capacitated slot buckets. */
    private static final class StudentPartition {
        private final int[] masks;
        private final int[] capacity;
        private final int[] representative;
        private final int[] representedSlot;
        private final List<List<Integer>> cohorts = new ArrayList<>();
        private final Runnable checkDeadline;

        StudentPartition(int[] masks, int[] capacity, Runnable checkDeadline) {
            this.checkDeadline = checkDeadline;
            this.masks = masks;
            this.capacity = capacity;
            this.representative = new int[capacity.length];
            this.representedSlot = new int[masks.length];
            Arrays.fill(representedSlot, -1);
        }

        List<List<Integer>> match() {
            // Seed one distinct student in each slot so a successful layout has no empty/gapped shift.
            for (int s = 0; s < capacity.length; s++) {
                checkDeadline.run();
                if (!seed(s, new boolean[masks.length])) return List.of();
            }
            for (int student : representative) {
                cohorts.add(new ArrayList<>(List.of(student)));
            }
            for (int i = 0; i < masks.length; i++) {
                if ((i & 63) == 0) checkDeadline.run();
                if (representedSlot[i] < 0 && !assign(i, new boolean[capacity.length])) return List.of();
            }
            cohorts.forEach(cohort -> cohort.sort(Integer::compareTo));
            return cohorts;
        }

        private boolean seed(int slot, boolean[] seen) {
            for (int student = 0; student < masks.length; student++) {
                if (seen[student] || !canAttend(student, slot)) continue;
                seen[student] = true;
                int previous = representedSlot[student];
                if (previous == -1 || seed(previous, seen)) {
                    representative[slot] = student;
                    representedSlot[student] = slot;
                    return true;
                }
            }
            return false;
        }

        private boolean assign(int student, boolean[] seen) {
            for (int slot = 0; slot < capacity.length; slot++) {
                if (seen[slot] || !canAttend(student, slot)) continue;
                seen[slot] = true;
                var group = cohorts.get(slot);
                if (group.size() < capacity[slot]) {
                    group.add(student);
                    return true;
                }
                for (int i = 0; i < group.size(); i++) {
                    if (assign(group.get(i), seen)) {
                        group.set(i, student);
                        return true;
                    }
                }
            }
            return false;
        }

        private boolean canAttend(int student, int slot) {
            return (masks[student] & (1 << slot)) != 0;
        }
    }
}
