package com.ess.mvc;

import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.auth.service.AuthSessionService.ActivePrincipal;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MvcSessionAuthenticationFilterTest {
    final AuthService auth = mock(AuthService.class);
    final AuthSessionService sessions = mock(AuthSessionService.class);
    final MvcSessionAuthenticationFilter filter = new MvcSessionAuthenticationFilter(auth,sessions);
    final MockHttpServletRequest request = new MockHttpServletRequest("GET","/mvc/dashboard");
    final MockHttpServletResponse response = new MockHttpServletResponse();

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    private TokenDTO tokens(String access,String refresh) {
        return TokenDTO.builder().accessToken(access).refreshToken(refresh).build();
    }
    private MockHttpSession sessionWith(TokenDTO token) {
        var session = new MockHttpSession(); session.setAttribute(MvcSessionAuthenticationFilter.TOKEN_ATTRIBUTE,token);
        request.setSession(session); return session;
    }
    private String authenticatedName() throws Exception {
        var observed = new AtomicReference<String>();
        filter.doFilter(request,response,(req,res)-> {
            var a = SecurityContextHolder.getContext().getAuthentication();
            observed.set(a == null ? null : a.getName());
        });
        return observed.get();
    }
    @Test void noSessionDoesNotAcceptBearerHeader() throws Exception {
        request.addHeader("Authorization","Bearer external");
        assertNull(authenticatedName()); verifyNoInteractions(auth,sessions);
    }
    @Test void validSessionUsesDurablePrincipal() throws Exception {
        sessionWith(tokens("access","refresh"));
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(new ActivePrincipal("teacher","TEACHER")));
        assertEquals("teacher",authenticatedName());
        assertTrue(SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream().anyMatch(a->a.getAuthority().equals("ROLE_TEACHER")));
        verifyNoInteractions(auth);
    }
    @Test void expiredAccessRotatesRefreshServerSide() throws Exception {
        var session=sessionWith(tokens("old","refresh"));
        when(sessions.authenticateAccess("old")).thenReturn(Optional.empty());
        when(auth.refreshAccessToken("refresh")).thenReturn(tokens("new","rotated"));
        when(sessions.authenticateAccess("new")).thenReturn(Optional.of(new ActivePrincipal("officer","EXAM_OFFICER")));
        assertEquals("officer",authenticatedName());
        assertEquals(Optional.of("new"),MvcSessionAuthenticationFilter.currentAccessToken(session));
        verify(auth).refreshAccessToken("refresh");
    }
    @Test void unsupportedDurableRoleCannotAuthenticateOrRetainServletCredential() throws Exception {
        var session=sessionWith(tokens("legacy-access","legacy-refresh"));
        when(sessions.authenticateAccess("legacy-access"))
                .thenReturn(Optional.of(new ActivePrincipal("legacy","ROLE_UNKNOWN")));
        assertNull(authenticatedName());
        assertTrue(MvcSessionAuthenticationFilter.currentAccessToken(session).isEmpty());
        verifyNoInteractions(auth);
    }

    @Test void revokedOrLockedCredentialsDoNotAuthenticate() throws Exception {
        var session=sessionWith(tokens("revoked","refresh"));
        when(sessions.authenticateAccess("revoked")).thenReturn(Optional.empty());
        when(auth.refreshAccessToken("refresh")).thenThrow(new BadCredentialsException("rejected"));
        assertNull(authenticatedName()); assertNull(session.getAttribute(MvcSessionAuthenticationFilter.TOKEN_ATTRIBUTE));
    }
    @Test void backendFailureFailsClosedAndPreservesCredentialForRetry() throws Exception {
        var session=sessionWith(tokens("access","refresh"));
        when(sessions.authenticateAccess("access")).thenThrow(new IllegalArgumentException("unavailable"));
        assertNull(authenticatedName()); assertEquals(503,response.getStatus());
        assertEquals(Optional.of("access"),MvcSessionAuthenticationFilter.currentAccessToken(session));
    }
    @Test void rotatedButUnverifiableAccessNotAccepted() throws Exception {
        var session=sessionWith(tokens("old","refresh"));
        when(sessions.authenticateAccess("old")).thenReturn(Optional.empty());
        when(auth.refreshAccessToken("refresh")).thenReturn(tokens("new","rotated"));
        when(sessions.authenticateAccess("new")).thenReturn(Optional.empty());
        assertNull(authenticatedName()); assertTrue(MvcSessionAuthenticationFilter.currentAccessToken(session).isEmpty());
    }
    @Test void rotationPersistsNewPairBeforeTransientVerificationFailure() throws Exception {
        var session=sessionWith(tokens("old","refresh"));
        when(sessions.authenticateAccess("old")).thenReturn(Optional.empty());
        when(auth.refreshAccessToken("refresh")).thenReturn(tokens("new","rotated"));
        when(sessions.authenticateAccess("new"))
            .thenThrow(new IllegalArgumentException("transient data access problem"))
            .thenReturn(Optional.of(new ActivePrincipal("teacher","TEACHER")));
        assertNull(authenticatedName());
        assertEquals(503,response.getStatus());
        assertEquals(Optional.of("new"),MvcSessionAuthenticationFilter.currentAccessToken(session));
        var retry=new MockHttpServletRequest("GET","/mvc/dashboard");retry.setSession(session);
        var retryResponse=new MockHttpServletResponse();var observed=new AtomicReference<String>();
        filter.doFilter(retry,retryResponse,(req,res)->observed.set(SecurityContextHolder.getContext().getAuthentication().getName()));
        assertEquals("teacher",observed.get());
        verify(auth,times(1)).refreshAccessToken("refresh");
    }
    @Test void rejectedOldCredentialCleanupCannotEraseConcurrentLogin() throws Exception {
        var session=sessionWith(tokens("old","refresh"));
        when(sessions.authenticateAccess("old")).thenReturn(Optional.empty());
        var refreshEntered=new java.util.concurrent.CountDownLatch(1);
        var releaseRefresh=new java.util.concurrent.CountDownLatch(1);
        var loginAttempted=new java.util.concurrent.CountDownLatch(1);
        when(auth.refreshAccessToken("refresh")).thenAnswer(call->{
            refreshEntered.countDown();
            assertTrue(releaseRefresh.await(5,java.util.concurrent.TimeUnit.SECONDS));
            throw new BadCredentialsException("revoked old session");
        });
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var old=pool.submit(()->{try{authenticatedName();}finally{SecurityContextHolder.clearContext();}return null;});
            assertTrue(refreshEntered.await(5,java.util.concurrent.TimeUnit.SECONDS));
            var login=pool.submit(()->{
                loginAttempted.countDown();
                synchronized(org.springframework.web.util.WebUtils.getSessionMutex(session)){
                    session.setAttribute(MvcSessionAuthenticationFilter.TOKEN_ATTRIBUTE,tokens("new-login","fresh-refresh"));
                }
            });
            assertTrue(loginAttempted.await(5,java.util.concurrent.TimeUnit.SECONDS));
            releaseRefresh.countDown();
            old.get(5,java.util.concurrent.TimeUnit.SECONDS);login.get(5,java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(Optional.of("new-login"),MvcSessionAuthenticationFilter.currentAccessToken(session));
        } finally { releaseRefresh.countDown();pool.shutdownNow(); }
    }
}
