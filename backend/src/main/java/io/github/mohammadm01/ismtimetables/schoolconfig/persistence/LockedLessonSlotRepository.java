package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface LockedLessonSlotRepository extends JpaRepository<LockedLessonSlotEntity, UUID> {

    List<LockedLessonSlotEntity> findBySchoolIdAndAcademicYearId(UUID schoolId, UUID academicYearId);

    List<LockedLessonSlotEntity> findBySchoolIdAndAcademicYearIdAndLockedLessonIdOrderBySlotOffsetAsc(
            UUID schoolId,
            UUID academicYearId,
            UUID lockedLessonId
    );

    void deleteByLockedLessonId(UUID lockedLessonId);

    boolean existsBySchoolIdAndAcademicYearIdAndTimeSlotIdIn(
            UUID schoolId,
            UUID academicYearId,
            Collection<UUID> timeSlotIds
    );
}
