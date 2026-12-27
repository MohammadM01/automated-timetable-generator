package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SlotType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "time_slots")
public class TimeSlotEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", nullable = false, updatable = false)
    private UUID schoolId;

    @Column(name = "academic_year_id", nullable = false, updatable = false)
    private UUID academicYearId;

    @Column(name = "working_day_layout_id", nullable = false, updatable = false)
    private UUID workingDayLayoutId;

    @Column(name = "sequence_no", nullable = false)
    private short sequenceNo;

    @Column(name = "teaching_sequence_no")
    private Short teachingSequenceNo;

    @Column(name = "break_group_no", nullable = false)
    private int breakGroupNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "slot_type", nullable = false, length = 16)
    private SlotType slotType;

    @Column(name = "label", nullable = false, length = 40)
    private String label;

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime;

    @Column(name = "end_time", nullable = false)
    private LocalTime endTime;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TimeSlotEntity() {
        // JPA
    }

    public TimeSlotEntity(
            UUID schoolId,
            UUID academicYearId,
            UUID workingDayLayoutId,
            int sequenceNo,
            Integer teachingSequenceNo,
            int breakGroupNo,
            SlotType slotType,
            String label,
            LocalTime startTime,
            LocalTime endTime,
            Instant now
    ) {
        this.schoolId = schoolId;
        this.academicYearId = academicYearId;
        this.workingDayLayoutId = workingDayLayoutId;
        this.sequenceNo = (short) sequenceNo;
        this.teachingSequenceNo = teachingSequenceNo == null ? null : teachingSequenceNo.shortValue();
        this.breakGroupNo = breakGroupNo;
        this.slotType = slotType;
        this.label = label;
        this.startTime = startTime;
        this.endTime = endTime;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void update(
            int sequenceNo,
            Integer teachingSequenceNo,
            int breakGroupNo,
            SlotType slotType,
            String label,
            LocalTime startTime,
            LocalTime endTime,
            Instant now
    ) {
        this.sequenceNo = (short) sequenceNo;
        this.teachingSequenceNo = teachingSequenceNo == null ? null : teachingSequenceNo.shortValue();
        this.breakGroupNo = breakGroupNo;
        this.slotType = slotType;
        this.label = label;
        this.startTime = startTime;
        this.endTime = endTime;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getWorkingDayLayoutId() { return workingDayLayoutId; }
    public int getSequenceNo() { return sequenceNo; }
    public Integer getTeachingSequenceNo() { return teachingSequenceNo == null ? null : teachingSequenceNo.intValue(); }
    public int getBreakGroupNo() { return breakGroupNo; }
    public SlotType getSlotType() { return slotType; }
    public String getLabel() { return label; }
    public LocalTime getStartTime() { return startTime; }
    public LocalTime getEndTime() { return endTime; }
}
