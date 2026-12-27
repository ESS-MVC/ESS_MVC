package com.ess.mvc;

import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.admin.service.SystemAdminService;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.mvc.admin.MvcAdminPageAdvice;
import com.ess.mvc.admin.MvcBackupController;
import java.io.OutputStream;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.test.util.AopTestUtils;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(MvcBackupDownloadSecurityTest.Config.class)
@WebAppConfiguration
class MvcBackupDownloadSecurityTest {
    @Configuration @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class,MvcBackupController.class,MvcAdminPageAdvice.class})
    static class Config {
        @Bean AuthService authService(){return mock(AuthService.class);}
        @Bean AuthSessionService authSessionService(){return mock(AuthSessionService.class);}
        // SystemAdminService carries @PersistenceContext even when it is a mock.
        // Resolve its injection with a mock factory; no DB or JPA provider is started.
        @Bean EntityManagerFactory entityManagerFactory(){return mock(EntityManagerFactory.class);}
        @Bean SystemAdminService backups(){return mock(SystemAdminService.class);}
        @Bean MaintenanceModeFilter maintenance(){return new MaintenanceModeFilter();}
        @Bean RateLimitingFilter rateLimiter(){return new RateLimitingFilter();}
    }
    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired SystemAdminService backups;
    private SystemAdminService backupMock;
    MockMvc mvc;
    @BeforeEach void setup() {
        // Keep actual method-security advice on the bean used by the controller,
        // while stubbing/verifying only its Mockito target.
        backupMock=AopTestUtils.getUltimateTargetObject(backups);
        reset(sessions,backupMock);
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }
    MockHttpSession authenticated(String role) {
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(new AuthSessionService.ActivePrincipal("demo",role)));
        var s=new MockHttpSession(context.getServletContext());
        s.setAttribute(MvcSessionAuthenticationFilter.TOKEN_ATTRIBUTE,TokenDTO.builder().accessToken("access").refreshToken("refresh").build());
        return s;
    }
    @ParameterizedTest
    @ValueSource(strings={"ROLE_TEACHER","ROLE_STUDENT","ROLE_EXAM_OFFICER"})
    void nonAdminCannotReadManagedSql(String role) throws Exception {
        mvc.perform(get("/mvc/admin/backups/7/download").session(authenticated(role)))
            .andExpect(status().isForbidden()).andExpect(view().name("mvc/admin/operation-result"));
        verifyNoInteractions(backupMock);
    }
    @Test void anonymousNeverOpensManagedFile() throws Exception {
        mvc.perform(get("/mvc/admin/backups/7/download")).andExpect(status().is3xxRedirection());
        verifyNoInteractions(backupMock);
    }
    @Test void adminStreamsExactVerifiedBytes() throws Exception {
        byte[] sample={1,2,3};
        var artifact=mock(SystemAdminService.VerifiedBackupDownload.class);
        when(artifact.fileName()).thenReturn("backup_ess_20261227_120000.sql");
        when(artifact.size()).thenReturn(3L);
        doAnswer(i->{i.<OutputStream>getArgument(0).write(sample);return null;}).when(artifact).writeTo(any());
        when(backupMock.openVerifiedDownload(7L)).thenReturn(artifact);
        mvc.perform(get("/mvc/admin/backups/7/download").session(authenticated("ROLE_ADMIN")))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(content().bytes(sample));
        verify(backupMock).openVerifiedDownload(7L);
        verify(artifact).close();
    }
    @Test void adminRestoreWithoutCsrfStillRejected() throws Exception {
        mvc.perform(post("/mvc/admin/backups/7/restore").session(authenticated("ROLE_ADMIN")))
            .andExpect(status().isForbidden());
        verifyNoInteractions(backupMock);
    }
}
