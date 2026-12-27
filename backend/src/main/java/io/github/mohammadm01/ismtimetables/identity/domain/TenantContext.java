package io.github.mohammadm01.ismtimetables.identity.domain;

import java.util.UUID;

/**
 * Authoritative request-scoped tenant context resolved strictly from active
 * PostgreSQL membership records — never from client-supplied headers, query params,
 * or request bodies.
 */
public record TenantContext(
        UUID userId,
        UUID schoolId,
        UUID membershipId,
        String schoolName,
        MembershipRole role
) {
}
