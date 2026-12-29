package io.github.mohammadm01.ismtimetables.timetable.application;

import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftPenaltyItem;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Public read port exposing immutable historical timetable sources (published, superseded,
 * draft, or generated alternative) to sibling modules such as {@code reporting}, without
 * leaking {@code timetable.infrastructure} or {@code generation.infrastructure}.
 */
public interface TimetableReportReadPort {

    Optional<ReportSourceData> loadVersionForSchool(UUID schoolId, UUID versionId);

    Optional<ReportSourceData> loadAlternativeForSchool(UUID schoolId, UUID jobId, UUID alternativeId);

    List<ReportSourceSummary> listSourcesForSchoolYear(UUID schoolId, UUID academicYearId);

    record ReportSourceSummary(
            String sourceType,
            UUID versionId,
            UUID jobId,
            UUID alternativeId,
            UUID academicYearId,
            String academicYearLabel,
            Integer versionNumber,
            String name,
            String status,
            long snapshotConfigRevision,
            long currentConfigRevision,
            boolean stale,
            boolean hasDisplayMetadata,
            Long qualityScore,
            int totalPeriods,
            Instant timestamp
    ) {
    }

    record ReportSourceData(
            String sourceType,
            UUID versionId,
            UUID jobId,
            UUID alternativeId,
            UUID schoolId,
            String schoolName,
            String schoolAddress,
            UUID academicYearId,
            String academicYearLabel,
            Integer versionNumber,
            String name,
            String status,
            long snapshotConfigRevision,
            long snapshotCalendarRevision,
            long currentConfigRevision,
            boolean stale,
            String canonicalHash,
            Long qualityScore,
            List<SoftPenaltyItem> qualityBreakdown,
            String inputSnapshotJson,
            String displayMetadataJson,
            List<ScheduledLesson> lessons,
            String createdByName,
            String publishedByName,
            Instant publishedAt,
            Instant updatedAt
    ) {
    }
}
