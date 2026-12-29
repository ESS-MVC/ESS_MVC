package com.ess.modules.solver.validator;

import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.ExamRoomPolicy;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.schedule.dto.DragPeerRegistrationRow;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;

/**
 * Bộ kiểm tra đầy đủ 9 Ràng buộc Cứng (HC-01 đến HC-09) cho Hệ thống Lập lịch thi ESS.
 * - ESS-33 / ESS-173: HC-01 (SV không trùng ca), HC-02 (Phòng không trùng môn), HC-03 (Sức chứa phòng).
 * - ESS-61 / ESS-177: HC-04 (Đúng định mức 1/2 GT), HC-05 (GV 1 phòng/ca, lịch bận, max_duty_slots),
 *                     HC-06 (Khoa phụ trách), HC-07 (Khác Bộ môn cho Tự luận, đúng Bộ môn V32 cho Thực hành/Vấn đáp),
 *                     HC-08 (Phòng chuyên dụng LAB), HC-09 (Khung ca 1..4 hợp lệ).
 * - ESS-62 / ESS-209: Kiểm tra xung đột thời gian thực khi Kéo - Thả.
 */
@Component
public class HardConstraintValidator {

    public static final int MIN_TIME_SLOT = 1;
    public static final int MAX_TIME_SLOT = 4;

    private ConstraintConfigService constraintConfigService;
    private Hc07DepartmentPolicy hc07 = new Hc07DepartmentPolicy();

    @Autowired
    public void setHc07DepartmentPolicy(Hc07DepartmentPolicy hc07) {
        this.hc07 = hc07;
    }

    public Map<Subject, Hc07DepartmentPolicy.Requirement> resolveHc07Requirements(List<Subject> subjects) {
        return hc07.resolveAll(subjects);
    }

    public static Conflict missingHc07Data(Subject subject, Long sessionId, Hc07DepartmentPolicy.Requirement requirement) {
        return Conflict.builder()
                .conflictType(Hc07DepartmentPolicy.UNRESOLVED).sessionId1(sessionId)
                .description(requirement.unresolvedMessage(subject))
                .isHardConstraint(true).build();
    }

    public static Conflict unspecifiedExamFormat(Subject subject, Long sessionId) {
        return Conflict.builder().conflictType(ExamStaffingPolicy.UNSPECIFIED_FORMAT).sessionId1(sessionId)
                .description(ExamStaffingPolicy.unspecifiedFormatMessage(subject)).isHardConstraint(true).build();
    }

    @Autowired(required = false)
    public void setConstraintConfigService(ConstraintConfigService constraintConfigService) {
        this.constraintConfigService = constraintConfigService;
    }

    private Map<String, Boolean> loadHardRuleFlags() {
        Map<String, Boolean> flags = new HashMap<>();
        if (constraintConfigService == null) {
            return flags;
        }
        try {
            for (var dto : constraintConfigService.getHardConstraints()) {
                if (dto.getConstraintCode() != null) {
                    flags.put(dto.getConstraintCode().toUpperCase(Locale.ROOT), dto.isEnabled());
                }
            }
        } catch (Exception ignored) {
            // Default all rules enabled
        }
        return flags;
    }

    private boolean isRuleEnabled(Map<String, Boolean> flags, String code) {
        return flags == null || flags.getOrDefault(code.toUpperCase(Locale.ROOT), true);
    }

    public List<Conflict> validateHardConstraints(List<ExamSession> sessions, List<BusyTimeDTO> busyTimes) {
        return validateAll9HardConstraints(sessions, busyTimes, false);
    }

    public List<Conflict> validateAll9HardConstraints(
            List<ExamSession> sessions,
            List<BusyTimeDTO> busyTimes,
            boolean strictInvigilatorCount
    ) {
        if (sessions == null || sessions.isEmpty()) {
            return new ArrayList<>();
        }
        return validateWithRuleFlags(sessions, busyTimes, strictInvigilatorCount, loadHardRuleFlags(), Map.of(), null);
    }

    private List<Conflict> validateWithRuleFlags(List<ExamSession> sessions, List<BusyTimeDTO> busyTimes,
            boolean strictInvigilatorCount, Map<String, Boolean> ruleFlags,
            Map<Long, List<DragPeerRegistrationRow>> projectedPeers,
            Function<Set<Long>, Map<Long, String>> conflictNames) {
        List<Conflict> conflicts = new ArrayList<>();

        // HC-09: Khung ca thi & ngày thi hợp lệ
        if (isRuleEnabled(ruleFlags, "HC-09")) {
            checkValidTimeSlots(sessions, conflicts);
        }

        // HC-02 & HC-03: Phòng thi không trùng & không vượt sức chứa
        if (isRuleEnabled(ruleFlags, "HC-02") || isRuleEnabled(ruleFlags, "HC-03")) {
            checkRoomCapacityAndDuplicates(sessions, conflicts, ruleFlags, projectedPeers);
        }

        // HC-01: 1 sinh viên không thi 2 môn trong cùng ca thi
        if (isRuleEnabled(ruleFlags, "HC-01")) {
            checkStudentConflicts(sessions, conflicts, projectedPeers, conflictNames);
        }

        // HC-04, HC-05, HC-06, HC-07: Giám thị (định mức theo môn, trùng ca, lịch bận, max_duty_slots, Khoa/Bộ môn)
        checkInvigilatorConflicts(sessions, busyTimes, strictInvigilatorCount, conflicts, ruleFlags);

        // HC-08: Phòng chuyên dụng (LAB / COMPUTER_ROOM)
        if (isRuleEnabled(ruleFlags, "HC-08")) {
            checkSpecialRoomRequirements(sessions, conflicts);
        }

        return conflicts;
    }

    private void checkValidTimeSlots(List<ExamSession> sessions, List<Conflict> conflicts) {
        for (ExamSession session : sessions) {
            boolean v2 = session.getExamSchedule() != null && session.getExamSchedule().getPolicyVersion() >= 2;
            int actual = session.getDurationMinutes();
            if ((session.getSubject() != null && !com.ess.common.util.ExamDurationPolicy.allowed(session.getSubject().getDefaultDuration()))
                    || ((v2 || actual > 0) && !com.ess.common.util.ExamDurationPolicy.allowed(actual))
                    || (v2 && (session.getSubject() == null || session.getSubject().getDefaultDuration() != actual))) {
                conflicts.add(Conflict.builder().conflictType("HC09_INVALID_TIME_SLOT")
                        .sessionId1(session.getId()).description("[HC-09] " + com.ess.common.util.ExamDurationPolicy.ERROR
                                + " Thời lượng ca phải khớp môn thi.").isHardConstraint(true).build());
            }
            if (session.getExamDate() == null
                    || session.getTimeSlot() < MIN_TIME_SLOT
                    || session.getTimeSlot() > MAX_TIME_SLOT) {
                conflicts.add(Conflict.builder()
                        .conflictType("HC09_INVALID_TIME_SLOT")
                        .sessionId1(session.getId())
                        .description("[HC-09] Ca thi không hợp lệ (ngày=" + session.getExamDate()
                                + ", ca=" + session.getTimeSlot() + "; phải nằm trong ca 1..4)")
                        .isHardConstraint(true)
                        .build());
            }
        }
    }

    private void checkRoomCapacityAndDuplicates(
            List<ExamSession> sessions,
            List<Conflict> conflicts,
            Map<String, Boolean> ruleFlags,
            Map<Long, List<DragPeerRegistrationRow>> projectedPeers
    ) {
        Map<String, ExamSession> roomSlotMap = new HashMap<>();
        boolean hc02 = isRuleEnabled(ruleFlags, "HC-02");
        boolean hc03 = isRuleEnabled(ruleFlags, "HC-03");

        for (ExamSession session : sessions) {
            if (session.getRoom() == null || session.getExamDate() == null) continue;

            String key = session.getExamDate() + "_Slot" + session.getTimeSlot() + "_Room" + session.getRoom().getId();
            if (hc02) {
                if (roomSlotMap.containsKey(key)) {
                    ExamSession existing = roomSlotMap.get(key);
                    conflicts.add(Conflict.builder()
                            .conflictType("ROOM_DUPLICATE")
                            .sessionId1(existing.getId())
                            .sessionId2(session.getId())
                            .description("[HC-02] Phòng thi " + session.getRoom().getRoomCode()
                                    + " bị xếp trùng 2 môn trong cùng ca " + session.getTimeSlot()
                                    + " ngày " + session.getExamDate())
                            .isHardConstraint(true)
                            .build());
                } else {
                    roomSlotMap.put(key, session);
                }
            }

            if (hc03) {
                List<DragPeerRegistrationRow> roster = projectedPeers.isEmpty() || session.getId() == null ? null : projectedPeers.get(session.getId());
                int studentCount = roster != null ? roster.size()
                        : session.getRegistrations() != null ? session.getRegistrations().size() : 0;
                if (studentCount > session.getRoom().getCapacity()) {
                    conflicts.add(Conflict.builder()
                            .conflictType("ROOM_CAPACITY_OVERFLOW")
                            .sessionId1(session.getId())
                            .description("[HC-03] Phòng " + session.getRoom().getRoomCode()
                                    + " bị quá tải sức chứa (" + studentCount + "/" + session.getRoom().getCapacity() + " thí sinh)")
                            .isHardConstraint(true)
                            .build());
                }
            }
        }
    }

    private void checkStudentConflicts(List<ExamSession> sessions, List<Conflict> conflicts,
            Map<Long, List<DragPeerRegistrationRow>> projectedPeers,
            Function<Set<Long>, Map<Long, String>> conflictNames) {
        record StudentSlot(LocalDate date, int slot) {}
        record StudentCollision(ExamSession existing, ExamSession current, Long registrationId, String mssv, String fullName) {}
        Map<StudentSlot, Map<String, ExamSession>> studentsBySlot = new HashMap<>();
        List<StudentCollision> collisions = new ArrayList<>();

        for (ExamSession session : sessions) {
            List<DragPeerRegistrationRow> roster = projectedPeers.isEmpty() || session.getId() == null ? null : projectedPeers.get(session.getId());
            if (session.getExamDate() == null || (roster == null && session.getRegistrations() == null)) continue;
            Map<String, ExamSession> studentSlotMap = studentsBySlot.computeIfAbsent(
                    new StudentSlot(session.getExamDate(), session.getTimeSlot()), ignored -> new HashMap<>());
            if (roster != null) {
                for (DragPeerRegistrationRow row : roster) {
                    if (row.mssv() == null) continue;
                    ExamSession existing = studentSlotMap.putIfAbsent(row.mssv(), session);
                    if (existing != null) {
                        collisions.add(new StudentCollision(existing, session, row.registrationId(), row.mssv(), null));
                    }
                }
            } else {
                for (StudentRegistration reg : session.getRegistrations()) {
                    if (reg.getMssv() == null) continue;
                    ExamSession existing = studentSlotMap.putIfAbsent(reg.getMssv(), session);
                    if (existing != null) {
                        collisions.add(new StudentCollision(existing, session, reg.getId(), reg.getMssv(), reg.getFullName()));
                    }
                }
            }
        }

        // Full names are not a feasibility input. The locked drag path can defer those fields
        // and fetch only missing names for actual collisions, retaining exact ordered messages.
        Map<Long, String> names = Map.of();
        if (conflictNames != null && !collisions.isEmpty()) {
            Set<Long> missing = new LinkedHashSet<>();
            for (StudentCollision collision : collisions) {
                if (collision.fullName() == null && collision.registrationId() != null) {
                    missing.add(collision.registrationId());
                }
            }
            if (!missing.isEmpty()) {
                names = conflictNames.apply(missing);
            }
        }
        for (StudentCollision collision : collisions) {
            ExamSession existing = collision.existing();
            ExamSession current = collision.current();
            String fullName = collision.fullName();
            if (fullName == null && collision.registrationId() != null) {
                fullName = names.get(collision.registrationId());
            }
            conflicts.add(Conflict.builder()
                .conflictType("STUDENT_TIME_CONFLICT")
                .sessionId1(existing.getId())
                .sessionId2(current.getId())
                .description("[HC-01] Sinh viên MSSV: " + collision.mssv() + " (" + fullName
                        + ") bị trùng lịch thi ở cả 2 môn trong cùng ca " + current.getTimeSlot()
                        + " ngày " + current.getExamDate())
                .isHardConstraint(true)
                .build());
        }
    }

    private void checkInvigilatorConflicts(
            List<ExamSession> sessions,
            List<BusyTimeDTO> busyTimes,
            boolean strictInvigilatorCount,
            List<Conflict> conflicts,
            Map<String, Boolean> ruleFlags
    ) {
        boolean hc04Enabled = isRuleEnabled(ruleFlags, "HC-04");
        boolean hc05Enabled = isRuleEnabled(ruleFlags, "HC-05");
        Map<String, ExamSession> invigilatorSlotMap = new HashMap<>();
        Map<Long, Integer> invigilatorDutyCounts = new HashMap<>();

        Set<String> busySet = new HashSet<>();
        if (busyTimes != null) {
            for (BusyTimeDTO b : busyTimes) {
                if (b.getTeacherId() != null && b.getBusyDate() != null) {
                    busySet.add(b.getTeacherId() + "_" + b.getBusyDate() + "_Slot" + b.getBusySlot());
                }
            }
        }

        for (ExamSession session : sessions) {
            List<Invigilator> invigilators = session.getInvigilators() != null
                    ? session.getInvigilators()
                    : Collections.emptyList();

            Subject subject = session.getSubject();
            int requiredProctors = ExamStaffingPolicy.requiredForSession(session);
            // HC-04: Đủ đúng số giám thị khác nhau theo hình thức thi và loại môn.
            long distinctTeachers = invigilators.stream()
                    .filter(Objects::nonNull).map(Invigilator::getId).filter(Objects::nonNull).distinct().count();
            if (strictInvigilatorCount && ExamStaffingPolicy.hasUnspecifiedFormat(subject)) {
                conflicts.add(unspecifiedExamFormat(subject, session.getId()));
            } else if (hc04Enabled && strictInvigilatorCount
                    && (invigilators.size() != requiredProctors || distinctTeachers != requiredProctors)) {
                conflicts.add(Conflict.builder()
                        .conflictType("HC04_INVIGILATOR_COUNT")
                        .sessionId1(session.getId())
                        .description("[HC-04] Ca thi cần đúng " + requiredProctors
                                + " giám thị khác nhau, hiện có " + distinctTeachers + ".")
                        .isHardConstraint(true)
                        .build());
            }

            if (session.getExamDate() == null) continue;

            if (hc05Enabled) {
                for (Invigilator inv : invigilators) {
                    if (inv == null || inv.getId() == null) continue;

                    // HC-05a: Không trùng 2 phòng cùng 1 ca
                    String key = session.getExamDate() + "_Slot" + session.getTimeSlot() + "_Inv_" + inv.getId();
                    if (invigilatorSlotMap.containsKey(key)) {
                        ExamSession existing = invigilatorSlotMap.get(key);
                        conflicts.add(Conflict.builder()
                                .conflictType("INVIGILATOR_DUPLICATE")
                                .sessionId1(existing.getId())
                                .sessionId2(session.getId())
                                .description("[HC-05] Cán bộ coi thi " + inv.getFullName()
                                        + " bị xếp trùng 2 phòng khác nhau trong ca " + session.getTimeSlot()
                                        + " ngày " + session.getExamDate())
                                .isHardConstraint(true)
                                .build());
                    } else {
                        invigilatorSlotMap.put(key, session);
                    }

                    // HC-05b: Không trùng ca bận đã khai báo
                    String busyKey = inv.getId() + "_" + session.getExamDate() + "_Slot" + session.getTimeSlot();
                    if (busySet.contains(busyKey)) {
                        conflicts.add(Conflict.builder()
                                .conflictType("INVIGILATOR_BUSY_TIME")
                                .sessionId1(session.getId())
                                .description("[HC-05] Cán bộ coi thi " + inv.getFullName()
                                        + " bị xếp vào ca bận đã khai báo (ngày " + session.getExamDate()
                                        + ", ca " + session.getTimeSlot() + ")")
                                .isHardConstraint(true)
                                .build());
                    }

                    // HC-05c: Không vượt quá định mức max_duty_slots
                    int count = invigilatorDutyCounts.merge(inv.getId(), 1, Integer::sum);
                    if (inv.getMaxDutySlots() > 0 && count > inv.getMaxDutySlots()) {
                        conflicts.add(Conflict.builder()
                                .conflictType("HC05_INVIGILATOR_QUOTA_EXCEEDED")
                                .sessionId1(session.getId())
                                .description("[HC-05] Giảng viên " + inv.getFullName()
                                        + " vượt quá định mức ca coi thi (" + count + "/" + inv.getMaxDutySlots() + ").")
                                .isHardConstraint(true)
                                .build());
                    }
                }
            }

            // The active HC-07 policy is shared with Solver and withdrawal approval.
            var requirement = hc07.resolve(subject);
            if (requirement.unresolved()) {
                conflicts.add(missingHc07Data(subject, session.getId(), requirement));
            }
            if (subject != null && SubjectPolicy.resolveResponsibleSolverFacultyId(subject) == null) {
                conflicts.add(Conflict.builder()
                        .conflictType(SubjectPolicy.HC06_UNRESOLVED)
                        .sessionId1(session.getId())
                        .description(SubjectPolicy.unresolvedFacultyMessage(subject))
                        .isHardConstraint(true).build());
            }
            if (subject == null || invigilators.isEmpty()) {
                continue;
            }
            Invigilator first = invigilators.getFirst();
            boolean hasPair = invigilators.size() >= 2;
            Invigilator second = hasPair ? invigilators.get(1) : null;
            // A single correctly staffed room still must pass HC-06, including
            // the existing foreign-language and mathematics faculty exceptions.
            boolean matchesFaculty = hasPair
                    ? SubjectPolicy.matchesPairFaculty(subject, first, second)
                    : SubjectPolicy.matchesResponsibleFaculty(subject, first);
            if (!matchesFaculty && SubjectPolicy.resolveResponsibleSolverFacultyId(subject) != null) {
                boolean unverified = SubjectPolicy.isRequiredFacultyUnverified(subject, first)
                        || (hasPair && SubjectPolicy.isRequiredFacultyUnverified(subject, second));
                String description = unverified
                        ? "[HC-06] Chưa xác minh được Khoa của ít nhất một giám thị. "
                                + "Giám thị phải thuộc Khoa phụ trách môn '" + subject.getSubjectName() + "'."
                        : "[HC-06] Môn '" + subject.getSubjectName()
                                + "' yêu cầu giám thị thuộc đúng Khoa phụ trách môn ("
                                + (subject.getFaculty() != null ? subject.getFaculty() : subject.getSubjectName()) + ").";
                conflicts.add(Conflict.builder()
                        .conflictType("HC06_FACULTY_MISMATCH")
                        .sessionId1(session.getId())
                        .description(description)
                        .isHardConstraint(true)
                        .build());
            }
            if (requirement.applies() && !requirement.unresolved()
                    && ((hasPair && !requirement.matchesPair(first, second))
                            || invigilators.stream().anyMatch(invigilator -> !requirement.matches(invigilator)))) {
                conflicts.add(Conflict.builder()
                        .conflictType(Hc07DepartmentPolicy.MISMATCH)
                        .sessionId1(session.getId())
                        .description(requirement.mismatchMessage(subject))
                        .isHardConstraint(true)
                        .build());
            }
        }
    }

    private void checkSpecialRoomRequirements(List<ExamSession> sessions, List<Conflict> conflicts) {
        for (ExamSession session : sessions) {
            Subject subject = session.getSubject();
            Room room = session.getRoom();
            if (subject == null || room == null) continue;

            var need = ExamRoomPolicy.roomNeed(subject);
            if (ExamRoomPolicy.roomMatches(need, room)) continue;

            String expected = switch (need) {
                case LAB -> "phòng thực hành (LAB)";
                case COMPUTER_ROOM -> "phòng máy tính (COMPUTER_ROOM)";
                case PRACTICAL_LAB -> "phòng TH (LAB), không phải COMPUTER_ROOM";
                case SPECIAL -> "phòng chuyên dụng (" + subject.getSpecialRoomRequirement() + ")";
                case DRAWING -> "phòng vẽ (DRAWING)";
                case CONFLICTING -> "cấu hình phòng hợp lệ theo quy tắc campus (kiểm tra lại yêu cầu legacy)";
                case ANY -> "phòng STANDARD, LAB hoặc COMPUTER_ROOM";
            };
            conflicts.add(Conflict.builder().conflictType("SPECIAL_ROOM_MISMATCH")
                    .sessionId1(session.getId())
                    .description("[HC-08] Môn học '" + subject.getSubjectName() + "' yêu cầu " + expected
                            + " nhưng được xếp vào phòng " + room.getRoomCode())
                    .isHardConstraint(true)
                    .build());
        }
    }

    public List<Conflict> validateDragDrop(
            ExamSession movingSession,
            LocalDate targetDate,
            int targetSlot,
            Room targetRoom,
            List<ExamSession> allOtherSessions
    ) {
        return validateDragDrop(movingSession, targetDate, targetSlot, targetRoom, allOtherSessions, Collections.emptyList());
    }

    public List<Conflict> validateDragDrop(
            ExamSession movingSession,
            LocalDate targetDate,
            int targetSlot,
            Room targetRoom,
            List<ExamSession> allOtherSessions,
            List<BusyTimeDTO> busyTimes
    ) {
        return validateDragDropInternal(movingSession, targetDate, targetSlot, targetRoom,
                allOtherSessions, busyTimes, false, Map.of(), null);
    }

    /** Locked drag validation uses all nine canonical hard constraints; their flags are
     * mandatory regardless of legacy stored values. Names are loaded only for collision messages. */
    public List<Conflict> validateMandatoryDragDrop(ExamSession movingSession, LocalDate targetDate,
            int targetSlot, Room targetRoom, List<ExamSession> allOtherSessions,
            List<BusyTimeDTO> busyTimes, Function<Set<Long>, Map<Long, String>> conflictNames) {
        return validateMandatoryDragDrop(movingSession, targetDate, targetSlot, targetRoom, allOtherSessions,
                busyTimes, Map.of(), conflictNames);
    }

    /** The locked drag caller supplies every peer roster as ordered typed scalar rows; an empty
     * roster is distinct from an absent projection. The moving session retains its managed roster. */
    public List<Conflict> validateMandatoryDragDrop(ExamSession movingSession, LocalDate targetDate,
            int targetSlot, Room targetRoom, List<ExamSession> allOtherSessions,
            List<BusyTimeDTO> busyTimes, Map<Long, List<DragPeerRegistrationRow>> projectedPeers,
            Function<Set<Long>, Map<Long, String>> conflictNames) {
        return validateDragDropInternal(movingSession, targetDate, targetSlot, targetRoom,
                allOtherSessions, busyTimes, true, projectedPeers, conflictNames);
    }

    private List<Conflict> validateDragDropInternal(ExamSession movingSession, LocalDate targetDate,
            int targetSlot, Room targetRoom, List<ExamSession> allOtherSessions,
            List<BusyTimeDTO> busyTimes, boolean mandatory,
            Map<Long, List<DragPeerRegistrationRow>> projectedPeers,
            Function<Set<Long>, Map<Long, String>> conflictNames) {
        ExamSession simulatedSession = ExamSession.builder()
                .id(movingSession.getId())
                .examSchedule(movingSession.getExamSchedule())
                .durationMinutes(movingSession.getDurationMinutes())
                .examDate(targetDate)
                .timeSlot(targetSlot)
                .room(targetRoom)
                .subject(movingSession.getSubject())
                .invigilators(movingSession.getInvigilators())
                .registrations(movingSession.getRegistrations())
                .build();

        List<ExamSession> testList = new ArrayList<>(allOtherSessions != null ? allOtherSessions : Collections.emptyList());
        testList.add(simulatedSession);

        // HC-07 is local to a session's proposed team. Unrelated draft rows must
        // not prevent correcting a different session; publication still validates all rows.
        List<Conflict> conflicts = mandatory
                ? validateWithRuleFlags(testList, busyTimes, true, Map.of(), projectedPeers, conflictNames)
                : validateAll9HardConstraints(testList, busyTimes, true);
        return conflicts.stream()
                .filter(conflict -> !(Hc07DepartmentPolicy.UNRESOLVED.equals(conflict.getConflictType())
                        || Hc07DepartmentPolicy.MISMATCH.equals(conflict.getConflictType())
                        || ExamStaffingPolicy.UNSPECIFIED_FORMAT.equals(conflict.getConflictType()))
                        || Objects.equals(movingSession.getId(), conflict.getSessionId1()))
                .toList();
    }

    /**
     * Quy đổi mã Khoa theo danh mục V23 (faculties.id) sang mã Khoa mà Solver/HC-06 đang dùng,
     * giữ nguyên các ID Solver hiện có:
     * CNTT 1→1, Toán 2→4, Kinh tế 3→2, Kỹ thuật 4→5, Ngoại ngữ 5→3.
     */
    public Long toSolverFacultyId(Long v23FacultyId) {
        return SubjectPolicy.toSolverFacultyId(v23FacultyId);
    }

    public Long resolveSubjectFacultyId(String subjectFaculty) {
        return SubjectPolicy.resolveSubjectSolverFacultyId(subjectFaculty);
    }
}
