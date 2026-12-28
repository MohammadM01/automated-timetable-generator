package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * Strong HTTP ETag / {@code If-Match} validator helper.
 * Missing preconditions return {@code 428 PRECONDITION_REQUIRED};
 * malformed or stale validators return {@code 412 PRECONDITION_FAILED}.
 */
final class IfMatchValidator {

    private IfMatchValidator() {
    }

    static String schoolEtag(long versionLock) {
        return "\"school-v" + versionLock + "\"";
    }

    static String settingsEtag(long versionLock) {
        return "\"settings-v" + versionLock + "\"";
    }

    static String academicYearEtag(long versionLock) {
        return "\"year-v" + versionLock + "\"";
    }

    static String calendarEtag(long calendarRevision) {
        return "\"cal-r" + calendarRevision + "\"";
    }

    static String teacherEtag(long versionLock) {
        return "\"teacher-v" + versionLock + "\"";
    }

    static String workloadEtag(long versionLock) {
        return "\"workload-v" + versionLock + "\"";
    }

    static String availabilityEtag(long availabilityRevision, long calendarRevision) {
        return "\"avail-r" + availabilityRevision + "-c" + calendarRevision + "\"";
    }

    static String standardEtag(long versionLock) {
        return "\"std-v" + versionLock + "\"";
    }

    static String classSectionEtag(long versionLock) {
        return "\"class-v" + versionLock + "\"";
    }

    static String classAvailabilityEtag(long availabilityRevision, long calendarRevision) {
        return "\"class-avail-r" + availabilityRevision + "-c" + calendarRevision + "\"";
    }

    static String subjectEtag(long versionLock) {
        return "\"subj-v" + versionLock + "\"";
    }

    /**
     * Incarnation-scoped ETag for subject requirements (STANDARD &amp; CLASS_OVERRIDE).
     * Binding the entity UUID prevents a stale ETag from a deleted override incarnation
     * from ever matching a newly recreated override starting at version_lock 0.
     */
    static String requirementEtag(UUID id, long versionLock) {
        return "\"sr-" + id + "-v" + versionLock + "\"";
    }

    /**
     * Incarnation-scoped ETag for teaching assignments.
     * Prevents deleted-and-recreated assignments from colliding on version_lock 0.
     */
    static String assignmentEtag(UUID id, long versionLock) {
        return "\"ta-" + id + "-v" + versionLock + "\"";
    }

    static String ruleProfileEtag(UUID id, long versionLock) {
        return "\"rp-" + id + "-v" + versionLock + "\"";
    }

    static String lockedLessonEtag(UUID id, long versionLock) {
        return "\"ll-" + id + "-v" + versionLock + "\"";
    }

    static String subjectPrefStdEtag(long prefRevision, long calendarRevision) {
        return "\"subj-pref-std-r" + prefRevision + "-c" + calendarRevision + "\"";
    }

    static String subjectPrefClsEtag(long prefRevision, long calendarRevision) {
        return "\"subj-pref-cls-r" + prefRevision + "-c" + calendarRevision + "\"";
    }

    static String eligibilityEtag(long eligibilityRevision) {
        return "\"elig-r" + eligibilityRevision + "\"";
    }

    static String effectiveCurriculumEtag(
            long stdCurriculumRevision,
            long classCurriculumRevision,
            long calendarRevision,
            long classAvailabilityRevision
    ) {
        return "\"eff-curr-s" + stdCurriculumRevision
                + "-c" + classCurriculumRevision
                + "-cal" + calendarRevision
                + "-av" + classAvailabilityRevision + "\"";
    }

    static void requireMatches(String ifMatchHeader, String expectedStrongEtag) {
        if (ifMatchHeader == null || ifMatchHeader.isBlank()) {
            throw new ApiException(
                    HttpStatus.PRECONDITION_REQUIRED,
                    "PRECONDITION_REQUIRED",
                    "An If-Match ETag header is required to update this resource."
            );
        }
        String trimmed = ifMatchHeader.trim();
        if (trimmed.startsWith("W/") || !trimmed.equals(expectedStrongEtag)) {
            throw new ApiException(
                    HttpStatus.PRECONDITION_FAILED,
                    "PRECONDITION_FAILED",
                    "This item was updated in another session. Reload to see the latest version."
            );
        }
    }

    /**
     * Enforces unambiguous RFC 9110 conditional upsert semantics:
     * <ul>
     *   <li>{@code If-None-Match: *} — create-only; fails with {@code 412} if resource already exists.</li>
     *   <li>{@code If-Match: "<etag>"} — update-only; fails with {@code 412} if missing or mismatched.</li>
     *   <li>Missing both headers — fails with {@code 428 PRECONDITION_REQUIRED}.</li>
     *   <li>Supplying both headers or unsupported {@code If-None-Match} — fails with {@code 400 MALFORMED_REQUEST}.</li>
     * </ul>
     */
    static void requireCreateOrMatch(String ifMatchHeader, String ifNoneMatchHeader, java.util.Optional<String> existingEtag) {
        boolean hasIfMatch = ifMatchHeader != null && !ifMatchHeader.isBlank();
        boolean hasIfNoneMatch = ifNoneMatchHeader != null && !ifNoneMatchHeader.isBlank();
        if (hasIfMatch && hasIfNoneMatch) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "MALFORMED_REQUEST",
                    "Supply either If-Match (update) or If-None-Match: * (create), not both."
            );
        }
        if (!hasIfMatch && !hasIfNoneMatch) {
            throw new ApiException(
                    HttpStatus.PRECONDITION_REQUIRED,
                    "PRECONDITION_REQUIRED",
                    "Supply If-None-Match: * to create or If-Match with the current ETag to update this resource."
            );
        }
        if (hasIfNoneMatch) {
            if (!"*".equals(ifNoneMatchHeader.trim())) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "MALFORMED_REQUEST",
                        "Only If-None-Match: * is supported for conditional creation."
                );
            }
            if (existingEtag.isPresent()) {
                throw new ApiException(
                        HttpStatus.PRECONDITION_FAILED,
                        "PRECONDITION_FAILED",
                        "This resource already exists. Reload its current ETag and retry with If-Match."
                );
            }
            return;
        }
        if (existingEtag.isEmpty()) {
            throw new ApiException(
                    HttpStatus.PRECONDITION_FAILED,
                    "PRECONDITION_FAILED",
                    "This resource does not exist yet. Use If-None-Match: * to create it."
            );
        }
        requireMatches(ifMatchHeader, existingEtag.get());
    }
}
