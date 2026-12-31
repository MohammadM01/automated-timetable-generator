package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface AcademicTermRepository extends JpaRepository<AcademicTermEntity, UUID> {

    List<AcademicTermEntity> findBySchoolIdAndAcademicYearIdOrderByStartDateAscNameAsc(UUID schoolId, UUID academicYearId);

    List<AcademicTermEntity> findBySchoolIdOrderByStartDateAscNameAsc(UUID schoolId);

    Optional<AcademicTermEntity> findBySchoolIdAndAcademicYearIdAndId(UUID schoolId, UUID academicYearId, UUID id);

    boolean existsBySchoolIdAndAcademicYearIdAndName(UUID schoolId, UUID academicYearId, String name);

    boolean existsBySchoolIdAndAcademicYearIdAndNameAndIdNot(UUID schoolId, UUID academicYearId, String name, UUID id);
}
