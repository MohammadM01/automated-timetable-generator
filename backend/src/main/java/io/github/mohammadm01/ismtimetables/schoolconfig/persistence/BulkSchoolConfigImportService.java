package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EmploymentType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LessonBlockRules;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LessonBlockRules.BlockSpec;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.PreferenceType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.RequirementScope;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SlotType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SubjectCategory;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.EligibilityInput;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * High-performance batched implementation of {@link BulkSchoolConfigImportOperations}.
 * Locks {@code schools} and {@code academic_years} once, prefetches existing entities
 * in ~10 queries, validates domain rules in memory, flushes in batched {@code saveAll}
 * calls, and bumps {@code scheduling_config_revision} once per committed import.
 */
@Service
class BulkSchoolConfigImportService implements BulkSchoolConfigImportOperations {

    private final SchoolRepository schoolRepository;
    private final AcademicYearRepository yearRepository;
    private final WorkingDayLayoutRepository dayLayoutRepository;
    private final TimeSlotRepository timeSlotRepository;
    private final StandardRepository standardRepository;
    private final ClassSectionRepository classSectionRepository;
    private final SubjectRepository subjectRepository;
    private final TeacherRepository teacherRepository;
    private final TeacherWorkloadPolicyRepository policyRepository;
    private final TeacherSlotPreferenceRepository preferenceRepository;
    private final SubjectRequirementRepository requirementRepository;
    private final TeacherSubjectEligibilityRepository eligibilityRepository;
    private final TeachingAssignmentRepository assignmentRepository;
    private final LockedLessonRepository lockedLessonRepository;
    private final LockedLessonSlotRepository lockedLessonSlotRepository;
    private final Clock clock;

    BulkSchoolConfigImportService(
            SchoolRepository schoolRepository,
            AcademicYearRepository yearRepository,
            WorkingDayLayoutRepository dayLayoutRepository,
            TimeSlotRepository timeSlotRepository,
            StandardRepository standardRepository,
            ClassSectionRepository classSectionRepository,
            SubjectRepository subjectRepository,
            TeacherRepository teacherRepository,
            TeacherWorkloadPolicyRepository policyRepository,
            TeacherSlotPreferenceRepository preferenceRepository,
            SubjectRequirementRepository requirementRepository,
            TeacherSubjectEligibilityRepository eligibilityRepository,
            TeachingAssignmentRepository assignmentRepository,
            LockedLessonRepository lockedLessonRepository,
            LockedLessonSlotRepository lockedLessonSlotRepository,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.yearRepository = yearRepository;
        this.dayLayoutRepository = dayLayoutRepository;
        this.timeSlotRepository = timeSlotRepository;
        this.standardRepository = standardRepository;
        this.classSectionRepository = classSectionRepository;
        this.subjectRepository = subjectRepository;
        this.teacherRepository = teacherRepository;
        this.policyRepository = policyRepository;
        this.preferenceRepository = preferenceRepository;
        this.requirementRepository = requirementRepository;
        this.eligibilityRepository = eligibilityRepository;
        this.assignmentRepository = assignmentRepository;
        this.lockedLessonRepository = lockedLessonRepository;
        this.lockedLessonSlotRepository = lockedLessonSlotRepository;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public EligibilitySnapshot loadEligibilityCodesByTeacherCode(AuthorizedSchool auth, UUID academicYearId) {
        Map<UUID, String> teacherCodeById = new HashMap<>();
        for (TeacherEntity t : teacherRepository.findBySchoolIdOrderByDisplayNameAscIdAsc(auth.schoolId())) {
            if (t.getTeacherCode() != null && !t.getTeacherCode().isBlank()) {
                teacherCodeById.put(t.getId(), norm(t.getTeacherCode()));
            }
        }
        Map<UUID, String> subjectCodeById = new HashMap<>();
        for (SubjectEntity s : subjectRepository.findBySchoolIdOrderByNameAscIdAsc(auth.schoolId())) {
            subjectCodeById.put(s.getId(), norm(s.getCode()));
        }
        Map<UUID, String> standardCodeById = new HashMap<>();
        if (academicYearId != null) {
            for (StandardEntity std : standardRepository.findBySchoolIdAndAcademicYearIdOrderBySortOrderAscIdAsc(auth.schoolId(), academicYearId)) {
                standardCodeById.put(std.getId(), norm(std.getCode()));
            }
        }
        Map<String, Set<String>> out = new HashMap<>();
        Map<String, Set<String>> scoped = new HashMap<>();
        for (TeacherSubjectEligibilityEntity e : eligibilityRepository.findBySchoolId(auth.schoolId())) {
            // Strict academic-year isolation: include only school-wide (NULL year) or exact matching year!
            if (e.getAcademicYearId() != null && (academicYearId == null || !e.getAcademicYearId().equals(academicYearId))) {
                continue;
            }
            String tk = teacherCodeById.get(e.getTeacherId());
            String sk = subjectCodeById.get(e.getSubjectId());
            if (tk == null || sk == null) continue;
            if (e.getStandardId() == null) {
                out.computeIfAbsent(tk, k -> new HashSet<>()).add(sk);
                scoped.computeIfAbsent(tk, k -> new HashSet<>()).add(sk + "::");
            } else {
                String stdCode = standardCodeById.get(e.getStandardId());
                if (stdCode == null) continue;
                out.computeIfAbsent(tk, k -> new HashSet<>()).add(sk);
                scoped.computeIfAbsent(tk, k -> new HashSet<>()).add(sk + "::" + stdCode);
            }
        }
        return new EligibilitySnapshot(out, scoped);
    }

    @Override
    @Transactional
    public BulkImportOutcome applyBulkImport(AuthorizedSchool auth, BulkImportCommand cmd) {
        UUID schoolId = auth.schoolId();
        UUID yearId = cmd.academicYearId();
        Instant now = Instant.now(clock);
        int queries = 0;

        // Global lock hierarchy top level: schools -> academic_years (ONCE!)
        SchoolEntity school = schoolRepository.findByIdForUpdate(schoolId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "School not found."));
        queries++;
        AcademicYearEntity year = null;
        if (yearId != null) {
            year = yearRepository.findBySchoolIdAndIdForUpdate(schoolId, yearId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Academic year not found."));
            queries++;
            if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
                throw new ApiException(HttpStatus.CONFLICT, "ARCHIVED_ACADEMIC_YEAR",
                        "Cannot import into an archived academic year.");
            }
        }

        int created = 0;
        int updated = 0;
        int skipped = 0;
        Map<String, Integer> perCreated = new LinkedHashMap<>();
        Map<String, Integer> perUpdated = new LinkedHashMap<>();

        if (cmd.calendarChanged() && cmd.calendarSlotCount() > 0) {
            if (cmd.updateExisting()) {
                updated += cmd.calendarSlotCount();
                perUpdated.put("Academic Calendar", cmd.calendarSlotCount());
            } else {
                created += cmd.calendarSlotCount();
                perCreated.put("Academic Calendar", cmd.calendarSlotCount());
            }
        }

        // Prefetch existing state in single queries per table
        Map<String, StandardEntity> stdByCode = new HashMap<>();
        Map<UUID, String> stdCodeById = new HashMap<>();
        if (yearId != null) {
            for (StandardEntity s : standardRepository.findBySchoolIdAndAcademicYearIdOrderBySortOrderAscIdAsc(schoolId, yearId)) {
                stdByCode.put(norm(s.getCode()), s);
                stdCodeById.put(s.getId(), norm(s.getCode()));
            }
            queries++;
        }

        // 1. Standards
        List<StandardEntity> newStds = new ArrayList<>();
        int nextStdOrder = stdByCode.size() + 1;
        for (StandardItem item : cmd.standards()) {
            String k = norm(item.code());
            if (!stdByCode.containsKey(k)) {
                if (!cmd.createMissing()) {
                    skipped++;
                    continue;
                }
                int order = item.sortOrder() != null ? item.sortOrder() : nextStdOrder++;
                StandardEntity se = new StandardEntity(schoolId, yearId, item.code(), item.name(), order, now);
                newStds.add(se);
                stdByCode.put(k, se);
            } else {
                skipped++;
            }
        }
        if (!newStds.isEmpty()) {
            for (StandardEntity saved : standardRepository.saveAll(newStds)) {
                stdByCode.put(norm(saved.getCode()), saved);
                stdCodeById.put(saved.getId(), norm(saved.getCode()));
            }
            created += newStds.size();
            perCreated.put("Standards", newStds.size());
            queries++;
        }

        // 2. Class Divisions
        Map<String, ClassSectionEntity> divByKey = new HashMap<>();
        Map<UUID, String> divKeyById = new HashMap<>();
        Map<UUID, Integer> divCountByStd = new HashMap<>();
        if (yearId != null) {
            for (ClassSectionEntity c : classSectionRepository.findBySchoolIdAndAcademicYearIdOrderByStandardIdAscSortOrderAscIdAsc(schoolId, yearId)) {
                String dk = stdCodeById.get(c.getStandardId()) + ":" + norm(c.getDivisionLabel());
                divByKey.put(dk, c);
                divKeyById.put(c.getId(), dk);
                divCountByStd.merge(c.getStandardId(), 1, Integer::sum);
            }
            queries++;
        }

        List<ClassSectionEntity> newDivs = new ArrayList<>();
        for (DivisionItem item : cmd.divisions()) {
            String sk = norm(item.standardCode());
            String dk = sk + ":" + norm(item.code());
            if (!divByKey.containsKey(dk)) {
                if (!cmd.createMissing()) {
                    skipped++;
                    continue;
                }
                StandardEntity std = stdByCode.get(sk);
                if (std == null) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "UNKNOWN_STANDARD",
                            "Division references unknown standard: " + item.standardCode());
                }
                int order = divCountByStd.merge(std.getId(), 1, Integer::sum);
                ClassSectionEntity ce = new ClassSectionEntity(
                        schoolId, yearId, std.getId(), item.code(), order, null, null, null, now);
                newDivs.add(ce);
                divByKey.put(dk, ce);
            } else {
                skipped++;
            }
        }
        if (!newDivs.isEmpty()) {
            for (ClassSectionEntity saved : classSectionRepository.saveAll(newDivs)) {
                String dk = stdCodeById.get(saved.getStandardId()) + ":" + norm(saved.getDivisionLabel());
                divByKey.put(dk, saved);
                divKeyById.put(saved.getId(), dk);
            }
            created += newDivs.size();
            perCreated.put("Class Divisions", newDivs.size());
            queries++;
        }

        // 3. Subjects
        Map<String, SubjectEntity> subjByCode = new HashMap<>();
        for (SubjectEntity s : subjectRepository.findBySchoolIdOrderByNameAscIdAsc(schoolId)) {
            subjByCode.put(norm(s.getCode()), s);
        }
        queries++;

        List<SubjectEntity> newSubjs = new ArrayList<>();
        List<SubjectEntity> updSubjs = new ArrayList<>();
        for (SubjectItem item : cmd.subjects()) {
            String k = norm(item.code());
            SubjectCategory cat = SubjectCategory.valueOf(item.category());
            String color = item.colorHex() == null || item.colorHex().isBlank() ? "#2563EB" : item.colorHex();
            SubjectEntity existing = subjByCode.get(k);
            if (existing == null) {
                if (!cmd.createMissing()) {
                    skipped++;
                    continue;
                }
                SubjectEntity se = new SubjectEntity(schoolId, item.code(), item.name(), color, cat, now);
                newSubjs.add(se);
                subjByCode.put(k, se);
            } else if (cmd.updateExisting()) {
                existing.update(item.name(), color, cat, true, now);
                updSubjs.add(existing);
            } else {
                skipped++;
            }
        }
        if (!newSubjs.isEmpty()) {
            subjectRepository.saveAll(newSubjs);
            created += newSubjs.size();
            perCreated.put("Subjects", newSubjs.size());
            queries++;
        }
        if (!updSubjs.isEmpty()) {
            subjectRepository.saveAll(updSubjs);
            updated += updSubjs.size();
            perUpdated.put("Subjects", updSubjs.size());
            queries++;
        }

        // 4. Teachers (principal matches existing principal profile — auth untouched!)
        Map<String, TeacherEntity> tchByCode = new HashMap<>();
        TeacherEntity principalEntity = null;
        for (TeacherEntity t : teacherRepository.findBySchoolIdOrderByDisplayNameAscIdAsc(schoolId)) {
            if (t.isPrincipalProfile()) principalEntity = t;
            if (t.getTeacherCode() != null && !t.getTeacherCode().isBlank()) {
                tchByCode.put(norm(t.getTeacherCode()), t);
            }
        }
        queries++;

        List<TeacherEntity> newTeachers = new ArrayList<>();
        List<TeacherEntity> updTeachers = new ArrayList<>();
        int tchC = 0, tchU = 0;
        for (TeacherItem item : cmd.teachers()) {
            String k = norm(item.teacherCode());
            EmploymentType emp = EmploymentType.valueOf(item.employmentType());
            boolean activeVal = item.active() == null || item.active();
            if (item.principalProfile()) {
                if (principalEntity == null) {
                    if (!cmd.createMissing()) {
                        skipped++;
                        continue;
                    }
                    principalEntity = new TeacherEntity(
                            schoolId, auth.userId(), item.teacherCode(), item.displayName(), emp, true, now);
                    newTeachers.add(principalEntity);
                    tchC++;
                } else if (cmd.updateExisting()) {
                    principalEntity.updateProfile(item.teacherCode(), item.displayName(), emp, activeVal, now);
                    updTeachers.add(principalEntity);
                    tchU++;
                } else {
                    skipped++;
                }
                tchByCode.put(k, principalEntity);
            } else {
                TeacherEntity existing = tchByCode.get(k);
                if (existing == null) {
                    if (!cmd.createMissing()) {
                        skipped++;
                        continue;
                    }
                    TeacherEntity te = new TeacherEntity(schoolId, null, item.teacherCode(), item.displayName(), emp, false, now);
                    if (!activeVal) {
                        te.updateProfile(item.teacherCode(), item.displayName(), emp, false, now);
                    }
                    newTeachers.add(te);
                    tchByCode.put(k, te);
                    tchC++;
                } else if (cmd.updateExisting()) {
                    existing.updateProfile(item.teacherCode(), item.displayName(), emp, activeVal, now);
                    updTeachers.add(existing);
                    tchU++;
                } else {
                    skipped++;
                }
            }
        }
        if (!newTeachers.isEmpty()) {
            for (TeacherEntity saved : teacherRepository.saveAll(newTeachers)) {
                if (saved.getTeacherCode() != null) tchByCode.put(norm(saved.getTeacherCode()), saved);
            }
            queries++;
        }
        if (!updTeachers.isEmpty()) {
            teacherRepository.saveAll(updTeachers);
            queries++;
        }
        if (tchC > 0) { created += tchC; perCreated.put("Teachers", tchC); }
        if (tchU > 0) { updated += tchU; perUpdated.put("Teachers", tchU); }

        if (yearId == null) {
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);
            queries++;
            return new BulkImportOutcome(created, updated, skipped, school.getSchedulingConfigRevision(),
                    perCreated, perUpdated, queries);
        }

        // 5. Workload Policies
        Map<UUID, TeacherWorkloadPolicyEntity> polByTeacher = new HashMap<>();
        for (TeacherWorkloadPolicyEntity p : policyRepository.findBySchoolIdAndAcademicYearId(schoolId, yearId)) {
            polByTeacher.put(p.getTeacherId(), p);
        }
        queries++;

        List<TeacherWorkloadPolicyEntity> savePols = new ArrayList<>();
        int wlU = 0;
        for (WorkloadItem w : cmd.workloads()) {
            TeacherEntity te = tchByCode.get(norm(w.teacherCode()));
            if (te == null) continue;
            boolean isPrin = te.isPrincipalProfile();
            int maxD = w.maxDailyPeriods() != null ? w.maxDailyPeriods() : (w.teachingEnabled() ? (isPrin ? 2 : 6) : 0);
            int maxW = w.maxWeeklyPeriods() != null ? w.maxWeeklyPeriods() : (w.teachingEnabled() ? (isPrin ? 7 : 33) : 0);
            int minF = w.minFreePeriodsPerDay() != null ? w.minFreePeriodsPerDay() : 0;
            // Blank maxConsecutivePeriods stays NULL so the teacher inherits SchoolSettings.defaultMaxConsecutivePeriods
            // dynamically (never silently overwriting with hardcoded 4). Principal defaults to 2 if omitted.
            Integer maxC = w.maxConsecutivePeriods() != null ? w.maxConsecutivePeriods() : (isPrin ? 2 : null);
            TeacherWorkloadPolicyEntity existing = polByTeacher.get(te.getId());
            if (existing == null) {
                TeacherWorkloadPolicyEntity createdPol = new TeacherWorkloadPolicyEntity(
                        schoolId, yearId, te.getId(), w.teachingEnabled(), maxD, maxW,
                        null, w.targetWeeklyPeriods(), minF, null, maxC, now);
                savePols.add(createdPol);
                polByTeacher.put(te.getId(), createdPol);
                wlU++;
            } else {
                existing.applyValues(w.teachingEnabled(), maxD, maxW,
                        null, w.targetWeeklyPeriods(), minF, null, maxC, now);
                savePols.add(existing);
                wlU++;
            }
        }
        // Ensure principal always has a default policy if present in Teachers without Workload row
        if (principalEntity != null && !polByTeacher.containsKey(principalEntity.getId())) {
            TeacherWorkloadPolicyEntity pp = new TeacherWorkloadPolicyEntity(
                    schoolId, yearId, principalEntity.getId(), true, 2, 7, null, null, 0, null, 2, now);
            savePols.add(pp);
            polByTeacher.put(principalEntity.getId(), pp);
        }
        if (!savePols.isEmpty()) {
            policyRepository.saveAll(savePols);
            updated += wlU;
            if (wlU > 0) perUpdated.put("Teacher Workload", wlU);
            queries++;
        }

        // 6. Calendar slot lookup (for Availability & Locked Lessons)
        List<WorkingDayLayoutEntity> layouts = dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(schoolId, yearId);
        Map<UUID, Integer> dowByLayoutId = new HashMap<>();
        for (WorkingDayLayoutEntity l : layouts) dowByLayoutId.put(l.getId(), l.getDayOfWeek());
        List<TimeSlotEntity> allSlots = timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(schoolId, yearId);
        queries += 2;

        Map<String, TimeSlotEntity> slotByDaySeq = new HashMap<>();
        Map<String, TimeSlotEntity> slotByDayTeachSeq = new HashMap<>();
        for (TimeSlotEntity ts : allSlots) {
            Integer dow = dowByLayoutId.get(ts.getWorkingDayLayoutId());
            if (dow == null) continue;
            slotByDaySeq.put(dow + ":" + ts.getSequenceNo(), ts);
            if (ts.getSlotType() == SlotType.TEACHING && ts.getTeachingSequenceNo() != null) {
                slotByDayTeachSeq.put(dow + ":" + ts.getTeachingSequenceNo(), ts);
            }
        }

        // 7. Teacher Availability
        if (!cmd.availabilities().isEmpty()) {
            Map<String, TeacherSlotPreferenceEntity> existingPrefByKey = new HashMap<>();
            for (TeacherSlotPreferenceEntity pr : preferenceRepository.findBySchoolIdAndAcademicYearId(schoolId, yearId)) {
                if (pr.getTimeSlotId() != null) {
                    existingPrefByKey.put(pr.getTeacherId() + ":" + pr.getTimeSlotId(), pr);
                }
            }
            queries++;
            List<TeacherSlotPreferenceEntity> savePrefs = new ArrayList<>();
            for (AvailabilityItem a : cmd.availabilities()) {
                TeacherEntity te = tchByCode.get(norm(a.teacherCode()));
                TimeSlotEntity slot = slotByDaySeq.get(a.dayOfWeek() + ":" + a.sequenceNo());
                if (te == null || slot == null) continue;
                String pk = te.getId() + ":" + slot.getId();
                PreferenceType pt = PreferenceType.valueOf(a.state());
                TeacherSlotPreferenceEntity existing = existingPrefByKey.get(pk);
                if (existing == null) {
                    savePrefs.add(new TeacherSlotPreferenceEntity(
                            schoolId, yearId, te.getId(), slot.getId(), null, pt, a.reason(), now));
                } else {
                    existing.update(pt, a.reason());
                    savePrefs.add(existing);
                }
            }
            if (!savePrefs.isEmpty()) {
                preferenceRepository.saveAll(savePrefs);
                updated += savePrefs.size();
                perUpdated.put("Teacher Availability", savePrefs.size());
                queries++;
            }
        }

        // 8. Curriculum Requirements (with BR-005 validation in memory)
        Map<String, SubjectRequirementEntity> stdReqByKey = new HashMap<>();
        Map<String, SubjectRequirementEntity> divReqByKey = new HashMap<>();
        for (SubjectRequirementEntity r : requirementRepository.findBySchoolIdAndAcademicYearId(schoolId, yearId)) {
            if (r.getScopeType() == RequirementScope.STANDARD) {
                stdReqByKey.put(r.getStandardId() + ":" + r.getSubjectId(), r);
            } else if (r.getClassSectionId() != null) {
                divReqByKey.put(r.getClassSectionId() + ":" + r.getSubjectId(), r);
            }
        }
        queries++;

        List<SubjectRequirementEntity> saveReqs = new ArrayList<>();
        int curC = 0, curU = 0;
        for (CurriculumItem c : cmd.curriculum()) {
            StandardEntity std = stdByCode.get(norm(c.standardCode()));
            SubjectEntity subj = subjByCode.get(norm(c.subjectCode()));
            if (std == null || subj == null) continue;
            boolean isOverride = c.divisionCode() != null && !c.divisionCode().isBlank();
            ClassSectionEntity div = isOverride ? divByKey.get(norm(c.standardCode()) + ":" + norm(c.divisionCode())) : null;
            List<BlockSpec> specs = new ArrayList<>();
            if (c.singlePeriods() > 0) specs.add(new BlockSpec(1, c.singlePeriods()));
            if (c.doubleBlocks() > 0) specs.add(new BlockSpec(2, c.doubleBlocks()));
            LessonBlockRules.validateAndNormalize(c.weeklyPeriods(), specs, isOverride);

            Short dMax = c.dailyMaxPeriods() == null ? null : c.dailyMaxPeriods().shortValue();
            Short minD = c.minDistinctDays() == null ? null : c.minDistinctDays().shortValue();
            String rk = isOverride ? (div.getId() + ":" + subj.getId()) : (std.getId() + ":" + subj.getId());
            SubjectRequirementEntity existing = isOverride ? divReqByKey.get(rk) : stdReqByKey.get(rk);
            if (existing == null) {
                SubjectRequirementEntity req = new SubjectRequirementEntity(
                        schoolId, yearId,
                        isOverride ? RequirementScope.CLASS_OVERRIDE : RequirementScope.STANDARD,
                        std.getId(), isOverride ? div.getId() : null, subj.getId(),
                        (short) c.weeklyPeriods(), (short) c.singlePeriods(), (short) c.doubleBlocks(),
                        dMax, minD, now);
                saveReqs.add(req);
                if (isOverride) divReqByKey.put(rk, req); else stdReqByKey.put(rk, req);
                curC++;
            } else if (cmd.updateExisting()) {
                existing.applyValues((short) c.weeklyPeriods(), (short) c.singlePeriods(), (short) c.doubleBlocks(),
                        dMax, minD, true, now);
                saveReqs.add(existing);
                curU++;
            } else {
                skipped++;
            }
        }
        if (!saveReqs.isEmpty()) {
            requirementRepository.saveAll(saveReqs);
            if (curC > 0) { created += curC; perCreated.put("Curriculum", curC); }
            if (curU > 0) { updated += curU; perUpdated.put("Curriculum", curU); }
            queries++;
        }

        // 9. Teacher Eligibilities (strict scope pair: both NULL = school-wide, both populated = exact year + standard!)
        // Always prefetch existing eligibilities whenever eligibilities OR assignments are present so commit enforces
        // the exact same strict eligibility rules as ImportValidator and TeachingAssignmentService (including zero-eligibility teachers).
        Map<UUID, List<EligibilityInput>> eligInputsByTeacher = new HashMap<>();
        if (!cmd.eligibilities().isEmpty() || !cmd.assignments().isEmpty()) {
            Set<String> existingEligKeys = new HashSet<>();
            for (TeacherSubjectEligibilityEntity el : eligibilityRepository.findBySchoolId(schoolId)) {
                existingEligKeys.add(el.getTeacherId() + ":" + el.getSubjectId() + ":" + el.getAcademicYearId() + ":" + el.getStandardId());
                eligInputsByTeacher.computeIfAbsent(el.getTeacherId(), k -> new ArrayList<>())
                        .add(new EligibilityInput(el.getTeacherId(), el.getSubjectId(), el.getAcademicYearId(), el.getStandardId()));
            }
            queries++;
            List<TeacherSubjectEligibilityEntity> newEligs = new ArrayList<>();
            Map<UUID, TeacherEntity> touchedTeachers = new HashMap<>();
            for (EligibilityItem ei : cmd.eligibilities()) {
                TeacherEntity te = tchByCode.get(norm(ei.teacherCode()));
                SubjectEntity sj = subjByCode.get(norm(ei.subjectCode()));
                if (te == null) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "UNKNOWN_TEACHER",
                            "Teacher eligibility references unknown teacher '" + ei.teacherCode() + "'.");
                }
                if (sj == null) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "UNKNOWN_SUBJECT",
                            "Teacher eligibility references unknown subject '" + ei.subjectCode() + "'.");
                }
                UUID eligYearId = null;
                UUID stdId = null;
                if (ei.standardCode() != null && !ei.standardCode().isBlank()) {
                    if (yearId == null) {
                        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ACADEMIC_YEAR_REQUIRED",
                                "Select an academic year before importing standard-specific teacher eligibility for standard '"
                                        + ei.standardCode() + "'.");
                    }
                    StandardEntity std = stdByCode.get(norm(ei.standardCode()));
                    if (std == null) {
                        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "UNKNOWN_STANDARD",
                                "Teacher eligibility references unknown standard '" + ei.standardCode() + "' for teacher '"
                                        + ei.teacherCode() + "' and subject '" + ei.subjectCode() + "'.");
                    }
                    eligYearId = yearId;
                    stdId = std.getId();
                }
                String ek = te.getId() + ":" + sj.getId() + ":" + eligYearId + ":" + stdId;
                if (existingEligKeys.add(ek)) {
                    newEligs.add(new TeacherSubjectEligibilityEntity(schoolId, te.getId(), sj.getId(), eligYearId, stdId, now));
                    eligInputsByTeacher.computeIfAbsent(te.getId(), k -> new ArrayList<>())
                            .add(new EligibilityInput(te.getId(), sj.getId(), eligYearId, stdId));
                    touchedTeachers.put(te.getId(), te);
                } else {
                    skipped++;
                }
            }
            if (!newEligs.isEmpty()) {
                eligibilityRepository.saveAllAndFlush(newEligs);
                for (TeacherEntity te : touchedTeachers.values()) {
                    te.bumpEligibilityRevision(now);
                }
                teacherRepository.saveAll(touchedTeachers.values());
                created += newEligs.size();
                perCreated.put("Teacher Eligibility", newEligs.size());
                queries++;
            }
        }

        // 10. Teaching Assignments (single batch prefetch + O(1) subject lookup + strict eligibility check + saveAll!)
        Map<UUID, SubjectEntity> subjById = new HashMap<>();
        for (SubjectEntity cand : subjByCode.values()) {
            subjById.put(cand.getId(), cand);
        }
        Map<String, TeachingAssignmentEntity> assignByKey = new HashMap<>();
        for (TeachingAssignmentEntity a : assignmentRepository.findBySchoolIdAndAcademicYearIdAndActiveTrue(schoolId, yearId)) {
            SubjectEntity sj = subjById.get(a.getSubjectId());
            String dk = divKeyById.get(a.getClassSectionId());
            if (dk != null && sj != null) assignByKey.put(dk + ":" + norm(sj.getCode()), a);
        }
        queries++;

        List<TeachingAssignmentEntity> newAssigns = new ArrayList<>();
        List<TeachingAssignmentEntity> updAssigns = new ArrayList<>();
        for (AssignmentItem ai : cmd.assignments()) {
            String dk = norm(ai.standardCode()) + ":" + norm(ai.divisionCode());
            String ak = dk + ":" + norm(ai.subjectCode());
            ClassSectionEntity div = divByKey.get(dk);
            SubjectEntity sj = subjByCode.get(norm(ai.subjectCode()));
            TeacherEntity te = tchByCode.get(norm(ai.teacherCode()));
            if (div == null || sj == null || te == null) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ASSIGNMENT_REFERENCE_INVALID",
                        "Assignment references missing class, subject, or teacher: " + ak);
            }
            List<EligibilityInput> teacherEligs = eligInputsByTeacher.getOrDefault(te.getId(), List.of());
            if (!TeachingCoverageResolver.isEligible(teacherEligs, yearId, div.getStandardId(), sj.getId())) {
                String msg = teacherEligs.isEmpty()
                        ? "Teacher '" + ai.teacherCode() + "' has no subject eligibilities configured. "
                                + "Add school-wide or standard-specific eligibility for '" + ai.subjectCode()
                                + "' before importing assignment " + ai.standardCode() + " " + ai.divisionCode() + "."
                        : "Teacher '" + ai.teacherCode() + "' is not eligible for '" + ai.subjectCode()
                                + "' in standard '" + ai.standardCode() + "'. "
                                + "Add school-wide or standard-specific eligibility or choose an eligible teacher.";
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "TEACHER_INELIGIBLE", msg);
            }
            TeachingAssignmentEntity existing = assignByKey.get(ak);
            if (existing == null) {
                TeachingAssignmentEntity ent = new TeachingAssignmentEntity(schoolId, yearId, div.getId(), sj.getId(), te.getId(), now);
                newAssigns.add(ent);
                assignByKey.put(ak, ent);
            } else if (cmd.updateExisting()) {
                if (existing.reassignTeacher(te.getId(), now)) {
                    updAssigns.add(existing);
                } else {
                    skipped++;
                }
            } else {
                skipped++;
            }
        }
        if (!newAssigns.isEmpty()) {
            for (TeachingAssignmentEntity saved : assignmentRepository.saveAll(newAssigns)) {
                // Ensure generated IDs are populated before locked lessons reference them
                String dk = divKeyById.get(saved.getClassSectionId());
                SubjectEntity sj = subjById.get(saved.getSubjectId());
                if (dk != null && sj != null) {
                    assignByKey.put(dk + ":" + norm(sj.getCode()), saved);
                }
            }
            created += newAssigns.size();
            perCreated.put("Teaching Assignments", newAssigns.size());
            queries++;
        }
        if (!updAssigns.isEmpty()) {
            assignmentRepository.saveAll(updAssigns);
            updated += updAssigns.size();
            perUpdated.put("Teaching Assignments", updAssigns.size());
            queries++;
        }

        // 11. Locked Lessons + Locked Lesson Slots (with break-crossing & contiguous validation!)
        if (!cmd.lockedLessons().isEmpty()) {
            List<LockedLessonEntity> newLocks = new ArrayList<>();
            List<LockedLessonItem> validItems = new ArrayList<>();
            for (LockedLessonItem li : cmd.lockedLessons()) {
                String ak = norm(li.standardCode()) + ":" + norm(li.divisionCode()) + ":" + norm(li.subjectCode());
                TeachingAssignmentEntity ta = assignByKey.get(ak);
                TimeSlotEntity start = slotByDayTeachSeq.get(li.dayOfWeek() + ":" + li.teachingSequenceNo());
                if (ta == null || start == null) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "LOCKED_REFERENCE_INVALID",
                            "Locked lesson row " + li.rowNumber() + " references a missing assignment or teaching slot.");
                }
                if (li.durationPeriods() == 2) {
                    TimeSlotEntity second = slotByDayTeachSeq.get(li.dayOfWeek() + ":" + (li.teachingSequenceNo() + 1));
                    if (second == null || second.getSequenceNo() != start.getSequenceNo() + 1) {
                        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "LOCKED_BREAK_CROSSING",
                                "Locked double lesson row " + li.rowNumber() + " crosses a break or exceeds the day.");
                    }
                }
                newLocks.add(new LockedLessonEntity(
                        schoolId, yearId, ta.getId(), ta.getClassSectionId(), ta.getTeacherId(),
                        start.getId(), (short) li.durationPeriods(), li.reason(), now));
                validItems.add(li);
            }
            List<LockedLessonEntity> savedLocks = lockedLessonRepository.saveAll(newLocks);
            queries++;
            List<LockedLessonSlotEntity> lockSlots = new ArrayList<>();
            for (int i = 0; i < savedLocks.size(); i++) {
                LockedLessonEntity saved = savedLocks.get(i);
                LockedLessonItem li = validItems.get(i);
                for (int off = 0; off < li.durationPeriods(); off++) {
                    TimeSlotEntity slot = slotByDayTeachSeq.get(li.dayOfWeek() + ":" + (li.teachingSequenceNo() + off));
                    lockSlots.add(new LockedLessonSlotEntity(
                            schoolId, yearId, saved.getId(), (short) off, slot.getId(),
                            saved.getClassSectionId(), saved.getTeacherId()));
                }
            }
            lockedLessonSlotRepository.saveAll(lockSlots);
            created += savedLocks.size();
            perCreated.put("Locked Lessons", savedLocks.size());
            queries++;
        }

        // Bump school scheduling_config_revision ONCE (not 517 times!)
        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);
        queries++;

        return new BulkImportOutcome(created, updated, skipped, school.getSchedulingConfigRevision(),
                perCreated, perUpdated, queries);
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
