package com.ess.modules.lecturer.controller;

import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.lecturer.dto.FacultyDTO;
import com.ess.modules.lecturer.entity.Faculty;
import com.ess.modules.lecturer.repository.FacultyRepository;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.catalog.CatalogMvcAdvice;
import com.ess.mvc.catalog.FacultyCatalogController;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Sort;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(FacultyControllerTest.Config.class)
@WebAppConfiguration
class FacultyControllerTest {
    @TestConfiguration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, CatalogMvcAdvice.class, FacultyCatalogController.class, FacultyService.class})
    static class Config {
        @Bean AuthService authService() { return mock(AuthService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
        @Bean FacultyRepository faculties() { return mock(FacultyRepository.class); }
    }

    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired FacultyRepository faculties;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        reset(sessions, faculties);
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

    @Test
    void getFacultiesReturnsSharedDatabaseCatalogOnlyToStaff() throws Exception {
        Sort byId = Sort.by(Sort.Direction.ASC, "id");
        when(faculties.findAll(byId)).thenReturn(List.of(
                Faculty.builder().id(1L).code("CNTT").name("Công nghệ Thông tin").build(),
                Faculty.builder().id(3L).code("KTKT").name("Kinh tế & Kế toán").build()));

        mvc.perform(get("/mvc/catalog/faculties"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrlPattern("**/mvc/login"));
        verifyNoInteractions(faculties);

        for (String role : List.of("TEACHER", "STUDENT")) {
            mvc.perform(get("/mvc/catalog/faculties").session(session(role)))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(faculties);

        for (String role : List.of("ADMIN", "EXAM_OFFICER")) {
            var result = mvc.perform(get("/mvc/catalog/faculties").session(session(role)))
                    .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/faculties")).andReturn();
            @SuppressWarnings("unchecked")
            var rows = (List<FacultyDTO>) result.getModelAndView().getModel().get("rows");
            assertThat(rows).hasSize(2);
            assertThat(rows.get(1).getCode()).isEqualTo("KTKT");
            assertThat(rows.get(1).getName()).isEqualTo("Kinh tế & Kế toán");
        }
        verify(faculties, times(2)).findAll(byId);
        verifyNoMoreInteractions(faculties);
    }
}
