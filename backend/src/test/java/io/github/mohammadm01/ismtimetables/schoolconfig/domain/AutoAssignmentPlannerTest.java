package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AutoAssignmentPlanner.PlanResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AutoAssignmentPlanner.RequirementDemand;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AutoAssignmentPlanner.TeacherCapacity;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AutoAssignmentPlannerTest {

    @Test
    void mrvBacktrackingAvoidsGreedyTrapWhereSecondClassHasOnlyOneEligibleTeacher() {
        UUID tA = UUID.randomUUID();
        UUID tB = UUID.randomUUID();
        UUID c1 = UUID.randomUUID();
        UUID c2 = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID std = UUID.randomUUID();

        // Both teachers have capacity for only 1 of the two 6-period classes.
        // Demand 0 (c1) can use A or B; Demand 1 (c2) can ONLY use A.
        // Greedy that picks A for c1 would strand c2; MRV assigns A -> c2 and B -> c1!
        List<RequirementDemand> demands = List.of(
                new RequirementDemand(c1, "V G1", std, s1, "MATH", "Mathematics", 6, 0),
                new RequirementDemand(c2, "V G2", std, s2, "SCI", "Science", 6, 0)
        );
        List<TeacherCapacity> teachers = List.of(
                new TeacherCapacity(tA, "T1", "Teacher Alpha", false, 0, 6),
                new TeacherCapacity(tB, "T2", "Teacher Beta", false, 0, 6)
        );

        PlanResult res = AutoAssignmentPlanner.plan(demands, teachers, Map.of(
                0, List.of(tA, tB),
                1, List.of(tA)
        ));

        assertThat(res.assignedCount()).isEqualTo(2);
        assertThat(res.unresolvedCount()).isZero();
        assertThat(res.assignedPeriods()).isEqualTo(12);
        assertThat(res.proposals()).anySatisfy(p -> {
            assertThat(p.classSectionId()).isEqualTo(c2);
            assertThat(p.teacherId()).isEqualTo(tA);
        });
        assertThat(res.proposals()).anySatisfy(p -> {
            assertThat(p.classSectionId()).isEqualTo(c1);
            assertThat(p.teacherId()).isEqualTo(tB);
        });
    }

    @Test
    void respectsCumulativeCapacityAndReportsUnresolvedWithReason() {
        UUID tOnly = UUID.randomUUID();
        UUID std = UUID.randomUUID();
        UUID s = UUID.randomUUID();
        List<RequirementDemand> demands = List.of(
                new RequirementDemand(UUID.randomUUID(), "VI G1", std, s, "HIN", "Hindi", 5, 0),
                new RequirementDemand(UUID.randomUUID(), "VI G2", std, s, "HIN", "Hindi", 5, 0)
        );
        List<TeacherCapacity> teachers = List.of(
                new TeacherCapacity(tOnly, "T2", "MRS. SABA MOAZZAM KHATIMITI", false, 2, 8)
        );

        PlanResult res = AutoAssignmentPlanner.plan(demands, teachers, Map.of(
                0, List.of(tOnly),
                1, List.of(tOnly)
        ));

        assertThat(res.assignedCount()).isEqualTo(1);
        assertThat(res.assignedPeriods()).isEqualTo(5);
        assertThat(res.unresolvedCount()).isEqualTo(1);
        assertThat(res.proposals().get(0).currentWorkload()).isEqualTo(2);
        assertThat(res.proposals().get(0).proposedWorkload()).isEqualTo(7);
        assertThat(res.proposals().get(0).remainingCapacity()).isEqualTo(1);
        assertThat(res.unresolved().get(0).reason()).isNotBlank();
    }
}
