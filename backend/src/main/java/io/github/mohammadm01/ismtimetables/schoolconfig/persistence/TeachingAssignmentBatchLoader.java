package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicStructureRules;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator.CalendarDayInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator.CalendarSlotInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator.DayMaskInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator.IntersectionResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.RequirementInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.ResolvedClassCurriculum;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.SubjectInfo;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.PreferenceType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.RequirementScope;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.PolicyInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.AssignmentInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.ClassInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.EligibilityInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.SchoolCoverageResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.TeacherInput;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Shared batch-loader executing a fixed, constant number of SQL queries per academic year
 * to feed {@link TeachingCoverageResolver} and {@link AssignmentFeasibilityCalculator}
 * with zero N+1 loops.
 */
@Component
class TeachingAssignmentBatchLoader {

    private final SchoolSettingsRepository settingsRepository;
    private final WorkingDayLayoutRepository dayLayoutRepository;
    private final TimeSlotRepository timeSlotRepository;
    private final StandardRepository standardRepository;
    private final ClassSectionRepository classSectionRepository;
    private final ClassSlotUnavailabilityRepository classUnavailabilityRepository;
    private final SubjectRepository subjectRepository;
    private final SubjectRequirementRepository subjectRequirementRepository;
    private final TeacherRepository teacherRepository;
    private final TeacherWorkloadPolicyRepository policyRepository;
    private final TeacherSlotPreferenceRepository teacherPreferenceRepository;
    private final TeacherSubjectEligibilityRepository eligibilityRepository;
    private final TeachingAssignmentRepository assignmentRepository;

    TeachingAssignmentBatchLoader(
            SchoolSettingsRepository settingsRepository,
            WorkingDayLayoutRepository dayLayoutRepository,
            TimeSlotRepository timeSlotRepository,
            StandardRepository standardRepository,
            ClassSectionRepository classSectionRepository,
            ClassSlotUnavailabilityRepository classUnavailabilityRepository,
            SubjectRepository subjectRepository,
            SubjectRequirementRepository subjectRequirementRepository,
            TeacherRepository teacherRepository,
            TeacherWorkloadPolicyRepository policyRepository,
            TeacherSlotPreferenceRepository teacherPreferenceRepository,
            TeacherSubjectEligibilityRepository eligibilityRepository,
            TeachingAssignmentRepository assignmentRepository
    ) {
        this.settingsRepository = settingsRepository;
        this.dayLayoutRepository = dayLayoutRepository;
        this.timeSlotRepository = timeSlotRepository;
        this.standardRepository = standardRepository;
        this.classSectionRepository = classSectionRepository;
        this.classUnavailabilityRepository = classUnavailabilityRepository;
        this.subjectRepository = subjectRepository;
        this.subjectRequirementRepository = subjectRequirementRepository;
        this.teacherRepository = teacherRepository;
        this.policyRepository = policyRepository;
        this.teacherPreferenceRepository = teacherPreferenceRepository;
        this.eligibilityRepository = eligibilityRepository;
        this.assignmentRepository = assignmentRepository;
    }

    YearContext load(UUID schoolId, UUID yearId) {
        SchoolSettingsEntity settings = settingsRepository.findById(schoolId).orElseThrow();
        List<WorkingDayLayoutEntity> calDays =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(schoolId, yearId);
        List<TimeSlotEntity> calSlots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(
                        schoolId, yearId);
        List<StandardEntity> allStandards =
                standardRepository.findBySchoolIdAndAcademicYearIdOrderBySortOrderAscIdAsc(schoolId, yearId);
        List<ClassSectionEntity> allClasses =
                classSectionRepository.findBySchoolIdAndAcademicYearIdOrderByStandardIdAscSortOrderAscIdAsc(
                        schoolId, yearId);
        List<ClassSlotUnavailabilityEntity> allClassUnavails =
                classUnavailabilityRepository.findBySchoolIdAndAcademicYearId(schoolId, yearId);
        List<SubjectEntity> allSubjects =
                subjectRepository.findBySchoolIdOrderByNameAscIdAsc(schoolId);
        List<SubjectRequirementEntity> allReqs =
                subjectRequirementRepository.findBySchoolIdAndAcademicYearId(schoolId, yearId);
        List<TeacherEntity> allTeachers =
                teacherRepository.findBySchoolIdOrderByDisplayNameAscIdAsc(schoolId);
        List<TeacherWorkloadPolicyEntity> allPolicies =
                policyRepository.findBySchoolIdAndAcademicYearId(schoolId, yearId);
        List<TeacherSlotPreferenceEntity> allTeacherPrefs =
                teacherPreferenceRepository.findBySchoolIdAndAcademicYearId(schoolId, yearId);
        List<TeacherSubjectEligibilityEntity> allEligs =
                eligibilityRepository.findBySchoolId(schoolId);
        List<TeachingAssignmentEntity> activeAssignments =
                assignmentRepository.findBySchoolIdAndAcademicYearIdAndActiveTrue(schoolId, yearId);

        return buildContext(
                yearId, settings.isBreakResetsConsecutive(), settings.getDefaultMaxConsecutivePeriods(), calDays, calSlots,
                allStandards, allClasses, allClassUnavails, allSubjects, allReqs,
                allTeachers, allPolicies, allTeacherPrefs, allEligs, activeAssignments
        );
    }

    static YearContext buildContext(
            UUID yearId,
            boolean breakResetsConsecutive,
            List<WorkingDayLayoutEntity> calDays,
            List<TimeSlotEntity> calSlots,
            List<StandardEntity> allStandards,
            List<ClassSectionEntity> allClasses,
            List<ClassSlotUnavailabilityEntity> allClassUnavails,
            List<SubjectEntity> allSubjects,
            List<SubjectRequirementEntity> allReqs,
            List<TeacherEntity> allTeachers,
            List<TeacherWorkloadPolicyEntity> allPolicies,
            List<TeacherSlotPreferenceEntity> allTeacherPrefs,
            List<TeacherSubjectEligibilityEntity> allEligs,
            List<TeachingAssignmentEntity> activeAssignments
    ) {
        return buildContext(
                yearId, breakResetsConsecutive, null, calDays, calSlots,
                allStandards, allClasses, allClassUnavails, allSubjects, allReqs,
                allTeachers, allPolicies, allTeacherPrefs, allEligs, activeAssignments
        );
    }

    static YearContext buildContext(
            UUID yearId,
            boolean breakResetsConsecutive,
            Integer defaultMaxConsecutivePeriods,
            List<WorkingDayLayoutEntity> calDays,
            List<TimeSlotEntity> calSlots,
            List<StandardEntity> allStandards,
            List<ClassSectionEntity> allClasses,
            List<ClassSlotUnavailabilityEntity> allClassUnavails,
            List<SubjectEntity> allSubjects,
            List<SubjectRequirementEntity> allReqs,
            List<TeacherEntity> allTeachers,
            List<TeacherWorkloadPolicyEntity> allPolicies,
            List<TeacherSlotPreferenceEntity> allTeacherPrefs,
            List<TeacherSubjectEligibilityEntity> allEligs,
            List<TeachingAssignmentEntity> activeAssignments
    ) {
        Map<UUID, StandardEntity> stdById = new HashMap<>();
        for (StandardEntity s : allStandards) {
            stdById.put(s.getId(), s);
        }
        Map<UUID, ClassSectionEntity> classById = new HashMap<>();
        for (ClassSectionEntity c : allClasses) {
            classById.put(c.getId(), c);
        }
        Map<UUID, SubjectInfo> subjectById = new HashMap<>();
        for (SubjectEntity s : allSubjects) {
            subjectById.put(s.getId(), CurriculumService.toSubjectInfo(s));
        }
        Map<UUID, TeacherEntity> teacherById = new HashMap<>();
        for (TeacherEntity t : allTeachers) {
            teacherById.put(t.getId(), t);
        }
        Map<UUID, TeacherWorkloadPolicyEntity> policyByTeacher = new HashMap<>();
        for (TeacherWorkloadPolicyEntity p : allPolicies) {
            policyByTeacher.put(p.getTeacherId(), p);
        }

        // Pre-group calendar slots once
        Map<UUID, List<TimeSlotEntity>> slotsByDay = calSlots.stream()
                .collect(Collectors.groupingBy(TimeSlotEntity::getWorkingDayLayoutId));
        List<CalendarDayInput> calDayInputs = new ArrayList<>(calDays.size());
        for (WorkingDayLayoutEntity d : calDays) {
            List<CalendarSlotInput> slotInputs = slotsByDay.getOrDefault(d.getId(), List.of()).stream()
                    .sorted(Comparator.comparingInt(TimeSlotEntity::getSequenceNo))
                    .map(s -> new CalendarSlotInput(s.getId(), s.getSequenceNo(), s.getBreakGroupNo(), s.getSlotType()))
                    .toList();
            calDayInputs.add(new CalendarDayInput(d.getId(), d.getDayOfWeek(), d.isWorkingDay(), slotInputs));
        }

        // Pre-group class unavailabilities into day/slot maps
        Map<UUID, List<ClassSlotUnavailabilityEntity>> unavailByClass = allClassUnavails.stream()
                .collect(Collectors.groupingBy(ClassSlotUnavailabilityEntity::getClassSectionId));
        Map<UUID, Map<UUID, String>> classDayReasons = new HashMap<>();
        Map<UUID, Map<UUID, String>> classSlotReasons = new HashMap<>();
        for (ClassSectionEntity c : allClasses) {
            Map<UUID, String> dMap = new HashMap<>();
            Map<UUID, String> sMap = new HashMap<>();
            for (ClassSlotUnavailabilityEntity u : unavailByClass.getOrDefault(c.getId(), List.of())) {
                String reason = u.getReason() != null ? u.getReason() : "UNAVAILABLE";
                if (u.getWorkingDayLayoutId() != null) {
                    dMap.put(u.getWorkingDayLayoutId(), reason);
                } else if (u.getTimeSlotId() != null) {
                    sMap.put(u.getTimeSlotId(), reason);
                }
            }
            classDayReasons.put(c.getId(), dMap);
            classSlotReasons.put(c.getId(), sMap);
        }

        // Pre-group teacher preferences into day/slot maps
        Map<UUID, List<TeacherSlotPreferenceEntity>> prefsByTeacher = allTeacherPrefs.stream()
                .collect(Collectors.groupingBy(TeacherSlotPreferenceEntity::getTeacherId));
        Map<UUID, Map<UUID, PreferenceType>> teacherDayPrefs = new HashMap<>();
        Map<UUID, Map<UUID, PreferenceType>> teacherSlotPrefs = new HashMap<>();
        for (TeacherEntity t : allTeachers) {
            Map<UUID, PreferenceType> dMap = new HashMap<>();
            Map<UUID, PreferenceType> sMap = new HashMap<>();
            for (TeacherSlotPreferenceEntity p : prefsByTeacher.getOrDefault(t.getId(), List.of())) {
                if (p.getWorkingDayLayoutId() != null) {
                    dMap.put(p.getWorkingDayLayoutId(), p.getPreferenceType());
                } else if (p.getTimeSlotId() != null) {
                    sMap.put(p.getTimeSlotId(), p.getPreferenceType());
                }
            }
            teacherDayPrefs.put(t.getId(), dMap);
            teacherSlotPrefs.put(t.getId(), sMap);
        }

        // Resolve effective curriculum ONCE per active class section
        List<RequirementInput> stdInputs = CurriculumService.toInputs(allReqs, RequirementScope.STANDARD);
        List<RequirementInput> ovInputs = CurriculumService.toInputs(allReqs, RequirementScope.CLASS_OVERRIDE);

        List<ClassInput> activeClassInputs = new ArrayList<>();
        Map<UUID, ResolvedClassCurriculum> curriculumByClass = new HashMap<>();
        Map<UUID, ClassCapacityCalculator.CapacityResult> classCapById = new HashMap<>();

        for (ClassSectionEntity c : allClasses) {
            ClassCapacityCalculator.CapacityResult cap = ClassCapacityAssembler.evaluate(
                    calDays, calSlots, unavailByClass.getOrDefault(c.getId(), List.of()));
            classCapById.put(c.getId(), cap);
            StandardEntity std = stdById.get(c.getStandardId());
            if (c.isActive() && std != null) {
                String disp = AcademicStructureRules.formatClassDisplayLabel(std.getName(), c.getDivisionLabel());
                activeClassInputs.add(new ClassInput(c.getId(), disp, std.getId(), std.getName(), std.isActive()));
                curriculumByClass.put(c.getId(), EffectiveCurriculumResolver.resolve(
                        c.getId(), std.getId(), stdInputs, ovInputs, subjectById, cap));
            }
        }

        // Compute effective capacity ONCE per teacher
        List<TeacherInput> teacherInputs = new ArrayList<>(allTeachers.size());
        Map<UUID, PolicyInput> policyInputByTeacher = new HashMap<>();
        Map<UUID, TeacherCapacityCalculator.CapacityResult> teacherCapById = new HashMap<>();
        for (TeacherEntity t : allTeachers) {
            TeacherWorkloadPolicyEntity p = policyByTeacher.get(t.getId());
            if (p == null) {
                teacherInputs.add(new TeacherInput(
                        t.getId(), t.getDisplayName(), t.getTeacherCode(),
                        t.isPrincipalProfile(), t.isActive(), false, false,
                        0, 0, null, null, null, 0
                ));
                continue;
            }
            PolicyInput pi = TeacherCapacityAssembler.toPolicyInput(p, defaultMaxConsecutivePeriods);
            policyInputByTeacher.put(t.getId(), pi);
            TeacherCapacityCalculator.CapacityResult tCap = TeacherCapacityAssembler.evaluate(
                    calDays, calSlots, prefsByTeacher.getOrDefault(t.getId(), List.of()), pi, breakResetsConsecutive);
            teacherCapById.put(t.getId(), tCap);
            teacherInputs.add(new TeacherInput(
                    t.getId(), t.getDisplayName(), t.getTeacherCode(),
                    t.isPrincipalProfile(), t.isActive(), true, p.isTeachingEnabled(),
                    p.getMaxWeeklyPeriods(), p.getMaxDailyPeriods(),
                    p.getExactWeeklyTarget(), p.getPreferredWeeklyTarget(),
                    pi.maxConsecutivePeriods(), tCap.effectiveWeeklyUpperBound()
            ));
        }

        List<EligibilityInput> eligInputs = allEligs.stream()
                .map(e -> new EligibilityInput(e.getTeacherId(), e.getSubjectId(), e.getAcademicYearId(), e.getStandardId()))
                .toList();

        List<AssignmentInput> assignInputs = activeAssignments.stream()
                .map(a -> new AssignmentInput(a.getId(), a.getClassSectionId(), a.getSubjectId(),
                        a.getTeacherId(), a.getVersionLock()))
                .toList();

        Map<String, IntersectionResult> interCache = new HashMap<>();
        TeachingCoverageResolver.IntersectionProvider intersectionProvider = (teacherId, classId) ->
                interCache.computeIfAbsent(teacherId + ":" + classId, ignored -> {
                    PolicyInput pi = policyInputByTeacher.get(teacherId);
                    if (pi == null) {
                        return new IntersectionResult(0, 0, 0, 0, List.of());
                    }
                    List<DayMaskInput> masks = AssignmentFeasibilityCalculator.buildDayMasks(
                            calDayInputs,
                            teacherDayPrefs.getOrDefault(teacherId, Map.of()),
                            teacherSlotPrefs.getOrDefault(teacherId, Map.of()),
                            classDayReasons.getOrDefault(classId, Map.of()),
                            classSlotReasons.getOrDefault(classId, Map.of())
                    );
                    return AssignmentFeasibilityCalculator.computeIntersection(masks, pi, breakResetsConsecutive);
                });

        SchoolCoverageResult coverage = TeachingCoverageResolver.reconcile(
                yearId, activeClassInputs, curriculumByClass, teacherInputs, eligInputs, assignInputs,
                intersectionProvider
        );

        return new YearContext(
                yearId, breakResetsConsecutive, stdById, classById, subjectById, teacherById,
                policyInputByTeacher, teacherCapById, classCapById,
                curriculumByClass, eligInputs, activeAssignments,
                intersectionProvider, coverage
        );
    }

    record YearContext(
            UUID yearId,
            boolean breakResetsConsecutive,
            Map<UUID, StandardEntity> stdById,
            Map<UUID, ClassSectionEntity> classById,
            Map<UUID, SubjectInfo> subjectById,
            Map<UUID, TeacherEntity> teacherById,
            Map<UUID, PolicyInput> policyInputByTeacher,
            Map<UUID, TeacherCapacityCalculator.CapacityResult> teacherCapById,
            Map<UUID, ClassCapacityCalculator.CapacityResult> classCapById,
            Map<UUID, ResolvedClassCurriculum> curriculumByClass,
            List<EligibilityInput> eligInputs,
            List<TeachingAssignmentEntity> activeAssignments,
            TeachingCoverageResolver.IntersectionProvider intersectionProvider,
            SchoolCoverageResult coverage
    ) {
        String classDisplayName(UUID classSectionId) {
            ClassSectionEntity cs = classById.get(classSectionId);
            if (cs == null) {
                return "";
            }
            StandardEntity std = stdById.get(cs.getStandardId());
            return std != null
                    ? AcademicStructureRules.formatClassDisplayLabel(std.getName(), cs.getDivisionLabel())
                    : cs.getDivisionLabel();
        }
    }
}
