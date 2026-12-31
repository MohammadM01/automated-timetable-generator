package io.github.mohammadm01.ismtimetables.identity.application;

import io.github.mohammadm01.ismtimetables.identity.persistence.UserEntity;
import io.github.mohammadm01.ismtimetables.identity.persistence.UserRepository;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.PrincipalReauthPort;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implements {@link PrincipalReauthPort} using the application's Argon2id {@link PasswordEncoder}.
 * Passwords are never logged or persisted.
 */
@Service
public class IdentityReauthAdapter implements PrincipalReauthPort {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public IdentityReauthAdapter(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional(readOnly = true)
    public String requireActiveUserEmail(UUID userId) {
        UserEntity user = userRepository.findById(userId)
                .filter(UserEntity::isActive)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.UNAUTHORIZED,
                        "AUTHENTICATION_REQUIRED",
                        "Please sign in to continue."
                ));
        return user.getEmail();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean verifyCurrentPassword(UUID userId, String rawPassword) {
        if (rawPassword == null || rawPassword.isBlank()) {
            return false;
        }
        return userRepository.findById(userId)
                .filter(UserEntity::isActive)
                .map(user -> passwordEncoder.matches(rawPassword, user.getPasswordHash()))
                .orElse(false);
    }
}
