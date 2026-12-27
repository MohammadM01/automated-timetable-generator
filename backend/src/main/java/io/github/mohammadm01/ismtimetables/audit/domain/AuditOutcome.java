package io.github.mohammadm01.ismtimetables.audit.domain;

/**
 * Recorded outcome for an append-only audit event.
 */
public enum AuditOutcome {
    SUCCESS,
    DENIED,
    FAILED
}
