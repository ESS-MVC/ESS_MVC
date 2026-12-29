package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ScheduleOptimizationServiceTest {

    @Mock
    private ExamScheduleRepository examScheduleRepository;

    @Mock
    private ExamSessionRepository examSessionRepository;

    @Mock
    private HardConstraintValidator hardConstraintValidator;

    @Mock
    private SubjectClusteringService subjectClusteringService;

    @Mock
    private BottleneckAnalysisService bottleneckAnalysisService;

    @Mock private SubjectRepository subjectRepository;
    @Mock private RoomRepository roomRepository;
    @Mock private InvigilatorRepository invigilatorRepository;

    private ScheduleOptimizationService optimizationService;

    private ScheduleRequestDTO requestDTO;

    @BeforeEach
    void setUp() {
        optimizationService = new ScheduleOptimizationService(examScheduleRepository, examSessionRepository,
                roomRepository, subjectRepository, invigilatorRepository, hardConstraintValidator,
                subjectClusteringService, bottleneckAnalysisService);
        requestDTO = ScheduleRequestDTO.builder()
                .academicTerm("HK1_2026_2027")
                .startDate(LocalDate.of(2026, 12, 1))
                .endDate(LocalDate.of(2026, 12, 20))
                .populationSize(1).maxGenerations(1)
                .build();
    }

    @Test
    @DisplayName("ESS-42: Kích hoạt xếp lịch ngầm thành công và trả về JobId hợp lệ")
    void testQueueAutoSchedulingSuccess() throws Exception {
        seedFeasibleResources();
        String jobId = optimizationService.queueAutoScheduling(requestDTO);
        optimizationService.getJobFuture(jobId).get(5, TimeUnit.SECONDS);

        assertNotNull(jobId);
        assertTrue(jobId.startsWith("JOB-"));

        AlgorithmResultDTO status = optimizationService.getJobStatus(jobId);
        assertNotNull(status);
        assertEquals("COMPLETED", status.getStatus());
        assertEquals(101L, status.getScheduleId());
        assertFalse(optimizationService.isTermLocked(requestDTO.getAcademicTerm()));
    }

    @Test
    @DisplayName("ESS-42: Chặn kích hoạt trùng lặp cho cùng một học kỳ đang chạy")
    void testBlockDuplicateScheduling() throws Exception {
        CountDownLatch taskStarted = new CountDownLatch(1);
        CountDownLatch allowFinish = new CountDownLatch(1);

        when(subjectRepository.findAll()).thenAnswer(invocation -> {
            taskStarted.countDown();
            allowFinish.await(5, TimeUnit.SECONDS);
            return Collections.emptyList();
        });

        String jobId = null;
        try {
            jobId = optimizationService.queueAutoScheduling(requestDTO);
            assertTrue(taskStarted.await(5, TimeUnit.SECONDS));

            assertThrows(BusinessException.class, () -> optimizationService.queueAutoScheduling(requestDTO));
            ScheduleRequestDTO sameTerm = ScheduleRequestDTO.builder()
                    .academicTerm("  hk1_2026_2027  ").startDate(requestDTO.getStartDate())
                    .endDate(requestDTO.getEndDate()).build();
            BusinessException duplicate = assertThrows(BusinessException.class,
                    () -> optimizationService.queueAutoScheduling(sameTerm));
            assertEquals(409, duplicate.getCode());
        } finally {
            allowFinish.countDown();
            if (jobId != null) {
                optimizationService.getJobFuture(jobId).get(5, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    @DisplayName("ESS-45: Tính điểm thích nghi (Fitness Score) trừ phạt khi có vi phạm ràng buộc cứng")
    void testComputeFitnessScore() {
        List<Conflict> conflicts = Collections.singletonList(
                Conflict.builder().conflictType("ROOM_DUPLICATE").isHardConstraint(true).build());

        double scoreWithViolation = optimizationService.computeFitnessScore(Collections.emptyList(), conflicts);
        double scoreClean = optimizationService.computeFitnessScore(Collections.emptyList(), Collections.emptyList());

        assertEquals(1000.0, scoreClean);
        assertEquals(900.0, scoreWithViolation, "Mỗi vi phạm bị trừ 100 điểm");
    }

    @Test
    @DisplayName("ESS-45: So sánh hai phương án lịch thi và đưa ra gợi ý phương án tối ưu")
    void testCompareSolutions() {
        ExamSchedule s1 = ExamSchedule.builder().id(1L).fitnessScore(950.0).build();
        ExamSchedule s2 = ExamSchedule.builder().id(2L).fitnessScore(800.0).build();

        when(examScheduleRepository.findById(1L)).thenReturn(Optional.of(s1));
        when(examScheduleRepository.findById(2L)).thenReturn(Optional.of(s2));

        Map<String, Object> comparison = optimizationService.compareSolutions(1L, 2L);

        assertNotNull(comparison);
        assertTrue(comparison.get("recommendedSolution").toString().contains("Phương án 1"));
    }

    @Test
    @DisplayName("ESS-44 / ESS-193: Tự động dừng Solver an toàn và giải phóng lock khi gặp Infeasible (thiếu 3 phòng máy)")
    void queueAutoScheduling_WhenInfeasibleMissing3LabRooms_StopsSafelyAndReleasesLock() throws Exception {
        BottleneckItemDTO labDeficit = BottleneckItemDTO.builder()
                .severity(BottleneckAnalysisService.SEVERITY_ERROR)
                .category("ROOM")
                .subjectCode("IT4010")
                .subjectName("Lập trình Hệ thống")
                .deficitCount(120)
                .missingRooms(3)
                .recommendation("Bổ sung thêm 3 phòng máy tính")
                .build();
        when(bottleneckAnalysisService.analyzeBottlenecks(requestDTO)).thenReturn(List.of(labDeficit));
        when(bottleneckAnalysisService.hasInfeasibleBottlenecks(List.of(labDeficit))).thenReturn(true);

        String jobId = optimizationService.queueAutoScheduling(requestDTO);
        optimizationService.getJobFuture(jobId).get(5, TimeUnit.SECONDS);

        AlgorithmResultDTO status = optimizationService.getJobStatus(jobId);
        assertEquals("INFEASIBLE", status.getStatus());
        assertEquals(1, status.getHardViolations());
        assertNotNull(status.getBottlenecks());
        assertEquals(1, status.getBottlenecks().size());
        assertEquals("IT4010", status.getBottlenecks().get(0).getSubjectCode());
        assertEquals(120, status.getBottlenecks().get(0).getDeficitCount());
        assertEquals(3, status.getBottlenecks().get(0).getMissingRooms());
        assertFalse(optimizationService.isTermLocked(requestDTO.getAcademicTerm()),
                "Lock học kỳ phải được giải phóng sau khi Solver dừng an toàn do Infeasible");
        verify(subjectRepository, never()).findAll();
    }

    @Test
    @DisplayName("getJobStatus fallback từ solver_jobs phải trả về cả scheduleId đã lưu")
    void getJobStatus_DbFallback_IncludesPersistedScheduleId() {
        com.ess.modules.solver.repository.SolverJobRepository solverJobRepo =
                mock(com.ess.modules.solver.repository.SolverJobRepository.class);
        optimizationService.setSolverJobRepository(solverJobRepo);

        com.ess.modules.solver.entity.SolverJob persisted = com.ess.modules.solver.entity.SolverJob.builder()
                .jobId("JOB-PERSISTED")
                .academicTerm("2026.1")
                .status("COMPLETED")
                .scheduleId(99L)
                .fitnessScore(96.5)
                .hardViolations(0)
                .softPenalties(1.5)
                .executionTimeMillis(120L)
                .build();
        when(solverJobRepo.findByJobId("JOB-PERSISTED")).thenReturn(Optional.of(persisted));

        AlgorithmResultDTO status = optimizationService.getJobStatus("JOB-PERSISTED");
        assertEquals("COMPLETED", status.getStatus());
        assertEquals(99L, status.getScheduleId());
        assertEquals(96.5, status.getFitnessScore());
    }

    @Test
    @DisplayName("Phát các mốc SolverProgressEvent thực tế trong vòng đời queueAutoScheduling")
    void queueAutoScheduling_publishesProgressEventsAcrossLifecycle() throws Exception {
        java.util.List<com.ess.modules.schedule.dto.SolverProgressEvent> published = new java.util.concurrent.CopyOnWriteArrayList<>();
        org.springframework.context.ApplicationEventPublisher publisher = event -> {
            if (event instanceof com.ess.modules.schedule.dto.SolverProgressEvent progressEvent) {
                published.add(progressEvent);
            }
        };
        optimizationService.setEventPublisher(publisher);
        seedFeasibleResources();

        String jobId = optimizationService.queueAutoScheduling(requestDTO);
        optimizationService.getJobFuture(jobId).get(5, TimeUnit.SECONDS);

        assertTrue(published.size() >= 3, "Phải phát nhiều mốc tiến trình từ khởi tạo tới hoàn tất");
        assertTrue(published.stream().anyMatch(e -> e.getJobId().equals(jobId) && e.getPercent() == 5));
        assertTrue(published.stream().anyMatch(e -> e.getJobId().equals(jobId) && e.getPercent() == 100 && "COMPLETED".equals(e.getStatus())));
    }

    private void seedFeasibleResources() {
        when(subjectRepository.findAll()).thenReturn(List.of(Subject.builder().id(1L).subjectCode("SYN-COURSE")
                .subjectName("Synthetic course").faculty("CNTT").isGeneral(true).examFormat("MULTIPLE_CHOICE").defaultDuration(60).expectedStudents(4).build()));
        when(roomRepository.findAll()).thenReturn(List.of(Room.builder().id(1L).roomCode("SYN-ROOM")
                .roomType("STANDARD").capacity(20).isActive(true).build()));
        when(invigilatorRepository.findAll()).thenReturn(List.of(
                Invigilator.builder().id(1L).facultyId(1L).maxDutySlots(2).isActive(true).build(),
                Invigilator.builder().id(2L).facultyId(1L).maxDutySlots(2).isActive(true).build()));
        when(examScheduleRepository.save(any(ExamSchedule.class))).thenAnswer(invocation -> {
            ExamSchedule schedule = invocation.getArgument(0);
            schedule.setId(101L);
            return schedule;
        });
    }
}
