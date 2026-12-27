package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.dto.SubjectClusterItemDTO;
import com.ess.modules.constraint.dto.SubjectClusterTreeDTO;
import com.ess.modules.student.entity.Subject;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

public interface SubjectClusteringService {

    String CLUSTER_GENERAL = "GENERAL_COURSES";
    String CLUSTER_MAJOR = "MAJOR_COURSES";
    String TYPE_GENERAL = "GENERAL";
    String TYPE_SPECIALIZED = "SPECIALIZED";

    Map<String, List<Subject>> clusterSubjects(List<Subject> subjects);

    Map<String, List<Subject>> groupSpecializedByFaculty(List<Subject> subjects);

    List<List<Subject>> buildParallelFacultySlots(List<Subject> specializedSubjects);

    Map<String, List<LocalDate>> allocateTimeWindows(LocalDate startDate, LocalDate endDate);

    Map<String, List<LocalDate>> allocateTimeWindows(LocalDate startDate, LocalDate endDate, Set<LocalDate> holidays);

    Map<String, List<ExamTimeSlot>> allocateExamTimeSlots(
            LocalDate startDate,
            LocalDate endDate,
            Set<LocalDate> holidays,
            List<Integer> activeSlots,
            int durationMinutes,
            int bufferMinutes
    );

    SubjectClusterTreeDTO getSubjectClusters();

    SubjectClusterTreeDTO updateSubjectClusters(List<SubjectClusterItemDTO> items);
}
