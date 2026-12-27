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
}
