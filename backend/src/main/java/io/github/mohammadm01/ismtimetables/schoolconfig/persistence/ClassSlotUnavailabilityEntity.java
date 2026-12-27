package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "class_slot_unavailabilities")
public class ClassSlotUnavailabilityEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "academic_year_id", nullable = false, updatable = false)
    private UUID academicYearId;

    @Column(name = "class_section_id", nullable = false, updatable = false)
    private UUID classSectionId;

    @Column(name = "time_slot_id", updatable = false)
    private UUID timeSlotId;

    @Column(name = "working_day_layout_id", updatable = false)
    private UUID workingDayLayoutId;

    @Column(name = "reason", length = 120)
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ClassSlotUnavailabilityEntity() {
        // JPA
    }

    public ClassSlotUnavailabilityEntity(
            UUID schoolId,
            UUID academicYearId,
            UUID classSectionId,
            UUID timeSlotId,
            UUID workingDayLayoutId,
            String reason,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.classSectionId = classSectionId;
        this.timeSlotId = timeSlotId;
        this.workingDayLayoutId = workingDayLayoutId;
        this.reason = reason;
        this.createdAt = now;
    }

    public void updateReason(String reason) {
        this.reason = reason;
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public UUID getAcademicYearId() { return academicYearId; }
    public UUID getClassSectionId() { return classSectionId; }
    public UUID getTimeSlotId() { return timeSlotId; }
    public UUID getWorkingDayLayoutId() { return workingDayLayoutId; }
    public String getReason() { return reason; }
}
