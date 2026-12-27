package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchoolOnboardingPort;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchoolSummary;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implements {@link SchoolOnboardingPort} inside the persistence package so
 * {@code SchoolRepository} and {@code SchoolSettingsRepository} remain package-private.
 */
@Service
class SchoolOnboardingAdapter implements SchoolOnboardingPort {

    private final SchoolRepository schoolRepository;
    private final SchoolSettingsRepository schoolSettingsRepository;
    private final Clock clock;

    SchoolOnboardingAdapter(
            SchoolRepository schoolRepository,
            SchoolSettingsRepository schoolSettingsRepository,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.schoolSettingsRepository = schoolSettingsRepository;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public SchoolSummary createSchoolWithDefaultSettings(String schoolName, String timezone) {
        Instant now = Instant.now(clock);
        SchoolEntity school = schoolRepository.saveAndFlush(new SchoolEntity(schoolName, timezone, now));
        schoolSettingsRepository.saveAndFlush(new SchoolSettingsEntity(school.getId(), now));
        return toSummary(school);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SchoolSummary> findSchoolSummary(UUID schoolId) {
        return schoolRepository.findById(schoolId).map(SchoolOnboardingAdapter::toSummary);
    }

    private static SchoolSummary toSummary(SchoolEntity entity) {
        return new SchoolSummary(
                entity.getId(),
                entity.getName(),
                entity.getTimezone(),
                entity.getStatus()
        );
    }
}
