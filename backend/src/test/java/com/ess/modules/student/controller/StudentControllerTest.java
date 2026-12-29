package com.ess.modules.student.controller;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.dto.PageResponse;
import com.ess.common.enums.EnrollmentType;
import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.student.dto.*;
import com.ess.modules.student.service.StudentFlagDetectionService;
import com.ess.modules.student.service.StudentService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.catalog.WorkbookDraftStore;
import com.ess.mvc.catalog.WorkbookImportMvcController;
import com.ess.modules.room.dto.WorkbookValidation;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.student.service.SubjectService;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.lecturer.service.BusyTimeExcelImportService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.util.UriComponentsBuilder;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.people.StudentManagementMvcController;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(StudentControllerTest.Config.class)
@WebAppConfiguration
class StudentControllerTest {
    @Configuration @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, StudentManagementMvcController.class, WorkbookDraftStore.class, WorkbookImportMvcController.class})
    static class Config {
        @Bean AuthService auth() { return mock(AuthService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean StudentService students() { return mock(StudentService.class); }
        @Bean StudentFlagDetectionService flags() { return mock(StudentFlagDetectionService.class); }
        @Bean com.ess.modules.constraint.timeblock.ScheduleTimeBlockService gate() {
            return mock(com.ess.modules.constraint.timeblock.ScheduleTimeBlockService.class);
        }
        @Bean RoomService rooms() { return mock(RoomService.class); }
        @Bean SubjectService subjects() { return mock(SubjectService.class); }
        @Bean LecturerExcelImportService lecturerImports() { return mock(LecturerExcelImportService.class); }
        @Bean BusyTimeExcelImportService busyTimeImports() { return mock(BusyTimeExcelImportService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
        @Bean @Primary Validator studentValidator() { return new LocalValidatorFactoryBean(); }
    }

    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired StudentService studentService;
    @Autowired StudentFlagDetectionService flagDetectionService;
    @Autowired Validator validator;
    MockMvc mvc;

    @BeforeEach void setup() {
        reset(sessions,studentService,flagDetectionService);
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private MockHttpSession session(String user,String role) {
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(
                new AuthSessionService.ActivePrincipal(user,"ROLE_"+role)));
        var s=new MockHttpSession(context.getServletContext());
        s.setAttribute(MvcSessionAuthenticationFilter.class.getName()+".tokens",
                TokenDTO.builder().accessToken("access").refreshToken("refresh").build());
        return s;
    }

    private MockHttpSession officer() { return session("cbkt","EXAM_OFFICER"); }
    private MockHttpSession student() { return session("4651050001","STUDENT"); }
    private static final String FULL="/mvc/catalog/students-full/import";
    private static final String QUICK="/mvc/catalog/students-quick/import";

    private MockMultipartFile workbook(String name) throws Exception {
        try(var book=new XSSFWorkbook(); var out=new ByteArrayOutputStream()) {
            var sheet=book.createSheet("Students");
            sheet.createRow(0).createCell(0).setCellValue("MSSV");
            sheet.createRow(1).createCell(0).setCellValue("4651050001");
            sheet.createRow(2).createCell(0).setCellValue("4651050002");
            book.write(out);
            return new MockMultipartFile("file",name,"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",out.toByteArray());
        }
    }
    private String previewToken(MvcResult result) {
        return UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build().getQueryParams().getFirst("token");
    }
    private WorkbookDraftStore.Page preview(String path,String token,MockHttpSession actor) throws Exception {
        var view=mvc.perform(get(path+"/preview").param("token",token).session(actor))
                .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/workbook-preview")).andReturn();
        return (WorkbookDraftStore.Page)view.getModelAndView().getModel().get("draft");
    }
    @SuppressWarnings("unchecked")
    private List<StudentDTO> detail(MvcResult result) {
        return (List<StudentDTO>)result.getModelAndView().getModel().get("rows");
    }
    @SuppressWarnings("unchecked")
    private Page<StudentDTO> listing(MvcResult result) {
        return (Page<StudentDTO>)result.getModelAndView().getModel().get("rows");
    }
    @SuppressWarnings("unchecked")
    private PageResponse<StudentEnrollmentResponse> cases(MvcResult result) {
        return (PageResponse<StudentEnrollmentResponse>)result.getModelAndView().getModel().get("specialCases");
    }
    private static StudentDTO trustedRow() {
        return StudentDTO.builder().id(1L).source("REGISTRATION").registrationId(1L).enrollmentId(5L)
                .mssv("4651050001").fullName("Võ Thành Đạt").semesterId("2024.1")
                .subjectCode("1050273").scheduleId(4L).sbd("SBD-OLD").seatNumber(8).build();
    }

    @Test
    @DisplayName("[ESS-38] Nhập Excel theo kỳ thành công, phản hồi PRG đúng số dòng")
    void importStudents_WhenValid_ShouldReturnSuccess() throws Exception {
        var receipt=StudentImportResultResponse.builder().totalRows(2).importedRows(2).failedRows(0).errors(List.of()).build();
        when(studentService.previewFullStudentExcel(any(),eq("2024.1")))
                .thenReturn(new WorkbookValidation(2,Map.of("studentCode",0),List.of()));
        when(studentService.importStudentsFromExcel(any(),eq("2024.1"))).thenReturn(receipt);
        var actor=officer();
        String token=previewToken(mvc.perform(multipart(FULL+"/preview").file(workbook("students.xlsx"))
                        .param("semesterId","2024.1").session(actor).with(csrf()))
                .andExpect(status().is3xxRedirection()).andReturn());
        var draft=preview(FULL,token,actor);
        assertThat(draft.totalRows()).isEqualTo(2);
        assertThat(draft.failedRows()).isZero();
        assertThat(draft.clean()).isTrue();
        assertThat(draft.semesterId()).isEqualTo("2024.1");
        verify(studentService,never()).importStudentsFromExcel(any(),any());
        mvc.perform(post(FULL+"/apply").session(actor).with(csrf()).param("token",token).param("version","1"))
                .andExpect(redirectedUrl("/mvc/students/import"))
                .andExpect(flash().attribute("notice","Đã nhập 2 dòng từ Excel."));
        verify(studentService).importStudentsFromExcel(any(),eq("2024.1"));
    }

    @Test
    void importStudents_WhenHasErrors_ShouldShowRedCellAndBlockApply() throws Exception {
        var error=ErrorDetail.builder().row(2).field("studentCode").rejectedValue("123")
                .reason("Mã sinh viên không hợp lệ").build();
        when(studentService.previewFullStudentExcel(any(),eq("2024.1")))
                .thenReturn(WorkbookValidation.from(1,Map.of("studentCode",0),List.of(error)));
        var actor=officer();
        String token=previewToken(mvc.perform(multipart(FULL+"/preview").file(workbook("invalid.xlsx"))
                        .param("semesterId","2024.1").session(actor).with(csrf()))
                .andExpect(status().is3xxRedirection()).andReturn());
        var draft=preview(FULL,token,actor);
        assertThat(draft.failedRows()).isEqualTo(1);
        assertThat(draft.clean()).isFalse();
        assertThat(draft.rows().getFirst().row()).isEqualTo(2);
        assertThat(draft.rows().getFirst().cells().getFirst().field()).isEqualTo("studentCode");
        assertThat(draft.rows().getFirst().cells().getFirst().reasons()).containsExactly("Mã sinh viên không hợp lệ");
        mvc.perform(post(FULL+"/apply").param("token",token).param("version","1").session(actor).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("problem"));
        verify(studentService,never()).importStudentsFromExcel(any(),any());
    }

    @Test
    void importStudents_WhenUnauthenticated_ShouldRedirectLogin() throws Exception {
        mvc.perform(multipart(FULL+"/preview").file(workbook("students.xlsx"))
                        .param("semesterId","2024.1").with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrlPattern("**/mvc/login"));
        verifyNoInteractions(studentService);
    }

    @Test
    void importStudents_WhenWrongRole_ShouldReturnForbidden() throws Exception {
        mvc.perform(multipart(FULL+"/preview").file(workbook("students.xlsx"))
                        .param("semesterId","2024.1").session(officer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(studentService);
        mvc.perform(multipart(FULL+"/preview").file(workbook("students.xlsx"))
                        .param("semesterId","2024.1").session(student()).with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(studentService);
        // The retired upload URL must not bypass staged validation even for a valid officer.
        mvc.perform(multipart("/mvc/students/import").file(workbook("students.xlsx"))
                        .param("semesterId","2024.1").session(officer()).with(csrf()))
                .andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(studentService);
    }

    @Test
    void detectFlags_WhenAuthorized_ShouldReturnSummaryAndRedirect() throws Exception {
        var summary=FlagDetectionSummaryResponse.builder().semesterId("2024.1").totalProcessed(10)
                .regularCount(7).retakeCount(2).advancedCount(1).compositeCount(0)
                .message("Nhận diện và gắn cờ thành công").build();
        when(flagDetectionService.detectAndFlagEnrollments("2024.1")).thenReturn(summary);
        var result=mvc.perform(post("/mvc/students/detect-flags").param("semesterId","2024.1")
                        .session(officer()).with(csrf()))
                .andExpect(redirectedUrl("/mvc/students/special-cases?semesterId=2024.1")).andReturn();
        var actual=(FlagDetectionSummaryResponse)result.getFlashMap().get("summary");
        assertThat(actual.getTotalProcessed()).isEqualTo(10);
        assertThat(actual.getRetakeCount()).isEqualTo(2);
        verify(flagDetectionService).detectAndFlagEnrollments("2024.1");
    }

    @Test
    void getSpecialCases_WhenAuthorized_ShouldReturnHttp200WithPage() throws Exception {
        var item=StudentEnrollmentResponse.builder().id(1L).studentCode("440001")
                .enrollmentType(EnrollmentType.RETAKE).flagReason("Sinh viên K44 học lại môn K45").build();
        var page=PageResponse.<StudentEnrollmentResponse>builder().items(List.of(item))
                .page(0).size(20).totalElements(1).totalPages(1).build();
        when(flagDetectionService.getSpecialCases("2024.1",EnrollmentType.RETAKE,PageRequest.of(0,20))).thenReturn(page);
        var result=mvc.perform(get("/mvc/students/special-cases").param("semesterId","2024.1")
                        .param("type","RETAKE").session(officer()))
                .andExpect(status().isOk()).andExpect(view().name("mvc/people/student-special-cases")).andReturn();
        assertThat(cases(result).getItems().get(0).getStudentCode()).isEqualTo("440001");
        assertThat(cases(result).getItems().get(0).getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
        assertThat(cases(result).getTotalElements()).isEqualTo(1);
        verify(flagDetectionService).getSpecialCases("2024.1",EnrollmentType.RETAKE,PageRequest.of(0,20));
    }

    @Test
    void overrideFlag_WhenAuthorized_ShouldPersistTermScopedFlagAndReturnToList() throws Exception {
        String reason="Điều chỉnh tay cờ học ghép";
        var item=StudentEnrollmentResponse.builder().id(1L).studentCode("450001")
                .enrollmentType(EnrollmentType.COMPOSITE).flagReason(reason).isManuallyOverridden(true).build();
        when(flagDetectionService.overrideFlag(eq(1L),eq("2024.1"),any(OverrideFlagRequest.class))).thenReturn(item);
        when(flagDetectionService.getSpecialCases("2024.1",null,PageRequest.of(0,20)))
                .thenReturn(PageResponse.<StudentEnrollmentResponse>builder().items(List.of(item)).page(0).size(20).totalPages(1).totalElements(1).build());
        var actor=officer();
        mvc.perform(post("/mvc/students/enrollments/1/flag").param("semesterId","2024.1")
                        .param("enrollmentType","COMPOSITE").param("reason",reason).session(actor))
                .andExpect(status().isForbidden());
        verifyNoInteractions(flagDetectionService);
        mvc.perform(post("/mvc/students/enrollments/1/flag").param("semesterId","2024.1")
                        .param("enrollmentType","COMPOSITE").param("reason",reason).session(actor).with(csrf()))
                .andExpect(redirectedUrl("/mvc/students/special-cases?semesterId=2024.1"))
                .andExpect(flash().attribute("success","Đã lưu phân loại đăng ký."));
        verify(flagDetectionService).overrideFlag(eq(1L),eq("2024.1"),argThat(req ->
                req.getEnrollmentType()==EnrollmentType.COMPOSITE && reason.equals(req.getReason())));
        verify(flagDetectionService,never()).overrideFlag(any(),any(OverrideFlagRequest.class));
        var result=mvc.perform(get("/mvc/students/special-cases").param("semesterId","2024.1").session(actor))
                .andExpect(status().isOk()).andReturn();
        var saved=cases(result).getItems().get(0);
        assertThat(saved.getEnrollmentType()).isEqualTo(EnrollmentType.COMPOSITE);
        assertThat(saved.getIsManuallyOverridden()).isTrue();
    }

    @Test
    void getAllStudents_WhenAuthenticated_ShouldReturnHttp200WithIsPrefixedJsonFields() throws Exception {
        var dto=StudentDTO.builder().id(1L).mssv("4651050001").fullName("Võ Thành Đạt")
                .isRetake(true).isAccelerated(false).isCrossEnrolled(true).build();
        when(studentService.getManagementPage(null,null,null,PageRequest.of(0,20)))
                .thenReturn(new PageImpl<>(List.of(dto),PageRequest.of(0,20),1));
        var result=mvc.perform(get("/mvc/students").session(officer()))
                .andExpect(status().isOk()).andExpect(view().name("mvc/people/students")).andReturn();
        assertThat(listing(result).getContent()).hasSize(1);
        // Preserve the DTO's historical is-prefixed serialization contract independently of the MVC view.
        var json=new ObjectMapper().valueToTree(listing(result).getContent().get(0));
        assertThat(json.get("mssv").asText()).isEqualTo("4651050001");
        assertThat(json.get("isRetake").asBoolean()).isTrue();
        assertThat(json.get("isAccelerated").asBoolean()).isFalse();
        assertThat(json.get("isCrossEnrolled").asBoolean()).isTrue();
        verify(studentService).getManagementPage(null,null,null,PageRequest.of(0,20));

        // The native view also supports explicit semester/type filtering.
        var later=StudentDTO.builder().mssv("4651050001").semesterId("2024.2").enrollmentType(EnrollmentType.RETAKE).build();
        when(studentService.getManagementPage("465105","2024.2",EnrollmentType.RETAKE,PageRequest.of(1,1)))
                .thenReturn(new PageImpl<>(List.of(later),PageRequest.of(1,1),2));
        var filtered=mvc.perform(get("/mvc/students").session(officer()).param("keyword","465105")
                        .param("semesterId","2024.2").param("type","RETAKE").param("page","1").param("size","1"))
                .andExpect(status().isOk()).andReturn();
        assertThat(listing(filtered).getContent()).containsExactly(later);
        assertThat(listing(filtered).getTotalElements()).isEqualTo(2);
        assertThat(listing(filtered).getNumber()).isEqualTo(1);
        verify(studentService).getManagementPage("465105","2024.2",EnrollmentType.RETAKE,PageRequest.of(1,1));
    }

    @Test
    void getAllStudents_WhenStudentRole_ShouldReturnHttp403() throws Exception {
        mvc.perform(get("/mvc/students").session(student())).andExpect(status().isForbidden());
        verify(studentService,never()).getManagementPage(any(),any(),any(),any());
    }

    @Test
    void getByMssv_WhenStudentRequestsOwnMssv_ShouldReturnHttp200() throws Exception {
        var dto=StudentDTO.builder().id(1L).source("ENROLLMENT").enrollmentId(1L)
                .mssv("4651050001").fullName("Võ Thành Đạt").build();
        when(studentService.getRegistrationsByMssv("4651050001")).thenReturn(List.of(dto));
        var result=mvc.perform(get("/mvc/students/4651050001").session(student()))
                .andExpect(status().isOk()).andExpect(view().name("mvc/people/student-detail")).andReturn();
        assertThat(detail(result).get(0).getMssv()).isEqualTo("4651050001");
        verify(studentService).getRegistrationsByMssv("4651050001");
    }

    @Test
    void selfRegistrationMasksUnpublishedRosterAndKeepsConfirmedSeat() throws Exception {
        var published=StudentDTO.builder().id(1L).source("REGISTRATION").registrationId(1L)
                .scheduleStatus("PUBLISHED").scheduleId(11L).sbd("PUBLIC").seatNumber(2).build();
        var draft=StudentDTO.builder().id(2L).source("REGISTRATION").registrationId(2L).enrollmentId(9L)
                .semesterId("2026.1").scheduleStatus("DRAFT").scheduleId(12L).sbd("HIDDEN").seatNumber(4).build();
        var collision=StudentDTO.builder().id(1L).source("ENROLLMENT").enrollmentId(1L)
                .scheduleStatus("PUBLISHED").sbd("HIDDEN2").seatNumber(7).build();
        when(studentService.getRegistrationsByMssv("4651050001")).thenReturn(List.of(published,draft,collision));
        var result=mvc.perform(get("/mvc/students/4651050001").session(student()))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn();
        var rows=detail(result);
        assertThat(rows.get(0).getSbd()).isEqualTo("PUBLIC");
        assertThat(rows.get(0).getSeatNumber()).isEqualTo(2);
        assertThat(rows.get(1).getSbd()).isNull();
        assertThat(rows.get(1).getSeatNumber()).isZero();
        assertThat(rows.get(1).getScheduleId()).isNull();
        assertThat(rows.get(1).getRegistrationId()).isNull();
        assertThat(rows.get(1).getSemesterId()).isEqualTo("2026.1");
        assertThat(rows.get(2).getSbd()).isNull();
        assertThat(rows.get(2).getEnrollmentId()).isEqualTo(1L);
    }

    @Test
    void staffRegistrationRetainsFullDraftData() throws Exception {
        var draft=StudentDTO.builder().id(2L).source("REGISTRATION").registrationId(2L)
                .scheduleStatus("DRAFT").scheduleId(12L).sbd("DRAFT-STAFF").seatNumber(4).build();
        when(studentService.getRegistrationsByMssv("4651050001")).thenReturn(List.of(draft));
        // Verify both staff roles without relaxing the self-only student gate.
        for (String role:List.of("ADMIN","EXAM_OFFICER")) {
            var result=mvc.perform(get("/mvc/students/4651050001").session(session("staff",role)))
                    .andExpect(status().isOk()).andReturn();
            var row=detail(result).get(0);
            assertThat(row.getScheduleId()).isEqualTo(12L);
            assertThat(row.getSbd()).isEqualTo("DRAFT-STAFF");
            assertThat(row.getSeatNumber()).isEqualTo(4);
        }
    }

    @Test
    void getByMssv_WhenStudentRequestsOtherMssv_ShouldReturnHttp403() throws Exception {
        mvc.perform(get("/mvc/students/4651059999").session(student())).andExpect(status().isForbidden());
        verify(studentService,never()).getRegistrationsByMssv(any());
    }

    @Test
    void getByMssv_WhenExamOfficerRequestsAnyMssv_ShouldReturnHttp200() throws Exception {
        var dto=StudentDTO.builder().id(2L).mssv("4651059999").fullName("Trần Thị B").build();
        when(studentService.getRegistrationsByMssv("4651059999")).thenReturn(List.of(dto));
        var result=mvc.perform(get("/mvc/students/4651059999").session(officer())).andExpect(status().isOk()).andReturn();
        assertThat(detail(result).get(0).getMssv()).isEqualTo("4651059999");
        verify(studentService).getRegistrationsByMssv("4651059999");
    }

    @Test
    void importStudentsExcel_WithoutSemesterId_ShouldReturnSuccess() throws Exception {
        var scope=new StudentScopedPreview(new WorkbookValidation(5,Map.of("studentCode",0),List.of()),42L,"2024.1");
        when(studentService.previewQuickStudentExcel(any())).thenReturn(scope);
        when(studentService.importQuickStudentExcel(any(),eq(42L),eq("2024.1"))).thenReturn(5);
        var actor=officer();
        String token=previewToken(mvc.perform(multipart(QUICK+"/preview").file(workbook("students.xlsx"))
                        .session(actor).with(csrf()))
                .andExpect(status().is3xxRedirection()).andReturn());
        var draft=preview(QUICK,token,actor);
        assertThat(draft.scheduleId()).isEqualTo(42L);
        assertThat(draft.semesterId()).isEqualTo("2024.1");
        verify(studentService,never()).importQuickStudentExcel(any(),any(),any());
        mvc.perform(post(QUICK+"/apply").param("token",token).param("version","1").session(actor).with(csrf()))
                .andExpect(redirectedUrl("/mvc/students/import")).andExpect(flash().attribute("notice","Đã nhập 5 dòng từ Excel."));
        verify(studentService).importQuickStudentExcel(any(),eq(42L),eq("2024.1"));
        verify(studentService,never()).importStudentsFromExcel(any());
        verify(studentService,never()).importStudentsFromExcel(any(),any());
    }

    @Test
    void importStudentsExcel_WithoutSemesterId_WhenAdmin_ShouldReturnForbidden() throws Exception {
        mvc.perform(multipart(QUICK+"/preview").file(workbook("students.xlsx"))
                        .session(session("admin","ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(studentService);
    }

    @Test
    void importStudents_WhenAdmin_ShouldReturnForbidden() throws Exception {
        mvc.perform(multipart(FULL+"/preview").file(workbook("students.xlsx")).param("semesterId","2024.1")
                        .session(session("admin","ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(studentService);
    }

    @Test
    void updateStudentRegistration_WhenAuthorized_ShouldRedirectAndShowUpdatedClass() throws Exception {
        var updated=StudentDTO.builder().id(1L).mssv("4651050001").fullName("Võ Thành Đạt")
                .classGroup("K46B CNTT").isRetake(true).build();
        when(studentService.getRegistrationsByMssv("4651050001")).thenReturn(List.of(trustedRow()));
        when(studentService.updateRegistration(eq(1L),any(UpdateStudentRegistrationRequest.class))).thenReturn(updated);
        when(studentService.getManagementPage(null,null,null,PageRequest.of(0,20)))
                .thenReturn(new PageImpl<>(List.of(updated),PageRequest.of(0,20),1));
        var actor=officer();
        mvc.perform(post("/mvc/students/4651050001/entries/REGISTRATION/1/edit").session(actor).with(csrf())
                        .param("fullName","Võ Thành Đạt").param("classGroup","K46B CNTT")
                        .param("major","Công nghệ Thông tin").param("enrollmentType","RETAKE")
                        .param("sbd","SBD-01").param("seatNumber","1"))
                .andExpect(redirectedUrl("/mvc/students"))
                .andExpect(flash().attribute("success","Đã cập nhật thông tin sinh viên dự thi."));
        verify(studentService).updateRegistration(eq(1L),argThat(req ->
                "4651050001".equals(req.getMssv()) && "K46B CNTT".equals(req.getClassGroup())
                && "Công nghệ Thông tin".equals(req.getMajor()) && EnrollmentType.RETAKE==req.getEnrollmentType()
                && "1050273".equals(req.getSubjectCode()) && "2024.1".equals(req.getSemesterId())
                && Long.valueOf(4L).equals(req.getScheduleId()) && Long.valueOf(1L).equals(req.getRegistrationId())
                && req.getSbd()==null && req.getSeatNumber()==null));
        var result=mvc.perform(get("/mvc/students").session(actor)).andExpect(status().isOk()).andReturn();
        var row=listing(result).getContent().get(0);
        assertThat(row.getClassGroup()).isEqualTo("K46B CNTT");
        assertThat(row.isRetake()).isTrue();
    }

    @Test
    void updateStudentRegistration_WhenStudentRole_ShouldReturnHttp403() throws Exception {
        mvc.perform(post("/mvc/students/4651050001/entries/REGISTRATION/1/edit").session(student()).with(csrf())
                        .param("fullName","Võ Thành Đạt")).andExpect(status().isForbidden());
        verify(studentService,never()).updateRegistration(any(),any());
    }

    @Test
    void updateStudentRegistration_WhenInvalidPayload_ShouldReturnHttp400() throws Exception {
        // Historical DTO constraint remains even though MVC never binds seat/SBD from its edit form.
        var invalid=UpdateStudentRegistrationRequest.builder().mssv("").fullName("   ").seatNumber(-1).build();
        assertThat(validator.validate(invalid)).extracting(v -> v.getPropertyPath().toString())
                .contains("mssv","fullName","seatNumber");
        when(studentService.getRegistrationsByMssv("4651050001")).thenReturn(List.of(trustedRow()));
        mvc.perform(post("/mvc/students/4651050001/entries/REGISTRATION/1/edit").session(officer()).with(csrf())
                        .param("fullName","   ").param("mssv","").param("seatNumber","-1"))
                .andExpect(status().isBadRequest()).andExpect(view().name("mvc/people/student-edit"));
        verify(studentService,never()).updateRegistration(any(),any());
    }

    @Test
    void updateStudentRegistration_WhenTeacherRole_ShouldReturnHttp403() throws Exception {
        mvc.perform(post("/mvc/students/4651050001/entries/REGISTRATION/1/edit")
                        .session(session("GV01","TEACHER")).with(csrf()).param("fullName","Võ Thành Đạt"))
                .andExpect(status().isForbidden());
        verify(studentService,never()).updateRegistration(any(),any());
    }
}
