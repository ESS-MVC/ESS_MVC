package com.ess.modules.auth.controller;

import com.ess.config.JwtAuthenticationFilter;
import com.ess.config.JwtTokenProvider;
import com.ess.config.SecurityConfig;
import com.ess.modules.auth.service.UserService;
import com.ess.modules.auth.service.AuthSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(UserController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
@AutoConfigureMockMvc
class UserControllerTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private AuthSessionService authSessions;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserService userService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanCombineFacultyWithLegacyFiltersAndPaging() throws Exception {
        var page = PageRequest.of(1, 2, Sort.by("id").descending());
        when(userService.getUsersInFaculty("TEACHER", "Exam", "cntt", page)).thenReturn(Page.empty(page));
        mockMvc.perform(get("/users").param("facultyCode", "cntt").param("role", "TEACHER")
                        .param("keyword", "Exam").param("page", "1").param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.number").value(1));
        verify(userService).getUsersInFaculty("TEACHER", "Exam", "cntt", page);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void invalidPageOrSizeReturns400BeforeQueryingUsers() throws Exception {
        mockMvc.perform(get("/users").param("page", "-1").param("size", "1"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
        mockMvc.perform(get("/users").param("page", "0").param("size", "0"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
        verifyNoInteractions(userService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void unknownFacultyReturns400InExistingErrorEnvelope() throws Exception {
        when(userService.getUsersInFaculty(eq(null), eq(null), eq("unmapped"), any()))
                .thenThrow(new com.ess.common.exception.BusinessException("Mã khoa không hợp lệ"));
        mockMvc.perform(get("/users").param("facultyCode", "unmapped"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    void officerCanStillUseLegacyKeywordAndRoleListingWithoutFaculty() throws Exception {
        var page = PageRequest.of(0, 10, Sort.by("id").descending());
        when(userService.getAllUsers("STUDENT", "Exam", page)).thenReturn(Page.empty(page));
        mockMvc.perform(get("/users").param("facultyCode", "  ").param("keyword", "Exam")
                        .param("role", "STUDENT"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));
        verify(userService).getAllUsers("STUDENT", "Exam", page);
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    void officerCannotUseNewFacultyFilter() throws Exception {
        mockMvc.perform(get("/users").param("facultyCode", "cntt")).andExpect(status().isForbidden());
        verifyNoInteractions(userService);
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void studentCannotEnumerateFacultyAccounts() throws Exception {
        mockMvc.perform(get("/users").param("facultyCode", "cntt")).andExpect(status().isForbidden());
        verifyNoInteractions(userService);
    }

    @Test
    @WithMockUser(username = "admin", roles = "ADMIN")
    void resetPassword_WhenPasswordTooShort_ShouldReturnHttp400() throws Exception {
        mockMvc.perform(post("/users/5/reset-password")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPassword\":\"123\"}"))
                .andExpect(status().isBadRequest());

        verify(userService, never()).resetPassword(eq(5L), any());
    }

    @Test
    @WithMockUser(username = "admin", roles = "ADMIN")
    void resetPassword_WhenBodyOmitted_ShouldReturnHttp400() throws Exception {
        mockMvc.perform(post("/users/5/reset-password").with(csrf()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(userService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void resetPassword_WhenFieldMissingOrBlank_ShouldReturnHttp400() throws Exception {
        for (String body : new String[]{"{}", "{\"newPassword\":null}", "{\"newPassword\":\"      \"}"}) {
            mockMvc.perform(post("/users/5/reset-password").with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(userService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void resetPassword_WhenExplicitValue_ShouldCallService() throws Exception {
        mockMvc.perform(post("/users/5/reset-password").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPassword\":\"SyntheticNew#2026\"}"))
                .andExpect(status().isOk());
        verify(userService).resetPassword(5L, "SyntheticNew#2026");
    }
}
