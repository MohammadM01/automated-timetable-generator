package io.github.mohammadm01.ismtimetables.identity.infrastructure;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Forces resolution of deferred Spring Security CSRF tokens so the
 * {@code XSRF-TOKEN} cookie is emitted on non-auth SPA responses.
 * Auth endpoints ({@code /csrf}, {@code /register}, {@code /login}, {@code /logout})
 * manage raw cookie issuance/rotation explicitly so responses never emit duplicate
 * {@code Set-Cookie: XSRF-TOKEN} headers.
 */
public class CsrfCookieFilter extends OncePerRequestFilter {

    private static final Set<String> EXPLICIT_CSRF_PATHS = Set.of(
            "/api/v1/auth/csrf",
            "/api/v1/auth/register",
            "/api/v1/auth/login",
            "/api/v1/auth/logout"
    );

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri != null && EXPLICIT_CSRF_PATHS.contains(uri);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        CsrfToken csrfToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        if (csrfToken != null) {
            csrfToken.getToken();
        }
        filterChain.doFilter(request, response);
    }
}
