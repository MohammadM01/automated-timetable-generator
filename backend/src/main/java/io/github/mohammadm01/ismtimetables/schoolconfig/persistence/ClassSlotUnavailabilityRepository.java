package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface ClassSlotUnavailabilityRepository extends JpaRepository<ClassSlotUnavailabilityEntity, UUID> {

    List<ClassSlotUnavailabilityEntity> findBySchoolIdAndAcademicYearIdAndClassSectionId(
            UUID schoolId,
            UUID academicYearId,
            UUID classSectionId
    );

    List<ClassSlotUnavailabilityEntity> findBySchoolIdAndAcademicYearId(
            UUID schoolId,
            UUID academicYearId
    );

    boolean existsBySchoolIdAndAcademicYearIdAndTimeSlotIdIn(
            UUID schoolId,
            UUID academicYearId,
            Collection<UUID> timeSlotIds
    );

    boolean existsBySchoolIdAndAcademicYearIdAndWorkingDayLayoutIdIn(
            UUID schoolId,
            UUID academicYearId,
            Collection<UUID> workingDayLayoutIds
    );
}
