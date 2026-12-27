package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ClassSectionRepository extends JpaRepository<ClassSectionEntity, UUID> {

    List<ClassSectionEntity> findBySchoolIdAndAcademicYearIdOrderByStandardIdAscSortOrderAscIdAsc(
            UUID schoolId,
            UUID academicYearId
    );

    List<ClassSectionEntity> findBySchoolIdAndAcademicYearIdAndStandardIdOrderBySortOrderAscIdAsc(
            UUID schoolId,
            UUID academicYearId,
            UUID standardId
    );

    Optional<ClassSectionEntity> findBySchoolIdAndAcademicYearIdAndId(
            UUID schoolId,
            UUID academicYearId,
            UUID id
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM ClassSectionEntity c WHERE c.schoolId = :schoolId AND c.academicYearId = :yearId AND c.id = :id")
    Optional<ClassSectionEntity> findBySchoolIdAndAcademicYearIdAndIdForUpdate(
            @Param("schoolId") UUID schoolId,
            @Param("yearId") UUID yearId,
            @Param("id") UUID id
    );

    boolean existsBySchoolIdAndAcademicYearIdAndStandardIdAndActiveTrue(
            UUID schoolId,
            UUID academicYearId,
            UUID standardId
    );

    @Query("SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END FROM ClassSectionEntity c "
            + "WHERE c.schoolId = :schoolId AND c.academicYearId = :yearId AND c.standardId = :stdId "
            + "AND LOWER(c.divisionLabel) = LOWER(:label)")
    boolean existsDivision(
            @Param("schoolId") UUID schoolId,
            @Param("yearId") UUID yearId,
            @Param("stdId") UUID standardId,
            @Param("label") String label
    );

    @Query("SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END FROM ClassSectionEntity c "
            + "WHERE c.schoolId = :schoolId AND c.academicYearId = :yearId AND c.standardId = :stdId "
            + "AND LOWER(c.divisionLabel) = LOWER(:label) AND c.id <> :excludeId")
    boolean existsDivisionExcluding(
            @Param("schoolId") UUID schoolId,
            @Param("yearId") UUID yearId,
            @Param("stdId") UUID standardId,
            @Param("label") String label,
            @Param("excludeId") UUID excludeId
    );

    @Query("SELECT LOWER(c.divisionLabel) FROM ClassSectionEntity c "
            + "WHERE c.schoolId = :schoolId AND c.academicYearId = :yearId AND c.standardId = :stdId "
            + "AND LOWER(c.divisionLabel) IN :lowerLabels")
    List<String> findExistingDivisionKeys(
            @Param("schoolId") UUID schoolId,
            @Param("yearId") UUID yearId,
            @Param("stdId") UUID standardId,
            @Param("lowerLabels") Collection<String> lowerLabels
    );

    @Query("SELECT COALESCE(MAX(c.sortOrder), 0) FROM ClassSectionEntity c "
            + "WHERE c.schoolId = :schoolId AND c.academicYearId = :yearId AND c.standardId = :stdId")
    int findMaxSortOrder(
            @Param("schoolId") UUID schoolId,
            @Param("yearId") UUID yearId,
            @Param("stdId") UUID standardId
    );

    /**
     * Aggregated class counts per standard (avoids N+1 when listing standards!).
     */
    @Query("SELECT c.standardId AS standardId, "
            + "COUNT(c) AS totalCount, "
            + "SUM(CASE WHEN c.active = true THEN 1 ELSE 0 END) AS activeCount, "
            + "SUM(CASE WHEN c.active = false THEN 1 ELSE 0 END) AS inactiveCount "
            + "FROM ClassSectionEntity c "
            + "WHERE c.schoolId = :schoolId AND c.academicYearId = :yearId "
            + "GROUP BY c.standardId")
    List<StandardClassCounts> countGroupedByStandard(
            @Param("schoolId") UUID schoolId,
            @Param("yearId") UUID yearId
    );

    interface StandardClassCounts {
        UUID getStandardId();
        long getTotalCount();
        long getActiveCount();
        long getInactiveCount();
    }
}
