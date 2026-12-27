package io.github.mohammadm01.ismtimetables.shared.security;

import java.util.UUID;

/**
 * Immutable authorized school context passed from the identity module to business
 * modules without creating a dependency from business modules onto {@code identity}.
 */
public record AuthorizedSchool(
        UUID userId,
        UUID schoolId,
        UUID membershipId,
        String schoolName,
        String role
) {
}
