package com.ess.modules.schedule.controller;

import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.schedule.service.*;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.schedule.ScheduleSeatingMvcController;
import com.ess.mvc.schedule.ScheduleMvcExceptionHandler;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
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

@SpringJUnitConfig(NativeSeatingMvcTestSupport.Config.class)
@WebAppConfiguration
abstract class NativeSeatingMvcTestSupport {
    @org.springframework.boot.test.context.TestConfiguration @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, ScheduleSeatingMvcController.class, ScheduleMvcExceptionHandler.class})
    static class Config {
        @Bean AuthService authService(){return mock(AuthService.class);}
        @Bean AuthSessionService authSessionService(){return mock(AuthSessionService.class);}
        @Bean MaintenanceModeFilter maintenance(){return new MaintenanceModeFilter();}
        @Bean RateLimitingFilter rateLimiter(){return new RateLimitingFilter();}
        @Bean ExamScheduleService schedules(){return mock(ExamScheduleService.class);}
        @Bean ScheduleEditPolicy policy(){return new ScheduleEditPolicy();}
        @Bean ScheduleExportService export(){return mock(ScheduleExportService.class);}
    }
    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @org.springframework.test.context.bean.override.mockito.MockitoBean SeatingRollCallService seatingRollCallService;
    @Autowired ScheduleExportService scheduleExportService;
    @Autowired ExamScheduleService examScheduleService;
    MockMvc mockMvc;
    @BeforeEach void setUpMvc(){
        reset(sessions, seatingRollCallService, scheduleExportService, examScheduleService);
        mockMvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }
    MockHttpSession actor(String role) {
        var s=new MockHttpSession(context.getServletContext());
        s.setAttribute("com.ess.mvc.MvcSessionAuthenticationFilter.tokens",TokenDTO.builder().accessToken("access-"+role).refreshToken("refresh").build());
        when(sessions.authenticateAccess("access-"+role)).thenReturn(Optional.of(new AuthSessionService.ActivePrincipal("qa-"+role,"ROLE_"+role)));
        return s;
    }
}
