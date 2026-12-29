package com.ess.modules.solver.validator;

import com.ess.common.enums.EnrollmentType;
import com.ess.modules.constraint.dto.ConstraintDTO;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.mapper.StudentMapper;
import com.ess.modules.student.service.helper.StudentFlagClassifier;
import com.ess.modules.student.service.helper.StudentFlagClassifier.ClassificationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HardConstraintValidatorTest {

    private HardConstraintValidator validator;
    private Room standardRoom;
    private Room labRoom;
    private Subject mathSubject;
    private Subject itSubject;

    @BeforeEach
    void setUp() {
        validator = new HardConstraintValidator();

        standardRoom = Room.builder()
                .id(1L)
                .roomCode("A101")
                .capacity(40)
                .roomType("STANDARD")
                .build();

        labRoom = Room.builder()
                .id(2L)
                .roomCode("LAB201")
                .capacity(30)
                .roomType("LAB")
                .build();

        mathSubject = Subject.builder()
                .id(1L)
                .subjectCode("MATH101")
                .subjectName("Toán Cao Cấp")
                .examFormat("MULTIPLE_CHOICE").isGeneral(true)
                .build();

        itSubject = Subject.builder()
                .id(2L)
                .subjectCode("IT_LAB").responsibleDepartmentId(71L)
                .subjectName("Thực hành Tin học").faculty("CNTT")
                .isGeneral(false)
                .build();
    }

    @Test
    void v2DurationMustBeCanonicalAndMatchSubject() {
        var v2 = com.ess.modules.schedule.entity.ExamSchedule.builder().policyVersion(2).build();
        for (int value : new int[]{0, 59, 75, 105, 121, 60, 90, 120}) {
            var subject = Subject.builder().id(80L).subjectCode("DURATION").examFormat("MULTIPLE_CHOICE")
                    .defaultDuration(value).build();
            var session = ExamSession.builder().id(81L).examSchedule(v2).subject(subject)
                    .examDate(LocalDate.of(2027, 1, 4)).timeSlot(1).durationMinutes(value)
                    .room(standardRoom).build();
            boolean actual = validator.validateHardConstraints(List.of(session), List.of()).stream()
                    .anyMatch(c -> "HC09_INVALID_TIME_SLOT".equals(c.getConflictType()));
            assertEquals(!List.of(60, 90, 120).contains(value), actual, "duration=" + value);
        }
        var subject = Subject.builder().id(80L).subjectCode("DURATION").examFormat("MULTIPLE_CHOICE")
                .defaultDuration(90).build();
        var mismatch = ExamSession.builder().id(82L).examSchedule(v2).subject(subject)
                .examDate(LocalDate.of(2027, 1, 4)).timeSlot(1).durationMinutes(60)
                .room(standardRoom).build();
        assertTrue(validator.validateHardConstraints(List.of(mismatch), List.of()).stream()
                .anyMatch(c -> "HC09_INVALID_TIME_SLOT".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-33: Phát hiện xung đột khi 1 sinh viên thi 2 môn cùng một ca thi")
    void testStudentConflictSameSlot() {
        LocalDate date = LocalDate.of(2026, 12, 1);

        StudentRegistration reg1 = StudentRegistration.builder()
                .mssv("4651050001")
                .fullName("Nguyễn Văn A")
                .build();

        StudentRegistration reg2 = StudentRegistration.builder()
                .mssv("4651050001") // Trùng MSSV
                .fullName("Nguyễn Văn A")
                .build();

        ExamSession session1 = ExamSession.builder()
                .id(101L)
                .examDate(date)
                .timeSlot(1)
                .room(standardRoom)
                .subject(mathSubject)
                .registrations(new ArrayList<>(Collections.singletonList(reg1)))
                .build();

        ExamSession session2 = ExamSession.builder()
                .id(102L)
                .examDate(date)
                .timeSlot(1) // Trùng ca 1 cùng ngày
                .room(labRoom)
                .subject(itSubject)
                .registrations(new ArrayList<>(Collections.singletonList(reg2)))
                .build();

        List<Conflict> conflicts = validator.validateHardConstraints(Arrays.asList(session1, session2), Collections.emptyList());

        assertFalse(conflicts.isEmpty(), "Phải phát hiện xung đột trùng ca thi của sinh viên");
        assertTrue(conflicts.stream().anyMatch(c -> "STUDENT_TIME_CONFLICT".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-33: Phát hiện phòng thi bị quá tải sức chứa")
    void testRoomCapacityOverflow() {
        LocalDate date = LocalDate.of(2026, 12, 1);
        Room smallRoom = Room.builder().id(3L).roomCode("C301").capacity(2).roomType("STANDARD").build();

        List<StudentRegistration> regs = Arrays.asList(
                StudentRegistration.builder().mssv("SV1").fullName("SV 1").build(),
                StudentRegistration.builder().mssv("SV2").fullName("SV 2").build(),
                StudentRegistration.builder().mssv("SV3").fullName("SV 3").build() // 3 thí sinh > sức chứa 2
        );

        ExamSession session = ExamSession.builder()
                .id(103L)
                .examDate(date)
                .timeSlot(2)
                .room(smallRoom)
                .subject(mathSubject)
                .registrations(regs)
                .build();

        List<Conflict> conflicts = validator.validateHardConstraints(Collections.singletonList(session), Collections.emptyList());

        assertTrue(conflicts.stream().anyMatch(c -> "ROOM_CAPACITY_OVERFLOW".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-61: Phát hiện môn thi thực hành Tin học nhưng bị xếp vào phòng lý thuyết thường")
    void testSpecialRoomMismatch() {
        LocalDate date = LocalDate.of(2026, 12, 2);

        ExamSession session = ExamSession.builder()
                .id(104L)
                .examDate(date)
                .timeSlot(1)
                .room(standardRoom) // Phòng STANDARD thay vì LAB
                .subject(itSubject) // Môn yêu cầu LAB
                .registrations(Collections.emptyList())
                .build();

        List<Conflict> conflicts = validator.validateHardConstraints(Collections.singletonList(session), Collections.emptyList());

        assertTrue(conflicts.stream().anyMatch(c -> "SPECIAL_ROOM_MISMATCH".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("HC-08: Từ chối phòng máy tính cho môn thực hành Tin học; LAB bắt buộc")
    void testComputerRoomDoesNotMatchPracticalSubject() {
        Room computerRoom = Room.builder().id(3L).roomCode("C301").roomType("COMPUTER_ROOM").build();
        ExamSession session = ExamSession.builder()
                .id(107L)
                .examDate(LocalDate.of(2026, 12, 2))
                .timeSlot(1)
                .room(computerRoom)
                .subject(itSubject)
                .registrations(Collections.emptyList())
                .build();

        List<Conflict> conflicts = validator.validateHardConstraints(
                Collections.singletonList(session), Collections.emptyList());

        assertTrue(conflicts.stream().anyMatch(c -> "SPECIAL_ROOM_MISMATCH".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-61: Phát hiện giảng viên bị xếp lịch vào ca bận đã khai báo")
    void testInvigilatorBusyTimeConflict() {
        LocalDate date = LocalDate.of(2026, 12, 3);
        Invigilator inv = Invigilator.builder().id(99L).teacherCode("GV099").fullName("ThS. Trần Văn X").build();

        ExamSession session = ExamSession.builder()
                .id(105L)
                .examDate(date)
                .timeSlot(3)
                .room(standardRoom)
                .subject(mathSubject)
                .invigilators(Collections.singletonList(inv))
                .registrations(Collections.emptyList())
                .build();

        BusyTimeDTO busy = BusyTimeDTO.builder()
                .teacherId(99L)
                .busyDate(date)
                .busySlot(3)
                .reason("Công tác khoa học")
                .build();

        List<Conflict> conflicts = validator.validateHardConstraints(Collections.singletonList(session), Collections.singletonList(busy));

        assertTrue(conflicts.stream().anyMatch(c -> "INVIGILATOR_BUSY_TIME".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-62: Kéo thả ca thi sang vị trí mới hợp lệ -> Không có xung đột")
    void testDragDropValidMove() {
        LocalDate oldDate = LocalDate.of(2026, 12, 4);
        LocalDate targetDate = LocalDate.of(2026, 12, 5);

        Invigilator inv1 = Invigilator.builder().id(201L).fullName("GV A").maxDutySlots(6).facultyId(2L).build();
        ExamSession session = ExamSession.builder()
                .id(106L)
                .examDate(oldDate)
                .timeSlot(1)
                .room(standardRoom)
                .subject(mathSubject)
                .invigilators(List.of(inv1))
                .registrations(Collections.emptyList())
                .build();

        List<Conflict> conflicts = validator.validateDragDrop(session, targetDate, 2, standardRoom, Collections.emptyList());

        assertTrue(conflicts.isEmpty(), "Kéo thả hợp lệ thì không được có xung đột: " + conflicts);
    }

    @Test
    @DisplayName("[ESS-91] Tích hợp gắn cờ (RETAKE/ADVANCED/COMPOSITE) và HC-01: Trùng ca -> STUDENT_TIME_CONFLICT, khác ca -> hợp lệ")
    void testFlaggedStudentsCrossCourseConflictSameSlotAndResolvedDifferentSlot() {
        // Keep the practical exam valid under HC-07 so this fixture isolates HC-01.
        var hc07 = new Hc07DepartmentPolicy();

        validator.setHc07DepartmentPolicy(hc07);
        var practicalTeam = List.of(
                Invigilator.builder().id(701L).facultyId(1L).departmentId(71L).build(),
                Invigilator.builder().id(702L).facultyId(1L).departmentId(71L).build());
        StudentFlagClassifier classifier = new StudentFlagClassifier();
        StudentMapper mapper = new StudentMapper();
        LocalDate examDate = LocalDate.of(2026, 12, 10);

        Student retakeStudent = Student.builder()
                .studentCode("4451050001")
                .fullName("Nguyễn Văn Học Lại")
                .className("K44-CNTT")
                .faculty("Khoa Công nghệ Thông tin")
                .cohortYear(44)
                .build();
        Student advancedStudent = Student.builder()
                .studentCode("4751050002")
                .fullName("Trần Thị Học Vượt")
                .className("K47-CNTT")
                .faculty("Khoa Công nghệ Thông tin")
                .cohortYear(47)
                .build();
        Student compositeStudent = Student.builder()
                .studentCode("4651020003")
                .fullName("Lê Văn Học Ghép")
                .className("K46-KTPM01")
                .faculty("Khoa Công nghệ Thông tin")
                .cohortYear(46)
                .build();

        StudentEnrollment retakeEnrollment = StudentEnrollment.builder()
                .id(1L).student(retakeStudent).studentCode("4451050001")
                .subjectCode("MATH101").courseClassCode("K46_MATH_01").semesterId("2025.1").build();
        StudentEnrollment advancedEnrollment = StudentEnrollment.builder()
                .id(2L).student(advancedStudent).studentCode("4751050002")
                .subjectCode("MATH101").courseClassCode("K46_MATH_01").semesterId("2025.1").build();
        StudentEnrollment compositeEnrollment = StudentEnrollment.builder()
                .id(3L).student(compositeStudent).studentCode("4651020003")
                .subjectCode("MATH101").courseClassCode("K46_CNTT_01").semesterId("2025.1").build();

        applyClassification(classifier, retakeEnrollment, EnrollmentType.RETAKE);
        applyClassification(classifier, advancedEnrollment, EnrollmentType.ADVANCED);
        applyClassification(classifier, compositeEnrollment, EnrollmentType.COMPOSITE);

        StudentDTO retakeDto = mapper.toStudentDTO(retakeEnrollment);
        assertEquals(EnrollmentType.RETAKE, retakeDto.getEnrollmentType());
        assertTrue(retakeDto.isRetake());

        List<StudentRegistration> session1Regs = List.of(
                StudentRegistration.builder().mssv(retakeDto.getMssv()).fullName(retakeDto.getFullName()).build(),
                StudentRegistration.builder().mssv("4751050002").fullName("Trần Thị Học Vượt").build(),
                StudentRegistration.builder().mssv("4651020003").fullName("Lê Văn Học Ghép").build()
        );
        List<StudentRegistration> session2Regs = List.of(
                StudentRegistration.builder().mssv(retakeDto.getMssv()).fullName(retakeDto.getFullName()).build(),
                StudentRegistration.builder().mssv("4751050002").fullName("Trần Thị Học Vượt").build(),
                StudentRegistration.builder().mssv("4651020003").fullName("Lê Văn Học Ghép").build()
        );

        ExamSession sameSlotSession1 = ExamSession.builder()
                .id(201L).examDate(examDate).timeSlot(1).room(standardRoom).subject(mathSubject)
                .registrations(session1Regs).build();
        ExamSession sameSlotSession2 = ExamSession.builder()
                .id(202L).examDate(examDate).timeSlot(1).room(labRoom).subject(itSubject)
                .invigilators(practicalTeam).registrations(session2Regs).build();

        List<Conflict> sameSlotConflicts = validator.validateHardConstraints(
                Arrays.asList(sameSlotSession1, sameSlotSession2), Collections.emptyList());

        assertEquals(3, sameSlotConflicts.size());
        assertTrue(sameSlotConflicts.stream()
                .allMatch(c -> "STUDENT_TIME_CONFLICT".equals(c.getConflictType()) && c.isHardConstraint()));

        ExamSession differentSlotSession2 = ExamSession.builder()
                .id(203L).examDate(examDate).timeSlot(2).room(labRoom).subject(itSubject)
                .invigilators(practicalTeam).registrations(session2Regs).build();

        List<Conflict> resolvedConflicts = validator.validateHardConstraints(
                Arrays.asList(sameSlotSession1, differentSlotSession2), Collections.emptyList());

        assertTrue(resolvedConflicts.isEmpty(), "Xếp khác ca thi cho sinh viên đặc thù phải không còn xung đột HC-01");
    }

    @Test
    @DisplayName("resolveSubjectFacultyId ánh xạ đúng đa khoa gồm Lý luận chính trị/Luật (6L) tách biệt Vật lý/Sư phạm (4L)")
    void resolveSubjectFacultyId_MapsExtendedFacultiesAndRespectsPoliticsPrecedence() {
        assertEquals(1L, validator.resolveSubjectFacultyId("Khoa Công nghệ thông tin"));
        assertEquals(1L, validator.resolveSubjectFacultyId("Khoa Khoa học máy tính"));
        assertEquals(2L, validator.resolveSubjectFacultyId("Khoa Tài chính Ngân hàng"));
        assertEquals(3L, validator.resolveSubjectFacultyId("Khoa Ngoại ngữ - Tiếng Nhật"));
        assertEquals(6L, validator.resolveSubjectFacultyId("Khoa Lý luận chính trị"));
        assertEquals(6L, validator.resolveSubjectFacultyId("Khoa Luật"));
        assertEquals(6L, validator.resolveSubjectFacultyId("Khoa Khoa học xã hội và Nhân văn"));
        assertEquals(7L, validator.resolveSubjectFacultyId("Khoa Vật lý - Sư phạm"));
        assertEquals(7L, validator.resolveSubjectFacultyId("Khoa Toán - Hóa - Sinh"));
        assertEquals(5L, validator.resolveSubjectFacultyId("Khoa Kỹ thuật Cơ khí"));
        assertNull(validator.resolveSubjectFacultyId("   "));
    }

    @Test
    @DisplayName("[ESS-54] HC-06 quy đổi mã Khoa V23 sang ID Solver: CNTT 1→1, Toán 2→4, Kinh tế 3→2, Kỹ thuật 4→5, Ngoại ngữ 5→3")
    void toSolverFacultyId_SyncsV23CatalogWithSolverIds() {
        assertEquals(1L, validator.toSolverFacultyId(1L));
        assertEquals(4L, validator.toSolverFacultyId(2L));
        assertEquals(2L, validator.toSolverFacultyId(3L));
        assertEquals(5L, validator.toSolverFacultyId(4L));
        assertEquals(3L, validator.toSolverFacultyId(5L));
        // Giữ nguyên ID Solver hiện có cho các Khoa mở rộng
        assertEquals(6L, validator.toSolverFacultyId(6L));
        assertEquals(7L, validator.toSolverFacultyId(7L));
        assertNull(validator.toSolverFacultyId(null));
    }

    @Test
    void mandatoryHc06RejectsWrongFacultyEvenWhenLegacyConfigRowIsDisabled() {
        var config = mock(ConstraintConfigService.class);
        when(config.getHardConstraints()).thenReturn(List.of(
                ConstraintDTO.builder().constraintCode("HC-06").isEnabled(false).build()));
        validator.setConstraintConfigService(config);
        var mathTeacher = Invigilator.builder().id(1L).facultyId(2L).build();
        var itTeacher = Invigilator.builder().id(2L).facultyId(1L).build();
        var session = ExamSession.builder().id(502L).examDate(LocalDate.of(2027, 1, 4))
                .timeSlot(1).room(standardRoom).subject(mathSubject)
                .invigilators(List.of(mathTeacher, itTeacher)).build();

        assertTrue(validator.validateAll9HardConstraints(List.of(session), List.of(), true).stream()
                .anyMatch(c -> "HC06_FACULTY_MISMATCH".equals(c.getConflictType())));

        var secondMathTeacher = Invigilator.builder().id(3L).facultyId(2L).build();
        session.setInvigilators(List.of(mathTeacher, secondMathTeacher));
        assertTrue(validator.validateAll9HardConstraints(List.of(session), List.of(), true).stream()
                .noneMatch(c -> "HC06_FACULTY_MISMATCH".equals(c.getConflictType())));
    }

    @Test
    void strictHc04ReportsTwoEntriesRepresentingOnlyOneTeacher() {
        Invigilator teacher = Invigilator.builder().id(1L).build();
        ExamSession session = ExamSession.builder().id(501L).examDate(LocalDate.of(2027, 1, 4))
                .timeSlot(1).invigilators(List.of(teacher, teacher)).build();

        assertTrue(validator.validateAll9HardConstraints(List.of(session), List.of(), true).stream()
                .anyMatch(c -> "HC04_INVIGILATOR_COUNT".equals(c.getConflictType())));
        assertTrue(validator.validateAll9HardConstraints(List.of(session), List.of(), false).stream()
                .noneMatch(c -> "HC04_INVIGILATOR_COUNT".equals(c.getConflictType())));
    }

    @Test
    void dragProjectionKeepsSavedMcqStaffingAndActualDuration() {
        LocalDate date = LocalDate.of(2027, 1, 4);
        var subject = Subject.builder().id(80L).subjectCode("MCQ90").faculty("CNTT")
                .examFormat("MULTIPLE_CHOICE").isGeneral(true).defaultDuration(90).build();
        var first = Invigilator.builder().id(201L).facultyId(1L).departmentId(9L).isActive(true).build();
        var second = Invigilator.builder().id(202L).facultyId(1L).departmentId(9L).isActive(true).build();
        for (int version : new int[]{1, 2, 3}) {
            var schedule = com.ess.modules.schedule.entity.ExamSchedule.builder().id(7L).policyVersion(version).build();
            var row = ExamSession.builder().id(81L).examSchedule(schedule).subject(subject)
                    .examDate(date).timeSlot(1).room(standardRoom).durationMinutes(90)
                    .invigilators(version == 3 ? List.of(first, second) : List.of(first)).build();
            var valid = validator.validateMandatoryDragDrop(row, date, 2, standardRoom,
                    List.of(), List.of(), names -> java.util.Map.of());
            assertTrue(valid.isEmpty(), "policy version=" + version + " conflicts=" + valid);
            assertSame(schedule, row.getExamSchedule());
            assertEquals(1, row.getTimeSlot());
            if (version == 3) {
                row.setInvigilators(List.of(first));
                assertTrue(validator.validateMandatoryDragDrop(row, date, 2, standardRoom,
                        List.of(), List.of(), names -> java.util.Map.of()).stream()
                        .anyMatch(c -> "HC04_INVIGILATOR_COUNT".equals(c.getConflictType())));
                row.setInvigilators(List.of(first, first));
                assertTrue(validator.validateMandatoryDragDrop(row, date, 2, standardRoom,
                        List.of(), List.of(), names -> java.util.Map.of()).stream()
                        .anyMatch(c -> "HC04_INVIGILATOR_COUNT".equals(c.getConflictType())));
                row.setInvigilators(List.of(first, second));
                row.setDurationMinutes(60);
                assertTrue(validator.validateMandatoryDragDrop(row, date, 2, standardRoom,
                        List.of(), List.of(), names -> java.util.Map.of()).stream()
                        .anyMatch(c -> "HC09_INVALID_TIME_SLOT".equals(c.getConflictType())));
            }
        }
    }
    private void applyClassification(
            StudentFlagClassifier classifier,
            StudentEnrollment enrollment,
            EnrollmentType expectedType
    ) {
        ClassificationResult result = classifier.classifyEnrollment(enrollment);
        assertEquals(expectedType, result.enrollmentType());
        enrollment.setEnrollmentType(result.enrollmentType());
        enrollment.setFlagReason(result.flagReason());
    }
}
