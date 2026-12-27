package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface WorkingDayLayoutRepository extends JpaRepository<WorkingDayLayoutEntity, UUID> {

    List<WorkingDayLayoutEntity> findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(UUID schoolId, UUID academicYearId);
}
