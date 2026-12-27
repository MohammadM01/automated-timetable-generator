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

interface SubjectRepository extends JpaRepository<SubjectEntity, UUID>, JpaSpecificationExecutor<SubjectEntity> {

    List<SubjectEntity> findBySchoolIdOrderByNameAscIdAsc(UUID schoolId);

    Optional<SubjectEntity> findBySchoolIdAndId(UUID schoolId, UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM SubjectEntity s WHERE s.schoolId = :schoolId AND s.id = :id")
    Optional<SubjectEntity> findBySchoolIdAndIdForUpdate(
            @Param("schoolId") UUID schoolId,
            @Param("id") UUID id
    );

    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END FROM SubjectEntity s "
            + "WHERE s.schoolId = :schoolId AND LOWER(s.code) = LOWER(:code)")
    boolean existsCode(@Param("schoolId") UUID schoolId, @Param("code") String code);

    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END FROM SubjectEntity s "
            + "WHERE s.schoolId = :schoolId AND LOWER(s.name) = LOWER(:name)")
    boolean existsName(@Param("schoolId") UUID schoolId, @Param("name") String name);

    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END FROM SubjectEntity s "
            + "WHERE s.schoolId = :schoolId AND LOWER(s.name) = LOWER(:name) AND s.id <> :excludeId")
    boolean existsNameExcluding(
            @Param("schoolId") UUID schoolId,
            @Param("name") String name,
            @Param("excludeId") UUID excludeId
    );
}
