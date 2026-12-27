package com.ess.config;

import com.ess.modules.admin.service.SystemAdminService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Set;

/**
 * ESS-199: Bộ lọc Chế độ Bảo trì (Maintenance Mode).
 * Khi hệ thống đang khôi phục CSDL (maintenanceMode == true), chặn toàn bộ request không phải Admin với HTTP 503.
 */
@Component
public class MaintenanceModeFilter extends OncePerRequestFilter {

    private static final Set<String> AUTHENTICATION_ENDPOINTS =
            Set.of("/auth/login", "/auth/refresh-token", "/auth/logout");

    private SystemAdminService systemAdminService;

    public MaintenanceModeFilter() {
    }

    @Autowired(required = false)
    public MaintenanceModeFilter(SystemAdminService systemAdminService) {
        this.systemAdminService = systemAdminService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (systemAdminService == null || !systemAdminService.isMaintenanceMode()) {
            filterChain.doFilter(request, response);
            return;
        }

        if (isMaintenanceException(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean isAdmin = auth != null && auth.isAuthenticated() && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));

        if (isAdmin) {
            filterChain.doFilter(request, response);
            return;
        }

        response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        response.setContentType("application/json;charset=UTF-8");
        String timestamp = LocalDateTime.now().toString();
        response.getWriter().write("{\"success\":false,\"message\":\"Hệ thống đang ở Chế độ Bảo trì (Maintenance Mode) để khôi phục CSDL. Vui lòng thử lại sau ít phút.\",\"data\":null,\"timestamp\":\"" + timestamp + "\"}");
    }

    private static boolean isMaintenanceException(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null) {
            return false;
        }
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath + "/")) {
            path = path.substring(contextPath.length());
        }
        String method = request.getMethod();
        return ("/mvc/login".equals(path) && ("GET".equals(method) || "POST".equals(method)))
                || ("/mvc/logout".equals(path) && "POST".equals(method))
                || (path.startsWith("/mvc-assets/") && ("GET".equals(method) || "HEAD".equals(method)))
                || ("POST".equals(method) && AUTHENTICATION_ENDPOINTS.contains(path))
                || ("/actuator/health".equals(path) && ("GET".equals(method) || "HEAD".equals(method)));
    }
}
