package com.ess.mvc.people;

import com.ess.common.enums.EnrollmentType;
import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.dto.CreateUserDTO;
import com.ess.modules.auth.dto.ResetPasswordDTO;
import com.ess.modules.auth.dto.UserDTO;
import com.ess.modules.auth.service.UserService;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.room.dto.WorkbookValidation;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.student.service.SubjectService;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.lecturer.service.BusyTimeExcelImportService;
import com.ess.mvc.catalog.WorkbookDraftStore;
import com.ess.mvc.catalog.WorkbookImportMvcController;
import org.springframework.mock.web.MockHttpSession;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import com.ess.modules.student.dto.UpdateStudentRegistrationRequest;
import com.ess.modules.student.service.StudentFlagDetectionService;
import com.ess.modules.student.service.StudentService;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PeopleMvcControllerTest {
    private final UserService users = mock(UserService.class);
    private final FacultyService faculties = mock(FacultyService.class);
    private final AccountManagementMvcController accounts = new AccountManagementMvcController(users, faculties);
    private final StudentService students = mock(StudentService.class);
    private final StudentFlagDetectionService flags = mock(StudentFlagDetectionService.class);

    @Test
    void officerCannotActivateAdminFacultyScope() {
        assertThrows(AccessDeniedException.class, () -> accounts.index(0, 10, null, null, "CNTT",
                role("EXAM_OFFICER"), new ExtendedModelMap()));
        verifyNoInteractions(users, faculties);
    }

    @Test
    void adminFacultyScopeUsesNativePagingAndNoOtherSearch() {
        when(users.getUsersInFaculty(eq("ROLE_STUDENT"), eq("An"), eq("CNTT"), any())).thenReturn(Page.empty());
        var model = new ExtendedModelMap();
        assertEquals("mvc/people/users", accounts.index(2, 20, "ROLE_STUDENT", "An", "CNTT",
                role("ADMIN"), model));
        verify(users).getUsersInFaculty("ROLE_STUDENT", "An", "CNTT",
                PageRequest.of(2, 20, Sort.by("id").descending()));
        verify(users, never()).getAllUsers(any(), any(), any());
        verify(faculties).getFaculties();
        assertEquals(Boolean.TRUE, model.get("admin"));
    }

    @Test
    void invalidAccountPageDoesNotQueryService() {
        assertThrows(BusinessException.class, () -> accounts.index(-1, 10, null, null, null,
                role("ADMIN"), new ExtendedModelMap()));
        verifyNoInteractions(users, faculties);
    }

    @Test
    void creatingAccountRequiresExplicitPasswordAndClearsItBeforeRender() {
        var form = new CreateUserDTO();
        var binding = new BeanPropertyBindingResult(form, "createForm");
        binding.rejectValue("password", "required", "Nhập mật khẩu");
        var response = new MockHttpServletResponse();
        assertEquals("mvc/people/user-create", accounts.create(form, binding, response, new ExtendedModelMap(),
                new RedirectAttributesModelMap()));
        assertEquals(400, response.getStatus());
        assertNull(form.getPassword());
        verifyNoInteractions(users);
    }

    @Test
    void resetDelegatesExplicitPasswordAndRedirectsWithoutEchoingIt() {
        var form = ResetPasswordDTO.builder().newPassword("test-only-password").build();
        var redirect = new RedirectAttributesModelMap();
        assertEquals("redirect:/mvc/users/4", accounts.reset(4L, form,
                new BeanPropertyBindingResult(form, "resetForm"), new MockHttpServletResponse(),
                new ExtendedModelMap(), redirect));
        verify(users).resetPassword(4L, "test-only-password");
        assertNull(form.getNewPassword());
        assertFalse(redirect.getFlashAttributes().toString().contains("test-only-password"));
    }

    @Test
    void editResolvesTrustedRegistrationMetadataAndLeavesSeatAndSbdUnchanged() {
        try (ValidatorFactory v = Validation.buildDefaultValidatorFactory()) {
            var controller = new StudentManagementMvcController(students, flags, v.getValidator());
            var row = StudentDTO.builder().id(7L).source("REGISTRATION").registrationId(7L).enrollmentId(10L)
                    .mssv("SV001").fullName("Nguyễn An").subjectCode("MH001").semesterId("2024.1").scheduleId(22L)
                    .sbd("OLD-04").seatNumber(3).enrollmentType(EnrollmentType.REGULAR).build();
            when(students.getRegistrationsByMssv("SV001")).thenReturn(List.of(row));
            when(students.updateRegistration(eq(7L), any())).thenReturn(row);
            var form = UpdateStudentRegistrationRequest.builder()
                    .mssv("wrong-identity").subjectCode("wrong-subject").registrationId(81L)
                    .sbd("forged-SBD").seatNumber(55).fullName("Nguyễn Văn An").build();
            var binding = new BeanPropertyBindingResult(form, "editForm");
            assertEquals("redirect:/mvc/students", controller.edit("SV001", "REGISTRATION", 7L, form,
                    binding, new ExtendedModelMap(), new MockHttpServletResponse(), new RedirectAttributesModelMap()));
            verify(students).updateRegistration(eq(7L), argThat(actual -> "SV001".equals(actual.getMssv())
                    && "MH001".equals(actual.getSubjectCode()) && "2024.1".equals(actual.getSemesterId())
                    && Long.valueOf(7).equals(actual.getRegistrationId()) && Long.valueOf(22).equals(actual.getScheduleId())
                    && actual.getSbd() == null && actual.getSeatNumber() == null));
        }
    }

    @Test
    void invalidWorkbookRemainsVisibleWithItsScopedImportReceipt() throws Exception {
        byte[] bytes;
        try (var workbook = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet();
            sheet.createRow(0).createCell(0).setCellValue("MSSV");
            sheet.createRow(1).createCell(0).setCellValue("invalid");
            workbook.write(out);
            bytes = out.toByteArray();
        }
        var file = new MockMultipartFile("file", "roster.xlsx", "application/octet-stream", bytes);
        var receipt = new WorkbookValidation(1, Map.of("studentCode", 0),
                List.of(new WorkbookValidation.Issue(2, "STUDENT", "studentCode", "invalid", "Invalid code")));
        when(students.previewFullStudentExcel(any(), eq("2024.1"))).thenReturn(receipt);
        var store = new WorkbookDraftStore(mock(RoomService.class), mock(SubjectService.class), students,
                mock(LecturerExcelImportService.class), mock(BusyTimeExcelImportService.class));
        var controller = new WorkbookImportMvcController(store);
        var session = new MockHttpSession();
        var actor = role("EXAM_OFFICER");
        var target = controller.start("students-full", file, " 2024.1 ", session, actor,
                new RedirectAttributesModelMap());
        assertTrue(target.startsWith("redirect:/mvc/catalog/students-full/import/preview?token="));
        String token = target.split("token=")[1].split("&")[0];
        var model = new ExtendedModelMap();
        assertEquals("mvc/catalog/workbook-preview", controller.view("students-full", token, 0, session, actor, model));
        var page = (WorkbookDraftStore.Page) model.get("draft");
        assertEquals("2024.1", page.semesterId());
        assertEquals(1, page.failedRows());
        assertEquals(1, page.issueCount());
        assertFalse(page.clean());
        assertTrue(page.rows().getFirst().cells().getFirst().invalid());
        verify(students).previewFullStudentExcel(any(), eq("2024.1"));
        verify(students, never()).importStudentsFromExcel(any());
        verify(students, never()).importStudentsFromExcel(any(), anyString());
    }

    private Authentication role(String name) {
        return UsernamePasswordAuthenticationToken.authenticated("user", null,
                List.of(new SimpleGrantedAuthority("ROLE_" + name)));
    }
}
