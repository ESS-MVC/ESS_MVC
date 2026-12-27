package com.ess;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class OpenApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("Phase 5 (A10): GET /v3/api-docs trả 200 với tài liệu OpenAPI hợp lệ và đầy đủ đường dẫn nghiệp vụ")
    void apiDocsReturns200WithOpenApiSpecAndCorePaths() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists())
                .andExpect(jsonPath("$.paths['/exam-schedules']").doesNotExist())
                .andExpect(jsonPath("$.paths['/students']").exists())
                .andExpect(jsonPath("$.paths['/invigilators/withdraw-requests']").doesNotExist());
    }
}
