package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SubjectCategory;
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
@Table(name = "subjects")
public class SubjectEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "code", nullable = false, length = 24)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "color_hex", nullable = false, length = 7, columnDefinition = "bpchar(7)")
    private String colorHex;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 24)
    private SubjectCategory category;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version_lock", nullable = false)
    private long versionLock;

    protected SubjectEntity() {
        // JPA
    }

    public SubjectEntity(
            UUID schoolId,
            String code,
            String name,
            String colorHex,
            SubjectCategory category,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.code = code;
        this.name = name;
        this.colorHex = colorHex;
        this.category = category;
        this.active = true;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void update(String name, String colorHex, SubjectCategory category, boolean active, Instant now) {
        this.name = name;
        this.colorHex = colorHex;
        this.category = category;
        this.active = active;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public String getColorHex() { return colorHex; }
    public SubjectCategory getCategory() { return category; }
    public boolean isActive() { return active; }
    public long getVersionLock() { return versionLock; }
}
