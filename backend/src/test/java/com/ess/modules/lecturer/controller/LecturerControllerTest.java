package com.ess.modules.lecturer.controller;

import com.ess.common.dto.PageResponse;
import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.common.dto.ErrorDetail;
import com.ess.common.exception.BusinessException;
import com.ess.common.exception.GlobalExceptionHandler;
import com.ess.common.util.StrictExcelHelper;
import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.lecturer.dto.TeacherPortalSummaryDTO;
import com.ess.modules.lecturer.service.BusyTimeExcelImportService;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.lecturer.service.LecturerService;
import com.ess.modules.lecturer.service.TeacherDutyPortalService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.catalog.BusyTimeExcelMvcController;
import com.ess.mvc.catalog.CatalogMvcAdvice;
import com.ess.mvc.catalog.LecturerCatalogController;
import com.ess.mvc.catalog.LecturerBusyTimeController;
import com.ess.mvc.catalog.WorkbookDraftStore;
import com.ess.mvc.catalog.WorkbookImportMvcController;
import com.ess.modules.room.dto.WorkbookValidation;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.student.service.SubjectService;
import com.ess.modules.student.service.StudentService;
import org.springframework.web.multipart.MultipartFile;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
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

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Native MVC equivalents of the lecturer catalogue and busy-time controller contracts. */
@SpringJUnitConfig(LecturerControllerTest.Config.class)
@WebAppConfiguration
class LecturerControllerTest {
    private static final String BASE = "/mvc/catalog/lecturers";
    private static final String BUSY = BASE + "/3/busy-times";
    private static final ObjectMapper JSON = new ObjectMapper();

    @org.springframework.boot.test.context.TestConfiguration
    @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, LecturerCatalogController.class, LecturerBusyTimeController.class,
            BusyTimeExcelMvcController.class, CatalogMvcAdvice.class, GlobalExceptionHandler.class,
            WorkbookDraftStore.class, WorkbookImportMvcController.class})
    static class Config {
        @Bean AuthService authService() { return mock(AuthService.class); }
        @Bean AuthSessionService authSessionService() { return mock(AuthSessionService.class); }
        @Bean LecturerService lecturerService() { return mock(LecturerService.class); }
        @Bean FacultyService facultyService() { return mock(FacultyService.class); }
        @Bean LecturerExcelImportService excel() { return mock(LecturerExcelImportService.class); }
        @Bean BusyTimeExcelImportService busyExcel() { return mock(BusyTimeExcelImportService.class); }
        @Bean RoomService rooms() { return mock(RoomService.class); }
        @Bean SubjectService subjects() { return mock(SubjectService.class); }
        @Bean StudentService students() { return mock(StudentService.class); }
        @Bean TeacherDutyPortalService dutyPortal() { return mock(TeacherDutyPortalService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
    }

    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired LecturerService lecturerService;
    @Autowired FacultyService faculties;
    @Autowired LecturerExcelImportService excel;
    @Autowired BusyTimeExcelImportService busyExcel;
    @Autowired TeacherDutyPortalService dutyPortal;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(sessions, lecturerService, faculties, excel, busyExcel, dutyPortal);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private MockHttpSession authenticated(String actor, String role) {
        String token = "test-lecturer-access-" + actor;
        when(sessions.authenticateAccess(token)).thenReturn(Optional.of(
                new AuthSessionService.ActivePrincipal(actor, "ROLE_" + role)));
        var session = new MockHttpSession(context.getServletContext());
        session.setAttribute(MvcSessionAuthenticationFilter.class.getName() + ".tokens",
                TokenDTO.builder().accessToken(token).refreshToken("test-refresh").build());
        return session;
    }

    private MockHttpSession officer() { return authenticated("OFFICER", "EXAM_OFFICER"); }

    private MockHttpServletRequestBuilder form(String path, String code, String email, String quota, String department) {
        var request = post(path).session(officer()).with(csrf())
                .param("teacherCode", code).param("fullName", "Nguyen Van A")
                .param("email", email).param("phone", "0901234567").param("facultyId", "1");
        if (quota != null) request.param("maxDutySlots", quota);
        if (department != null) request.param("departmentId", department);
        return request;
    }

    private MockHttpServletRequestBuilder busy(String path, MockHttpSession session, String slot) {
        var request = post(path).session(session).with(csrf())
                .param("busyDate", "2030-01-15").param("reason", "Hop khoa");
        if (slot != null) request.param("busySlot", slot);
        return request;
    }

    private void teacherFixture() {
        when(lecturerService.getLecturerById(3L)).thenReturn(
                LecturerDTO.builder().id(3L).teacherCode("GV003").build());
    }

    @Test
    void create_Valid_ReturnsPrg() throws Exception {
        when(lecturerService.createLecturer(any(LecturerDTO.class)))
                .thenReturn(LecturerDTO.builder().id(1L).teacherCode("GV100").maxDutySlots(5).build());
        mvc.perform(form(BASE, "GV100", "a@qnu.edu.vn", "5", "10"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(BASE))
                .andExpect(flash().attributeExists("notice"));
        verify(lecturerService).createLecturer(argThat(dto -> "GV100".equals(dto.getTeacherCode())
                && dto.getMaxDutySlots() == 5));
    }

    @Test
    void createAcceptsExactDepartmentStringAndRetainsLegacyNumericDto() throws Exception {
        when(lecturerService.createLecturer(any(LecturerDTO.class))).thenAnswer(call -> call.getArgument(0));
        mvc.perform(form(BASE, "GV100", "a@qnu.edu.vn", "5", "9223372036854775807"))
                .andExpect(redirectedUrl(BASE)).andExpect(flash().attributeExists("notice"));
        var captor = ArgumentCaptor.forClass(LecturerDTO.class);
        verify(lecturerService).createLecturer(captor.capture());
        assertEquals(Long.MAX_VALUE, captor.getValue().getDepartmentId());
        var json = JSON.valueToTree(captor.getValue());
        assertTrue(json.path("departmentId").isNumber());
        assertEquals("9223372036854775807", json.path("departmentIdExact").asText());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "9223372036854775808", "\"1.5\""})
    void createRejectsInvalidDepartmentIds(String id) throws Exception {
        mvc.perform(form(BASE, "GV100", "a@qnu.edu.vn", "5", id))
                .andExpect(status().isBadRequest()).andExpect(model().attributeExists("problem"));
        verify(lecturerService, never()).createLecturer(any());
    }

    @Test
    void createAcceptsNativeNamesAndRetainsTicketDtoAliases() throws Exception {
        when(lecturerService.createLecturer(any(LecturerDTO.class)))
                .thenReturn(LecturerDTO.builder().id(1L).build());
        mvc.perform(form(BASE, "GV200", "b@qnu.edu.vn", "7", null))
                .andExpect(redirectedUrl(BASE));
        var captor = ArgumentCaptor.forClass(LecturerDTO.class);
        verify(lecturerService).createLecturer(captor.capture());
        assertEquals("GV200", captor.getValue().getTeacherCode());
        assertEquals(7, captor.getValue().getMaxDutySlots());
        var aliases = JSON.readValue("""
                {"lecturerCode":"GV200","fullName":"B","email":"b@qnu.edu.vn","maxSlots":7}
                """, LecturerDTO.class);
        assertEquals("GV200", aliases.getTeacherCode());
        assertEquals(7, aliases.getMaxDutySlots());
    }

    @Test
    void create_NonPositiveQuota_Returns400() throws Exception {
        for (String slots : new String[]{"0", "-1", "-50"}) {
            mvc.perform(form(BASE, "GV100", "a@qnu.edu.vn", slots, "10"))
                    .andExpect(status().isBadRequest())
                    .andExpect(model().attributeHasFieldErrors("form", "maxDutySlots"));
        }
        verify(lecturerService, never()).createLecturer(any());
    }

    @Test
    void create_MissingQuota_Returns400() throws Exception {
        mvc.perform(form(BASE, "GV100", "a@qnu.edu.vn", null, "10"))
                .andExpect(status().isBadRequest())
                .andExpect(model().attributeHasFieldErrors("form", "maxDutySlots"));
        verify(lecturerService, never()).createLecturer(any());
    }

    @Test
    void create_InvalidEmail_Returns400() throws Exception {
        for (String email : new String[]{"a@gmail.com", "a@qnu.edu", "a@qnu.edu.vn.fake.com", "a@@qnu.edu.vn", "abc", ""}) {
            mvc.perform(form(BASE, "GV100", email, "5", "10"))
                    .andExpect(status().isBadRequest())
                    .andExpect(model().attributeHasFieldErrors("form", "email"));
        }
        verify(lecturerService, never()).createLecturer(any());
    }

    @Test
    void create_QuotaWrongType_Returns400() throws Exception {
        mvc.perform(form(BASE, "GV100", "a@qnu.edu.vn", "abc", "10"))
                .andExpect(status().isBadRequest())
                .andExpect(model().attributeHasFieldErrors("form", "maxDutySlots"));
        verify(lecturerService, never()).createLecturer(any());
    }

    @Test
    void update_Invalid_Returns400() throws Exception {
        mvc.perform(form(BASE + "/1", "GV100", "a@qnu.edu.vn", "0", "10"))
                .andExpect(status().isBadRequest()).andExpect(model().attributeHasFieldErrors("form", "maxDutySlots"));
        mvc.perform(form(BASE + "/1", "GV100", "a@gmail.com", "5", "10"))
                .andExpect(status().isBadRequest()).andExpect(model().attributeHasFieldErrors("form", "email"));
        verify(lecturerService, never()).updateLecturer(any(), any());
    }

    @Test
    void update_Valid_ReturnsPrg() throws Exception {
        when(lecturerService.updateLecturer(eq(1L), any(LecturerDTO.class)))
                .thenReturn(LecturerDTO.builder().id(1L).maxDutySlots(9).build());
        mvc.perform(form(BASE + "/1", "GV100", "a@qnu.edu.vn", "9", "10").param("active", "true"))
                .andExpect(redirectedUrl(BASE)).andExpect(flash().attributeExists("notice"));
        verify(lecturerService).updateLecturer(eq(1L), argThat(dto -> dto.getMaxDutySlots() == 9));
    }

    @Test
    void create_ServiceBusinessError_Returns400() throws Exception {
        when(lecturerService.createLecturer(any(LecturerDTO.class)))
                .thenThrow(new BusinessException("Mã giảng viên 'GV100' đã tồn tại"));
        mvc.perform(form(BASE, "GV100", "a@qnu.edu.vn", "5", "10"))
                .andExpect(status().isBadRequest())
                .andExpect(model().attribute("problem", "Mã giảng viên 'GV100' đã tồn tại"));
    }

    @Test
    void list_PassesFiltersAndPaging() throws Exception {
        PageResponse<LecturerDTO> page = PageResponse.<LecturerDTO>builder()
                .items(List.of()).page(0).size(20).totalElements(0).totalPages(0).build();
        when(lecturerService.searchLecturers(1L, 10L, true, "an", 0, 20)).thenReturn(page);
        mvc.perform(get(BASE).session(officer()).param("facultyId", "1").param("departmentId", "10")
                        .param("active", "true").param("keyword", "an").param("page", "0"))
                .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/lecturers"))
                .andExpect(model().attribute("rows", page))
                .andExpect(model().attribute("rows", hasProperty("size", is(20))));
        verify(lecturerService).searchLecturers(1L, 10L, true, "an", 0, 20);
    }

    @Test
    void list_WithoutPagingUsesDefaultAndPreservesActiveDtoKey() throws Exception {
        var item = LecturerDTO.builder().id(1L).teacherCode("GV001").isActive(true).build();
        var page = PageResponse.<LecturerDTO>builder().items(List.of(item)).page(0).size(20)
                .totalElements(1).totalPages(1).build();
        when(lecturerService.searchLecturers(1L, null, null, null, 0, 20)).thenReturn(page);
        mvc.perform(get(BASE).session(officer()).param("facultyId", "1"))
                .andExpect(status().isOk()).andExpect(model().attribute("rows", page))
                .andExpect(model().attribute("rows", hasProperty("items", hasSize(1))));
        assertEquals("GV001", page.getItems().getFirst().getTeacherCode());
        assertTrue(page.getItems().getFirst().isActive());
        var json = JSON.valueToTree(page.getItems());
        assertEquals(1, json.size());
        assertEquals("GV001", json.get(0).path("teacherCode").asText());
        assertTrue(json.get(0).path("isActive").asBoolean());
    }

    @Test
    void update_PreservesNativeActiveAndDtoAliases() throws Exception {
        when(lecturerService.updateLecturer(eq(1L), any(LecturerDTO.class)))
                .thenReturn(LecturerDTO.builder().id(1L).isActive(true).build());
        mvc.perform(form(BASE + "/1", "GV001", "a@qnu.edu.vn", "5", null).param("active", "true"))
                .andExpect(redirectedUrl(BASE));
        mvc.perform(form(BASE + "/1", "GV001", "a@qnu.edu.vn", "5", null).param("_active", "on").param("active", "true"))
                .andExpect(redirectedUrl(BASE));
        var captor = ArgumentCaptor.forClass(LecturerDTO.class);
        verify(lecturerService, times(2)).updateLecturer(eq(1L), captor.capture());
        assertTrue(captor.getAllValues().get(0).isActive());
        assertTrue(captor.getAllValues().get(1).isActive());
        assertTrue(JSON.readValue("{\"isActive\":true}", LecturerDTO.class).isActive());
        assertTrue(JSON.readValue("{\"active\":true}", LecturerDTO.class).isActive());
    }

    @Test
    void list_BadPageParam_Returns400() throws Exception {
        mvc.perform(get(BASE).session(officer()).param("page", "abc"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(lecturerService);
    }

    @Test
    void delete_DeactivatesLecturer() throws Exception {
        mvc.perform(post(BASE + "/5/deactivate").session(officer()).with(csrf()))
                .andExpect(redirectedUrl(BASE)).andExpect(flash().attributeExists("notice"));
        verify(lecturerService).deactivateLecturer(5L);
    }

    @Test
    void registerBusyTime_ForLecturer_UsesPathAndPrg() throws Exception {
        teacherFixture();
        when(lecturerService.registerBusyTime(any(BusyTimeDTO.class)))
                .thenReturn(BusyTimeDTO.builder().id(7L).teacherId(3L).busySlot(2).build());
        mvc.perform(busy(BUSY, officer(), "2").param("teacherId", "999"))
                .andExpect(redirectedUrl(BUSY)).andExpect(flash().attributeExists("notice"));
        var captor = ArgumentCaptor.forClass(BusyTimeDTO.class);
        verify(lecturerService).registerBusyTime(captor.capture());
        assertEquals(3L, captor.getValue().getTeacherId());
        assertEquals(2, captor.getValue().getBusySlot());
        assertEquals(LocalDate.of(2030, 1, 15), captor.getValue().getBusyDate());
    }

    @Test
    void registerBusyTime_SelfNavigationAndSubmit() throws Exception {
        teacherFixture();
        when(dutyPortal.getMySummary("GV003")).thenReturn(TeacherPortalSummaryDTO.builder().teacherId(3L).build());
        var teacher = authenticated("GV003", "TEACHER");
        mvc.perform(get(BASE + "/my-busy-times").session(teacher)).andExpect(redirectedUrl(BUSY));
        when(lecturerService.registerBusyTime(any(BusyTimeDTO.class)))
                .thenReturn(BusyTimeDTO.builder().id(8L).build());
        mvc.perform(busy(BUSY, teacher, "1")).andExpect(redirectedUrl(BUSY));
        verify(lecturerService).registerBusyTime(argThat(dto -> dto.getTeacherId() == 3L && dto.getBusySlot() == 1));
    }

    @Test
    void registerBusyTime_Duplicate_Returns400() throws Exception {
        teacherFixture();
        when(lecturerService.registerBusyTime(any(BusyTimeDTO.class)))
                .thenThrow(new BusinessException("Giảng viên đã đăng ký ca bận này"));
        mvc.perform(busy(BUSY, officer(), "2"))
                .andExpect(status().isBadRequest())
                .andExpect(model().attribute("problem", "Giảng viên đã đăng ký ca bận này"));
    }

    @Test
    void getBusyTimes_Returns200() throws Exception {
        teacherFixture();
        var rows = List.of(BusyTimeDTO.builder().id(1L).teacherId(3L).busySlot(1).build(),
                BusyTimeDTO.builder().id(2L).teacherId(3L).busySlot(4).build());
        when(lecturerService.getBusyTimes(3L)).thenReturn(rows);
        mvc.perform(get(BUSY).session(officer())).andExpect(status().isOk())
                .andExpect(model().attribute("busyRows", rows))
                .andExpect(model().attribute("busyRows", hasSize(2)));
        assertEquals(4, rows.get(1).getBusySlot());
    }

    @Test
    void deleteBusyTime_UsesScopedPrg() throws Exception {
        teacherFixture();
        mvc.perform(post(BUSY + "/9/delete").session(officer()).with(csrf()))
                .andExpect(redirectedUrl(BUSY)).andExpect(flash().attributeExists("notice"));
        verify(lecturerService).deleteBusyTime(3L, 9L);
    }

    @Test
    void nativeCatalogRequiresSessionRoleAndCsrf() throws Exception {
        mvc.perform(get(BASE)).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/mvc/login"));
        mvc.perform(get(BASE).session(authenticated("SV001", "STUDENT"))).andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/3/deactivate").session(authenticated("ADMIN", "ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/3/deactivate").session(officer())).andExpect(status().isForbidden());
        verify(lecturerService, never()).deactivateLecturer(any());
    }

    @Test
    void nativeBusyTimeRejectsOtherTeacherAdminAndMissingCsrf() throws Exception {
        teacherFixture();
        mvc.perform(busy(BUSY, authenticated("GV999", "TEACHER"), "2")).andExpect(status().isForbidden());
        mvc.perform(busy(BUSY, authenticated("ADMIN", "ADMIN"), "2")).andExpect(status().isForbidden());
        mvc.perform(post(BUSY).session(officer()).param("busyDate", "2030-01-15").param("busySlot", "2"))
                .andExpect(status().isForbidden());
        verify(lecturerService, never()).registerBusyTime(any());
        verify(lecturerService, never()).deleteBusyTime(any(), any());
    }

    @Test
    void nativeBusyTimeRejectsMissingSlotAndOverlongReason() throws Exception {
        teacherFixture();
        mvc.perform(busy(BUSY, officer(), null)).andExpect(status().isBadRequest())
                .andExpect(model().attributeHasFieldErrors("busyForm", "busySlot"));
        mvc.perform(post(BUSY).session(officer()).with(csrf()).param("busyDate", "2030-01-15")
                        .param("busySlot", "2").param("reason", "a".repeat(256)))
                .andExpect(status().isBadRequest()).andExpect(model().attributeHasFieldErrors("busyForm", "reason"));
        verify(lecturerService, never()).registerBusyTime(any());
    }

    @Test
    void adminAndOfficerCanReadDetailButOnlyOfficerCanEdit() throws Exception {
        var row = LecturerDTO.builder().id(3L).teacherCode("GV003").fullName("Giảng viên mẫu")
                .email("gv003@qnu.edu.vn").phone("0901234567").facultyId(1L)
                .departmentId(10L).maxDutySlots(8).isActive(true).build();
        when(lecturerService.getLecturerById(3L)).thenReturn(row);
        when(faculties.getFaculties()).thenReturn(List.of(com.ess.modules.lecturer.dto.FacultyDTO.builder()
                .id(1L).name("CNTT").build()));
        var admin = authenticated("ADMIN", "ADMIN");
        for (var session : List.of(admin, officer())) {
            mvc.perform(get(BASE + "/3").session(session)).andExpect(status().isOk())
                    .andExpect(view().name("mvc/catalog/lecturer-form"))
                    .andExpect(model().attribute("form", row))
                    .andExpect(model().attribute("readOnly", true))
                    .andExpect(model().attribute("facultyLabel", "CNTT"));
        }
        mvc.perform(get(BASE + "/3/edit").session(admin)).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/3").session(authenticated("GV003", "TEACHER"))).andExpect(status().isForbidden());
    }

    @Test
    void busyWorkbookTemplateIsOfficerOnly() throws Exception {
        var template = StrictExcelHelper.buildTemplateBytes("LichBan",
                List.of("Mã GV", "Ngày bận", "Ca", "Lý do"), List.of("GV101", "2030-01-15", "2", ""));
        when(busyExcel.generateTemplate()).thenReturn(template);
        String path = "/mvc/catalog/busy-times/template";
        mvc.perform(get(path).session(officer())).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition", containsString("lich_ban_mau.xlsx")))
                .andExpect(content().bytes(template));
        mvc.perform(get(path).session(authenticated("GV101", "TEACHER"))).andExpect(status().isForbidden());
        mvc.perform(get(path).session(authenticated("ADMIN", "ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(get(path).session(authenticated("SV001", "STUDENT"))).andExpect(status().isForbidden());
        verify(busyExcel, times(1)).generateTemplate();
    }

    @Test
    void nativeReadEditQuotaAndImportTemplates() throws Exception {
        teacherFixture();
        mvc.perform(get(BASE + "/3/edit").session(officer()))
                .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/lecturer-form"))
                .andExpect(model().attribute("id", 3L));
        mvc.perform(post(BASE + "/3/quota").session(officer()).with(csrf()).param("quota", "8"))
                .andExpect(redirectedUrl(BASE)).andExpect(flash().attributeExists("notice"));
        verify(lecturerService).configureDutyQuota(3L, 8);
        byte[] legacy = StrictExcelHelper.buildTemplateBytes("GiangVien", LecturerExcelImportService.REQUIRED_HEADERS,
                List.of("GV101", "GV mẫu", "CNTT", "a@qnu.edu.vn", "", "8"));
        when(excel.generateTemplate()).thenReturn(legacy);
        for (boolean extended : new boolean[]{false, true}) {
            byte[] bytes = mvc.perform(get(BASE + "/template").session(authenticated("ADMIN", "ADMIN"))
                            .param("includeDepartment", Boolean.toString(extended)))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .andReturn().getResponse().getContentAsByteArray();
            try (var book = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                var header = book.getSheetAt(0).getRow(0);
                assertEquals(extended ? 7 : 6, header.getLastCellNum());
                if (extended) assertEquals(LecturerExcelImportService.COL_DEPARTMENT_ID, header.getCell(6).getStringCellValue());
            }
        }
        var invalidBytes = StrictExcelHelper.buildTemplateBytes("GiangVien", LecturerExcelImportService.REQUIRED_HEADERS,
                List.of("GV101", "GV mẫu", "CNTT", "a@qnu.edu.vn", "", "0"));
        var file = new MockMultipartFile("file", "lecturers.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", invalidBytes);
        String preview = BASE + "/import/preview";
        mvc.perform(multipart(preview).file(file).session(authenticated("ADMIN", "ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(multipart(preview).file(file).session(authenticated("GV101", "TEACHER")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(multipart(preview).file(file).session(officer())).andExpect(status().isForbidden());
        verify(excel, never()).previewLecturersExcel(any());
        verify(excel, never()).importLecturersFromExcel(any());

        // Real shared draft store reads the original bytes and edits only the selected erroneous cell.
        when(excel.previewLecturersExcel(any())).thenAnswer(call -> {
            MultipartFile staged = call.getArgument(0);
            try (var book = WorkbookFactory.create(staged.getInputStream())) {
                var row = book.getSheetAt(0).getRow(1);
                String quota = new org.apache.poi.ss.usermodel.DataFormatter().formatCellValue(row.getCell(5));
                Map<String, Integer> fields = Map.of("teacherCode", 0, "fullName", 1, "facultyId", 2,
                        "email", 3, "phone", 4, "maxDutySlots", 5);
                var errors = "8".equals(quota) ? List.<ErrorDetail>of() : List.of(ErrorDetail.builder()
                        .row(2).field("maxDutySlots").rejectedValue(quota).reason("Định mức không hợp lệ").build());
                return WorkbookValidation.from(1, fields, errors);
            }
        });
        var session = officer();
        String redirect = mvc.perform(multipart(preview).file(file).session(session).with(csrf()))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        assertNotNull(redirect);
        String token = org.springframework.web.util.UriComponentsBuilder.fromUriString(redirect)
                .build().getQueryParams().getFirst("token");
        assertNotNull(token);
        var draft = (WorkbookDraftStore.Page) mvc.perform(get(preview).session(session).param("token", token))
                .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/workbook-preview"))
                .andReturn().getModelAndView().getModel().get("draft");
        assertFalse(draft.clean());
        assertEquals(1, draft.failedRows());
        assertEquals(1, draft.totalRows());

        mvc.perform(post(BASE + "/import/apply").session(session).with(csrf())
                        .param("token", token).param("version", Long.toString(draft.version())))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("problem"));
        verify(excel, never()).importLecturersFromExcel(any());

        mvc.perform(post(BASE + "/import/edit").session(session).with(csrf())
                        .param("token", token).param("version", Long.toString(draft.version()))
                        .param("row", "2").param("field", "maxDutySlots").param("value", "8"))
                .andExpect(status().is3xxRedirection());
        var corrected = (WorkbookDraftStore.Page) mvc.perform(get(preview).session(session).param("token", token))
                .andExpect(status().isOk()).andReturn().getModelAndView().getModel().get("draft");
        assertTrue(corrected.clean());
        assertEquals(0, corrected.failedRows());
        assertTrue(corrected.version() > draft.version());
        verify(excel, never()).importLecturersFromExcel(any());

        when(excel.importLecturersFromExcel(any())).thenAnswer(call -> {
            MultipartFile staged = call.getArgument(0);
            try (var book = WorkbookFactory.create(staged.getInputStream())) {
                var row = book.getSheetAt(0).getRow(1);
                assertEquals("GV101", row.getCell(0).getStringCellValue());
                assertEquals("a@qnu.edu.vn", row.getCell(3).getStringCellValue());
                assertEquals("8", row.getCell(5).getStringCellValue());
            }
            return ExcelImportResultDTO.builder().totalRows(1).importedRows(1).failedRows(0).errors(List.of()).build();
        });
        mvc.perform(post(BASE + "/import/apply").session(session).with(csrf())
                        .param("token", token).param("version", Long.toString(corrected.version())))
                .andExpect(redirectedUrl(BASE)).andExpect(flash().attribute("notice", "Đã nhập 1 dòng từ Excel."));
        verify(excel, times(1)).importLecturersFromExcel(any());
        mvc.perform(post(BASE + "/import/apply").session(session).with(csrf())
                        .param("token", token).param("version", Long.toString(corrected.version())))
                .andExpect(status().isNotFound());
        verify(excel, times(1)).importLecturersFromExcel(any());
    }
    @Test
    void multipleBusySlotsUseAuthorizedTeacherAndBindOnlyAllowedFields() throws Exception {
        when(lecturerService.getLecturerById(3L))
                .thenReturn(LecturerDTO.builder().id(3L).teacherCode("GV003").build());
        mvc.perform(post(BUSY).session(officer()).with(csrf())
                        .param("busyDate", "2030-01-15").param("busySlots", "1", "3")
                        .param("reason", "QA").param("teacherId", "999")
                        .param("createdAt", "2000-01-01T00:00:00"))
                .andExpect(redirectedUrl(BUSY));
        verify(lecturerService).registerBusyTimes(3L, java.time.LocalDate.of(2030, 1, 15), List.of(1, 3), "QA");
        verify(lecturerService, never()).registerBusyTime(any());
    }

    @Test
    void multipleBusySlotsRejectMixedFieldsInvalidSlotAndMissingCsrf() throws Exception {
        when(lecturerService.getLecturerById(3L))
                .thenReturn(LecturerDTO.builder().id(3L).teacherCode("GV003").build());
        mvc.perform(post(BUSY).session(officer()).with(csrf())
                        .param("busyDate", "2030-01-15").param("busySlot", "2").param("busySlots", "1", "3"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BUSY).session(officer()).with(csrf())
                        .param("busyDate", "2030-01-15").param("busySlots", "1", "5"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BUSY).session(officer())
                        .param("busyDate", "2030-01-15").param("busySlots", "1", "3"))
                .andExpect(status().isForbidden());
        verify(lecturerService, never()).registerBusyTimes(any(), any(), any(), any());
        verify(lecturerService, never()).registerBusyTime(any());
    }

}
