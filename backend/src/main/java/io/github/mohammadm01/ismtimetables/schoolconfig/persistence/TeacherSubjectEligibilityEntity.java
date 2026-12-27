package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "teacher_subject_eligibilities")
public class TeacherSubjectEligibilityEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "teacher_id", nullable = false, updatable = false)
    private UUID teacherId;

    @Column(name = "subject_id", nullable = false, updatable = false)
    private UUID subjectId;

    @Column(name = "academic_year_id", updatable = false)
    private UUID academicYearId;

    @Column(name = "standard_id", updatable = false)
    private UUID standardId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TeacherSubjectEligibilityEntity() {
        // JPA
    }

    public TeacherSubjectEligibilityEntity(
            UUID schoolId,
            UUID teacherId,
            UUID subjectId,
            UUID academicYearId,
            UUID standardId,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.teacherId = teacherId;
        this.subjectId = subjectId;
        this.academicYearId = academicYearId;
        this.standardId = standardId;
        this.createdAt = now;
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public UUID getTeacherId() { return teacherId; }
    public UUID getSubjectId() { return subjectId; }
    public UUID getAcademicYearId() { return academicYearId; }
    public UUID getStandardId() { return standardId; }
}
