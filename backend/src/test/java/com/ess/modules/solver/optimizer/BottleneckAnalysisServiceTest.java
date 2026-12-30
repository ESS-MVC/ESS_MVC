package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.lecturer.entity.Invigilator;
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
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BottleneckAnalysisServiceTest {

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private SubjectRepository subjectRepository;

    @Mock
    private InvigilatorRepository invigilatorRepository;

    @Mock
    private LecturerBusyTimeRepository lecturerBusyTimeRepository;

    @Mock
    private ExamScheduleRepository examScheduleRepository;

    @Mock
    private ExamSessionRepository examSessionRepository;

    @InjectMocks
    private BottleneckAnalysisServiceImpl bottleneckService;

    @TempDir
    Path hc07CatalogDirectory;

    private ScheduleRequestDTO request;
    private List<Invigilator> ampleInvigilators;

    @Test
    void oneGeneralWrittenRoomDoesNotInventASecondProctorOrExtraQuota() {
        var subject = Subject.builder().id(11L).subjectCode("GENERAL-MCQ").subjectName("Pháp luật đại cương")
                .faculty("CNTT").examFormat("MULTIPLE_CHOICE").isGeneral(true).expectedStudents(20).build();
        var room = Room.builder().id(11L).roomCode("ROOM-1").roomType("STANDARD").capacity(35).isActive(true).build();
        var proctor = Invigilator.builder().id(11L).teacherCode("SYN-GV1").facultyId(1L).maxDutySlots(1).isActive(true).build();
        var schedule = ExamSchedule.builder().id(12L).status("DRAFT").build();
        var session = ExamSession.builder().id(13L).examSchedule(schedule).subject(subject).room(room)
                .timeSlot(1).examDate(request.getStartDate()).invigilators(List.of(proctor)).build();
        when(roomRepository.findAll()).thenReturn(List.of(room));
        when(subjectRepository.findAll()).thenReturn(List.of(subject));
        when(invigilatorRepository.findAll()).thenReturn(List.of(proctor));
        when(examSessionRepository.findAll()).thenReturn(List.of(session));

        assertTrue(bottleneckService.analyzeBottlenecks(request).isEmpty());
    }

    @BeforeEach
    void setUp() {
        var hc07 = new Hc07DepartmentPolicy();
        bottleneckService.setHc07DepartmentPolicy(hc07);
        request = ScheduleRequestDTO.builder()
                .academicTerm("HK1_2026_2027")
                .startDate(LocalDate.of(2026, 12, 14))
                .endDate(LocalDate.of(2026, 12, 19))
                .build();

        ampleInvigilators = new ArrayList<>();
        for (int i = 1; i <= 16; i++) {
            ampleInvigilators.add(Invigilator.builder()
                    .id((long) i)
                    .teacherCode("GV" + i)
                    .fullName("Giảng viên " + i)
                    .facultyId(1L)
                    .departmentId(i <= 8 ? 10L : 20L)
                    .maxDutySlots(10)
                    .isActive(true)
                    .build());
        }

        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(Collections.emptyList());
        lenient().when(examSessionRepository.findAll()).thenReturn(Collections.emptyList());
    }

    @Test
    @DisplayName("ESS-44: Tài nguyên đầy đủ trả về danh sách điểm nghẽn rỗng và không Infeasible")
    void analyzeBottlenecks_SufficientResources_ReturnsEmptyAndFeasible() {
        Room theory1 = Room.builder().id(1L).roomCode("A1-101").capacity(60).roomType("STANDARD").isActive(true).build();
        Room theory2 = Room.builder().id(2L).roomCode("A1-102").capacity(60).roomType("STANDARD").isActive(true).build();
        Room lab1 = Room.builder().id(3L).roomCode("C3-301").capacity(40).roomType("LAB").isActive(true).build();
        Room lab2 = Room.builder().id(4L).roomCode("C3-302").capacity(40).roomType("LAB").isActive(true).build();

        Subject theorySub = Subject.builder()
                .id(1L).subjectCode("1050273").subjectName("Môn tự luận tổng hợp QA").faculty("CNTT").examFormat("ESSAY")
                .specialRoomRequirement("NONE").expectedStudents(100).build();
        Subject labSub = Subject.builder()
                .id(2L).subjectCode("1050101").responsibleDepartmentId(10L).subjectName("Thực hành Java").faculty("CNTT").examFormat("COMPUTER_PRACTICE")
                .specialRoomRequirement("LAB").expectedStudents(70).build();

        when(roomRepository.findAll()).thenReturn(List.of(theory1, theory2, lab1, lab2));
        when(subjectRepository.findAll()).thenReturn(List.of(theorySub, labSub));
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators);

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(items.isEmpty());
        assertFalse(bottleneckService.hasInfeasibleBottlenecks(items));
    }

    @Test
    @DisplayName("ESS-44: Thiếu sức chứa phòng lý thuyết -> Cảnh báo ERROR ghi rõ môn và số chỗ thiếu")
    void analyzeBottlenecks_TheoryRoomCapacityShortage_ReportsErrorWithExactDeficit() {
        Room theory1 = Room.builder().id(1L).roomCode("A1-101").capacity(50).roomType("STANDARD").isActive(true).build();
        Room theory2 = Room.builder().id(2L).roomCode("A1-102").capacity(50).roomType("STANDARD").isActive(true).build();
        Subject largeTheory = Subject.builder()
                .id(1L).subjectCode("1050273").subjectName("Triết học Mác-Lênin")
                .examFormat("ESSAY").specialRoomRequirement("NONE").expectedStudents(160).build();

        when(roomRepository.findAll()).thenReturn(List.of(theory1, theory2));
        when(subjectRepository.findAll()).thenReturn(List.of(largeTheory));
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators);

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        BottleneckItemDTO errorItem = items.stream()
                .filter(i -> BottleneckAnalysisService.SEVERITY_ERROR.equals(i.getSeverity())
                        && "1050273".equals(i.getSubjectCode()))
                .findFirst()
                .orElseThrow();
        assertEquals(60, errorItem.getDeficitCount());
        assertEquals("ROOM", errorItem.getCategory());
    }

    @Test
    @DisplayName("ESS-44: Giả lập thiếu 3 phòng máy (chiến lược ưu tiên 2 chia ca liên tiếp) -> Cảnh báo WARNING mã đề bảo mật")
    void analyzeBottlenecks_Missing3LabRoomsSplittableInDay_ReportsWarningSecurityAlert() {
        Room lab1 = Room.builder().id(1L).roomCode("C3-301").capacity(40).roomType("LAB").isActive(true).build();
        Room lab2 = Room.builder().id(2L).roomCode("C3-302").capacity(40).roomType("LAB").isActive(true).build();
        Subject practiceSubject = Subject.builder()
                .id(10L).subjectCode("IT3011").responsibleDepartmentId(10L).subjectName("Thực hành Cấu trúc dữ liệu").faculty("CNTT")
                .examFormat("COMPUTER_PRACTICE").specialRoomRequirement("LAB")
                .expectedStudents(200).build();

        when(roomRepository.findAll()).thenReturn(List.of(lab1, lab2));
        when(subjectRepository.findAll()).thenReturn(List.of(practiceSubject));
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators);

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        BottleneckItemDTO warningItem = items.stream()
                .filter(i -> BottleneckAnalysisService.SEVERITY_WARNING.equals(i.getSeverity())
                        && "IT3011".equals(i.getSubjectCode()))
                .findFirst()
                .orElseThrow();
        assertEquals(120, warningItem.getDeficitCount());
        assertEquals(3, warningItem.getMissingRooms());
        assertEquals("LAB_SPLIT", warningItem.getCategory());
        assertEquals(BottleneckAnalysisService.SECURITY_SPLIT_SHIFT_WARNING, warningItem.getRecommendation());
        assertTrue(warningItem.getMessage().contains(BottleneckAnalysisService.SECURITY_SPLIT_SHIFT_WARNING));
        assertTrue(warningItem.getMessage().contains("3 phòng TH (LAB)"));
        assertFalse(bottleneckService.hasInfeasibleBottlenecks(items));
    }

    @Test
    @DisplayName("ESS-44: Giả lập thiếu 3 phòng máy vượt quá 4 ca liên tiếp/ngày (Infeasible) -> Cảnh báo ERROR dừng Solver an toàn")
    void analyzeBottlenecks_Missing3LabRoomsExceedsMaxDailyShifts_ReportsErrorInfeasible() {
        Room lab1 = Room.builder().id(1L).roomCode("C3-301").capacity(40).roomType("LAB").isActive(true).build();
        Subject hugePractice = Subject.builder()
                .id(11L).subjectCode("IT4010").responsibleDepartmentId(10L).subjectName("Lập trình Hệ thống")
                .examFormat("COMPUTER_PRACTICE").specialRoomRequirement("LAB")
                .expectedStudents(180).build();

        when(roomRepository.findAll()).thenReturn(List.of(lab1));
        when(subjectRepository.findAll()).thenReturn(List.of(hugePractice));
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators);

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        BottleneckItemDTO errorItem = items.stream()
                .filter(i -> BottleneckAnalysisService.SEVERITY_ERROR.equals(i.getSeverity())
                        && "IT4010".equals(i.getSubjectCode()))
                .findFirst()
                .orElseThrow();
        assertEquals(140, errorItem.getDeficitCount());
        assertTrue(errorItem.getMissingRooms() >= 3);
        assertTrue(errorItem.getMessage().contains("phòng TH (LAB)"));
        assertTrue(errorItem.getRecommendation().contains("phòng TH (LAB)"));
    }

    @Test
    @DisplayName("ESS-44: Không có phòng máy tính nào cho môn thực hành -> Cảnh báo ERROR với đúng số chỗ và số phòng thiếu")
    void analyzeBottlenecks_ZeroLabRoomsForPracticeSubject_ReportsError() {
        Room theory1 = Room.builder().id(1L).roomCode("A1-101").capacity(60).roomType("STANDARD").isActive(true).build();
        Subject labSub = Subject.builder()
                .id(12L).subjectCode("IT2020").responsibleDepartmentId(10L).subjectName("Thực hành CSDL")
                .examFormat("COMPUTER_PRACTICE").specialRoomRequirement("LAB")
                .expectedStudents(120).build();

        when(roomRepository.findAll()).thenReturn(List.of(theory1));
        when(subjectRepository.findAll()).thenReturn(List.of(labSub));
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators);

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        BottleneckItemDTO errorItem = items.stream()
                .filter(i -> BottleneckAnalysisService.SEVERITY_ERROR.equals(i.getSeverity())
                        && "IT2020".equals(i.getSubjectCode()))
                .findFirst()
                .orElseThrow();
        assertEquals(120, errorItem.getDeficitCount());
        assertEquals(3, errorItem.getMissingRooms());
        assertTrue(errorItem.getMessage().contains("3 phòng TH (LAB)"));
        assertTrue(errorItem.getRecommendation().contains("phòng TH (LAB)"));
    }

    @Test
    @DisplayName("ESS-44: Không có phòng thi nào trong CSDL -> Cảnh báo ERROR toàn cục")
    void analyzeBottlenecks_ZeroActiveRooms_ReportsGlobalError() {
        when(roomRepository.findAll()).thenReturn(Collections.emptyList());
        when(subjectRepository.findAll()).thenReturn(Collections.emptyList());
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators);

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        assertTrue(items.stream().anyMatch(i -> "ROOM".equals(i.getCategory())
                && BottleneckAnalysisService.SEVERITY_ERROR.equals(i.getSeverity())));
    }

    @Test
    @DisplayName("ESS-44: Thiếu định mức 2 giám thị/phòng cho môn học -> Cảnh báo ERROR thiếu giám thị")
    void analyzeBottlenecks_InsufficientTotalInvigilatorsForSubject_ReportsErrorProctor() {
        Room r1 = Room.builder().id(1L).roomCode("A1-101").capacity(40).roomType("STANDARD").isActive(true).build();
        Room r2 = Room.builder().id(2L).roomCode("A1-102").capacity(40).roomType("STANDARD").isActive(true).build();
        Room r3 = Room.builder().id(3L).roomCode("A1-103").capacity(40).roomType("STANDARD").isActive(true).build();
        Subject sub = Subject.builder()
                .id(1L).subjectCode("TOAN1").subjectName("Toán cao cấp")
                .examFormat("ESSAY").specialRoomRequirement("NONE").expectedStudents(120).build();
        List<Invigilator> only3Invigilators = ampleInvigilators.subList(0, 3);

        when(roomRepository.findAll()).thenReturn(List.of(r1, r2, r3));
        when(subjectRepository.findAll()).thenReturn(List.of(sub));
        when(invigilatorRepository.findAll()).thenReturn(only3Invigilators);

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        BottleneckItemDTO proctorErr = items.stream()
                .filter(i -> "PROCTOR".equals(i.getCategory()) && "TOAN1".equals(i.getSubjectCode()))
                .findFirst()
                .orElseThrow();
        assertEquals(BottleneckAnalysisService.SEVERITY_ERROR, proctorErr.getSeverity());
        assertEquals(3, proctorErr.getDeficitCount());
    }

    @Test
    @DisplayName("ESS-44: Thiếu giám thị cùng Bộ môn chuyên ngành cho môn Thực hành/Vấn đáp (HC-07) -> Cảnh báo ERROR")
    void analyzeBottlenecks_DepartmentProctorShortageForPracticeSubject_ReportsError() {
        Room lab1 = Room.builder().id(1L).roomCode("C3-301").capacity(40).roomType("LAB").isActive(true).build();
        Room lab2 = Room.builder().id(2L).roomCode("C3-302").capacity(40).roomType("LAB").isActive(true).build();
        Subject labSub = Subject.builder()
                .id(1L).subjectCode("IT305").responsibleDepartmentId(101L).subjectName("Thực hành Mạng").faculty("CNTT")
                .examFormat("COMPUTER_PRACTICE").specialRoomRequirement("LAB")
                .expectedStudents(80).build();

        List<Invigilator> fragmentedDepts = List.of(
                Invigilator.builder().id(1L).teacherCode("GV1").fullName("A").facultyId(1L).departmentId(101L).maxDutySlots(8).isActive(true).build(),
                Invigilator.builder().id(2L).teacherCode("GV2").fullName("B").facultyId(1L).departmentId(101L).maxDutySlots(8).isActive(true).build(),
                Invigilator.builder().id(3L).teacherCode("GV3").fullName("C").facultyId(1L).departmentId(102L).maxDutySlots(8).isActive(true).build(),
                Invigilator.builder().id(4L).teacherCode("GV4").fullName("D").facultyId(1L).departmentId(102L).maxDutySlots(8).isActive(true).build()
        );

        when(roomRepository.findAll()).thenReturn(List.of(lab1, lab2));
        when(subjectRepository.findAll()).thenReturn(List.of(labSub));
        when(invigilatorRepository.findAll()).thenReturn(fragmentedDepts);

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        BottleneckItemDTO deptErr = items.stream()
                .filter(i -> "PROCTOR".equals(i.getCategory()) && "IT305".equals(i.getSubjectCode()))
                .findFirst()
                .orElseThrow();
        assertEquals(BottleneckAnalysisService.SEVERITY_ERROR, deptErr.getSeverity());
        assertEquals(2, deptErr.getDeficitCount());
        assertTrue(deptErr.getRecommendation().contains("HC-07"));
        assertEquals("/dashboard/lecturers", deptErr.getTargetRoute());
    }

    @Test
    void missingSubjectDepartmentRoutesToSubjectCatalogNotLecturerRoster() {
        var subject = Subject.builder().id(91L).subjectCode("ORAL-MISSING").subjectName("Vấn đáp mô phỏng")
                .examFormat("ORAL").expectedStudents(6).build();
        var room = Room.builder().id(91L).roomCode("STD-91").capacity(40).roomType("STANDARD").isActive(true).build();
        when(subjectRepository.findAll()).thenReturn(List.of(subject));
        when(roomRepository.findAll()).thenReturn(List.of(room));
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators);

        var alerts = bottleneckService.analyzeBottlenecks(request);
        assertTrue(bottleneckService.hasInfeasibleBottlenecks(alerts));
        var missingOwner = alerts.stream().filter(i -> "ORAL-MISSING".equals(i.getSubjectCode())
                && "PROCTOR".equals(i.getCategory())).findFirst().orElseThrow();
        assertEquals(BottleneckAnalysisService.SEVERITY_ERROR, missingOwner.getSeverity());
        assertEquals("/dashboard/subjects", missingOwner.getTargetRoute());
        assertTrue(missingOwner.getMessage().contains("bộ môn phụ trách"));
        assertTrue(missingOwner.getRecommendation().contains("Danh mục môn học"));
        assertTrue(missingOwner.getRecommendation().contains("V32"));
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 4})
    void v32RosterDoesNotRequireTwoRoomsWhenLargestRoomFits(int totalProctors) throws IOException {
        capacityFixture(45, "LAB", "LAB", "LAB");
        configureEligibleDepartmentProctors("GV1", "GV2");
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators.subList(0, totalProctors));

        var items = bottleneckService.analyzeBottlenecks(request);

        assertFalse(bottleneckService.hasInfeasibleBottlenecks(items),
                () -> "45 students fit one 60-seat room with two lecturers: " +
                        items.stream().map(BottleneckItemDTO::getMessage).toList());
    }

    @Test
    void excludedOrInactiveCapacityDoesNotHideAShortageOrInventAProctorShortage() throws IOException {
        capacityFixture(81, "STANDARD", "STANDARD", "NONE", "ESSAY");
        configureEligibleDepartmentProctors("GV1", "GV2");
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators.subList(0, 2));

        var items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        assertEquals(1, capacityError(items, "ROOM").getDeficitCount());
        assertTrue(items.stream().noneMatch(i -> "PROCTOR".equals(i.getCategory())),
                "No feasible room combination should create a misleading staffing blocker");
    }

    @Test
    void v32RosterStillRequiresFourEligibleTeachersWhenBothRoomsAreNeeded() throws IOException {
        capacityFixture(61, "LAB", "LAB", "LAB");
        configureEligibleDepartmentProctors("GV1", "GV2");
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators.subList(0, 4));

        var shortOfTeachers = bottleneckService.analyzeBottlenecks(request);
        assertEquals(2, capacityError(shortOfTeachers, "PROCTOR").getDeficitCount());
        assertTrue(bottleneckService.hasInfeasibleBottlenecks(shortOfTeachers));

        configureEligibleDepartmentProctors("GV1", "GV2", "GV3", "GV4");
        var enoughTeachers = bottleneckService.analyzeBottlenecks(request);
        assertFalse(bottleneckService.hasInfeasibleBottlenecks(enoughTeachers));
    }

    @Test
    void essayPolicyCountsWholeCrossDepartmentPairsAcrossActualRooms() {
        capacityFixture(61, "STANDARD");
        var essay = Subject.builder().id(101L).subjectCode("SYNTH-CAPACITY").faculty("CNTT").examFormat("ESSAY")
                .expectedStudents(61).build();
        when(subjectRepository.findAll()).thenReturn(List.of(essay));
        var fourProctors = ampleInvigilators.subList(0, 4);
        when(invigilatorRepository.findAll()).thenReturn(fourProctors);
        fourProctors.get(2).setDepartmentId(20L);
        fourProctors.get(3).setDepartmentId(20L);
        assertFalse(bottleneckService.hasInfeasibleBottlenecks(bottleneckService.analyzeBottlenecks(request)),
                "Two cross-department pairs can proctor two rooms");
        fourProctors.get(2).setDepartmentId(10L);
        var brokenPairs = bottleneckService.analyzeBottlenecks(request);
        assertEquals(2, capacityError(brokenPairs, "PROCTOR").getDeficitCount(),
                "Three lecturers in one department and one in another can only form one cross-department pair");
    }

    @Test
    void oralSubjectWithoutSpecialRequirementUsesTheSameRoomEligibilityAsSolver() throws IOException {
        capacityFixture(45, "LAB");
        configureEligibleDepartmentProctors("GV1", "GV2");
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators.subList(0, 2));

        var items = bottleneckService.analyzeBottlenecks(request);

        assertFalse(bottleneckService.hasInfeasibleBottlenecks(items),
                "An unrestricted oral exam can use the selected 60-seat LAB just as Solver can");
    }


    @Test
    void drawingRequirementStillRejectsAnOtherwiseSufficientIncompatibleLab() throws IOException {
        capacityFixture(45, "LAB", "DRAWING", "DRAWING");
        configureEligibleDepartmentProctors("GV1", "GV2");
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators.subList(0, 2));

        var items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        assertEquals(1, capacityError(items, "ROOM").getDeficitCount());
        assertTrue(capacityError(items,"ROOM").getMessage().contains("DRAWING"));
    }

    @Test
    void advisoryLabSplitCannotProceedWithOnlyOneLecturerFromTheOwnerDepartment() throws IOException {
        capacityFixture(45, "STANDARD", "LAB", "LAB");
        configureEligibleDepartmentProctors("GV1");
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators.subList(0, 4));

        var items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(items.stream().anyMatch(i -> "LAB_SPLIT".equals(i.getCategory())
                && BottleneckAnalysisService.SEVERITY_WARNING.equals(i.getSeverity())));
        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        assertEquals(1, capacityError(items, "PROCTOR").getDeficitCount());
    }

    @Test
    void twentySeatLabCanReuseOneEligiblePairAcrossThreeConsecutiveShifts() throws IOException {
        capacityFixture(45, "STANDARD", "LAB", "LAB");
        configureEligibleDepartmentProctors("GV1", "GV2");
        var pair = ampleInvigilators.subList(0, 2);
        pair.forEach(invigilator -> invigilator.setMaxDutySlots(3));
        when(invigilatorRepository.findAll()).thenReturn(pair);

        var items = bottleneckService.analyzeBottlenecks(request);

        assertFalse(bottleneckService.hasInfeasibleBottlenecks(items));
        assertTrue(items.stream().anyMatch(i -> "LAB_SPLIT".equals(i.getCategory())
                && BottleneckAnalysisService.SECURITY_SPLIT_SHIFT_WARNING.equals(i.getRecommendation())));
    }

    @Test
    void advisoryLabSplitCountsAllThreeRoomSessionsInTheDutyQuota() throws IOException {
        capacityFixture(45, "STANDARD", "LAB", "LAB");
        configureEligibleDepartmentProctors("GV1", "GV2");
        var pair = ampleInvigilators.subList(0, 2);
        pair.forEach(invigilator -> invigilator.setMaxDutySlots(2));
        when(invigilatorRepository.findAll()).thenReturn(pair);

        var items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        var quota = items.stream().filter(i -> "PROCTOR_QUOTA".equals(i.getSubjectCode())
                && BottleneckAnalysisService.SEVERITY_ERROR.equals(i.getSeverity())).findFirst().orElseThrow();
        assertEquals(2, quota.getDeficitCount(), "Three room sessions require six duties; four are available");
    }

    @Test
    void unevenLabSplitDoesNotHardRejectWhenOnePairCanCoverAnExtraAllowedShift() throws IOException {
        capacityFixture(125, "LAB", "LAB", "LAB");
        configureEligibleDepartmentProctors("GV1", "GV2");
        var pair = ampleInvigilators.subList(0, 2);
        pair.forEach(invigilator -> invigilator.setMaxDutySlots(3));
        when(invigilatorRepository.findAll()).thenReturn(pair);

        var items = bottleneckService.analyzeBottlenecks(request);

        assertFalse(bottleneckService.hasInfeasibleBottlenecks(items),
                "The same pair may hold three shifts in the 60-seat LAB within the four-slot bound");
        assertTrue(items.stream().anyMatch(i -> "LAB_SPLIT".equals(i.getCategory())));
    }

    private void capacityFixture(int demand, String largeRoomType) {
        capacityFixture(demand, largeRoomType, "STANDARD", "NONE");
    }

    private void capacityFixture(int demand, String largeRoomType, String smallRoomType, String requirement) {
        capacityFixture(demand,largeRoomType,smallRoomType,requirement,"ORAL");
    }
    private void capacityFixture(int demand, String largeRoomType, String smallRoomType, String requirement, String format) {
        Subject oral = Subject.builder().id(101L).subjectCode("SYNTH-CAPACITY").responsibleDepartmentId(10L).subjectName("Synthetic oral").faculty("CNTT")
                .examFormat(format).specialRoomRequirement(requirement).expectedStudents(demand).build();
        Room small = Room.builder().id(2L).capacity(20).roomType(smallRoomType).isActive(true).build();
        Room large = Room.builder().id(1L).capacity(60).roomType(largeRoomType).isActive(true).build();
        Room notSelected = Room.builder().id(3L).capacity(150).roomType("STANDARD").isActive(true).build();
        Room inactive = Room.builder().id(4L).capacity(150).roomType("STANDARD").isActive(false).build();
        request.setSubjectIds(List.of(101L));
        request.setAvailableRoomIds(List.of(1L, 2L, 4L));
        when(roomRepository.findAll()).thenReturn(List.of(small, large, notSelected, inactive));
        when(subjectRepository.findAll()).thenReturn(List.of(oral));
    }

    private void configureEligibleDepartmentProctors(String... codes) {
        var eligible = java.util.Set.of(codes);
        ampleInvigilators.forEach(invigilator ->
                invigilator.setDepartmentId(eligible.contains(invigilator.getTeacherCode()) ? 10L : 20L));
    }

    private static BottleneckItemDTO capacityError(List<BottleneckItemDTO> items, String category) {
        return items.stream().filter(i -> category.equals(i.getCategory())
                        && BottleneckAnalysisService.SEVERITY_ERROR.equals(i.getSeverity())
                        && "SYNTH-CAPACITY".equals(i.getSubjectCode()))
                .findFirst().orElseThrow();
    }

    @Test
    @DisplayName("ESS-44: Ca thi cụ thể thiếu giám thị do giảng viên đăng ký lịch bận (HC-04 & HC-05) -> Cảnh báo ERROR ghi rõ ngày và ca")
    void analyzeBottlenecks_SessionSlotShortOfProctorsDueToBusyTime_ReportsErrorWithDateAndSlot() {
        LocalDate examDate = LocalDate.of(2026, 12, 15);
        Room r1 = Room.builder().id(1L).roomCode("A1-101").capacity(40).roomType("STANDARD").isActive(true).build();
        Room r2 = Room.builder().id(2L).roomCode("A1-102").capacity(40).roomType("STANDARD").isActive(true).build();
        Subject sub = Subject.builder()
                .id(1L).subjectCode("IT101").subjectName("Tin học").faculty("CNTT").examFormat("ESSAY")
                .specialRoomRequirement("NONE").expectedStudents(40).build();

        ExamSchedule focusSchedule = ExamSchedule.builder().id(44L).status("DRAFT").build();
        ExamSession s1 = ExamSession.builder().id(101L).examSchedule(focusSchedule).examDate(examDate).timeSlot(2).room(r1).subject(sub).build();
        ExamSession s2 = ExamSession.builder().id(102L).examSchedule(focusSchedule).examDate(examDate).timeSlot(2).room(r2).subject(sub).build();

        List<Invigilator> fourProctors = ampleInvigilators.subList(0, 4);
        LecturerBusyTime busy1 = LecturerBusyTime.builder().id(1L).teacherId(1L).busyDate(examDate).busySlot(2).build();
        LecturerBusyTime busy2 = LecturerBusyTime.builder().id(2L).teacherId(2L).busyDate(examDate).busySlot(2).build();

        when(roomRepository.findAll()).thenReturn(List.of(r1, r2));
        when(subjectRepository.findAll()).thenReturn(List.of(sub));
        when(invigilatorRepository.findAll()).thenReturn(fourProctors);
        when(examSessionRepository.findAll()).thenReturn(List.of(s1, s2));
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of(busy1, busy2));

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        BottleneckItemDTO slotErr = items.stream()
                .filter(i -> "PROCTOR".equals(i.getCategory()) && examDate.equals(i.getExamDate()) && Integer.valueOf(2).equals(i.getSlot()))
                .findFirst()
                .orElseThrow();
        assertEquals("/dashboard/schedule-matrix?scheduleId=44&focusDate=2026-12-15&focusSlot=2", slotErr.getTargetRoute());
        assertEquals(BottleneckAnalysisService.SEVERITY_ERROR, slotErr.getSeverity());
        assertEquals(2, slotErr.getDeficitCount());
        assertEquals("giám thị rảnh trong ca", slotErr.getDeficitUnit());
        assertTrue(slotErr.getMessage().contains("Môn bị ảnh hưởng: IT101"));
    }

    @Test
    @DisplayName("ESS-44: Ca thi cụ thể bị quá tải sức chứa phòng thi (HC-03) -> Cảnh báo ERROR ghi rõ môn, ngày, ca và số chỗ thiếu")
    void analyzeBottlenecks_SessionRoomCapacityOverflow_ReportsErrorWithDateAndSlot() {
        LocalDate examDate = LocalDate.of(2026, 12, 16);
        Room smallRoom = Room.builder().id(1L).roomCode("A1-101").capacity(2).roomType("STANDARD").isActive(true).build();
        Subject sub = Subject.builder()
                .id(1L).subjectCode("MATH1").subjectName("Giải tích").examFormat("ESSAY")
                .specialRoomRequirement("NONE").expectedStudents(2).build();

        List<StudentRegistration> regs = List.of(
                StudentRegistration.builder().id(1L).mssv("SV01").fullName("A").build(),
                StudentRegistration.builder().id(2L).mssv("SV02").fullName("B").build(),
                StudentRegistration.builder().id(3L).mssv("SV03").fullName("C").build(),
                StudentRegistration.builder().id(4L).mssv("SV04").fullName("D").build()
        );
        ExamSession overloaded = ExamSession.builder()
                .id(201L).examSchedule(ExamSchedule.builder().id(45L).status("DRAFT").build()).examDate(examDate).timeSlot(1).room(smallRoom).subject(sub).registrations(regs).build();

        when(roomRepository.findAll()).thenReturn(List.of(smallRoom));
        when(subjectRepository.findAll()).thenReturn(List.of(sub));
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators);
        when(examSessionRepository.findAll()).thenReturn(List.of(overloaded));

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        BottleneckItemDTO overflow = items.stream()
                .filter(i -> "ROOM".equals(i.getCategory()) && examDate.equals(i.getExamDate()) && Integer.valueOf(1).equals(i.getSlot()))
                .findFirst()
                .orElseThrow();
        assertEquals("/dashboard/schedule-matrix?scheduleId=45&focusDate=2026-12-16&focusSlot=1&focusRoomId=1", overflow.getTargetRoute());
        assertEquals(BottleneckAnalysisService.SEVERITY_ERROR, overflow.getSeverity());
        assertEquals("MATH1", overflow.getSubjectCode());
        assertEquals(2, overflow.getDeficitCount());
        assertEquals("chỗ ngồi", overflow.getDeficitUnit());
    }

    @Test
    @DisplayName("ESS-44: Tổng định mức ca coi thi (maxDutySlots) toàn trường không đủ đáp ứng kỳ thi -> Cảnh báo ERROR")
    void analyzeBottlenecks_TotalInvigilatorDutyQuotaExceeded_ReportsError() {
        Room r1 = Room.builder().id(1L).roomCode("A1-101").capacity(40).roomType("STANDARD").isActive(true).build();
        Subject s1 = Subject.builder().id(1L).subjectCode("M1").subjectName("Môn 1").examFormat("ESSAY").specialRoomRequirement("NONE").expectedStudents(40).build();
        Subject s2 = Subject.builder().id(2L).subjectCode("M2").subjectName("Môn 2").examFormat("ESSAY").specialRoomRequirement("NONE").expectedStudents(40).build();
        Subject s3 = Subject.builder().id(3L).subjectCode("M3").subjectName("Môn 3").examFormat("ESSAY").specialRoomRequirement("NONE").expectedStudents(40).build();

        List<Invigilator> lowQuotaInvigilators = List.of(
                Invigilator.builder().id(1L).teacherCode("GV1").fullName("A").maxDutySlots(2).isActive(true).build(),
                Invigilator.builder().id(2L).teacherCode("GV2").fullName("B").maxDutySlots(2).isActive(true).build()
        );

        when(roomRepository.findAll()).thenReturn(List.of(r1));
        when(subjectRepository.findAll()).thenReturn(List.of(s1, s2, s3));
        when(invigilatorRepository.findAll()).thenReturn(lowQuotaInvigilators);

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        assertTrue(items.stream().anyMatch(i -> "PROCTOR".equals(i.getCategory())
                && BottleneckAnalysisService.SEVERITY_ERROR.equals(i.getSeverity())
                && i.getDeficitCount() == 2));
    }

    @Test
    @DisplayName("ESS-44: analyzeBottlenecksForSchedule tải đợt thi theo ID và ném ResourceNotFoundException nếu không tồn tại")
    void analyzeBottlenecksForSchedule_LoadsScheduleOrThrowsNotFound() {
        ExamSchedule schedule = ExamSchedule.builder()
                .id(5L).academicTerm("HK1_2026_2027")
                .startDate(LocalDate.of(2026, 12, 14))
                .endDate(LocalDate.of(2026, 12, 19))
                .build();
        when(examScheduleRepository.findById(5L)).thenReturn(Optional.of(schedule));
        when(examScheduleRepository.findById(999L)).thenReturn(Optional.empty());
        when(examSessionRepository.findByExamScheduleId(5L)).thenReturn(Collections.emptyList());

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecksForSchedule(5L);

        assertNotNull(items);
        assertTrue(items.isEmpty());
        verifyNoInteractions(roomRepository, subjectRepository, invigilatorRepository, lecturerBusyTimeRepository);
        assertThrows(ResourceNotFoundException.class, () -> bottleneckService.analyzeBottlenecksForSchedule(999L));
    }

    @Test
    void savedVersionUsesItsOwnSubjectsAndPersistedRosterRatherThanTermWideCatalogDemand() {
        var schedule = ExamSchedule.builder().id(71L).academicTerm("QA-TERM").status("DRAFT")
                .policyVersion(2).startDate(request.getStartDate()).endDate(request.getEndDate()).build();
        var subject = Subject.builder().id(11L).subjectCode("QA-MCQ").subjectName("QA MCQ")
                .faculty("CNTT").examFormat("MULTIPLE_CHOICE").expectedStudents(500).build();
        var unrelated = Subject.builder().id(12L).subjectCode("QA-LEGACY").subjectName("QA legacy")
                .faculty("CNTT").examFormat("ESSAY").specialRoomRequirement("AUDITORIUM").expectedStudents(80).build();
        var room = Room.builder().id(11L).roomCode("QA-ROOM").roomType("STANDARD").capacity(10).isActive(true).build();
        var teacher = Invigilator.builder().id(11L).facultyId(1L).maxDutySlots(1).isActive(true).build();
        var session = ExamSession.builder().id(72L).examSchedule(schedule).subject(subject).room(room)
                .examDate(request.getStartDate()).timeSlot(1).invigilators(List.of(teacher))
                .registrations(List.of(StudentRegistration.builder().mssv("QA-S1").build(),
                        StudentRegistration.builder().mssv("QA-S2").build())).build();
        var enrollments = mock(com.ess.modules.student.repository.StudentEnrollmentRepository.class);
        bottleneckService.setStudentEnrollmentRepository(enrollments);
        lenient().when(subjectRepository.findAll()).thenReturn(List.of(subject, unrelated));
        lenient().when(enrollments.findAll()).thenReturn(java.util.stream.IntStream.range(0, 80)
                .mapToObj(i -> com.ess.modules.student.entity.StudentEnrollment.builder().studentCode("OTHER-" + i)
                        .subjectCode("QA-MCQ").semesterId("QA-TERM").isEligible(true).build()).toList());
        when(examScheduleRepository.findById(71L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(71L)).thenReturn(List.of(session));
        when(roomRepository.findAll()).thenReturn(List.of(room));
        when(invigilatorRepository.findAll()).thenReturn(List.of(teacher));

        var warnings = bottleneckService.analyzeBottlenecksForSchedule(71L);
        assertTrue(warnings.isEmpty(), () -> warnings.stream().map(BottleneckItemDTO::getSubjectCode).toList().toString());
        verifyNoInteractions(subjectRepository, enrollments);
    }

    @Test
    void savedMcq2WithEmptyLegacyRosterStillReportsTheCorrectGlobalStaffingRequirement() {
        var schedule = ExamSchedule.builder().id(81L).status("DRAFT").policyVersion(3)
                .startDate(request.getStartDate()).endDate(request.getEndDate()).build();
        var subject = Subject.builder().id(21L).subjectCode("QA-MCQ2").faculty("CNTT")
                .examFormat("MULTIPLE_CHOICE").expectedStudents(500).build();
        var room = Room.builder().id(11L).roomCode("QA-ROOM").roomType("STANDARD").capacity(10).isActive(true).build();
        var teacher = Invigilator.builder().id(11L).facultyId(1L).maxDutySlots(10).isActive(true).build();
        var session = ExamSession.builder().id(82L).examSchedule(schedule).subject(subject).room(room)
                .examDate(request.getStartDate()).timeSlot(1).build();
        lenient().when(subjectRepository.findAll()).thenReturn(List.of(subject));
        when(examScheduleRepository.findById(81L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(81L)).thenReturn(List.of(session));
        when(roomRepository.findAll()).thenReturn(List.of(room));
        when(invigilatorRepository.findAll()).thenReturn(List.of(teacher));
        var warnings = bottleneckService.analyzeBottlenecksForSchedule(81L);
        var globalStaffing = warnings.stream().filter(i -> "ALL".equals(i.getSubjectCode())
                && "PROCTOR".equals(i.getCategory())).findFirst().orElseThrow(() -> new AssertionError("Expected global MCQ2 staffing warning"));
        assertFalse(warnings.stream().anyMatch(i -> "ROOM".equals(i.getCategory())), "zero persisted roster must not become catalog demand");
        assertEquals(1, globalStaffing.getDeficitCount());
        assertEquals("ERROR", globalStaffing.getSeverity());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void unlimitedLegacyDutyQuotaDoesNotProduceAnArtificialTotalQuotaShortage(int legacyQuota) {
        var room = Room.builder().id(11L).roomCode("QA-ROOM").roomType("STANDARD").capacity(10).isActive(true).build();
        var subject = Subject.builder().id(31L).subjectCode("QA-ESSAY").faculty("CNTT")
                .examFormat("ESSAY").expectedStudents(3).build();
        var teacher1 = Invigilator.builder().id(11L).facultyId(1L).departmentId(10L).maxDutySlots(legacyQuota).isActive(true).build();
        var teacher2 = Invigilator.builder().id(12L).facultyId(1L).departmentId(20L).maxDutySlots(1).isActive(true).build();
        when(roomRepository.findAll()).thenReturn(List.of(room));
        when(subjectRepository.findAll()).thenReturn(List.of(subject));
        when(invigilatorRepository.findAll()).thenReturn(List.of(teacher1, teacher2));
        var warnings = bottleneckService.analyzeBottlenecks(request);
        assertFalse(warnings.stream().anyMatch(i -> "PROCTOR_QUOTA".equals(i.getSubjectCode())));
    }

    @Test
    void savedSiblingVersionsDoNotShareDemandAndActualRoomOverflowRetainsFocus() {
        var first = ExamSchedule.builder().id(91L).academicTerm("QA-TERM").status("DRAFT").policyVersion(2)
                .startDate(request.getStartDate()).endDate(request.getEndDate()).build();
        var second = ExamSchedule.builder().id(92L).academicTerm("QA-TERM").status("DRAFT").policyVersion(2)
                .startDate(request.getStartDate()).endDate(request.getEndDate()).build();
        var subject = Subject.builder().id(41L).subjectCode("QA-X").faculty("CNTT")
                .examFormat("MULTIPLE_CHOICE").expectedStudents(300).build();
        var room = Room.builder().id(43L).roomCode("QA-ROOM").roomType("STANDARD").capacity(10).isActive(true).build();
        var teacher = Invigilator.builder().id(11L).facultyId(1L).maxDutySlots(10).isActive(true).build();
        var small = ExamSession.builder().id(93L).examSchedule(first).subject(subject).room(room)
                .examDate(request.getStartDate()).timeSlot(1).registrations(java.util.stream.IntStream.range(0, 6)
                        .mapToObj(i -> StudentRegistration.builder().mssv("QA-" + i).build()).toList()).build();
        var smallSecond = ExamSession.builder().id(94L).examSchedule(first).subject(subject).room(room)
                .examDate(request.getStartDate()).timeSlot(2).registrations(java.util.stream.IntStream.range(2, 8)
                        .mapToObj(i -> StudentRegistration.builder().mssv("qa-" + i).build()).toList()).build();
        var large = ExamSession.builder().id(95L).examSchedule(second).subject(subject).room(room)
                .examDate(request.getStartDate()).timeSlot(1).registrations(java.util.stream.IntStream.range(0, 11)
                        .mapToObj(i -> StudentRegistration.builder().mssv("QA-" + i).build()).toList()).build();
        when(examScheduleRepository.findById(91L)).thenReturn(Optional.of(first));
        when(examScheduleRepository.findById(92L)).thenReturn(Optional.of(second));
        when(examSessionRepository.findByExamScheduleId(91L)).thenReturn(List.of(small, smallSecond));
        when(examSessionRepository.findByExamScheduleId(92L)).thenReturn(List.of(large));
        when(roomRepository.findAll()).thenReturn(List.of(room));
        when(invigilatorRepository.findAll()).thenReturn(List.of(teacher));
        // Eight distinct students, not twelve registration rows. This is a resource diagnostic;
        // exam publication still independently rejects duplicate assignments.
        assertTrue(bottleneckService.analyzeBottlenecksForSchedule(91L).isEmpty());
        var warning = bottleneckService.analyzeBottlenecksForSchedule(92L).stream()
                .filter(i -> i.getExamDate() != null && "ROOM".equals(i.getCategory())).findFirst().orElseThrow();
        assertEquals(1, warning.getDeficitCount());
        assertTrue(warning.getTargetRoute().contains("scheduleId=92"));
        assertTrue(warning.getTargetRoute().contains("focusRoomId=43"));
    }

    @Test
    void unsupportedSavedPolicyCannotSilentlyBecomeMcq1() {
        when(examScheduleRepository.findById(76L)).thenReturn(Optional.of(ExamSchedule.builder()
                .id(76L).policyVersion(99).build()));
        assertThrows(com.ess.common.exception.BusinessException.class,
                () -> bottleneckService.analyzeBottlenecksForSchedule(76L));
        verifyNoInteractions(examSessionRepository, roomRepository, subjectRepository, invigilatorRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LAB", "COMPUTER_ROOM"})
    void savedEmptyRosterMissingRequiredRoomReportsOneRoomNotInventedSeats(String roomType) {
        var schedule = ExamSchedule.builder().id(79L).status("DRAFT").policyVersion(2)
                .startDate(request.getStartDate()).endDate(request.getEndDate()).build();
        var subject = Subject.builder().id(73L).subjectCode("QA-EMPTY").faculty("CNTT").examFormat("MULTIPLE_CHOICE")
                .specialRoomRequirement(roomType).expectedStudents(500).build();
        var room = Room.builder().id(75L).roomCode("QA-ROOM").roomType("STANDARD").capacity(10).isActive(true).build();
        var session = ExamSession.builder().id(80L).examSchedule(schedule).subject(subject).room(room)
                .examDate(request.getStartDate()).timeSlot(1).build();
        when(examScheduleRepository.findById(79L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(79L)).thenReturn(List.of(session));
        when(roomRepository.findAll()).thenReturn(List.of(room));
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators);
        var warning = bottleneckService.analyzeBottlenecksForSchedule(79L).stream()
                .filter(i -> "QA-EMPTY".equals(i.getSubjectCode()) && "ROOM".equals(i.getCategory()))
                .findFirst().orElseThrow();
        assertEquals("ERROR", warning.getSeverity());
        assertEquals(1, warning.getMissingRooms());
        assertEquals(1, warning.getDeficitCount());
        assertEquals("phòng", warning.getDeficitUnit());
        assertFalse(warning.getMessage().contains("40 chỗ"));
        assertFalse(warning.getMessage().contains("500 chỗ"));
        assertTrue(warning.getMessage().contains(roomType));
    }

    @Test
    void selectedLegacyExplicitRoomRequirementRemainsAConflictWithoutSuggestingProhibitedRoomTypes() {
        var schedule = ExamSchedule.builder().id(77L).status("DRAFT").policyVersion(2)
                .startDate(request.getStartDate()).endDate(request.getEndDate()).build();
        var subject = Subject.builder().id(71L).subjectCode("QA-LEGACY").faculty("CNTT").examFormat("ESSAY")
                .specialRoomRequirement("AUDITORIUM").expectedStudents(300).build();
        var room = Room.builder().id(73L).roomCode("QA-ROOM").roomType("STANDARD").capacity(10).isActive(true).build();
        var legacy = Room.builder().id(74L).roomCode("QA-AUD").roomType("AUDITORIUM").capacity(500).isActive(true).build();
        var session = ExamSession.builder().id(78L).examSchedule(schedule).subject(subject).room(legacy)
                .examDate(request.getStartDate()).timeSlot(1).registrations(List.of(StudentRegistration.builder().mssv("QA1").build())).build();
        when(examScheduleRepository.findById(77L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(77L)).thenReturn(List.of(session));
        when(roomRepository.findAll()).thenReturn(List.of(room, legacy));
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators);
        var warnings = bottleneckService.analyzeBottlenecksForSchedule(77L);
        var conflict = warnings.stream().filter(i -> "QA-LEGACY".equals(i.getSubjectCode()) && "ROOM".equals(i.getCategory()))
                .findFirst().orElseThrow();
        assertEquals("ERROR", conflict.getSeverity());
        assertTrue(conflict.getMessage().contains("HC-08"));
        assertEquals("/dashboard/subjects", conflict.getTargetRoute());
        assertTrue(warnings.stream().noneMatch(i -> i.getRecommendation() != null && i.getRecommendation().contains("AUDITORIUM")));
    }

    @Test
    @DisplayName("ESS-44: 2 phương án DRAFT trùng ngày/ca nhưng mỗi phương án đủ giám thị -> không báo INFEASIBLE giả")
    void analyzeBottlenecks_MultipleDraftSchedulesSameSlot_DoesNotDoubleCountProctors() {
        LocalDate examDate = LocalDate.of(2026, 12, 15);
        Room r1 = Room.builder().id(1L).roomCode("A1-101").capacity(50).roomType("STANDARD").isActive(true).build();
        Room r2 = Room.builder().id(2L).roomCode("A1-102").capacity(50).roomType("STANDARD").isActive(true).build();
        Subject sub = Subject.builder()
                .id(1L).subjectCode("IT101").subjectName("Tin học").faculty("CNTT").examFormat("ESSAY")
                .specialRoomRequirement("NONE").expectedStudents(40).build();

        ExamSchedule plan1 = ExamSchedule.builder().id(10L).academicTerm("HK1_2026_2027").status("DRAFT").build();
        ExamSchedule plan2 = ExamSchedule.builder().id(20L).academicTerm("HK1_2026_2027").status("DRAFT").build();

        ExamSession p1s1 = ExamSession.builder().id(101L).examSchedule(plan1).examDate(examDate).timeSlot(2).room(r1).subject(sub).build();
        ExamSession p1s2 = ExamSession.builder().id(102L).examSchedule(plan1).examDate(examDate).timeSlot(2).room(r2).subject(sub).build();
        ExamSession p2s1 = ExamSession.builder().id(201L).examSchedule(plan2).examDate(examDate).timeSlot(2).room(r1).subject(sub).build();
        ExamSession p2s2 = ExamSession.builder().id(202L).examSchedule(plan2).examDate(examDate).timeSlot(2).room(r2).subject(sub).build();

        List<Invigilator> fourProctors = ampleInvigilators.subList(0, 4);
        fourProctors.subList(2, 4).forEach(proctor -> proctor.setDepartmentId(20L));

        when(roomRepository.findAll()).thenReturn(List.of(r1, r2));
        when(subjectRepository.findAll()).thenReturn(List.of(sub));
        when(invigilatorRepository.findAll()).thenReturn(fourProctors);
        when(examScheduleRepository.findAllByAcademicTerm("HK1_2026_2027")).thenReturn(List.of(plan1, plan2));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(p1s1, p1s2));
        when(examSessionRepository.findByExamScheduleId(20L)).thenReturn(List.of(p2s1, p2s2));

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertFalse(bottleneckService.hasInfeasibleBottlenecks(items));
        assertTrue(items.stream().noneMatch(i -> "PROCTOR".equals(i.getCategory())));
    }

    @Test
    @DisplayName("ESS-44: Bỏ qua các ca thi thuộc lịch ARCHIVED hoặc COMPLETED trùng khung ngày")
    void analyzeBottlenecks_ArchivedAndCompletedSchedules_AreIgnored() {
        LocalDate examDate = LocalDate.of(2026, 12, 15);
        Room r1 = Room.builder().id(1L).roomCode("A1-101").capacity(50).roomType("STANDARD").isActive(true).build();
        Room r2 = Room.builder().id(2L).roomCode("A1-102").capacity(50).roomType("STANDARD").isActive(true).build();
        Subject sub = Subject.builder()
                .id(1L).subjectCode("IT101").subjectName("Tin học").faculty("CNTT").examFormat("ESSAY")
                .specialRoomRequirement("NONE").expectedStudents(40).build();

        ExamSchedule archived = ExamSchedule.builder().id(30L).academicTerm("HK1_2026_2027").status("ARCHIVED").build();
        ExamSchedule completed = ExamSchedule.builder().id(31L).academicTerm("HK1_2026_2027").status("COMPLETED").build();

        ExamSession s1 = ExamSession.builder().id(301L).examSchedule(archived).examDate(examDate).timeSlot(1).room(r1).subject(sub).build();
        ExamSession s2 = ExamSession.builder().id(302L).examSchedule(archived).examDate(examDate).timeSlot(1).room(r2).subject(sub).build();
        ExamSession s3 = ExamSession.builder().id(303L).examSchedule(completed).examDate(examDate).timeSlot(1).room(r1).subject(sub).build();

        List<Invigilator> twoProctors = ampleInvigilators.subList(0, 2);
        twoProctors.subList(1, 2).forEach(proctor -> proctor.setDepartmentId(20L));

        when(roomRepository.findAll()).thenReturn(List.of(r1, r2));
        when(subjectRepository.findAll()).thenReturn(List.of(sub));
        when(invigilatorRepository.findAll()).thenReturn(twoProctors);
        when(examScheduleRepository.findAllByAcademicTerm("HK1_2026_2027")).thenReturn(List.of(archived, completed));
        lenient().when(examSessionRepository.findAll()).thenReturn(List.of(s1, s2, s3));

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertFalse(bottleneckService.hasInfeasibleBottlenecks(items));
        assertTrue(items.stream().noneMatch(i -> "PROCTOR".equals(i.getCategory())));
        verify(examSessionRepository, never()).findByExamScheduleId(30L);
        verify(examSessionRepository, never()).findByExamScheduleId(31L);
    }

    @Test
    @DisplayName("ESS-44 / ESS-41: Môn legacy SPECIAL_ROOM không được xếp vào AUDITORIUM trong kỳ campus mới")
    void analyzeBottlenecks_SpecialRoomSubjectWithActiveAuditorium_IsRejectedForNewCampus() {
        Room auditorium = Room.builder()
                .id(1L).roomCode("HT-A").capacity(120).roomType("AUDITORIUM").isActive(true).build();
        Subject specialSub = Subject.builder()
                .id(1L).subjectCode("ART101").subjectName("Hình họa kiến trúc")
                .examFormat("ESSAY").specialRoomRequirement("SPECIAL_ROOM")
                .expectedStudents(100).build();

        when(roomRepository.findAll()).thenReturn(List.of(auditorium));
        when(subjectRepository.findAll()).thenReturn(List.of(specialSub));
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators);

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertFalse(items.isEmpty());
        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
    }

    @Test
    @DisplayName("ESS-44 / ESS-41: Môn tự luận vượt sức chứa phòng campus -> báo ERROR")
    void analyzeBottlenecks_SpecialRoomSubjectExceedsSpecialCapacity_ReportsError() {
        Room auditorium = Room.builder()
                .id(1L).roomCode("HT-A").capacity(100).roomType("STANDARD").isActive(true).build();
        Subject specialSub = Subject.builder()
                .id(1L).subjectCode("ART102").subjectName("Thiết kế đồ họa")
                .examFormat("ESSAY").specialRoomRequirement("NONE")
                .expectedStudents(150).build();

        when(roomRepository.findAll()).thenReturn(List.of(auditorium));
        when(subjectRepository.findAll()).thenReturn(List.of(specialSub));
        when(invigilatorRepository.findAll()).thenReturn(ampleInvigilators);

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        BottleneckItemDTO err = items.stream()
                .filter(i -> BottleneckAnalysisService.SEVERITY_ERROR.equals(i.getSeverity())
                        && "ART102".equals(i.getSubjectCode()))
                .findFirst()
                .orElseThrow();
        assertEquals(50, err.getDeficitCount());
        assertEquals("ROOM", err.getCategory());
    }

    @Test
    @DisplayName("ESS-44: Môn có expectedStudents=0 vẫn cần tối thiểu 1 phòng (2 giám thị) giống Solver -> phát hiện thiếu PROCTOR_QUOTA")
    void analyzeBottlenecks_ZeroDemandSubjectsExceedProctorQuota_ReportsProctorQuotaError() {
        Room theory1 = Room.builder().id(1L).roomCode("A1-101").capacity(50).roomType("STANDARD").isActive(true).build();
        List<Subject> manyZeroDemandSubjects = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            manyZeroDemandSubjects.add(Subject.builder()
                    .id((long) i)
                    .subjectCode("SUB" + i)
                    .subjectName("Môn " + i)
                    .examFormat("ESSAY")
                    .specialRoomRequirement("NONE")
                    .expectedStudents(0)
                    .build());
        }
        List<Invigilator> limitedInvigilators = List.of(
                Invigilator.builder().id(1L).teacherCode("GV1").fullName("GV 1").facultyId(1L).maxDutySlots(4).isActive(true).build(),
                Invigilator.builder().id(2L).teacherCode("GV2").fullName("GV 2").facultyId(1L).maxDutySlots(4).isActive(true).build()
        );

        when(roomRepository.findAll()).thenReturn(List.of(theory1));
        when(subjectRepository.findAll()).thenReturn(manyZeroDemandSubjects);
        when(invigilatorRepository.findAll()).thenReturn(limitedInvigilators);

        List<BottleneckItemDTO> items = bottleneckService.analyzeBottlenecks(request);

        assertTrue(bottleneckService.hasInfeasibleBottlenecks(items));
        BottleneckItemDTO quotaErr = items.stream()
                .filter(i -> BottleneckAnalysisService.SEVERITY_ERROR.equals(i.getSeverity())
                        && "PROCTOR_QUOTA".equals(i.getSubjectCode()))
                .findFirst()
                .orElseThrow();
        assertEquals(12, quotaErr.getDeficitCount());
        assertEquals("PROCTOR", quotaErr.getCategory());
    }

    @Test
    void ordinaryGeneralAdmissionCountsOnlyStaffOfKnownFaculty() {
        var subject = Subject.builder().id(81L).subjectCode("GENERAL-QA").subjectName("General QA")
                .faculty("CNTT").isGeneral(true).examFormat("MULTIPLE_CHOICE").expectedStudents(20).build();
        var room = Room.builder().id(81L).roomCode("QA-ROOM").roomType("STANDARD").capacity(35).isActive(true).build();
        when(roomRepository.findAll()).thenReturn(List.of(room));
        when(subjectRepository.findAll()).thenReturn(List.of(subject));
        when(invigilatorRepository.findAll()).thenReturn(List.of(
                Invigilator.builder().id(82L).facultyId(2L).maxDutySlots(10).isActive(true).build()));
        var result = bottleneckService.analyzeBottlenecks(request);
        assertTrue(result.stream().anyMatch(item -> "ERROR".equals(item.getSeverity())
                && item.getMessage().contains("[HC-06]") && "GENERAL-QA".equals(item.getSubjectCode())));
    }

}
