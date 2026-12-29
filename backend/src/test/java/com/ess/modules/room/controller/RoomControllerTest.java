package com.ess.modules.room.controller;

import com.ess.common.dto.PageResponse;
import com.ess.common.enums.RoomType;
import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.room.dto.RoomDTO;
import com.ess.modules.room.dto.WorkbookValidation;
import com.ess.mvc.catalog.WorkbookDraftStore;
import com.ess.mvc.catalog.WorkbookImportMvcController;
import com.ess.modules.student.service.SubjectService;
import com.ess.modules.student.service.StudentService;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.lecturer.service.BusyTimeExcelImportService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import com.ess.modules.room.service.RoomService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.catalog.CatalogMvcAdvice;
import com.ess.mvc.catalog.RoomCatalogController;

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

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(RoomControllerTest.Config.class)
@WebAppConfiguration
class RoomControllerTest {
    @TestConfiguration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, CatalogMvcAdvice.class, RoomCatalogController.class, WorkbookImportMvcController.class, WorkbookDraftStore.class})
    static class Config {
        @Bean AuthService authService() { return mock(AuthService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
        @Bean RoomService rooms() { return mock(RoomService.class); }
        @Bean SubjectService subjects() { return mock(SubjectService.class); }
        @Bean StudentService students() { return mock(StudentService.class); }
        @Bean LecturerExcelImportService lecturerExcel() { return mock(LecturerExcelImportService.class); }
        @Bean BusyTimeExcelImportService busyExcel() { return mock(BusyTimeExcelImportService.class); }
    }

    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired RoomService rooms;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        reset(sessions, rooms);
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

    private static final String PATH = "/mvc/catalog/rooms";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @Test
    void actualMvcChainEnforcesExamOfficerWritesAndStaffReadsAcrossAllRoomRoutes() throws Exception {
        var report = PageResponse.<RoomDTO>builder().items(List.of()).page(2).size(20).build();
        var row = RoomDTO.builder().id(11L).roomCode("A101").roomType(RoomType.STANDARD)
                .capacity(55).building("A").floor(2).isActive(true).build();
        byte[] workbook = {1, 2, 3};
        var file = roomWorkbook(3);
        // Request shape stays valid; the actual MVC security chain rejects the wrong role or missing CSRF.
        for (String role : List.of("STUDENT", "TEACHER")) {
            var actor = session(role);
            for (String route : List.of(PATH, PATH + "/11", PATH + "/new", PATH + "/11/edit", PATH + "/export")) {
                mvc.perform(get(route).session(actor)).andExpect(status().isForbidden());
            }
            assertWritesDenied(actor, file, true);
        }
        var admin = session("ADMIN");
        assertWritesDenied(admin, file, true);
        mvc.perform(get(PATH + "/new").session(admin)).andExpect(status().isForbidden());
        mvc.perform(get(PATH + "/11/edit").session(admin)).andExpect(status().isForbidden());
        mvc.perform(get(PATH)).andExpect(redirectedUrlPattern("**/mvc/login"));
        verifyNoInteractions(rooms);

        var officer = session("EXAM_OFFICER");
        assertWritesDenied(officer, file, false);
        verifyNoInteractions(rooms);

        when(rooms.searchRooms("A", RoomType.STANDARD, 2, 20)).thenReturn(report);
        when(rooms.getRoomById(11L)).thenReturn(row);
        when(rooms.exportRoomsExcel("A", RoomType.STANDARD)).thenReturn(workbook);
        when(rooms.previewRoomsExcel(any())).thenReturn(new WorkbookValidation(3, Map.of("roomCode", 0, "capacity", 1), List.of()));
        when(rooms.importRoomsExcel(any())).thenReturn(3);

        for (var actor : List.of(officer, admin)) {
            mvc.perform(get(PATH).session(actor).param("building", "A").param("roomType", "STANDARD").param("page", "2"))
                    .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/rooms"))
                    .andExpect(model().attribute("rows", report));
            mvc.perform(get(PATH + "/11").session(actor))
                    .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/room-form"))
                    .andExpect(model().attribute("form", row)).andExpect(model().attribute("readOnly", true));
            mvc.perform(get(PATH + "/export").session(actor).param("building", "A").param("roomType", "STANDARD"))
                    .andExpect(status().isOk()).andExpect(header().string("Content-Type", XLSX))
                    .andExpect(header().string("Content-Disposition", "attachment; filename=\"danh_sach_phong_thi.xlsx\""))
                    .andExpect(content().bytes(workbook));
        }
        mvc.perform(get(PATH + "/new").session(officer))
                .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/room-form"))
                .andExpect(model().attribute("formRoomTypes",
                        List.of(RoomType.LAB, RoomType.STANDARD, RoomType.COMPUTER_ROOM)));
        mvc.perform(get(PATH + "/11/edit").session(officer))
                .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/room-form"))
                .andExpect(model().attribute("form", row)).andExpect(model().attribute("readOnly", false));
        mvc.perform(roomForm(PATH, "A101").session(officer).with(csrf()))
                .andExpect(redirectedUrl(PATH)).andExpect(flash().attributeExists("notice"));
        mvc.perform(roomForm(PATH + "/11", "A101").session(officer).with(csrf()))
                .andExpect(redirectedUrl(PATH)).andExpect(flash().attributeExists("notice"));
        mvc.perform(post(PATH + "/11/delete").session(officer).with(csrf()))
                .andExpect(redirectedUrl(PATH)).andExpect(flash().attributeExists("notice"));
        var draft = stage(officer, file);
        assertThat(draft.clean()).isTrue();
        assertThat(draft.totalRows()).isEqualTo(3);
        verify(rooms, never()).importRoomsExcel(any());
        mvc.perform(apply(draft).session(officer))
                .andExpect(status().isForbidden());
        mvc.perform(apply(draft).session(admin).with(csrf()))
                .andExpect(status().isForbidden());
        verify(rooms, never()).importRoomsExcel(any());
        mvc.perform(apply(draft).session(officer).with(csrf()))
                .andExpect(redirectedUrl(PATH)).andExpect(flash().attribute("notice", "Đã nhập 3 dòng từ Excel."));

        verify(rooms, times(2)).searchRooms("A", RoomType.STANDARD, 2, 20);
        verify(rooms, times(2)).exportRoomsExcel("A", RoomType.STANDARD);
        verify(rooms).createRoom(argThat(dto -> "A101".equals(dto.getRoomCode()) && dto.getCapacity() == 55));
        verify(rooms).updateRoom(eq(11L), argThat(dto -> "A101".equals(dto.getRoomCode()) && dto.getFloor() == 2));
        verify(rooms).deleteRoom(11L);
        var uploaded = org.mockito.ArgumentCaptor.forClass(org.springframework.web.multipart.MultipartFile.class);
        verify(rooms).importRoomsExcel(uploaded.capture());
        assertThat(uploaded.getValue().getBytes()).containsExactly(file.getBytes());
    }

    @Test
    void invalidRoomFormAndUnapprovedLegacyTypeNeverWrite() throws Exception {
        var officer = session("EXAM_OFFICER");
        mvc.perform(roomForm(PATH, "").session(officer).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(view().name("mvc/catalog/room-form"))
                .andExpect(model().attributeHasFieldErrors("form", "roomCode"));
        mvc.perform(post(PATH).session(officer).with(csrf()).param("roomCode", "LEGACY")
                        .param("capacity", "55").param("roomType", "DRAWING"))
                .andExpect(status().isBadRequest()).andExpect(model().attributeHasFieldErrors("form", "roomType"));
        verifyNoInteractions(rooms);
    }

    @Test
    void invalidWorkbookPreviewShowsSpecificCellAndCannotApply() throws Exception {
        var officer = session("EXAM_OFFICER");
        var file = roomWorkbook(1);
        when(rooms.previewRoomsExcel(any())).thenReturn(new WorkbookValidation(1, Map.of("roomCode", 0, "capacity", 1),
                List.of(new WorkbookValidation.Issue(2, "ROOM", "capacity", "55", "Invalid room capacity"))));
        var draft = stage(officer, file);
        assertThat(draft.clean()).isFalse();
        assertThat(draft.failedRows()).isEqualTo(1);
        assertThat(draft.rows().get(0).row()).isEqualTo(2);
        assertThat(draft.rows().get(0).cells()).anySatisfy(cell -> {
            assertThat(cell.field()).isEqualTo("capacity");
            assertThat(cell.value()).isEqualTo("55");
            assertThat(cell.reasons()).containsExactly("Invalid room capacity");
        });
        mvc.perform(apply(draft).session(officer).with(csrf()))
                .andExpect(redirectedUrl(PATH + "/import/preview?token=" + draft.token() + "&page=0"))
                .andExpect(flash().attributeExists("problem"))
                .andExpect(flash().attributeCount(1));
        verify(rooms, never()).importRoomsExcel(any());
        officer.invalidate();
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

    private static MockMultipartFile roomWorkbook(int count) throws Exception {
        try (var book = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet();
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("Room code");
            header.createCell(1).setCellValue("Capacity");
            for (int i = 1; i <= count; i++) {
                var row = sheet.createRow(i);
                row.createCell(0).setCellValue("R" + i);
                row.createCell(1).setCellValue(55);
            }
            book.write(out);
            return new MockMultipartFile("file", "rooms.xlsx", XLSX, out.toByteArray());
        }
    }

    private void assertWritesDenied(MockHttpSession actor, MockMultipartFile file, boolean includeCsrf) throws Exception {
        for (var request : List.of(roomForm(PATH, "A101"), roomForm(PATH + "/11", "A101"),
                post(PATH + "/11/delete"), multipart(PATH + "/import/preview").file(file))) {
            request.session(actor);
            if (includeCsrf) request.with(csrf());
            mvc.perform(request).andExpect(status().isForbidden());
        }
    }

    private static MockHttpServletRequestBuilder roomForm(String path, String code) {
        return post(path).param("roomCode", code).param("capacity", "55").param("roomType", "STANDARD")
                .param("building", "A").param("floor", "2").param("isActive", "true");
    }
}
