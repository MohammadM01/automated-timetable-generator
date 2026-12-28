package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "teacher_workload_policies")
public class TeacherWorkloadPolicyEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "academic_year_id", nullable = false, updatable = false)
    private UUID academicYearId;

    @Column(name = "teacher_id", nullable = false, updatable = false)
    private UUID teacherId;

    @Column(name = "teaching_enabled", nullable = false)
    private boolean teachingEnabled;

    @Column(name = "max_daily_periods", nullable = false)
    private short maxDailyPeriods;

    @Column(name = "max_weekly_periods", nullable = false)
    private short maxWeeklyPeriods;

    @Column(name = "exact_weekly_target")
    private Short exactWeeklyTarget;

    @Column(name = "preferred_weekly_target")
    private Short preferredWeeklyTarget;

    @Column(name = "min_free_periods_per_day")
    private Short minFreePeriodsPerDay;

    @Column(name = "min_free_periods_per_week")
    private Short minFreePeriodsPerWeek;

    @Column(name = "max_consecutive_periods")
    private Short maxConsecutivePeriods;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version_lock", nullable = false)
    private long versionLock;

    protected TeacherWorkloadPolicyEntity() {
        // JPA
    }

    public TeacherWorkloadPolicyEntity(
            UUID schoolId,
            UUID academicYearId,
            UUID teacherId,
            boolean teachingEnabled,
            int maxDailyPeriods,
            int maxWeeklyPeriods,
            Integer exactWeeklyTarget,
            Integer preferredWeeklyTarget,
            Integer minFreePeriodsPerDay,
            Integer minFreePeriodsPerWeek,
            Integer maxConsecutivePeriods,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.teacherId = teacherId;
        this.createdAt = now;
        this.updatedAt = now;
        applyValues(teachingEnabled, maxDailyPeriods, maxWeeklyPeriods, exactWeeklyTarget,
                preferredWeeklyTarget, minFreePeriodsPerDay, minFreePeriodsPerWeek, maxConsecutivePeriods, now);
    }

    public boolean applyValues(
            boolean teachingEnabled,
            int maxDailyPeriods,
            int maxWeeklyPeriods,
            Integer exactWeeklyTarget,
            Integer preferredWeeklyTarget,
            Integer minFreePeriodsPerDay,
            Integer minFreePeriodsPerWeek,
            Integer maxConsecutivePeriods,
            Instant now
    ) {
        Short exact = toShort(exactWeeklyTarget);
        Short pref = toShort(preferredWeeklyTarget);
        Short freeDay = toShort(minFreePeriodsPerDay);
        Short freeWeek = toShort(minFreePeriodsPerWeek);
        Short maxCons = toShort(maxConsecutivePeriods);

        boolean changed = this.teachingEnabled != teachingEnabled
                || this.maxDailyPeriods != (short) maxDailyPeriods
                || this.maxWeeklyPeriods != (short) maxWeeklyPeriods
                || !Objects.equals(this.exactWeeklyTarget, exact)
                || !Objects.equals(this.preferredWeeklyTarget, pref)
                || !Objects.equals(this.minFreePeriodsPerDay, freeDay)
                || !Objects.equals(this.minFreePeriodsPerWeek, freeWeek)
                || !Objects.equals(this.maxConsecutivePeriods, maxCons);
        if (changed) {
            this.teachingEnabled = teachingEnabled;
            this.maxDailyPeriods = (short) maxDailyPeriods;
            this.maxWeeklyPeriods = (short) maxWeeklyPeriods;
            this.exactWeeklyTarget = exact;
            this.preferredWeeklyTarget = pref;
            this.minFreePeriodsPerDay = freeDay;
            this.minFreePeriodsPerWeek = freeWeek;
            this.maxConsecutivePeriods = maxCons;
            this.updatedAt = now;
        }
        return changed;
    }

    private static Short toShort(Integer v) {
        return v == null ? null : v.shortValue();
    }

    private static Integer toInt(Short v) {
        return v == null ? null : v.intValue();
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public UUID getAcademicYearId() { return academicYearId; }
    public UUID getTeacherId() { return teacherId; }
    public boolean isTeachingEnabled() { return teachingEnabled; }
    public int getMaxDailyPeriods() { return maxDailyPeriods; }
    public int getMaxWeeklyPeriods() { return maxWeeklyPeriods; }
    public Integer getExactWeeklyTarget() { return toInt(exactWeeklyTarget); }
    public Integer getPreferredWeeklyTarget() { return toInt(preferredWeeklyTarget); }
    public Integer getMinFreePeriodsPerDay() { return toInt(minFreePeriodsPerDay); }
    public Integer getMinFreePeriodsPerWeek() { return toInt(minFreePeriodsPerWeek); }
    public Integer getMaxConsecutivePeriods() { return toInt(maxConsecutivePeriods); }
    public long getVersionLock() { return versionLock; }
}
