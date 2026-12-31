package io.github.mohammadm01.ismtimetables.config;

import io.github.mohammadm01.ismtimetables.identity.application.AbsoluteSessionTimeoutFilter;
import io.github.mohammadm01.ismtimetables.identity.infrastructure.AuthProperties;
import io.github.mohammadm01.ismtimetables.identity.infrastructure.CsrfCookieFilter;
import io.github.mohammadm01.ismtimetables.identity.infrastructure.SpaCsrfTokenRequestHandler;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfTokenRepository;

/**
 * Deny-by-default Spring Security configuration for server-side Spring Session JDBC
 * authentication and SPA-compatible CSRF protection.
 * <p>
 * Explicitly permits only {@code GET /actuator/health}, {@code GET /api/v1/auth/csrf},
 * {@code POST /api/v1/auth/register}, and {@code POST /api/v1/auth/login} (the latter two
 * still strictly require valid CSRF tokens!).
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    CsrfTokenRepository csrfTokenRepository(AuthProperties props) {
        CookieCsrfTokenRepository repo = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repo.setCookieCustomizer(cookie -> cookie
                .path("/")
                .sameSite("Lax")
                .secure(props.cookieSecure()));
        return repo;
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            CsrfTokenRepository csrfTokenRepository,
            SecurityContextRepository securityContextRepository,
            AuthProperties authProperties,
            Clock clock,
            @Value("${ism.security.allowed-origins:}") String allowedOriginsCsv
    ) throws Exception {
        List<String> allowedOrigins = Arrays.stream(allowedOriginsCsv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        if (!allowedOrigins.isEmpty()) {
            http.cors(cors -> cors.configurationSource(corsConfigurationSource(allowedOrigins)));
        }
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login").permitAll()
                        .anyRequest().authenticated()
                )
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler())
                )
                .securityContext(context -> context
                        .securityContextRepository(securityContextRepository)
                        .requireExplicitSave(true)
                )
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                        .sessionFixation(fixation -> fixation.changeSessionId())
                )
                .addFilterBefore(
                        new AbsoluteSessionTimeoutFilter(authProperties, clock),
                        SecurityContextHolderFilter.class
                )
                .addFilterAfter(new CsrfCookieFilter(), BasicAuthenticationFilter.class)
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, authException) ->
                                writeProblemJson(
                                        request,
                                        response,
                                        HttpStatus.UNAUTHORIZED,
                                        "Authentication required",
                                        "Please sign in to continue.",
                                        "AUTHENTICATION_REQUIRED"
                                ))
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            boolean isCsrf = accessDeniedException instanceof CsrfException;
                            writeProblemJson(
                                    request,
                                    response,
                                    HttpStatus.FORBIDDEN,
                                    isCsrf ? "Security verification failed" : "Access denied",
                                    isCsrf
                                            ? "Security verification failed. Refresh and try again."
                                            : "You do not have permission to perform this action.",
                                    isCsrf ? "CSRF_TOKEN_INVALID" : "ACCESS_DENIED"
                            );
                        })
                );

        return http.build();
    }

    /**
     * Suppresses Spring Security's auto-generated default user password at startup
     * without introducing hardcoded credentials or fake accounts. Authentication runs
     * explicitly through {@code AuthenticationService} using PostgreSQL + Argon2id.
     */
    @Bean
    UserDetailsService noOpUserDetailsService() {
        return username -> {
            throw new UsernameNotFoundException("Use /api/v1/auth/login JSON authentication");
        };
    }

    private static CorsConfigurationSource corsConfigurationSource(List<String> allowedOrigins) {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(allowedOrigins);
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("Content-Type", "X-XSRF-TOKEN", "If-Match", "If-Resource-Version", "Idempotency-Key"));
        cfg.setExposedHeaders(List.of("ETag", "X-Resource-Version", "X-Correlation-Id", "Content-Disposition"));
        cfg.setAllowCredentials(true);
        cfg.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cfg);
        return source;
    }

    private static void writeProblemJson(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpStatus status,
            String title,
            String detail,
            String errorCode
    ) throws IOException {
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        String corrJson = correlationId != null ? escapeJson(correlationId) : "";
        String instance = request.getRequestURI() != null ? escapeJson(request.getRequestURI()) : "";
        String body = "{\"type\":\"https://ism-timetables.example/errors/"
                + errorCode.toLowerCase().replace('_', '-')
                + "\",\"title\":\"" + escapeJson(title)
                + "\",\"status\":" + status.value()
                + ",\"detail\":\"" + escapeJson(detail)
                + "\",\"instance\":\"" + instance
                + "\",\"errorCode\":\"" + escapeJson(errorCode)
                + "\",\"correlationId\":\"" + corrJson
                + "\"}";

        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(body);
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
