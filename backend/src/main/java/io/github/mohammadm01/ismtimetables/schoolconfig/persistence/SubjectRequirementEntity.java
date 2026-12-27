package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.RequirementScope;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "subject_requirements")
public class SubjectRequirementEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "academic_year_id", nullable = false, updatable = false)
    private UUID academicYearId;

    @Enumerated(EnumType.STRING)
    @Column(name = "scope_type", nullable = false, length = 16, updatable = false)
    private RequirementScope scopeType;

    @Column(name = "standard_id", nullable = false, updatable = false)
    private UUID standardId;

    @Column(name = "class_section_id", updatable = false)
    private UUID classSectionId;

    @Column(name = "subject_id", nullable = false, updatable = false)
    private UUID subjectId;

    @Column(name = "weekly_periods", nullable = false)
    private short weeklyPeriods;

    @Column(name = "single_periods", nullable = false)
    private short singlePeriods;

    @Column(name = "double_blocks", nullable = false)
    private short doubleBlocks;

    @Column(name = "daily_max_periods")
    private Short dailyMaxPeriods;

    @Column(name = "min_distinct_days")
    private Short minDistinctDays;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version_lock", nullable = false)
    private long versionLock;

    protected SubjectRequirementEntity() {
        // JPA
    }

    public SubjectRequirementEntity(
            UUID schoolId,
            UUID academicYearId,
            RequirementScope scopeType,
            UUID standardId,
            UUID classSectionId,
            UUID subjectId,
            short weeklyPeriods,
            short singlePeriods,
            short doubleBlocks,
            Short dailyMaxPeriods,
            Short minDistinctDays,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.scopeType = scopeType;
        this.standardId = standardId;
        this.classSectionId = classSectionId;
        this.subjectId = subjectId;
        this.weeklyPeriods = weeklyPeriods;
        this.singlePeriods = singlePeriods;
        this.doubleBlocks = doubleBlocks;
        this.dailyMaxPeriods = dailyMaxPeriods;
        this.minDistinctDays = minDistinctDays;
        this.active = true;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public boolean applyValues(
            short weeklyPeriods,
            short singlePeriods,
            short doubleBlocks,
            Short dailyMaxPeriods,
            Short minDistinctDays,
            boolean active,
            Instant now
    ) {
        boolean changed = this.weeklyPeriods != weeklyPeriods
                || this.singlePeriods != singlePeriods
                || this.doubleBlocks != doubleBlocks
                || !java.util.Objects.equals(this.dailyMaxPeriods, dailyMaxPeriods)
                || !java.util.Objects.equals(this.minDistinctDays, minDistinctDays)
                || this.active != active;
        if (changed) {
            this.weeklyPeriods = weeklyPeriods;
            this.singlePeriods = singlePeriods;
            this.doubleBlocks = doubleBlocks;
            this.dailyMaxPeriods = dailyMaxPeriods;
            this.minDistinctDays = minDistinctDays;
            this.active = active;
            this.updatedAt = now;
        }
        return changed;
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public UUID getAcademicYearId() { return academicYearId; }
    public RequirementScope getScopeType() { return scopeType; }
    public UUID getStandardId() { return standardId; }
    public UUID getClassSectionId() { return classSectionId; }
    public UUID getSubjectId() { return subjectId; }
    public int getWeeklyPeriods() { return weeklyPeriods; }
    public int getSinglePeriods() { return singlePeriods; }
    public int getDoubleBlocks() { return doubleBlocks; }
    public Integer getDailyMaxPeriods() { return dailyMaxPeriods != null ? dailyMaxPeriods.intValue() : null; }
    public Integer getMinDistinctDays() { return minDistinctDays != null ? minDistinctDays.intValue() : null; }
    public boolean isActive() { return active; }
    public long getVersionLock() { return versionLock; }
}
