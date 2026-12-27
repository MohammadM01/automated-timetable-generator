package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.UnusedSlotPolicy;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * School-level scheduling policy settings (1:1 with {@link SchoolEntity}).
 * Platform safety ceilings (max concurrent jobs, solver workers, max budget) are
 * intentionally NOT editable through principal settings endpoints.
 */
@Entity
@Table(name = "school_settings")
public class SchoolSettingsEntity {

    @Id
    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Enumerated(EnumType.STRING)
    @Column(name = "unused_slot_policy", nullable = false, length = 30)
    private UnusedSlotPolicy unusedSlotPolicy;

    @Column(name = "break_resets_consecutive", nullable = false)
    private boolean breakResetsConsecutive;

    @Column(name = "default_max_consecutive_periods", nullable = false)
    private short defaultMaxConsecutivePeriods;

    @Column(name = "max_active_generation_jobs", nullable = false)
    private short maxActiveGenerationJobs;

    @Column(name = "default_time_budget_seconds", nullable = false)
    private int defaultTimeBudgetSeconds;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version_lock", nullable = false)
    private long versionLock;

    protected SchoolSettingsEntity() {
        // JPA
    }

    public SchoolSettingsEntity(UUID schoolId, Instant now) {
        this.schoolId = schoolId;
        this.unusedSlotPolicy = UnusedSlotPolicy.PREFER_END_OF_DAY;
        this.breakResetsConsecutive = true;
        this.defaultMaxConsecutivePeriods = 3;
        this.maxActiveGenerationJobs = 1;
        this.defaultTimeBudgetSeconds = 90;
        this.updatedAt = now;
    }

    public boolean updatePolicies(
            UnusedSlotPolicy unusedSlotPolicy,
            boolean breakResetsConsecutive,
            int defaultMaxConsecutivePeriods,
            Instant now
    ) {
        boolean changed = this.unusedSlotPolicy != unusedSlotPolicy
                || this.breakResetsConsecutive != breakResetsConsecutive
                || this.defaultMaxConsecutivePeriods != (short) defaultMaxConsecutivePeriods;
        if (changed) {
            this.unusedSlotPolicy = unusedSlotPolicy;
            this.breakResetsConsecutive = breakResetsConsecutive;
            this.defaultMaxConsecutivePeriods = (short) defaultMaxConsecutivePeriods;
            this.updatedAt = now;
        }
        return changed;
    }

    public UUID getSchoolId() { return schoolId; }
    public UnusedSlotPolicy getUnusedSlotPolicy() { return unusedSlotPolicy; }
    public boolean isBreakResetsConsecutive() { return breakResetsConsecutive; }
    public int getDefaultMaxConsecutivePeriods() { return defaultMaxConsecutivePeriods; }
    public long getVersionLock() { return versionLock; }
}
