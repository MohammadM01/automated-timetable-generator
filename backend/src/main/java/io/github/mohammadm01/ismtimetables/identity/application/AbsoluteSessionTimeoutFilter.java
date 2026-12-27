package io.github.mohammadm01.ismtimetables.identity.application;

import io.github.mohammadm01.ismtimetables.identity.infrastructure.AuthProperties;
import io.github.mohammadm01.ismtimetables.identity.infrastructure.SessionConfig;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces an absolute maximum session lifetime independent of sliding idle refreshes.
 */
public class AbsoluteSessionTimeoutFilter extends OncePerRequestFilter {

    private final long maxLifetimeMillis;
    private final Clock clock;

    public AbsoluteSessionTimeoutFilter(AuthProperties props, Clock clock) {
        this.maxLifetimeMillis = Math.max(60_000L, props.sessionAbsoluteTimeout().toMillis());
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        if (session != null) {
            Object createdAttr = session.getAttribute(SessionConfig.SESSION_CREATED_AT_ATTR);
            if (createdAttr instanceof Long createdMs) {
                long ageMs = Instant.now(clock).toEpochMilli() - createdMs;
                if (ageMs >= maxLifetimeMillis) {
                    session.invalidate();
                    SecurityContextHolder.clearContext();
                }
            }
        }
        filterChain.doFilter(request, response);
    }
}
