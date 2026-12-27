package io.github.mohammadm01.ismtimetables.identity.domain;

/**
 * Membership roles supported in the database schema.
 * Initial V1.0 onboarding assigns strictly {@link #PRINCIPAL}.
 */
public enum MembershipRole {
    PRINCIPAL,
    COORDINATOR,
    SCHOOL_ADMIN,
    TEACHER
}
