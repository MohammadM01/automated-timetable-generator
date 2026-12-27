package io.github.mohammadm01.ismtimetables.identity.application;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.CurrentUserResponse;
import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.MembershipResponse;
import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.RegisterSchoolRequest;
import io.github.mohammadm01.ismtimetables.identity.domain.MembershipRole;
import io.github.mohammadm01.ismtimetables.identity.domain.MembershipStatus;
import io.github.mohammadm01.ismtimetables.identity.persistence.SchoolMembershipEntity;
import io.github.mohammadm01.ismtimetables.identity.persistence.SchoolMembershipRepository;
import io.github.mohammadm01.ismtimetables.identity.persistence.UserEntity;
import io.github.mohammadm01.ismtimetables.identity.persistence.UserRepository;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchoolOnboardingPort;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchoolSummary;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Atomic onboarding service creating a user account, school, default school settings,
 * active {@code PRINCIPAL} membership, and {@code SCHOOL_REGISTERED} audit event in a
 * single ACID transaction. Any failure rolls back everything so no orphan school persists.
 */
@Service
public class RegistrationService {

    private final UserRepository userRepository;
    private final SchoolMembershipRepository membershipRepository;
    private final SchoolOnboardingPort schoolOnboardingPort;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final Clock clock;

    public RegistrationService(
            UserRepository userRepository,
            SchoolMembershipRepository membershipRepository,
            SchoolOnboardingPort schoolOnboardingPort,
            PasswordEncoder passwordEncoder,
            AuditService auditService,
            Clock clock
    ) {
        this.userRepository = userRepository;
        this.membershipRepository = membershipRepository;
        this.schoolOnboardingPort = schoolOnboardingPort;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Transactional
    public CurrentUserResponse registerSchoolWithPrincipal(RegisterSchoolRequest request) {
        String normalizedEmail = EmailNormalizer.normalize(request.email());
        String schoolName = request.schoolName().trim();
        String principalName = request.principalName().trim();
        String timezone = validateTimezone(request.timezone().trim());

        // Pre-check avoids expensive Argon2id hashing on obvious duplicate emails;
        // database unique index uq_users_email_lower remains the authoritative race guard.
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw duplicateEmailException();
        }

        String passwordHash = passwordEncoder.encode(request.password());
        Instant now = Instant.now(clock);

        UserEntity user;
        try {
            user = userRepository.saveAndFlush(new UserEntity(normalizedEmail, passwordHash, principalName, now));
        } catch (DataIntegrityViolationException ex) {
            throw duplicateEmailException();
        }

        // Only insert school AFTER user unique constraint succeeds to minimize orphan rollbacks.
        SchoolSummary school = schoolOnboardingPort.createSchoolWithDefaultSettings(schoolName, timezone);
        SchoolMembershipEntity membership = membershipRepository.saveAndFlush(
                new SchoolMembershipEntity(school.schoolId(), user.getId(), MembershipRole.PRINCIPAL, now)
        );

        auditService.record(new AuditCommand(
                school.schoolId(),
                user.getId(),
                "SCHOOL_REGISTERED",
                "school",
                school.schoolId(),
                AuditOutcome.SUCCESS,
                Map.of("role", MembershipRole.PRINCIPAL.name())
        ));

        return new CurrentUserResponse(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                new MembershipResponse(
                        membership.getId(),
                        school.schoolId(),
                        school.name(),
                        membership.getRole(),
                        MembershipStatus.ACTIVE
                )
        );
    }

    private static String validateTimezone(String timezone) {
        try {
            return ZoneId.of(timezone).getId();
        } catch (DateTimeException ex) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "VALIDATION_FAILED",
                    "One or more fields are invalid.",
                    List.of(new ApiException.FieldViolation("timezone", "INVALID_TIMEZONE", "Unknown IANA timezone identifier."))
            );
        }
    }

    private static ApiException duplicateEmailException() {
        return new ApiException(
                HttpStatus.CONFLICT,
                "DUPLICATE_RESOURCE",
                "An account with this email already exists."
        );
    }
}
