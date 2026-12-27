package com.ess.mvc;

import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.util.HttpSessionMutexListener;

@Configuration
public class MvcSecurityConfig {
    @Bean
    HttpSessionCsrfTokenRepository mvcCsrfTokens() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    ServletListenerRegistrationBean<HttpSessionMutexListener> mvcSessionMutexListener() {
        return new ServletListenerRegistrationBean<>(new HttpSessionMutexListener());
    }

    @Bean
    @Order(1)
    SecurityFilterChain mvcSecurityChain(HttpSecurity http, AuthService auth, AuthSessionService sessions,
            MaintenanceModeFilter maintenance, RateLimitingFilter rateLimiter,
            HttpSessionCsrfTokenRepository mvcCsrfTokens) throws Exception {
        var sessionFilter = new MvcSessionAuthenticationFilter(auth, sessions);
        http.securityMatcher("/mvc/**", "/mvc-assets/**")
            .csrf(csrf -> csrf.csrfTokenRepository(mvcCsrfTokens))
            .securityContext(ctx -> ctx.securityContextRepository(new NullSecurityContextRepository()))
            // The custom login controller rotates the session ID exactly once after authenticating.
            // Do not treat every reconstructed request principal as another login.
            .sessionManagement(s -> s.requireExplicitAuthenticationStrategy(true))
            .requestCache(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .exceptionHandling(e -> e
                .authenticationEntryPoint(new LoginUrlAuthenticationEntryPoint("/mvc/login"))
                .accessDeniedHandler((request, response, failure) -> {
                    // Avoid ERROR dispatch falling through the stateless REST chain and changing 403 to 401.
                    response.setStatus(403);
                    response.setContentType("text/plain;charset=UTF-8");
                    response.getWriter().write("Không có quyền thực hiện thao tác hoặc mã CSRF không hợp lệ.");
                }))
            .authorizeHttpRequests(a -> a
                .requestMatchers("/mvc/login", "/mvc/logout", "/mvc-assets/**").permitAll()
                .anyRequest().authenticated())
            .addFilterBefore(sessionFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(rateLimiter, MvcSessionAuthenticationFilter.class)
            .addFilterAfter(maintenance, MvcSessionAuthenticationFilter.class);
        return http.build();
    }
}
