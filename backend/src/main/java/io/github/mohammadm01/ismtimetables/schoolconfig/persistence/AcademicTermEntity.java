package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "academic_terms")
public class AcademicTermEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "academic_year_id", nullable = false, updatable = false)
    private UUID academicYearId;

    @Column(name = "name", nullable = false, length = 60)
    private String name;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Column(name = "sort_order", nullable = false)
    private short sortOrder;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AcademicTermEntity() {
        // JPA
    }

    public AcademicTermEntity(
            UUID schoolId,
            UUID academicYearId,
            String name,
            LocalDate startDate,
            LocalDate endDate,
            short sortOrder,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.name = name;
        this.startDate = startDate;
        this.endDate = endDate;
        this.sortOrder = sortOrder;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void update(String name, LocalDate startDate, LocalDate endDate, Instant now) {
        this.name = name;
        this.startDate = startDate;
        this.endDate = endDate;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getAcademicYearId() { return academicYearId; }
    public String getName() { return name; }
    public LocalDate getStartDate() { return startDate; }
    public LocalDate getEndDate() { return endDate; }
    public short getSortOrder() { return sortOrder; }
}
