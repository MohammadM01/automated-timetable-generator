package io.github.mohammadm01.ismtimetables.identity.application;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.identity.domain.TenantContext;
import io.github.mohammadm01.ismtimetables.identity.persistence.SchoolMembershipEntity;
import io.github.mohammadm01.ismtimetables.identity.persistence.SchoolMembershipRepository;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchoolOnboardingPort;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchoolSummary;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchoolStatus;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves authoritative request-scoped {@link TenantContext} directly from active
 * PostgreSQL membership and school records.
 * <p>
 * Client-supplied {@code schoolId} values are NEVER trusted as authorization evidence.
 * If multiple active memberships exist for one user, this resolver fails explicitly
 * rather than arbitrarily selecting an unordered row.
 */
@Service
public class TenantContextResolver {

    private final CurrentUserProvider currentUserProvider;
    private final SchoolMembershipRepository membershipRepository;
    private final SchoolOnboardingPort schoolOnboardingPort;
    private final AuditService auditService;

    public TenantContextResolver(
            CurrentUserProvider currentUserProvider,
            SchoolMembershipRepository membershipRepository,
            SchoolOnboardingPort schoolOnboardingPort,
            AuditService auditService
    ) {
        this.currentUserProvider = currentUserProvider;
        this.membershipRepository = membershipRepository;
        this.schoolOnboardingPort = schoolOnboardingPort;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public TenantContext resolveForCurrentUser() {
        UUID userId = currentUserProvider.requireActiveUser().userId();
        return resolveForUser(userId);
    }

    @Transactional(readOnly = true)
    public TenantContext resolveForUser(UUID userId) {
        List<SchoolMembershipEntity> activeMemberships =
                membershipRepository.findByUserIdAndActiveTrueOrderByCreatedAtAscIdAsc(userId);

        if (activeMemberships.isEmpty()) {
            auditService.recordIndependent(new AuditCommand(
                    null,
                    userId,
                    "AUTH_MEMBERSHIP_DENIED",
                    "school_membership",
                    null,
                    AuditOutcome.DENIED,
                    Map.of("reason", "no_active_membership")
            ));
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED",
                    "You do not have permission to perform this action."
            );
        }

        if (activeMemberships.size() > 1) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "MULTIPLE_ACTIVE_MEMBERSHIPS",
                    "Multiple active school memberships exist for this account; explicit school selection is required."
            );
        }

        SchoolMembershipEntity membership = activeMemberships.getFirst();
        SchoolSummary school = schoolOnboardingPort.findSchoolSummary(membership.getSchoolId())
                .orElseThrow(() -> new ApiException(
                        HttpStatus.FORBIDDEN,
                        "ACCESS_DENIED",
                        "You do not have permission to perform this action."
                ));

        if (school.status() != SchoolStatus.ACTIVE) {
            auditService.recordIndependent(new AuditCommand(
                    school.schoolId(),
                    userId,
                    "AUTH_SCHOOL_INACTIVE_DENIED",
                    "school",
                    school.schoolId(),
                    AuditOutcome.DENIED,
                    Map.of("schoolStatus", school.status().name())
            ));
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED",
                    "You do not have permission to perform this action."
            );
        }

        return new TenantContext(
                userId,
                school.schoolId(),
                membership.getId(),
                school.name(),
                membership.getRole()
        );
    }
}
