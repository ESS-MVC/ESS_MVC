package com.ess.common.exception;

import com.ess.common.dto.ApiResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @RestController
    static class SampleController {
        @GetMapping("/audit-logs")
        public String listAuditLogs() {
            return "ok";
        }

        @GetMapping("/missing-resource")
        public String missingResource() throws NoResourceFoundException {
            throw new NoResourceFoundException(HttpMethod.GET, "/missing-resource");
        }
    }

    @Test
    void handleGeneralExceptionDoesNotLeakInternalDetails() {
        Exception internal = new RuntimeException("SQLSyntaxErrorException: Table 'exam_scheduling.secret' error");

        ResponseEntity<ApiResponse<Void>> response = handler.handleGeneralException(internal);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertNotNull(response.getBody());
        assertFalse(response.getBody().isSuccess());
        assertFalse(response.getBody().getMessage().contains("SQLSyntaxErrorException"));
        assertFalse(response.getBody().getMessage().contains("secret"));
    }

    @Test
    void missingRouteReturns404AndUnsupportedMethodReturns405() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new SampleController())
                .setControllerAdvice(handler)
                .build();

        mockMvc.perform(get("/missing-resource"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false));

        mockMvc.perform(put("/audit-logs"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.success").value(false));

        mockMvc.perform(delete("/audit-logs"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.success").value(false));
    }
}
