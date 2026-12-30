package com.ess.config;

import com.ess.modules.admin.service.SystemAdminService;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.LivenessState;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.sql.DataSource;
import java.io.IOException;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * ESS-199: Bộ lọc Chế độ Bảo trì (Maintenance Mode).
 * Khi hệ thống đang khôi phục CSDL (maintenanceMode == true), chặn toàn bộ request không phải Admin với HTTP 503.
 */
@Component
public class MaintenanceModeFilter extends OncePerRequestFilter {

    private static final Set<String> AUTHENTICATION_ENDPOINTS =
            Set.of("/auth/login", "/auth/refresh-token", "/auth/logout");

    static final String HEALTH = "/actuator/health";
    static final String LIVENESS = HEALTH + "/liveness";
    static final String READINESS = HEALTH + "/readiness";
    private static final Set<String> HEALTH_ENDPOINTS = Set.of(HEALTH, LIVENESS, READINESS);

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
                || (HEALTH_ENDPOINTS.contains(path) && ("GET".equals(method) || "HEAD".equals(method)));
    }

    /**
     * Operational probes: a separate component in this owned infrastructure source.
     * No deployment details are returned; use a private probe path at the ingress.
     */
    @RestController
    public static final class HealthEndpoints {
        private static final long WAIT_MILLIS = 1000;
        private final ApplicationAvailability availability;
        private final SystemAdminService maintenance;
        private final DataSource dataSource;

        // A time-out bounds HTTP waiting, not the underlying driver's execution.
        // Hold the outstanding future until it REALLY completes (including close).
        private final ExecutorService checker = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "ess-readiness-check");
            thread.setDaemon(true);
            return thread;
        });
        private Future<Boolean> inFlight;

        public HealthEndpoints(ApplicationAvailability availability, SystemAdminService maintenance, DataSource dataSource) {
            this.availability = availability;
            this.maintenance = maintenance;
            this.dataSource = dataSource;
        }

        @GetMapping(LIVENESS)
        public ResponseEntity<Map<String, String>> liveness() {
            return status(live());
        }

        @RequestMapping(path = LIVENESS, method = RequestMethod.HEAD)
        public ResponseEntity<Void> livenessHead() {
            return headStatus(live());
        }

        @GetMapping({HEALTH, READINESS})
        public ResponseEntity<Map<String, String>> readiness() {
            return status(ready());
        }

        @RequestMapping(path = {HEALTH, READINESS}, method = RequestMethod.HEAD)
        public ResponseEntity<Void> readinessHead() {
            return headStatus(ready());
        }

        private boolean live() {
            return availability.getLivenessState() == LivenessState.CORRECT;
        }

        private boolean ready() {
            if (!acceptingTraffic()) return false;
            boolean dbAvailable;
            try {
                dbAvailable = currentOrStartCheck().get(WAIT_MILLIS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                dbAvailable = false;
            } catch (ExecutionException | TimeoutException | RejectedExecutionException unavailable) {
                dbAvailable = false;
            }
            return dbAvailable && acceptingTraffic();
        }

        private boolean acceptingTraffic() {
            return availability.getReadinessState() == ReadinessState.ACCEPTING_TRAFFIC
                    && live()
                    && !maintenance.isMaintenanceMode();
        }

        private synchronized Future<Boolean> currentOrStartCheck() {
            if (inFlight == null || inFlight.isDone()) {
                inFlight = checker.submit(this::checkDatabase);
            }
            return inFlight;
        }

        private boolean checkDatabase() {
            try (var connection = dataSource.getConnection()) {
                return connection.isValid(1);
            } catch (SQLException | RuntimeException unavailable) {
                return false;
            }
        }

        private static ResponseEntity<Map<String, String>> status(boolean up) {
            return ResponseEntity.status(up ? 200 : 503)
                    .cacheControl(CacheControl.noStore())
                    .body(Map.of("status", up ? "UP" : "DOWN"));
        }

        private static ResponseEntity<Void> headStatus(boolean up) {
            return ResponseEntity.status(up ? 200 : 503)
                    .cacheControl(CacheControl.noStore())
                    .build();
        }

        @PreDestroy
        void stopChecker() {
            checker.shutdownNow();
        }
    }
}
