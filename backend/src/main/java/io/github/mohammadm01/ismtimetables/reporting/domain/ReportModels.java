package io.github.mohammadm01.ismtimetables.reporting.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Authoritative immutable reporting domain model shared across Excel (POI),
 * PDF (Apache FOP), and Print Preview JSON projections.
 * Built strictly from frozen historical timetable snapshots and display metadata.
 */
public final class ReportModels {

    private ReportModels() {
    }

    public enum ExportScope {
        CLASS_SINGLE,
        STANDARD,
        ALL_CLASSES,
        CONSOLIDATED_CLASSES,
        TEACHER_SINGLE,
        TEACHERS_MULTIPLE,
        ALL_TEACHERS,
        CONSOLIDATED_TEACHERS,
        COMPLETE_PACKAGE,
        WORKLOAD_REPORT
    }

    public enum PageSize {
        A4,
        A3
    }

    public enum ColorMode {
        COLOR,
        MONOCHROME
    }

    public enum CellState {
        OCCUPIED,
        FREE,
        UNAVAILABLE,
        BREAK,
        NON_EXISTENT,
        UNUSED_CLASS_PERIOD
    }

    public record ReportHeader(
            String schoolName,
            String schoolAddress,
            String academicYearLabel,
            UUID academicYearId,
            UUID versionId,
            UUID jobId,
            UUID alternativeId,
            Integer versionNumber,
            String timetableName,
            String status,
            long snapshotConfigRevision,
            long snapshotCalendarRevision,
            long currentConfigRevision,
            boolean stale,
            String canonicalHash,
            Long qualityScore,
            String ruleProfileName,
            int ruleProfileVersion,
            String createdByName,
            String publishedByName,
            Instant publishedAt,
            Instant exportedAt
    ) {
    }

    public record ReportDay(
            UUID dayId,
            int dayOfWeek,
            String dayName,
            String dayShort,
            int teachingPeriodCount
    ) {
    }

    public record ReportRow(
            String rowKey,
            boolean separator,
            int sequenceNo,
            Integer teachingSequenceNo,
            String label,
            String timeRange
    ) {
    }

    public record ReportCell(
            CellState state,
            UUID dayId,
            UUID slotId,
            String primaryText,
            String secondaryText,
            String compactLine1,
            String compactLine2,
            String subjectCode,
            String teacherCode,
            String classDisplayName,
            String colorHex,
            boolean locked,
            boolean doubleBlock,
            int durationPeriods,
            boolean doublePartSecond,
            String note
    ) {
    }

    public record ClassScheduleTable(
            UUID classSectionId,
            UUID standardId,
            String standardName,
            String divisionLabel,
            String displayName,
            int weeklyCapacity,
            int requiredPeriods,
            int occupiedPeriods,
            int unusedPeriods,
            int unavailablePeriods,
            int lockedPeriods,
            int doubleBlocks,
            Map<Integer, Integer> dailyOccupied,
            List<List<ReportCell>> rows
    ) {
    }

    public record TeacherScheduleTable(
            UUID teacherId,
            String teacherCode,
            String displayName,
            boolean principalProfile,
            int maxDailyPeriods,
            int maxWeeklyPeriods,
            int weeklyAvailablePeriods,
            int occupiedPeriods,
            int freePeriods,
            int unavailablePeriods,
            int lockedPeriods,
            int doubleBlocks,
            Map<Integer, Integer> dailyOccupied,
            Map<Integer, Integer> dailyFree,
            Map<Integer, Integer> dailyUnavailable,
            List<List<ReportCell>> rows
    ) {
    }

    public record SubjectAllocationRow(
            UUID subjectId,
            String code,
            String name,
            String category,
            String colorHex,
            int classCount,
            int teacherCount,
            int requiredPeriods,
            int scheduledPeriods,
            int lockedPeriods,
            int doubleBlocks
    ) {
    }

    public record QualityPenaltyRow(
            String constraintCode,
            String description,
            int violations,
            long weight,
            long penalty
    ) {
    }

    public record SubjectLegendItem(
            String code,
            String name,
            String category,
            String colorHex
    ) {
    }

    public record TeacherLegendItem(
            String code,
            String displayName,
            boolean principalProfile,
            int weeklyPeriods,
            int maxWeeklyPeriods
    ) {
    }

    public record ReportSummaryStats(
            int classCount,
            int teacherCount,
            int activeTeachingTeacherCount,
            int subjectCount,
            int assignmentCount,
            int totalClassCapacity,
            int totalRequiredPeriods,
            int totalOccupiedPeriods,
            int totalUnusedClassPeriods,
            int totalTeacherFreePeriods,
            int totalTeacherUnavailablePeriods,
            int totalLockedPeriods,
            int totalDoubleBlocks,
            int totalDoublePeriods,
            boolean principalTeachingEnabled,
            int principalWeeklyPeriods,
            int principalMaxWeeklyPeriods,
            int hardViolationCount
    ) {
    }

    public record TimetableReportModel(
            ReportHeader header,
            ReportSummaryStats stats,
            List<ReportDay> workingDays,
            List<ReportRow> unifiedRows,
            List<ClassScheduleTable> classes,
            List<TeacherScheduleTable> teachers,
            List<SubjectAllocationRow> subjectAllocations,
            List<QualityPenaltyRow> qualityBreakdown,
            List<SubjectLegendItem> subjectLegend,
            List<TeacherLegendItem> teacherLegend
    ) {
    }
}
