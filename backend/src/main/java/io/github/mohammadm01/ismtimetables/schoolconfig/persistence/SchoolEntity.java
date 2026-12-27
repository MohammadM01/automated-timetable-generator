package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchoolStatus;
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

/**
 * Tenant root entity representing a single school.
 */
@Entity
@Table(name = "schools")
public class SchoolEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Column(name = "address", length = 400)
    private String address;

    @Column(name = "contact_email", length = 254)
    private String contactEmail;

    @Column(name = "contact_phone", length = 32)
    private String contactPhone;

    @Column(name = "timezone", nullable = false, length = 64)
    private String timezone;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private SchoolStatus status;

    @Column(name = "scheduling_config_revision", nullable = false)
    private long schedulingConfigRevision;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version_lock", nullable = false)
    private long versionLock;

    protected SchoolEntity() {
        // JPA
    }

    public SchoolEntity(String name, String timezone, Instant now) {
        this.name = name;
        this.timezone = timezone;
        this.status = SchoolStatus.ACTIVE;
        this.schedulingConfigRevision = 1L;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void updateProfile(String name, String address, String contactEmail, String contactPhone, String timezone, Instant now) {
        this.name = name;
        this.address = address;
        this.contactEmail = contactEmail;
        this.contactPhone = contactPhone;
        this.timezone = timezone;
        this.updatedAt = now;
    }

    public void bumpSchedulingConfigRevision(Instant now) {
        this.schedulingConfigRevision++;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getAddress() { return address; }
    public String getContactEmail() { return contactEmail; }
    public String getContactPhone() { return contactPhone; }
    public String getTimezone() { return timezone; }
    public SchoolStatus getStatus() { return status; }
    public long getSchedulingConfigRevision() { return schedulingConfigRevision; }
    public long getVersionLock() { return versionLock; }
}
