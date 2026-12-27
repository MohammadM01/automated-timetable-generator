package io.github.mohammadm01.ismtimetables.identity.application;

import java.util.Locale;

/**
 * Canonical email normalization used before lookup, uniqueness checks, and persistence.
 */
public final class EmailNormalizer {

    private EmailNormalizer() {
    }

    public static String normalize(String rawEmail) {
        if (rawEmail == null) {
            return "";
        }
        return rawEmail.trim().toLowerCase(Locale.ROOT);
    }
}
