package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

/**
 * Persisted sparse teacher availability preference states.
 * Default {@code AVAILABLE} slots have no database row.
 */
public enum PreferenceType {
    UNAVAILABLE,
    PREFERRED,
    ADMIN_FREE_REQUIRED
}
