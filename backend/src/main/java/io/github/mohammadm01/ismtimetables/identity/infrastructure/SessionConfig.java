package io.github.mohammadm01.ismtimetables.identity.infrastructure;

import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

/**
 * Spring Session JDBC cookie and SecurityContext persistence configuration.
 * Explicitly sets cookie name to {@code JSESSIONID} (overriding Spring Session's
 * default {@code SESSION}) to match the OpenAPI and security contracts.
 */
@Configuration
public class SessionConfig {

    public static final String SESSION_COOKIE_NAME = "JSESSIONID";
    public static final String SESSION_CREATED_AT_ATTR = "ism_session_created_at_ms";

    @Bean
    CookieSerializer cookieSerializer(AuthProperties props) {
        DefaultCookieSerializer serializer = new DefaultCookieSerializer();
        serializer.setCookieName(SESSION_COOKIE_NAME);
        serializer.setUseHttpOnlyCookie(true);
        serializer.setUseSecureCookie(props.cookieSecure());
        serializer.setSameSite("Lax");
        serializer.setCookiePath("/");
        // Intentionally do not set a broad CookieDomain; bind strictly to issuing host.
        return serializer;
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SessionAuthenticationStrategy sessionAuthenticationStrategy() {
        return new ChangeSessionIdAuthenticationStrategy();
    }

    public static long toMaxInactiveIntervalSeconds(Duration idleTimeout) {
        return Math.max(60L, idleTimeout.toSeconds());
    }
}
