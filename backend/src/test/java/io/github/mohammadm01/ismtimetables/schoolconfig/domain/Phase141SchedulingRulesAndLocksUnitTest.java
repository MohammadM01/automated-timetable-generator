package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.AssignmentDemandBalance;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.AssignmentMeta;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.CalendarDaySlots;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.LockInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.LockReconciliationResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.SlotRef;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.TeacherMeta;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingRulesPolicy.SoftWeights;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class Phase141SchedulingRulesAndLocksUnitTest {

    @Test
    void ruleWeightsEnforceBoundsAndHardConstraintsStayImmutable() {
        SchedulingRulesPolicy.validateWeights(SchedulingRulesPolicy.DEFAULT_WEIGHTS);
        SchedulingRulesPolicy.validateWeights(new SoftWeights(0, 0, 0, 0, 0, 0, 0, 0));
        SchedulingRulesPolicy.validateWeights(new SoftWeights(1000, 1000, 1000, 1000, 1000, 1000, 1000, 1000));
        assertThatThrownBy(() -> SchedulingRulesPolicy.validateWeights(new SoftWeights(-1, 0, 0, 0, 0, 0, 0, 0)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SchedulingRulesPolicy.validateWeights(new SoftWeights(1001, 0, 0, 0, 0, 0, 0, 0)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(SchedulingRulesPolicy.IMMUTABLE_HARD_CONSTRAINTS)
                .contains("CON-H01", "CON-H02", "CON-H04", "CON-H17", "CON-H18", "CON-H19")
                .doesNotContain("CON-H03", "CON-H20");
    }

    @Test
    void doubleBlockContinuityRejectsBreakGapAndDayBoundary() {
        UUID d1 = UUID.randomUUID();
        SlotRef p1 = new SlotRef(UUID.randomUUID(), d1, 1, true, 1, 0, SlotType.TEACHING);
        SlotRef p2 = new SlotRef(UUID.randomUUID(), d1, 1, true, 2, 0, SlotType.TEACHING);
        SlotRef rec = new SlotRef(UUID.randomUUID(), d1, 1, true, 3, 1, SlotType.RECESS);
        SlotRef p3 = new SlotRef(UUID.randomUUID(), d1, 1, true, 4, 2, SlotType.TEACHING);
        SlotRef p4 = new SlotRef(UUID.randomUUID(), d1, 1, true, 5, 3, SlotType.TEACHING); // unmodeled gap!
        Map<UUID, SlotRef> byId = Map.of(p1.slotId(), p1, p2.slotId(), p2, rec.slotId(), rec, p3.slotId(), p3, p4.slotId(), p4);
        Map<UUID, List<SlotRef>> byDay = Map.of(d1, List.of(p1, p2, rec, p3, p4));

        assertThat(LockedLessonValidator.resolveOccupiedSlots(p1.slotId(), 2, byId, byDay))
                .containsExactly(p1, p2);
        assertThatThrownBy(() -> LockedLessonValidator.resolveOccupiedSlots(p2.slotId(), 2, byId, byDay))
                .hasMessageContaining("break");
        assertThatThrownBy(() -> LockedLessonValidator.resolveOccupiedSlots(p3.slotId(), 2, byId, byDay))
                .hasMessageContaining("gap");
        assertThatThrownBy(() -> LockedLessonValidator.resolveOccupiedSlots(p4.slotId(), 2, byId, byDay))
                .hasMessageContaining("end of the working day");
    }

    @Test
    void lockedOccupancyPreservesConsecutiveRunAndReconcilesDemandExactly() {
        UUID d1 = UUID.randomUUID();
        SlotRef p1 = new SlotRef(UUID.randomUUID(), d1, 1, true, 1, 0, SlotType.TEACHING);
        SlotRef p2 = new SlotRef(UUID.randomUUID(), d1, 1, true, 2, 0, SlotType.TEACHING);
        SlotRef p3 = new SlotRef(UUID.randomUUID(), d1, 1, true, 3, 0, SlotType.TEACHING);
        SlotRef p4 = new SlotRef(UUID.randomUUID(), d1, 1, true, 4, 0, SlotType.TEACHING);
        List<SlotRef> daySlots = List.of(p1, p2, p3, p4);

        // Locked P1+P2+P3 = run 3 (valid for maxConsec=3); adding P4 = run 4 (invalid!)
        assertThat(LockedLessonValidator.maxConsecutiveRunWithLocks(daySlots, Set.of(p1.slotId(), p2.slotId(), p3.slotId()), true))
                .isEqualTo(3);
        assertThat(LockedLessonValidator.maxConsecutiveRunWithLocks(daySlots, Set.of(p1.slotId(), p2.slotId(), p3.slotId(), p4.slotId()), true))
                .isEqualTo(4);

        // Example B: Science 7 = 3 singles + 2 doubles; lock 1 single + 1 double => rem 2 singles + 1 double = 4!
        UUID clsId = UUID.randomUUID();
        UUID subjId = UUID.randomUUID();
        UUID tId = UUID.randomUUID();
        UUID taId = UUID.randomUUID();
        AssignmentMeta am = new AssignmentMeta(taId, clsId, subjId, tId, 3, 2, true);
        TeacherMeta tm = new TeacherMeta(tId, true, true, true, 6, 30, 0, null, 3);
        LockReconciliationResult res = LockedLessonValidator.reconcile(
                List.of(new CalendarDaySlots(d1, 1, true, daySlots)),
                true,
                Map.of(taId, am),
                Map.of(tId, tm),
                Map.of(), Map.of(), Map.of(), Map.of(),
                Map.of(clsId + ":" + subjId + ":" + p4.slotId(), SubjectSlotPreferenceType.PROHIBITED),
                List.of(
                        new LockInput(UUID.randomUUID(), taId, clsId, tId, p1.slotId(), 2, List.of(p1.slotId(), p2.slotId())),
                        new LockInput(UUID.randomUUID(), taId, clsId, tId, p3.slotId(), 1, List.of(p3.slotId()))
                )
        );
        assertThat(res.invalidLockCount()).isZero();
        assertThat(res.lockedSingleCount()).isEqualTo(1);
        assertThat(res.lockedDoubleBlockCount()).isEqualTo(1);
        assertThat(res.totalLockedPeriods()).isEqualTo(3);
        assertThat(res.totalRemainingPeriods()).isEqualTo(4);
        AssignmentDemandBalance bal = res.demandByAssignment().get(taId);
        assertThat(bal.remainingSingles()).isEqualTo(2);
        assertThat(bal.remainingDoubles()).isEqualTo(1);
        assertThat(bal.lockedPeriods() + bal.remainingPeriods()).isEqualTo(7);
    }
}
