package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "locked_lesson_slots")
public class LockedLessonSlotEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "academic_year_id", nullable = false, updatable = false)
    private UUID academicYearId;

    @Column(name = "locked_lesson_id", nullable = false, updatable = false)
    private UUID lockedLessonId;

    @Column(name = "slot_offset", nullable = false, updatable = false)
    private short slotOffset;

    @Column(name = "time_slot_id", nullable = false, updatable = false)
    private UUID timeSlotId;

    @Column(name = "class_section_id", nullable = false, updatable = false)
    private UUID classSectionId;

    @Column(name = "teacher_id", nullable = false, updatable = false)
    private UUID teacherId;

    protected LockedLessonSlotEntity() {
        // JPA
    }

    public LockedLessonSlotEntity(
            UUID schoolId,
            UUID academicYearId,
            UUID lockedLessonId,
            short slotOffset,
            UUID timeSlotId,
            UUID classSectionId,
            UUID teacherId
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.lockedLessonId = lockedLessonId;
        this.slotOffset = slotOffset;
        this.timeSlotId = timeSlotId;
        this.classSectionId = classSectionId;
        this.teacherId = teacherId;
    }

    public UUID getId() { return id; }
    public UUID getSchoolId() { return schoolId; }
    public UUID getAcademicYearId() { return academicYearId; }
    public UUID getLockedLessonId() { return lockedLessonId; }
    public int getSlotOffset() { return slotOffset; }
    public UUID getTimeSlotId() { return timeSlotId; }
    public UUID getClassSectionId() { return classSectionId; }
    public UUID getTeacherId() { return teacherId; }
}
