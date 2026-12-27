package io.github.mohammadm01.ismtimetables.identity.api;

import io.github.mohammadm01.ismtimetables.identity.domain.MembershipRole;
import io.github.mohammadm01.ismtimetables.identity.domain.MembershipStatus;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Immutable request and response DTO records matching {@code docs/api/openapi.yaml}.
 * JPA entities are never exposed directly over HTTP.
 */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record CsrfTokenResponse(
            String headerName,
            String cookieName,
            String token
    ) {
    }

    public record RegisterSchoolRequest(
            @NotBlank(message = "School name is required.")
            @Size(min = 2, max = 160, message = "School name must be between 2 and 160 characters.")
            String schoolName,

            @NotBlank(message = "Timezone is required.")
            @Size(max = 64, message = "Timezone must be at most 64 characters.")
            String timezone,

            @NotBlank(message = "Principal name is required.")
            @Size(min = 2, max = 120, message = "Principal name must be between 2 and 120 characters.")
            String principalName,

            @NotBlank(message = "Email is required.")
            @Email(message = "Provide a valid email address.")
            @Size(max = 254, message = "Email must be at most 254 characters.")
            String email,

            @NotBlank(message = "Password is required.")
            @Size(min = 12, max = 128, message = "Password must be between 12 and 128 characters.")
            String password
    ) {
        public RegisterSchoolRequest {
            schoolName = schoolName == null ? null : schoolName.trim();
            timezone = timezone == null ? null : timezone.trim();
            principalName = principalName == null ? null : principalName.trim();
            email = email == null ? null : email.trim().toLowerCase(Locale.ROOT);
        }
    }

    public record LoginRequest(
            @NotBlank(message = "Email is required.")
            @Email(message = "Provide a valid email address.")
            @Size(max = 254, message = "Email must be at most 254 characters.")
            String email,

            @NotBlank(message = "Password is required.")
            @Size(min = 1, max = 128, message = "Password must be at most 128 characters.")
            String password
    ) {
        public LoginRequest {
            email = email == null ? null : email.trim().toLowerCase(Locale.ROOT);
        }
    }

    public record MembershipResponse(
            UUID membershipId,
            UUID schoolId,
            String schoolName,
            MembershipRole role,
            MembershipStatus status
    ) {
    }

    public record CurrentUserResponse(
            UUID userId,
            String email,
            String fullName,
            MembershipResponse membership
    ) {
    }

    public record SessionSummaryResponse(
            UUID sessionRef,
            boolean current,
            Instant createdAt,
            Instant lastAccessedAt,
            Instant expiresAt
    ) {
    }

    public record SessionListResponse(
            List<SessionSummaryResponse> items
    ) {
    }
}
