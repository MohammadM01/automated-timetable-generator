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
@Table(name = "standards")
public class StandardEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "academic_year_id", nullable = false, updatable = false)
    private UUID academicYearId;

    @Column(name = "code", nullable = false, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 60)
    private String name;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "is_active", nullable = false)
    private boolean active;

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

    protected StandardEntity() {
        // JPA
    }

    public StandardEntity(
            UUID schoolId,
            UUID academicYearId,
            String code,
            String name,
            int sortOrder,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.code = code;
        this.name = name;
        this.sortOrder = sortOrder;
        this.active = true;
        this.curriculumRevision = 0L;
        this.subjectPrefRevision = 0L;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void update(String name, int sortOrder, boolean active, Instant now) {
        this.name = name;
        this.sortOrder = sortOrder;
        this.active = active;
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
    public String getCode() { return code; }
    public String getName() { return name; }
    public int getSortOrder() { return sortOrder; }
    public boolean isActive() { return active; }
    public long getCurriculumRevision() { return curriculumRevision; }
    public long getSubjectPrefRevision() { return subjectPrefRevision; }
    public long getVersionLock() { return versionLock; }
}
