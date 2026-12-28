package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

/**
 * Slot-level preference categories for FR-028.
 * {@code PREFERRED} and {@code AVOIDED} are soft objectives (CON-S04 / CON-S05);
 * {@code PROHIBITED} is a hard restriction excluding the slot from the subject's domain.
 */
public enum SubjectSlotPreferenceType {
    PREFERRED,
    AVOIDED,
    PROHIBITED
}
