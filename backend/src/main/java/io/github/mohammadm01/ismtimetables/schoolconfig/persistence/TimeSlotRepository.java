package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface TimeSlotRepository extends JpaRepository<TimeSlotEntity, UUID> {

    List<TimeSlotEntity> findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(
            UUID schoolId,
            UUID academicYearId
    );
}
