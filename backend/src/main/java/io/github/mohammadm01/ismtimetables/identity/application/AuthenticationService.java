package io.github.mohammadm01.ismtimetables.identity.application;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.CurrentUserResponse;
import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.MembershipResponse;
import io.github.mohammadm01.ismtimetables.identity.domain.AuthenticatedPrincipal;
import io.github.mohammadm01.ismtimetables.identity.domain.MembershipStatus;
import io.github.mohammadm01.ismtimetables.identity.domain.TenantContext;
import io.github.mohammadm01.ismtimetables.identity.infrastructure.SessionConfig;
import io.github.mohammadm01.ismtimetables.identity.persistence.UserEntity;
import io.github.mohammadm01.ismtimetables.identity.persistence.UserRepository;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Handles credential verification (Argon2id with dummy-hash check for unknown accounts),
 * active membership validation, session fixation protection, and explicit
 * {@link SecurityContextRepository} persistence into Spring Session JDBC.
 */
@Service
public class AuthenticationService {

    private final UserRepository userRepository;
    private final TenantContextResolver tenantContextResolver;
    private final PasswordEncoder passwordEncoder;
    private final SecurityContextRepository securityContextRepository;
    private final SessionAuthenticationStrategy sessionAuthenticationStrategy;
    private final AuditService auditService;
    private final Clock clock;
    private final String dummyEncodedHash;

    public AuthenticationService(
            UserRepository userRepository,
            TenantContextResolver tenantContextResolver,
            PasswordEncoder passwordEncoder,
            SecurityContextRepository securityContextRepository,
            SessionAuthenticationStrategy sessionAuthenticationStrategy,
            AuditService auditService,
            Clock clock
    ) {
        this.userRepository = userRepository;
        this.tenantContextResolver = tenantContextResolver;
        this.passwordEncoder = passwordEncoder;
        this.securityContextRepository = securityContextRepository;
        this.sessionAuthenticationStrategy = sessionAuthenticationStrategy;
        this.auditService = auditService;
        this.clock = clock;
        // Computed once at startup to equalize timing on unknown-email authentication probes.
        this.dummyEncodedHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public CurrentUserResponse authenticate(
            String rawEmail,
            String rawPassword,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String normalizedEmail = EmailNormalizer.normalize(rawEmail);
        Optional<UserEntity> found = userRepository.findByEmail(normalizedEmail);

        if (found.isEmpty()) {
            passwordEncoder.matches(rawPassword, dummyEncodedHash);
            recordFailedLogin(null, null, "unknown_account");
            throw invalidCredentials();
        }

        UserEntity user = found.get();
        boolean passwordMatches = passwordEncoder.matches(rawPassword, user.getPasswordHash());
        if (!passwordMatches || !user.isActive()) {
            recordFailedLogin(null, user.isActive() ? user.getId() : null,
                    user.isActive() ? "bad_password" : "account_disabled");
            throw invalidCredentials();
        }

        TenantContext tenantContext = tenantContextResolver.resolveForUser(user.getId());
        Instant now = Instant.now(clock);
        user.recordLogin(now);
        userRepository.save(user);

        establishAuthenticatedSession(user.getId(), tenantContext.role().name(), request, response, now);

        auditService.record(new AuditCommand(
                tenantContext.schoolId(),
                user.getId(),
                "AUTH_LOGIN_SUCCEEDED",
                "user",
                user.getId(),
                AuditOutcome.SUCCESS,
                Map.of("role", tenantContext.role().name())
        ));

        return new CurrentUserResponse(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                new MembershipResponse(
                        tenantContext.membershipId(),
                        tenantContext.schoolId(),
                        tenantContext.schoolName(),
                        tenantContext.role(),
                        MembershipStatus.ACTIVE
                )
        );
    }

    public void establishAuthenticatedSession(
            UUID userId,
            String roleName,
            HttpServletRequest request,
            HttpServletResponse response,
            Instant now
    ) {
        AuthenticatedPrincipal principal = new AuthenticatedPrincipal(userId);
        UsernamePasswordAuthenticationToken authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + roleName))
        );

        // Rotate session ID to defend against session fixation before persisting context.
        HttpSession existing = request.getSession(true);
        sessionAuthenticationStrategy.onAuthentication(authentication, request, response);
        HttpSession session = request.getSession(false);
        if (session == null) {
            session = existing;
        }
        session.setAttribute(SessionConfig.SESSION_CREATED_AT_ATTR, now.toEpochMilli());

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
    }

    private void recordFailedLogin(UUID schoolId, UUID actorUserId, String reason) {
        auditService.recordIndependent(new AuditCommand(
                schoolId,
                actorUserId,
                "AUTH_LOGIN_FAILED",
                "user",
                actorUserId,
                AuditOutcome.FAILED,
                Map.of("reason", reason)
        ));
    }

    private static ApiException invalidCredentials() {
        return new ApiException(
                HttpStatus.UNAUTHORIZED,
                "INVALID_CREDENTIALS",
                "Invalid email or password."
        );
    }
}
