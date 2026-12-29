package com.ess.modules.admin.controller;

import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.admin.service.SystemAdminService;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.admin.MvcAdminPageAdvice;
import com.ess.mvc.admin.MvcBackupController;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(SystemAdminControllerTest.Config.class)
@WebAppConfiguration
class SystemAdminControllerTest {
    private static final String BACKUPS = "/mvc/admin/backups";
    private static final String UPLOAD = BACKUPS + "/restore/upload";
    private static final String ACTOR = "qa-admin";
    private static final String PASSWORD = "fixture-password";
    private static final String CONFIRMATION = "CONFIRM_RESTORE";

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, MvcBackupController.class, MvcAdminPageAdvice.class})
    static class Config {
        @Bean AuthService auth() { return mock(AuthService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean EntityManagerFactory entityManagerFactory() { return mock(EntityManagerFactory.class); }
        @Bean SystemAdminService backups() { return mock(SystemAdminService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
    }

    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired SystemAdminService backupBean;
    private SystemAdminService backups;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        backups = AopTestUtils.getUltimateTargetObject(backupBean);
        reset(sessions, backups);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void controllerRequiresAdminRoleAndRestoreRequiresCsrf() throws Exception {
        var auth = MvcBackupController.class.getAnnotation(PreAuthorize.class);
        assertNotNull(auth);
        assertEquals("hasRole('ADMIN')", auth.value());

        var officer = authenticated("EXAM_OFFICER");
        mvc.perform(get(BACKUPS).session(officer))
                .andExpect(status().isForbidden())
                .andExpect(view().name("mvc/admin/operation-result"))
                .andExpect(model().attribute("accessDenied", true));
        mvc.perform(multipart(UPLOAD).file(sqlFile()).session(officer).with(csrf())
                        .param("adminPassword", PASSWORD).param("confirmationToken", CONFIRMATION))
                .andExpect(status().isForbidden())
                .andExpect(model().attribute("accessDenied", true));

        mvc.perform(multipart(UPLOAD).file(sqlFile()).session(authenticated("ADMIN"))
                        .param("adminPassword", PASSWORD).param("confirmationToken", CONFIRMATION))
                .andExpect(status().isForbidden());
        verifyNoInteractions(backups);
    }

    @Test
    void restoreDatabaseRejectsInvalidExtension() throws Exception {
        var badFile = new MockMultipartFile("file", "invalid.txt", "text/plain",
                "not SQL".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart(UPLOAD).file(badFile).session(authenticated("ADMIN")).with(csrf())
                        .param("adminPassword", PASSWORD).param("confirmationToken", CONFIRMATION))
                .andExpect(status().isBadRequest())
                .andExpect(view().name("mvc/admin/operation-result"))
                .andExpect(model().attribute("success", false));
        verify(backups).isMaintenanceMode();
        verifyNoMoreInteractions(backups);
    }

    @Test
    void restoreDatabaseRejectsEmptyFile() throws Exception {
        var emptyFile = new MockMultipartFile("file", "backup.sql", "application/sql", new byte[0]);

        mvc.perform(multipart(UPLOAD).file(emptyFile).session(authenticated("ADMIN")).with(csrf())
                        .param("adminPassword", PASSWORD).param("confirmationToken", CONFIRMATION))
                .andExpect(status().isBadRequest())
                .andExpect(view().name("mvc/admin/operation-result"))
                .andExpect(model().attribute("success", false));
        verify(backups).isMaintenanceMode();
        verifyNoMoreInteractions(backups);
    }

    @Test
    void restoreDatabaseDelegatesToSafeRestorePipelineAndRemovesStagedUpload() throws Exception {
        var staged = new AtomicReference<Path>();
        var upload = sqlFile();
        doAnswer(invocation -> {
            Path path = invocation.getArgument(0, File.class).toPath();
            staged.set(path);
            assertArrayEquals(upload.getBytes(), Files.readAllBytes(path));
            assertNotEquals("backup.sql", path.getFileName().toString());
            return null;
        }).when(backups).restoreFromUploadedSql(any(File.class), eq("backup.sql"), eq(ACTOR),
                eq(PASSWORD), eq(CONFIRMATION));

        mvc.perform(multipart(UPLOAD).file(upload).session(authenticated("ADMIN")).with(csrf())
                        .param("adminPassword", PASSWORD).param("confirmationToken", CONFIRMATION))
                .andExpect(status().isOk())
                .andExpect(view().name("mvc/admin/operation-result"))
                .andExpect(model().attribute("success", true))
                .andExpect(model().attributeDoesNotExist("adminPassword", "confirmationToken"));
        verify(backups).restoreFromUploadedSql(any(File.class), eq("backup.sql"), eq(ACTOR),
                eq(PASSWORD), eq(CONFIRMATION));
        verifyNoMoreInteractions(backups);
        assertNotNull(staged.get());
        assertFalse(Files.exists(staged.get()), "The staging file must be removed after handing off to restore");
    }

    private MockMultipartFile sqlFile() {
        return new MockMultipartFile("file", "backup.sql", "application/sql",
                "SELECT 1;".getBytes(StandardCharsets.UTF_8));
    }

    private MockHttpSession authenticated(String role) {
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(
                new AuthSessionService.ActivePrincipal(ACTOR, "ROLE_" + role)));
        var session = new MockHttpSession(context.getServletContext());
        session.setAttribute(MvcSessionAuthenticationFilter.class.getName() + ".tokens",
                TokenDTO.builder().accessToken("access").refreshToken("refresh").build());
        return session;
    }
}
