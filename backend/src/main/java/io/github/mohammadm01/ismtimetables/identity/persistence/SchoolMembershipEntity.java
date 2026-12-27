package io.github.mohammadm01.ismtimetables.identity.persistence;

import io.github.mohammadm01.ismtimetables.identity.domain.MembershipRole;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

/**
 * Authoritative link between a user account and a tenant school.
 */
@Entity
@Table(name = "school_memberships")
public class SchoolMembershipEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 30)
    private MembershipRole role;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected SchoolMembershipEntity() {
        // JPA
    }

    public SchoolMembershipEntity(UUID schoolId, UUID userId, MembershipRole role, Instant now) {
        this.schoolId = schoolId;
        this.userId = userId;
        this.role = role;
        this.active = true;
        this.createdAt = now;
    }

    public void revoke(Instant now) {
        this.active = false;
        this.revokedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getSchoolId() {
        return schoolId;
    }

    public UUID getUserId() {
        return userId;
    }

    public MembershipRole getRole() {
        return role;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }
}
