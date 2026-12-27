package io.github.mohammadm01.ismtimetables.schoolconfig.application;

import java.util.Optional;
import java.util.UUID;

/**
 * Narrow public seam allowing the identity module to provision a school and its
 * baseline settings during atomic onboarding without touching schoolconfig repositories.
 */
public interface SchoolOnboardingPort {

    SchoolSummary createSchoolWithDefaultSettings(String schoolName, String timezone);

    Optional<SchoolSummary> findSchoolSummary(UUID schoolId);
}
