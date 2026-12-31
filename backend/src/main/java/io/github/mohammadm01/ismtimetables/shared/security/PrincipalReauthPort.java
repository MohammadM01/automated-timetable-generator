package io.github.mohammadm01.ismtimetables.shared.security;

import java.util.UUID;

/**
 * Narrow cross-module port allowing privileged operations (e.g. school data reset,
 * account deletion) to re-verify the active user's password and read their email
 * without importing {@code identity} persistence repositories.
 */
public interface PrincipalReauthPort {

    String requireActiveUserEmail(UUID userId);

    boolean verifyCurrentPassword(UUID userId, String rawPassword);
}
