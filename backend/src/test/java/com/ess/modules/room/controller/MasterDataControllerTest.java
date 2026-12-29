package com.ess.modules.room.controller;

import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.lecturer.service.LecturerService;
import com.ess.modules.room.dto.ConfirmCleanResponseDTO;
import com.ess.modules.room.dto.DataScanReportDTO;
import com.ess.modules.room.dto.InlineEditResultDTO;
import com.ess.modules.room.dto.ValidationReportDTO;
import com.ess.modules.room.dto.WorkbookValidation;
import com.ess.modules.student.dto.StudentScopedPreview;
import com.ess.modules.lecturer.service.BusyTimeExcelImportService;
import com.ess.mvc.catalog.WorkbookDraftStore;
import com.ess.mvc.catalog.WorkbookImportMvcController;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import java.io.ByteArrayOutputStream;
import static org.assertj.core.api.Assertions.assertThat;
import com.ess.modules.room.service.DataValidationScannerService;
import com.ess.modules.room.service.InlineEditService;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.student.service.StudentFlagDetectionService;
import com.ess.modules.student.service.StudentService;
import com.ess.modules.student.service.SubjectService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.catalog.CatalogMvcAdvice;
import com.ess.mvc.catalog.LecturerCatalogController;
import com.ess.mvc.catalog.MasterDataValidationMvcController;
import com.ess.mvc.catalog.RoomCatalogController;
import com.ess.mvc.catalog.SubjectCatalogController;
import com.ess.mvc.people.StudentManagementMvcController;

import jakarta.validation.Validator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(MasterDataControllerTest.Config.class)
@WebAppConfiguration
class MasterDataControllerTest {
    @TestConfiguration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, CatalogMvcAdvice.class, MasterDataValidationMvcController.class,
            RoomCatalogController.class, SubjectCatalogController.class, LecturerCatalogController.class,
            StudentManagementMvcController.class, WorkbookDraftStore.class, WorkbookImportMvcController.class})
    static class Config {
        @Bean AuthService authService() { return mock(AuthService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
        @Bean RoomService rooms() { return mock(RoomService.class); }
        @Bean DataValidationScannerService scanner() { return mock(DataValidationScannerService.class); }
        @Bean InlineEditService inlineEdit() { return mock(InlineEditService.class); }
        @Bean FacultyService faculties() { return mock(FacultyService.class); }
        @Bean SubjectService subjects() { return mock(SubjectService.class); }
        @Bean LecturerService lecturers() { return mock(LecturerService.class); }
        @Bean LecturerExcelImportService lecturerExcel() { return mock(LecturerExcelImportService.class); }
        @Bean StudentService students() { return mock(StudentService.class); }
        @Bean BusyTimeExcelImportService busyExcel() { return mock(BusyTimeExcelImportService.class); }
        @Bean StudentFlagDetectionService flags() { return mock(StudentFlagDetectionService.class); }
        @Bean @Primary Validator validator() { return new LocalValidatorFactoryBean(); }
    }

    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired RoomService rooms;
    @Autowired DataValidationScannerService scanner;
    @Autowired InlineEditService inlineEdit;
    @Autowired SubjectService subjects;
    @Autowired LecturerExcelImportService lecturerExcel;
    @Autowired StudentService students;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        reset(sessions, rooms, scanner, inlineEdit, subjects, lecturerExcel, students);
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

    private static final String PATH = "/mvc/catalog/validation";
    private static final String REPAIR = PATH + "/repair";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @Test
    void roomImportUsesOfficialFormAndRequiresOfficerWithCsrf() throws Exception {
        var officer = session("EXAM_OFFICER");
        MockMultipartFile file = xlsx("rooms.xlsx", 3);
        String roomPath = "/mvc/catalog/rooms";
        mvc.perform(multipart(roomPath + "/import/preview").file(file).session(session("ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(multipart(roomPath + "/import/preview").file(file).session(officer)).andExpect(status().isForbidden());
        verifyNoInteractions(rooms);

        when(rooms.previewRoomsExcel(any())).thenReturn(clean(3));
        when(rooms.importRoomsExcel(any())).thenReturn(3);
        var draft = staged(officer, "rooms", file);
        assertThat(draft.clean()).isTrue();
        assertThat(draft.totalRows()).isEqualTo(3);
        verify(rooms, never()).importRoomsExcel(any());
        mvc.perform(apply("rooms", draft).session(officer).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(roomPath))
                .andExpect(flash().attribute("notice", "Đã nhập 3 dòng từ Excel."))
                .andExpect(flash().attributeCount(1));
        var uploaded = org.mockito.ArgumentCaptor.forClass(org.springframework.web.multipart.MultipartFile.class);
        verify(rooms).importRoomsExcel(uploaded.capture());
        assertThat(uploaded.getValue().getBytes()).containsExactly(file.getBytes());
    }

    @Test
    void structuralScanShowsReportNotSchedulingFeasibilityAndRequiresOfficer() throws Exception {
        ValidationReportDTO report = ValidationReportDTO.builder().isValid(true).totalErrors(0)
                .totalRecordsScanned(10).errorsByEntity(Map.of()).errors(List.of()).build();
        var officer = session("EXAM_OFFICER");
        mvc.perform(post(PATH).session(session("ADMIN")).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post(PATH).session(officer)).andExpect(status().isForbidden());
        verifyNoInteractions(scanner);
        when(scanner.validateAll()).thenReturn(report);

        mvc.perform(post(PATH).session(officer).with(csrf()))
                .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/validation"))
                .andExpect(model().attribute("report", report)).andExpect(model().attribute("repairMode", false))
                .andExpect(model().attribute("scanMessage", containsString("cấu trúc")))
                .andExpect(model().attribute("scanMessage", containsString("khả năng sinh lịch")))
                .andExpect(model().attribute("scanMessage", not(containsString("sẵn sàng xếp lịch"))));
        verify(scanner).validateAll();
    }

    @Test
    void latestStructuralReportRetainsErrorTotalsAndIsVisibleOnlyToStaff() throws Exception {
        ValidationReportDTO report = ValidationReportDTO.builder().isValid(false).totalErrors(2)
                .totalRecordsScanned(12).errorsByEntity(Map.of("ROOM", 2)).errors(List.of()).build();
        mvc.perform(get(PATH).session(session("STUDENT"))).andExpect(status().isForbidden());
        verifyNoInteractions(scanner);
        when(scanner.getLatestValidationReport()).thenReturn(report);
        for (String role : List.of("ADMIN", "EXAM_OFFICER")) {
            mvc.perform(get(PATH).session(session(role))).andExpect(status().isOk())
                    .andExpect(view().name("mvc/catalog/validation")).andExpect(model().attribute("report", report))
                    .andExpect(model().attribute("scanMessage", containsString("2 lỗi")));
        }
        verify(scanner, times(2)).getLatestValidationReport();
        verify(scanner, never()).validateAll();
    }

    @Test
    void subjectLecturerAndStudentImportsReplaceTheOtherMasterDataAliases() throws Exception {
        var admin = session("ADMIN");
        var officer = session("EXAM_OFFICER");
        var subjectFile = xlsx("subjects.xlsx", 2);
        var lecturerFile = xlsx("lecturers.xlsx", 2);
        var studentFile = xlsx("students.xlsx", 2);
        String base = "/mvc/catalog/";
        for (var request : List.of(multipart(base + "subjects/import/preview").file(subjectFile),
                multipart(base + "lecturers/import/preview").file(lecturerFile),
                multipart(base + "students-quick/import/preview").file(studentFile))) {
            mvc.perform(request.session(admin).with(csrf())).andExpect(status().isForbidden());
        }
        verifyNoInteractions(subjects, lecturerExcel, students);

        var ok = ExcelImportResultDTO.builder().totalRows(2).importedRows(2).failedRows(0).build();
        when(subjects.previewSubjectsExcel(any())).thenReturn(clean(2));
        when(lecturerExcel.previewLecturersExcel(any())).thenReturn(clean(2));
        when(students.previewQuickStudentExcel(any())).thenReturn(new StudentScopedPreview(clean(2), 22L, "2026-1"));
        when(subjects.importCampusSubjectsFromExcel(any())).thenReturn(ok);
        when(lecturerExcel.importLecturersFromExcel(any())).thenReturn(ok);
        when(students.importQuickStudentExcel(any(), eq(22L), eq("2026-1"))).thenReturn(2);

        var subjectDraft = staged(officer, "subjects", subjectFile);
        verify(subjects, never()).importCampusSubjectsFromExcel(any());
        mvc.perform(apply("subjects", subjectDraft).session(officer).with(csrf()))
                .andExpect(redirectedUrl(base + "subjects")).andExpect(flash().attribute("notice", containsString("2")));

        var lecturerDraft = staged(officer, "lecturers", lecturerFile);
        verify(lecturerExcel, never()).importLecturersFromExcel(any());
        mvc.perform(apply("lecturers", lecturerDraft).session(officer).with(csrf()))
                .andExpect(redirectedUrl(base + "lecturers")).andExpect(flash().attribute("notice", containsString("2")));

        var studentDraft = staged(officer, "students-quick", studentFile);
        assertThat(studentDraft.scheduleId()).isEqualTo(22L);
        assertThat(studentDraft.semesterId()).isEqualTo("2026-1");
        verify(students, never()).importQuickStudentExcel(any(), any(), any());
        mvc.perform(apply("students-quick", studentDraft).session(officer).with(csrf()))
                .andExpect(redirectedUrl("/mvc/students/import")).andExpect(flash().attribute("notice", containsString("2")));

        var subjectSaved = org.mockito.ArgumentCaptor.forClass(org.springframework.web.multipart.MultipartFile.class);
        var lecturerSaved = org.mockito.ArgumentCaptor.forClass(org.springframework.web.multipart.MultipartFile.class);
        var studentSaved = org.mockito.ArgumentCaptor.forClass(org.springframework.web.multipart.MultipartFile.class);
        verify(subjects).importCampusSubjectsFromExcel(subjectSaved.capture());
        verify(lecturerExcel).importLecturersFromExcel(lecturerSaved.capture());
        verify(students).importQuickStudentExcel(studentSaved.capture(), eq(22L), eq("2026-1"));
        assertThat(subjectSaved.getValue().getBytes()).containsExactly(subjectFile.getBytes());
        assertThat(lecturerSaved.getValue().getBytes()).containsExactly(lecturerFile.getBytes());
        assertThat(studentSaved.getValue().getBytes()).containsExactly(studentFile.getBytes());
    }

    @Test
    void repairScanIsSeparateFromStructuralScanAndRestrictedToStaff() throws Exception {
        var report = DataScanReportDTO.builder().totalErrors(1).roomErrors(1).canConfirmClean(false)
                .issues(List.of()).build();
        mvc.perform(get(REPAIR).session(session("TEACHER"))).andExpect(status().isForbidden());
        verifyNoInteractions(inlineEdit);
        when(inlineEdit.scanMasterData()).thenReturn(report);
        for (String role : List.of("ADMIN", "EXAM_OFFICER")) {
            mvc.perform(get(REPAIR).session(session(role))).andExpect(status().isOk())
                    .andExpect(view().name("mvc/catalog/validation")).andExpect(model().attribute("repairMode", true))
                    .andExpect(model().attribute("repairReport", report));
        }
        verify(inlineEdit, times(2)).scanMasterData();
        verifyNoInteractions(scanner);
    }

    @Test
    void inlineEditRejectsUnauthorizedCsrfAndIdentityWritesButDelegatesValidRepair() throws Exception {
        var officer = session("EXAM_OFFICER");
        mvc.perform(repairField("capacity", "70").session(session("ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(repairField("capacity", "70").session(officer)).andExpect(status().isForbidden());
        mvc.perform(repairField("roomCode", "R009").session(officer).with(csrf()))
                .andExpect(redirectedUrl(REPAIR)).andExpect(flash().attributeExists("problem"));
        verifyNoInteractions(inlineEdit);
        when(inlineEdit.applyInlineEdit(any())).thenReturn(InlineEditResultDTO.builder()
                .valid(true).message("Updated capacity").build());
        mvc.perform(repairField("capacity", "70").session(officer).with(csrf()))
                .andExpect(redirectedUrl(REPAIR)).andExpect(flash().attribute("notice", "Updated capacity"));
        verify(inlineEdit).applyInlineEdit(argThat(edit -> "ROOM".equals(edit.getEntityType())
                && Long.valueOf(8L).equals(edit.getEntityId()) && "capacity".equals(edit.getFieldName())
                && "70".equals(edit.getNewValue())));
    }

    @Test
    void confirmationRequiresOfficerAndShowsFailureThenSuccess() throws Exception {
        var officer = session("EXAM_OFFICER");
        String confirm = PATH + "/confirm-clean";
        mvc.perform(post(confirm).session(session("ADMIN")).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post(confirm).session(officer)).andExpect(status().isForbidden());
        verifyNoInteractions(inlineEdit);
        when(inlineEdit.confirmClean()).thenReturn(
                ConfirmCleanResponseDTO.builder().confirmed(false).message("Remaining errors").build(),
                ConfirmCleanResponseDTO.builder().confirmed(true).totalCheckedRecords(15).message("Clean").build());
        mvc.perform(post(confirm).session(officer).with(csrf()))
                .andExpect(redirectedUrl(REPAIR)).andExpect(flash().attribute("problem", "Remaining errors"));
        mvc.perform(post(confirm).session(officer).with(csrf()))
                .andExpect(redirectedUrl(REPAIR)).andExpect(flash().attribute("notice", "Clean"));
        verify(inlineEdit, times(2)).confirmClean();
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder repairField(
            String field, String value) {
        return post(PATH + "/inline-edit").param("entityType", "ROOM").param("entityId", "8")
                .param("fieldName", field).param("newValue", value);
    }

    private static WorkbookValidation clean(int rows) {
        return new WorkbookValidation(rows, Map.of("code", 0), List.of());
    }

    private WorkbookDraftStore.Page staged(MockHttpSession actor, String module, MockMultipartFile file) throws Exception {
        String base = "/mvc/catalog/" + module + "/import/preview";
        String url = mvc.perform(multipart(base).file(file).session(actor).with(csrf()))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        assertThat(url).startsWith(base + "?token=");
        var result = mvc.perform(get(url).session(actor)).andExpect(status().isOk())
                .andExpect(view().name("mvc/catalog/workbook-preview")).andReturn();
        var draft = (WorkbookDraftStore.Page) result.getModelAndView().getModel().get("draft");
        assertThat(draft.clean()).isTrue();
        return draft;
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder apply(
            String module, WorkbookDraftStore.Page draft) {
        return post("/mvc/catalog/" + module + "/import/apply")
                .param("token", draft.token()).param("version", Long.toString(draft.version()));
    }

    private static MockMultipartFile xlsx(String name, int rows) throws Exception {
        try (var book = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet();
            sheet.createRow(0).createCell(0).setCellValue("Code");
            for (int i = 1; i <= rows; i++) sheet.createRow(i).createCell(0).setCellValue(name + i);
            book.write(out);
            return new MockMultipartFile("file", name, XLSX, out.toByteArray());
        }
    }
}
