package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.PreferenceType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "teacher_slot_preferences")
public class TeacherSlotPreferenceEntity {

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

    @Column(name = "time_slot_id", updatable = false)
    private UUID timeSlotId;

    @Column(name = "working_day_layout_id", updatable = false)
    private UUID workingDayLayoutId;

    @Enumerated(EnumType.STRING)
    @Column(name = "preference_type", nullable = false, length = 24)
    private PreferenceType preferenceType;

    @Column(name = "reason", length = 120)
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TeacherSlotPreferenceEntity() {
        // JPA
    }

    public TeacherSlotPreferenceEntity(
            UUID schoolId,
            UUID academicYearId,
            UUID teacherId,
            UUID timeSlotId,
            UUID workingDayLayoutId,
            PreferenceType preferenceType,
            String reason,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.teacherId = teacherId;
        this.timeSlotId = timeSlotId;
        this.workingDayLayoutId = workingDayLayoutId;
        this.preferenceType = preferenceType;
        this.reason = reason;
        this.createdAt = now;
    }

    public void update(PreferenceType preferenceType, String reason) {
        this.preferenceType = preferenceType;
        this.reason = reason;
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public UUID getAcademicYearId() { return academicYearId; }
    public UUID getTeacherId() { return teacherId; }
    public UUID getTimeSlotId() { return timeSlotId; }
    public UUID getWorkingDayLayoutId() { return workingDayLayoutId; }
    public PreferenceType getPreferenceType() { return preferenceType; }
    public String getReason() { return reason; }
}
