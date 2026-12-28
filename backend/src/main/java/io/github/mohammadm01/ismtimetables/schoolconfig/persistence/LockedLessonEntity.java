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
@Table(name = "locked_lessons")
public class LockedLessonEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "academic_year_id", nullable = false, updatable = false)
    private UUID academicYearId;

    @Column(name = "teaching_assignment_id", nullable = false, updatable = false)
    private UUID teachingAssignmentId;

    @Column(name = "class_section_id", nullable = false, updatable = false)
    private UUID classSectionId;

    @Column(name = "teacher_id", nullable = false, updatable = false)
    private UUID teacherId;

    @Column(name = "start_time_slot_id", nullable = false)
    private UUID startTimeSlotId;

    @Column(name = "duration_periods", nullable = false)
    private short durationPeriods;

    @Column(name = "lock_reason", length = 120)
    private String lockReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version_lock", nullable = false)
    private long versionLock;

    protected LockedLessonEntity() {
        // JPA
    }

    public LockedLessonEntity(
            UUID schoolId,
            UUID academicYearId,
            UUID teachingAssignmentId,
            UUID classSectionId,
            UUID teacherId,
            UUID startTimeSlotId,
            short durationPeriods,
            String lockReason,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.teachingAssignmentId = teachingAssignmentId;
        this.classSectionId = classSectionId;
        this.teacherId = teacherId;
        this.startTimeSlotId = startTimeSlotId;
        this.durationPeriods = durationPeriods;
        this.lockReason = lockReason;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public boolean moveTo(UUID newStartSlotId, short newDuration, String newReason, Instant now) {
        boolean changed = !Objects.equals(this.startTimeSlotId, newStartSlotId)
                || this.durationPeriods != newDuration
                || !Objects.equals(this.lockReason, newReason);
        if (changed) {
            this.startTimeSlotId = newStartSlotId;
            this.durationPeriods = newDuration;
            this.lockReason = newReason;
            this.updatedAt = now;
        }
        return changed;
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public UUID getAcademicYearId() { return academicYearId; }
    public UUID getTeachingAssignmentId() { return teachingAssignmentId; }
    public UUID getClassSectionId() { return classSectionId; }
    public UUID getTeacherId() { return teacherId; }
    public UUID getStartTimeSlotId() { return startTimeSlotId; }
    public int getDurationPeriods() { return durationPeriods; }
    public String getLockReason() { return lockReason; }
    public long getVersionLock() { return versionLock; }
}
