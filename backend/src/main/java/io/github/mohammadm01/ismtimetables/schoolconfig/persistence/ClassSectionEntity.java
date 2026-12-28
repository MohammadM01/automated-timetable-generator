package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "class_sections")
public class ClassSectionEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "academic_year_id", nullable = false, updatable = false)
    private UUID academicYearId;

    @Column(name = "standard_id", nullable = false, updatable = false)
    private UUID standardId;

    @Column(name = "division_label", nullable = false, length = 20)
    private String divisionLabel;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "student_capacity")
    private Short studentCapacity;

    @Column(name = "homeroom_label", length = 40)
    private String homeroomLabel;

    @Column(name = "class_teacher_id")
    private UUID classTeacherId;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "availability_revision", nullable = false)
    private long availabilityRevision;

    @Column(name = "curriculum_revision", nullable = false)
    private long curriculumRevision;

    @Column(name = "subject_pref_revision", nullable = false)
    private long subjectPrefRevision;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version_lock", nullable = false)
    private long versionLock;

    protected ClassSectionEntity() {
        // JPA
    }

    public ClassSectionEntity(
            UUID schoolId,
            UUID academicYearId,
            UUID standardId,
            String divisionLabel,
            int sortOrder,
            Short studentCapacity,
            String homeroomLabel,
            UUID classTeacherId,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.standardId = standardId;
        this.divisionLabel = divisionLabel;
        this.sortOrder = sortOrder;
        this.studentCapacity = studentCapacity;
        this.homeroomLabel = homeroomLabel;
        this.classTeacherId = classTeacherId;
        this.active = true;
        this.availabilityRevision = 0L;
        this.curriculumRevision = 0L;
        this.subjectPrefRevision = 0L;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void update(
            String divisionLabel,
            int sortOrder,
            Short studentCapacity,
            String homeroomLabel,
            UUID classTeacherId,
            boolean active,
            Instant now
    ) {
        this.divisionLabel = divisionLabel;
        this.sortOrder = sortOrder;
        this.studentCapacity = studentCapacity;
        this.homeroomLabel = homeroomLabel;
        this.classTeacherId = classTeacherId;
        this.active = active;
        this.updatedAt = now;
    }

    public void bumpAvailabilityRevision(Instant now) {
        this.availabilityRevision++;
        this.updatedAt = now;
    }

    public void bumpCurriculumRevision(Instant now) {
        this.curriculumRevision++;
        this.updatedAt = now;
    }

    public void bumpSubjectPrefRevision(Instant now) {
        this.subjectPrefRevision++;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public UUID getAcademicYearId() { return academicYearId; }
    public UUID getStandardId() { return standardId; }
    public String getDivisionLabel() { return divisionLabel; }
    public int getSortOrder() { return sortOrder; }
    public Short getStudentCapacity() { return studentCapacity; }
    public String getHomeroomLabel() { return homeroomLabel; }
    public UUID getClassTeacherId() { return classTeacherId; }
    public boolean isActive() { return active; }
    public long getAvailabilityRevision() { return availabilityRevision; }
    public long getCurriculumRevision() { return curriculumRevision; }
    public long getSubjectPrefRevision() { return subjectPrefRevision; }
    public long getVersionLock() { return versionLock; }
}
