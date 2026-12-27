package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

/**
 * Configurable handling of unused class slots in future timetable generation (OQ-002).
 */
public enum UnusedSlotPolicy {
    REQUIRE_FULL,
    ALLOW_FREE,
    PREFER_END_OF_DAY
}
