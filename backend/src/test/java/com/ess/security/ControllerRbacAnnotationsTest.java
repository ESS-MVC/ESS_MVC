package com.ess.security;

import com.ess.modules.auth.controller.UserController;
import com.ess.modules.auth.dto.CreateUserDTO;
import com.ess.modules.auth.dto.ResetPasswordDTO;
import com.ess.modules.auth.dto.UpdateUserDTO;
import com.ess.mvc.schedule.ScheduleConstraintMvcController;
import com.ess.modules.constraint.dto.ExamTimeframeConfigDTO;
import com.ess.modules.lecturer.controller.TeacherPortalController;
import com.ess.modules.lecturer.controller.LecturerController;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.lecturer.dto.WithdrawDTO;
import com.ess.modules.portal.controller.NotificationController;
import com.ess.modules.room.controller.MasterDataController;
import com.ess.mvc.schedule.ScheduleWorkbenchController;
import com.ess.mvc.schedule.ScheduleMatrixController;
import com.ess.modules.schedule.dto.DragDropDTO;
import com.ess.modules.schedule.dto.InlineEditDTO;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.student.controller.StudentController;
import com.ess.modules.student.controller.StudentPortalController;
import com.ess.modules.student.controller.SubjectController;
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
        assertMethodAuth(StudentController.class, "getAllStudents", "hasAnyRole('ADMIN', 'EXAM_OFFICER')");
        assertMethodAuth(StudentController.class, "updateStudentRegistration", "hasRole('EXAM_OFFICER')", Long.class, UpdateStudentRegistrationRequest.class);
        assertMethodAuth(StudentController.class, "importStudentsExcel", "hasRole('EXAM_OFFICER')", MultipartFile.class);
        assertMethodAuth(StudentController.class, "importStudents", "hasRole('EXAM_OFFICER')", MultipartFile.class, String.class);
        assertMethodAuth(StudentController.class, "detectFlags", "hasRole('EXAM_OFFICER')", String.class);
        assertMethodAuth(StudentController.class, "overrideFlag", "hasRole('EXAM_OFFICER')", Long.class, OverrideFlagRequest.class);

        assertMethodAuth(SubjectController.class, "getAllSubjects", "hasAnyRole('ADMIN', 'EXAM_OFFICER')", String.class, String.class, Integer.class, Integer.class);
        assertMethodAuth(SubjectController.class, "createSubject", "hasRole('EXAM_OFFICER')", SubjectDTO.class);
        assertMethodAuth(SubjectController.class, "updateSubject", "hasRole('EXAM_OFFICER')", Long.class, SubjectDTO.class);
        assertMethodAuth(SubjectController.class, "deleteSubject", "hasRole('EXAM_OFFICER')", Long.class);
        assertMethodAuth(SubjectController.class, "importSubjectsExcel", "hasRole('EXAM_OFFICER')", MultipartFile.class);

        assertMethodAuth(LecturerController.class, "createLecturer", "hasRole('EXAM_OFFICER')", LecturerDTO.class);
        assertMethodAuth(LecturerController.class, "updateLecturer", "hasRole('EXAM_OFFICER')", Long.class, LecturerDTO.class);
        assertMethodAuth(LecturerController.class, "deactivateLecturer", "hasRole('EXAM_OFFICER')", Long.class);
        assertMethodAuth(LecturerController.class, "importLecturersExcel", "hasRole('EXAM_OFFICER')", MultipartFile.class);
        assertMethodAuth(LecturerController.class, "configureDutyQuota", "hasRole('EXAM_OFFICER')", Long.class, int.class);
        assertMethodAuth(LecturerController.class, "registerBusyTime", "hasAnyRole('EXAM_OFFICER', 'TEACHER')", BusyTimeDTO.class);
        assertMethodAuth(LecturerController.class, "getBusyTimes", "hasAnyRole('ADMIN', 'EXAM_OFFICER', 'TEACHER')", Long.class);
        assertMethodAuth(LecturerController.class, "deleteBusyTime", "hasAnyRole('EXAM_OFFICER', 'TEACHER')", Long.class, Long.class);
        assertMethodAuth(LecturerController.class, "registerBusyTimeForLecturer", "hasAnyRole('EXAM_OFFICER', 'TEACHER')", Long.class, BusyTimeDTO.class);

        assertMethodAuth(UserController.class, "getUsers", "hasAnyRole('ADMIN', 'EXAM_OFFICER')",
                int.class, int.class, String.class, String.class, String.class,
                org.springframework.security.core.Authentication.class);
        var getUsers = assertDoesNotThrow(() -> UserController.class.getDeclaredMethod("getUsers",
                int.class, int.class, String.class, String.class, String.class,
                org.springframework.security.core.Authentication.class));
        var facultyParam = getUsers.getParameters()[4]
                .getAnnotation(org.springframework.web.bind.annotation.RequestParam.class);
        assertNotNull(facultyParam);
        assertFalse(facultyParam.required(), "List accounts without a faculty filter remains supported");
        assertMethodAuth(UserController.class, "getUserById", "hasAnyRole('ADMIN', 'EXAM_OFFICER')", Long.class);
        assertMethodAuth(UserController.class, "createUser", "hasRole('ADMIN')", CreateUserDTO.class);
        assertMethodAuth(UserController.class, "updateUser", "hasRole('ADMIN')", Long.class, UpdateUserDTO.class);
        assertMethodAuth(UserController.class, "resetPassword", "hasRole('ADMIN')", Long.class, ResetPasswordDTO.class);
        assertMethodAuth(UserController.class, "toggleLock", "hasRole('ADMIN')", Long.class, boolean.class);
    }

    @Test
    void lecturerControllerReadEndpointsAreProtectedAndBusyTimeIsValidated() throws NoSuchMethodException {
                assertMethodAuth(LecturerController.class, "getLecturers", "hasAnyRole('ADMIN', 'EXAM_OFFICER')",
                Long.class, Long.class, Boolean.class, String.class, Integer.class, Integer.class);
        assertMethodAuth(LecturerController.class, "getLecturerById", "hasAnyRole('ADMIN', 'EXAM_OFFICER')", Long.class);
        assertParamValidated(LecturerController.class.getMethod("registerBusyTime", BusyTimeDTO.class), 0);
    }

    @Test
    void masterDataControllerProtectsAllImportAndInlineEditEndpoints() throws NoSuchMethodException {
        assertMethodAuth(MasterDataController.class, "importRoomsExcel", "hasRole('EXAM_OFFICER')", MultipartFile.class);
        assertMethodAuth(MasterDataController.class, "importSubjectsExcel", "hasRole('EXAM_OFFICER')", MultipartFile.class);
        assertMethodAuth(MasterDataController.class, "importInvigilatorsExcel", "hasRole('EXAM_OFFICER')", MultipartFile.class);
        assertMethodAuth(MasterDataController.class, "importStudentsExcel", "hasRole('EXAM_OFFICER')", MultipartFile.class);
        assertMethodAuth(MasterDataController.class, "saveInlineEditedData", "hasRole('EXAM_OFFICER')", InlineEditDTO.class);
    }

    @Test
    void stubControllersHaveExplicitPreAuthorizeAnnotations() throws NoSuchMethodException {
        assertEquals("hasAnyRole('ADMIN','EXAM_OFFICER')", ScheduleConstraintMvcController.class.getAnnotation(PreAuthorize.class).value());
        assertMethodAuthByName(ScheduleConstraintMvcController.class, "saveSoft", "hasRole('EXAM_OFFICER')");
        assertMethodAuthByName(ScheduleConstraintMvcController.class, "saveTimeframe", "hasRole('EXAM_OFFICER')");
        assertNotNull(java.util.Arrays.stream(ScheduleWorkbenchController.class.getMethods()).filter(m -> m.getName().equals("warnings")).findFirst().orElseThrow());
        assertMethodAuth(NotificationController.class, "triggerManualReminder24h", "hasAnyRole('ADMIN', 'EXAM_OFFICER')", Long.class);
    }

    @Test
    void portalExportEndpointsHavePreAuthorizeAnnotations() throws NoSuchMethodException {
        assertMethodAuthByName(StudentPortalController.class, "lookupByMssv",
                "hasAnyRole('ADMIN', 'EXAM_OFFICER') or (hasRole('STUDENT') and #mssv == authentication.name)");
        assertMethodAuthByName(StudentPortalController.class, "exportMyExamsPdf",
                "hasAnyRole('ADMIN', 'EXAM_OFFICER') or (hasRole('STUDENT') and (#mssv == null or #mssv.isBlank() or #mssv == authentication.name))");
        assertMethodAuthByName(TeacherPortalController.class, "exportMyDutiesPdf",
                "hasAnyRole('TEACHER', 'ADMIN')");
        assertMethodAuthByName(TeacherPortalController.class, "exportMyDutiesIcs",
                "hasAnyRole('TEACHER', 'ADMIN')");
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
