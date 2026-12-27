package io.github.mohammadm01.ismtimetables.schoolconfig.application;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchoolStatus;
import java.util.UUID;

/**
 * Immutable summary of a tenant school exposed across module boundaries.
 */
public record SchoolSummary(
        UUID schoolId,
        String name,
        String timezone,
        SchoolStatus status
) {
}
