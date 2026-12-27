package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface StandardRepository extends JpaRepository<StandardEntity, UUID> {

    List<StandardEntity> findBySchoolIdAndAcademicYearIdOrderBySortOrderAscIdAsc(
            UUID schoolId,
            UUID academicYearId
    );

    List<StandardEntity> findBySchoolIdAndAcademicYearIdAndActiveOrderBySortOrderAscIdAsc(
            UUID schoolId,
            UUID academicYearId,
            boolean active
    );

    Optional<StandardEntity> findBySchoolIdAndAcademicYearIdAndId(
            UUID schoolId,
            UUID academicYearId,
            UUID id
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM StandardEntity s WHERE s.schoolId = :schoolId AND s.academicYearId = :yearId AND s.id = :id")
    Optional<StandardEntity> findBySchoolIdAndAcademicYearIdAndIdForUpdate(
            @Param("schoolId") UUID schoolId,
            @Param("yearId") UUID yearId,
            @Param("id") UUID id
    );

    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END FROM StandardEntity s "
            + "WHERE s.schoolId = :schoolId AND s.academicYearId = :yearId AND LOWER(s.code) = LOWER(:code)")
    boolean existsCode(@Param("schoolId") UUID schoolId, @Param("yearId") UUID yearId, @Param("code") String code);

    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END FROM StandardEntity s "
            + "WHERE s.schoolId = :schoolId AND s.academicYearId = :yearId AND LOWER(s.name) = LOWER(:name)")
    boolean existsName(@Param("schoolId") UUID schoolId, @Param("yearId") UUID yearId, @Param("name") String name);

    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END FROM StandardEntity s "
            + "WHERE s.schoolId = :schoolId AND s.academicYearId = :yearId AND LOWER(s.name) = LOWER(:name) AND s.id <> :excludeId")
    boolean existsNameExcluding(
            @Param("schoolId") UUID schoolId,
            @Param("yearId") UUID yearId,
            @Param("name") String name,
            @Param("excludeId") UUID excludeId
    );
}
