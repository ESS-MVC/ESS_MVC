package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.dto.SubjectClusterItemDTO;
import com.ess.modules.constraint.dto.SubjectClusterTreeDTO;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SubjectClusteringServiceTest {

    @Mock
    private SubjectRepository subjectRepository;

    @InjectMocks
    private SubjectClusteringServiceImpl clusteringService;

    private Subject trietHoc;
    private Subject toanCaoCap;
    private Subject javaProgramming;
    private Subject artificialIntelligence;
    private Subject macroEconomics;
    private Subject pedagogy;

    @BeforeEach
    void setUp() {
        trietHoc = Subject.builder()
                .id(1L).subjectCode("1050273").subjectName("Triết học Mác-Lênin")
                .faculty("Chung").isGeneral(true).targetWeek(1).build();
        toanCaoCap = Subject.builder()
                .id(2L).subjectCode("1010011").subjectName("Toán cao cấp")
                .faculty("Khoa Toán - Thống kê").isGeneral(true).targetWeek(1).build();
        javaProgramming = Subject.builder()
                .id(3L).subjectCode("1050101").subjectName("Lập trình Java")
                .faculty("Khoa CNTT").isGeneral(false).targetWeek(2).build();
        artificialIntelligence = Subject.builder()
                .id(4L).subjectCode("1050202").subjectName("Trí tuệ nhân tạo")
                .faculty("Khoa CNTT").isGeneral(false).targetWeek(2).build();
        macroEconomics = Subject.builder()
                .id(5L).subjectCode("2010101").subjectName("Kinh tế vĩ mô")
                .faculty("Khoa Kinh tế").isGeneral(false).targetWeek(2).build();
        pedagogy = Subject.builder()
                .id(6L).subjectCode("3010101").subjectName("Tâm lý học giáo dục")
                .faculty("Khoa Sư phạm").isGeneral(false).targetWeek(3).build();
    }

    @Test
    @DisplayName("ESS-35: Phân cụm chính xác danh mục môn Đại cương và Chuyên ngành")
    void clusterSubjects_SplitsGeneralAndMajorAccurately() {
        Map<String, List<Subject>> clusters = clusteringService.clusterSubjects(
                Arrays.asList(trietHoc, toanCaoCap, javaProgramming, artificialIntelligence)
        );

        assertEquals(2, clusters.get(SubjectClusteringService.CLUSTER_GENERAL).size());
        assertEquals(2, clusters.get(SubjectClusteringService.CLUSTER_MAJOR).size());
        assertTrue(clusters.get(SubjectClusteringService.CLUSTER_GENERAL).containsAll(List.of(trietHoc, toanCaoCap)));
        assertTrue(clusters.get(SubjectClusteringService.CLUSTER_MAJOR).containsAll(List.of(javaProgramming, artificialIntelligence)));
    }

    @Test
    @DisplayName("ESS-35: Xử lý danh sách môn học null hoặc rỗng an toàn")
    void clusterSubjects_HandlesNullAndEmptySafely() {
        Map<String, List<Subject>> nullResult = clusteringService.clusterSubjects(null);
        Map<String, List<Subject>> emptyResult = clusteringService.clusterSubjects(Collections.emptyList());

        assertTrue(nullResult.get(SubjectClusteringService.CLUSTER_GENERAL).isEmpty());
        assertTrue(nullResult.get(SubjectClusteringService.CLUSTER_MAJOR).isEmpty());
        assertTrue(emptyResult.get(SubjectClusteringService.CLUSTER_GENERAL).isEmpty());
        assertTrue(emptyResult.get(SubjectClusteringService.CLUSTER_MAJOR).isEmpty());
    }

    @Test
    @DisplayName("ESS-35: Gom nhóm môn chuyên ngành theo từng Khoa và mặc định Chung nếu thiếu khoa")
    void groupSpecializedByFaculty_GroupsByFacultyAndDefaultsBlank() {
        Subject missingFaculty = Subject.builder()
                .id(7L).subjectCode("9990001").subjectName("Môn tự chọn")
                .faculty("   ").isGeneral(false).build();

        Map<String, List<Subject>> byFaculty = clusteringService.groupSpecializedByFaculty(
                List.of(trietHoc, javaProgramming, artificialIntelligence, macroEconomics, missingFaculty)
        );

        assertEquals(3, byFaculty.size());
        assertEquals(2, byFaculty.get("Khoa CNTT").size());
        assertEquals(1, byFaculty.get("Khoa Kinh tế").size());
        assertEquals(1, byFaculty.get("Chung").size());
    }

    @Test
    @DisplayName("ESS-35: Xếp đồng thời nhiều môn khác Khoa trong cùng 1 ca thi (không trùng Khoa trong 1 batch)")
    void buildParallelFacultySlots_SchedulesDistinctFacultiesConcurrently() {
        List<List<Subject>> batches = clusteringService.buildParallelFacultySlots(
                List.of(javaProgramming, artificialIntelligence, macroEconomics, pedagogy)
        );

        assertEquals(2, batches.size());
        assertEquals(3, batches.get(0).size());
        assertEquals(1, batches.get(1).size());

        for (List<Subject> batch : batches) {
            Set<String> facultiesInSlot = new HashSet<>();
            for (Subject subject : batch) {
                assertTrue(facultiesInSlot.add(subject.getFaculty()),
                        "Không được xếp 2 môn cùng Khoa trong cùng 1 batch song song");
            }
        }
    }

    @Test
    @DisplayName("ESS-35: Phân bổ khung thời gian Tuần 1 (6 ngày) cho Đại cương, Tuần 2-3 cho Chuyên ngành, bỏ Chủ nhật")
    void allocateTimeWindows_AssignsWeek1GeneralAndWeek2PlusMajorExcludingSundays() {
        LocalDate start = LocalDate.of(2026, 12, 1);
        LocalDate end = LocalDate.of(2026, 12, 20);

        Map<String, List<LocalDate>> windowMap = clusteringService.allocateTimeWindows(start, end);

        List<LocalDate> generalDates = windowMap.get(SubjectClusteringService.CLUSTER_GENERAL);
        List<LocalDate> majorDates = windowMap.get(SubjectClusteringService.CLUSTER_MAJOR);

        assertEquals(6, generalDates.size());
        assertEquals(11, majorDates.size());
        assertTrue(generalDates.stream().noneMatch(d -> d.getDayOfWeek() == DayOfWeek.SUNDAY));
        assertTrue(majorDates.stream().noneMatch(d -> d.getDayOfWeek() == DayOfWeek.SUNDAY));
        assertTrue(generalDates.get(generalDates.size() - 1).isBefore(majorDates.get(0)));
    }

    @Test
    @DisplayName("ESS-35: Phân bổ khung ngày thi loại trừ cả Chủ nhật và các ngày lễ")
    void allocateTimeWindows_ExcludesSundaysAndHolidays() {
        LocalDate start = LocalDate.of(2026, 12, 1);
        LocalDate end = LocalDate.of(2026, 12, 20);
        Set<LocalDate> holidays = Set.of(
                LocalDate.of(2026, 12, 3),
                LocalDate.of(2026, 12, 15)
        );

        Map<String, List<LocalDate>> windowMap = clusteringService.allocateTimeWindows(start, end, holidays);

        List<LocalDate> generalDates = windowMap.get(SubjectClusteringService.CLUSTER_GENERAL);
        List<LocalDate> majorDates = windowMap.get(SubjectClusteringService.CLUSTER_MAJOR);

        assertEquals(6, generalDates.size());
        assertEquals(9, majorDates.size());
        assertFalse(generalDates.contains(LocalDate.of(2026, 12, 3)));
        assertFalse(majorDates.contains(LocalDate.of(2026, 12, 15)));
        assertEquals(LocalDate.of(2026, 12, 8), generalDates.get(generalDates.size() - 1));
    }

    @Test
    @DisplayName("ESS-35: Phân bổ khung thời gian trả rỗng khi ngày bắt đầu > ngày kết thúc hoặc null")
    void allocateTimeWindows_ReturnsEmptyWhenDateRangeInvalid() {
        Map<String, List<LocalDate>> reversed = clusteringService.allocateTimeWindows(
                LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 1), Collections.emptySet()
        );
        Map<String, List<LocalDate>> nullDates = clusteringService.allocateTimeWindows(null, null, null);

        assertTrue(reversed.get(SubjectClusteringService.CLUSTER_GENERAL).isEmpty());
        assertTrue(reversed.get(SubjectClusteringService.CLUSTER_MAJOR).isEmpty());
        assertTrue(nullDates.get(SubjectClusteringService.CLUSTER_GENERAL).isEmpty());
        assertTrue(nullDates.get(SubjectClusteringService.CLUSTER_MAJOR).isEmpty());
    }

    @Test
    @DisplayName("ESS-35: Sinh danh sách ExamTimeSlot theo từng tuần (Tuần 1 vs Tuần 2-3) kèm thời lượng & buffer")
    void allocateExamTimeSlots_GeneratesSlotsWithWeekNumbersAndExcludesHolidays() {
        LocalDate start = LocalDate.of(2026, 12, 7);
        LocalDate end = LocalDate.of(2026, 12, 26);
        Set<LocalDate> holidays = Set.of(LocalDate.of(2026, 12, 10));

        Map<String, List<ExamTimeSlot>> slotMap = clusteringService.allocateExamTimeSlots(
                start, end, holidays, List.of(1, 2, 3, 4), 90, 20
        );

        List<ExamTimeSlot> generalSlots = slotMap.get(SubjectClusteringService.CLUSTER_GENERAL);
        List<ExamTimeSlot> majorSlots = slotMap.get(SubjectClusteringService.CLUSTER_MAJOR);

        assertEquals(24, generalSlots.size());
        assertTrue(generalSlots.stream().allMatch(s -> s.getWeekNumber() == 1
                && SubjectClusteringService.TYPE_GENERAL.equals(s.getClusterType())
                && s.getDurationMinutes() == 90
                && s.getBufferMinutes() == 20));
        assertTrue(generalSlots.stream().noneMatch(s -> s.getExamDate().equals(LocalDate.of(2026, 12, 10))));
        assertTrue(generalSlots.stream().noneMatch(s -> s.getExamDate().getDayOfWeek() == DayOfWeek.SUNDAY));

        assertFalse(majorSlots.isEmpty());
        assertTrue(majorSlots.stream().allMatch(s -> s.getWeekNumber() >= 2
                && SubjectClusteringService.TYPE_SPECIALIZED.equals(s.getClusterType())));
        assertTrue(majorSlots.stream().anyMatch(s -> s.getWeekNumber() == 3));
    }

    @Test
    @DisplayName("ESS-169: getSubjectClusters trả về cây phân cụm Đại cương vs Chuyên ngành theo Khoa và nhóm song song")
    void getSubjectClusters_ReturnsStructuredTreeFromDatabase() {
        when(subjectRepository.findAll(any(Sort.class)))
                .thenReturn(List.of(trietHoc, toanCaoCap, javaProgramming, artificialIntelligence, macroEconomics, pedagogy));

        SubjectClusterTreeDTO tree = clusteringService.getSubjectClusters();

        assertEquals(6, tree.getTotalSubjects());
        assertEquals(2, tree.getGeneralCount());
        assertEquals(4, tree.getSpecializedCount());
        assertEquals(2, tree.getGeneralSubjects().size());
        assertEquals(3, tree.getSpecializedByFaculty().size());
        assertEquals(2, tree.getSpecializedByFaculty().get("Khoa CNTT").size());
        assertEquals(2, tree.getParallelSlotGroups().size());
        assertEquals(3, tree.getParallelSlotGroups().get(0).size());
    }

    @Test
    @DisplayName("ESS-169: updateSubjectClusters cập nhật phân cụm và targetWeek bằng batch findAllById lưu xuống DB")
    void updateSubjectClusters_PersistsChangesToDatabase() {
        when(subjectRepository.findAllById(anyCollection())).thenReturn(List.of(javaProgramming, trietHoc));
        when(subjectRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(subjectRepository.findAll(any(Sort.class))).thenReturn(List.of(trietHoc, javaProgramming));

        List<SubjectClusterItemDTO> updates = List.of(
                SubjectClusterItemDTO.builder().id(3L).cluster("GENERAL").targetWeek(1).build(),
                SubjectClusterItemDTO.builder().id(1L).cluster("SPECIALIZED").targetWeek(2).build()
        );

        SubjectClusterTreeDTO updated = clusteringService.updateSubjectClusters(updates);

        assertTrue(javaProgramming.isGeneral());
        assertEquals(1, javaProgramming.getTargetWeek());
        assertFalse(trietHoc.isGeneral());
        assertEquals(2, trietHoc.getTargetWeek());
        verify(subjectRepository, times(1)).findAllById(anyCollection());
        verify(subjectRepository, never()).findById(anyLong());
        verify(subjectRepository, times(1)).saveAll(anyList());
        assertEquals(1, updated.getGeneralCount());
        assertEquals(1, updated.getSpecializedCount());
    }

    @Test
    @DisplayName("ESS-169: updateSubjectClusters ném BusinessException khi loại cụm hoặc targetWeek không hợp lệ")
    void updateSubjectClusters_ThrowsBusinessExceptionOnInvalidClusterOrWeek() {
        List<SubjectClusterItemDTO> invalidCluster = List.of(
                SubjectClusterItemDTO.builder().id(1L).cluster("INVALID_TYPE").targetWeek(1).build()
        );
        List<SubjectClusterItemDTO> invalidWeek = List.of(
                SubjectClusterItemDTO.builder().id(1L).cluster("GENERAL").targetWeek(0).build()
        );

        assertThrows(BusinessException.class, () -> clusteringService.updateSubjectClusters(invalidCluster));
        assertThrows(BusinessException.class, () -> clusteringService.updateSubjectClusters(invalidWeek));
        verify(subjectRepository, never()).saveAll(anyList());
    }

    @Test
    @DisplayName("ESS-169: updateSubjectClusters ném ResourceNotFoundException khi không tìm thấy môn học")
    void updateSubjectClusters_ThrowsNotFoundWhenSubjectMissing() {
        when(subjectRepository.findAllById(anyCollection())).thenReturn(Collections.emptyList());
        List<SubjectClusterItemDTO> updates = List.of(
                SubjectClusterItemDTO.builder().id(999L).cluster("GENERAL").targetWeek(1).build()
        );

        assertThrows(ResourceNotFoundException.class, () -> clusteringService.updateSubjectClusters(updates));
        verify(subjectRepository, never()).saveAll(anyList());
    }
}
