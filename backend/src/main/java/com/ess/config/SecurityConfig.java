package com.ess.config;

import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    private MaintenanceModeFilter maintenanceModeFilter;
    private RateLimitingFilter rateLimitingFilter;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setMaintenanceModeFilter(MaintenanceModeFilter maintenanceModeFilter) {
        this.maintenanceModeFilter = maintenanceModeFilter;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setRateLimitingFilter(RateLimitingFilter rateLimitingFilter) {
        this.rateLimitingFilter = rateLimitingFilter;
    }

    @Value("${app.cors.allowed-origins:http://localhost:5173,http://localhost:3000}")
    private String allowedOrigins;

    @Bean
    @ConditionalOnBean(MaintenanceModeFilter.class)
    public FilterRegistrationBean<MaintenanceModeFilter> disableMaintenanceModeServletRegistration(
            MaintenanceModeFilter filter
    ) {
        // Ngăn Spring Boot tự gắn Filter ra ngoài SecurityFilterChain trước khi JWT được giải mã
        FilterRegistrationBean<MaintenanceModeFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    @ConditionalOnBean(RateLimitingFilter.class)
    public FilterRegistrationBean<RateLimitingFilter> disableRateLimitingServletRegistration(
            RateLimitingFilter filter
    ) {
        FilterRegistrationBean<RateLimitingFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(Arrays.asList(allowedOrigins.split(",")));
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        configuration.setAllowedHeaders(Arrays.asList("Authorization", "Content-Type", "Accept", "X-Requested-With", "Origin"));
        configuration.setExposedHeaders(List.of("Authorization", "Content-Disposition"));
        configuration.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint((request, response, authException) ->
                    writeSecurityError(response, HttpServletResponse.SC_UNAUTHORIZED,
                        "Chưa xác thực hoặc phiên đăng nhập đã hết hạn"))
                .accessDeniedHandler((request, response, accessDeniedException) ->
                    writeSecurityError(response, HttpServletResponse.SC_FORBIDDEN,
                        "Bạn không có quyền thực hiện thao tác này (403 Forbidden)"))
            )
            .authorizeHttpRequests(auth -> auth
                // Retired team REST roots: deny even a valid legacy JWT, before generic permits.
                // MVC's ordered session/CSRF chain remains separate ("/mvc/**").
                .requestMatchers("/faculties", "/faculties/**",
                        "/rooms", "/rooms/**",
                        "/subjects", "/subjects/**",
                        "/master-data", "/master-data/**",
                        "/lecturers", "/lecturers/**",
                        "/invigilators", "/invigilators/**",
                        "/students", "/students/**",
                        "/student", "/student/**",
                        "/reports", "/reports/**",
                        "/notifications", "/notifications/**",
                        "/account/password", "/account/password/**",
                        "/auth", "/auth/**",
                        "/users", "/users/**",
                        "/audit-logs", "/audit-logs/**",
                        "/admin", "/admin/**").denyAll()
                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .requestMatchers(HttpMethod.GET, MaintenanceModeFilter.HEALTH,
                        MaintenanceModeFilter.LIVENESS, MaintenanceModeFilter.READINESS).permitAll()
                .requestMatchers(HttpMethod.HEAD, MaintenanceModeFilter.HEALTH,
                        MaintenanceModeFilter.LIVENESS, MaintenanceModeFilter.READINESS).permitAll()
                .requestMatchers(
                    "/swagger-ui/**",
                    "/v3/api-docs/**",
                    "/swagger-ui.html"
                ).permitAll()
                .requestMatchers("/actuator/**").hasRole("ADMIN")
                // Retired Khôi REST paths: never route a mutation through the stateless JWT chain.
                .requestMatchers("/exam-schedules", "/exam-schedules/**",
                        "/constraints", "/constraints/**",
                        "/invigilator-duty/withdraw-requests", "/invigilator-duty/withdraw-requests/**",
                        "/invigilators/withdraw-requests", "/invigilators/withdraw-requests/**",
                        "/invigilators/swap-candidates").denyAll()
                .anyRequest().authenticated()
            )
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        if (rateLimitingFilter != null) {
            http.addFilterBefore(rateLimitingFilter, JwtAuthenticationFilter.class);
        }
        if (maintenanceModeFilter != null) {
            http.addFilterAfter(maintenanceModeFilter, JwtAuthenticationFilter.class);
        }

        return http.build();
    }

    private void writeSecurityError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        String timestamp = LocalDateTime.now().toString();
        response.getWriter().write("{\"success\":false,\"message\":\"" + message + "\",\"data\":null,\"timestamp\":\"" + timestamp + "\"}");
    }
}
