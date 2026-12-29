package io.github.mohammadm01.ismtimetables.generation.application;

import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Clean public read port exposing an immutable generation job's snapshot JSON,
 * safe display metadata JSON, and validated alternative placements to sibling
 * modules (e.g., {@code timetable}) without leaking {@code generation.infrastructure}.
 */
public interface GenerationSnapshotReadPort {

    Optional<AlternativeSnapshotSeed> loadAlternativeSeedForSchool(
            UUID schoolId,
            UUID jobId,
            UUID alternativeId
    );

    long currentConfigRevision(UUID schoolId);

    boolean isAcademicYearActive(UUID schoolId, UUID academicYearId);

    String findUserFullName(UUID userId);

    record AlternativeSnapshotSeed(
            UUID jobId,
            UUID alternativeId,
            String alternativeCode,
            UUID academicYearId,
            long snapshotConfigRevision,
            long snapshotCalendarRevision,
            String inputSnapshotJson,
            String displayMetadataJson,
            String canonicalHash,
            Long qualityScore,
            String qualityBreakdownJson,
            List<ScheduledLesson> lessons
    ) {
    }
}
