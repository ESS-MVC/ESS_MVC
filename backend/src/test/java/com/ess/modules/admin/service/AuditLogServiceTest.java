package com.ess.modules.admin.service;

import com.ess.common.dto.PageResponse;
import com.ess.modules.admin.controller.AuditLogController;
import com.ess.modules.admin.dto.AuditDiffPayload;
import com.ess.modules.admin.dto.AuditFilterDTO;
import com.ess.modules.admin.dto.AuditLogDTO;
import com.ess.modules.admin.entity.AuditLog;
import com.ess.modules.admin.repository.AuditLogRepository;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;
import org.hibernate.annotations.Immutable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("[ESS-51][ESS-230] AuditLogService Engine & Immutability Unit Tests")
class AuditLogServiceTest {

    @Mock
    private AuditLogRepository auditLogRepository;

    @Mock
    private UserRepository userRepository;

    private ObjectMapper objectMapper;
    private AuditLogServiceImpl auditLogService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        auditLogService = new AuditLogServiceImpl(auditLogRepository, userRepository, objectMapper);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void searchAuditLogs_queriesDatabaseWithSpecificationAndPagination() {
        AuditLog logEntry = AuditLog.builder()
                .id(1L)
                .userId(10L)
                .action("DRAG_DROP_MOVE")
                .targetEntity("ExamSession#501")
                .beforeStateJson("{\"room\":\"A101\",\"slot\":1}")
                .afterStateJson("{\"room\":\"B201\",\"slot\":2}")
                .ipAddress("127.0.0.1")
                .createdAt(LocalDateTime.of(2026, 12, 16, 10, 30))
                .build();

        when(auditLogRepository.findAll(ArgumentMatchers.<Specification<AuditLog>>any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(logEntry)));

        AuditFilterDTO filter = AuditFilterDTO.builder()
                .userId(10L)
                .action("DRAG_DROP_MOVE")
                .keyword("B201")
                .build();

        PageResponse<AuditLogDTO> result = auditLogService.searchAuditLogs(filter, 0, 20);

        assertEquals(1, result.getItems().size());
        assertEquals(1L, result.getTotalElements());
        assertEquals("DRAG_DROP_MOVE", result.getItems().get(0).getAction());
        verify(auditLogRepository).findAll(ArgumentMatchers.<Specification<AuditLog>>any(), any(Pageable.class));
    }

    @Test
    void getAuditLogs_returnsSortedAuditLogDtos() {
        AuditLog logEntry = AuditLog.builder()
                .id(2L)
                .userId(5L)
                .action("LOCK_SCHEDULE")
                .targetEntity("ExamSchedule#10")
                .ipAddress("192.168.1.50")
                .createdAt(LocalDateTime.of(2026, 12, 16, 11, 0))
                .build();

        when(auditLogRepository.findAll(ArgumentMatchers.<Specification<AuditLog>>any(), any(Sort.class)))
                .thenReturn(List.of(logEntry));

        List<AuditLogDTO> result = auditLogService.getAuditLogs(new AuditFilterDTO());

        assertEquals(1, result.size());
        assertEquals(5L, result.get(0).getUserId());
        assertEquals("192.168.1.50", result.get(0).getIpAddress());
    }

    @Test
    void recordAuditEntry_persistsAppendOnlyRowWithExplicitMetadata() {
        auditLogService.recordAuditEntry(
                10L,
                "LOCK_SCHEDULE",
                "ExamSchedule#2",
                "{\"locked\":false}",
                "{\"locked\":true}",
                "10.0.0.1"
        );

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(captor.capture());
        AuditLog saved = captor.getValue();
        assertNull(saved.getId(), "Append-only insert must always save with null id");
        assertEquals(10L, saved.getUserId());
        assertEquals("LOCK_SCHEDULE", saved.getAction());
        assertEquals("ExamSchedule#2", saved.getTargetEntity());
        assertEquals("10.0.0.1", saved.getIpAddress());
        assertNotNull(saved.getCreatedAt());
    }

    @Test
    void recordAuditEntry_WhenUserIdMissingAndIpBlank_EnrichesFromSecurityAndRequestContext() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("officer_qnu", "N/A", List.of())
        );
        when(userRepository.findByUsername("officer_qnu"))
                .thenReturn(Optional.of(User.builder().id(42L).username("officer_qnu").build()));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "203.113.152.10, 10.0.0.1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        auditLogService.recordAuditEntry(null, "MANUAL_EDIT", "ExamSession#9", "{}", "{\"slot\":2}", "");

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(captor.capture());
        assertEquals(42L, captor.getValue().getUserId());
        assertEquals("203.113.152.10", captor.getValue().getIpAddress());
    }

    @Test
    void recordDiffAudit_WhenFieldsChanged_StoresOnlyChangedFieldsInDiffJson() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin_qnu", "N/A", List.of())
        );
        when(userRepository.findByUsername("admin_qnu"))
                .thenReturn(Optional.of(User.builder().id(7L).username("admin_qnu").build()));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Real-IP", "172.16.0.25");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        when(auditLogRepository.save(any(AuditLog.class))).thenAnswer(inv -> {
            AuditLog entity = inv.getArgument(0);
            entity.setId(99L);
            return entity;
        });

        Map<String, Object> before = new LinkedHashMap<>();
        before.put("roomCode", "A101");
        before.put("timeSlot", 1);
        before.put("subjectCode", "IT3011");

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("roomCode", "B205");
        after.put("timeSlot", 2);
        after.put("subjectCode", "IT3011");

        AuditLogDTO dto = auditLogService.recordDiffAudit("DRAG_DROP_MOVE", "ExamSession#100", before, after);

        assertEquals(99L, dto.getId());
        assertEquals(7L, dto.getUserId());
        assertEquals("172.16.0.25", dto.getIpAddress());
        assertNotNull(dto.getCreatedAt());

        JsonNode beforeNode = objectMapper.readTree(dto.getBeforeStateJson());
        JsonNode afterNode = objectMapper.readTree(dto.getAfterStateJson());
        assertEquals("A101", beforeNode.get("roomCode").asText());
        assertEquals(1, beforeNode.get("timeSlot").asInt());
        assertNull(beforeNode.get("subjectCode"), "Unchanged field should be excluded from Diff JSON");

        assertEquals("B205", afterNode.get("roomCode").asText());
        assertEquals(2, afterNode.get("timeSlot").asInt());
        assertNull(afterNode.get("subjectCode"), "Unchanged field should be excluded from Diff JSON");
    }

    @Test
    void buildDiffJson_IncludesRejectionReasonOnlyInAfterState() throws Exception {
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("status", "PENDING");
        before.put("reviewNote", null);
        before.put("reason", null);

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", "REJECTED");
        after.put("reviewNote", "Thiếu giấy xác nhận minh chứng");
        after.put("reason", "Thiếu giấy xác nhận minh chứng");

        AuditDiffPayload payload = auditLogService.buildDiffJson(before, after);
        JsonNode afterNode = objectMapper.readTree(payload.afterStateJson());
        assertEquals("Thiếu giấy xác nhận minh chứng", afterNode.get("reviewNote").asText());
        assertEquals("Thiếu giấy xác nhận minh chứng", afterNode.get("reason").asText());
    }

    @Test
    void buildDiffJson_WhenBeforeStateIsNull_RecordsFullCreationAfterSnapshot() throws Exception {
        Map<String, Object> after = Map.of("scheduleId", 10, "status", "QUEUED");

        AuditDiffPayload payload = auditLogService.buildDiffJson(null, after);

        assertNull(payload.beforeStateJson());
        JsonNode afterNode = objectMapper.readTree(payload.afterStateJson());
        assertEquals(10, afterNode.get("scheduleId").asInt());
        assertEquals("QUEUED", afterNode.get("status").asText());
    }

    @Test
    void buildDiffJson_WhenAfterStateIsNull_RecordsFullBeforeSnapshot() throws Exception {
        Map<String, Object> before = Map.of("roomCode", "A101", "status", "ACTIVE");

        AuditDiffPayload payload = auditLogService.buildDiffJson(before, null);

        assertNull(payload.afterStateJson());
        JsonNode beforeNode = objectMapper.readTree(payload.beforeStateJson());
        assertEquals("A101", beforeNode.get("roomCode").asText());
    }

    @Test
    void extractClientIp_FollowsProxyHeaderPrecedenceAndFallsBackToSystem() {
        MockHttpServletRequest xffRequest = new MockHttpServletRequest();
        xffRequest.addHeader("X-Forwarded-For", "198.51.100.7, 10.0.0.2");
        xffRequest.addHeader("X-Real-IP", "172.16.1.1");
        xffRequest.setRemoteAddr("127.0.0.1");
        assertEquals("198.51.100.7", auditLogService.extractClientIp(xffRequest));

        MockHttpServletRequest realIpRequest = new MockHttpServletRequest();
        realIpRequest.addHeader("X-Real-IP", "172.16.1.9");
        realIpRequest.setRemoteAddr("127.0.0.1");
        assertEquals("172.16.1.9", auditLogService.extractClientIp(realIpRequest));

        MockHttpServletRequest remoteOnly = new MockHttpServletRequest();
        remoteOnly.setRemoteAddr("192.168.10.12");
        assertEquals("192.168.10.12", auditLogService.extractClientIp(remoteOnly));

        assertEquals("SYSTEM", auditLogService.extractClientIp(null));
    }

    @Test
    @DisplayName("[P2] extractClientIp ignores spoofed forwarded headers from untrusted remote clients")
    void extractClientIp_WhenRemoteNotTrustedProxy_IgnoresForwardedHeaders() {
        MockHttpServletRequest directClient = new MockHttpServletRequest();
        directClient.setRemoteAddr("198.51.100.55");
        directClient.addHeader("X-Forwarded-For", "1.2.3.4");
        directClient.addHeader("X-Real-IP", "5.6.7.8");

        assertEquals("198.51.100.55", auditLogService.extractClientIp(directClient));
    }

    @Test
    @DisplayName("[P2] extractClientIp rejects overly long or malformed forwarded header and stays within 50 chars")
    void extractClientIp_WhenTrustedProxySendsMalformedOrOversizedHeader_FallsBackToValidRemoteAddr() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "A".repeat(120));
        request.addHeader("X-Real-IP", "not-an-ip-address; DROP TABLE audit_logs;");

        String ip = auditLogService.extractClientIp(request);

        assertEquals("127.0.0.1", ip);
        assertTrue(ip.length() <= 50);
    }

    @Test
    @DisplayName("[P2] recordAuditEntry sanitizes oversized explicit IP and uses REQUIRES_NEW transaction isolation")
    void recordAuditEntry_SanitizesOversizedIpAndUsesRequiresNewPropagation() throws Exception {
        auditLogService.recordAuditEntry(10L, "DRAG_DROP_MOVE", "ExamSession#1", "{}", "{}", "X".repeat(120));

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(captor.capture());
        assertEquals("SYSTEM", captor.getValue().getIpAddress(),
                "Invalid or oversized IP must fall back to SYSTEM instead of storing raw garbage");

        Method recordDiffMethod = AuditLogServiceImpl.class.getMethod(
                "recordDiffAudit", String.class, String.class, Object.class, Object.class);
        org.springframework.transaction.annotation.Transactional tx =
                recordDiffMethod.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertNotNull(tx);
        assertEquals(org.springframework.transaction.annotation.Propagation.REQUIRES_NEW, tx.propagation());
    }

    @Test
    @DisplayName("[P2] extractClientIp supports custom trusted proxy config and strict IPv6 validation")
    void extractClientIp_SupportsCustomTrustedProxiesAndIpv6Validation() {
        auditLogService.setTrustedProxies("10.0.0.5, 2001:db8::1");

        MockHttpServletRequest ipv6Forwarded = new MockHttpServletRequest();
        ipv6Forwarded.setRemoteAddr("10.0.0.5");
        ipv6Forwarded.addHeader("X-Forwarded-For", "2001:db8::42");
        assertEquals("2001:db8::42", auditLogService.extractClientIp(ipv6Forwarded));

        MockHttpServletRequest malformedIpv6 = new MockHttpServletRequest();
        malformedIpv6.setRemoteAddr("2001:db8::1");
        malformedIpv6.addHeader("X-Forwarded-For", ":1:2:3:4:5:6:7");
        malformedIpv6.addHeader("X-Real-IP", "2001:db8:0:0:0:0:0:99999");
        assertEquals("2001:db8::1", auditLogService.extractClientIp(malformedIpv6));

        MockHttpServletRequest ipv4Mapped = new MockHttpServletRequest();
        ipv4Mapped.setRemoteAddr("10.0.0.5");
        ipv4Mapped.addHeader("X-Forwarded-For", "::ffff:192.168.0.1");
        assertEquals("::ffff:192.168.0.1", auditLogService.extractClientIp(ipv4Mapped));

        auditLogService.setTrustedProxies(" ");
        MockHttpServletRequest noTrustedProxies = new MockHttpServletRequest();
        noTrustedProxies.setRemoteAddr("127.0.0.1");
        noTrustedProxies.addHeader("X-Forwarded-For", "203.113.152.10");
        assertEquals("127.0.0.1", auditLogService.extractClientIp(noTrustedProxies));
    }

    @Test
    void recordDiffAudit_WhenNoSecurityAndNoHttpRequest_FallsBackToSystemMetadata() {
        when(auditLogRepository.save(any(AuditLog.class))).thenAnswer(inv -> inv.getArgument(0));

        AuditLogDTO dto = auditLogService.recordDiffAudit(
                "SYSTEM_BACKUP", "Database#ESS", null, Map.of("file", "backup.sql"));

        assertEquals(0L, dto.getUserId());
        assertEquals("SYSTEM", dto.getIpAddress());
        assertNotNull(dto.getCreatedAt());
    }

    @Test
    void auditLogEntity_EnforcesImmutableAnnotationAndBlocksUpdateAndRemoveHooks() throws Exception {
        assertTrue(AuditLog.class.isAnnotationPresent(Immutable.class),
                "AuditLog entity must be annotated with Hibernate @Immutable");

        AuditLog log = AuditLog.builder().id(1L).userId(1L).action("LOCK_SCHEDULE").targetEntity("ExamSchedule#1").build();

        Method preUpdate = Arrays.stream(AuditLog.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(PreUpdate.class))
                .findFirst()
                .orElseThrow(() -> new AssertionError("AuditLog must define @PreUpdate immutability guard"));
        preUpdate.setAccessible(true);
        InvocationTargetException updateEx = assertThrows(InvocationTargetException.class, () -> preUpdate.invoke(log));
        assertInstanceOf(UnsupportedOperationException.class, updateEx.getCause());

        Method preRemove = Arrays.stream(AuditLog.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(PreRemove.class))
                .findFirst()
                .orElseThrow(() -> new AssertionError("AuditLog must define @PreRemove immutability guard"));
        preRemove.setAccessible(true);
        InvocationTargetException removeEx = assertThrows(InvocationTargetException.class, () -> preRemove.invoke(log));
        assertInstanceOf(UnsupportedOperationException.class, removeEx.getCause());
    }

    @Test
    void auditLogRepository_ExposesStrictlyAppendOnlyAndReadMethodsWithoutAnyDeleteMethod() {
        List<String> deleteMethods = Arrays.stream(AuditLogRepository.class.getMethods())
                .map(Method::getName)
                .filter(name -> name.toLowerCase().contains("delete") || name.toLowerCase().contains("remove"))
                .toList();

        assertTrue(deleteMethods.isEmpty(),
                "AuditLogRepository MUST NOT expose any delete/remove methods (INSERT ONLY): found " + deleteMethods);
    }

    @Test
    void auditLogController_ExposesNoPutPatchDeleteOrPostEndpoints() {
        List<String> mutatingMethods = Arrays.stream(AuditLogController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(PutMapping.class)
                        || m.isAnnotationPresent(PatchMapping.class)
                        || m.isAnnotationPresent(DeleteMapping.class)
                        || m.isAnnotationPresent(PostMapping.class))
                .map(Method::getName)
                .toList();

        assertTrue(mutatingMethods.isEmpty(),
                "AuditLogController MUST remain strictly read-only: found " + mutatingMethods);
    }
}
