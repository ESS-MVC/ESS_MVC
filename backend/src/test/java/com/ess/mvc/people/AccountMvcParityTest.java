package com.ess.mvc.people;

import com.ess.modules.auth.dto.ChangeOwnPasswordDTO;
import com.ess.modules.auth.dto.CreateUserDTO;
import com.ess.modules.auth.dto.UpdateUserDTO;
import com.ess.modules.auth.dto.UserDTO;
import com.ess.modules.auth.service.AccountPasswordService;
import com.ess.modules.auth.service.UserService;
import com.ess.modules.lecturer.service.FacultyService;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.MutablePropertyValues;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AccountMvcParityTest {
    private final UserService service=mock(UserService.class);
    private final AccountManagementMvcController controller=new AccountManagementMvcController(service,mock(FacultyService.class));

    @Test void distinguishPermanentTemporaryAndExpiredLazyUnlockState() {
        LocalDateTime now=LocalDateTime.of(2026,12,27,8,0);
        assertEquals("Hoạt động",AccountManagementMvcController.lockStatus(UserDTO.builder().build(),now));
        assertEquals("Khóa vĩnh viễn",AccountManagementMvcController.lockStatus(UserDTO.builder().isLocked(true).build(),now));
        assertEquals("Khóa tạm thời",AccountManagementMvcController.lockStatus(
                UserDTO.builder().isLocked(true).lockedUntil(now.plusMinutes(2)).build(),now));
        assertTrue(AccountManagementMvcController.lockStatus(
                UserDTO.builder().isLocked(true).lockedUntil(now).build(),now).contains("Hết thời hạn"));
    }
    @Test void normalizeOnlyNonSecretFieldsAndRejectUnexpectedBinding() {
        var form=new CreateUserDTO();
        var binder=new WebDataBinder(form,"createForm");
        controller.bindCreate(binder);
        binder.bind(new MutablePropertyValues(java.util.Map.of("username","  abc  ","fullName"," ABC ",
                "email"," x@example.test ","password"," leading and trailing ","isLocked","true")));
        assertEquals("abc",form.getUsername());
        assertEquals("ABC",form.getFullName());assertEquals("x@example.test",form.getEmail());
        assertEquals(" leading and trailing ",form.getPassword());
        assertTrue(List.of(binder.getBindingResult().getSuppressedFields()).contains("isLocked"));
    }
    @Test void preserveOnlyLedgerQueryAfterProfileMutation() {
        var form=UpdateUserDTO.builder().fullName("Nguyen").email("n@example.test").build();
        var model=new ExtendedModelMap();
        model.addAttribute("ledger",new AccountManagementMvcController.LedgerQuery(2,20,"ROLE_STUDENT","An","CNTT"));
        var redirect=new RedirectAttributesModelMap();
        assertEquals("redirect:/mvc/users/5",controller.edit(5L,form,new BeanPropertyBindingResult(form,"editForm"),
                new MockHttpServletResponse(),model,redirect));
        assertEquals("2",redirect.get("page"));assertEquals("20",redirect.get("size"));assertEquals("An",redirect.get("keyword"));
        assertEquals("CNTT",redirect.get("facultyCode"));assertEquals("ROLE_STUDENT",redirect.get("role"));
        verify(service).updateUser(5L,form);
    }
    @Test void officerCannotCarryAdminFacultyFilterViaNavigation() {
        var request=new MockHttpServletRequest();request.setParameter("facultyCode","CNTT");
        request.setParameter("page","-1");request.setParameter("size","bad");
        var officer=UsernamePasswordAuthenticationToken.authenticated("cbkt",null,List.of(new SimpleGrantedAuthority("ROLE_EXAM_OFFICER")));
        var result=controller.ledger(request,officer);
        assertNull(result.facultyCode());assertEquals(0,result.page());assertEquals(10,result.size());
    }
    @Test void missingOrMismatchedOwnPasswordConfirmationDoesNotCallService() {
        AccountPasswordService passwords=mock(AccountPasswordService.class);
        var own=new OwnPasswordMvcController(passwords);
        for(String input : new String[]{null,"different-secret"}) {
            var form=new ChangeOwnPasswordDTO(); form.setCurrentPassword("old-secret");form.setNewPassword("new-secret");
            var res=new MockHttpServletResponse();var model=new ExtendedModelMap();
            assertEquals("mvc/people/own-password",own.change(form,new BeanPropertyBindingResult(form,"passwordForm"),
                    input,null,new MockHttpServletRequest(),res,model));
            assertEquals(400,res.getStatus());assertEquals("Mật khẩu xác nhận không khớp.",model.get("error"));
            assertNull(form.getCurrentPassword());assertNull(form.getNewPassword());
        }
        verifyNoInteractions(passwords);
    }
    private static org.springframework.mock.web.MockMultipartFile workbook(boolean formula,boolean numeric, boolean extraHeader) throws Exception {
        try(var book=new org.apache.poi.xssf.usermodel.XSSFWorkbook();var out=new java.io.ByteArrayOutputStream()){
            var teacher=book.createSheet("GIANG_VIEN");
            teacher.createRow(0).createCell(0).setCellValue("Mã GV");
            teacher.getRow(0).createCell(1).setCellValue("Email");
            if(extraHeader) teacher.getRow(0).createCell(2).setCellValue("Password");
            teacher.createRow(1).createCell(0).setCellValue("GV01");
            teacher.getRow(1).createCell(1).setCellValue("gv01@example.invalid");
            var student=book.createSheet("SINH_VIEN");
            student.createRow(0).createCell(0).setCellValue("MSSV");
            student.getRow(0).createCell(1).setCellValue("Email");
            var cell=student.createRow(1).createCell(0);
            if(formula) cell.setCellFormula("1+1"); else if(numeric) cell.setCellValue(123); else cell.setCellValue("00123");
            student.getRow(1).createCell(1).setCellValue("sv01@example.invalid");
            book.write(out);
            return new org.springframework.mock.web.MockMultipartFile("file","accounts.xlsx","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",out.toByteArray());
        }
    }
    @Test void bulkWorkbookKeepsLeadingZerosAndUsesFixedRoleSheets() throws Exception {
        var rows=AccountManagementMvcController.parseAccounts(workbook(false,false,false));
        assertEquals(2,rows.size());
        assertEquals("GV01",rows.get(0).code());
        assertEquals("00123",rows.get(1).code());
        assertEquals(UserService.BulkAccountImport.Kind.SINH_VIEN,rows.get(1).kind());
    }
    @Test void bulkWorkbookRejectsFormulasNumericCodesAndUnexpectedPasswordColumn() throws Exception {
        var formula=workbook(true,false,false);
        var numeric=workbook(false,true,false);
        var extra=workbook(false,false,true);
        assertThrows(com.ess.common.exception.BusinessException.class,()->AccountManagementMvcController.parseAccounts(formula));
        assertThrows(com.ess.common.exception.BusinessException.class,()->AccountManagementMvcController.parseAccounts(numeric));
        assertThrows(com.ess.common.exception.BusinessException.class,()->AccountManagementMvcController.parseAccounts(extra));
    }
    @Test void bulkReviewDoesNotWriteAndRejectsDuplicateIdentityAcrossSheets() {
        var users=mock(com.ess.modules.auth.repository.UserRepository.class);
        var roles=mock(com.ess.modules.auth.repository.RoleRepository.class);
        var students=mock(com.ess.modules.student.repository.StudentRepository.class);
        var teachers=mock(com.ess.modules.lecturer.repository.InvigilatorRepository.class);
        var audit=mock(com.ess.modules.admin.repository.AuditLogRepository.class);
        var passwords=mock(org.springframework.security.crypto.password.PasswordEncoder.class);
        var importer=new UserService.BulkAccountImport(users,roles,students,teachers,audit,passwords);
        var a=new UserService.BulkAccountImport.Row(UserService.BulkAccountImport.Kind.GIANG_VIEN,2,"SAME","a@example.invalid");
        var b=new UserService.BulkAccountImport.Row(UserService.BulkAccountImport.Kind.SINH_VIEN,2,"SAME","b@example.invalid");
        var ticket=importer.preview("session-a","admin",List.of(a,b));
        assertFalse(ticket.preview().clean());
        verifyNoInteractions(users,roles,students,teachers,audit,passwords);
        assertThrows(com.ess.common.exception.BusinessException.class,()->importer.discard("session-b","admin",ticket.token()));
        importer.discard("session-a","admin",ticket.token());
        assertThrows(com.ess.common.exception.BusinessException.class,()->importer.discard("session-a","admin",ticket.token()));
    }

    @Test void bulkApplyUsesSharedGateAndWritesLockedAccountsAndAuditExactlyOnce() {
        var users=mock(com.ess.modules.auth.repository.UserRepository.class);
        var roles=mock(com.ess.modules.auth.repository.RoleRepository.class);
        var students=mock(com.ess.modules.student.repository.StudentRepository.class);
        var teachers=mock(com.ess.modules.lecturer.repository.InvigilatorRepository.class);
        var audit=mock(com.ess.modules.admin.repository.AuditLogRepository.class);
        var passwords=mock(org.springframework.security.crypto.password.PasswordEncoder.class);
        var gate=mock(com.ess.modules.constraint.timeblock.ScheduleTimeBlockService.class);
        var importer=new UserService.BulkAccountImport(users,roles,students,teachers,audit,passwords);
        org.springframework.test.util.ReflectionTestUtils.setField(importer,"schedulingGate",gate);
        var adminRole=new com.ess.modules.auth.entity.Role(1L,"ROLE_ADMIN");
        var studentRole=new com.ess.modules.auth.entity.Role(4L,"ROLE_STUDENT");
        var admin=com.ess.modules.auth.entity.User.builder().id(1L).role(adminRole).username("admin").build();
        when(roles.lockAccountIdentifierNamespace()).thenReturn(java.util.Optional.of(adminRole));
        when(roles.findByRoleName("ROLE_STUDENT")).thenReturn(java.util.Optional.of(studentRole));
        when(users.findByUsername("admin")).thenReturn(java.util.Optional.of(admin));
        when(users.findByIdForUpdate(1L)).thenReturn(java.util.Optional.of(admin));
        when(students.findByStudentCode("00123")).thenReturn(java.util.Optional.of(
                com.ess.modules.student.entity.Student.builder().studentCode("00123").fullName("Fixture").build()));
        when(students.findByStudentCode("00124")).thenReturn(java.util.Optional.of(
                com.ess.modules.student.entity.Student.builder().studentCode("00124").fullName("Fixture 2").build()));
        when(passwords.encode(anyString())).thenAnswer(inv -> "hash-"+inv.<String>getArgument(0).hashCode());
        var first=new UserService.BulkAccountImport.Row(UserService.BulkAccountImport.Kind.SINH_VIEN,2,"00123","student@example.invalid");
        var second=new UserService.BulkAccountImport.Row(UserService.BulkAccountImport.Kind.SINH_VIEN,3,"00124","other@example.invalid");
        var ticket=importer.preview("session","admin",List.of(first,second));
        assertTrue(ticket.preview().clean());
        verifyNoInteractions(gate,roles,audit,passwords);
        assertEquals(2,importer.apply("session","admin",ticket.token(),"127.0.0.1"));
        var ordered=inOrder(gate,roles,users,audit);
        ordered.verify(gate).lockForMutation();
        ordered.verify(roles).lockAccountIdentifierNamespace();
        ordered.verify(users).saveAllAndFlush(argThat(list -> {
            var captured=new java.util.ArrayList<com.ess.modules.auth.entity.User>();
            list.forEach(captured::add);
            return captured.size()==2 && captured.stream().allMatch(u -> u.isLocked() &&
                    "ROLE_STUDENT".equals(u.getRole().getRoleName()));
        }));
        ordered.verify(audit).save(argThat(entry -> entry.getAction().equals("IMPORT_ACCOUNTS") &&
                entry.getAfterStateJson().contains("\"created\":2") && !entry.getAfterStateJson().contains("@")));
        ordered.verify(users).flush();
        var secrets=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(passwords,times(2)).encode(secrets.capture());
        assertNotEquals(secrets.getAllValues().get(0),secrets.getAllValues().get(1));
        assertThrows(com.ess.common.exception.BusinessException.class,()->importer.apply("session","admin",ticket.token(),"127.0.0.1"));
    }

}
