package io.github.mohammadm01.ismtimetables.identity.api;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.CsrfTokenResponse;
import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.CurrentUserResponse;
import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.LoginRequest;
import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.MembershipResponse;
import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.RegisterSchoolRequest;
import io.github.mohammadm01.ismtimetables.identity.application.AuthenticationService;
import io.github.mohammadm01.ismtimetables.identity.application.CurrentUserProvider;
import io.github.mohammadm01.ismtimetables.identity.application.CurrentUserProvider.CurrentUser;
import io.github.mohammadm01.ismtimetables.identity.application.EmailNormalizer;
import io.github.mohammadm01.ismtimetables.identity.application.RegistrationService;
import io.github.mohammadm01.ismtimetables.identity.application.TenantContextResolver;
import io.github.mohammadm01.ismtimetables.identity.domain.MembershipStatus;
import io.github.mohammadm01.ismtimetables.identity.domain.TenantContext;
import io.github.mohammadm01.ismtimetables.identity.infrastructure.AuthRateLimiter;
import io.github.mohammadm01.ismtimetables.identity.infrastructure.SessionConfig;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST authentication, CSRF bootstrap, atomic school registration, and logout endpoints.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private static final String CSRF_COOKIE_NAME = "XSRF-TOKEN";
    private static final String CSRF_HEADER_NAME = "X-XSRF-TOKEN";

    private final RegistrationService registrationService;
    private final AuthenticationService authenticationService;
    private final CurrentUserProvider currentUserProvider;
    private final TenantContextResolver tenantContextResolver;
    private final AuthRateLimiter rateLimiter;
    private final CsrfTokenRepository csrfTokenRepository;
    private final CookieSerializer cookieSerializer;
    private final AuditService auditService;
    private final Clock clock;

    public AuthController(
            RegistrationService registrationService,
            AuthenticationService authenticationService,
            CurrentUserProvider currentUserProvider,
            TenantContextResolver tenantContextResolver,
            AuthRateLimiter rateLimiter,
            CsrfTokenRepository csrfTokenRepository,
            CookieSerializer cookieSerializer,
            AuditService auditService,
            Clock clock
    ) {
        this.registrationService = registrationService;
        this.authenticationService = authenticationService;
        this.currentUserProvider = currentUserProvider;
        this.tenantContextResolver = tenantContextResolver;
        this.rateLimiter = rateLimiter;
        this.csrfTokenRepository = csrfTokenRepository;
        this.cookieSerializer = cookieSerializer;
        this.auditService = auditService;
        this.clock = clock;
    }

    @GetMapping("/csrf")
    public ResponseEntity<CsrfTokenResponse> getCsrfToken(
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        enforceRateLimit(rateLimiter.checkCsrf(request));
        // Return the RAW cookie token (NOT the XOR-masked request attribute), so SPA clients
        // reading either the XSRF-TOKEN cookie or the JSON body send a matching X-XSRF-TOKEN header.
        CsrfToken cookieToken = csrfTokenRepository.loadToken(request);
        if (cookieToken == null) {
            cookieToken = csrfTokenRepository.generateToken(request);
            csrfTokenRepository.saveToken(cookieToken, request, response);
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new CsrfTokenResponse(CSRF_HEADER_NAME, CSRF_COOKIE_NAME, cookieToken.getToken()));
    }

    @PostMapping("/register")
    public ResponseEntity<CurrentUserResponse> register(
            @Valid @RequestBody RegisterSchoolRequest body,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        enforceRateLimit(rateLimiter.checkRegister(request));
        CurrentUserResponse created = registrationService.registerSchoolWithPrincipal(body);

        // Per OpenAPI contract: registration authenticates cleanly with rotated session & CSRF tokens.
        authenticationService.establishAuthenticatedSession(
                created.userId(),
                created.membership().role().name(),
                request,
                response,
                Instant.now(clock)
        );
        rotateCsrfToken(request, response);

        return ResponseEntity.created(URI.create("/api/v1/auth/me"))
                .cacheControl(CacheControl.noStore())
                .body(created);
    }

    @PostMapping("/login")
    public ResponseEntity<CurrentUserResponse> login(
            @Valid @RequestBody LoginRequest body,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String normalizedEmail = EmailNormalizer.normalize(body.email());
        enforceRateLimit(rateLimiter.checkLogin(normalizedEmail, request));

        CurrentUserResponse authenticated = authenticationService.authenticate(
                body.email(),
                body.password(),
                request,
                response
        );
        rotateCsrfToken(request, response);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(authenticated);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        UUID userId = null;
        UUID schoolId = null;
        try {
            userId = currentUserProvider.requireAuthenticatedUserId();
            TenantContext ctx = tenantContextResolver.resolveForUser(userId);
            schoolId = ctx.schoolId();
        } catch (ApiException ignored) {
            // Allow clean logout even if the user's membership was already revoked or school suspended.
        }

        if (userId != null) {
            auditService.recordIndependent(new AuditCommand(
                    schoolId,
                    userId,
                    "AUTH_LOGOUT",
                    "user",
                    userId,
                    AuditOutcome.SUCCESS,
                    Map.of()
            ));
        }

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        new SecurityContextLogoutHandler().logout(request, response, auth);
        cookieSerializer.writeCookieValue(new CookieSerializer.CookieValue(request, response, ""));
        csrfTokenRepository.saveToken(null, request, response);

        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build();
    }

    @GetMapping("/me")
    public ResponseEntity<CurrentUserResponse> me() {
        CurrentUser user = currentUserProvider.requireActiveUser();
        TenantContext ctx = tenantContextResolver.resolveForUser(user.userId());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new CurrentUserResponse(
                        user.userId(),
                        user.email(),
                        user.displayName(),
                        new MembershipResponse(
                                ctx.membershipId(),
                                ctx.schoolId(),
                                ctx.schoolName(),
                                ctx.role(),
                                MembershipStatus.ACTIVE
                        )
                ));
    }

    private void rotateCsrfToken(HttpServletRequest request, HttpServletResponse response) {
        CsrfToken fresh = csrfTokenRepository.generateToken(request);
        csrfTokenRepository.saveToken(fresh, request, response);
        request.setAttribute(CsrfToken.class.getName(), fresh);
        request.setAttribute(SessionConfig.SESSION_COOKIE_NAME + "_CSRF_ROTATED", Boolean.TRUE);
    }

    private static void enforceRateLimit(AuthRateLimiter.RateLimitDecision decision) {
        if (!decision.allowed()) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "RATE_LIMIT_EXCEEDED",
                    "Too many requests. Please wait before trying again.",
                    decision.retryAfterSeconds()
            );
        }
    }
}
