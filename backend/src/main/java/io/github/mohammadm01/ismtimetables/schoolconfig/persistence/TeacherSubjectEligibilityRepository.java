package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface TeacherSubjectEligibilityRepository extends JpaRepository<TeacherSubjectEligibilityEntity, UUID> {

    List<TeacherSubjectEligibilityEntity> findBySchoolIdAndTeacherId(UUID schoolId, UUID teacherId);

    List<TeacherSubjectEligibilityEntity> findBySchoolId(UUID schoolId);
}
