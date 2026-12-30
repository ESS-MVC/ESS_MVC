package com.ess.mvc;

import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

/** Keep tokens server-side only; revalidate durable auth session for every MVC request. */
public final class MvcSessionAuthenticationFilter extends OncePerRequestFilter {
    static final String TOKEN_ATTRIBUTE = MvcSessionAuthenticationFilter.class.getName() + ".tokens";
    private final AuthService auth;
    private final AuthSessionService sessions;

    MvcSessionAuthenticationFilter(AuthService auth, AuthSessionService sessions) {
        this.auth = auth;
        this.sessions = sessions;
    }

    /** For server-side calls requiring the existing caller's access token. Never expose this to views. */
    public static java.util.Optional<String> currentAccessToken(HttpSession session) {
        if (session == null) return java.util.Optional.empty();
        synchronized (WebUtils.getSessionMutex(session)) {
            Object stored = session.getAttribute(TOKEN_ATTRIBUTE);
            return stored instanceof TokenDTO token
                    ? java.util.Optional.ofNullable(token.getAccessToken()) : java.util.Optional.empty();
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith(request.getContextPath() + "/mvc-assets/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            try {
                synchronized (WebUtils.getSessionMutex(session)) {
                    TokenDTO observed = null;
                    try {
                        Object stored = session.getAttribute(TOKEN_ATTRIBUTE);
                        if (stored instanceof TokenDTO token) {
                            observed = token;
                            var principal = sessions.authenticateAccess(token.getAccessToken());
                            if (principal.isEmpty()) {
                                TokenDTO rotated = auth.refreshAccessToken(token.getRefreshToken());
                                // Rotation already committed to the durable session. Persist the new pair
                                // immediately, even if the following verification temporarily fails.
                                session.setAttribute(TOKEN_ATTRIBUTE, rotated);
                                observed = rotated;
                                principal = sessions.authenticateAccess(rotated.getAccessToken());
                            }
                            if (principal.isPresent()) {
                                var p = principal.get();
                                String role = AuthSessionService.canonicalRole(p.role());
                                if (role != null) {
                                    var context = SecurityContextHolder.createEmptyContext();
                                    context.setAuthentication(new UsernamePasswordAuthenticationToken(
                                            p.username(), null, List.of(new SimpleGrantedAuthority(role))));
                                    SecurityContextHolder.setContext(context);
                                } else clearIfCurrent(session, observed);
                            } else clearIfCurrent(session, observed);
                        }
                    } catch (AuthenticationException rejected) {
                        // Cleanup belongs to this credential only and remains inside the same mutex
                        // used by login/refresh/logout. A delayed rejection cannot erase a new login.
                        clearIfCurrent(session, observed);
                    }
                }
            } catch (IllegalStateException unavailable) {
                // A concurrent logout may invalidate the servlet session. Only swallow that case.
                try { session.getCreationTime(); }
                catch (IllegalStateException expired) { chain.doFilter(request, response); return; }
                response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
                return;
            } catch (RuntimeException unavailable) {
                // Fail closed, but distinguish infrastructure failure from a bad credential.
                response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private static void clearIfCurrent(HttpSession session, TokenDTO observed) {
        if (observed != null && session.getAttribute(TOKEN_ATTRIBUTE) == observed)
            session.removeAttribute(TOKEN_ATTRIBUTE);
    }
}
