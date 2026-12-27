package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface TeacherWorkloadPolicyRepository extends JpaRepository<TeacherWorkloadPolicyEntity, UUID> {

    Optional<TeacherWorkloadPolicyEntity> findBySchoolIdAndAcademicYearIdAndTeacherId(
            UUID schoolId,
            UUID academicYearId,
            UUID teacherId
    );

    List<TeacherWorkloadPolicyEntity> findBySchoolIdAndAcademicYearId(UUID schoolId, UUID academicYearId);
}
