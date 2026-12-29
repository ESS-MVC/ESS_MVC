package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.SoftConstraintEvaluator;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.entity.SolverJob;
import com.ess.modules.solver.repository.SolverJobRepository;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * ESS-187: Unit Tests & Benchmark cho Core Solver Engine, khóa trùng 409 trong DB và Crash Recovery.
 */
@ExtendWith(MockitoExtension.class)
class CoreSolverAndQueueTest {

    @Mock private ExamScheduleRepository examScheduleRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private RoomRepository roomRepository;
    @Mock private SubjectRepository subjectRepository;
    @Mock private InvigilatorRepository invigilatorRepository;
    @Mock private SubjectClusteringService subjectClusteringService;
    @Mock private SolverJobRepository solverJobRepository;
    @Mock private LecturerBusyTimeRepository lecturerBusyTimeRepository;
    @Mock private ConstraintConfigService constraintConfigService;

    private ScheduleOptimizationService service;

    @BeforeEach
    void setUp() {
        HardConstraintValidator realValidator = new HardConstraintValidator();
        var hc07 = new Hc07DepartmentPolicy();

        realValidator.setHc07DepartmentPolicy(hc07);
        SoftConstraintEvaluator realSoft = new SoftConstraintEvaluator();
        service = new ScheduleOptimizationService(
                examScheduleRepository, examSessionRepository, roomRepository,
                subjectRepository, invigilatorRepository, realValidator, subjectClusteringService
        );
        service.setSolverJobRepository(solverJobRepository);
        service.setLecturerBusyTimeRepository(lecturerBusyTimeRepository);
        service.setSoftConstraintEvaluator(realSoft);
        service.setConstraintConfigService(constraintConfigService);
        lenient().when(constraintConfigService.isHardConstraintEnabled(anyString())).thenReturn(true);
    }

    @Test
    @DisplayName("ESS-187: Core Solver xếp lịch thật vào DB thỏa 0 vi phạm HC-01..HC-09")
    void heuristicSolverGeneratesZeroHardViolationSchedule() {
        List<Subject> subjects = List.of(
                Subject.builder().id(1L).subjectCode("GEN101").subjectName("Môn đại cương QA").faculty("CNTT").isGeneral(true).examFormat("MULTIPLE_CHOICE").specialRoomRequirement("NONE").expectedStudents(35).defaultDuration(90).build(),
                Subject.builder().id(2L).subjectCode("IT201").responsibleDepartmentId(1L).subjectName("Thực hành Java").faculty("CNTT").isGeneral(false).examFormat("PRACTICAL").specialRoomRequirement("LAB").expectedStudents(30).defaultDuration(90).build()
        );
        List<Room> rooms = List.of(
                Room.builder().id(1L).roomCode("A101").capacity(45).roomType("STANDARD").isActive(true).build(),
                Room.builder().id(2L).roomCode("LAB01").capacity(40).roomType("LAB").isActive(true).build()
        );
        List<Invigilator> invs = List.of(
                Invigilator.builder().id(1L).teacherCode("GV01").fullName("GV 1").facultyId(1L).departmentId(1L).maxDutySlots(8).isActive(true).build(),
                Invigilator.builder().id(2L).teacherCode("GV02").fullName("GV 2").facultyId(1L).departmentId(1L).maxDutySlots(8).isActive(true).build(),
                Invigilator.builder().id(3L).teacherCode("GV03").fullName("GV 3").facultyId(1L).departmentId(1L).maxDutySlots(8).isActive(true).build(),
                Invigilator.builder().id(4L).teacherCode("GV04").fullName("GV 4").facultyId(1L).departmentId(1L).maxDutySlots(8).isActive(true).build()
        );

        when(subjectRepository.findAll()).thenReturn(subjects);
        when(roomRepository.findAll()).thenReturn(rooms);
        when(invigilatorRepository.findAll()).thenReturn(invs);
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        when(constraintConfigService.getSoftWeightsMap()).thenReturn(Map.of("SC-01", 8, "SC-02", 7, "SC-03", 5, "SC-04", 6, "SC-05", 6));
        when(examScheduleRepository.save(any(ExamSchedule.class))).thenAnswer(inv -> inv.getArgument(0));

        ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                .academicTerm("2026.1")
                .startDate(LocalDate.of(2026, 12, 10))
                .endDate(LocalDate.of(2026, 12, 15))
                .build();

        long t0 = System.currentTimeMillis();
        AlgorithmResultDTO result = service.runHeuristicSolver("JOB-TEST1", req);
        long elapsed = System.currentTimeMillis() - t0;

        assertEquals(0, result.getHardViolations());
        assertTrue(elapsed < 5000, "Solver phải hoàn tất rất nhanh (< 5s cho tập dữ liệu test)");

        ArgumentCaptor<ExamSchedule> captor = ArgumentCaptor.forClass(ExamSchedule.class);
        verify(examScheduleRepository).save(captor.capture());
        ExamSchedule saved = captor.getValue();
        assertEquals("DRAFT", saved.getStatus());
        assertEquals(2, saved.getExamSessions().size());
        assertEquals(Map.of("GEN101", 1, "IT201", 2),
                saved.getExamSessions().stream().collect(java.util.stream.Collectors.toMap(
                        session -> session.getSubject().getSubjectCode(),
                        session -> session.getInvigilators().size())));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void queuedSolverReportsInsufficientInputWithoutDraftOrSuccessfulCompletion(boolean hasSubject) throws Exception {
        LocalDate date = LocalDate.of(2026, 12, 10);
        String term = "EMPTY-RESOURCES";
        when(subjectRepository.findAll()).thenReturn(hasSubject
                ? List.of(Subject.builder().id(1L).subjectCode("SYN-S01").examFormat("ESSAY").build()) : List.of());
        when(roomRepository.findAll()).thenReturn(hasSubject ? List.of()
                : List.of(Room.builder().id(1L).roomCode("SYN-R01").capacity(30).isActive(true).build()));
        var request = ScheduleRequestDTO.builder().academicTerm(term).startDate(date).endDate(date).build();

        String id = service.queueAutoScheduling(request);
        service.getJobFuture(id).get(5, java.util.concurrent.TimeUnit.SECONDS);
        var result = service.getJobStatus(id);
        assertEquals("INFEASIBLE", result.getStatus());
        assertNull(result.getScheduleId());
        assertEquals(1, result.getHardViolations());
        assertEquals(List.of(hasSubject ? "NO_ACTIVE_ROOMS" : "NO_SUBJECTS"), result.getRemainingConflicts()
                .stream().map(com.ess.modules.solver.validator.Conflict::getConflictType).toList());
        assertFalse(service.isTermLocked(term));
        verify(examScheduleRepository, never()).save(any());
    }

    @Test
    void transientAdmissionReadFailureDoesNotStrandLocalTerm() throws Exception {
        LocalDate date = LocalDate.of(2026, 12, 10);
        ScheduleRequestDTO request = ScheduleRequestDTO.builder()
                .academicTerm("READ-BLOCK").startDate(date).endDate(date).build();
        when(solverJobRepository.existsByAcademicTermAndStatus("READ-BLOCK", "PROCESSING"))
                .thenThrow(new IllegalStateException("Fixture admission read failed")).thenReturn(false);
        assertThrows(IllegalStateException.class, () -> service.queueAutoScheduling(request));
        assertFalse(service.isTermLocked("  read-block "));
        String id = service.queueAutoScheduling(request);
        service.getJobFuture(id).get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertFalse(service.isTermLocked("READ-BLOCK"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void projectedEnrollmentMustFitWithoutCreatingInventedRegistrations(boolean spareRoomAvailable) {
        LocalDate date = LocalDate.of(2026, 12, 10);
        Subject course = Subject.builder().id(1L).subjectCode("EXPECTED57")
                .subjectName("Projected only").faculty("CNTT").examFormat("ESSAY")
                .specialRoomRequirement("NONE").expectedStudents(110).defaultDuration(90).build();
        Room large = Room.builder().id(1L).roomCode("A100").capacity(100).roomType("STANDARD").isActive(true).build();
        Room small = Room.builder().id(2L).roomCode("A20").capacity(20).roomType("STANDARD").isActive(true).build();
        when(subjectRepository.findAll()).thenReturn(List.of(course));
        when(roomRepository.findAll()).thenReturn(List.of(small, large));
        when(invigilatorRepository.findAll()).thenReturn(java.util.stream.LongStream.rangeClosed(1, 4)
                .mapToObj(id -> Invigilator.builder().id(id).facultyId(1L).departmentId(id).maxDutySlots(8).isActive(true).build())
                .toList());
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of());
        when(constraintConfigService.getSoftWeightsMap()).thenReturn(Map.of());
        when(examScheduleRepository.save(any(ExamSchedule.class))).thenAnswer(arg -> arg.getArgument(0));

        var result = service.runHeuristicSolver("JOB-EXPECTED57", ScheduleRequestDTO.builder()
                .academicTerm("EXPECTED57").startDate(date).endDate(date).populationSize(1).maxGenerations(1)
                .availableRoomIds(spareRoomAvailable ? List.of(1L, 2L) : List.of(1L)).build());

        ArgumentCaptor<ExamSchedule> captor = ArgumentCaptor.forClass(ExamSchedule.class);
        verify(examScheduleRepository).save(captor.capture());
        var sessions = captor.getValue().getExamSessions();
        if (spareRoomAvailable) {
            assertEquals(0, result.getHardViolations());
            assertEquals(List.of(1L, 2L), sessions.stream().map(s -> s.getRoom().getId()).sorted().toList());
            assertEquals(1L, sessions.stream().map(s -> s.getTimeSlot()).distinct().count());
            assertTrue(sessions.stream().allMatch(s -> s.getRegistrations().isEmpty()));
        } else {
            assertEquals("INFEASIBLE", result.getStatus());
            assertEquals(1, result.getHardViolations(), "One unplaced subject has one capacity diagnostic");
            assertTrue(sessions.isEmpty());
            assertTrue(result.getRemainingConflicts().stream().anyMatch(c ->
                    "ROOM_CAPACITY_SHORTAGE".equals(c.getConflictType())
                            && c.getDescription().contains("110 SV dự kiến") && c.getDescription().contains("Thiếu 10 chỗ")));
        }
    }

    @Test
    @DisplayName("ESS-187: Solver né đúng ca bận của giảng viên từ bảng lecturer_busy_times")
    void heuristicSolverRespectsLecturerBusyTimeFromDb() {
        LocalDate d1 = LocalDate.of(2026, 12, 10);
        Subject subj = Subject.builder().id(1L).subjectCode("IT101").subjectName("Toán rời rạc").faculty("CNTT").isGeneral(false).examFormat("ESSAY").specialRoomRequirement("NONE").expectedStudents(30).defaultDuration(90).build();
        Room room = Room.builder().id(1L).roomCode("A101").capacity(40).roomType("STANDARD").isActive(true).build();
        List<Invigilator> invs = List.of(
                Invigilator.builder().id(1L).fullName("GV 1").facultyId(1L).maxDutySlots(8).isActive(true).departmentId(1L).build(),
                Invigilator.builder().id(2L).fullName("GV 2").facultyId(1L).maxDutySlots(8).isActive(true).departmentId(2L).build()
        );
        LecturerBusyTime busy = LecturerBusyTime.builder().id(1L).teacherId(1L).busyDate(d1).busySlot(1).reason("Bận ca 1").build();

        when(subjectRepository.findAll()).thenReturn(List.of(subj));
        when(roomRepository.findAll()).thenReturn(List.of(room));
        when(invigilatorRepository.findAll()).thenReturn(invs);
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of(busy));
        when(constraintConfigService.getSoftWeightsMap()).thenReturn(Map.of());
        when(examScheduleRepository.save(any(ExamSchedule.class))).thenAnswer(inv -> inv.getArgument(0));

        ScheduleRequestDTO req = ScheduleRequestDTO.builder().academicTerm("2026.1").startDate(d1).endDate(d1).build();
        AlgorithmResultDTO result = service.runHeuristicSolver("JOB-BUSY", req);

        assertEquals(0, result.getHardViolations());
        ArgumentCaptor<ExamSchedule> captor = ArgumentCaptor.forClass(ExamSchedule.class);
        verify(examScheduleRepository).save(captor.capture());
        assertEquals(2, captor.getValue().getExamSessions().get(0).getTimeSlot());
    }

    @Test
    @DisplayName("ESS-187: Chặn kích hoạt trùng lặp học kỳ đang PROCESSING trong DB với HTTP 409")
    void queueBlocksDuplicateTermInDatabaseWith409() {
        when(solverJobRepository.existsByAcademicTermAndStatus("2026.1", "PROCESSING")).thenReturn(true);
        ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                .academicTerm("2026.1")
                .startDate(LocalDate.of(2026, 12, 10))
                .endDate(LocalDate.of(2026, 12, 20))
                .build();

        BusinessException ex = assertThrows(BusinessException.class, () -> service.queueAutoScheduling(req));
        assertEquals(409, ex.getCode());
    }

    @Test
    @DisplayName("ESS-187: Crash Recovery tự động chuyển Job treo sang FAILED và giải phóng khóa khi khởi động lại")
    void crashRecoveryReleasesStaleProcessingJobs() {
        SolverJob stale1 = SolverJob.builder().id(1L).jobId("JOB-CRASH1").academicTerm("2026.1").status("PROCESSING").build();
        SolverJob stale2 = SolverJob.builder().id(2L).jobId("JOB-CRASH2").academicTerm("2026.2").status("PROCESSING").build();
        when(solverJobRepository.findByStatus("PROCESSING")).thenReturn(List.of(stale1, stale2));
        when(solverJobRepository.save(any(SolverJob.class))).thenAnswer(inv -> inv.getArgument(0));

        int recovered = service.recoverStaleJobsOnStartup();

        assertEquals(2, recovered);
        assertEquals("FAILED", stale1.getStatus());
        assertEquals("FAILED", stale2.getStatus());
        assertNotNull(stale1.getCompletedAt());
    }

    @Test
    @DisplayName("ESS-187: Từ chối yêu cầu có ngày kết thúc trước ngày bắt đầu")
    void rejectInvalidDateRange() {
        ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                .academicTerm("2026.1")
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 10))
                .build();
        assertThrows(BusinessException.class, () -> service.queueAutoScheduling(req));
    }

    @Test
    @DisplayName("ESS-187: Đọc trạng thái Job từ DB khi RAM không có cache (sau restart)")
    void getJobStatusFallsBackToDatabase() {
        when(solverJobRepository.findByJobId("JOB-DB99")).thenReturn(Optional.of(
                SolverJob.builder().jobId("JOB-DB99").status("COMPLETED").fitnessScore(95.5).hardViolations(0).build()
        ));
        AlgorithmResultDTO dto = service.getJobStatus("JOB-DB99");
        assertEquals("COMPLETED", dto.getStatus());
        assertEquals(95.5, dto.getFitnessScore());
    }

    @Test
    @DisplayName("QA BUG-05: Từ chối populationSize/maxGenerations <= 0 với HTTP 400")
    void rejectNegativeSolverParameters() {
        ScheduleRequestDTO badPop = ScheduleRequestDTO.builder()
                .academicTerm("2026.1")
                .startDate(LocalDate.of(2026, 12, 10))
                .endDate(LocalDate.of(2026, 12, 15))
                .populationSize(-5)
                .maxGenerations(0)
                .build();
        assertThrows(BusinessException.class, () -> service.queueAutoScheduling(badPop));
    }

    @Test
    @DisplayName("QA BUG-06: Tra cứu jobId không tồn tại trả về ResourceNotFoundException (HTTP 404)")
    void getJobStatusThrows404WhenNotFound() {
        when(solverJobRepository.findByJobId("JOB-404")).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.getJobStatus("JOB-404"));
    }
}
