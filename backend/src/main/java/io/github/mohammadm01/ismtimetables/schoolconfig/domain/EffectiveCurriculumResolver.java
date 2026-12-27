package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pure, framework-independent effective curriculum resolver implementing BR-023:
 * standard-level defaults inherited by all divisions unless replaced by a complete
 * {@code CLASS_OVERRIDE} row for that {@code (classSectionId, subjectId)}.
 * <p>
 * Complexity: {@code O(R + O + S log S)} time where {@code R} = standard requirements,
 * {@code O} = class overrides, {@code S} = effective subjects for the class (hash map lookup
 * plus deterministic final sort by subject name &amp; ID); {@code O(S)} space.
 */
public final class EffectiveCurriculumResolver {

    private EffectiveCurriculumResolver() {
    }

    public static ResolvedClassCurriculum resolve(
            UUID classSectionId,
            UUID standardId,
            List<RequirementInput> standardRequirements,
            List<RequirementInput> classOverrides,
            Map<UUID, SubjectInfo> subjectsById,
            ClassCapacityCalculator.CapacityResult capacity
    ) {
        Map<UUID, RequirementInput> stdBySubject = new HashMap<>();
        for (RequirementInput r : standardRequirements) {
            if (r.active() && r.scope() == RequirementScope.STANDARD && r.standardId().equals(standardId)) {
                stdBySubject.put(r.subjectId(), r);
            }
        }

        Map<UUID, RequirementInput> overrideBySubject = new HashMap<>();
        for (RequirementInput o : classOverrides) {
            if (o.active()
                    && o.scope() == RequirementScope.CLASS_OVERRIDE
                    && classSectionId.equals(o.classSectionId())
                    && o.standardId().equals(standardId)) {
                overrideBySubject.put(o.subjectId(), o);
            }
        }

        // Complete override replacement: union keys, override always replaces base row completely!
        Map<UUID, EffectiveRequirement> merged = new HashMap<>();
        List<CurriculumDiagnostic> diagnostics = new ArrayList<>();

        for (Map.Entry<UUID, RequirementInput> e : stdBySubject.entrySet()) {
            UUID subjectId = e.getKey();
            if (overrideBySubject.containsKey(subjectId)) {
                continue;
            }
            SubjectInfo subj = subjectsById.get(subjectId);
            if (subj == null || !subj.active()) {
                diagnostics.add(new CurriculumDiagnostic(
                        "INACTIVE_SUBJECT_IN_CURRICULUM",
                        "Inherited requirement references an inactive or missing subject (" + subjectId + ").",
                        true
                ));
                continue;
            }
            RequirementInput r = e.getValue();
            merged.put(subjectId, new EffectiveRequirement(
                    r.id(), RequirementScope.STANDARD, true, r.id(), standardId, classSectionId,
                    subjectId, subj.code(), subj.name(), subj.colorHex(), subj.category(),
                    r.weeklyPeriods(), r.singlePeriods(), r.doubleBlocks(),
                    r.dailyMaxPeriods(), r.minDistinctDays(), r.versionLock()
            ));
        }

        for (Map.Entry<UUID, RequirementInput> e : overrideBySubject.entrySet()) {
            UUID subjectId = e.getKey();
            SubjectInfo subj = subjectsById.get(subjectId);
            if (subj == null || !subj.active()) {
                diagnostics.add(new CurriculumDiagnostic(
                        "INACTIVE_SUBJECT_IN_CURRICULUM",
                        "Division override references an inactive or missing subject (" + subjectId + ").",
                        true
                ));
                continue;
            }
            RequirementInput o = e.getValue();
            RequirementInput base = stdBySubject.get(subjectId);
            merged.put(subjectId, new EffectiveRequirement(
                    o.id(), RequirementScope.CLASS_OVERRIDE, false,
                    base != null ? base.id() : null,
                    standardId, classSectionId,
                    subjectId, subj.code(), subj.name(), subj.colorHex(), subj.category(),
                    o.weeklyPeriods(), o.singlePeriods(), o.doubleBlocks(),
                    o.dailyMaxPeriods(), o.minDistinctDays(), o.versionLock()
            ));
        }

        List<EffectiveRequirement> ordered = new ArrayList<>(merged.values());
        ordered.sort(Comparator.comparing(EffectiveRequirement::subjectName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(EffectiveRequirement::subjectId));

        int totalRequired = 0;
        int totalSingle = 0;
        int totalDoubles = 0;
        for (EffectiveRequirement er : ordered) {
            totalRequired += er.weeklyPeriods();
            totalSingle += er.singlePeriods();
            totalDoubles += er.doubleBlocks();
            if (er.weeklyPeriods() != er.singlePeriods() + (2 * er.doubleBlocks())) {
                diagnostics.add(new CurriculumDiagnostic(
                        "INVALID_LESSON_BLOCK",
                        "Subject '" + er.subjectName() + "' has inconsistent block sum.",
                        true
                ));
            }
        }

        int effectiveAvailable = capacity != null ? capacity.effectiveAvailablePeriods() : 0;
        int disjointDoubleCap = capacity != null ? capacity.totalMaxDisjointDoubleBlocks() : 0;
        int adjacentPairCap = capacity != null ? capacity.totalAdjacentTeachingPairs() : 0;

        int remaining = Math.max(0, effectiveAvailable - totalRequired);
        int excess = Math.max(0, totalRequired - effectiveAvailable);

        if (excess > 0) {
            diagnostics.add(new CurriculumDiagnostic(
                    "CURRICULUM_EXCEEDS_CAPACITY",
                    "Required weekly periods (" + totalRequired + ") exceed effective available class slots ("
                            + effectiveAvailable + ") by " + excess + ".",
                    true
            ));
        } else if (remaining > 0 && totalRequired > 0) {
            diagnostics.add(new CurriculumDiagnostic(
                    "UNALLOCATED_CLASS_CAPACITY",
                    remaining + " available teaching period(s) remain unallocated.",
                    false
            ));
        }

        if (totalDoubles > 0 && adjacentPairCap == 0) {
            diagnostics.add(new CurriculumDiagnostic(
                    "NO_ADJACENT_SLOTS_FOR_DOUBLE_BLOCK",
                    "Curriculum requires " + totalDoubles
                            + " mandatory double block(s), but the class has zero valid adjacent teaching slot pairs.",
                    true
            ));
        } else if (totalDoubles > disjointDoubleCap) {
            diagnostics.add(new CurriculumDiagnostic(
                    "DOUBLE_BLOCK_CAPACITY_EXCEEDED",
                    "Curriculum requires " + totalDoubles
                            + " mandatory double block(s), exceeding maximum disjoint double block capacity ("
                            + disjointDoubleCap + ").",
                    true
            ));
        }

        return new ResolvedClassCurriculum(
                classSectionId,
                standardId,
                ordered,
                totalRequired,
                totalSingle,
                totalDoubles,
                effectiveAvailable,
                remaining,
                excess,
                adjacentPairCap,
                disjointDoubleCap,
                diagnostics
        );
    }

    public record SubjectInfo(
            UUID id,
            String code,
            String name,
            String colorHex,
            SubjectCategory category,
            boolean active
    ) {
    }

    public record RequirementInput(
            UUID id,
            RequirementScope scope,
            UUID standardId,
            UUID classSectionId,
            UUID subjectId,
            int weeklyPeriods,
            int singlePeriods,
            int doubleBlocks,
            Integer dailyMaxPeriods,
            Integer minDistinctDays,
            boolean active,
            long versionLock
    ) {
    }

    public record EffectiveRequirement(
            UUID id,
            RequirementScope source,
            boolean inherited,
            UUID baseRequirementId,
            UUID standardId,
            UUID classSectionId,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            String subjectColorHex,
            SubjectCategory subjectCategory,
            int weeklyPeriods,
            int singlePeriods,
            int doubleBlocks,
            Integer dailyMaxPeriods,
            Integer minDistinctDays,
            long versionLock
    ) {
    }

    public record CurriculumDiagnostic(String code, String message, boolean blocking) {
    }

    public record ResolvedClassCurriculum(
            UUID classSectionId,
            UUID standardId,
            List<EffectiveRequirement> requirements,
            int totalRequiredPeriods,
            int totalSinglePeriods,
            int totalDoubleBlocks,
            int effectiveAvailablePeriods,
            int remainingUnallocatedPeriods,
            int excessDemandPeriods,
            int adjacentTeachingPairsCapacity,
            int maxDisjointDoubleBlockCapacity,
            List<CurriculumDiagnostic> diagnostics
    ) {
    }
}
