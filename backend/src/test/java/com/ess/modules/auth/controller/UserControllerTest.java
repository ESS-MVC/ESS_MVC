package com.ess.modules.auth.controller;

import com.ess.common.exception.BusinessException;
import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.dto.UserDTO;
import com.ess.modules.auth.dto.UserStatisticsDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.auth.service.UserService;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.mvc.MvcAuthController;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.people.AccountManagementMvcController;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.hamcrest.Matchers.hasProperty;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(UserControllerTest.Config.class)
@WebAppConfiguration
class UserControllerTest {
    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, MvcAuthController.class, AccountManagementMvcController.class})
    @ComponentScan(basePackageClasses = AccountManagementMvcController.class, useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
                    pattern = "com\\.ess\\.mvc\\.people\\.PeopleMvcErrors"))
    static class Config {
        @Bean UserService.BulkAccountImport bulkAccountImport(){return mock(UserService.BulkAccountImport.class);}
        @Bean AuthService auth() { return mock(AuthService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean UserService users() { return mock(UserService.class); }
        @Bean FacultyService faculties() { return mock(FacultyService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
    }

    @Autowired private WebApplicationContext context;
    @Autowired private AuthService auth;
    @Autowired private AuthSessionService sessions;
    @Autowired private UserService userService;
    private MockMvc mockMvc;

    @BeforeEach
    void setup() {
        reset(auth, sessions, userService);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private MockHttpSession signIn(String role) throws Exception {
        var tokens = TokenDTO.builder().accessToken("account-test-access-" + role)
                .refreshToken("account-test-refresh-" + role).role("ROLE_" + role).build();
        when(auth.authenticateUser(any(), eq("127.0.0.1"))).thenReturn(tokens);
        when(sessions.authenticateAccess(tokens.getAccessToken())).thenReturn(Optional.of(
                new AuthSessionService.ActivePrincipal("synthetic-" + role, "ROLE_" + role)));
        var result = mockMvc.perform(post("/mvc/login").with(csrf()).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", "synthetic-" + role).param("password", "SyntheticLogin#2026"))
                .andExpect(redirectedUrl(switch (role) {
                    case "TEACHER" -> "/mvc/teacher";
                    case "STUDENT" -> "/mvc/student";
                    default -> "/mvc/dashboard";
                })).andReturn();
        var session = (MockHttpSession) result.getRequest().getSession(false);
        assertNotNull(session);
        return session;
    }

    @Test
    void adminCanCombineFacultyWithLegacyFiltersAndPaging() throws Exception {
        var page = PageRequest.of(1, 2, Sort.by("id").descending());
        when(userService.getUsersInFaculty("TEACHER", "Exam", "cntt", page)).thenReturn(Page.empty(page));
        when(userService.getUserStatistics()).thenReturn(UserStatisticsDTO.builder().build());
        mockMvc.perform(get("/mvc/users").session(signIn("ADMIN")).param("facultyCode", "cntt").param("role", "TEACHER")
                        .param("keyword", "Exam").param("page", "1").param("size", "2"))
                .andExpect(status().isOk()).andExpect(view().name("mvc/people/users"))
                .andExpect(model().attribute("users", hasProperty("number", is(1))));
        verify(userService).getUsersInFaculty("TEACHER", "Exam", "cntt", page);
    }

    @Test
    void invalidPageOrSizeReturns400BeforeQueryingUsers() throws Exception {
        var admin = signIn("ADMIN");
        mockMvc.perform(get("/mvc/users").session(admin).param("page", "-1").param("size", "1"))
                .andExpect(status().isBadRequest()).andExpect(view().name("mvc/people/error"))
                .andExpect(model().attribute("statusCode", 400)).andExpect(model().attributeExists("error"));
        mockMvc.perform(get("/mvc/users").session(admin).param("page", "0").param("size", "0"))
                .andExpect(status().isBadRequest()).andExpect(view().name("mvc/people/error"))
                .andExpect(model().attribute("statusCode", 400)).andExpect(model().attributeExists("error"));
        verifyNoInteractions(userService);
    }

    @Test
    void unknownFacultyReturns400InNativeErrorView() throws Exception {
        var message = "Unmapped synthetic faculty";
        when(userService.getUsersInFaculty(eq(null), eq(null), eq("unmapped"), any()))
                .thenThrow(new BusinessException(message));
        mockMvc.perform(get("/mvc/users").session(signIn("ADMIN")).param("facultyCode", "unmapped"))
                .andExpect(status().isBadRequest()).andExpect(view().name("mvc/people/error"))
                .andExpect(model().attribute("statusCode", 400)).andExpect(model().attribute("error", message));
    }

    @Test
    void officerCanStillUseLegacyKeywordAndRoleListingWithoutFaculty() throws Exception {
        var page = PageRequest.of(0, 10, Sort.by("id").descending());
        when(userService.getAllUsers("STUDENT", "Exam", page)).thenReturn(Page.empty(page));
        when(userService.getUserStatistics()).thenReturn(UserStatisticsDTO.builder().build());
        mockMvc.perform(get("/mvc/users").session(signIn("EXAM_OFFICER")).param("facultyCode", "  ")
                        .param("keyword", "Exam").param("role", "STUDENT"))
                .andExpect(status().isOk()).andExpect(view().name("mvc/people/users"))
                .andExpect(model().attribute("users", hasProperty("totalElements", is(0L))));
        verify(userService).getAllUsers("STUDENT", "Exam", page);
    }

    @Test
    void officerCannotUseNewFacultyFilter() throws Exception {
        mockMvc.perform(get("/mvc/users").session(signIn("EXAM_OFFICER")).param("facultyCode", "cntt"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(userService);
    }

    @Test
    void studentCannotEnumerateFacultyAccounts() throws Exception {
        mockMvc.perform(get("/mvc/users").session(signIn("STUDENT")).param("facultyCode", "cntt"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(userService);
    }

    @Test
    void resetPassword_WhenPasswordTooShort_ShouldReturnHttp400() throws Exception {
        fixtureResetForm();
        mockMvc.perform(post("/mvc/users/5/reset-password").session(signIn("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("newPassword", "123"))
                .andExpect(status().isBadRequest()).andExpect(view().name("mvc/people/user-reset"))
                .andExpect(model().attributeHasFieldErrors("resetForm", "newPassword"));

        verify(userService, never()).resetPassword(eq(5L), any());
    }

    @Test
    void resetPassword_WhenBodyOmitted_ShouldReturnHttp400() throws Exception {
        fixtureResetForm();
        mockMvc.perform(post("/mvc/users/5/reset-password").session(signIn("ADMIN")).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(view().name("mvc/people/user-reset"))
                .andExpect(model().attributeHasFieldErrors("resetForm", "newPassword"));
        // MVC redisplays the target account; this is a read, not a call to reset or mutate it.
        verify(userService).getUserById(5L);
        verifyNoMoreInteractions(userService);
    }

    @Test
    void resetPassword_WhenFieldMissingOrBlank_ShouldReturnHttp400() throws Exception {
        fixtureResetForm();
        var admin = signIn("ADMIN");
        for (String value : new String[]{null, "", "      "}) {
            var request = post("/mvc/users/5/reset-password").session(admin).with(csrf())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED);
            if (value != null) request.param("newPassword", value);
            mockMvc.perform(request).andExpect(status().isBadRequest()).andExpect(view().name("mvc/people/user-reset"))
                    .andExpect(model().attributeHasFieldErrors("resetForm", "newPassword"));
        }
        verify(userService, times(3)).getUserById(5L);
        verifyNoMoreInteractions(userService);
    }

    @Test
    void resetPassword_WhenExplicitValue_ShouldCallService() throws Exception {
        var admin = signIn("ADMIN");
        mockMvc.perform(post("/mvc/users/5/reset-password").session(admin).param("newPassword", "SyntheticNew#2026"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/mvc/users/5/reset-password").session(signIn("EXAM_OFFICER")).with(csrf())
                        .param("newPassword", "SyntheticNew#2026"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(userService);
        mockMvc.perform(post("/mvc/users/5/reset-password").session(admin).with(csrf())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("newPassword", "SyntheticNew#2026"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/mvc/users/5?page=0&size=10")).andExpect(flash().attributeExists("success"));
        verify(userService).resetPassword(5L, "SyntheticNew#2026");
    }

    private void fixtureResetForm() {
        when(userService.getUserById(5L)).thenReturn(UserDTO.builder().id(5L).username("synthetic-target").build());
    }
}
