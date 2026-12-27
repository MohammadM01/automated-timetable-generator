package io.github.mohammadm01.ismtimetables.identity.api;

import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.MembershipResponse;
import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.SessionListResponse;
import io.github.mohammadm01.ismtimetables.identity.application.SchoolAuthorizationService;
import io.github.mohammadm01.ismtimetables.identity.application.SessionManagementService;
import io.github.mohammadm01.ismtimetables.identity.application.TenantContextResolver;
import io.github.mohammadm01.ismtimetables.identity.domain.MembershipStatus;
import io.github.mohammadm01.ismtimetables.identity.domain.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Current-school membership and self-service session management endpoints.
 * School ownership is resolved strictly from active database memberships.
 */
@RestController
@RequestMapping("/api/v1/schools/current")
public class CurrentSchoolController {

    private final SchoolAuthorizationService authorizationService;
    private final TenantContextResolver tenantContextResolver;
    private final SessionManagementService sessionManagementService;

    public CurrentSchoolController(
            SchoolAuthorizationService authorizationService,
            TenantContextResolver tenantContextResolver,
            SessionManagementService sessionManagementService
    ) {
        this.authorizationService = authorizationService;
        this.tenantContextResolver = tenantContextResolver;
        this.sessionManagementService = sessionManagementService;
    }

    @GetMapping("/membership")
    public ResponseEntity<MembershipResponse> getCurrentMembership() {
        TenantContext ctx = authorizationService.requirePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new MembershipResponse(
                        ctx.membershipId(),
                        ctx.schoolId(),
                        ctx.schoolName(),
                        ctx.role(),
                        MembershipStatus.ACTIVE
                ));
    }

    @GetMapping("/sessions")
    public ResponseEntity<SessionListResponse> listMySessions(HttpServletRequest request) {
        TenantContext ctx = tenantContextResolver.resolveForCurrentUser();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new SessionListResponse(sessionManagementService.listActiveSessions(ctx, request)));
    }

    @DeleteMapping("/sessions/{sessionRef}")
    public ResponseEntity<Void> revokeMySession(@PathVariable UUID sessionRef) {
        TenantContext ctx = tenantContextResolver.resolveForCurrentUser();
        sessionManagementService.revokeSession(ctx, sessionRef);
        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build();
    }
}
