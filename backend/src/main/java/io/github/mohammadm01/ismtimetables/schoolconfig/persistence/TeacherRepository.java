package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface TeacherRepository extends JpaRepository<TeacherEntity, UUID>, JpaSpecificationExecutor<TeacherEntity> {

    Optional<TeacherEntity> findBySchoolIdAndId(UUID schoolId, UUID id);

    Optional<TeacherEntity> findBySchoolIdAndPrincipalProfileTrue(UUID schoolId);

    List<TeacherEntity> findBySchoolIdAndActiveTrueOrderByDisplayNameAscIdAsc(UUID schoolId);

    List<TeacherEntity> findBySchoolIdOrderByDisplayNameAscIdAsc(UUID schoolId);

    @Query("SELECT COUNT(t) FROM TeacherEntity t WHERE t.schoolId = :schoolId AND t.active = true")
    long countActiveBySchoolId(@Param("schoolId") UUID schoolId);

    @Query("SELECT COUNT(t) > 0 FROM TeacherEntity t WHERE t.schoolId = :schoolId AND lower(t.teacherCode) = lower(:code)")
    boolean existsCode(@Param("schoolId") UUID schoolId, @Param("code") String code);

    @Query("SELECT COUNT(t) > 0 FROM TeacherEntity t WHERE t.schoolId = :schoolId AND lower(t.teacherCode) = lower(:code) AND t.id <> :excludeId")
    boolean existsCodeExcluding(@Param("schoolId") UUID schoolId, @Param("code") String code, @Param("excludeId") UUID excludeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM TeacherEntity t WHERE t.schoolId = :schoolId AND t.id = :teacherId")
    Optional<TeacherEntity> findBySchoolIdAndIdForUpdate(
            @Param("schoolId") UUID schoolId,
            @Param("teacherId") UUID teacherId
    );
}
