package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

/**
 * Anchors a V1.0 teaching responsibility (single active teacher) to the stable
 * {@code (schoolId, academicYearId, classSectionId, subjectId)} identity —
 * never to a replaceable {@code subject_requirements} row.
 * Weekly demand is derived authoritatively from {@code EffectiveCurriculumResolver}.
 */
@Entity
@Table(name = "teaching_assignments")
public class TeachingAssignmentEntity {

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

    @Column(name = "subject_id", nullable = false, updatable = false)
    private UUID subjectId;

    @Column(name = "teacher_id", nullable = false)
    private UUID teacherId;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version_lock", nullable = false)
    private long versionLock;

    protected TeachingAssignmentEntity() {
        // JPA
    }

    public TeachingAssignmentEntity(
            UUID schoolId,
            UUID academicYearId,
            UUID classSectionId,
            UUID subjectId,
            UUID teacherId,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.classSectionId = classSectionId;
        this.subjectId = subjectId;
        this.teacherId = teacherId;
        this.active = true;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public boolean reassignTeacher(UUID newTeacherId, Instant now) {
        if (this.teacherId.equals(newTeacherId)) {
            return false;
        }
        this.teacherId = newTeacherId;
        this.updatedAt = now;
        return true;
    }

    public UUID getId() {
        return id;
    }

    public UUID getSchoolId() {
        return schoolId;
    }

    public UUID getAcademicYearId() {
        return academicYearId;
    }

    public UUID getClassSectionId() {
        return classSectionId;
    }

    public UUID getSubjectId() {
        return subjectId;
    }

    public UUID getTeacherId() {
        return teacherId;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersionLock() {
        return versionLock;
    }
}
