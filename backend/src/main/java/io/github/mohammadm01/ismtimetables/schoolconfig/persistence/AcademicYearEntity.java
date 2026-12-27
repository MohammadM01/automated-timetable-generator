package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "academic_years")
public class AcademicYearEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "label", nullable = false, length = 40)
    private String label;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AcademicYearStatus status;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "calendar_revision", nullable = false)
    private long calendarRevision;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version_lock", nullable = false)
    private long versionLock;

    protected AcademicYearEntity() {
        // JPA
    }

    public AcademicYearEntity(UUID schoolId, String label, LocalDate startDate, LocalDate endDate, Instant now) {
        this.schoolId = schoolId;
        this.label = label;
        this.startDate = startDate;
        this.endDate = endDate;
        this.status = AcademicYearStatus.DRAFT;
        this.active = false;
        this.calendarRevision = 0L;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void updateLabel(String newLabel, Instant now) {
        this.label = newLabel;
        this.updatedAt = now;
    }

    public void transitionTo(AcademicYearStatus targetStatus, Instant now) {
        this.status = targetStatus;
        this.active = targetStatus == AcademicYearStatus.ACTIVE;
        this.updatedAt = now;
    }

    public void bumpCalendarRevision(Instant now) {
        this.calendarRevision++;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public String getLabel() { return label; }
    public LocalDate getStartDate() { return startDate; }
    public LocalDate getEndDate() { return endDate; }
    public AcademicYearStatus getStatus() { return status; }
    public boolean isActive() { return active; }
    public long getCalendarRevision() { return calendarRevision; }
    public long getVersionLock() { return versionLock; }
}
