package io.github.mohammadm01.ismtimetables.substitution.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Pure domain contracts for Phase F12 Automatic Teacher Substitution Management.
 * Kept strictly framework-free and decoupled from OR-Tools native bindings.
 */
public final class SubstitutionModels {

    private SubstitutionModels() {
    }

    public enum EligibilityMode {
        SAME_SUBJECT_AND_STANDARD,
        SAME_SUBJECT,
        GENERAL_SUPERVISION
    }

    public enum AbsenceScope {
        FULL_DAY,
        SELECTED_PERIODS
    }

    public enum AbsenceCategory {
        SICK,
        CASUAL,
        OFFICIAL_DUTY,
        TRAINING,
        PERSONAL,
        OTHER
    }

    public enum AbsenceStatus {
        ACTIVE,
        CANCELLED
    }

    public enum PlanStatus {
        DRAFT,
        CONFIRMED,
        NEEDS_REVIEW,
        ARCHIVED
    }

    public enum AssignmentStatus {
        SUGGESTED,
        CONFIRMED,
        UNCOVERED,
        CANCELLED
    }

    public enum AssignmentSource {
        AUTO,
        MANUAL
    }

    public record SubstitutionPolicy(
            UUID id,
            UUID schoolId,
            UUID academicYearId,
            EligibilityMode eligibilityMode,
            boolean allowPrincipalSubstitution,
            boolean respectProtectedFreePeriods,
            int maxSubstitutionsPerDay,
            int maxSubstitutionsPerWeek,
            int weightSubjectMatch,
            int weightClassFamiliarity,
            int weightRecentSubLoad,
            int weightDailyLoad,
            int weightConsecutive,
            int weightFreeTime,
            long versionLock
    ) {
        public static SubstitutionPolicy defaults(UUID schoolId, UUID yearId) {
            return new SubstitutionPolicy(
                    null, schoolId, yearId,
                    EligibilityMode.SAME_SUBJECT,
                    false, true, 2, 6,
                    40, 20, 25, 15, 15, 10, 0L
            );
        }
    }

    public record TeacherAbsenceRecord(
            UUID id,
            UUID schoolId,
            UUID academicYearId,
            UUID teacherId,
            String teacherCode,
            String teacherName,
            LocalDate startDate,
            LocalDate endDate,
            AbsenceScope scope,
            List<UUID> slotIds,
            AbsenceCategory category,
            String privateNotes,
            AbsenceStatus status,
            long versionLock,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    /** A cohesive affected lesson (1 single slot or 2 consecutive slots sharing a double block). */
    public record AffectedLessonGroup(
            UUID blockGroupId,
            UUID classSectionId,
            String classLabel,
            UUID standardId,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            UUID originalTeacherId,
            String originalTeacherCode,
            String originalTeacherName,
            List<UUID> timeSlotIds,
            List<Integer> teachingSequenceNos,
            List<String> slotLabels,
            int durationPeriods,
            boolean locked,
            UUID lockedSubstituteTeacherId
    ) {
    }

    /** Precomputed teacher state for the target date (derived strictly from immutable snapshot + recent subs). */
    public record CandidateTeacherState(
            UUID teacherId,
            String teacherCode,
            String displayName,
            boolean active,
            boolean teachingEnabled,
            boolean principalProfile,
            int maxDailyPeriods,
            int maxConsecutivePeriods,
            int minFreePeriodsPerDay,
            int regularDailyPeriods,
            int recentSubCountWeek,
            int recentSubCountMonth,
            Set<UUID> teachingSlotIds,
            Set<UUID> unavailableSlotIds,
            Set<UUID> absentSlotIds,
            Set<UUID> busyOtherSubSlotIds,
            Set<UUID> eligibleSubjectIds,
            Map<UUID, Set<UUID>> eligibleStandardsBySubject,
            Set<UUID> familiarClassSectionIds,
            int totalTeachingSlotsInDay
    ) {
    }

    public record CandidateScore(
            UUID teacherId,
            String teacherCode,
            String teacherName,
            EligibilityMode eligibilityTier,
            int score,
            int regularDailyPeriods,
            int recentSubCountWeek,
            String explanation
    ) {
    }

    public record SolvedGroupAssignment(
            UUID blockGroupId,
            UUID substituteTeacherId, // null if uncovered
            EligibilityMode eligibilityTier,
            int score,
            String explanation,
            List<CandidateScore> alternatives
    ) {
    }

    public record SubstitutionSolveResult(
            List<SolvedGroupAssignment> assignments,
            int totalAffectedPeriods,
            int coveredPeriods,
            int uncoveredPeriods,
            long solverDurationMs,
            String solverStatus,
            boolean independentlyValid,
            List<String> validationErrors
    ) {
    }

    public record SubstitutionAssignmentView(
            UUID id,
            UUID blockGroupId,
            UUID classSectionId,
            String classLabel,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            UUID originalTeacherId,
            String originalTeacherCode,
            String originalTeacherName,
            UUID substituteTeacherId,
            String substituteTeacherCode,
            String substituteTeacherName,
            UUID timeSlotId,
            int teachingSequenceNo,
            String slotLabel,
            int durationPeriods,
            AssignmentStatus status,
            AssignmentSource source,
            boolean locked,
            String eligibilityTier,
            int score,
            String explanation,
            long versionLock
    ) {
    }

    public record SubstitutionPlanView(
            UUID id,
            UUID academicYearId,
            LocalDate planDate,
            UUID publishedVersionId,
            Integer publishedVersionNumber,
            boolean publicationStale,
            PlanStatus status,
            int totalAffectedPeriods,
            int coveredPeriods,
            int uncoveredPeriods,
            long solverDurationMs,
            EligibilityMode eligibilityMode,
            String reviewReason,
            Instant confirmedAt,
            long versionLock,
            List<SubstitutionAssignmentView> assignments
    ) {
    }

    public record SubstitutionDashboardSummary(
            LocalDate date,
            String timezone,
            int teachersAbsentToday,
            int lessonsRequiringCoverage,
            int confirmedSubstitutions,
            int uncoveredPeriods,
            boolean needsReview,
            UUID publishedVersionId
    ) {
    }

    public record MonthlyWorkloadRow(
            UUID teacherId,
            String teacherCode,
            String teacherName,
            int confirmedPeriods,
            int totalDaysCovered
    ) {
    }

    public record DailyHistoryRow(
            UUID planId,
            LocalDate planDate,
            PlanStatus status,
            int totalAffectedPeriods,
            int coveredPeriods,
            int uncoveredPeriods,
            boolean publicationStale,
            Instant confirmedAt
    ) {
    }
}
