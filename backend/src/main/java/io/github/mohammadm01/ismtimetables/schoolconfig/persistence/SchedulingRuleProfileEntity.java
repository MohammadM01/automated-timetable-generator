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
@Table(name = "scheduling_rule_profiles")
public class SchedulingRuleProfileEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "academic_year_id", nullable = false, updatable = false)
    private UUID academicYearId;

    @Column(name = "name", nullable = false, length = 80)
    private String name;

    @Column(name = "is_default", nullable = false)
    private boolean isDefault;

    @Column(name = "w_balanced_daily_load", nullable = false)
    private int balancedDailyLoad;

    @Column(name = "w_minimize_teacher_gaps", nullable = false)
    private int minimizeTeacherGaps;

    @Column(name = "w_subject_distribution", nullable = false)
    private int subjectDistribution;

    @Column(name = "w_preferred_morning_subjects", nullable = false)
    private int preferredMorningSubjects;

    @Column(name = "w_avoid_late_subjects", nullable = false)
    private int avoidLateSubjects;

    @Column(name = "w_preferred_teacher_periods", nullable = false)
    private int preferredTeacherPeriods;

    @Column(name = "w_balanced_free_spread", nullable = false)
    private int balancedFreeSpread;

    @Column(name = "w_avoid_adjacent_singles", nullable = false)
    private int avoidAdjacentSingles;

    @Column(name = "profile_version", nullable = false)
    private int profileVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version_lock", nullable = false)
    private long versionLock;

    protected SchedulingRuleProfileEntity() {
        // JPA
    }

    public SchedulingRuleProfileEntity(
            UUID schoolId,
            UUID academicYearId,
            String name,
            boolean isDefault,
            int balancedDailyLoad,
            int minimizeTeacherGaps,
            int subjectDistribution,
            int preferredMorningSubjects,
            int avoidLateSubjects,
            int preferredTeacherPeriods,
            int balancedFreeSpread,
            int avoidAdjacentSingles,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.name = name;
        this.isDefault = isDefault;
        this.balancedDailyLoad = balancedDailyLoad;
        this.minimizeTeacherGaps = minimizeTeacherGaps;
        this.subjectDistribution = subjectDistribution;
        this.preferredMorningSubjects = preferredMorningSubjects;
        this.avoidLateSubjects = avoidLateSubjects;
        this.preferredTeacherPeriods = preferredTeacherPeriods;
        this.balancedFreeSpread = balancedFreeSpread;
        this.avoidAdjacentSingles = avoidAdjacentSingles;
        this.profileVersion = 1;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public boolean updateWeights(
            String newName,
            int s01, int s02, int s03, int s04, int s05, int s06, int s07, int s09,
            Instant now
    ) {
        boolean changed = !Objects.equals(this.name, newName)
                || this.balancedDailyLoad != s01
                || this.minimizeTeacherGaps != s02
                || this.subjectDistribution != s03
                || this.preferredMorningSubjects != s04
                || this.avoidLateSubjects != s05
                || this.preferredTeacherPeriods != s06
                || this.balancedFreeSpread != s07
                || this.avoidAdjacentSingles != s09;
        if (changed) {
            this.name = newName;
            this.balancedDailyLoad = s01;
            this.minimizeTeacherGaps = s02;
            this.subjectDistribution = s03;
            this.preferredMorningSubjects = s04;
            this.avoidLateSubjects = s05;
            this.preferredTeacherPeriods = s06;
            this.balancedFreeSpread = s07;
            this.avoidAdjacentSingles = s09;
            this.profileVersion++;
            this.updatedAt = now;
        }
        return changed;
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public UUID getAcademicYearId() { return academicYearId; }
    public String getName() { return name; }
    public boolean isDefault() { return isDefault; }
    public int getBalancedDailyLoad() { return balancedDailyLoad; }
    public int getMinimizeTeacherGaps() { return minimizeTeacherGaps; }
    public int getSubjectDistribution() { return subjectDistribution; }
    public int getPreferredMorningSubjects() { return preferredMorningSubjects; }
    public int getAvoidLateSubjects() { return avoidLateSubjects; }
    public int getPreferredTeacherPeriods() { return preferredTeacherPeriods; }
    public int getBalancedFreeSpread() { return balancedFreeSpread; }
    public int getAvoidAdjacentSingles() { return avoidAdjacentSingles; }
    public int getProfileVersion() { return profileVersion; }
    public long getVersionLock() { return versionLock; }
}
