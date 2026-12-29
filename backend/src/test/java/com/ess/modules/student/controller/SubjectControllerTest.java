package com.ess.modules.student.controller;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.common.dto.PageResponse;
import com.ess.common.exception.BusinessException;
import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.modules.student.dto.SubjectDTO;
import com.ess.modules.student.dto.SubjectResourceWarningDTO;
import com.ess.modules.student.service.SubjectService;
import com.ess.modules.student.service.StudentService;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.room.dto.WorkbookValidation;
import com.ess.mvc.catalog.WorkbookDraftStore;
import com.ess.mvc.catalog.WorkbookImportMvcController;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.lecturer.service.BusyTimeExcelImportService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.catalog.CatalogMvcAdvice;
import com.ess.mvc.catalog.SubjectCatalogController;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(SubjectControllerTest.Config.class)
@WebAppConfiguration
class SubjectControllerTest {
    @TestConfiguration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, CatalogMvcAdvice.class, SubjectCatalogController.class, WorkbookImportMvcController.class, WorkbookDraftStore.class})
    static class Config {
        @Bean AuthService authService() { return mock(AuthService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
        @Bean SubjectService subjects() { return mock(SubjectService.class); }
        @Bean RoomService rooms() { return mock(RoomService.class); }
        @Bean StudentService students() { return mock(StudentService.class); }
        @Bean LecturerExcelImportService lecturerExcel() { return mock(LecturerExcelImportService.class); }
        @Bean BusyTimeExcelImportService busyExcel() { return mock(BusyTimeExcelImportService.class); }
        @Bean FacultyService faculties() { return mock(FacultyService.class); }
    }

    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired SubjectService subjects;
    @Autowired FacultyService faculties;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        reset(sessions, subjects, faculties);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private MockHttpSession session(String role) {
        String access = "test-session-" + role;
        when(sessions.authenticateAccess(access)).thenReturn(Optional.of(
                new AuthSessionService.ActivePrincipal("catalog-" + role, "ROLE_" + role)));
        var session = new MockHttpSession(context.getServletContext());
        session.setAttribute(MvcSessionAuthenticationFilter.class.getName() + ".tokens",
                TokenDTO.builder().accessToken(access).build());
        return session;
    }

    private static final String PATH = "/mvc/catalog/subjects";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @Test
    void getAllSubjectsWhenExamOfficerShowsSubjectCode() throws Exception {
        var dto = catalogSubject();
        var page = page(List.of(dto), 0);
        when(subjects.searchSubjectsPaged(null, null, 0, 20)).thenReturn(page);

        mvc.perform(get(PATH).session(session("EXAM_OFFICER")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/subjects"))
                .andExpect(model().attribute("rows", page)).andExpect(model().attribute("canEdit", true));
        assertThat(page.getItems()).extracting(SubjectDTO::getSubjectCode).containsExactly("IT101");
        verify(subjects).searchSubjectsPaged(null, null, 0, 20);
    }

    @Test
    void validCreatePostsExactFormAndRedirectsToCatalog() throws Exception {
        mvc.perform(form(PATH, "IT202", "Hệ điều hành").session(session("EXAM_OFFICER")).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(PATH))
                .andExpect(flash().attributeExists("notice"));
        verify(subjects).createSubject(argThat(dto -> "IT202".equals(dto.getSubjectCode())
                && "Hệ điều hành".equals(dto.getSubjectName()) && "CNTT".equals(dto.getFaculty())
                && "ESSAY".equals(dto.getExamFormat()) && Integer.valueOf(90).equals(dto.getDefaultDuration())
                && dto.getExpectedStudents() == 80));
    }

    @Test
    void adminCannotCreateSubjectEvenWithCsrf() throws Exception {
        mvc.perform(form(PATH, "IT202", "Hệ điều hành").session(session("ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        verify(subjects, never()).createSubject(any());
    }

    @Test
    void invalidSubjectFieldsRenderBadRequestWithoutCallingWriteService() throws Exception {
        mvc.perform(post(PATH).session(session("EXAM_OFFICER")).with(csrf())
                        .param("subjectCode", "").param("subjectName", "").param("faculty", "")
                        .param("examFormat", "").param("specialRoomRequirement", "")
                        .param("defaultDuration", "10").param("expectedStudents", "-5"))
                .andExpect(status().isBadRequest()).andExpect(view().name("mvc/catalog/subject-form"))
                .andExpect(model().attributeHasFieldErrors("form", "subjectCode", "subjectName", "faculty",
                        "examFormat", "specialRoomRequirement", "defaultDuration", "expectedStudents"));
        verify(subjects, never()).createSubject(any());
    }

    @Test
    void officerUpdatesAndDeletesFromNativeForms() throws Exception {
        var officer = session("EXAM_OFFICER");
        mvc.perform(form(PATH + "/1", "IT101", "CTDL mới").session(officer).with(csrf()))
                .andExpect(redirectedUrl(PATH)).andExpect(flash().attributeExists("notice"));
        mvc.perform(post(PATH + "/1/delete").session(officer).with(csrf()))
                .andExpect(redirectedUrl(PATH)).andExpect(flash().attributeExists("notice"));
        verify(subjects).updateSubject(eq(1L), argThat(dto -> "CTDL mới".equals(dto.getSubjectName())));
        verify(subjects).deleteSubject(1L);
    }

    @Test
    void failedImportRetainsRowFieldAndReasonInsteadOfSuccess() throws Exception {
        var actor = session("EXAM_OFFICER");
        var file = workbook(1);
        var failed = ExcelImportResultDTO.builder().totalRows(1).importedRows(0).failedRows(1)
                .errors(List.of(ErrorDetail.builder().row(2).field("subjectCode").reason("Trùng").build())).build();
        when(subjects.previewSubjectsExcel(any())).thenReturn(
                WorkbookValidation.from(1, Map.of("subjectCode", 0), failed.getErrors()));
        var draft = stage(actor, file);
        assertThat(draft.clean()).isFalse();
        assertThat(draft.totalRows()).isEqualTo(1);
        assertThat(draft.failedRows()).isEqualTo(1);
        assertThat(draft.rows().get(0).row()).isEqualTo(2);
        assertThat(draft.rows().get(0).cells()).anySatisfy(cell -> {
            assertThat(cell.field()).isEqualTo("subjectCode");
            assertThat(cell.value()).isEqualTo("IT1");
            assertThat(cell.reasons()).containsExactly("Trùng");
        });
        mvc.perform(apply(draft).session(actor).with(csrf()))
                .andExpect(redirectedUrl(PATH + "/import/preview?token=" + draft.token() + "&page=0"))
                .andExpect(flash().attributeExists("problem"))
                .andExpect(flash().attributeCount(1));
        verify(subjects, never()).importCampusSubjectsFromExcel(any());
        actor.invalidate();
    }

    @Test
    void successfulImportShowsTwoImportedRows() throws Exception {
        var actor = session("EXAM_OFFICER");
        var file = workbook(2);
        when(subjects.previewSubjectsExcel(any())).thenReturn(new WorkbookValidation(2, Map.of("subjectCode", 0), List.of()));
        when(subjects.importCampusSubjectsFromExcel(any())).thenReturn(ExcelImportResultDTO.builder()
                .totalRows(2).importedRows(2).failedRows(0).errors(List.of()).build());
        var draft = stage(actor, file);
        assertThat(draft.clean()).isTrue();
        assertThat(draft.totalRows()).isEqualTo(2);
        verify(subjects, never()).importCampusSubjectsFromExcel(any());
        mvc.perform(apply(draft).session(actor).with(csrf()))
                .andExpect(redirectedUrl(PATH)).andExpect(flash().attribute("notice", "Đã nhập 2 dòng từ Excel."))
                .andExpect(flash().attributeCount(1));
        var saved = org.mockito.ArgumentCaptor.forClass(org.springframework.web.multipart.MultipartFile.class);
        verify(subjects).importCampusSubjectsFromExcel(saved.capture());
        assertThat(saved.getValue().getBytes()).containsExactly(file.getBytes());
    }

    @Test
    void stagedSubjectApplyCannotBypassRoleCsrfOrSessionOwner() throws Exception {
        var actor = session("EXAM_OFFICER");
        when(subjects.previewSubjectsExcel(any())).thenReturn(new WorkbookValidation(1, Map.of("subjectCode", 0), List.of()));
        var draft = stage(actor, workbook(1));
        mvc.perform(apply(draft).session(actor)).andExpect(status().isForbidden());
        mvc.perform(apply(draft).session(session("ADMIN")).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(apply(draft).session(session("EXAM_OFFICER")).with(csrf())).andExpect(status().isNotFound());
        verify(subjects, never()).importCampusSubjectsFromExcel(any());
        actor.invalidate();
    }

    @Test
    void importTemplateDownloadsExcelAttachment() throws Exception {
        byte[] xlsx = {1, 2, 3};
        when(subjects.generateImportTemplate(true)).thenReturn(xlsx);
        mvc.perform(get(PATH + "/template").session(session("EXAM_OFFICER")))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", XLSX))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"mon_hoc_mau.xlsx\""))
                .andExpect(content().bytes(xlsx));
        verify(subjects).generateImportTemplate(true);
    }

    @Test
    void studentCannotListSubjects() throws Exception {
        mvc.perform(get(PATH).session(session("STUDENT"))).andExpect(status().isForbidden());
        verifyNoInteractions(subjects);
    }

    @Test
    void unauthenticatedSubjectListRedirectsToLoginWithoutLoadingData() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/mvc/login"));
        verifyNoInteractions(subjects);
    }

    @Test
    void adminSeesWarningsAndShortage() throws Exception {
        var warning = SubjectResourceWarningDTO.builder().subjectId(1L).subjectCode("IT202").subjectName("CSDL")
                .requiredType("COMPUTER_ROOM").expectedStudents(120).actualStudents(120).availableCapacity(80).shortage(40).build();
        var rows = List.of(warning);
        when(subjects.checkSpecialRoomShortages("KY1", 101L)).thenReturn(rows);
        when(subjects.resourceWarningScopes()).thenReturn(List.of(new SubjectService.WarningScope(101L, "KY1", "DRAFT")));
        mvc.perform(get(PATH + "/warnings").param("academicTerm", "KY1").param("scheduleId", "101").session(session("ADMIN")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/subject-warnings"))
                .andExpect(model().attribute("rows", rows));
        assertThat(rows).extracting(SubjectResourceWarningDTO::getSubjectCode).containsExactly("IT202");
        assertThat(rows).extracting(SubjectResourceWarningDTO::getShortage).containsExactly(40);
    }

    @Test
    void officerSeesEmptyWarningList() throws Exception {
        when(subjects.checkSpecialRoomShortages("KY1", 101L)).thenReturn(List.of());
        when(subjects.resourceWarningScopes()).thenReturn(List.of(new SubjectService.WarningScope(101L, "KY1", "PUBLISHED")));
        mvc.perform(get(PATH + "/warnings").param("academicTerm", "KY1").param("scheduleId", "101").session(session("EXAM_OFFICER")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/subject-warnings"))
                .andExpect(model().attribute("rows", List.of()));
        verify(subjects).checkSpecialRoomShortages("KY1", 101L);
    }

    @Test
    void noScopeAndTermOnlyNeverCalculateWarnings() throws Exception {
        when(subjects.resourceWarningScopes()).thenReturn(List.of(new SubjectService.WarningScope(101L, "KY1", "DRAFT")));
        mvc.perform(get(PATH + "/warnings").session(session("ADMIN")))
                .andExpect(status().isOk()).andExpect(model().attribute("rows", List.of()));
        mvc.perform(get(PATH + "/warnings").param("academicTerm", "KY1").session(session("ADMIN")))
                .andExpect(status().isOk()).andExpect(model().attribute("rows", List.of()));
        verify(subjects, never()).checkSpecialRoomShortages(any(), any());
    }

    @Test
    void wrongTermOrVersionNeverFallsBack() throws Exception {
        when(subjects.resourceWarningScopes()).thenReturn(List.of(
                new SubjectService.WarningScope(101L, "KY1", "DRAFT"),
                new SubjectService.WarningScope(201L, "KY2", "PUBLISHED")));
        mvc.perform(get(PATH + "/warnings").param("academicTerm", "KY1").param("scheduleId", "201")
                .session(session("ADMIN"))).andExpect(status().isBadRequest());
        mvc.perform(get(PATH + "/warnings").param("scheduleId", "101").session(session("ADMIN")))
                .andExpect(status().isBadRequest());
        verify(subjects, never()).checkSpecialRoomShortages(any(), any());
    }

    @Test
    void studentCannotReadWarnings() throws Exception {
        mvc.perform(get(PATH + "/warnings").session(session("STUDENT"))).andExpect(status().isForbidden());
        verifyNoInteractions(subjects);
    }

    @Test
    void teacherCannotReadWarnings() throws Exception {
        mvc.perform(get(PATH + "/warnings").session(session("TEACHER"))).andExpect(status().isForbidden());
        verifyNoInteractions(subjects);
    }

    @Test
    void unauthenticatedWarningsRedirectToLoginWithoutLoadingData() throws Exception {
        mvc.perform(get(PATH + "/warnings")).andExpect(redirectedUrlPattern("**/mvc/login"));
        verifyNoInteractions(subjects);
    }

    @Test
    void adminReadsSubjectsButIsNotAnEditor() throws Exception {
        var page = page(List.of(catalogSubject()), 0);
        when(subjects.searchSubjectsPaged(null, null, 0, 20)).thenReturn(page);
        mvc.perform(get(PATH).session(session("ADMIN"))).andExpect(status().isOk())
                .andExpect(view().name("mvc/catalog/subjects")).andExpect(model().attribute("rows", page))
                .andExpect(model().attribute("canEdit", false));
        assertThat(page.getItems()).extracting(SubjectDTO::getSubjectCode).containsExactly("IT101");
    }

    @Test
    void adminCannotLoadOrSubmitCreateForm() throws Exception {
        var admin = session("ADMIN");
        mvc.perform(get(PATH + "/new").session(admin)).andExpect(status().isForbidden());
        mvc.perform(form(PATH, "IT202", "Hệ điều hành").session(admin).with(csrf())).andExpect(status().isForbidden());
        verifyNoInteractions(subjects);
    }

    @Test
    void adminCannotEditOrDeleteSubject() throws Exception {
        var admin = session("ADMIN");
        mvc.perform(get(PATH + "/1/edit").session(admin)).andExpect(status().isForbidden());
        mvc.perform(form(PATH + "/1", "IT101", "CTDL mới").session(admin).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post(PATH + "/1/delete").session(admin).with(csrf())).andExpect(status().isForbidden());
        verifyNoInteractions(subjects);
    }

    @Test
    void adminCannotImportSubject() throws Exception {
        mvc.perform(multipart(PATH + "/import/preview").file(workbook(1)).session(session("ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(subjects);
    }

    @Test
    void facultyAndExamFormatFiltersReachTheService() throws Exception {
        var empty = page(List.of(), 0);
        when(subjects.searchSubjectsPaged("CNTT", "THEORY", 0, 20)).thenReturn(empty);
        mvc.perform(get(PATH).session(session("EXAM_OFFICER")).param("faculty", "CNTT").param("examFormat", "THEORY"))
                .andExpect(status().isOk()).andExpect(model().attribute("rows", empty))
                .andExpect(model().attribute("faculty", "CNTT")).andExpect(model().attribute("examFormat", "THEORY"));
        verify(subjects).searchSubjectsPaged("CNTT", "THEORY", 0, 20);
    }

    @Test
    void mvcPaginationRendersTotalAndEnforcesFixedPageSize() throws Exception {
        var empty = page(List.of(), 2);
        when(subjects.searchSubjectsPaged("CNTT", null, 2, 20)).thenReturn(empty);
        mvc.perform(get(PATH).session(session("EXAM_OFFICER")).param("faculty", "CNTT").param("page", "2").param("size", "10"))
                .andExpect(status().isOk()).andExpect(model().attribute("rows", empty));
        assertThat(empty.getTotalElements()).isZero();
        assertThat(empty.getPage()).isEqualTo(2);
        verify(subjects).searchSubjectsPaged("CNTT", null, 2, 20);
    }

    @Test
    void duplicateCreateReturnsConflictAndKeepsEnteredCode() throws Exception {
        String message = "Mã môn học 'IT202' đã tồn tại trong hệ thống";
        when(subjects.createSubject(any(SubjectDTO.class))).thenThrow(new BusinessException(409, message));
        var result = mvc.perform(form(PATH, "IT202", "Hệ điều hành").session(session("EXAM_OFFICER")).with(csrf()))
                .andExpect(status().isConflict()).andExpect(view().name("mvc/catalog/subject-form"))
                .andExpect(model().attribute("problem", message)).andReturn();
        var bound = (SubjectDTO) result.getModelAndView().getModel().get("form");
        assertThat(bound.getSubjectCode()).isEqualTo("IT202");
        verify(subjects).createSubject(any(SubjectDTO.class));
    }

    @Test
    void duplicateUpdateToAnotherSubjectsCodeReturnsConflict() throws Exception {
        String message = "Mã môn học 'IT101' đã tồn tại trong hệ thống";
        when(subjects.updateSubject(eq(2L), any(SubjectDTO.class))).thenThrow(new BusinessException(409, message));
        mvc.perform(form(PATH + "/2", "IT101", "Trùng mã").session(session("EXAM_OFFICER")).with(csrf()))
                .andExpect(status().isConflict()).andExpect(view().name("mvc/catalog/subject-form"))
                .andExpect(model().attribute("problem", message)).andExpect(model().attribute("id", 2L));
        verify(subjects).updateSubject(eq(2L), argThat(dto -> "IT101".equals(dto.getSubjectCode())));
    }

    @Test
    void updateRetainsOwnSubjectCode() throws Exception {
        mvc.perform(form(PATH + "/1", "IT101", "CTDL mới").session(session("EXAM_OFFICER")).with(csrf()))
                .andExpect(redirectedUrl(PATH)).andExpect(flash().attributeExists("notice"));
        verify(subjects).updateSubject(eq(1L), argThat(dto -> "IT101".equals(dto.getSubjectCode())
                && "CTDL mới".equals(dto.getSubjectName())));
    }

    @Test
    void officerCannotWriteSubjectWithoutCsrf() throws Exception {
        var officer = session("EXAM_OFFICER");
        mvc.perform(form(PATH, "IT202", "CTDL").session(officer)).andExpect(status().isForbidden());
        mvc.perform(form(PATH + "/1", "IT101", "CTDL").session(officer)).andExpect(status().isForbidden());
        mvc.perform(post(PATH + "/1/delete").session(officer)).andExpect(status().isForbidden());
        mvc.perform(multipart(PATH + "/import/preview").file(workbook(1)).session(officer)).andExpect(status().isForbidden());
        verifyNoInteractions(subjects);
    }

    @Test
    void departmentIdAboveJavascriptPrecisionSurvivesCreateAndEditModel() throws Exception {
        String submitted = "9007199254740993";
        long id = 9_007_199_254_740_993L;
        var officer = session("EXAM_OFFICER");
        mvc.perform(form(PATH, "IT202", "CTDL").session(officer).with(csrf()).param("departmentId", submitted))
                .andExpect(redirectedUrl(PATH));
        verify(subjects).createSubject(argThat(dto -> dto.isResponsibleDepartmentIdSupplied()
                && Long.valueOf(id).equals(dto.getResponsibleDepartmentId())));
        var existing = catalogSubject();
        existing.readResponsibleDepartmentId(com.fasterxml.jackson.databind.node.LongNode.valueOf(id));
        when(subjects.getAllSubjects()).thenReturn(List.of(existing));
        mvc.perform(get(PATH + "/1/edit").session(officer)).andExpect(status().isOk())
                .andExpect(view().name("mvc/catalog/subject-form")).andExpect(model().attribute("form", existing))
                .andExpect(model().attribute("departmentId", submitted));
        var mapper = new ObjectMapper();
        var serialized = mapper.readTree(mapper.writeValueAsString(existing)).path("responsibleDepartmentId");
        assertThat(serialized.isTextual()).isTrue();
        assertThat(serialized.textValue()).isEqualTo(submitted);
    }

    @Test
    void departmentUpdatesKeepClearOrSetExplicitly() throws Exception {
        final long max = Long.MAX_VALUE;
        var officer = session("EXAM_OFFICER");
        mvc.perform(form(PATH + "/1", "IT101", "CTDL").session(officer).with(csrf()))
                .andExpect(redirectedUrl(PATH));
        mvc.perform(form(PATH + "/1", "IT101", "CTDL").session(officer).with(csrf()).param("departmentAction", "CLEAR"))
                .andExpect(redirectedUrl(PATH));
        mvc.perform(form(PATH + "/1", "IT101", "CTDL").session(officer).with(csrf()).param("departmentAction", "SET")
                        .param("departmentId", Long.toString(max)))
                .andExpect(redirectedUrl(PATH));
        var captured = org.mockito.ArgumentCaptor.forClass(SubjectDTO.class);
        verify(subjects, times(3)).updateSubject(eq(1L), captured.capture());
        var rows = captured.getAllValues();
        assertThat(rows.get(0).isResponsibleDepartmentIdSupplied()).isFalse();
        assertThat(rows.get(0).getResponsibleDepartmentId()).isNull();
        assertThat(rows.get(1).isResponsibleDepartmentIdSupplied()).isTrue();
        assertThat(rows.get(1).getResponsibleDepartmentId()).isNull();
        assertThat(rows.get(2).isResponsibleDepartmentIdSupplied()).isTrue();
        assertThat(rows.get(2).getResponsibleDepartmentId()).isEqualTo(max);
    }

    @Test
    void outOfRangeAndMalformedDepartmentIdsNeverReachWriteService() throws Exception {
        var officer = session("EXAM_OFFICER");
        for (String invalid : List.of("9223372036854775808", "9.01", "0", "-1")) {
            mvc.perform(form(PATH + "/1", "IT101", "CTDL").session(officer).with(csrf())
                            .param("departmentAction", "SET").param("departmentId", invalid))
                    .andExpect(status().isBadRequest()).andExpect(view().name("mvc/catalog/subject-form"))
                    .andExpect(model().attribute("departmentId", invalid)).andExpect(model().attributeExists("problem"));
        }
        verifyNoInteractions(subjects);
    }

    @Test
    void adminCanDownloadLegacyExcelExportButCannotImportIt() throws Exception {
        var admin = session("ADMIN");
        byte[] bytes = {4, 5, 6};
        when(subjects.exportSubjectsExcel("CNTT", "ESSAY", false)).thenReturn(bytes);
        mvc.perform(get(PATH + "/export").session(admin).param("faculty", "CNTT").param("examFormat", "ESSAY")
                        .param("includeResponsibleDepartment", "false"))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", XLSX))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"danh_sach_mon_hoc.xlsx\""))
                .andExpect(content().bytes(bytes));
        mvc.perform(multipart(PATH + "/import/preview").file(workbook(1)).session(admin).with(csrf()))
                .andExpect(status().isForbidden());
        verify(subjects).exportSubjectsExcel("CNTT", "ESSAY", false);
        verify(subjects, never()).importCampusSubjectsFromExcel(any());
    }

    private static SubjectDTO catalogSubject() {
        return SubjectDTO.builder().id(1L).subjectCode("IT101").subjectName("CTDL").faculty("CNTT")
                .examFormat("ESSAY").specialRoomRequirement("NONE").defaultDuration(90).expectedStudents(100).build();
    }

    private static PageResponse<SubjectDTO> page(List<SubjectDTO> rows, int index) {
        return PageResponse.<SubjectDTO>builder().items(rows).page(index).size(20)
                .totalElements(rows.size()).totalPages(rows.isEmpty() ? 0 : 1).build();
    }

    private static MockHttpServletRequestBuilder form(String path, String code, String name) {
        return post(path).param("subjectCode", code).param("subjectName", name).param("faculty", "CNTT")
                .param("examFormat", "ESSAY").param("specialRoomRequirement", "NONE")
                .param("defaultDuration", "90").param("expectedStudents", "80").param("general", "false");
    }

    private WorkbookDraftStore.Page stage(MockHttpSession actor, MockMultipartFile file) throws Exception {
        String url = mvc.perform(multipart(PATH + "/import/preview").file(file).session(actor).with(csrf()))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        assertThat(url).startsWith(PATH + "/import/preview?token=");
        var result = mvc.perform(get(url).session(actor))
                .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/workbook-preview")).andReturn();
        return (WorkbookDraftStore.Page) result.getModelAndView().getModel().get("draft");
    }

    private static MockHttpServletRequestBuilder apply(WorkbookDraftStore.Page draft) {
        return post(PATH + "/import/apply").param("token", draft.token()).param("version", Long.toString(draft.version()));
    }

    private static MockMultipartFile workbook(int count) throws Exception {
        try (var book = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet();
            sheet.createRow(0).createCell(0).setCellValue("Subject code");
            for (int i = 1; i <= count; i++) sheet.createRow(i).createCell(0).setCellValue("IT" + i);
            book.write(out);
            return new MockMultipartFile("file", "subjects.xlsx", XLSX, out.toByteArray());
        }
    }
}
