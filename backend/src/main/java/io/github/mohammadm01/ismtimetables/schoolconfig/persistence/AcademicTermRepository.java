package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface AcademicTermRepository extends JpaRepository<AcademicTermEntity, UUID> {

    List<AcademicTermEntity> findBySchoolIdAndAcademicYearIdOrderByStartDateAscNameAsc(UUID schoolId, UUID academicYearId);

    List<AcademicTermEntity> findBySchoolIdOrderByStartDateAscNameAsc(UUID schoolId);

    boolean existsBySchoolIdAndAcademicYearIdAndName(UUID schoolId, UUID academicYearId, String name);
}
