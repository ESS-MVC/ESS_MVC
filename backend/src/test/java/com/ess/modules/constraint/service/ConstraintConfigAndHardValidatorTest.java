package com.ess.modules.constraint.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.dto.ConstraintDTO;
import com.ess.modules.constraint.entity.ConstraintConfig;
import com.ess.modules.constraint.repository.ConstraintConfigRepository;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * ESS-174 & ESS-178: Unit Tests cho ConstraintConfigService và đầy đủ 9 Hard Constraints (HC-01..HC-09).
 */
@ExtendWith(MockitoExtension.class)
class ConstraintConfigAndHardValidatorTest {

    @Mock
    private ConstraintConfigRepository constraintConfigRepository;

    @InjectMocks
    private ConstraintConfigService constraintConfigService;

    private HardConstraintValidator validator;
    private LocalDate examDate;

    @BeforeEach
    void setUp() {
        validator = new HardConstraintValidator();
        var hc07 = new Hc07DepartmentPolicy();

        validator.setHc07DepartmentPolicy(hc07);
        examDate = LocalDate.of(2026, 12, 10);
    }

    @Test
    @DisplayName("ESS-174: Lưu cấu hình ràng buộc cứng thành công")
    void saveHardConstraintsSuccess() {
        when(constraintConfigRepository.findByConstraintCode("HC-01")).thenReturn(Optional.empty());
        when(constraintConfigRepository.save(any(ConstraintConfig.class))).thenAnswer(inv -> inv.getArgument(0));

        List<ConstraintDTO> res = constraintConfigService.saveHardConstraints(List.of(
                ConstraintDTO.builder().constraintCode("hc-01").description("Không trùng SV").isHard(true).penaltyWeight(100).isEnabled(true).build()
        ));

        assertEquals(1, res.size());
        assertEquals("HC-01", res.get(0).getConstraintCode());
        assertTrue(res.get(0).isHard());
    }

    @Test
    @DisplayName("ESS-174: Từ chối danh sách ràng buộc cứng rỗng")
    void saveHardConstraintsEmptyThrows() {
        assertThrows(BusinessException.class, () -> constraintConfigService.saveHardConstraints(Collections.emptyList()));
    }

    @Test
    @DisplayName("Phase 1: Chặn tắt ràng buộc cứng bất khả xâm phạm HC-01..HC-09")
    void saveHardConstraintsRejectsDisablingHardConstraints() {
        assertThrows(BusinessException.class, () -> constraintConfigService.saveHardConstraints(List.of(
                ConstraintDTO.builder().constraintCode("HC-01").description("Không trùng SV").isHard(true).penaltyWeight(100).isEnabled(false).build()
        )));
        assertThrows(BusinessException.class, () -> constraintConfigService.saveHardConstraints(List.of(
                ConstraintDTO.builder().constraintCode("HC-04").description("Cố định 2 giám thị").isHard(true).penaltyWeight(100).isEnabled(false).build()
        )));
        assertTrue(constraintConfigService.isHardConstraintEnabled("HC-04"));
    }

    @Test
    @DisplayName("QA BUG-04: Từ chối mã ràng buộc không hợp lệ, trọng số âm, mô tả quá dài và mã mềm ngoài whitelist")
    void rejectUnknownCodesNegativeWeightAndOversizedDescription() {
        assertThrows(BusinessException.class, () -> constraintConfigService.saveHardConstraints(List.of(
                ConstraintDTO.builder().constraintCode("HC-999' OR 1=1--").description("test").isHard(true).penaltyWeight(100).isEnabled(true).build()
        )));
        assertThrows(BusinessException.class, () -> constraintConfigService.saveHardConstraints(List.of(
                ConstraintDTO.builder().constraintCode("HC-01").description("test").isHard(true).penaltyWeight(-10).isEnabled(true).build()
        )));
        assertThrows(BusinessException.class, () -> constraintConfigService.saveHardConstraints(List.of(
                ConstraintDTO.builder().constraintCode("HC-01").description("A".repeat(300)).isHard(true).penaltyWeight(100).isEnabled(true).build()
        )));
        assertThrows(BusinessException.class, () -> constraintConfigService.saveSoftWeights(Map.of("SC-999", 5)));
    }

    @Test
    @DisplayName("ESS-174: Lấy danh sách cấu hình ràng buộc cứng từ DB")
    void getHardConstraintsReturnsList() {
        when(constraintConfigRepository.findByIsHardTrueOrderByConstraintCodeAsc()).thenReturn(List.of(
                ConstraintConfig.builder().constraintCode("HC-01").description("No student conflict").isHard(true).isEnabled(true).penaltyWeight(100).build()
        ));
        List<ConstraintDTO> list = constraintConfigService.getHardConstraints();
        assertEquals(1, list.size());
        assertEquals("HC-01", list.get(0).getConstraintCode());
    }

    @Test
    void historicalDisabledCanonicalRowsExposeAllNineRulesAsMandatoryWithoutRewritingRows() {
        var codes = List.of("HC-01", "HC-02", "HC-03", "HC-04", "HC-05", "HC-06", "HC-07", "HC-08", "HC-09");
        var legacyRows = codes.stream()
                .map(code -> ConstraintConfig.builder().constraintCode(code)
                        .isHard(true).isEnabled(false).penaltyWeight(100).build())
                .toList();
        when(constraintConfigRepository.findByIsHardTrueOrderByConstraintCodeAsc()).thenReturn(legacyRows);

        var effective = constraintConfigService.getHardConstraints();

        assertEquals(codes, effective.stream().map(ConstraintDTO::getConstraintCode).toList());
        assertTrue(effective.stream().allMatch(ConstraintDTO::isEnabled));
        for (String code : codes) {
            assertTrue(constraintConfigService.isHardConstraintEnabled(code));
        }
        assertTrue(legacyRows.stream().noneMatch(ConstraintConfig::isEnabled));
        verify(constraintConfigRepository, never()).save(any(ConstraintConfig.class));
    }

    @Test
    void historicalDisabledHc07DoesNotSkipMissingDepartmentInSharedPolicyOrSolver() {
        var staleHc07 = ConstraintConfig.builder().constraintCode("HC-07")
                .isHard(true).isEnabled(false).penaltyWeight(100).build();
        when(constraintConfigRepository.findByIsHardTrueOrderByConstraintCodeAsc()).thenReturn(List.of(staleHc07));
        var subject = Subject.builder().subjectCode("SYNTH-HC07").examFormat("ORAL").build();
        var hc07 = new Hc07DepartmentPolicy();
        validator.setConstraintConfigService(constraintConfigService);
        validator.setHc07DepartmentPolicy(hc07);

        assertTrue(constraintConfigService.getHardConstraints().getFirst().isEnabled());
        assertTrue(hc07.resolve(subject).unresolved());
        assertTrue(validator.resolveHc07Requirements(List.of(subject)).get(subject).unresolved());
        assertFalse(staleHc07.isEnabled());
        verify(constraintConfigRepository, never()).save(any(ConstraintConfig.class));
    }

    @Test
    @DisplayName("ESS-174: HC-01 phát hiện sinh viên học ghép/lại thi trùng ca")
    void hc01DetectsStudentTimeConflict() {
        StudentRegistration r1 = StudentRegistration.builder().mssv("4651050001").fullName("Nguyễn Văn An").build();
        StudentRegistration r2 = StudentRegistration.builder().mssv("4651050001").fullName("Nguyễn Văn An").build();
        ExamSession s1 = buildSession(1L, examDate, 1, buildRoom(1L, "A101", 40, "THEORY"), List.of(r1), twoInvigilators(1L, 2L, 1L, 1L));
        ExamSession s2 = buildSession(2L, examDate, 1, buildRoom(2L, "A102", 40, "THEORY"), List.of(r2), twoInvigilators(3L, 4L, 1L, 1L));

        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s1, s2), List.of(), true);
        assertTrue(conflicts.stream().anyMatch(c -> "STUDENT_TIME_CONFLICT".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-174: HC-02 phát hiện 2 môn thi trùng cùng 1 phòng trong cùng 1 ca")
    void hc02DetectsRoomDuplicate() {
        Room room = buildRoom(1L, "A101", 40, "THEORY");
        ExamSession s1 = buildSession(1L, examDate, 2, room, List.of(), twoInvigilators(1L, 2L, 1L, 1L));
        ExamSession s2 = buildSession(2L, examDate, 2, room, List.of(), twoInvigilators(3L, 4L, 1L, 1L));

        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s1, s2), List.of(), true);
        assertTrue(conflicts.stream().anyMatch(c -> "ROOM_DUPLICATE".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-174: HC-03 biên sức chứa — bằng đúng sức chứa hợp lệ")
    void hc03ExactCapacityIsValid() {
        Room room = buildRoom(1L, "A101", 2, "STANDARD");
        List<StudentRegistration> regs = List.of(
                StudentRegistration.builder().mssv("SV01").fullName("A").build(),
                StudentRegistration.builder().mssv("SV02").fullName("B").build()
        );
        ExamSession s = buildSession(1L, examDate, 1, room, regs, List.of(twoInvigilators(1L, 2L, 2L, 1L).getFirst()));
        s.getSubject().setExamFormat("MULTIPLE_CHOICE");
        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s), List.of(), true);
        assertTrue(conflicts.isEmpty());
    }

    @Test
    @DisplayName("ESS-174: HC-03 biên sức chứa — vượt quá 1 sinh viên bị báo vi phạm")
    void hc03ExceedByOneStudentFails() {
        Room room = buildRoom(1L, "A101", 2, "THEORY");
        List<StudentRegistration> regs = List.of(
                StudentRegistration.builder().mssv("SV01").fullName("A").build(),
                StudentRegistration.builder().mssv("SV02").fullName("B").build(),
                StudentRegistration.builder().mssv("SV03").fullName("C").build()
        );
        ExamSession s = buildSession(1L, examDate, 1, room, regs, twoInvigilators(1L, 2L, 1L, 1L));
        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s), List.of(), true);
        assertTrue(conflicts.stream().anyMatch(c -> "ROOM_CAPACITY_OVERFLOW".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-178: HC-04 phòng chỉ có 1 giám thị bị báo vi phạm")
    void hc04SingleInvigilatorFails() {
        Invigilator inv1 = Invigilator.builder().id(1L).fullName("GV 1").maxDutySlots(8).build();
        ExamSession s = buildSession(1L, examDate, 1, buildRoom(1L, "A101", 40, "THEORY"), List.of(), List.of(inv1));
        s.getSubject().setGeneral(false); // Non-general written exam still requires two invigilators.
        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s), List.of(), true);
        assertTrue(conflicts.stream().anyMatch(c -> "HC04_INVIGILATOR_COUNT".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-178: HC-04 phòng có 3 giám thị bị báo vi phạm")
    void hc04ThreeInvigilatorsFails() {
        List<Invigilator> three = List.of(
                Invigilator.builder().id(1L).fullName("GV 1").maxDutySlots(8).build(),
                Invigilator.builder().id(2L).fullName("GV 2").maxDutySlots(8).build(),
                Invigilator.builder().id(3L).fullName("GV 3").maxDutySlots(8).build()
        );
        ExamSession s = buildSession(1L, examDate, 1, buildRoom(1L, "A101", 40, "THEORY"), List.of(), three);
        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s), List.of(), true);
        assertTrue(conflicts.stream().anyMatch(c -> "HC04_INVIGILATOR_COUNT".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-178: HC-05 giám thị bị xếp vào lịch bận đã đăng ký")
    void hc05InvigilatorBusyTimeFails() {
        ExamSession s = buildSession(1L, examDate, 3, buildRoom(1L, "A101", 40, "THEORY"), List.of(), twoInvigilators(1L, 2L, 1L, 1L));
        BusyTimeDTO busy = BusyTimeDTO.builder().teacherId(1L).busyDate(examDate).busySlot(3).reason("Họp khoa").build();

        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s), List.of(busy), true);
        assertTrue(conflicts.stream().anyMatch(c -> "INVIGILATOR_BUSY_TIME".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-178: HC-05 giám thị vượt quá định mức max_duty_slots")
    void hc05InvigilatorQuotaExceededFails() {
        Invigilator inv1 = Invigilator.builder().id(1L).fullName("GV 1").maxDutySlots(1).facultyId(1L).departmentId(1L).build();
        Invigilator inv2 = Invigilator.builder().id(2L).fullName("GV 2").maxDutySlots(5).facultyId(1L).departmentId(1L).build();
        Invigilator inv3 = Invigilator.builder().id(3L).fullName("GV 3").maxDutySlots(5).facultyId(1L).departmentId(1L).build();

        ExamSession s1 = buildSession(1L, examDate, 1, buildRoom(1L, "A101", 40, "THEORY"), List.of(), List.of(inv1, inv2));
        ExamSession s2 = buildSession(2L, examDate, 2, buildRoom(1L, "A101", 40, "THEORY"), List.of(), List.of(inv1, inv3));

        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s1, s2), List.of(), true);
        assertTrue(conflicts.stream().anyMatch(c -> "HC05_INVIGILATOR_QUOTA_EXCEEDED".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-178: HC-06 môn chuyên ngành có 2 giám thị khác Khoa bị báo vi phạm")
    void hc06FacultyMismatchFails() {
        Invigilator inv1 = Invigilator.builder().id(1L).fullName("GV CNTT").facultyId(1L).maxDutySlots(8).build();
        Invigilator inv2 = Invigilator.builder().id(2L).fullName("GV Kinh tế").facultyId(2L).maxDutySlots(8).build();
        Subject subj = Subject.builder().id(1L).subjectCode("IT301").subjectName("Cơ sở dữ liệu").faculty("CNTT").isGeneral(false).examFormat("ESSAY").specialRoomRequirement("NONE").build();
        ExamSession s = ExamSession.builder().id(1L).examDate(examDate).timeSlot(1).room(buildRoom(1L, "A101", 40, "THEORY")).subject(subj).invigilators(List.of(inv1, inv2)).registrations(List.of()).build();

        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s), List.of(), true);
        assertTrue(conflicts.stream().anyMatch(c -> "HC06_FACULTY_MISMATCH".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-178: HC-07 môn Thực hành có 2 giám thị khác Bộ môn bị báo vi phạm")
    void hc07DepartmentMismatchForPracticalFails() {
        Invigilator inv1 = Invigilator.builder().id(1L).fullName("GV BM1").facultyId(1L).departmentId(10L).maxDutySlots(8).build();
        Invigilator inv2 = Invigilator.builder().id(2L).fullName("GV BM2").facultyId(1L).departmentId(20L).maxDutySlots(8).build();
        Subject subj = Subject.builder().id(1L).subjectCode("IT401").responsibleDepartmentId(10L).subjectName("Thực hành Mạng").isGeneral(false).examFormat("PRACTICAL").specialRoomRequirement("LAB").build();
        ExamSession s = ExamSession.builder().id(1L).examDate(examDate).timeSlot(1).room(buildRoom(1L, "LAB01", 40, "LAB")).subject(subj).invigilators(List.of(inv1, inv2)).registrations(List.of()).build();

        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s), List.of(), true);
        assertTrue(conflicts.stream().anyMatch(c -> "HC07_DEPARTMENT_MISMATCH".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-178: HC-07 môn Thực hành máy tính có 2 giám thị khác Bộ môn bị báo vi phạm")
    void hc07DepartmentMismatchForComputerPracticeFails() {
        Invigilator inv1 = Invigilator.builder().id(1L).fullName("GV BM1").facultyId(1L).departmentId(10L).maxDutySlots(8).build();
        Invigilator inv2 = Invigilator.builder().id(2L).fullName("GV BM2").facultyId(1L).departmentId(20L).maxDutySlots(8).build();
        Subject subj = Subject.builder().id(1L).subjectCode("IT402").responsibleDepartmentId(10L).subjectName("Thực hành máy tính")
                .isGeneral(false).examFormat("COMPUTER_PRACTICE").specialRoomRequirement("COMPUTER_ROOM").build();
        ExamSession s = ExamSession.builder().id(1L).examDate(examDate).timeSlot(1)
                .room(buildRoom(1L, "LAB01", 40, "COMPUTER_ROOM")).subject(subj)
                .invigilators(List.of(inv1, inv2)).registrations(List.of()).build();

        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s), List.of(), true);
        assertTrue(conflicts.stream().anyMatch(c -> "HC07_DEPARTMENT_MISMATCH".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-178: HC-06 khoa chỉ định Toán Cao Cấp/Tiếng Anh 1 và đúng khoa môn đại cương khác")
    void hc06NamedSrsMappingsAndOrdinaryGeneralSubjectsRequireOwner() {
        Invigilator math = Invigilator.builder().id(1L).fullName("GV Toán").facultyId(2L).departmentId(10L).maxDutySlots(8).build();
        Invigilator econ = Invigilator.builder().id(2L).fullName("GV KT").facultyId(3L).departmentId(20L).maxDutySlots(8).build();
        Subject toan = Subject.builder().id(1L).subjectCode("MATH101").subjectName("Toán Cao Cấp")
                .isGeneral(true).examFormat("ESSAY").specialRoomRequirement("NONE").build();
        ExamSession toanSession = ExamSession.builder().id(1L).examDate(examDate).timeSlot(1)
                .room(buildRoom(1L, "A101", 40, "THEORY")).subject(toan)
                .invigilators(List.of(math, econ)).registrations(List.of()).build();
        List<Conflict> toanConflicts = validator.validateAll9HardConstraints(List.of(toanSession), List.of(), true);
        assertTrue(toanConflicts.stream().anyMatch(c -> "HC06_FACULTY_MISMATCH".equals(c.getConflictType())));

        Invigilator english = Invigilator.builder().id(3L).fullName("GV Ngoại ngữ").facultyId(5L).departmentId(30L).maxDutySlots(8).build();
        Invigilator it = Invigilator.builder().id(4L).fullName("GV CNTT").facultyId(1L).departmentId(10L).maxDutySlots(8).build();
        Subject englishSubject = Subject.builder().id(2L).subjectCode("ENG101").subjectName("Tiếng Anh 1")
                .isGeneral(true).examFormat("ESSAY").specialRoomRequirement("NONE").build();
        ExamSession englishSession = ExamSession.builder().id(2L).examDate(examDate).timeSlot(1)
                .room(buildRoom(2L, "A102", 40, "THEORY")).subject(englishSubject)
                .invigilators(List.of(english, it)).registrations(List.of()).build();
        List<Conflict> englishConflicts = validator.validateAll9HardConstraints(List.of(englishSession), List.of(), true);
        assertTrue(englishConflicts.stream().anyMatch(c -> "HC06_FACULTY_MISMATCH".equals(c.getConflictType())));

        Invigilator law1 = Invigilator.builder().id(5L).fullName("GV Pháp luật 1").facultyId(1L).departmentId(10L).maxDutySlots(8).build();
        Invigilator law2 = Invigilator.builder().id(6L).fullName("GV Kinh tế 2").facultyId(3L).departmentId(20L).maxDutySlots(8).build();
        Subject law = Subject.builder().id(3L).subjectCode("LAW101").subjectName("Pháp luật đại cương")
                .faculty("CNTT").isGeneral(true).examFormat("ESSAY").specialRoomRequirement("NONE").build();
        ExamSession lawSession = ExamSession.builder().id(3L).examDate(examDate).timeSlot(1)
                .room(buildRoom(3L, "A103", 40, "THEORY")).subject(law)
                .invigilators(List.of(law1, law2)).registrations(List.of()).build();
        List<Conflict> lawConflicts = validator.validateAll9HardConstraints(List.of(lawSession), List.of(), true);
        assertTrue(lawConflicts.stream().anyMatch(c -> "HC06_FACULTY_MISMATCH".equals(c.getConflictType())));
        law2.setFacultyId(1L);
        assertTrue(validator.validateAll9HardConstraints(List.of(lawSession), List.of(), true).stream()
                .noneMatch(c -> "HC06_FACULTY_MISMATCH".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-178: HC-08 môn yêu cầu phòng máy xếp vào phòng lý thuyết bị báo vi phạm")
    void hc08SpecialRoomMismatchFails() {
        Subject subj = Subject.builder().id(1L).subjectCode("IT101").subjectName("Lập trình Java").examFormat("PRACTICAL").specialRoomRequirement("LAB").build();
        ExamSession s = ExamSession.builder().id(1L).examDate(examDate).timeSlot(1).room(buildRoom(1L, "A101", 40, "THEORY")).subject(subj).invigilators(twoInvigilators(1L, 2L, 1L, 10L)).registrations(List.of()).build();

        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s), List.of(), true);
        assertTrue(conflicts.stream().anyMatch(c -> "SPECIAL_ROOM_MISMATCH".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("ESS-178: HC-09 ca thi ngoài khung 1..4 bị báo vi phạm")
    void hc09InvalidTimeSlotFails() {
        ExamSession s = buildSession(1L, examDate, 5, buildRoom(1L, "A101", 40, "THEORY"), List.of(), twoInvigilators(1L, 2L, 1L, 1L));
        List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(s), List.of(), true);
        assertTrue(conflicts.stream().anyMatch(c -> "HC09_INVALID_TIME_SLOT".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("saveHardConstraints: phần tử null trong danh sách ném BusinessException thay vì NPE")
    void saveHardConstraints_NullElementThrowsBusinessException() {
        assertThrows(BusinessException.class,
                () -> constraintConfigService.saveHardConstraints(Collections.singletonList(null)));
        verify(constraintConfigRepository, never()).save(any());
    }

    private Room buildRoom(Long id, String code, int cap, String type) {
        return Room.builder().id(id).roomCode(code).capacity(cap).roomType(type).isActive(true).build();
    }

    private List<Invigilator> twoInvigilators(Long id1, Long id2, Long facId, Long deptId) {
        return List.of(
                Invigilator.builder().id(id1).fullName("GV " + id1).facultyId(facId).departmentId(deptId).maxDutySlots(8).build(),
                Invigilator.builder().id(id2).fullName("GV " + id2).facultyId(facId).departmentId(deptId + 1).maxDutySlots(8).build()
        );
    }

    private ExamSession buildSession(Long id, LocalDate date, int slot, Room room, List<StudentRegistration> regs, List<Invigilator> invs) {
        Subject subj = Subject.builder().id(id).subjectCode("GEN" + id).subjectName("Toán cao cấp " + id).isGeneral(true).examFormat("ESSAY").specialRoomRequirement("NONE").build();
        return ExamSession.builder().id(id).examDate(date).timeSlot(slot).room(room).subject(subj).registrations(regs).invigilators(invs).build();
    }
}

