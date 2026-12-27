package io.github.mohammadm01.ismtimetables.identity.domain;

import java.io.Serializable;
import java.security.Principal;
import java.util.UUID;

/**
 * Minimal serializable principal stored inside Spring Session JDBC.
 * Intentionally holds ONLY the immutable user UUID — never JPA entities,
 * passwords, password hashes, full user records, or school configuration.
 */
public record AuthenticatedPrincipal(UUID userId) implements Principal, Serializable {

    private static final long serialVersionUID = 1L;

    @Override
    public String getName() {
        return userId.toString();
    }
}
