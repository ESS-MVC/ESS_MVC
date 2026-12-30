package com.ess.mvc.catalog;

import com.ess.common.exception.BusinessException;
import com.ess.common.enums.RoomType;
import com.ess.modules.room.dto.RoomDTO;
import com.ess.modules.room.service.RoomService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.ui.Model;
import static org.mockito.Mockito.*;
import java.util.List;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.student.dto.SubjectDTO;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.*;

class CatalogFormsTest {
    @Test
    void catalogNavigationRendersFacultyLinkOnlyForStaff() throws Exception {
        var resolver = new org.thymeleaf.templateresolver.ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(org.thymeleaf.templatemode.TemplateMode.HTML);
        var engine = new org.thymeleaf.spring6.SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        var servlet = new org.springframework.mock.web.MockServletContext();
        var application = org.thymeleaf.web.servlet.JakartaServletWebApplication.buildApplication(servlet);
        var advice = new CatalogMvcAdvice();
        for (String role : List.of("ADMIN", "EXAM_OFFICER", "TEACHER", "STUDENT")) {
            var principal = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    "test-user", "", List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role)));
            var request = new org.springframework.mock.web.MockHttpServletRequest(servlet);
            var response = new org.springframework.mock.web.MockHttpServletResponse();
            var context = new org.thymeleaf.context.WebContext(application.buildExchange(request, response));
            context.setVariable("staff", advice.staff(principal));
            context.setVariable("teacher", advice.teacher(principal));
            String html = engine.process("mvc/catalog/fragments", java.util.Set.of("nav"), context);
            assertEquals(List.of("ADMIN", "EXAM_OFFICER").contains(role),
                    html.contains("href=\"/mvc/catalog/faculties\""), role);
            assertEquals(role.equals("TEACHER"),
                    html.contains("href=\"/mvc/catalog/lecturers/my-busy-times\""), role);
        }
    }

    @Test
    void roomKeywordKeepsFiltersAndDelegatesPaging() {
        var service = mock(RoomService.class);
        var model = new ExtendedModelMap();
        assertEquals("mvc/catalog/rooms", new RoomCatalogController(service)
                .list("A", RoomType.STANDARD, " R%_ ", 2, model));
        verify(service).searchRooms("A", RoomType.STANDARD, "R%_", 2, CatalogUi.PAGE_SIZE);
        assertEquals("R%_", model.get("keyword"));
        assertEquals("A", model.get("building"));
        assertEquals(RoomType.STANDARD, model.get("roomType"));
    }

    @Test
    void subjectKeywordKeepsFiltersAndDelegatesPaging() {
        var service = mock(com.ess.modules.student.service.SubjectService.class);
        var faculties = mock(com.ess.modules.lecturer.service.FacultyService.class);
        var model = new ExtendedModelMap();
        assertEquals("mvc/catalog/subjects", new SubjectCatalogController(service, faculties)
                .list("CNTT", "ESSAY", "  Đồ án  ", 1, model));
        verify(service).searchSubjectsPaged("CNTT", "ESSAY", "Đồ án", 1, CatalogUi.PAGE_SIZE);
        assertEquals("Đồ án", model.get("keyword"));
        assertEquals("CNTT", model.get("faculty"));
        assertEquals("ESSAY", model.get("examFormat"));
    }

    @Test
    void staffCanReadRoomDetailWithoutInvokingMutation() throws Exception {
        var service = mock(RoomService.class);
        var dto = RoomDTO.builder().id(4L).roomCode("R04").roomType(RoomType.AUDITORIUM).capacity(30).build();
        when(service.getRoomById(4L)).thenReturn(dto);
        var model = new ExtendedModelMap();
        assertEquals("mvc/catalog/room-form", new RoomCatalogController(service).detail(4L, model));
        assertSame(dto, model.get("form"));
        assertEquals(true, model.get("readOnly"));
        verify(service).getRoomById(4L); verifyNoMoreInteractions(service);
        assertEquals("hasAnyRole('ADMIN','EXAM_OFFICER')", RoomCatalogController.class
                .getMethod("detail", Long.class, Model.class).getAnnotation(PreAuthorize.class).value());
        assertEquals("hasRole('EXAM_OFFICER')", RoomCatalogController.class
                .getMethod("editForm", Long.class, Model.class).getAnnotation(PreAuthorize.class).value());
    }
    @Test
    void campusRoomCreationUsesExactlyThreeTypesAndLegacyRemainsEditable() {
        assertEquals(List.of(RoomType.LAB, RoomType.STANDARD, RoomType.COMPUTER_ROOM),
                RoomCatalogController.formTypes(false));
        assertTrue(RoomCatalogController.formTypes(true).containsAll(List.of(RoomType.values())));
    }

    @Test
    void campusSubjectRequiresLabForPracticalAndOralAndKeepsLegacyEditOptions() {
        for (String format : List.of("COMPUTER_PRACTICE", "ORAL")) {
            assertTrue(SubjectCatalogController.validNewRoomRequirement(format, "LAB"));
            assertFalse(SubjectCatalogController.validNewRoomRequirement(format, "COMPUTER_ROOM"));
            assertFalse(SubjectCatalogController.validNewRoomRequirement(format, "NONE"));
        }
        for (String alias : List.of("oral", " oral ", "Vấn đáp", "computer_practice", "Thực hành máy tính")) {
            assertTrue(SubjectCatalogController.validNewRoomRequirement(alias, "LAB"));
            assertFalse(SubjectCatalogController.validNewRoomRequirement(alias, "COMPUTER_ROOM"));
            assertFalse(SubjectCatalogController.validNewRoomRequirement(alias, "NONE"));
        }
        assertFalse(SubjectCatalogController.validNewRoomRequirement("unknown", "LAB"));
        assertFalse(SubjectCatalogController.validNewRoomRequirement(null, "LAB"));
        assertFalse(SubjectCatalogController.validNewRoomRequirement("THEORY", "NONE"));
        assertTrue(SubjectCatalogController.validNewRoomRequirement("MULTIPLE_CHOICE", "NONE"));
        assertTrue(SubjectCatalogController.validNewRoomRequirement("ESSAY", "NONE"));
        assertFalse(SubjectCatalogController.validNewRoomRequirement("ESSAY", "DRAWING"));
        assertFalse(SubjectCatalogController.validNewRoomRequirement("ESSAY", null));
        assertEquals(List.of("NONE", "LAB", "COMPUTER_ROOM"), SubjectCatalogController.formRoomRequirements(false));
        assertTrue(SubjectCatalogController.formRoomRequirements(true).containsAll(List.of("DRAWING", "SPECIAL_ROOM")));
    }

    @Test
    void departmentInputRetainsFullBigintPrecision() {
        assertEquals(9_007_199_254_740_993L, CatalogUi.optionalId("9007199254740993"));
        assertEquals(Long.MAX_VALUE, CatalogUi.optionalId(Long.toString(Long.MAX_VALUE)));
        assertNull(CatalogUi.optionalId(" "));
        assertThrows(BusinessException.class, () -> CatalogUi.optionalId("0"));
        assertThrows(BusinessException.class, () -> CatalogUi.optionalId("-15"));
        assertThrows(BusinessException.class, () -> CatalogUi.optionalId("12.5"));
        assertThrows(BusinessException.class, () -> CatalogUi.optionalId("9223372036854775808"));
    }

    @Test
    void subjectDepartmentKeepSetAndClearAreDistinct() {
        SubjectDTO dto = new SubjectDTO();
        SubjectCatalogController.applyDepartment(dto, false, "KEEP", "123");
        assertFalse(dto.isResponsibleDepartmentIdSupplied());
        SubjectCatalogController.applyDepartment(dto, false, "SET", "9007199254740993");
        assertTrue(dto.isResponsibleDepartmentIdSupplied());
        assertEquals(9_007_199_254_740_993L, dto.getResponsibleDepartmentId());
        SubjectCatalogController.applyDepartment(dto, false, "CLEAR", null);
        assertTrue(dto.isResponsibleDepartmentIdSupplied());
        assertNull(dto.getResponsibleDepartmentId());
        assertThrows(BusinessException.class, () -> SubjectCatalogController.applyDepartment(
                new SubjectDTO(), false, "SET", ""));
    }

    @Test
    void lecturerTemplateUsesExistingHeadersAndTextDepartmentCell() throws Exception {
        try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(LecturerCatalogController.extendedTemplate()))) {
            var sheet = workbook.getSheetAt(0);
            var header = sheet.getRow(0);
            int index = LecturerExcelImportService.REQUIRED_HEADERS.size();
            for (int i = 0; i < index; i++) {
                assertEquals(LecturerExcelImportService.REQUIRED_HEADERS.get(i), header.getCell(i).getStringCellValue());
            }
            assertEquals(LecturerExcelImportService.COL_DEPARTMENT_ID, header.getCell(index).getStringCellValue());
            assertEquals(CellType.STRING, sheet.getRow(1).getCell(index).getCellType());
        }
    }
}
