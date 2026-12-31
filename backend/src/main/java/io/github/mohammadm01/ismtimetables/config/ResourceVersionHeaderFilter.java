package io.github.mohammadm01.ismtimetables.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Preserves strong optimistic-concurrency tokens across edge proxies/CDNs (such as Vercel Brotli
 * compression) that rewrite HTTP {@code ETag} headers into weak validators ({@code W/"..."}).
 * <p>
 * Rules (strict RFC 9110 compatibility):
 * <ul>
 *   <li>Outgoing: every strong {@code ETag} emitted by a controller is mirrored unchanged into
 *       {@value #RESPONSE_HEADER}.</li>
 *   <li>Incoming: clients send {@value #REQUEST_HEADER} alongside standard {@code If-Match}.
 *       Weak validators ({@code W/...}) are never stripped or accepted as strong validators.
 *       If {@value #REQUEST_HEADER} is absent, the original {@code If-Match} header passes
 *       through untouched so missing headers still return {@code 428} and weak {@code If-Match}
 *       still returns {@code 412}.</li>
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class ResourceVersionHeaderFilter extends OncePerRequestFilter {

    public static final String RESPONSE_HEADER = "X-Resource-Version";
    public static final String REQUEST_HEADER = "If-Resource-Version";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        HttpServletResponse wrappedResponse = new HttpServletResponseWrapper(response) {
            @Override
            public void setHeader(String name, String value) {
                super.setHeader(name, value);
                mirrorIfStrongEtag(name, value, this::setResponseVersionHeader);
            }

            @Override
            public void addHeader(String name, String value) {
                super.addHeader(name, value);
                mirrorIfStrongEtag(name, value, this::setResponseVersionHeader);
            }

            private void setResponseVersionHeader(String strongToken) {
                super.setHeader(RESPONSE_HEADER, strongToken);
            }
        };

        String irv = request.getHeader(REQUEST_HEADER);
        if (irv == null || irv.isBlank()) {
            filterChain.doFilter(request, wrappedResponse);
            return;
        }

        String trimmedIrv = irv.trim();
        if (isWeakValidator(trimmedIrv)) {
            writeError(
                    request,
                    wrappedResponse,
                    HttpStatus.PRECONDITION_FAILED,
                    "PRECONDITION_FAILED",
                    "This item was updated in another session. Reload to see the latest version."
            );
            return;
        }

        String ifMatch = request.getHeader(HttpHeaders.IF_MATCH);
        if (ifMatch != null && !ifMatch.isBlank()) {
            String trimmedIfMatch = ifMatch.trim();
            if (!isWeakValidator(trimmedIfMatch) && !trimmedIfMatch.equals(trimmedIrv)) {
                writeError(
                        request,
                        wrappedResponse,
                        HttpStatus.BAD_REQUEST,
                        "MALFORMED_REQUEST",
                        "Conflicting concurrency version headers supplied."
                );
                return;
            }
        }

        HttpServletRequest wrappedRequest = new HttpServletRequestWrapper(request) {
            @Override
            public String getHeader(String name) {
                if (HttpHeaders.IF_MATCH.equalsIgnoreCase(name)) {
                    return trimmedIrv;
                }
                return super.getHeader(name);
            }

            @Override
            public Enumeration<String> getHeaders(String name) {
                if (HttpHeaders.IF_MATCH.equalsIgnoreCase(name)) {
                    return Collections.enumeration(List.of(trimmedIrv));
                }
                return super.getHeaders(name);
            }

            @Override
            public Enumeration<String> getHeaderNames() {
                Enumeration<String> base = super.getHeaderNames();
                Set<String> names = new LinkedHashSet<>();
                if (base != null) {
                    while (base.hasMoreElements()) {
                        names.add(base.nextElement());
                    }
                }
                names.add(HttpHeaders.IF_MATCH);
                return Collections.enumeration(names);
            }
        };

        filterChain.doFilter(wrappedRequest, wrappedResponse);
    }

    private static boolean isWeakValidator(String value) {
        return value.startsWith("W/") || value.startsWith("w/");
    }

    private static void mirrorIfStrongEtag(String name, String value, java.util.function.Consumer<String> setter) {
        if (HttpHeaders.ETAG.equalsIgnoreCase(name) && value != null && !value.isBlank()) {
            String trimmed = value.trim();
            if (!isWeakValidator(trimmed)) {
                setter.accept(trimmed);
            }
        }
    }

    private static void writeError(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpStatus status,
            String errorCode,
            String detail
    ) throws IOException {
        String corr = MDC.get(CorrelationIdFilter.MDC_KEY);
        String title = status == HttpStatus.PRECONDITION_FAILED
                ? "Precondition failed"
                : "Malformed request";
        String body = "{\"type\":\"https://ism-timetables.example/errors/"
                + errorCode.toLowerCase().replace('_', '-')
                + "\",\"title\":\"" + title
                + "\",\"status\":" + status.value()
                + ",\"detail\":\"" + detail
                + "\",\"instance\":\"" + (request.getRequestURI() != null ? request.getRequestURI() : "")
                + "\",\"errorCode\":\"" + errorCode
                + "\",\"correlationId\":\"" + (corr != null ? corr : "")
                + "\"}";
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(body);
    }
}
