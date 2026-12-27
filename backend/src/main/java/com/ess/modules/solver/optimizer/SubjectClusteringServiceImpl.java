package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.dto.SubjectClusterItemDTO;
import com.ess.modules.constraint.dto.SubjectClusterTreeDTO;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

@Service
@RequiredArgsConstructor
public class SubjectClusteringServiceImpl implements SubjectClusteringService {

    private static final int GENERAL_WEEK_DAYS = 6;
    private static final String DEFAULT_FACULTY = "Chung";
    private static final List<Integer> DEFAULT_SLOTS = List.of(1, 2, 3, 4);

    private final SubjectRepository subjectRepository;

    @Override
    public Map<String, List<Subject>> clusterSubjects(List<Subject> subjects) {
        Map<String, List<Subject>> clusters = new HashMap<>();
        clusters.put(CLUSTER_GENERAL, new ArrayList<>());
        clusters.put(CLUSTER_MAJOR, new ArrayList<>());

        if (subjects == null) {
            return clusters;
        }

        for (Subject subject : subjects) {
            if (subject == null) {
                continue;
            }
            if (subject.isGeneral()) {
                clusters.get(CLUSTER_GENERAL).add(subject);
            } else {
                clusters.get(CLUSTER_MAJOR).add(subject);
            }
        }
        return clusters;
    }

    @Override
    public Map<String, List<Subject>> groupSpecializedByFaculty(List<Subject> subjects) {
        Map<String, List<Subject>> grouped = new TreeMap<>();
        if (subjects == null) {
            return grouped;
        }
        for (Subject subject : subjects) {
            if (subject == null || subject.isGeneral()) {
                continue;
            }
            String faculty = normalizeFaculty(subject.getFaculty());
            grouped.computeIfAbsent(faculty, k -> new ArrayList<>()).add(subject);
        }
        return grouped;
    }

    @Override
    public List<List<Subject>> buildParallelFacultySlots(List<Subject> specializedSubjects) {
        // Round-robin pick at most 1 subject per faculty per slot batch so distinct faculties
        // can run concurrently in separate rooms without cross-faculty proctor/student contention.
        Map<String, List<Subject>> byFaculty = groupSpecializedByFaculty(specializedSubjects);
        if (byFaculty.isEmpty()) {
            return Collections.emptyList();
        }

        Map<String, Iterator<Subject>> iterators = new LinkedHashMap<>();
        for (Map.Entry<String, List<Subject>> entry : byFaculty.entrySet()) {
            iterators.put(entry.getKey(), entry.getValue().iterator());
        }

        List<List<Subject>> batches = new ArrayList<>();
        boolean hasRemaining = true;
        while (hasRemaining) {
            hasRemaining = false;
            List<Subject> batch = new ArrayList<>();
            for (Iterator<Subject> it : iterators.values()) {
                if (it.hasNext()) {
                    batch.add(it.next());
                    if (it.hasNext()) {
                        hasRemaining = true;
                    }
                }
            }
            if (!batch.isEmpty()) {
                batches.add(batch);
            }
        }
        return batches;
    }

    @Override
    public Map<String, List<LocalDate>> allocateTimeWindows(LocalDate startDate, LocalDate endDate) {
        return allocateTimeWindows(startDate, endDate, Collections.emptySet());
    }

    @Override
    public Map<String, List<LocalDate>> allocateTimeWindows(
            LocalDate startDate,
            LocalDate endDate,
            Set<LocalDate> holidays
    ) {
        Map<String, List<LocalDate>> windowMap = new HashMap<>();
        List<LocalDate> generalDates = new ArrayList<>();
        List<LocalDate> majorDates = new ArrayList<>();
        windowMap.put(CLUSTER_GENERAL, generalDates);
        windowMap.put(CLUSTER_MAJOR, majorDates);

        if (startDate == null || endDate == null || startDate.isAfter(endDate)) {
            return windowMap;
        }

        Set<LocalDate> excluded = holidays == null ? Collections.emptySet() : holidays;
        LocalDate current = startDate;
        int validDayCount = 0;

        while (!current.isAfter(endDate)) {
            if (current.getDayOfWeek() != DayOfWeek.SUNDAY && !excluded.contains(current)) {
                validDayCount++;
                if (validDayCount <= GENERAL_WEEK_DAYS) {
                    generalDates.add(current);
                } else {
                    majorDates.add(current);
                }
            }
            current = current.plusDays(1);
        }

        return windowMap;
    }

    @Override
    public Map<String, List<ExamTimeSlot>> allocateExamTimeSlots(
            LocalDate startDate,
            LocalDate endDate,
            Set<LocalDate> holidays,
            List<Integer> activeSlots,
            int durationMinutes,
            int bufferMinutes
    ) {
        Map<String, List<ExamTimeSlot>> result = new HashMap<>();
        List<ExamTimeSlot> generalSlots = new ArrayList<>();
        List<ExamTimeSlot> majorSlots = new ArrayList<>();
        result.put(CLUSTER_GENERAL, generalSlots);
        result.put(CLUSTER_MAJOR, majorSlots);

        Map<String, List<LocalDate>> windows = allocateTimeWindows(startDate, endDate, holidays);
        List<Integer> slotsToUse = (activeSlots == null || activeSlots.isEmpty()) ? DEFAULT_SLOTS : activeSlots;

        int dayIndex = 0;
        for (LocalDate date : windows.get(CLUSTER_GENERAL)) {
            dayIndex++;
            int weekNumber = ((dayIndex - 1) / GENERAL_WEEK_DAYS) + 1;
            for (Integer slotNumber : slotsToUse) {
                generalSlots.add(ExamTimeSlot.builder()
                        .examDate(date)
                        .slotNumber(slotNumber)
                        .durationMinutes(durationMinutes)
                        .bufferMinutes(bufferMinutes)
                        .weekNumber(weekNumber)
                        .clusterType(TYPE_GENERAL)
                        .build());
            }
        }

        for (LocalDate date : windows.get(CLUSTER_MAJOR)) {
            dayIndex++;
            int weekNumber = ((dayIndex - 1) / GENERAL_WEEK_DAYS) + 1;
            for (Integer slotNumber : slotsToUse) {
                majorSlots.add(ExamTimeSlot.builder()
                        .examDate(date)
                        .slotNumber(slotNumber)
                        .durationMinutes(durationMinutes)
                        .bufferMinutes(bufferMinutes)
                        .weekNumber(weekNumber)
                        .clusterType(TYPE_SPECIALIZED)
                        .build());
            }
        }

        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public SubjectClusterTreeDTO getSubjectClusters() {
        List<Subject> allSubjects = subjectRepository.findAll(Sort.by("subjectCode").ascending());
        return buildClusterTree(allSubjects);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SubjectClusterTreeDTO updateSubjectClusters(List<SubjectClusterItemDTO> items) {
        if (items == null || items.isEmpty()) {
            return getSubjectClusters();
        }

        List<Long> subjectIds = new ArrayList<>(items.size());
        for (SubjectClusterItemDTO item : items) {
            if (item == null || item.getId() == null) {
                throw new BusinessException("Thiếu ID môn học khi cập nhật phân cụm");
            }
            String cluster = item.getCluster() == null ? "" : item.getCluster().trim().toUpperCase(Locale.ROOT);
            if (!TYPE_GENERAL.equals(cluster) && !TYPE_SPECIALIZED.equals(cluster)) {
                throw new BusinessException("Loại phân cụm không hợp lệ: " + item.getCluster()
                        + " (chỉ chấp nhận GENERAL hoặc SPECIALIZED)");
            }
            if (item.getTargetWeek() < 1) {
                throw new BusinessException("Tuần thi dự kiến phải lớn hơn hoặc bằng 1");
            }
            subjectIds.add(item.getId());
        }

        Map<Long, Subject> existingById = new HashMap<>();
        for (Subject subject : subjectRepository.findAllById(subjectIds)) {
            existingById.put(subject.getId(), subject);
        }

        List<Subject> toUpdate = new ArrayList<>(items.size());
        for (SubjectClusterItemDTO item : items) {
            Subject subject = existingById.get(item.getId());
            if (subject == null) {
                throw new ResourceNotFoundException("Không tìm thấy môn học với ID: " + item.getId());
            }
            String cluster = item.getCluster().trim().toUpperCase(Locale.ROOT);
            subject.setGeneral(TYPE_GENERAL.equals(cluster));
            subject.setTargetWeek(item.getTargetWeek());
            toUpdate.add(subject);
        }

        subjectRepository.saveAll(toUpdate);
        return getSubjectClusters();
    }

    private SubjectClusterTreeDTO buildClusterTree(List<Subject> subjects) {
        Map<String, List<Subject>> split = clusterSubjects(subjects);
        List<Subject> generalEntities = split.get(CLUSTER_GENERAL);
        List<Subject> specializedEntities = split.get(CLUSTER_MAJOR);

        List<SubjectClusterItemDTO> allItems = subjects.stream().map(this::toItemDTO).toList();
        List<SubjectClusterItemDTO> generalItems = generalEntities.stream().map(this::toItemDTO).toList();

        Map<String, List<Subject>> byFaculty = groupSpecializedByFaculty(specializedEntities);
        Map<String, List<SubjectClusterItemDTO>> specializedByFaculty = new LinkedHashMap<>();
        for (Map.Entry<String, List<Subject>> entry : byFaculty.entrySet()) {
            specializedByFaculty.put(entry.getKey(), entry.getValue().stream().map(this::toItemDTO).toList());
        }

        List<List<SubjectClusterItemDTO>> parallelGroups = buildParallelFacultySlots(specializedEntities).stream()
                .map(batch -> batch.stream().map(this::toItemDTO).toList())
                .toList();

        return SubjectClusterTreeDTO.builder()
                .items(allItems)
                .generalSubjects(generalItems)
                .specializedByFaculty(specializedByFaculty)
                .parallelSlotGroups(parallelGroups)
                .totalSubjects(allItems.size())
                .generalCount(generalItems.size())
                .specializedCount(specializedEntities.size())
                .build();
    }

    private SubjectClusterItemDTO toItemDTO(Subject subject) {
        boolean general = subject.isGeneral();
        int targetWeek = subject.getTargetWeek() != null ? subject.getTargetWeek() : (general ? 1 : 2);
        return SubjectClusterItemDTO.builder()
                .id(subject.getId())
                .subjectCode(subject.getSubjectCode())
                .subjectName(subject.getSubjectName())
                .faculty(normalizeFaculty(subject.getFaculty()))
                .cluster(general ? TYPE_GENERAL : TYPE_SPECIALIZED)
                .targetWeek(targetWeek)
                .build();
    }

    private String normalizeFaculty(String faculty) {
        return (faculty == null || faculty.isBlank()) ? DEFAULT_FACULTY : faculty.trim();
    }
}
