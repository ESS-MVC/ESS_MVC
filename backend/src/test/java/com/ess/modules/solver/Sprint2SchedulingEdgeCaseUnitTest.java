package com.ess.modules.solver;

import com.ess.modules.constraint.dto.ConstraintDTO;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pure Unit Test Suite for Sprint 2 Edge Cases & Boundaries (ESS-33, ESS-34, ESS-61, ESS-42).
 * Fast, deterministic, zero Spring context.
 */
class Sprint2SchedulingEdgeCaseUnitTest {

    private HardConstraintValidator hardValidator;
    private Validator beanValidator;

    @BeforeEach
    void setUp() {
        hardValidator = new HardConstraintValidator();
        beanValidator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    private Room room(Long id, String code, int capacity) {
        Room r = new Room();
        r.setId(id);
        r.setRoomCode(code);
        r.setCapacity(capacity);
        return r;
    }

    private Subject subject(Long id, String code, String faculty) {
        Subject s = new Subject();
        s.setId(id);
        s.setSubjectCode(code);
        s.setSubjectName("Môn " + code);
        s.setFaculty(faculty);
        s.setExamFormat("ESSAY");
        return s;
    }

    private Invigilator invigilator(Long id, String code, String faculty, int maxDuty) {
        Invigilator inv = new Invigilator();
        inv.setId(id);
        inv.setTeacherCode(code);
        inv.setFullName("GV " + code);
        inv.setMaxDutySlots(maxDuty);
        inv.setDepartmentId(id);
        return inv;
    }

    private StudentRegistration reg(String mssv) {
        StudentRegistration sr = new StudentRegistration();
        sr.setMssv(mssv);
        sr.setFullName("SV " + mssv);
        return sr;
    }

    private ExamSession session(Long id, LocalDate date, int slot, Room r, Subject s) {
        ExamSession es = new ExamSession();
        es.setId(id);
        es.setExamDate(date);
        es.setTimeSlot(slot);
        es.setRoom(r);
        es.setSubject(s);
        es.setRegistrations(new ArrayList<>());
        es.setInvigilators(new ArrayList<>());
        return es;
    }

    // HC-01..HC-09 Edge Cases & Boundaries

    @Test
    @DisplayName("Null session list returns empty conflicts without NPE")
    void nullSessionsReturnsEmpty() {
        assertTrue(hardValidator.validateHardConstraints(null, List.of()).isEmpty());
    }

    @Test
    @DisplayName("Empty session list returns empty conflicts")
    void emptySessionsReturnsEmpty() {
        assertTrue(hardValidator.validateHardConstraints(List.of(), List.of()).isEmpty());
    }

    @Test
    @DisplayName("HC-09: null examDate triggers HC09_INVALID_TIME_SLOT")
    void hc09NullExamDateTriggersConflict() {
        ExamSession s = session(1L, null, 1, room(1L, "A101", 30), subject(1L, "CS101", "CNTT"));
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s), List.of());
        assertTrue(conflicts.stream().anyMatch(c -> "HC09_INVALID_TIME_SLOT".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("HC-09: timeSlot=0 triggers HC09_INVALID_TIME_SLOT")
    void hc09SlotZeroTriggersConflict() {
        ExamSession s = session(1L, LocalDate.of(2026, 12, 20), 0, room(1L, "A101", 30), subject(1L, "CS101", "CNTT"));
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s), List.of());
        assertTrue(conflicts.stream().anyMatch(c -> "HC09_INVALID_TIME_SLOT".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("HC-09: timeSlot=5 triggers HC09_INVALID_TIME_SLOT")
    void hc09SlotFiveTriggersConflict() {
        ExamSession s = session(1L, LocalDate.of(2026, 12, 20), 5, room(1L, "A101", 30), subject(1L, "CS101", "CNTT"));
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s), List.of());
        assertTrue(conflicts.stream().anyMatch(c -> "HC09_INVALID_TIME_SLOT".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("HC-09: boundary timeSlot=1 and timeSlot=4 are valid")
    void hc09BoundarySlotsOneAndFourValid() {
        ExamSession s1 = session(1L, LocalDate.of(2026, 12, 20), 1, room(1L, "A101", 30), subject(1L, "CS101", "CNTT"));
        ExamSession s4 = session(2L, LocalDate.of(2026, 12, 20), 4, room(1L, "A101", 30), subject(2L, "CS102", "CNTT"));
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s1, s4), List.of());
        assertTrue(conflicts.stream().noneMatch(c -> "HC09_INVALID_TIME_SLOT".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("HC-02: same room, same date, same slot -> ROOM_DUPLICATE")
    void hc02SameRoomSameSlotTriggersDuplicate() {
        Room r = room(1L, "A101", 30);
        ExamSession s1 = session(1L, LocalDate.of(2026, 12, 20), 1, r, subject(1L, "CS101", "CNTT"));
        ExamSession s2 = session(2L, LocalDate.of(2026, 12, 20), 1, r, subject(2L, "CS102", "CNTT"));
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s1, s2), List.of());
        assertTrue(conflicts.stream().anyMatch(c -> "ROOM_DUPLICATE".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("HC-02: same room, different slot -> no ROOM_DUPLICATE")
    void hc02SameRoomDifferentSlotNoConflict() {
        Room r = room(1L, "A101", 30);
        ExamSession s1 = session(1L, LocalDate.of(2026, 12, 20), 1, r, subject(1L, "CS101", "CNTT"));
        ExamSession s2 = session(2L, LocalDate.of(2026, 12, 20), 2, r, subject(2L, "CS102", "CNTT"));
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s1, s2), List.of());
        assertTrue(conflicts.stream().noneMatch(c -> "ROOM_DUPLICATE".equals(c.getConflictType())));
    }

    @Test
    @DisplayName("HC-03: student count == room capacity (boundary) -> valid")
    void hc03ExactCapacityIsValid() {
        ExamSession s = session(1L, LocalDate.of(2026, 12, 20), 1, room(1L, "A101", 2), subject(1L, "CS101", "CNTT"));
        s.getRegistrations().add(reg("SV001"));
        s.getRegistrations().add(reg("SV002"));
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s), List.of());
        assertTrue(conflicts.stream().noneMatch(c -> c.getConflictType().contains("CAPACITY")));
    }

    @Test
    @DisplayName("HC-03: student count == room capacity + 1 -> conflict")
    void hc03OverCapacityTriggersConflict() {
        ExamSession s = session(1L, LocalDate.of(2026, 12, 20), 1, room(1L, "A101", 2), subject(1L, "CS101", "CNTT"));
        s.getRegistrations().add(reg("SV001"));
        s.getRegistrations().add(reg("SV002"));
        s.getRegistrations().add(reg("SV003"));
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s), List.of());
        assertTrue(conflicts.stream().anyMatch(c -> c.getConflictType().contains("CAPACITY")));
    }

    @Test
    @DisplayName("HC-01: same student in 2 sessions at same date & slot -> conflict")
    void hc01StudentOverlapSameSlotTriggersConflict() {
        ExamSession s1 = session(1L, LocalDate.of(2026, 12, 20), 1, room(1L, "A101", 30), subject(1L, "CS101", "CNTT"));
        ExamSession s2 = session(2L, LocalDate.of(2026, 12, 20), 1, room(2L, "A102", 30), subject(2L, "CS102", "CNTT"));
        s1.getRegistrations().add(reg("4651050001"));
        s2.getRegistrations().add(reg("4651050001"));
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s1, s2), List.of());
        assertTrue(conflicts.stream().anyMatch(c -> c.getConflictType().contains("STUDENT")));
    }

    @Test
    @DisplayName("HC-01: same student in 2 sessions at different slots -> valid")
    void hc01StudentDifferentSlotsNoConflict() {
        ExamSession s1 = session(1L, LocalDate.of(2026, 12, 20), 1, room(1L, "A101", 30), subject(1L, "CS101", "CNTT"));
        ExamSession s2 = session(2L, LocalDate.of(2026, 12, 20), 2, room(2L, "A102", 30), subject(2L, "CS102", "CNTT"));
        s1.getRegistrations().add(reg("4651050001"));
        s2.getRegistrations().add(reg("4651050001"));
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s1, s2), List.of());
        assertTrue(conflicts.stream().noneMatch(c -> c.getConflictType().contains("STUDENT")));
    }

    @Test
    @DisplayName("HC-04: strictInvigilatorCount=true with 1 invigilator -> conflict")
    void hc04StrictRequiresTwoInvigilators() {
        ExamSession s = session(1L, LocalDate.of(2026, 12, 20), 1, room(1L, "A101", 30), subject(1L, "CS101", "CNTT"));
        s.getInvigilators().add(invigilator(1L, "GV001", "CNTT", 5));
        List<Conflict> conflicts = hardValidator.validateAll9HardConstraints(List.of(s), List.of(), true);
        assertTrue(conflicts.stream().anyMatch(c -> c.getDescription().contains("HC-04")));
    }

    @Test
    @DisplayName("HC-04: strictInvigilatorCount=true with 2 invigilators -> valid")
    void hc04StrictWithTwoInvigilatorsValid() {
        ExamSession s = session(1L, LocalDate.of(2026, 12, 20), 1, room(1L, "A101", 30), subject(1L, "CS101", "CNTT"));
        s.getInvigilators().add(invigilator(1L, "GV001", "CNTT", 5));
        s.getInvigilators().add(invigilator(2L, "GV002", "CNTT", 5));
        List<Conflict> conflicts = hardValidator.validateAll9HardConstraints(List.of(s), List.of(), true);
        assertTrue(conflicts.stream().noneMatch(c -> c.getDescription().contains("HC-04")));
    }

    @Test
    @DisplayName("HC-05: same invigilator in 2 rooms at same slot -> conflict")
    void hc05InvigilatorDoubleBookedSameSlot() {
        Invigilator gv = invigilator(1L, "GV001", "CNTT", 5);
        ExamSession s1 = session(1L, LocalDate.of(2026, 12, 20), 1, room(1L, "A101", 30), subject(1L, "CS101", "CNTT"));
        ExamSession s2 = session(2L, LocalDate.of(2026, 12, 20), 1, room(2L, "A102", 30), subject(2L, "CS102", "CNTT"));
        s1.getInvigilators().add(gv);
        s2.getInvigilators().add(gv);
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s1, s2), List.of());
        assertFalse(conflicts.isEmpty());
    }

    @Test
    @DisplayName("HC-05: invigilator exceeds maxDutySlots -> conflict")
    void hc05InvigilatorExceedsMaxDutyQuota() {
        Invigilator gv = invigilator(1L, "GV001", "CNTT", 1);
        ExamSession s1 = session(1L, LocalDate.of(2026, 12, 20), 1, room(1L, "A101", 30), subject(1L, "CS101", "CNTT"));
        ExamSession s2 = session(2L, LocalDate.of(2026, 12, 20), 2, room(1L, "A101", 30), subject(2L, "CS102", "CNTT"));
        s1.getInvigilators().add(gv);
        s2.getInvigilators().add(gv);
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s1, s2), List.of());
        assertFalse(conflicts.isEmpty());
    }

    @Test
    @DisplayName("HC-05: invigilator assigned during registered busy time -> conflict")
    void hc05InvigilatorBusyTimeConflict() {
        Invigilator gv = invigilator(1L, "GV001", "CNTT", 5);
        ExamSession s1 = session(1L, LocalDate.of(2026, 12, 20), 2, room(1L, "A101", 30), subject(1L, "CS101", "CNTT"));
        s1.getInvigilators().add(gv);
        BusyTimeDTO busy = BusyTimeDTO.builder()
                .teacherId(1L)
                .busyDate(LocalDate.of(2026, 12, 20))
                .busySlot(2)
                .build();
        List<Conflict> conflicts = hardValidator.validateHardConstraints(List.of(s1), List.of(busy));
        assertFalse(conflicts.isEmpty());
    }

    // ScheduleRequestDTO & ConstraintDTO Validation

    @Test
    @DisplayName("ScheduleRequestDTO: valid payload passes bean validation")
    void scheduleRequestValid() {
        ScheduleRequestDTO dto = ScheduleRequestDTO.builder()
                .academicTerm("HK1_2026")
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 26))
                .populationSize(50)
                .maxGenerations(100)
                .solutionCount(3)
                .build();
        assertTrue(beanValidator.validate(dto).isEmpty());
    }

    @Test
    @DisplayName("ScheduleRequestDTO: blank academicTerm fails validation")
    void scheduleRequestBlankTermFails() {
        ScheduleRequestDTO dto = ScheduleRequestDTO.builder()
                .academicTerm("   ")
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 26))
                .build();
        Set<ConstraintViolation<ScheduleRequestDTO>> violations = beanValidator.validate(dto);
        assertFalse(violations.isEmpty());
    }

    @Test
    @DisplayName("ScheduleRequestDTO: academicTerm > 100 chars fails validation")
    void scheduleRequestTermTooLongFails() {
        ScheduleRequestDTO dto = ScheduleRequestDTO.builder()
                .academicTerm("A".repeat(101))
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 26))
                .build();
        assertFalse(beanValidator.validate(dto).isEmpty());
    }

    @Test
    @DisplayName("ScheduleRequestDTO: populationSize=0 fails @Min(1)")
    void scheduleRequestPopulationZeroFails() {
        ScheduleRequestDTO dto = ScheduleRequestDTO.builder()
                .academicTerm("HK1")
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 26))
                .populationSize(0)
                .build();
        assertFalse(beanValidator.validate(dto).isEmpty());
    }

    @Test
    @DisplayName("ScheduleRequestDTO: populationSize=1001 fails @Max(1000)")
    void scheduleRequestPopulationOverMaxFails() {
        ScheduleRequestDTO dto = ScheduleRequestDTO.builder()
                .academicTerm("HK1")
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 26))
                .populationSize(1001)
                .build();
        assertFalse(beanValidator.validate(dto).isEmpty());
    }

    @Test
    @DisplayName("ScheduleRequestDTO: solutionCount=21 fails @Max(20)")
    void scheduleRequestSolutionCountOverMaxFails() {
        ScheduleRequestDTO dto = ScheduleRequestDTO.builder()
                .academicTerm("HK1")
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 26))
                .solutionCount(21)
                .build();
        assertFalse(beanValidator.validate(dto).isEmpty());
    }

    @Test
    @DisplayName("ScheduleRequestDTO: null startDate or endDate fails @NotNull")
    void scheduleRequestNullDatesFail() {
        ScheduleRequestDTO dto = ScheduleRequestDTO.builder()
                .academicTerm("HK1")
                .startDate(null)
                .endDate(null)
                .build();
        assertEquals(2, beanValidator.validate(dto).size());
    }

    @Test
    @DisplayName("ConstraintDTO: builder & getters preserve isHard, isEnabled, penaltyWeight")
    void constraintDtoPreservesFields() {
        ConstraintDTO dto = ConstraintDTO.builder()
                .constraintCode("HC-01")
                .description("SV không trùng ca")
                .isHard(true)
                .penaltyWeight(0)
                .isEnabled(true)
                .build();
        assertEquals("HC-01", dto.getConstraintCode());
        assertTrue(dto.isHard());
        assertTrue(dto.isEnabled());
        assertEquals(0, dto.getPenaltyWeight());
    }
}

