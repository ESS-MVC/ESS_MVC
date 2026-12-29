package com.ess;

import com.ess.mvc.schedule.ScheduleMatrixController;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class OpenApiIntegrationTest {

    private static final List<String> RETIRED = List.of("/faculties", "/rooms", "/subjects", "/master-data",
            "/lecturers", "/invigilators", "/students", "/student", "/reports", "/notifications",
            "/account/password", "/auth", "/users", "/audit-logs", "/admin",
            "/exam-schedules", "/constraints", "/invigilator-duty/withdraw-requests");
    private static final Set<String> DIRECT_IMPORTS = Set.of("/mvc/catalog/rooms/import",
            "/mvc/catalog/subjects/import", "/mvc/catalog/lecturers/import");
    private static final String NATIVE_MOVE = "/mvc/schedules/{scheduleId}/move-data";

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper mapper;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping handlers;

    @Test
    @DisplayName("OpenAPI documents valid paths and no retired REST or direct import mapping")
    void apiDocsReturns200WithOpenApiSpecAndCorePaths() throws Exception {
        var response = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists())
                .andReturn().getResponse();
        var paths = mapper.readTree(response.getContentAsString()).path("paths");
        assertTrue(paths.isObject(), "OpenAPI paths must be a JSON object");
        paths.fieldNames().forEachRemaining(path -> {
            assertFalse(retired(path), "Retired legacy route remains documented: " + path);
            if (DIRECT_IMPORTS.contains(path)) {
                assertFalse(paths.path(path).has("post"), "Direct import POST remains documented: " + path);
            }
        });
        // springdoc can exclude HTML @Controller mappings. If it includes the native JSON
        // action, its POST contract must still be present. Actual MVC mapping is checked below.
        if (paths.has(NATIVE_MOVE)) {
            assertTrue(paths.path(NATIVE_MOVE).has("post"));
        }
    }

    @Test
    void actualMvcMappingsRetireRestAndDirectImportButRetainStagingAndNativeJsonDrag() throws Exception {
        for (var entry : handlers.getHandlerMethods().entrySet()) {
            var mapping = entry.getKey();
            for (String path : mapping.getPatternValues()) {
                assertFalse(retired(path), "Retired handler registered: " + path + " " + entry.getValue());
                if (DIRECT_IMPORTS.contains(path)) {
                    var methods = mapping.getMethodsCondition().getMethods();
                    assertFalse(methods.isEmpty() || methods.contains(RequestMethod.POST),
                            "Direct import still accepts POST: " + path);
                }
            }
        }
        var nativeMove = handler(NATIVE_MOVE, RequestMethod.POST);
        assertEquals(ScheduleMatrixController.class, nativeMove.getBeanType());
        assertEquals("moveData", nativeMove.getMethod().getName());
        assertNotNull(nativeMove.getMethodAnnotation(ResponseBody.class));
        assertEquals(ResponseEntity.class, nativeMove.getMethod().getReturnType());
        handler("/mvc/schedules/{scheduleId}/move", RequestMethod.POST);
        handler("/mvc/login", RequestMethod.POST);
        handler("/mvc/logout", RequestMethod.POST);
        handler("/mvc/catalog/{module}/import/preview", RequestMethod.GET);
        for (String verb : List.of("preview", "edit", "apply", "discard")) {
            handler("/mvc/catalog/{module}/import/" + verb, RequestMethod.POST);
        }
        // A no-CSRF request cannot mutate anything, even when the native JSON handler is retained.
        mockMvc.perform(post("/mvc/schedules/1/move-data")).andExpect(status().isForbidden());
    }

    private org.springframework.web.method.HandlerMethod handler(String path, RequestMethod httpMethod) {
        return handlers.getHandlerMethods().entrySet().stream()
                .filter(entry -> entry.getKey().getPatternValues().contains(path))
                .filter(entry -> entry.getKey().getMethodsCondition().getMethods().contains(httpMethod))
                .map(java.util.Map.Entry::getValue)
                .findFirst().orElseThrow(() -> new AssertionError("Missing " + httpMethod + " " + path));
    }

    private static boolean retired(String path) {
        return RETIRED.stream().anyMatch(root -> path.equals(root) || path.startsWith(root + "/"));
    }
}
