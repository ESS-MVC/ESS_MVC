package com.ess.security;

import com.ess.mvc.people.AccountManagementMvcController;
import com.ess.modules.auth.dto.CreateUserDTO;
import com.ess.modules.auth.dto.ResetPasswordDTO;
import com.ess.modules.auth.dto.UpdateUserDTO;
import com.ess.mvc.schedule.ScheduleConstraintMvcController;
import com.ess.modules.constraint.dto.ExamTimeframeConfigDTO;
import com.ess.mvc.portal.TeacherPortalMvcController;
import com.ess.mvc.catalog.LecturerCatalogController;
import com.ess.mvc.catalog.LecturerBusyTimeController;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.lecturer.dto.WithdrawDTO;
import com.ess.mvc.portal.NotificationMvcController;
import com.ess.mvc.catalog.MasterDataValidationMvcController;
import com.ess.mvc.catalog.WorkbookImportMvcController;
import com.ess.mvc.catalog.RoomCatalogController;
import com.ess.mvc.schedule.ScheduleWorkbenchController;
import com.ess.mvc.schedule.ScheduleMatrixController;
import com.ess.modules.schedule.dto.DragDropDTO;
import com.ess.modules.schedule.dto.InlineEditDTO;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.mvc.people.StudentManagementMvcController;
import com.ess.mvc.portal.StudentPortalMvcController;
import com.ess.mvc.catalog.SubjectCatalogController;
import com.ess.modules.student.dto.OverrideFlagRequest;
import com.ess.modules.student.dto.SubjectDTO;
import com.ess.modules.student.dto.UpdateStudentRegistrationRequest;
import jakarta.validation.Valid;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.multipart.MultipartFile;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ControllerRbacAnnotationsTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void examScheduleControllerIsRestrictedToManagementRolesAndValidatesBodies() throws NoSuchMethodException {
        assertEquals("hasAnyRole('ADMIN','EXAM_OFFICER')", ScheduleWorkbenchController.class.getAnnotation(PreAuthorize.class).value());
        assertEquals("hasAnyRole('ADMIN','EXAM_OFFICER')", ScheduleMatrixController.class.getAnnotation(PreAuthorize.class).value());
        assertMethodAuthByName(ScheduleWorkbenchController.class, "generate", "hasRole('EXAM_OFFICER')");
        assertMethodAuthByName(ScheduleWorkbenchController.class, "preflight", "hasRole('EXAM_OFFICER')");
        assertNotNull(ScheduleWorkbenchController.class.getDeclaredMethod("select", Long.class, org.springframework.web.servlet.mvc.support.RedirectAttributes.class));
        for (String name : List.of("generate", "preflight")) {
            var method = java.util.Arrays.stream(ScheduleWorkbenchController.class.getMethods()).filter(m -> m.getName().equals(name)).findFirst().orElseThrow();
            assertParamValidated(method, 0);
        }
        var move = ScheduleMatrixController.class.getMethod("moveData", Long.class, DragDropDTO.class, org.springframework.validation.BindingResult.class);
        assertParamValidated(move, 1);
    }

    @Test
    void separationOfDutiesRbacMatchesSrsMatrix() throws NoSuchMethodException {
        assertEquals("hasAnyRole('ADMIN', 'EXAM_OFFICER')", StudentManagementMvcController.class.getAnnotation(PreAuthorize.class).value());
        assertNull(java.util.Arrays.stream(StudentManagementMvcController.class.getMethods()).filter(m -> m.getName().equals("index")).findFirst().orElseThrow().getAnnotation(PreAuthorize.class));
        for (String operation : List.of("edit", "importForm", "detect", "override")) {
            assertMethodAuthByName(StudentManagementMvcController.class, operation, "hasRole('EXAM_OFFICER')");
        }
        assertMethodAuthByName(SubjectCatalogController.class, "list", "hasAnyRole('ADMIN','EXAM_OFFICER')");
        for (String operation : List.of("create", "update", "remove")) {
            assertMethodAuthByName(SubjectCatalogController.class, operation, "hasRole('EXAM_OFFICER')");
        }

        assertMethodAuthByName(LecturerCatalogController.class, "create", "hasRole('EXAM_OFFICER')");
        assertMethodAuthByName(LecturerCatalogController.class, "update", "hasRole('EXAM_OFFICER')");
        assertMethodAuthByName(LecturerCatalogController.class, "deactivate", "hasRole('EXAM_OFFICER')");
        assertMethodAuthByName(LecturerCatalogController.class, "quota", "hasRole('EXAM_OFFICER')");
        assertMethodAuthByName(LecturerBusyTimeController.class, "register", "hasAnyRole('EXAM_OFFICER','TEACHER')");
        assertMethodAuthByName(LecturerBusyTimeController.class, "list", "hasAnyRole('ADMIN','EXAM_OFFICER','TEACHER')");
        assertMethodAuthByName(LecturerBusyTimeController.class, "remove", "hasAnyRole('EXAM_OFFICER','TEACHER')");
        assertMethodAuthByName(LecturerBusyTimeController.class, "own", "hasRole('TEACHER')");
        assertMethodAuthByName(LecturerCatalogController.class, "editForm", "hasRole('EXAM_OFFICER')");

        assertMethodAuthByName(AccountManagementMvcController.class, "index", "hasAnyRole('ADMIN', 'EXAM_OFFICER')");
        var getUsers = java.util.Arrays.stream(AccountManagementMvcController.class.getMethods())
                .filter(m -> m.getName().equals("index")).findFirst().orElseThrow();
        var facultyParam = getUsers.getParameters()[4]
                .getAnnotation(org.springframework.web.bind.annotation.RequestParam.class);
        assertNotNull(facultyParam);
        assertFalse(facultyParam.required(), "List accounts without a faculty filter remains supported");
        assertMethodAuthByName(AccountManagementMvcController.class, "details", "hasAnyRole('ADMIN', 'EXAM_OFFICER')");
        assertEquals("hasRole('ADMIN')", AccountManagementMvcController.class.getAnnotation(PreAuthorize.class).value());
        for (String operation : List.of("create", "edit", "reset", "lock")) {
            var method = java.util.Arrays.stream(AccountManagementMvcController.class.getMethods())
                    .filter(m -> m.getName().equals(operation)).findFirst().orElseThrow();
            assertNull(method.getAnnotation(PreAuthorize.class), operation + " inherits the mandatory admin class gate");
        }
    }

    @Test
    void lecturerControllerReadEndpointsAreProtectedAndBusyTimeIsValidated() throws NoSuchMethodException {
        assertMethodAuthByName(LecturerCatalogController.class, "list", "hasAnyRole('ADMIN','EXAM_OFFICER')");
        assertMethodAuthByName(LecturerCatalogController.class, "detail", "hasAnyRole('ADMIN','EXAM_OFFICER')");
        var register = java.util.Arrays.stream(LecturerBusyTimeController.class.getMethods())
                .filter(m -> m.getName().equals("register")).findFirst().orElseThrow();
        assertParamValidated(register, 1);
    }

    @Test
    void masterDataControllerProtectsAllImportAndInlineEditEndpoints() throws NoSuchMethodException {
        for (Class<?> catalog : List.of(RoomCatalogController.class, SubjectCatalogController.class, LecturerCatalogController.class)) {
            assertFalse(java.util.Arrays.stream(catalog.getDeclaredMethods())
                    .anyMatch(m -> m.getName().equals("importExcel")), catalog.getSimpleName() + " direct import must be retired");
            assertFalse(java.util.Arrays.stream(catalog.getDeclaredMethods())
                    .map(m -> m.getAnnotation(org.springframework.web.bind.annotation.PostMapping.class))
                    .filter(java.util.Objects::nonNull)
                    .anyMatch(mapping -> java.util.stream.Stream.concat(java.util.Arrays.stream(mapping.path()),
                            java.util.Arrays.stream(mapping.value())).anyMatch("/import"::equals)),
                    catalog.getSimpleName() + " must not expose a direct import POST");
        }
        assertMethodAuthByName(MasterDataValidationMvcController.class, "edit", "hasRole('EXAM_OFFICER')");
        for (String operation : List.of("start", "view", "edit", "apply", "discard")) {
            assertMethodAuthByName(WorkbookImportMvcController.class, operation, "hasRole('EXAM_OFFICER')");
        }
    }

    @Test
    void stubControllersHaveExplicitPreAuthorizeAnnotations() throws NoSuchMethodException {
        assertEquals("hasAnyRole('ADMIN','EXAM_OFFICER')", ScheduleConstraintMvcController.class.getAnnotation(PreAuthorize.class).value());
        assertMethodAuthByName(ScheduleConstraintMvcController.class, "saveSoft", "hasRole('EXAM_OFFICER')");
        assertMethodAuthByName(ScheduleConstraintMvcController.class, "saveTimeframe", "hasRole('EXAM_OFFICER')");
        assertNotNull(java.util.Arrays.stream(ScheduleWorkbenchController.class.getMethods()).filter(m -> m.getName().equals("warnings")).findFirst().orElseThrow());
        assertEquals("hasAnyRole('ADMIN', 'EXAM_OFFICER')", NotificationMvcController.class.getAnnotation(PreAuthorize.class).value());
        assertNotNull(java.util.Arrays.stream(NotificationMvcController.class.getMethods())
                .filter(m -> m.getName().equals("trigger")).findFirst().orElseThrow());
    }

    @Test
    void portalExportEndpointsHavePreAuthorizeAnnotations() throws NoSuchMethodException {
        assertMethodAuthByName(StudentPortalMvcController.class, "lookup",
                "hasAnyRole('ADMIN', 'EXAM_OFFICER') or (hasRole('STUDENT') and #mssv == authentication.name)");
        assertMethodAuthByName(StudentPortalMvcController.class, "pdf",
                "hasAnyRole('ADMIN', 'EXAM_OFFICER') or (hasRole('STUDENT') and (#mssv == null or #mssv.isBlank() or #mssv == authentication.name))");
        assertEquals("hasAnyRole('TEACHER', 'ADMIN')", TeacherPortalMvcController.class.getAnnotation(PreAuthorize.class).value());
        var teacherExport = java.util.Arrays.stream(TeacherPortalMvcController.class.getMethods())
                .filter(m -> m.getName().equals("export")).findFirst().orElseThrow();
        var mapping = teacherExport.getAnnotation(org.springframework.web.bind.annotation.GetMapping.class);
        assertNotNull(mapping);
        assertTrue(java.util.Arrays.stream(mapping.value()).anyMatch(v -> v.contains("pdf") && v.contains("ics")));
        assertNull(teacherExport.getAnnotation(PreAuthorize.class), "export inherits mandatory class gate");
    }

    private void assertMethodAuthByName(Class<?> clazz, String methodName, String expectedExpr) {
        Method method = java.util.Arrays.stream(clazz.getMethods())
                .filter(candidate -> candidate.getName().equals(methodName))
                .findFirst()
                .orElseThrow(() -> new AssertionError(clazz.getSimpleName() + "." + methodName + " not found"));
        PreAuthorize auth = method.getAnnotation(PreAuthorize.class);
        assertNotNull(auth, clazz.getSimpleName() + "." + methodName + " must have @PreAuthorize");
        assertEquals(expectedExpr, auth.value());
    }

    @Test
    void dtosRejectInvalidPayloadsViaBeanValidation() {
        assertFalse(validator.validate(new BusyTimeDTO()).isEmpty());
        assertFalse(validator.validate(new DragDropDTO()).isEmpty());
        assertFalse(validator.validate(new ScheduleRequestDTO()).isEmpty());
        assertFalse(validator.validate(new WithdrawDTO()).isEmpty());
    }

    private void assertMethodAuth(Class<?> clazz, String methodName, String expectedExpr, Class<?>... paramTypes)
            throws NoSuchMethodException {
        Method method = clazz.getMethod(methodName, paramTypes);
        PreAuthorize auth = method.getAnnotation(PreAuthorize.class);
        assertNotNull(auth, clazz.getSimpleName() + "." + methodName + " must have @PreAuthorize");
        assertEquals(expectedExpr, auth.value());
    }

    private void assertParamValidated(Method method, int index) {
        Parameter param = method.getParameters()[index];
        assertNotNull(param.getAnnotation(Valid.class), method.getName() + " parameter " + index + " must have @Valid");
    }
}
