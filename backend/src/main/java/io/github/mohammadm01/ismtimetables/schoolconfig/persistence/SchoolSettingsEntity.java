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
 * Minimal onboarding school settings (1:1 with {@link SchoolEntity}).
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
        this.maxActiveGenerationJobs = 1;
        this.defaultTimeBudgetSeconds = 90;
        this.updatedAt = now;
    }

    public UUID getSchoolId() {
        return schoolId;
    }
}
