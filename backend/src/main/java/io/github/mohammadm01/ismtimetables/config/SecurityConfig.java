package io.github.mohammadm01.ismtimetables.config;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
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
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

/**
 * Deny-by-default Spring Security foundation.
 * <p>
 * Full authentication, login/logout endpoints, and Spring Session JDBC persistence
 * (explicitly using cookie name {@code JSESSIONID} per security documentation) belong
 * to a later phase. This foundation permits only {@code GET /actuator/health}, keeps
 * CSRF enabled, avoids generated startup passwords, and provisions zero fake users.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .anyRequest().authenticated()
                )
                .csrf(csrf -> csrf
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                )
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                        .sessionFixation(fixation -> fixation.changeSessionId())
                )
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, authException) ->
                                writeProblemJson(
                                        response,
                                        HttpStatus.UNAUTHORIZED,
                                        "Authentication required",
                                        "Authentication is required to access this resource.",
                                        "AUTH_REQUIRED"
                                ))
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                writeProblemJson(
                                        response,
                                        HttpStatus.FORBIDDEN,
                                        "Access denied",
                                        "You do not have permission to perform this request.",
                                        "ACCESS_DENIED"
                                ))
                );

        return http.build();
    }

    /**
     * Suppresses Spring Security's auto-generated default user password at startup
     * without introducing any hardcoded credentials or fake accounts.
     */
    @Bean
    UserDetailsService noOpUserDetailsService() {
        return username -> {
            throw new UsernameNotFoundException("User authentication is not implemented in foundation phase");
        };
    }

    private static void writeProblemJson(
            HttpServletResponse response,
            HttpStatus status,
            String title,
            String detail,
            String code
    ) throws IOException {
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        String corrJson = correlationId != null ? ",\"correlationId\":\"" + escapeJson(correlationId) + "\"" : "";
        String body = "{\"type\":\"urn:ism-timetables:error:" + code.toLowerCase()
                + "\",\"title\":\"" + escapeJson(title)
                + "\",\"status\":" + status.value()
                + ",\"detail\":\"" + escapeJson(detail)
                + "\",\"code\":\"" + escapeJson(code) + "\""
                + corrJson + "}";

        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(body);
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
