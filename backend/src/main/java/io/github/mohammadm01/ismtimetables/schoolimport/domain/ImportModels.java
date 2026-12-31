package io.github.mohammadm01.ismtimetables.schoolimport.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Strongly-typed, formula-free domain contracts for Phase F11 Excel Import & School Onboarding.
 */
public final class ImportModels {

    private ImportModels() {
    }

    public enum ImportScope {
        FULL_SCHOOL,
        CALENDAR,
        STANDARDS,
        DIVISIONS,
        SUBJECTS,
        TEACHERS,
        WORKLOAD,
        AVAILABILITY,
        CURRICULUM,
        ELIGIBILITY,
        ASSIGNMENTS,
        LOCKED_LESSONS
    }

    public enum ConflictMode {
        CREATE_ONLY,
        UPDATE_ONLY,
        CREATE_AND_UPDATE
    }

    public enum BatchStatus {
        NEEDS_MAPPING,
        VALIDATED,
        VALIDATION_FAILED,
        COMMITTED,
        EXPIRED,
        CANCELLED
    }

    public enum IssueSeverity {
        ERROR,
        WARNING
    }

    public enum ImportSheetType {
        CALENDAR("Academic Calendar", ImportScope.CALENDAR),
        STANDARDS("Standards", ImportScope.STANDARDS),
        DIVISIONS("Class Divisions", ImportScope.DIVISIONS),
        SUBJECTS("Subjects", ImportScope.SUBJECTS),
        TEACHERS("Teachers", ImportScope.TEACHERS),
        WORKLOAD("Teacher Workload", ImportScope.WORKLOAD),
        AVAILABILITY("Teacher Availability", ImportScope.AVAILABILITY),
        CURRICULUM("Curriculum", ImportScope.CURRICULUM),
        ELIGIBILITY("Teacher Eligibility", ImportScope.ELIGIBILITY),
        ASSIGNMENTS("Teaching Assignments", ImportScope.ASSIGNMENTS),
        LOCKED_LESSONS("Locked Lessons", ImportScope.LOCKED_LESSONS);

        private final String displayName;
        private final ImportScope scope;

        ImportSheetType(String displayName, ImportScope scope) {
            this.displayName = displayName;
            this.scope = scope;
        }

        public String displayName() {
            return displayName;
        }

        public ImportScope scope() {
            return scope;
        }
    }

    public record ImportIssue(
            String sheet,
            int rowNumber,
            String column,
            String rejectedValue,
            IssueSeverity severity,
            String code,
            String message,
            String suggestedFix
    ) {
    }

    public record ColumnFieldSpec(
            String fieldKey,
            String header,
            boolean required,
            String description,
            String example,
            List<String> aliases
    ) {
    }

    public record SheetMappingProposal(
            ImportSheetType sheetType,
            String sourceSheetName,
            List<String> sourceHeaders,
            Map<String, String> mappedFields,
            Map<String, List<String>> ambiguousCandidates,
            List<String> missingRequiredFields,
            boolean needsConfirmation,
            Map<String, List<String>> sampleValuesByHeader,
            List<ColumnFieldSpec> fieldSpecs,
            List<String> ignoredHeaders
    ) {
        public SheetMappingProposal(
                ImportSheetType sheetType,
                String sourceSheetName,
                List<String> sourceHeaders,
                Map<String, String> mappedFields,
                Map<String, List<String>> ambiguousCandidates,
                List<String> missingRequiredFields,
                boolean needsConfirmation
        ) {
            this(sheetType, sourceSheetName, sourceHeaders, mappedFields, ambiguousCandidates,
                    missingRequiredFields, needsConfirmation, Map.of(), List.of(), List.of());
        }
    }

    public record SheetPreviewCounts(
            ImportSheetType sheetType,
            String sheetName,
            int totalRows,
            int toCreate,
            int toUpdate,
            int unchanged,
            int conflicts,
            int warnings,
            int errors
    ) {
    }

    public record ImportPreviewSummary(
            int totalRows,
            int toCreate,
            int toUpdate,
            int unchanged,
            int conflicts,
            int warnings,
            int errors,
            List<SheetPreviewCounts> sheets
    ) {
    }

    public record RawSheetData(
            String sheetName,
            List<String> headers,
            List<RawRow> rows
    ) {
    }

    public record RawRow(
            int rowNumber,
            List<String> values
    ) {
    }

    // ---- Strongly typed parsed rows (one record per sheet) ----

    public record CalendarSlotRow(
            int rowNumber,
            int dayOfWeek,
            boolean workingDay,
            int sequenceNo,
            String slotType,
            String label,
            String startTime,
            String endTime
    ) {
    }

    public record StandardRow(int rowNumber, String code, String name, Integer sortOrder) {
    }

    public record DivisionRow(int rowNumber, String standardCode, String code, String name) {
    }

    public record SubjectRow(
            int rowNumber,
            String code,
            String name,
            String category,
            String colorHex
    ) {
    }

    public record PreviewRow(
            ImportSheetType sheetType,
            int rowNumber,
            String recordKey,
            String action,
            Map<String, String> values,
            String message,
            String suggestedFix
    ) {
    }

    public record TeacherRow(
            int rowNumber,
            String teacherCode,
            String displayName,
            String employmentType,
            boolean principalProfile,
            Boolean active
    ) {
        public TeacherRow(
                int rowNumber,
                String teacherCode,
                String displayName,
                String employmentType,
                boolean principalProfile
        ) {
            this(rowNumber, teacherCode, displayName, employmentType, principalProfile, Boolean.TRUE);
        }
    }

    public record WorkloadRow(
            int rowNumber,
            String teacherCode,
            boolean teachingEnabled,
            Integer maxDailyPeriods,
            Integer maxWeeklyPeriods,
            Integer minFreePeriodsPerDay,
            Integer maxConsecutivePeriods,
            Integer targetWeeklyPeriods
    ) {
    }

    public record AvailabilityRow(
            int rowNumber,
            String teacherCode,
            int dayOfWeek,
            int sequenceNo,
            String state,
            String reason
    ) {
    }

    public record CurriculumRow(
            int rowNumber,
            String standardCode,
            String divisionCode,
            String subjectCode,
            int weeklyPeriods,
            int singlePeriods,
            int doubleBlocks,
            Integer dailyMaxPeriods,
            Integer minDistinctDays
    ) {
    }

    public record EligibilityRow(
            int rowNumber,
            String teacherCode,
            String subjectCode,
            String standardCode
    ) {
    }

    public record AssignmentRow(
            int rowNumber,
            String standardCode,
            String divisionCode,
            String subjectCode,
            String teacherCode
    ) {
    }

    public record LockedLessonRow(
            int rowNumber,
            String standardCode,
            String divisionCode,
            String subjectCode,
            String teacherCode,
            int dayOfWeek,
            int teachingSequenceNo,
            int durationPeriods,
            String reason
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ParsedImportPayload(
            List<CalendarSlotRow> calendar,
            List<StandardRow> standards,
            List<DivisionRow> divisions,
            List<SubjectRow> subjects,
            List<TeacherRow> teachers,
            List<WorkloadRow> workloads,
            List<AvailabilityRow> availabilities,
            List<CurriculumRow> curriculum,
            List<EligibilityRow> eligibilities,
            List<AssignmentRow> assignments,
            List<LockedLessonRow> lockedLessons,
            Map<String, RawSheetData> rawSheets
    ) {
        public ParsedImportPayload(
                List<CalendarSlotRow> calendar,
                List<StandardRow> standards,
                List<DivisionRow> divisions,
                List<SubjectRow> subjects,
                List<TeacherRow> teachers,
                List<WorkloadRow> workloads,
                List<AvailabilityRow> availabilities,
                List<CurriculumRow> curriculum,
                List<EligibilityRow> eligibilities,
                List<AssignmentRow> assignments,
                List<LockedLessonRow> lockedLessons
        ) {
            this(calendar, standards, divisions, subjects, teachers, workloads,
                    availabilities, curriculum, eligibilities, assignments, lockedLessons, null);
        }

        public ParsedImportPayload withRawSheets(Map<String, RawSheetData> raw) {
            return new ParsedImportPayload(calendar, standards, divisions, subjects, teachers, workloads,
                    availabilities, curriculum, eligibilities, assignments, lockedLessons, raw);
        }

        public ParsedImportPayload withoutRawSheets() {
            return new ParsedImportPayload(calendar, standards, divisions, subjects, teachers, workloads,
                    availabilities, curriculum, eligibilities, assignments, lockedLessons, null);
        }

        public static ParsedImportPayload empty() {
            return new ParsedImportPayload(
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), null
            );
        }
    }

    public record ImportCommitResult(
            int createdCount,
            int updatedCount,
            int skippedCount,
            long resultingConfigRevision,
            Map<String, Integer> perSheetCreated,
            Map<String, Integer> perSheetUpdated,
            Instant committedAt
    ) {
    }

    public record ImportBatchRecord(
            UUID id,
            UUID schoolId,
            UUID academicYearId,
            UUID createdByUserId,
            String idempotencyKey,
            String fileName,
            String contentSha256,
            ImportScope scope,
            ConflictMode conflictMode,
            long baseConfigRevision,
            BatchStatus status,
            Map<String, Map<String, String>> mapping,
            ImportPreviewSummary summary,
            List<ImportIssue> errors,
            ParsedImportPayload payload,
            ImportCommitResult result,
            long versionLock,
            Instant committedAt,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt
    ) {
    }
}
