package com.ess.modules.schedule;

import com.ess.mvc.portal.WithdrawalReviewMvcController;
import com.ess.mvc.schedule.ScheduleLifecycleMvcController;
import com.ess.mvc.schedule.ScheduleMatrixController;
import com.ess.mvc.schedule.ScheduleSeatingMvcController;
import com.ess.modules.schedule.dto.DragDropDTO;
import com.ess.modules.schedule.service.SeatingRollCallService;
import com.ess.modules.student.entity.StudentRegistration;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pure Unit Test Suite for Sprint 3 Operations, Validation, Vietnamese Sorting & RBAC Contracts
 * (ESS-48, ESS-57, ESS-58, ESS-62, ESS-63). Fast, zero Spring context.
 */
class Sprint3ScheduleOperationsUnitTest {

    private Validator beanValidator;
    private SeatingRollCallService seatingService;

    @BeforeEach
    void setUp() {
        beanValidator = Validation.buildDefaultValidatorFactory().getValidator();
        seatingService = new SeatingRollCallService(null, null);
    }

    private StudentRegistration student(String mssv, String fullName, LocalDate dob) {
        StudentRegistration sr = new StudentRegistration();
        sr.setMssv(mssv);
        sr.setFullName(fullName);
        sr.setDateOfBirth(dob);
        return sr;
    }

    // ESS-62: DragDropDTO Validation

    @Test
    @DisplayName("DragDropDTO: valid slot 1 passes validation")
    void dragDropValidSlotOne() {
        DragDropDTO dto = DragDropDTO.builder()
                .sessionId(1L).targetRoomId(2L).targetDate(LocalDate.of(2026, 12, 20)).targetTimeSlot(1).build();
        assertTrue(beanValidator.validate(dto).isEmpty());
    }

    @Test
    @DisplayName("DragDropDTO: valid slot 4 passes validation")
    void dragDropValidSlotFour() {
        DragDropDTO dto = DragDropDTO.builder()
                .sessionId(1L).targetRoomId(2L).targetDate(LocalDate.of(2026, 12, 20)).targetTimeSlot(4).build();
        assertTrue(beanValidator.validate(dto).isEmpty());
    }

    @Test
    @DisplayName("DragDropDTO: slot 0 fails @Min(1)")
    void dragDropSlotZeroFails() {
        DragDropDTO dto = DragDropDTO.builder()
                .sessionId(1L).targetRoomId(2L).targetDate(LocalDate.of(2026, 12, 20)).targetTimeSlot(0).build();
        assertFalse(beanValidator.validate(dto).isEmpty());
    }

    @Test
    @DisplayName("DragDropDTO: slot 5 fails @Max(4)")
    void dragDropSlotFiveFails() {
        DragDropDTO dto = DragDropDTO.builder()
                .sessionId(1L).targetRoomId(2L).targetDate(LocalDate.of(2026, 12, 20)).targetTimeSlot(5).build();
        assertFalse(beanValidator.validate(dto).isEmpty());
    }

    @Test
    @DisplayName("DragDropDTO: null sessionId fails @NotNull")
    void dragDropNullSessionIdFails() {
        DragDropDTO dto = DragDropDTO.builder()
                .sessionId(null).targetRoomId(2L).targetDate(LocalDate.of(2026, 12, 20)).targetTimeSlot(1).build();
        assertFalse(beanValidator.validate(dto).isEmpty());
    }

    @Test
    @DisplayName("DragDropDTO: null targetRoomId fails @NotNull")
    void dragDropNullRoomIdFails() {
        DragDropDTO dto = DragDropDTO.builder()
                .sessionId(1L).targetRoomId(null).targetDate(LocalDate.of(2026, 12, 20)).targetTimeSlot(1).build();
        assertFalse(beanValidator.validate(dto).isEmpty());
    }

    @Test
    @DisplayName("DragDropDTO: null targetDate fails @NotNull")
    void dragDropNullDateFails() {
        DragDropDTO dto = DragDropDTO.builder()
                .sessionId(1L).targetRoomId(2L).targetDate(null).targetTimeSlot(1).build();
        assertFalse(beanValidator.validate(dto).isEmpty());
    }

    // ESS-57: Vietnamese Collator Sorting Edge Cases

    @Test
    @DisplayName("sortVietnameseAZ: empty list returns empty")
    void sortEmptyList() {
        assertTrue(seatingService.sortVietnameseAZ(List.of()).isEmpty());
    }

    @Test
    @DisplayName("sortVietnameseAZ: single student returns unchanged")
    void sortSingleStudent() {
        List<StudentRegistration> sorted = seatingService.sortVietnameseAZ(
                List.of(student("4651050001", "Nguyễn Văn An", LocalDate.of(2004, 1, 1))));
        assertEquals(1, sorted.size());
        assertEquals("4651050001", sorted.get(0).getMssv());
    }

    @Test
    @DisplayName("sortVietnameseAZ: sorts by first name (Tên) before surname (Họ)")
    void sortByFirstNameBeforeSurname() {
        List<StudentRegistration> sorted = seatingService.sortVietnameseAZ(List.of(
                student("01", "An Văn Zũng", LocalDate.of(2004, 1, 1)),
                student("02", "Võ Thị Bình", LocalDate.of(2004, 1, 1)),
                student("03", "Trần Văn Anh", LocalDate.of(2004, 1, 1))
        ));
        assertEquals("03", sorted.get(0).getMssv()); // Anh
        assertEquals("02", sorted.get(1).getMssv()); // Bình
        assertEquals("01", sorted.get(2).getMssv()); // Zũng
    }

    @Test
    @DisplayName("sortVietnameseAZ: Vietnamese diacritics Đ comes after D")
    void sortVietnameseDiacriticsDAndDd() {
        List<StudentRegistration> sorted = seatingService.sortVietnameseAZ(List.of(
                student("01", "Nguyễn Văn Đức", LocalDate.of(2004, 1, 1)),
                student("02", "Nguyễn Văn Dũng", LocalDate.of(2004, 1, 1))
        ));
        assertEquals("02", sorted.get(0).getMssv()); // Dũng (D)
        assertEquals("01", sorted.get(1).getMssv()); // Đức (Đ)
    }

    @Test
    @DisplayName("sortVietnameseAZ: same first name tie-breaks by surname & middle name")
    void sortTieBreakBySurnameAndMiddleName() {
        List<StudentRegistration> sorted = seatingService.sortVietnameseAZ(List.of(
                student("01", "Trần Văn An", LocalDate.of(2004, 1, 1)),
                student("02", "Lê Văn An", LocalDate.of(2004, 1, 1)),
                student("03", "Lê Hoàng An", LocalDate.of(2004, 1, 1))
        ));
        assertEquals("03", sorted.get(0).getMssv()); // Lê Hoàng An
        assertEquals("02", sorted.get(1).getMssv()); // Lê Văn An
        assertEquals("01", sorted.get(2).getMssv()); // Trần Văn An
    }

    @Test
    @DisplayName("sortVietnameseAZ: identical full name tie-breaks by dateOfBirth ascending")
    void sortTieBreakByDateOfBirth() {
        List<StudentRegistration> sorted = seatingService.sortVietnameseAZ(List.of(
                student("01", "Nguyễn Văn An", LocalDate.of(2005, 5, 10)),
                student("02", "Nguyễn Văn An", LocalDate.of(2003, 3, 1)),
                student("03", "Nguyễn Văn An", LocalDate.of(2004, 8, 20))
        ));
        assertEquals("02", sorted.get(0).getMssv()); // 2003
        assertEquals("03", sorted.get(1).getMssv()); // 2004
        assertEquals("01", sorted.get(2).getMssv()); // 2005
    }

    @Test
    @DisplayName("sortVietnameseAZ: identical full name & identical DOB tie-breaks by MSSV")
    void sortTieBreakByMssvWhenDobEqual() {
        LocalDate dob = LocalDate.of(2004, 6, 15);
        List<StudentRegistration> sorted = seatingService.sortVietnameseAZ(List.of(
                student("4651050099", "Nguyễn Văn An", dob),
                student("4651050001", "Nguyễn Văn An", dob),
                student("4651050050", "Nguyễn Văn An", dob)
        ));
        assertEquals("4651050001", sorted.get(0).getMssv());
        assertEquals("4651050050", sorted.get(1).getMssv());
        assertEquals("4651050099", sorted.get(2).getMssv());
    }

    @Test
    @DisplayName("sortVietnameseAZ: null dateOfBirth handled safely without NPE")
    void sortNullDobHandledSafely() {
        List<StudentRegistration> sorted = seatingService.sortVietnameseAZ(List.of(
                student("4651050002", "Nguyễn Văn An", null),
                student("4651050001", "Nguyễn Văn An", LocalDate.of(2004, 1, 1))
        ));
        assertEquals(2, sorted.size());
        assertEquals("4651050001", sorted.get(0).getMssv());
    }

    @Test
    @DisplayName("sortVietnameseAZ: single-word name handled safely")
    void sortSingleWordName() {
        List<StudentRegistration> sorted = seatingService.sortVietnameseAZ(List.of(
                student("01", "Tùng", LocalDate.of(2004, 1, 1)),
                student("02", "An", LocalDate.of(2004, 1, 1))
        ));
        assertEquals("02", sorted.get(0).getMssv());
        assertEquals("01", sorted.get(1).getMssv());
    }

    // RBAC Annotation Contract Verification

    private PreAuthorize findPreAuthorize(Class<?> clazz, String methodName) {
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.getName().equals(methodName)) {
                PreAuthorize methodAnn = m.getAnnotation(PreAuthorize.class);
                return methodAnn != null ? methodAnn : clazz.getAnnotation(PreAuthorize.class);
            }
        }
        return null;
    }

    @Test
    @DisplayName("ScheduleLifecycleMvcController.approve requires ROLE_ADMIN")
    void approveScheduleRequiresAdmin() {
        PreAuthorize pa = findPreAuthorize(ScheduleLifecycleMvcController.class, "approve");
        assertNotNull(pa);
        assertTrue(pa.value().contains("ADMIN") && !pa.value().contains("EXAM_OFFICER"));
    }

    @Test
    @DisplayName("ScheduleLifecycleMvcController.publish requires ROLE_ADMIN")
    void publishScheduleRequiresAdmin() {
        PreAuthorize pa = findPreAuthorize(ScheduleLifecycleMvcController.class, "publish");
        assertNotNull(pa);
        assertTrue(pa.value().contains("ADMIN") && !pa.value().contains("EXAM_OFFICER"));
    }

    @Test
    @DisplayName("ScheduleLifecycleMvcController.reviewUnlock requires ROLE_ADMIN")
    void reviewUnlockRequiresAdmin() {
        PreAuthorize pa = findPreAuthorize(ScheduleLifecycleMvcController.class, "reviewUnlock");
        assertNotNull(pa);
        assertTrue(pa.value().contains("ADMIN") && !pa.value().contains("EXAM_OFFICER"));
    }

    @Test
    @DisplayName("ScheduleLifecycleMvcController.submit allows ADMIN or EXAM_OFFICER")
    void submitApprovalRequiresOfficerOrAdmin() {
        PreAuthorize pa = findPreAuthorize(ScheduleLifecycleMvcController.class, "submit");
        assertNotNull(pa);
        assertTrue(pa.value().contains("EXAM_OFFICER"));
    }

    @Test
    @DisplayName("ScheduleMatrixController.moveData requires ADMIN or EXAM_OFFICER")
    void dragDropRequiresOfficerOrAdmin() {
        PreAuthorize pa = findPreAuthorize(ScheduleMatrixController.class, "moveData");
        assertNotNull(pa);
        assertTrue(pa.value().contains("EXAM_OFFICER"));
    }

    @Test
    @DisplayName("ScheduleLifecycleMvcController.deleteSession requires ADMIN or EXAM_OFFICER")
    void deleteSessionRequiresOfficerOrAdmin() {
        PreAuthorize pa = findPreAuthorize(ScheduleLifecycleMvcController.class, "deleteSession");
        assertNotNull(pa);
        assertTrue(pa.value().contains("EXAM_OFFICER"));
    }

    @Test
    @DisplayName("ScheduleSeatingMvcController.createRoomSeating requires EXAM_OFFICER only")
    void generateSeatingRequiresOfficerOnly() {
        PreAuthorize pa = findPreAuthorize(ScheduleSeatingMvcController.class, "createRoomSeating");
        assertNotNull(pa);
        assertTrue(pa.value().contains("EXAM_OFFICER") && !pa.value().contains("ADMIN"));
    }

    @Test
    @DisplayName("WithdrawalReviewMvcController.approve requires EXAM_OFFICER")
    void approveWithdrawalRequiresOfficerOnly() {
        PreAuthorize pa = findPreAuthorize(WithdrawalReviewMvcController.class, "approve");
        assertNotNull(pa);
        assertTrue(pa.value().contains("EXAM_OFFICER") && !pa.value().contains("ADMIN"));
    }

    @Test
    @DisplayName("WithdrawalReviewMvcController.reject requires EXAM_OFFICER")
    void rejectWithdrawalRequiresOfficerOnly() {
        PreAuthorize pa = findPreAuthorize(WithdrawalReviewMvcController.class, "reject");
        assertNotNull(pa);
        assertTrue(pa.value().contains("EXAM_OFFICER") && !pa.value().contains("ADMIN"));
    }
}

