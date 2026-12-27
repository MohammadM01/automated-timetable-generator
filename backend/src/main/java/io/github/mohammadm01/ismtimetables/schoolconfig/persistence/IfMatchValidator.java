package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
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
}
