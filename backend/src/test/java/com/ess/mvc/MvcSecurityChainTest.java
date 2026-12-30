package com.ess.mvc;

import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.auth.service.UserService;
import java.util.Optional;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import com.ess.mvc.people.AccountManagementMvcController;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.modules.auth.dto.UserStatisticsDTO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(MvcSecurityChainTest.Config.class)
@WebAppConfiguration
class MvcSecurityChainTest {
    @Configuration @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, MvcAuthController.class, AccountManagementMvcController.class})
    static class Config {
        @Bean UserService.BulkAccountImport bulkAccountImport(){return mock(UserService.BulkAccountImport.class);}
        @Bean AuthService authService(){return mock(AuthService.class);}
        @Bean AuthSessionService authSessionService(){return mock(AuthSessionService.class);}
        @Bean UserService userService(){return mock(UserService.class);}
        @Bean FacultyService facultyService(){return mock(FacultyService.class);}
        @Bean MaintenanceModeFilter maintenance(){return new MaintenanceModeFilter();}
        @Bean RateLimitingFilter rateLimiter(){return new RateLimitingFilter();}
    }
    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired AuthService auth;
    @Autowired UserService users;
    MockMvc mvc;
    @BeforeEach void setup(){
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        reset(sessions,auth);
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(new AuthSessionService.ActivePrincipal("GV001","ROLE_TEACHER")));
    }
    MockHttpSession authenticated(){
        var s=new MockHttpSession(context.getServletContext());
        s.setAttribute(MvcSessionAuthenticationFilter.TOKEN_ATTRIBUTE,TokenDTO.builder().accessToken("access").refreshToken("refresh").build());
        return s;
    }
    @Test void reconstructedPrincipalDoesNotRotateSessionOnEachRequest() throws Exception {
        var s=authenticated(); String original=s.getId();
        mvc.perform(get("/mvc/dashboard").session(s)).andExpect(status().isOk());
        assertEquals(original,s.getId());
        mvc.perform(get("/mvc/dashboard").session(s)).andExpect(status().isOk());
        assertEquals(original,s.getId());
    }
    @Test void signInAndAuthenticatedEntryRoutesLandInRoleSpecificDestination() throws Exception {
        var paths = java.util.Map.of("ROLE_ADMIN", "/mvc/dashboard", "ROLE_EXAM_OFFICER", "/mvc/dashboard",
                "ROLE_TEACHER", "/mvc/teacher", "ROLE_STUDENT", "/mvc/student");
        for (var entry : paths.entrySet()) {
            var role = entry.getKey();
            var tokens = TokenDTO.builder().accessToken("access-" + role).refreshToken("refresh-" + role)
                    .role(role).build();
            when(auth.authenticateUser(any(), anyString())).thenReturn(tokens);
            when(sessions.authenticateAccess(tokens.getAccessToken()))
                    .thenReturn(Optional.of(new AuthSessionService.ActivePrincipal("fixture", role)));
            var result = mvc.perform(post("/mvc/login").with(csrf()).param("username","fixture")
                            .param("password","synthetic-password"))
                    .andExpect(redirectedUrl(entry.getValue())).andReturn();
            var session = (MockHttpSession) result.getRequest().getSession(false);
            assertEquals(tokens.getAccessToken(), MvcSessionAuthenticationFilter.currentAccessToken(session).orElseThrow());
            mvc.perform(get("/mvc/login").session(session)).andExpect(redirectedUrl(entry.getValue()));
            mvc.perform(get("/mvc/").session(session)).andExpect(redirectedUrl(entry.getValue()));
        }
    }

    @Test void unexpectedIssuerRoleCannotBecomeAServletSessionAndIsRevoked() throws Exception {
        var tokens = TokenDTO.builder().accessToken("unexpected-access").refreshToken("unexpected-refresh")
                .role("ROLE_UNKNOWN").build();
        when(auth.authenticateUser(any(), anyString())).thenReturn(tokens);
        var result = mvc.perform(post("/mvc/login").with(csrf())
                        .param("username","fixture").param("password","synthetic-password"))
                .andExpect(status().isUnauthorized()).andExpect(view().name("mvc/login"))
                .andExpect(model().attributeDoesNotExist("retryAfterSeconds"))
                .andReturn();
        assertTrue(MvcSessionAuthenticationFilter.currentAccessToken(result.getRequest().getSession(false)).isEmpty());
        verify(auth).logout("Bearer unexpected-access","unexpected-refresh");
    }

    @Test void loginDashboardAndDeniedRequestCannotBeStoredBySharedCache() throws Exception {
        var noStore = org.hamcrest.Matchers.containsString("no-store");
        mvc.perform(get("/mvc/login")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", noStore));
        mvc.perform(get("/mvc/dashboard").session(authenticated()))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", noStore));
        mvc.perform(get("/mvc/users").session(authenticated()))
                .andExpect(status().isForbidden()).andExpect(header().string("Cache-Control", noStore));
    }

    @Test void officerCanReadUsersButCannotCreateThem() throws Exception {
        var s=authenticated();
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(new AuthSessionService.ActivePrincipal("khaothi","ROLE_EXAM_OFFICER")));
        when(users.getAllUsers(nullable(String.class),nullable(String.class),any(Pageable.class))).thenReturn(Page.empty());
        when(users.getUserStatistics()).thenReturn(UserStatisticsDTO.builder().build());
        mvc.perform(get("/mvc/users").session(s)).andExpect(status().isOk()).andExpect(view().name("mvc/people/users"));
        mvc.perform(get("/mvc/users/new").session(s)).andExpect(status().isForbidden());
    }
    @Test void missingCsrfReturns403WithoutLoggingOut() throws Exception {
        var s=authenticated();
        mvc.perform(post("/mvc/logout").session(s)).andExpect(status().isForbidden());
        assertFalse(s.isInvalid()); verify(auth,never()).logout(anyString(),anyString());
    }
    @Test void logoutWithCsrfRevokesDurableSession() throws Exception {
        var s=authenticated();
        mvc.perform(post("/mvc/logout").session(s).with(csrf())).andExpect(status().is3xxRedirection());
        assertTrue(s.isInvalid()); verify(auth).logout("Bearer access","refresh");
    }
    @Test void accountImportIsAdminOnlyAndRequiresCsrf() throws Exception {
        var session=authenticated();
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(new AuthSessionService.ActivePrincipal("officer","ROLE_EXAM_OFFICER")));
        mvc.perform(get("/mvc/users/import").session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/mvc/users/import/template").session(session)).andExpect(status().isForbidden());
        mvc.perform(post("/mvc/users/import/apply").session(session).with(csrf()).param("token","x").param("confirmed","true"))
                .andExpect(status().isForbidden());
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(new AuthSessionService.ActivePrincipal("admin","ROLE_ADMIN")));
        mvc.perform(post("/mvc/users/import/apply").session(session).param("token","x").param("confirmed","true"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/mvc/users/import").session(session)).andExpect(status().isOk());
    }

}
