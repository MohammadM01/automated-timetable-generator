package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

/**
 * Configurable handling of unused class slots in future timetable generation (OQ-002).
 * Aligned strictly with OpenAPI {@code UnusedSlotPolicy}.
 */
public enum UnusedSlotPolicy {
    REQUIRE_FULL,
    ALLOW_FREE_PERIODS,
    PREFER_END_OF_DAY
}
