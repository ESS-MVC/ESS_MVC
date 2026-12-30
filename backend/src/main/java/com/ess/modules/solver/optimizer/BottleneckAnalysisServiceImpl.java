package com.ess.modules.solver.optimizer;

import com.ess.common.exception.ResourceNotFoundException;
import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.service.ExamRoomPolicy;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class BottleneckAnalysisServiceImpl implements BottleneckAnalysisService {
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private SectionAwarePreflight sectionPreflight;

    private static final int SLOTS_PER_DAY = 4;
    private static final int DEFAULT_LAB_ROOM_CAPACITY = 40;
    private static final Set<String> INACTIVE_SCHEDULE_STATUSES = Set.of("ARCHIVED", "COMPLETED");

    private final RoomRepository roomRepository;
    private final SubjectRepository subjectRepository;
    private final InvigilatorRepository invigilatorRepository;
    private final LecturerBusyTimeRepository lecturerBusyTimeRepository;
    private final ExamScheduleRepository examScheduleRepository;
    private final ExamSessionRepository examSessionRepository;

    private StudentEnrollmentRepository studentEnrollmentRepository;
    private Hc07DepartmentPolicy hc07 = new Hc07DepartmentPolicy();

    @Autowired
    public void setHc07DepartmentPolicy(Hc07DepartmentPolicy hc07) {
        this.hc07 = hc07;
    }

    @Autowired(required = false)
    public void setStudentEnrollmentRepository(StudentEnrollmentRepository studentEnrollmentRepository) {
        this.studentEnrollmentRepository = studentEnrollmentRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<BottleneckItemDTO> analyzeBottlenecks(ScheduleRequestDTO req) {
        if (sectionPreflight != null && sectionPreflight.enabled()) return sectionPreflight.inspect(req);
        final int mcq;
        try { mcq = ExamStaffingPolicy.normalizeMcqProctors(req.getMcqProctors()); }
        catch (BusinessException error) {
            return List.of(BottleneckItemDTO.builder().severity("ERROR").category("STAFFING_POLICY")
                    .message(error.getMessage()).build());
        }
        if (mcq == 2)
            return List.of(BottleneckItemDTO.builder().severity("ERROR").category("SECTION_POLICY_DISABLED")
                    .message("Chế độ trắc nghiệm 2 giám thị yêu cầu chính sách Campus.").build());
        if (req.getOrganizingFacultyId()!=null)
            return List.of(BottleneckItemDTO.builder().severity("ERROR").category("SECTION_POLICY_DISABLED")
                    .message("Chưa kích hoạt phạm vi khoa V2.").build());
        List<Room> allRooms = safeList(roomRepository.findAll());
        List<Subject> allSubjects = safeList(subjectRepository.findAll());
        List<Invigilator> allInvigilators = safeList(invigilatorRepository.findAll());
        List<LecturerBusyTime> allBusyTimes = safeList(lecturerBusyTimeRepository.findAll());

        List<Room> activeRooms = filterActiveRooms(allRooms, req != null ? req.getAvailableRoomIds() : null);
        List<Subject> targetSubjects = filterSubjects(allSubjects, req != null ? req.getSubjectIds() : null);
        List<Invigilator> activeInvigilators = allInvigilators.stream()
                .filter(Invigilator::isActive)
                .toList();

        LocalDate startDate = req != null ? req.getStartDate() : null;
        LocalDate endDate = req != null ? req.getEndDate() : null;
        String academicTerm = req != null ? req.getAcademicTerm() : null;
        List<ExamSession> scopedSessions = loadScopedActiveSessions(req, startDate, endDate);
        Map<String, Integer> eligibleCountsBySubject = loadEligibleEnrollmentCounts(academicTerm);

        return runAnalysis(activeRooms, targetSubjects, activeInvigilators, allBusyTimes, scopedSessions,
                startDate, endDate, eligibleCountsBySubject, mcq, true);
    }

    @Override
    @Transactional(readOnly = true)
    public List<BottleneckItemDTO> analyzeBottlenecksForSchedule(Long scheduleId) {
        ExamSchedule schedule = examScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đợt lịch thi với ID: " + scheduleId));

        List<Room> activeRooms = filterActiveRooms(safeList(roomRepository.findAll()), null);
        List<Subject> allSubjects = safeList(subjectRepository.findAll());
        List<Invigilator> activeInvigilators = safeList(invigilatorRepository.findAll()).stream()
                .filter(Invigilator::isActive)
                .toList();
        List<LecturerBusyTime> allBusyTimes = safeList(lecturerBusyTimeRepository.findAll());
        List<ExamSession> scheduleSessions = safeList(examSessionRepository.findByExamScheduleId(scheduleId));
        Map<String, Integer> eligibleCountsBySubject = loadEligibleEnrollmentCounts(schedule.getAcademicTerm());

        return runAnalysis(
                activeRooms,
                allSubjects,
                activeInvigilators,
                allBusyTimes,
                scheduleSessions,
                schedule.getStartDate(),
                schedule.getEndDate(),
                eligibleCountsBySubject,
                schedule.getPolicyVersion() == ExamStaffingPolicy.CAMPUS_TWO_MCQ_POLICY ? 2 : 1,
                false
        );
    }

    private static int minimumRoomSessionsForDemand(
            List<Room> descendingRooms, ExamRoomPolicy.RoomNeed need, int demand, int shifts
    ) {
        long remaining = demand;
        int sessions = 0;
        for (Room room : descendingRooms) {
            if (!ExamRoomPolicy.roomMatches(need, room)) continue;
            int uses = (int) Math.min(shifts, Math.ceilDiv(remaining, room.getCapacity()));
            sessions += uses;
            remaining -= (long) uses * room.getCapacity();
            if (remaining <= 0) return sessions;
        }
        return 0; // Even all eligible room sessions cannot seat the class.
    }

    private Map<String, Integer> loadEligibleEnrollmentCounts(String academicTerm) {
        Map<String, Integer> counts = new HashMap<>();
        if (studentEnrollmentRepository == null) {
            return counts;
        }
        String targetTerm = academicTerm != null ? academicTerm.trim() : "";
        Map<String, Set<String>> seenPerSubject = new HashMap<>();
        for (StudentEnrollment en : safeList(studentEnrollmentRepository.findAll())) {
            if (en.getSubjectCode() == null || en.getStudentCode() == null) continue;
            if (!Boolean.TRUE.equals(en.getIsEligible())) continue;
            String enTerm = en.getSemesterId() != null ? en.getSemesterId().trim() : "";
            if (!targetTerm.isEmpty() && !enTerm.equalsIgnoreCase(targetTerm)) {
                continue;
            }
            String normSubj = en.getSubjectCode().trim().toUpperCase(Locale.ROOT);
            if (seenPerSubject.computeIfAbsent(normSubj, k -> new HashSet<>()).add(en.getStudentCode().trim())) {
                counts.merge(normSubj, 1, Integer::sum);
            }
        }
        return counts;
    }

    @Override
    public boolean hasInfeasibleBottlenecks(List<BottleneckItemDTO> bottlenecks) {
        if (bottlenecks == null || bottlenecks.isEmpty()) {
            return false;
        }
        return bottlenecks.stream().anyMatch(item -> SEVERITY_ERROR.equalsIgnoreCase(item.getSeverity()));
    }

    private List<BottleneckItemDTO> runAnalysis(
            List<Room> activeRooms,
            List<Subject> subjects,
            List<Invigilator> activeInvigilators,
            List<LecturerBusyTime> busyTimes,
            List<ExamSession> sessions,
            LocalDate startDate,
            LocalDate endDate,
            Map<String, Integer> eligibleCountsBySubject,
            int mcqProctors,
            boolean admission
    ) {
        List<BottleneckItemDTO> items = new ArrayList<>();
        // Historical room types are still visible in catalog/history, but their
        // capacity cannot make a new campus schedule look feasible.
        activeRooms = activeRooms.stream().filter(room -> ExamRoomPolicy.roomMatches(ExamRoomPolicy.RoomNeed.ANY,room)).toList();

        if (activeRooms.isEmpty()) {
            int totalDemand = subjects.stream().mapToInt(s -> Math.max(0, s.getExpectedStudents())).sum();
            items.add(BottleneckItemDTO.builder()
                    .severity(SEVERITY_ERROR)
                    .category("ROOM")
                    .subjectCode("ALL")
                    .subjectName("Toàn bộ danh mục phòng thi")
                    .deficitCount(Math.max(1, totalDemand))
                    .deficitUnit(totalDemand > 0 ? "chỗ ngồi dự kiến" : null)
                    .missingRooms(1)
                    .slotLabel("Toàn kỳ thi")
                    .message("Hệ thống chưa có phòng thi nào đang hoạt động để xếp lịch.")
                    .recommendation("Cần bổ sung hoặc kích hoạt ít nhất 1 phòng thi trước khi chạy Solver.")
                    .targetRoute("/dashboard/rooms")
                    .build());
            return items;
        }

        int maxRoomStaffing = subjects.stream().mapToInt(ExamStaffingPolicy::requiredProctors).max().orElse(0);
        if (activeInvigilators.size() < maxRoomStaffing) {
            int deficit = maxRoomStaffing - activeInvigilators.size();
            items.add(BottleneckItemDTO.builder()
                    .severity(SEVERITY_ERROR)
                    .category("PROCTOR")
                    .subjectCode("ALL")
                    .subjectName("Đội ngũ cán bộ coi thi")
                    .deficitCount(deficit)
                    .deficitUnit("giám thị hoạt động")
                    .slotLabel("Toàn kỳ thi")
                    .message(activeInvigilators.isEmpty()
                            ? "Không có giảng viên nào đang hoạt động để phân công coi thi."
                            : "[HC-04] Thiếu " + deficit + " giám thị hoạt động (môn cần nhiều nhất yêu cầu "
                                    + maxRoomStaffing + " giám thị/phòng, hiện chỉ có " + activeInvigilators.size() + ").")
                    .recommendation("Cần kích hoạt hoặc bổ sung tối thiểu " + deficit + " giám thị trước khi xếp lịch.")
                    .targetRoute("/dashboard/lecturers")
                    .build());
        }

        // Solver fills the largest compatible available rooms first. For preflight,
        // assume all allowed rooms are free to obtain a safe lower bound on staffing.
        List<Room> descendingRooms = activeRooms.stream()
                .sorted(Comparator.comparingInt(Room::getCapacity).reversed())
                .toList();
        List<Room> labRooms = activeRooms.stream().filter(ExamRoomPolicy::isLabRoom).toList();
        List<Room> specialRooms = activeRooms.stream().filter(ExamRoomPolicy::isSpecialRoom).toList();
        List<Room> drawingRooms = activeRooms.stream().filter(ExamRoomPolicy::isDrawingRoom).toList();
        int totalDrawingCapacity = drawingRooms.stream().mapToInt(Room::getCapacity).sum();
        int avgDrawingCapacity = drawingRooms.isEmpty()
                ? DEFAULT_LAB_ROOM_CAPACITY : Math.max(1, totalDrawingCapacity / drawingRooms.size());

        int totalLabCapacity = labRooms.stream().mapToInt(Room::getCapacity).sum();
        int totalSpecialCapacity = specialRooms.stream().mapToInt(Room::getCapacity).sum();
        // An unrestricted subject (RoomNeed.ANY) may use any active allowed room, including a LAB.
        int totalUnrestrictedCapacity = activeRooms.stream().mapToInt(Room::getCapacity).sum();
        int avgLabCapacity = labRooms.isEmpty() ? DEFAULT_LAB_ROOM_CAPACITY : Math.max(1, totalLabCapacity / labRooms.size());
        int avgSpecialCapacity = specialRooms.isEmpty() ? DEFAULT_LAB_ROOM_CAPACITY : Math.max(1, totalSpecialCapacity / specialRooms.size());
        int avgUnrestrictedCapacity = Math.max(1, totalUnrestrictedCapacity / activeRooms.size());

        int availableDays = countAvailableExamDays(startDate, endDate);
        int totalAvailableSlots = Math.max(1, availableDays * SLOTS_PER_DAY);

        var hc07Requirements = hc07.resolveAll(subjects);

        int totalRequiredLabShifts = 0;
        int totalRequiredProctorSlots = 0;

        for (Subject subject : subjects) {
            if (!com.ess.common.util.ExamDurationPolicy.allowed(subject.getDefaultDuration())) {
                items.add(BottleneckItemDTO.builder().severity(SEVERITY_ERROR).category("TIMEFRAME")
                        .subjectCode(subject.getSubjectCode()).subjectName(subject.getSubjectName())
                        .slotLabel("Thời lượng thi (HC-09)").message(com.ess.common.util.ExamDurationPolicy.ERROR)
                        .recommendation("Cập nhật thời lượng hợp lệ cho môn thi.").targetRoute("/dashboard/subjects").build());
            }
            if (ExamStaffingPolicy.hasUnspecifiedFormat(subject)) {
                items.add(BottleneckItemDTO.builder().severity(SEVERITY_ERROR).category("PROCTOR")
                        .subjectCode(subject.getSubjectCode()).subjectName(subject.getSubjectName())
                        .slotLabel("Hình thức thi (HC-04)")
                        .message(ExamStaffingPolicy.unspecifiedFormatMessage(subject))
                        .recommendation(ExamStaffingPolicy.SELECT_EXPLICIT_FORMAT)
                        .targetRoute("/dashboard/subjects").build());
            }
            int proctorsPerRoom = ExamStaffingPolicy.requiredProctors(subject, mcqProctors);
            String subjKey = subject.getSubjectCode() != null
                    ? subject.getSubjectCode().trim().toUpperCase(Locale.ROOT) : "";
            Integer eligibleCount = eligibleCountsBySubject != null ? eligibleCountsBySubject.get(subjKey) : null;
            // Thống nhất quy tắc tính sĩ số với Solver: ưu tiên số sinh viên đủ điều kiện đăng ký thực tế của học kỳ nếu > 0
            int demand = (eligibleCount != null && eligibleCount > 0)
                    ? eligibleCount
                    : Math.max(0, subject.getExpectedStudents());
            var roomNeed = ExamRoomPolicy.roomNeed(subject);
            boolean strictLab = roomNeed == ExamRoomPolicy.RoomNeed.PRACTICAL_LAB || roomNeed == ExamRoomPolicy.RoomNeed.LAB;
            boolean labRequired = strictLab || roomNeed == ExamRoomPolicy.RoomNeed.COMPUTER_ROOM;
            List<Room> subjectLabRooms = labRooms.stream().filter(room -> ExamRoomPolicy.roomMatches(roomNeed,room)).toList();
            int subjectLabCapacity = subjectLabRooms.stream().mapToInt(Room::getCapacity).sum();
            int subjectAvgLabCapacity = subjectLabRooms.isEmpty() ? DEFAULT_LAB_ROOM_CAPACITY : Math.max(1,subjectLabCapacity / subjectLabRooms.size());
            String labLabel = strictLab ? "phòng TH (LAB)" : "phòng máy tính (COMPUTER_ROOM)";
            boolean specialRoomRequired = roomNeed == ExamRoomPolicy.RoomNeed.SPECIAL;
            int staffingShiftLimit = 1;

            if (roomNeed == ExamRoomPolicy.RoomNeed.CONFLICTING) {
                items.add(BottleneckItemDTO.builder()
                        .severity(SEVERITY_ERROR)
                        .category("ROOM")
                        .subjectCode(subject.getSubjectCode())
                        .subjectName(subject.getSubjectName())
                        .deficitCount(1)
                        .slotLabel("Toàn kỳ thi")
                        .message("[HC-08] Yêu cầu phòng " + subject.getSpecialRoomRequirement() + " không hợp lệ theo quy tắc campus.")
                        .recommendation("Sửa hình thức thi hoặc yêu cầu phòng phù hợp cho môn " + subject.getSubjectCode() + ".")
                        .targetRoute("/dashboard/subjects")
                        .build());
            } else if (roomNeed == ExamRoomPolicy.RoomNeed.DRAWING) {
                if (drawingRooms.isEmpty() || demand > totalDrawingCapacity) {
                    int deficit = drawingRooms.isEmpty() ? Math.max(demand, 1) : demand - totalDrawingCapacity;
                    items.add(BottleneckItemDTO.builder()
                            .severity(SEVERITY_ERROR)
                            .category("ROOM")
                            .subjectCode(subject.getSubjectCode())
                            .subjectName(subject.getSubjectName())
                            .deficitCount(deficit)
                            .deficitUnit(demand > 0 ? "chỗ ngồi" : null)
                            .missingRooms((int) Math.ceil((double) deficit / avgDrawingCapacity))
                            .slotLabel("Toàn kỳ thi")
                            .message("[HC-08] Không đủ phòng vẽ (DRAWING) cho môn " + subject.getSubjectCode()
                                    + " (thiếu " + deficit + " chỗ).")
                            .recommendation("Bổ sung phòng vẽ (DRAWING) khả dụng; không dùng phòng máy thay thế.")
                            .targetRoute("/dashboard/rooms")
                            .build());
                }
            } else if (labRequired) {
                if (subjectLabRooms.isEmpty()) {
                    int effectiveDemand = demand > 0 ? demand : DEFAULT_LAB_ROOM_CAPACITY;
                    int missingLabRooms = (int) Math.ceil((double) effectiveDemand / DEFAULT_LAB_ROOM_CAPACITY);
                    items.add(BottleneckItemDTO.builder()
                            .severity(SEVERITY_ERROR)
                            .category("ROOM")
                            .subjectCode(subject.getSubjectCode())
                            .subjectName(subject.getSubjectName())
                            .deficitCount(effectiveDemand)
                            .deficitUnit(demand > 0 ? "chỗ ngồi" : null)
                            .missingRooms(missingLabRooms)
                            .slotLabel("Toàn kỳ thi")
                            .message("Không có " + labLabel + " khả dụng cho môn "
                                    + subject.getSubjectCode() + " (thiếu " + missingLabRooms + " " + labLabel + ", "
                                    + effectiveDemand + " chỗ).")
                            .recommendation("Bổ sung tối thiểu " + missingLabRooms
                                    + " " + labLabel + " đạt chuẩn HC-08 trước khi xếp lịch.")
                            .targetRoute("/dashboard/rooms")
                            .build());
                } else if (demand > subjectLabCapacity) {
                    int deficitSeats = demand - subjectLabCapacity;
                    int missingLabRooms = (int) Math.ceil((double) deficitSeats / subjectAvgLabCapacity);
                    int neededShifts = (int) Math.ceil((double) demand / subjectLabCapacity);
                    totalRequiredLabShifts += neededShifts;

                    // SRS 4.3 Priority 2: split consecutive shifts in a day when feasible; otherwise mark Infeasible (ERROR).
                    if (neededShifts > SLOTS_PER_DAY || neededShifts > totalAvailableSlots) {
                        items.add(BottleneckItemDTO.builder()
                                .severity(SEVERITY_ERROR)
                                .category("ROOM")
                                .subjectCode(subject.getSubjectCode())
                                .subjectName(subject.getSubjectName())
                                .deficitCount(deficitSeats)
                                .deficitUnit("chỗ ngồi")
                                .missingRooms(missingLabRooms)
                                .slotLabel("Cần " + neededShifts + " ca " + labLabel)
                                .message("Môn " + subject.getSubjectCode() + " thiếu " + missingLabRooms
                                        + " " + labLabel + " (" + deficitSeats + " chỗ), vượt giới hạn "
                                        + SLOTS_PER_DAY + " ca liên tiếp/ngày.")
                                .recommendation("Bổ sung thêm " + missingLabRooms
                                        + " " + labLabel + " hoặc mở rộng khung ngày thi để giải quyết trạng thái Infeasible.")
                                .targetRoute("/dashboard/rooms")
                                .build());
                    } else {
                        // The estimate shown is the minimum for capacity alone; staffing may use
                        // more consecutive shifts without exceeding the existing split limit.
                        staffingShiftLimit = Math.min(SLOTS_PER_DAY, totalAvailableSlots);
                        items.add(BottleneckItemDTO.builder()
                                .severity(SEVERITY_WARNING)
                                .category("LAB_SPLIT")
                                .subjectCode(subject.getSubjectCode())
                                .subjectName(subject.getSubjectName())
                                .deficitCount(deficitSeats)
                                .deficitUnit("chỗ ngồi")
                                .missingRooms(missingLabRooms)
                                .slotLabel("Chia ít nhất " + neededShifts + " ca liên tiếp")
                                .message("Thiếu " + missingLabRooms + " " + labLabel + " (" + deficitSeats
                                        + " chỗ) để thi đồng thời môn " + subject.getSubjectCode()
                                        + "; cần ít nhất " + neededShifts + " ca liên tiếp trong ngày. "
                                        + SECURITY_SPLIT_SHIFT_WARNING + ".")
                                .recommendation(SECURITY_SPLIT_SHIFT_WARNING)
                                .targetRoute("/dashboard/subjects")
                                .build());
                    }
                } else if (demand > 0) {
                    totalRequiredLabShifts += 1;
                }
            } else if (specialRoomRequired) {
                if (specialRooms.isEmpty()) {
                    int effectiveDemand = demand > 0 ? demand : DEFAULT_LAB_ROOM_CAPACITY;
                    int missingRooms = (int) Math.ceil((double) effectiveDemand / DEFAULT_LAB_ROOM_CAPACITY);
                    items.add(BottleneckItemDTO.builder()
                            .severity(SEVERITY_ERROR)
                            .category("ROOM")
                            .subjectCode(subject.getSubjectCode())
                            .subjectName(subject.getSubjectName())
                            .deficitCount(effectiveDemand)
                            .deficitUnit(demand > 0 ? "chỗ ngồi" : null)
                            .missingRooms(missingRooms)
                            .slotLabel("Toàn kỳ thi")
                            .message("Không có phòng đặc thù (LAB/COMPUTER_ROOM/AUDITORIUM) khả dụng cho môn "
                                    + subject.getSubjectCode() + " (thiếu " + effectiveDemand + " chỗ).")
                            .recommendation("Bổ sung phòng đặc thù (LAB, COMPUTER_ROOM hoặc AUDITORIUM) đạt chuẩn HC-08.")
                            .targetRoute("/dashboard/rooms")
                            .build());
                } else if (demand > totalSpecialCapacity) {
                    int deficitSeats = demand - totalSpecialCapacity;
                    int missingRooms = (int) Math.ceil((double) deficitSeats / avgSpecialCapacity);
                    items.add(BottleneckItemDTO.builder()
                            .severity(SEVERITY_ERROR)
                            .category("ROOM")
                            .subjectCode(subject.getSubjectCode())
                            .subjectName(subject.getSubjectName())
                            .deficitCount(deficitSeats)
                            .deficitUnit("chỗ ngồi")
                            .missingRooms(missingRooms)
                            .slotLabel("Toàn kỳ thi")
                            .message("Môn " + subject.getSubjectCode() + " có " + demand
                                    + " sinh viên nhưng tổng sức chứa phòng đặc thù chỉ đạt "
                                    + totalSpecialCapacity + " (thiếu " + deficitSeats + " chỗ).")
                            .recommendation("Bổ sung thêm khoảng " + missingRooms
                                    + " phòng đặc thù (LAB/COMPUTER_ROOM/AUDITORIUM) hoặc chia đợt thi.")
                            .targetRoute("/dashboard/rooms")
                            .build());
                }
            } else if (demand > 0 && demand > totalUnrestrictedCapacity) {
                int deficitSeats = demand - totalUnrestrictedCapacity;
                int missingRooms = (int) Math.ceil((double) deficitSeats / avgUnrestrictedCapacity);
                items.add(BottleneckItemDTO.builder()
                        .severity(SEVERITY_ERROR)
                        .category("ROOM")
                        .subjectCode(subject.getSubjectCode())
                        .subjectName(subject.getSubjectName())
                        .deficitCount(deficitSeats)
                        .deficitUnit("chỗ ngồi")
                        .missingRooms(missingRooms)
                        .slotLabel("Toàn kỳ thi")
                        .message("Môn " + subject.getSubjectCode() + " có " + demand
                                + " sinh viên nhưng tổng sức chứa phòng khả dụng chỉ đạt "
                                + totalUnrestrictedCapacity + " (thiếu " + deficitSeats + " chỗ).")
                        .recommendation("Bổ sung thêm khoảng " + missingRooms
                                + " phòng thi khả dụng hoặc chia đợt thi.")
                        .targetRoute("/dashboard/rooms")
                        .build());
            }

            var requirement = hc07Requirements.get(subject);
            if (requirement.unresolved()) {
                items.add(BottleneckItemDTO.builder()
                        .severity(SEVERITY_ERROR)
                        .category("PROCTOR")
                        .subjectCode(subject.getSubjectCode())
                        .subjectName(subject.getSubjectName())
                        .slotLabel(requirement.requirementLabel())
                        .message(requirement.unresolvedMessage(subject))
                        .recommendation("Mở Danh mục môn học để cập nhật ID bộ môn phụ trách của môn này (V32).")
                        .targetRoute("/dashboard/subjects")
                        .build());
            }

            boolean facultyKnown = SubjectPolicy.resolveResponsibleSolverFacultyId(subject) != null;
            if (demand > 0 && !facultyKnown) {
                items.add(BottleneckItemDTO.builder()
                        .severity(admission ? SEVERITY_ERROR : SEVERITY_WARNING)
                        .category(SubjectPolicy.HC06_UNRESOLVED)
                        .subjectCode(subject.getSubjectCode()).subjectName(subject.getSubjectName())
                        .message(SubjectPolicy.unresolvedFacultyMessage(subject))
                        .recommendation("Cập nhật Khoa phụ trách theo dữ liệu chính thức.")
                        .targetRoute("/dashboard/subjects").build());
            }
            if (demand > 0) {
                int roomSessions = minimumRoomSessionsForDemand(descendingRooms, roomNeed, demand, staffingShiftLimit);
                if (roomSessions == 0) {
                    // Keep the room shortage above; no seating plan exists to infer a staffing deficit.
                    continue;
                }
                // Concurrent staffing and total duties are different bounds when a lab is reused.
                int roomsInBusiestSlot = staffingShiftLimit == 1 ? roomSessions
                        : minimumRoomSessionsForDemand(descendingRooms, roomNeed, Math.ceilDiv(demand, staffingShiftLimit), 1);
                int requiredProctorsInSlot = roomsInBusiestSlot * proctorsPerRoom;
                totalRequiredProctorSlots += roomSessions * proctorsPerRoom;

                int facultyEligible = (int) activeInvigilators.stream()
                        .filter(invigilator -> SubjectPolicy.matchesResponsibleFaculty(subject, invigilator))
                        .map(Invigilator::getId).filter(java.util.Objects::nonNull).distinct().count();
                int availableForHc07 = !requirement.unresolved()
                        ? requirement.availableProctors(activeInvigilators.stream()
                                .filter(invigilator -> SubjectPolicy.matchesResponsibleFaculty(subject, invigilator)).toList())
                        : 0;
                if (!activeInvigilators.isEmpty() && activeInvigilators.size() < requiredProctorsInSlot) {
                    int deficit = requiredProctorsInSlot - activeInvigilators.size();
                    items.add(BottleneckItemDTO.builder()
                            .severity(SEVERITY_ERROR)
                            .category("PROCTOR")
                            .subjectCode(subject.getSubjectCode())
                            .subjectName(subject.getSubjectName())
                            .deficitCount(deficit)
                            .deficitUnit("giám thị")
                            .slotLabel("Định mức " + proctorsPerRoom + " giám thị/phòng")
                            .message("Môn " + subject.getSubjectCode() + " cần " + requiredProctorsInSlot
                                    + " giám thị cùng ca nhưng toàn trường chỉ có " + activeInvigilators.size()
                                    + " (thiếu " + deficit + " giám thị).")
                            .recommendation("Bổ sung tối thiểu " + deficit
                                    + " giảng viên coi thi hoặc giảm số phòng thi đồng thời (HC-04).")
                            .targetRoute("/dashboard/lecturers")
                            .build());
                } else if (facultyKnown && facultyEligible < requiredProctorsInSlot) {
                    int deficit = requiredProctorsInSlot - facultyEligible;
                    items.add(BottleneckItemDTO.builder()
                            .severity(admission ? SEVERITY_ERROR : SEVERITY_WARNING)
                            .category("PROCTOR").subjectCode(subject.getSubjectCode()).subjectName(subject.getSubjectName())
                            .deficitCount(deficit).deficitUnit("giám thị đúng khoa")
                            .slotLabel("Khoa phụ trách (HC-06)")
                            .message("[HC-06] Cần " + requiredProctorsInSlot + " giám thị đúng khoa, hiện có "
                                    + facultyEligible + ", thiếu " + deficit + ".")
                            .recommendation("Bổ sung giám thị thuộc đúng Khoa phụ trách.")
                            .targetRoute("/dashboard/lecturers").build());
                } else if (facultyKnown && requirement.applies() && !requirement.unresolved()
                        && availableForHc07 < requiredProctorsInSlot) {
                    int deficit = requiredProctorsInSlot - availableForHc07;
                    items.add(BottleneckItemDTO.builder()
                            .severity(SEVERITY_ERROR)
                            .category("PROCTOR")
                            .subjectCode(subject.getSubjectCode())
                            .subjectName(subject.getSubjectName())
                            .deficitCount(deficit)
                            .deficitUnit("giám thị phù hợp HC-06/HC-07")
                            .slotLabel(requirement.requirementLabel())
                            .message(requirement.mismatchMessage(subject)
                                    + " Cần " + requiredProctorsInSlot + ", hiện có "
                                    + availableForHc07 + ", thiếu " + deficit + ".")
                            .recommendation("Bổ sung tối thiểu " + deficit
                                    + " giảng viên có thể ghép cặp theo HC-06 và HC-07.")
                            .targetRoute("/dashboard/lecturers")
                            .build());
                }
            } else {
                // Parity with Solver, which allocates at least one room per scheduled subject.
                totalRequiredProctorSlots += proctorsPerRoom;
            }
        }

        if (!labRooms.isEmpty() && totalRequiredLabShifts > totalAvailableSlots) {
            int deficitShifts = totalRequiredLabShifts - totalAvailableSlots;
            int deficitSeats = deficitShifts * totalLabCapacity;
            items.add(BottleneckItemDTO.builder()
                    .severity(SEVERITY_ERROR)
                    .category("ROOM")
                    .subjectCode("LAB_POOL")
                    .subjectName("Quỹ ca phòng chuyên dụng toàn kỳ thi")
                    .deficitCount(deficitSeats)
                    .missingRooms(deficitShifts)
                    .slotLabel("Toàn kỳ thi")
                    .message("Tổng nhu cầu ca phòng chuyên dụng (" + totalRequiredLabShifts
                            + " ca) vượt quá tổng số ca khả dụng của kỳ thi (" + totalAvailableSlots + " ca).")
                    .recommendation("Bổ sung phòng đúng loại yêu cầu (LAB hoặc COMPUTER_ROOM) hoặc kéo dài số ngày thi.")
                    .targetRoute("/dashboard/rooms")
                    .build());
        }

        int totalDutyQuota = activeInvigilators.stream().mapToInt(i -> Math.max(0, i.getMaxDutySlots())).sum();
        if (!activeInvigilators.isEmpty() && totalRequiredProctorSlots > totalDutyQuota) {
            int deficit = totalRequiredProctorSlots - totalDutyQuota;
            items.add(BottleneckItemDTO.builder()
                    .severity(SEVERITY_ERROR)
                    .category("PROCTOR")
                    .subjectCode("PROCTOR_QUOTA")
                    .subjectName("Tổng định mức ca coi thi giảng viên")
                    .deficitCount(deficit)
                    .deficitUnit("lượt coi thi")
                    .slotLabel("Toàn kỳ thi")
                    .message("Tổng nhu cầu lượt coi thi (" + totalRequiredProctorSlots
                            + ") vượt tổng định mức maxDutySlots của giảng viên (" + totalDutyQuota
                            + "), thiếu " + deficit + " lượt coi thi.")
                    .recommendation("Tăng định mức ca coi thi tối đa (maxDutySlots) hoặc bổ sung giảng viên.")
                    .targetRoute("/dashboard/lecturers")
                    .build());
        }

        analyzeScheduledSessions(sessions, activeInvigilators, busyTimes, items);
        return items;
    }

    private void analyzeScheduledSessions(
            List<ExamSession> sessions,
            List<Invigilator> activeInvigilators,
            List<LecturerBusyTime> busyTimes,
            List<BottleneckItemDTO> items
    ) {
        if (sessions.isEmpty()) {
            return;
        }

        Set<String> busyKeys = new HashSet<>();
        for (LecturerBusyTime bt : busyTimes) {
            if (bt.getTeacherId() != null && bt.getBusyDate() != null) {
                busyKeys.add(bt.getTeacherId() + "_" + bt.getBusyDate() + "_" + bt.getBusySlot());
            }
        }

        Map<String, List<ExamSession>> sessionsBySlot = new HashMap<>();
        for (ExamSession session : sessions) {
            if (session.getExamDate() == null || isInactiveSchedule(session.getExamSchedule())) {
                continue;
            }
            Long scheduleId = session.getExamSchedule() != null && session.getExamSchedule().getId() != null
                    ? session.getExamSchedule().getId()
                    : 0L;
            String slotKey = scheduleId + "_" + session.getExamDate() + "_" + session.getTimeSlot();
            sessionsBySlot.computeIfAbsent(slotKey, k -> new ArrayList<>()).add(session);

            if (session.getRoom() != null) {
                int assignedStudents = session.getRegistrations() != null ? session.getRegistrations().size() : 0;
                int capacity = session.getRoom().getCapacity();
                if (assignedStudents > capacity) {
                    int deficit = assignedStudents - capacity;
                    String code = session.getSubject() != null ? session.getSubject().getSubjectCode() : "N/A";
                    String name = session.getSubject() != null ? session.getSubject().getSubjectName() : "Môn thi";
                    items.add(BottleneckItemDTO.builder()
                            .severity(SEVERITY_ERROR)
                            .category("ROOM")
                            .subjectCode(code)
                            .subjectName(name)
                            .examDate(session.getExamDate())
                            .slot(session.getTimeSlot())
                            .deficitCount(deficit)
                            .deficitUnit("chỗ ngồi")
                            .missingRooms(1)
                            .slotLabel("Ca " + session.getTimeSlot() + " - " + session.getExamDate())
                            .message("Phòng " + session.getRoom().getRoomCode() + " bị quá tải "
                                    + assignedStudents + "/" + capacity + " sinh viên (thiếu " + deficit + " chỗ).")
                            .recommendation("Tách sinh viên sang phòng bổ sung hoặc đổi sang phòng sức chứa lớn hơn (HC-03).")
                            .targetRoute(focusRoute(session, session.getRoom().getId()))
                            .build());
                }
            }
        }

        for (List<ExamSession> slotSessions : sessionsBySlot.values()) {
            ExamSession sample = slotSessions.get(0);
            LocalDate date = sample.getExamDate();
            int slot = sample.getTimeSlot();
            int requiredProctors = slotSessions.stream()
                    .mapToInt(ExamStaffingPolicy::requiredForSession).sum();

            long availableProctors = activeInvigilators.stream()
                    .filter(inv -> !busyKeys.contains(inv.getId() + "_" + date + "_" + slot))
                    .count();

            if (availableProctors < requiredProctors) {
                int deficit = (int) (requiredProctors - availableProctors);
                String affected = slotSessions.stream().map(ExamSession::getSubject).filter(java.util.Objects::nonNull)
                        .map(Subject::getSubjectCode).filter(java.util.Objects::nonNull).filter(code -> !code.isBlank())
                        .distinct().sorted().collect(java.util.stream.Collectors.joining(", "));
                String code = sample.getSubject() != null ? sample.getSubject().getSubjectCode() : "SLOT_" + slot;
                String name = sample.getSubject() != null ? sample.getSubject().getSubjectName() : "Ca thi " + slot;
                items.add(BottleneckItemDTO.builder()
                        .severity(SEVERITY_ERROR)
                        .category("PROCTOR")
                        .subjectCode(code)
                        .subjectName(name)
                        .examDate(date)
                        .slot(slot)
                        .deficitCount(deficit)
                        .deficitUnit("giám thị rảnh trong ca")
                        .slotLabel("Ca " + slot + " - " + date)
                        .message("Ca " + slot + " ngày " + date + " cần " + requiredProctors
                                + " giám thị cho " + slotSessions.size() + " phòng nhưng chỉ có "
                                + availableProctors + " giảng viên rảnh (thiếu " + deficit + ")."
                                + (affected.isEmpty() ? "" : " Môn bị ảnh hưởng: " + affected + "."))
                        .recommendation("Điều chuyển bớt môn sang ca khác hoặc bổ sung "
                                + deficit + " giám thị rảnh trong khung giờ này (HC-04, HC-05).")
                        .targetRoute(focusRoute(sample, null))
                        .build());
            }
        }
    }

    /** Additive deep link: room overflow targets its cell; staffing shortages target the occupied slot. */
    private String focusRoute(ExamSession session, Long roomId) {
        String route = "/dashboard/schedule-matrix";
        if (session.getExamSchedule() == null || session.getExamSchedule().getId() == null
                || session.getExamDate() == null) {
            return route;
        }
        String query = "?scheduleId=" + session.getExamSchedule().getId()
                + "&focusDate=" + session.getExamDate() + "&focusSlot=" + session.getTimeSlot();
        return route + query + (roomId == null ? "" : "&focusRoomId=" + roomId);
    }

    private List<Room> filterActiveRooms(List<Room> rooms, List<Long> allowedIds) {
        Set<Long> allowed = (allowedIds == null || allowedIds.isEmpty()) ? null : new HashSet<>(allowedIds);
        return rooms.stream()
                .filter(r -> r.isActive() && r.getCapacity() > 0)
                .filter(r -> allowed == null || allowed.contains(r.getId()))
                .toList();
    }

    private List<Subject> filterSubjects(List<Subject> subjects, List<Long> allowedIds) {
        if (allowedIds == null || allowedIds.isEmpty()) {
            return subjects;
        }
        Set<Long> allowed = new HashSet<>(allowedIds);
        return subjects.stream().filter(s -> allowed.contains(s.getId())).toList();
    }

    private List<ExamSession> loadScopedActiveSessions(
            ScheduleRequestDTO req,
            LocalDate startDate,
            LocalDate endDate
    ) {
        List<ExamSession> candidateSessions;
        if (req != null && req.getAcademicTerm() != null && !req.getAcademicTerm().isBlank()) {
            List<ExamSchedule> termSchedules = safeList(examScheduleRepository.findAllByAcademicTerm(req.getAcademicTerm()));
            if (!termSchedules.isEmpty()) {
                candidateSessions = new ArrayList<>();
                for (ExamSchedule schedule : termSchedules) {
                    if (isInactiveSchedule(schedule) || schedule.getId() == null) {
                        continue;
                    }
                    candidateSessions.addAll(safeList(examSessionRepository.findByExamScheduleId(schedule.getId())));
                }
                return filterSessionsByDateRange(candidateSessions, startDate, endDate);
            }
        }
        candidateSessions = safeList(examSessionRepository.findAll()).stream()
                .filter(s -> !isInactiveSchedule(s.getExamSchedule()))
                .toList();
        return filterSessionsByDateRange(candidateSessions, startDate, endDate);
    }

    private boolean isInactiveSchedule(ExamSchedule schedule) {
        if (schedule == null || schedule.getStatus() == null) {
            return false;
        }
        return INACTIVE_SCHEDULE_STATUSES.contains(schedule.getStatus().trim().toUpperCase(Locale.ROOT));
    }

    private List<ExamSession> filterSessionsByDateRange(
            List<ExamSession> sessions,
            LocalDate startDate,
            LocalDate endDate
    ) {
        if (startDate == null || endDate == null) {
            return sessions;
        }
        return sessions.stream()
                .filter(s -> s.getExamDate() != null
                        && !s.getExamDate().isBefore(startDate)
                        && !s.getExamDate().isAfter(endDate))
                .toList();
    }


    private int countAvailableExamDays(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null || startDate.isAfter(endDate)) {
            return 1;
        }
        int days = 0;
        LocalDate cursor = startDate;
        while (!cursor.isAfter(endDate)) {
            if (cursor.getDayOfWeek() != DayOfWeek.SUNDAY) {
                days++;
            }
            cursor = cursor.plusDays(1);
        }
        return Math.max(1, days);
    }

    private <T> List<T> safeList(List<T> list) {
        return list == null ? Collections.emptyList() : list;
    }
}
