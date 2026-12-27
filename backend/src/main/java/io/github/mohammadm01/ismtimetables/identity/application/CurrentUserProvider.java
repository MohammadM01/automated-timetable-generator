package io.github.mohammadm01.ismtimetables.identity.application;

import io.github.mohammadm01.ismtimetables.identity.domain.AuthenticatedPrincipal;
import io.github.mohammadm01.ismtimetables.identity.persistence.UserEntity;
import io.github.mohammadm01.ismtimetables.identity.persistence.UserRepository;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves the authenticated principal strictly from the Spring SecurityContext
 * and validates that the account still exists and remains active in PostgreSQL.
 */
@Service
public class CurrentUserProvider {

    private final UserRepository userRepository;

    public CurrentUserProvider(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public UUID requireAuthenticatedUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof AuthenticatedPrincipal principal)) {
            throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Please sign in to continue."
            );
        }
        return principal.userId();
    }

    @Transactional(readOnly = true)
    public CurrentUser requireActiveUser() {
        UUID userId = requireAuthenticatedUserId();
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.UNAUTHORIZED,
                        "AUTHENTICATION_REQUIRED",
                        "Please sign in to continue."
                ));
        if (!user.isActive()) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED",
                    "You do not have permission to perform this action."
            );
        }
        return new CurrentUser(user.getId(), user.getEmail(), user.getDisplayName());
    }

    public record CurrentUser(UUID userId, String email, String displayName) {
    }
}
