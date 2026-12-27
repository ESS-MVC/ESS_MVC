package com.ess.modules.admin.service;

import com.ess.common.dto.PageResponse;
import com.ess.modules.admin.dto.AuditDiffPayload;
import com.ess.modules.admin.dto.AuditFilterDTO;
import com.ess.modules.admin.dto.AuditLogDTO;
import com.ess.modules.admin.entity.AuditLog;
import com.ess.modules.admin.repository.AuditLogRepository;
import com.ess.modules.admin.repository.AuditLogSpecification;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditLogServiceImpl implements AuditLogService {

    private static final String SYSTEM_IP = "SYSTEM";
    private static final Pattern IPV4_PATTERN = Pattern.compile(
            "^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$"
    );
    private static final Pattern IPV6_PATTERN = Pattern.compile(
            "^[0-9a-fA-F:]+$"
    );

    private final AuditLogRepository auditLogRepository;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;

    private Set<String> trustedProxies = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");

    @Value("${app.audit.trusted-proxies:127.0.0.1,::1,0:0:0:0:0:0:0:1}")
    public void setTrustedProxies(String configuredProxies) {
        if (configuredProxies == null || configuredProxies.isBlank()) {
            this.trustedProxies = Set.of();
            return;
        }
        this.trustedProxies = Arrays.stream(configuredProxies.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditLogDTO> getAuditLogs(AuditFilterDTO filter) {
        Sort sort = Sort.by(Sort.Direction.DESC, "createdAt");
        return auditLogRepository.findAll(AuditLogSpecification.withFilter(filter), sort)
                .stream()
                .map(this::toDto)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AuditLogDTO> searchAuditLogs(AuditFilterDTO filter, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        PageRequest pageRequest = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<AuditLog> result = auditLogRepository.findAll(AuditLogSpecification.withFilter(filter), pageRequest);

        return PageResponse.<AuditLogDTO>builder()
                .items(result.getContent().stream().map(this::toDto).toList())
                .page(result.getNumber())
                .size(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(result.getTotalPages())
                .build();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void recordAuditEntry(
            Long userId,
            String action,
            String targetEntity,
            String beforeJson,
            String afterJson,
            String ipAddress
    ) {
        Long resolvedUserId = (userId != null && userId > 0L) ? userId : resolveCurrentUserId();
        String resolvedIp = (ipAddress != null && !ipAddress.isBlank())
                ? sanitizeIp(ipAddress)
                : extractClientIp(resolveCurrentHttpRequest());

        AuditLog entry = AuditLog.builder()
                .id(null)
                .userId(resolvedUserId)
                .action(action != null && !action.isBlank() ? action.trim() : "UNKNOWN_ACTION")
                .targetEntity(targetEntity != null && !targetEntity.isBlank() ? targetEntity.trim() : "System")
                .beforeStateJson(beforeJson)
                .afterStateJson(afterJson)
                .ipAddress(resolvedIp)
                .createdAt(LocalDateTime.now())
                .build();
        auditLogRepository.save(entry);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public AuditLogDTO recordDiffAudit(String action, String targetEntity, Object beforeState, Object afterState) {
        AuditDiffPayload diff = buildDiffJson(beforeState, afterState);
        Long userId = resolveCurrentUserId();
        String clientIp = extractClientIp(resolveCurrentHttpRequest());

        AuditLog entry = AuditLog.builder()
                .id(null)
                .userId(userId)
                .action(action != null && !action.isBlank() ? action.trim() : "UNKNOWN_ACTION")
                .targetEntity(targetEntity != null && !targetEntity.isBlank() ? targetEntity.trim() : "System")
                .beforeStateJson(diff.beforeStateJson())
                .afterStateJson(diff.afterStateJson())
                .ipAddress(clientIp)
                .createdAt(LocalDateTime.now())
                .build();

        AuditLog saved = auditLogRepository.save(entry);
        return toDto(saved != null ? saved : entry);
    }

    @Override
    public AuditDiffPayload buildDiffJson(Object beforeState, Object afterState) {
        if (beforeState == null && afterState == null) {
            return new AuditDiffPayload(null, null);
        }
        if (beforeState == null) {
            return new AuditDiffPayload(null, serializeQuietly(afterState));
        }
        if (afterState == null) {
            return new AuditDiffPayload(serializeQuietly(beforeState), null);
        }

        JsonNode beforeNode = objectMapper.valueToTree(beforeState);
        JsonNode afterNode = objectMapper.valueToTree(afterState);

        if (!beforeNode.isObject() || !afterNode.isObject()) {
            return new AuditDiffPayload(serializeQuietly(beforeState), serializeQuietly(afterState));
        }

        ObjectNode beforeDiff = objectMapper.createObjectNode();
        ObjectNode afterDiff = objectMapper.createObjectNode();

        Set<String> fieldNames = new LinkedHashSet<>();
        Iterator<String> beforeFields = beforeNode.fieldNames();
        while (beforeFields.hasNext()) {
            fieldNames.add(beforeFields.next());
        }
        Iterator<String> afterFields = afterNode.fieldNames();
        while (afterFields.hasNext()) {
            fieldNames.add(afterFields.next());
        }

        for (String field : fieldNames) {
            JsonNode oldVal = beforeNode.get(field);
            JsonNode newVal = afterNode.get(field);
            if (!Objects.equals(oldVal, newVal)) {
                if (oldVal != null) {
                    beforeDiff.set(field, oldVal);
                }
                if (newVal != null) {
                    afterDiff.set(field, newVal);
                }
            }
        }

        if (beforeDiff.isEmpty() && afterDiff.isEmpty()) {
            return new AuditDiffPayload(serializeQuietly(beforeNode), serializeQuietly(afterNode));
        }
        return new AuditDiffPayload(serializeQuietly(beforeDiff), serializeQuietly(afterDiff));
    }

    @Override
    public String extractClientIp(HttpServletRequest request) {
        if (request == null) {
            return SYSTEM_IP;
        }
        String remoteAddr = normalizeCandidate(request.getRemoteAddr());
        boolean fromTrustedProxy = remoteAddr != null && trustedProxies.contains(remoteAddr);

        // Only honor forwarded headers when the immediate peer is a configured trusted reverse proxy
        if (fromTrustedProxy) {
            String xForwardedFor = request.getHeader("X-Forwarded-For");
            if (xForwardedFor != null && !xForwardedFor.isBlank()) {
                String firstIp = normalizeCandidate(xForwardedFor.split(",")[0]);
                if (isValidIpAddress(firstIp)) {
                    return firstIp;
                }
            }
            String xRealIp = normalizeCandidate(request.getHeader("X-Real-IP"));
            if (isValidIpAddress(xRealIp)) {
                return xRealIp;
            }
        }

        if (isValidIpAddress(remoteAddr)) {
            return remoteAddr;
        }
        return SYSTEM_IP;
    }

    private String sanitizeIp(String rawIp) {
        String normalized = normalizeCandidate(rawIp);
        if (normalized == null) {
            return SYSTEM_IP;
        }
        if (isValidIpAddress(normalized)) {
            return normalized;
        }
        return SYSTEM_IP;
    }

    private String normalizeCandidate(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty() || "unknown".equalsIgnoreCase(trimmed)) {
            return null;
        }
        return trimmed;
    }

    private boolean isValidIpAddress(String candidate) {
        if (candidate == null || candidate.isEmpty() || candidate.length() > 45) {
            return false;
        }
        if (IPV4_PATTERN.matcher(candidate).matches()) {
            return true;
        }
        return candidate.contains(":") && isValidIpv6Structure(candidate);
    }

    private boolean isValidIpv6Structure(String ipv6) {
        if ((ipv6.startsWith(":") && !ipv6.startsWith("::"))
                || (ipv6.endsWith(":") && !ipv6.endsWith("::"))) {
            return false;
        }
        int doubleColonIndex = ipv6.indexOf("::");
        if (doubleColonIndex >= 0 && ipv6.indexOf("::", doubleColonIndex + 2) >= 0) {
            return false;
        }

        // Support IPv4-mapped IPv6 addresses such as ::ffff:192.168.0.1
        String normalized = ipv6;
        int lastColon = ipv6.lastIndexOf(':');
        if (lastColon >= 0 && ipv6.indexOf('.', lastColon) > 0) {
            String ipv4Tail = ipv6.substring(lastColon + 1);
            if (!IPV4_PATTERN.matcher(ipv4Tail).matches()) {
                return false;
            }
            normalized = ipv6.substring(0, lastColon) + ":0:0";
        }

        if (!IPV6_PATTERN.matcher(normalized).matches()) {
            return false;
        }
        String[] parts = normalized.split(":", -1);
        int groupCount = 0;
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (part.length() > 4) {
                return false;
            }
            groupCount++;
        }
        return doubleColonIndex >= 0 ? groupCount < 8 : groupCount == 8;
    }

    @Override
    public Long resolveCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return 0L;
        }
        String username = auth.getName();
        if (username == null || username.isBlank() || "anonymousUser".equalsIgnoreCase(username)) {
            return 0L;
        }
        if (userRepository == null) {
            return 0L;
        }
        try {
            return userRepository.findByUsername(username)
                    .map(User::getId)
                    .orElse(0L);
        } catch (Exception ex) {
            return 0L;
        }
    }

    private HttpServletRequest resolveCurrentHttpRequest() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            return servletAttrs.getRequest();
        }
        return null;
    }

    private String serializeQuietly(Object payload) {
        if (payload == null) {
            return null;
        }
        if (payload instanceof String text) {
            return text;
        }
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            log.warn("Không thể tuần tự hóa payload Audit Log sang JSON: {}", e.getMessage());
            return "{\"raw\":\"" + payload.toString().replace("\"", "'") + "\"}";
        }
    }

    private AuditLogDTO toDto(AuditLog entity) {
        return AuditLogDTO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .action(entity.getAction())
                .targetEntity(entity.getTargetEntity())
                .beforeStateJson(entity.getBeforeStateJson())
                .afterStateJson(entity.getAfterStateJson())
                .ipAddress(entity.getIpAddress())
                .createdAt(entity.getCreatedAt())
                .build();
    }
}
