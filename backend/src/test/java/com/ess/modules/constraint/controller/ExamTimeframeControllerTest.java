package com.ess.modules.constraint.controller;

import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.constraint.dto.CurrentSoftPenaltyReportDTO;
import com.ess.modules.constraint.dto.ExamSlotConfigDTO;
import com.ess.modules.constraint.dto.ExamTimeframeConfigDTO;
import com.ess.modules.constraint.dto.TimeframeCapacityResponseDTO;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.CurrentSoftPenaltyReportService;
import com.ess.modules.constraint.service.ExamTimeframeService;
import com.ess.modules.solver.optimizer.SubjectClusteringService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.schedule.ScheduleConstraintMvcController;
import com.ess.mvc.schedule.ScheduleSoftPenaltyMvcController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(ExamTimeframeControllerTest.Config.class)
@WebAppConfiguration
class ExamTimeframeControllerTest {

    @org.springframework.boot.test.context.TestConfiguration @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, ScheduleConstraintMvcController.class, ScheduleSoftPenaltyMvcController.class})
    static class Config {
        @Bean AuthService authService(){return mock(AuthService.class);}
        @Bean AuthSessionService authSessions(){return mock(AuthSessionService.class);}
        @Bean ConstraintConfigService constraints(){return mock(ConstraintConfigService.class);}
        @Bean ExamTimeframeService timeframe(){return mock(ExamTimeframeService.class);}
        @Bean SubjectClusteringService clustering(){return mock(SubjectClusteringService.class);}
        @Bean CurrentSoftPenaltyReportService softReports(){return mock(CurrentSoftPenaltyReportService.class);}
        @Bean MaintenanceModeFilter maintenance(){return new MaintenanceModeFilter();}
        @Bean RateLimitingFilter rateLimiter(){return new RateLimitingFilter();}
    }

    @Autowired private WebApplicationContext context;
    @Autowired private AuthSessionService authSessions;
    @Autowired private ExamTimeframeService timeframeService;
    @Autowired private CurrentSoftPenaltyReportService softReports;
    private MockMvc mockMvc;

    @BeforeEach void setup(){
        reset(authSessions,timeframeService,softReports);
        mockMvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private MockHttpSession authenticated(String role) {
        when(authSessions.authenticateAccess("access")).thenReturn(Optional.of(new AuthSessionService.ActivePrincipal("demo",role)));
        var session = new MockHttpSession(context.getServletContext());
        session.setAttribute(MvcSessionAuthenticationFilter.class.getName()+".tokens",
                TokenDTO.builder().accessToken("access").refreshToken("refresh").build());
        return session;
    }

    private MockHttpServletRequestBuilder validForm(String role, String excluded) {
        var form=post("/mvc/constraints/timeframe").session(authenticated(role)).with(csrf())
                .param("startDate","2026-06-10").param("endDate","2026-06-14")
                .param("requiredSlots","1").param("excluded",excluded);
        String[] times={"07:30","09:30","13:30","15:30"};
        for(int i=0;i<4;i++){
            String prefix="slots["+i+"].";
            form.param(prefix+"slotNumber",String.valueOf(i+1)).param(prefix+"label","Ca "+(i+1))
                .param(prefix+"startTime",times[i]).param(prefix+"durationMinutes","90")
                .param(prefix+"bufferMinutes","20").param(prefix+"enabled","true");
        }
        return form;
    }

    @Test void adminCanReadNativeTimeframe() throws Exception {
        when(timeframeService.getCurrentTimeframe()).thenReturn(null);
        mockMvc.perform(get("/mvc/constraints/timeframe").session(authenticated("ADMIN")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/schedule/timeframe"))
                .andExpect(model().attribute("officer",false));
        verify(timeframeService).getCurrentTimeframe();
    }

    @Test void nativeTimeframeModelPreservesHourAndMinute() throws Exception {
        var slot=ExamSlotConfigDTO.builder().slotNumber(1).label("Ca 1").startTime(LocalTime.of(7,30))
                .durationMinutes(90).bufferMinutes(20).enabled(true).build();
        var cfg=ExamTimeframeConfigDTO.builder().slots(List.of(slot)).build();
        var response=TimeframeCapacityResponseDTO.builder().config(cfg).build();
        when(timeframeService.getCurrentTimeframe()).thenReturn(response);
        var mv=mockMvc.perform(get("/mvc/constraints/timeframe").session(authenticated("ADMIN")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/schedule/timeframe"))
                .andExpect(model().attribute("timeframe",cfg)).andReturn().getModelAndView();
        var modelCfg=(ExamTimeframeConfigDTO)mv.getModel().get("timeframe");
        assertEquals(LocalTime.of(7,30),modelCfg.getSlots().getFirst().getStartTime());
        assertEquals("07:30",modelCfg.getSlots().getFirst().getStartTime().toString());
    }

    @Test void adminCannotUpdateTimeframe() throws Exception {
        mockMvc.perform(validForm("ADMIN","")).andExpect(status().isForbidden());
        verifyNoInteractions(timeframeService);
    }

    @Test void studentCannotReadOrUpdateTimeframe() throws Exception {
        mockMvc.perform(get("/mvc/constraints/timeframe").session(authenticated("STUDENT")))
                .andExpect(status().isForbidden());
        mockMvc.perform(validForm("STUDENT","")).andExpect(status().isForbidden());
        verifyNoInteractions(timeframeService);
    }

    @Test void teacherCannotReadOrUpdateTimeframe() throws Exception {
        mockMvc.perform(get("/mvc/constraints/timeframe").session(authenticated("TEACHER")))
                .andExpect(status().isForbidden());
        mockMvc.perform(validForm("TEACHER","")).andExpect(status().isForbidden());
        verifyNoInteractions(timeframeService);
    }

    @Test void nativeUpdateRejectsNullExcludedDateEquivalent() throws Exception {
        // Native textarea accepts ISO dates only, not the literal representation of a null JSON array member.
        mockMvc.perform(validForm("EXAM_OFFICER","null")).andExpect(status().isBadRequest())
                .andExpect(view().name("mvc/schedule/timeframe")).andExpect(model().attributeHasErrors("timeframe"));
        verifyNoInteractions(timeframeService);
    }

    @Test void officerCanSaveExactNativeTimeframeAndCsrfIsRequired() throws Exception {
        mockMvc.perform(post("/mvc/constraints/timeframe").session(authenticated("EXAM_OFFICER")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(timeframeService);
        mockMvc.perform(validForm("EXAM_OFFICER","2026-06-12")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/mvc/constraints/timeframe"));
        var captor=ArgumentCaptor.forClass(ExamTimeframeConfigDTO.class);
        verify(timeframeService).saveTimeframe(captor.capture());
        var cfg=captor.getValue();
        assertEquals(LocalDate.of(2026,6,10),cfg.getStartDate());
        assertEquals(LocalDate.of(2026,6,14),cfg.getEndDate());
        assertEquals(List.of(LocalDate.of(2026,6,12)),cfg.getExcludedDates());
        assertEquals(4,cfg.getSlots().size());
        assertEquals(List.of(LocalTime.of(7,30),LocalTime.of(9,30),LocalTime.of(13,30),LocalTime.of(15,30)),
                cfg.getSlots().stream().map(ExamSlotConfigDTO::getStartTime).toList());
    }

    @Test void nativeScoreReportIsStaffOnlyReadOnlyAndNoStore() throws Exception {
        var report=new CurrentSoftPenaltyReportDTO("current",Instant.EPOCH,List.of());
        when(softReports.report(List.of(7L))).thenReturn(report);
        for(String role:List.of("ADMIN","EXAM_OFFICER")) {
            mockMvc.perform(get("/mvc/schedules/7/soft-penalties").session(authenticated(role)))
                    .andExpect(status().isOk()).andExpect(view().name("mvc/schedule/soft-penalties"))
                    .andExpect(header().string("Cache-Control","no-store"))
                    .andExpect(model().attribute("soft",report)).andExpect(model().attribute("scheduleId",7L));
        }
        for(String role:List.of("STUDENT","TEACHER"))
            mockMvc.perform(get("/mvc/schedules/7/soft-penalties").session(authenticated(role)))
                    .andExpect(status().isForbidden());
        mockMvc.perform(get("/mvc/schedules/7/soft-penalties")).andExpect(status().is3xxRedirection());
        verify(softReports,times(2)).report(List.of(7L));
        verifyNoMoreInteractions(softReports);
    }
}
