package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.RequirementScope;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SubjectSlotPreferenceType;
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
@Table(name = "subject_slot_preferences")
public class SubjectSlotPreferenceEntity {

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

    @Column(name = "time_slot_id", nullable = false, updatable = false)
    private UUID timeSlotId;

    @Enumerated(EnumType.STRING)
    @Column(name = "preference_type", nullable = false, length = 16)
    private SubjectSlotPreferenceType preferenceType;

    @Column(name = "reason", length = 120)
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SubjectSlotPreferenceEntity() {
        // JPA
    }

    public SubjectSlotPreferenceEntity(
            UUID schoolId,
            UUID academicYearId,
            RequirementScope scopeType,
            UUID standardId,
            UUID classSectionId,
            UUID subjectId,
            UUID timeSlotId,
            SubjectSlotPreferenceType preferenceType,
            String reason,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.scopeType = scopeType;
        this.standardId = standardId;
        this.classSectionId = classSectionId;
        this.subjectId = subjectId;
        this.timeSlotId = timeSlotId;
        this.preferenceType = preferenceType;
        this.reason = reason;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public UUID getAcademicYearId() { return academicYearId; }
    public RequirementScope getScopeType() { return scopeType; }
    public UUID getStandardId() { return standardId; }
    public UUID getClassSectionId() { return classSectionId; }
    public UUID getSubjectId() { return subjectId; }
    public UUID getTimeSlotId() { return timeSlotId; }
    public SubjectSlotPreferenceType getPreferenceType() { return preferenceType; }
    public String getReason() { return reason; }
}
