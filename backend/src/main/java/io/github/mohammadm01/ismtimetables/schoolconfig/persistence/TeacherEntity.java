package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EmploymentType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "teachers")
public class TeacherEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "user_id", updatable = false)
    private UUID userId;

    @Column(name = "teacher_code", length = 32)
    private String teacherCode;

    @Column(name = "display_name", nullable = false, length = 120)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(name = "employment_type", nullable = false, length = 20)
    private EmploymentType employmentType;

    @Column(name = "is_principal_profile", nullable = false, updatable = false)
    private boolean principalProfile;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "availability_revision", nullable = false)
    private long availabilityRevision;

    @Column(name = "eligibility_revision", nullable = false)
    private long eligibilityRevision;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version_lock", nullable = false)
    private long versionLock;

    protected TeacherEntity() {
        // JPA
    }

    public TeacherEntity(
            UUID schoolId,
            UUID userId,
            String teacherCode,
            String displayName,
            EmploymentType employmentType,
            boolean principalProfile,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.userId = userId;
        this.teacherCode = teacherCode;
        this.displayName = displayName;
        this.employmentType = employmentType;
        this.principalProfile = principalProfile;
        this.active = true;
        this.availabilityRevision = 0L;
        this.eligibilityRevision = 0L;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void updateProfile(String teacherCode, String displayName, EmploymentType employmentType, boolean active, Instant now) {
        this.teacherCode = teacherCode;
        this.displayName = displayName;
        this.employmentType = employmentType;
        this.active = active;
        this.updatedAt = now;
    }

    public void bumpAvailabilityRevision(Instant now) {
        this.availabilityRevision++;
        this.updatedAt = now;
    }

    public void bumpEligibilityRevision(Instant now) {
        this.eligibilityRevision++;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public UUID getUserId() { return userId; }
    public String getTeacherCode() { return teacherCode; }
    public String getDisplayName() { return displayName; }
    public EmploymentType getEmploymentType() { return employmentType; }
    public boolean isPrincipalProfile() { return principalProfile; }
    public boolean isActive() { return active; }
    public long getAvailabilityRevision() { return availabilityRevision; }
    public long getEligibilityRevision() { return eligibilityRevision; }
    public long getVersionLock() { return versionLock; }
}
