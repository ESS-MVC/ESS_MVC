package com.ess.modules.report.service;

import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.report.dto.*;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.Subject;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ReportServiceImpl implements ReportService {

    private final ExamScheduleRepository examScheduleRepository;
    private final ExamSessionRepository examSessionRepository;
    private final RoomRepository roomRepository;
    private final InvigilatorRepository invigilatorRepository;

    @Override
    @Transactional(readOnly = true)
    public ReportOverviewDTO getOverview(Long scheduleId, String building, LocalDate fromDate, LocalDate toDate) {
        ExamSchedule schedule = resolveSchedule(scheduleId);
        List<ExamSession> rawSessions = schedule != null
                ? examSessionRepository.findByExamScheduleId(schedule.getId())
                : examSessionRepository.findAll();

        List<ExamSession> sessions = filterSessions(rawSessions, building, fromDate, toDate);
        List<Room> activeRooms = roomRepository.findAll().stream().filter(Room::isActive).toList();
        List<Invigilator> activeInvigilators = invigilatorRepository.findAll().stream()
                .filter(Invigilator::isActive)
                .toList();

        int totalStudentTurns = sessions.stream().mapToInt(this::studentCount).sum();
        int usedRoomsCount = (int) sessions.stream()
                .map(ExamSession::getRoom)
                .filter(Objects::nonNull)
                .map(Room::getId)
                .filter(Objects::nonNull)
                .distinct()
                .count();

        int practicalLabSessions = (int) sessions.stream()
                .filter(s -> s.getRoom() != null && "LAB".equalsIgnoreCase(s.getRoom().getRoomType())).count();
        int computerRoomSessions = (int) sessions.stream()
                .filter(s -> s.getRoom() != null && "COMPUTER_ROOM".equalsIgnoreCase(s.getRoom().getRoomType())).count();
        int labSessions = practicalLabSessions + computerRoomSessions;
        int theorySessions = (int) sessions.stream()
                .filter(s -> s.getRoom() != null && ("STANDARD".equalsIgnoreCase(s.getRoom().getRoomType())
                        || "THEORY".equalsIgnoreCase(s.getRoom().getRoomType())))
                .count();
        int drawingSessions = (int) sessions.stream()
                .filter(s -> s.getRoom() != null && "DRAWING".equalsIgnoreCase(s.getRoom().getRoomType()))
                .count();
        int otherRoomSessions = sessions.size() - theorySessions - labSessions - drawingSessions;

        double avgUtilization = computeAverageUtilization(sessions);
        List<BuildingUtilizationDTO> buildingStats = buildBuildingStats(sessions);
        List<DailySlotStatDTO> dailySlotStats = buildDailySlotStats(sessions);
        List<InvigilatorWorkloadDTO> workload = buildInvigilatorWorkload(sessions, activeInvigilators);
        double deviation = computeLoadDeviation(workload);
        List<TopSubjectStatDTO> topSubjects = buildTopSubjects(sessions);

        return ReportOverviewDTO.builder()
                .scheduleId(schedule != null ? schedule.getId() : null)
                .academicTerm(schedule != null ? schedule.getAcademicTerm() : "Tất cả học kỳ")
                .totalSessions(sessions.size())
                .totalStudentTurns(totalStudentTurns)
                .usedRoomsCount(usedRoomsCount)
                .totalActiveRoomsCount(activeRooms.size())
                .averageRoomUtilization(round1(avgUtilization))
                .activeInvigilatorsCount(activeInvigilators.size())
                .invigilatorLoadDeviation(round2(deviation))
                .theorySessionsCount(theorySessions)
                .labSessionsCount(labSessions)
                .practicalLabSessionsCount(practicalLabSessions)
                .computerRoomSessionsCount(computerRoomSessions)
                .drawingSessionsCount(drawingSessions)
                .otherRoomSessionsCount(otherRoomSessions)
                .buildingStats(buildingStats)
                .dailySlotStats(dailySlotStats)
                .invigilatorWorkload(workload)
                .topSubjects(topSubjects)
                .build();
    }

    private ExamSchedule resolveSchedule(Long scheduleId) {
        if (scheduleId != null) {
            return examScheduleRepository.findById(scheduleId)
                    .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phương án lịch thi với mã: " + scheduleId));
        }
        return examScheduleRepository.findAll().stream()
                .max(Comparator.comparing(ExamSchedule::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .orElse(null);
    }

    private List<ExamSession> filterSessions(
            List<ExamSession> sessions,
            String building,
            LocalDate fromDate,
            LocalDate toDate
    ) {
        return sessions.stream()
                .filter(s -> !StringUtils.hasText(building)
                        || "ALL".equalsIgnoreCase(building)
                        || (s.getRoom() != null && building.equalsIgnoreCase(s.getRoom().getBuilding())))
                .filter(s -> fromDate == null || (s.getExamDate() != null && !s.getExamDate().isBefore(fromDate)))
                .filter(s -> toDate == null || (s.getExamDate() != null && !s.getExamDate().isAfter(toDate)))
                .toList();
    }

    private List<BuildingUtilizationDTO> buildBuildingStats(List<ExamSession> sessions) {
        Map<String, List<ExamSession>> byBuilding = new TreeMap<>();
        for (ExamSession session : sessions) {
            String b = (session.getRoom() != null && StringUtils.hasText(session.getRoom().getBuilding()))
                    ? session.getRoom().getBuilding()
                    : "Khác";
            byBuilding.computeIfAbsent(b, k -> new ArrayList<>()).add(session);
        }

        List<BuildingUtilizationDTO> result = new ArrayList<>();
        for (Map.Entry<String, List<ExamSession>> entry : byBuilding.entrySet()) {
            List<ExamSession> list = entry.getValue();
            int usedRooms = (int) list.stream()
                    .map(ExamSession::getRoom)
                    .filter(Objects::nonNull)
                    .map(Room::getId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .count();
            int totalCap = list.stream()
                    .map(ExamSession::getRoom)
                    .filter(Objects::nonNull)
                    .mapToInt(Room::getCapacity)
                    .sum();
            result.add(BuildingUtilizationDTO.builder()
                    .building(entry.getKey())
                    .usedRooms(usedRooms)
                    .totalSessions(list.size())
                    .totalCapacity(totalCap)
                    .averageUtilization(round1(computeAverageUtilization(list)))
                    .build());
        }
        return result;
    }

    private List<DailySlotStatDTO> buildDailySlotStats(List<ExamSession> sessions) {
        Map<LocalDate, List<ExamSession>> byDate = new TreeMap<>();
        for (ExamSession session : sessions) {
            if (session.getExamDate() != null) {
                byDate.computeIfAbsent(session.getExamDate(), k -> new ArrayList<>()).add(session);
            }
        }

        List<DailySlotStatDTO> result = new ArrayList<>();
        for (Map.Entry<LocalDate, List<ExamSession>> entry : byDate.entrySet()) {
            int s1 = 0, s2 = 0, s3 = 0, s4 = 0, students = 0;
            for (ExamSession session : entry.getValue()) {
                students += studentCount(session);
                switch (session.getTimeSlot()) {
                    case 1 -> s1++;
                    case 2 -> s2++;
                    case 3 -> s3++;
                    case 4 -> s4++;
                    default -> { }
                }
            }
            result.add(DailySlotStatDTO.builder()
                    .examDate(entry.getKey())
                    .slot1Count(s1)
                    .slot2Count(s2)
                    .slot3Count(s3)
                    .slot4Count(s4)
                    .totalSessions(entry.getValue().size())
                    .totalStudents(students)
                    .build());
        }
        return result;
    }

    private List<InvigilatorWorkloadDTO> buildInvigilatorWorkload(
            List<ExamSession> sessions,
            List<Invigilator> activeInvigilators
    ) {
        Map<Long, Integer> assignedCount = new HashMap<>();
        Map<Long, Invigilator> invigilatorMap = new LinkedHashMap<>();
        for (Invigilator inv : activeInvigilators) {
            invigilatorMap.put(inv.getId(), inv);
        }
        for (ExamSession session : sessions) {
            if (session.getInvigilators() == null) continue;
            for (Invigilator inv : session.getInvigilators()) {
                if (inv != null && inv.getId() != null) {
                    invigilatorMap.putIfAbsent(inv.getId(), inv);
                    assignedCount.merge(inv.getId(), 1, Integer::sum);
                }
            }
        }

        return invigilatorMap.values().stream()
                .map(inv -> {
                    int assigned = assignedCount.getOrDefault(inv.getId(), 0);
                    int maxSlots = Math.max(1, inv.getMaxDutySlots());
                    double pct = round1((assigned * 100.0) / maxSlots);
                    String status = assigned > maxSlots
                            ? "OVERLOADED"
                            : (pct < 50.0 ? "UNDERLOADED" : "BALANCED");
                    return InvigilatorWorkloadDTO.builder()
                            .invigilatorId(inv.getId())
                            .teacherCode(inv.getTeacherCode())
                            .fullName(inv.getFullName())
                            .assignedSessions(assigned)
                            .maxDutySlots(inv.getMaxDutySlots())
                            .loadPercentage(pct)
                            .workloadStatus(status)
                            .build();
                })
                .sorted(Comparator.comparingDouble(InvigilatorWorkloadDTO::getLoadPercentage).reversed())
                .toList();
    }

    private List<TopSubjectStatDTO> buildTopSubjects(List<ExamSession> sessions) {
        Map<Long, List<ExamSession>> bySubject = new HashMap<>();
        for (ExamSession session : sessions) {
            if (session.getSubject() != null && session.getSubject().getId() != null) {
                bySubject.computeIfAbsent(session.getSubject().getId(), k -> new ArrayList<>()).add(session);
            }
        }
        return bySubject.values().stream()
                .map(list -> {
                    Subject subject = list.get(0).getSubject();
                    int totalStudents = list.stream().mapToInt(this::studentCount).sum();
                    return TopSubjectStatDTO.builder()
                            .subjectId(subject.getId())
                            .subjectCode(subject.getSubjectCode())
                            .subjectName(subject.getSubjectName())
                            .roomCount(list.size())
                            .totalStudents(totalStudents)
                            .build();
                })
                .sorted(Comparator.comparingInt(TopSubjectStatDTO::getTotalStudents).reversed())
                .limit(10)
                .toList();
    }

    private double computeAverageUtilization(List<ExamSession> sessions) {
        double sum = 0.0;
        int valid = 0;
        for (ExamSession session : sessions) {
            if (session.getRoom() == null || session.getRoom().getCapacity() <= 0) continue;
            sum += (studentCount(session) * 100.0) / session.getRoom().getCapacity();
            valid++;
        }
        return valid == 0 ? 0.0 : sum / valid;
    }

    private double computeLoadDeviation(List<InvigilatorWorkloadDTO> workload) {
        if (workload.size() <= 1) return 0.0;
        double mean = workload.stream().mapToInt(InvigilatorWorkloadDTO::getAssignedSessions).average().orElse(0.0);
        double variance = workload.stream()
                .mapToDouble(w -> Math.pow(w.getAssignedSessions() - mean, 2))
                .average()
                .orElse(0.0);
        return Math.sqrt(variance);
    }

    private int studentCount(ExamSession session) {
        return session.getRegistrations() == null ? 0 : session.getRegistrations().size();
    }

    private boolean isLabRoom(String roomType) {
        return "LAB".equalsIgnoreCase(roomType) || "COMPUTER_ROOM".equalsIgnoreCase(roomType);
    }

    private double round1(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    private double round2(double val) {
        return Math.round(val * 100.0) / 100.0;
    }
}
