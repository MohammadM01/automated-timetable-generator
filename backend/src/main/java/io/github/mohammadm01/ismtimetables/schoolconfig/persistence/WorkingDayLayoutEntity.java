package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "working_day_layouts")
public class WorkingDayLayoutEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "academic_year_id", nullable = false, updatable = false)
    private UUID academicYearId;

    @Column(name = "day_of_week", nullable = false)
    private short dayOfWeek;

    @Column(name = "is_working_day", nullable = false)
    private boolean workingDay;

    @Column(name = "teaching_period_count", nullable = false)
    private short teachingPeriodCount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected WorkingDayLayoutEntity() {
        // JPA
    }

    public WorkingDayLayoutEntity(
            UUID schoolId,
            UUID academicYearId,
            int dayOfWeek,
            boolean workingDay,
            int teachingPeriodCount,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.dayOfWeek = (short) dayOfWeek;
        this.workingDay = workingDay;
        this.teachingPeriodCount = (short) teachingPeriodCount;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void update(boolean workingDay, int teachingPeriodCount, Instant now) {
        this.workingDay = workingDay;
        this.teachingPeriodCount = (short) teachingPeriodCount;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public int getDayOfWeek() { return dayOfWeek; }
    public boolean isWorkingDay() { return workingDay; }
    public int getTeachingPeriodCount() { return teachingPeriodCount; }
}
