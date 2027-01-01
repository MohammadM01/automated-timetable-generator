package io.github.mohammadm01.ismtimetables.substitution.domain;

import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AffectedLessonGroup;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.CandidateScore;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.CandidateTeacherState;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.EligibilityMode;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SolvedGroupAssignment;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionPolicy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Pure, framework- and OR-Tools-free eligibility checker, fairness scorer,
 * human-readable explanation generator, and independent post-solve validator.
 */
public final class SubstitutionPolicyEvaluator {

    private SubstitutionPolicyEvaluator() {
    }

    /**
     * Returns the best matched eligibility tier allowed under {@code policy.eligibilityMode()},
     * or {@code null} if {@code teacher} is NOT eligible for {@code group}.
     */
    public static EligibilityMode matchEligibility(
            AffectedLessonGroup group,
            CandidateTeacherState teacher,
            SubstitutionPolicy policy
    ) {
        boolean hasSubject = teacher.eligibleSubjectIds().contains(group.subjectId());
        Set<UUID> stds = teacher.eligibleStandardsBySubject().getOrDefault(group.subjectId(), Set.of());
        // Empty set means eligible for all standards for that subject
        boolean hasStd = hasSubject && (stds.isEmpty() || stds.contains(group.standardId()));

        if (hasStd) return EligibilityMode.SAME_SUBJECT_AND_STANDARD;
        if (hasSubject && policy.eligibilityMode() != EligibilityMode.SAME_SUBJECT_AND_STANDARD) {
            return EligibilityMode.SAME_SUBJECT;
        }
        if (policy.eligibilityMode() == EligibilityMode.GENERAL_SUPERVISION) {
            return EligibilityMode.GENERAL_SUPERVISION;
        }
        return null;
    }

    /**
     * Checks all mandatory single-assignment hard constraints (excluding cross-group slot collisions,
     * which are enforced globally across all groups by CP-SAT and verified independently below).
     */
    public static boolean isHardEligible(
            AffectedLessonGroup group,
            CandidateTeacherState teacher,
            SubstitutionPolicy policy,
            Map<Integer, UUID> slotIdByTeachingSeq
    ) {
        if (teacher.teacherId().equals(group.originalTeacherId())) return false;
        if (!teacher.active() || !teacher.teachingEnabled()) return false;
        if (teacher.principalProfile() && !policy.allowPrincipalSubstitution()) return false;
        if (matchEligibility(group, teacher, policy) == null) return false;

        // Workload & daily substitution cap
        int afterDaily = teacher.regularDailyPeriods() + group.durationPeriods();
        if (teacher.maxDailyPeriods() > 0 && afterDaily > teacher.maxDailyPeriods()) return false;
        if (group.durationPeriods() > policy.maxSubstitutionsPerDay()) return false;
        if (teacher.recentSubCountWeek() + group.durationPeriods() > policy.maxSubstitutionsPerWeek()) return false;

        // Protected free periods
        if (policy.respectProtectedFreePeriods() && teacher.minFreePeriodsPerDay() > 0) {
            int remainingFree = teacher.totalTeachingSlotsInDay() - afterDaily;
            if (remainingFree < teacher.minFreePeriodsPerDay()) return false;
        }

        // Slot-level absence, conflict, unavailability, and other confirmed subs
        for (UUID slotId : group.timeSlotIds()) {
            if (teacher.absentSlotIds().contains(slotId)) return false;
            if (teacher.teachingSlotIds().contains(slotId)) return false;
            if (teacher.unavailableSlotIds().contains(slotId)) return false;
            if (teacher.busyOtherSubSlotIds().contains(slotId)) return false;
        }

        // Max consecutive periods check (with this single group added)
        if (teacher.maxConsecutivePeriods() > 0) {
            Set<Integer> busySeqs = busySeqsFor(teacher, slotIdByTeachingSeq);
            busySeqs.addAll(group.teachingSequenceNos());
            if (maxConsecutiveRun(busySeqs) > teacher.maxConsecutivePeriods()) return false;
        }
        return true;
    }

    public static CandidateScore scoreCandidate(
            AffectedLessonGroup group,
            CandidateTeacherState teacher,
            SubstitutionPolicy policy,
            Map<Integer, UUID> slotIdByTeachingSeq
    ) {
        EligibilityMode tier = matchEligibility(group, teacher, policy);
        if (tier == null) tier = EligibilityMode.GENERAL_SUPERVISION;

        int score = 0;
        List<String> reasons = new ArrayList<>();

        // 1. Subject expertise
        if (tier == EligibilityMode.SAME_SUBJECT_AND_STANDARD) {
            score += policy.weightSubjectMatch();
            reasons.add("Same subject & standard");
        } else if (tier == EligibilityMode.SAME_SUBJECT) {
            score += (int) Math.round(policy.weightSubjectMatch() * 0.65);
            reasons.add("Same subject");
        } else {
            reasons.add("General supervision");
        }

        // 2. Class familiarity
        if (teacher.familiarClassSectionIds().contains(group.classSectionId())) {
            score += policy.weightClassFamiliarity();
            reasons.add("teaches " + group.classLabel());
        }

        // 3. Lower recent substitution workload
        int subPenalty = Math.min(policy.weightRecentSubLoad(), teacher.recentSubCountWeek() * 5);
        score += (policy.weightRecentSubLoad() - subPenalty);
        if (teacher.recentSubCountWeek() == 0) {
            reasons.add("0 subs this week");
        } else {
            reasons.add(teacher.recentSubCountWeek() + " sub(s) this week");
        }

        // 4. Balanced daily workload
        int ratioPenalty = teacher.maxDailyPeriods() > 0
                ? (int) Math.round(policy.weightDailyLoad() * ((double) teacher.regularDailyPeriods() / teacher.maxDailyPeriods()))
                : 0;
        score += Math.max(0, policy.weightDailyLoad() - ratioPenalty);
        reasons.add(teacher.regularDailyPeriods() + "/" + teacher.maxDailyPeriods() + " periods today");

        // 5. Avoid excessive consecutive lessons
        Set<Integer> busySeqs = busySeqsFor(teacher, slotIdByTeachingSeq);
        busySeqs.addAll(group.teachingSequenceNos());
        int run = maxConsecutiveRun(busySeqs);
        int consPenalty = run <= 2 ? 0 : Math.min(policy.weightConsecutive(), (run - 2) * 5);
        score += (policy.weightConsecutive() - consPenalty);

        // 6. Preserve useful free time
        int freeAfter = Math.max(0, teacher.totalTeachingSlotsInDay() - (teacher.regularDailyPeriods() + group.durationPeriods()));
        score += Math.min(policy.weightFreeTime(), freeAfter * 3);

        return new CandidateScore(
                teacher.teacherId(),
                teacher.teacherCode(),
                teacher.displayName(),
                tier,
                score,
                teacher.regularDailyPeriods(),
                teacher.recentSubCountWeek(),
                String.join(" · ", reasons)
        );
    }

    /**
     * Independent pure-Java validator confirming ZERO hard violations across the entire day.
     */
    public static List<String> validatePlan(
            List<AffectedLessonGroup> groups,
            Map<UUID, CandidateTeacherState> teachersById,
            List<SolvedGroupAssignment> assignments,
            SubstitutionPolicy policy,
            Map<Integer, UUID> slotIdByTeachingSeq
    ) {
        List<String> errors = new ArrayList<>();
        Map<UUID, AffectedLessonGroup> groupById = new HashMap<>();
        for (AffectedLessonGroup g : groups) groupById.put(g.blockGroupId(), g);

        Map<String, UUID> usedSubSlot = new HashMap<>();
        Map<UUID, Integer> addedDaily = new HashMap<>();
        Map<UUID, Set<Integer>> addedSeqs = new HashMap<>();

        for (SolvedGroupAssignment a : assignments) {
            AffectedLessonGroup g = groupById.get(a.blockGroupId());
            if (g == null) {
                errors.add("Unknown lesson group " + a.blockGroupId());
                continue;
            }
            if (g.locked() && !java.util.Objects.equals(g.lockedSubstituteTeacherId(), a.substituteTeacherId())) {
                errors.add("Locked substitution altered for " + g.classLabel() + " " + g.subjectCode());
            }
            if (a.substituteTeacherId() == null) continue;

            CandidateTeacherState t = teachersById.get(a.substituteTeacherId());
            if (t == null) {
                errors.add("Unknown substitute teacher " + a.substituteTeacherId());
                continue;
            }
            if (!g.locked() && !isHardEligible(g, t, policy, slotIdByTeachingSeq)) {
                errors.add("Teacher " + t.displayName() + " violates policy for " + g.classLabel() + " " + g.subjectCode());
            }
            for (UUID slotId : g.timeSlotIds()) {
                String key = t.teacherId() + ":" + slotId;
                if (usedSubSlot.putIfAbsent(key, g.blockGroupId()) != null) {
                    errors.add("Double-booked substitute " + t.displayName() + " on slot " + slotId);
                }
            }
            addedDaily.merge(t.teacherId(), g.durationPeriods(), Integer::sum);
            addedSeqs.computeIfAbsent(t.teacherId(), k -> new HashSet<>()).addAll(g.teachingSequenceNos());
        }

        // Cross-group aggregate workload, sub cap, free-period, and consecutive checks
        for (var e : addedDaily.entrySet()) {
            CandidateTeacherState t = teachersById.get(e.getKey());
            if (t == null) continue;
            int subAdded = e.getValue();
            if (subAdded > policy.maxSubstitutionsPerDay()) {
                errors.add("Teacher " + t.displayName() + " exceeds max daily substitutions (" + subAdded + ">" + policy.maxSubstitutionsPerDay() + ")");
            }
            if (t.recentSubCountWeek() + subAdded > policy.maxSubstitutionsPerWeek()) {
                errors.add("Teacher " + t.displayName() + " exceeds max weekly substitutions");
            }
            int totalDaily = t.regularDailyPeriods() + subAdded;
            if (t.maxDailyPeriods() > 0 && totalDaily > t.maxDailyPeriods()) {
                errors.add("Teacher " + t.displayName() + " exceeds max daily periods (" + totalDaily + ">" + t.maxDailyPeriods() + ")");
            }
            if (policy.respectProtectedFreePeriods() && t.minFreePeriodsPerDay() > 0) {
                if (t.totalTeachingSlotsInDay() - totalDaily < t.minFreePeriodsPerDay()) {
                    errors.add("Teacher " + t.displayName() + " violates protected free periods");
                }
            }
            if (t.maxConsecutivePeriods() > 0) {
                Set<Integer> busy = busySeqsFor(t, slotIdByTeachingSeq);
                busy.addAll(addedSeqs.getOrDefault(t.teacherId(), Set.of()));
                if (maxConsecutiveRun(busy) > t.maxConsecutivePeriods()) {
                    errors.add("Teacher " + t.displayName() + " exceeds consecutive limit");
                }
            }
        }
        return errors;
    }

    public static Set<Integer> busySeqsFor(CandidateTeacherState t, Map<Integer, UUID> slotIdByTeachingSeq) {
        Set<Integer> seqs = new HashSet<>();
        for (var e : slotIdByTeachingSeq.entrySet()) {
            if (t.teachingSlotIds().contains(e.getValue()) || t.busyOtherSubSlotIds().contains(e.getValue())) {
                seqs.add(e.getKey());
            }
        }
        return seqs;
    }

    public static int maxConsecutiveRun(Set<Integer> seqs) {
        if (seqs.isEmpty()) return 0;
        List<Integer> sorted = new ArrayList<>(seqs);
        sorted.sort(Integer::compareTo);
        int best = 1, cur = 1;
        for (int i = 1; i < sorted.size(); i++) {
            if (sorted.get(i) == sorted.get(i - 1) + 1) {
                cur++;
                if (cur > best) best = cur;
            } else {
                cur = 1;
            }
        }
        return best;
    }
}
