package io.github.mohammadm01.ismtimetables.schoolconfig.application;

import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * High-performance, tenant-scoped bulk import facade for {@code schoolimport}.
 * Keeps all persistence strictly encapsulated inside {@code schoolconfig} while
 * acquiring {@code schools}/{@code academic_years} locks once, prefetching state once,
 * validating domain invariants in memory, using batched {@code saveAll}, and bumping
 * {@code scheduling_config_revision} once per committed workbook.
 */
public interface BulkSchoolConfigImportOperations {

    record StandardItem(String code, String name, Integer sortOrder) {}
    record DivisionItem(String standardCode, String code, String name) {}
    record SubjectItem(String code, String name, String category, String colorHex) {}
    record TeacherItem(String teacherCode, String displayName, String employmentType, boolean principalProfile, Boolean active) {
        public TeacherItem(String teacherCode, String displayName, String employmentType, boolean principalProfile) {
            this(teacherCode, displayName, employmentType, principalProfile, Boolean.TRUE);
        }
    }
    record WorkloadItem(
            String teacherCode,
            boolean teachingEnabled,
            Integer maxDailyPeriods,
            Integer maxWeeklyPeriods,
            Integer minFreePeriodsPerDay,
            Integer maxConsecutivePeriods,
            Integer targetWeeklyPeriods
    ) {}
    record AvailabilityItem(String teacherCode, int dayOfWeek, int sequenceNo, String state, String reason) {}
    record CurriculumItem(
            String standardCode,
            String divisionCode,
            String subjectCode,
            int weeklyPeriods,
            int singlePeriods,
            int doubleBlocks,
            Integer dailyMaxPeriods,
            Integer minDistinctDays
    ) {}
    record EligibilityItem(String teacherCode, String subjectCode, String standardCode) {}
    record AssignmentItem(String standardCode, String divisionCode, String subjectCode, String teacherCode) {}
    record LockedLessonItem(
            int rowNumber,
            String standardCode,
            String divisionCode,
            String subjectCode,
            String teacherCode,
            int dayOfWeek,
            int teachingSequenceNo,
            int durationPeriods,
            String reason
    ) {}

    record BulkImportCommand(
            UUID academicYearId,
            boolean updateExisting,
            boolean createMissing,
            boolean calendarChanged,
            int calendarSlotCount,
            List<StandardItem> standards,
            List<DivisionItem> divisions,
            List<SubjectItem> subjects,
            List<TeacherItem> teachers,
            List<WorkloadItem> workloads,
            List<AvailabilityItem> availabilities,
            List<CurriculumItem> curriculum,
            List<EligibilityItem> eligibilities,
            List<AssignmentItem> assignments,
            List<LockedLessonItem> lockedLessons
    ) {
        public BulkImportCommand(
                UUID academicYearId,
                boolean updateExisting,
                boolean calendarChanged,
                int calendarSlotCount,
                List<StandardItem> standards,
                List<DivisionItem> divisions,
                List<SubjectItem> subjects,
                List<TeacherItem> teachers,
                List<WorkloadItem> workloads,
                List<AvailabilityItem> availabilities,
                List<CurriculumItem> curriculum,
                List<EligibilityItem> eligibilities,
                List<AssignmentItem> assignments,
                List<LockedLessonItem> lockedLessons
        ) {
            this(academicYearId, updateExisting, true, calendarChanged, calendarSlotCount,
                    standards, divisions, subjects, teachers, workloads, availabilities,
                    curriculum, eligibilities, assignments, lockedLessons);
        }
    }

    record BulkImportOutcome(
            int createdCount,
            int updatedCount,
            int skippedCount,
            long resultingConfigRevision,
            Map<String, Integer> perSheetCreated,
            Map<String, Integer> perSheetUpdated,
            int queryGroupsExecuted
    ) {}

    record EligibilitySnapshot(
            Map<String, java.util.Set<String>> subjectCodesByTeacherCode,
            Map<String, java.util.Set<String>> scopedKeysByTeacherCode
    ) {
        public EligibilitySnapshot(Map<String, java.util.Set<String>> subjectCodesByTeacherCode) {
            this(subjectCodesByTeacherCode, Map.of());
        }
    }

    default EligibilitySnapshot loadEligibilityCodesByTeacherCode(AuthorizedSchool auth) {
        return loadEligibilityCodesByTeacherCode(auth, null);
    }

    EligibilitySnapshot loadEligibilityCodesByTeacherCode(AuthorizedSchool auth, UUID academicYearId);

    BulkImportOutcome applyBulkImport(AuthorizedSchool auth, BulkImportCommand command);
}
