package io.github.mohammadm01.ismtimetables.identity.application;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.identity.domain.MembershipRole;
import io.github.mohammadm01.ismtimetables.identity.domain.TenantContext;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Enforces role and tenant ownership boundaries with independent denial auditing.
 */
@Service
public class SchoolAuthorizationService implements TenantPrincipalPort {

    private final TenantContextResolver tenantContextResolver;
    private final AuditService auditService;

    public SchoolAuthorizationService(TenantContextResolver tenantContextResolver, AuditService auditService) {
        this.tenantContextResolver = tenantContextResolver;
        this.auditService = auditService;
    }

    @Override
    public AuthorizedSchool requireActivePrincipal() {
        TenantContext ctx = requirePrincipal();
        return new AuthorizedSchool(
                ctx.userId(),
                ctx.schoolId(),
                ctx.membershipId(),
                ctx.schoolName(),
                ctx.role().name()
        );
    }

    public TenantContext requirePrincipal() {
        TenantContext ctx = tenantContextResolver.resolveForCurrentUser();
        if (ctx.role() != MembershipRole.PRINCIPAL) {
            auditService.recordIndependent(new AuditCommand(
                    ctx.schoolId(),
                    ctx.userId(),
                    "AUTH_ROLE_DENIED",
                    "school_membership",
                    ctx.membershipId(),
                    AuditOutcome.DENIED,
                    Map.of("requiredRole", MembershipRole.PRINCIPAL.name())
            ));
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED",
                    "You do not have permission to perform this action."
            );
        }
        return ctx;
    }

    public void requireMatchingSchool(TenantContext ctx, UUID targetSchoolId) {
        if (targetSchoolId == null || !ctx.schoolId().equals(targetSchoolId)) {
            auditService.recordIndependent(new AuditCommand(
                    ctx.schoolId(),
                    ctx.userId(),
                    "AUTH_TENANT_DENIED",
                    "school",
                    null,
                    AuditOutcome.DENIED,
                    Map.of("reason", "cross_tenant_mismatch")
            ));
            throw new ApiException(
                    HttpStatus.NOT_FOUND,
                    "RESOURCE_NOT_FOUND",
                    "The requested resource was not found."
            );
        }
    }
}
