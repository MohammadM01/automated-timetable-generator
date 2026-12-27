package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.ReplaceTeacherEligibilitiesRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.TeacherEligibilitiesResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.TeacherEligibilityItemDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.CurriculumOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages scoped teacher subject eligibilities (qualifications, NOT teaching assignments).
 * Preserves stored qualifications across temporary teacher deactivation.
 * <p>
 * Global lock order: {@code schools} → {@code teachers}.
 */
@Service
class TeacherEligibilityService implements CurriculumOperations.TeacherEligibilities {

    private final SchoolRepository schoolRepository;
    private final AcademicYearRepository yearRepository;
    private final StandardRepository standardRepository;
    private final SubjectRepository subjectRepository;
    private final TeacherRepository teacherRepository;
    private final TeacherSubjectEligibilityRepository eligibilityRepository;
    private final AuditService auditService;
    private final EntityManager entityManager;
    private final Clock clock;

    TeacherEligibilityService(
            SchoolRepository schoolRepository,
            AcademicYearRepository yearRepository,
            StandardRepository standardRepository,
            SubjectRepository subjectRepository,
            TeacherRepository teacherRepository,
            TeacherSubjectEligibilityRepository eligibilityRepository,
            AuditService auditService,
            EntityManager entityManager,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.yearRepository = yearRepository;
        this.standardRepository = standardRepository;
        this.subjectRepository = subjectRepository;
        this.teacherRepository = teacherRepository;
        this.eligibilityRepository = eligibilityRepository;
        this.auditService = auditService;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<TeacherEligibilitiesResponse> getEligibilities(AuthorizedSchool auth, UUID teacherId) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(TeacherEligibilityService::notFound);
        TeacherEntity teacher = teacherRepository.findBySchoolIdAndId(auth.schoolId(), teacherId)
                .orElseThrow(TeacherEligibilityService::notFound);
        List<TeacherEligibilityItemDto> items = eligibilityRepository
                .findBySchoolIdAndTeacherId(auth.schoolId(), teacherId)
                .stream()
                .map(e -> new TeacherEligibilityItemDto(e.getSubjectId(), e.getAcademicYearId(), e.getStandardId()))
                .sorted(Comparator
                        .comparing((TeacherEligibilityItemDto i) -> i.subjectId().toString())
                        .thenComparing(i -> i.academicYearId() == null ? "" : i.academicYearId().toString())
                        .thenComparing(i -> i.standardId() == null ? "" : i.standardId().toString()))
                .toList();
        return new VersionedResult<>(
                new TeacherEligibilitiesResponse(
                        teacher.getId(), teacher.getEligibilityRevision(), school.getSchedulingConfigRevision(), items),
                IfMatchValidator.eligibilityEtag(teacher.getEligibilityRevision())
        );
    }

    @Override
    @Transactional
    public VersionedResult<TeacherEligibilitiesResponse> replaceEligibilities(
            AuthorizedSchool auth,
            UUID teacherId,
            String ifMatch,
            ReplaceTeacherEligibilitiesRequest request
    ) {
        // Global lock order: schools -> teachers
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(TeacherEligibilityService::notFound);
        TeacherEntity teacher = teacherRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), teacherId)
                .orElseThrow(TeacherEligibilityService::notFound);

        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.eligibilityEtag(teacher.getEligibilityRevision()));

        // Batch-load school subjects & academic years once (zero per-item N+1!)
        Map<UUID, SubjectEntity> subjectsById = new HashMap<>();
        for (SubjectEntity s : subjectRepository.findBySchoolIdOrderByNameAscIdAsc(auth.schoolId())) {
            subjectsById.put(s.getId(), s);
        }
        Map<UUID, AcademicYearEntity> yearsById = new HashMap<>();
        for (AcademicYearEntity y : yearRepository.findBySchoolIdOrderByStartDateDescLabelAsc(auth.schoolId())) {
            yearsById.put(y.getId(), y);
        }

        // Load referenced standards lazily per year (at most 1 query per referenced year)
        Map<UUID, Map<UUID, StandardEntity>> standardsByYear = new HashMap<>();

        record EligKey(UUID subjectId, UUID yearId, UUID standardId) {
        }
        Set<EligKey> desired = new HashSet<>();
        for (TeacherEligibilityItemDto item : request.eligibilities()) {
            if ((item.academicYearId() == null) != (item.standardId() == null)) {
                throw validation("eligibilities", "INVALID_SCOPE_PAIR",
                        "academicYearId and standardId must either both be provided or both be null (school-wide).");
            }
            SubjectEntity subject = subjectsById.get(item.subjectId());
            if (subject == null) {
                throw notFound();
            }
            if (!subject.isActive()) {
                throw new ApiException(HttpStatus.CONFLICT, "DEPENDENT_RESOURCE_CONFLICT",
                        "Cannot add eligibility for an inactive subject.");
            }
            if (item.academicYearId() != null) {
                AcademicYearEntity year = yearsById.get(item.academicYearId());
                if (year == null) {
                    throw notFound();
                }
                if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
                    throw new ApiException(HttpStatus.CONFLICT, "ARCHIVED_ACADEMIC_YEAR",
                            "Cannot modify teacher eligibilities scoped to an archived academic year.");
                }
                Map<UUID, StandardEntity> stdMap = standardsByYear.computeIfAbsent(year.getId(), yid -> {
                    Map<UUID, StandardEntity> m = new HashMap<>();
                    for (StandardEntity st : standardRepository.findBySchoolIdAndAcademicYearIdOrderBySortOrderAscIdAsc(
                            auth.schoolId(), yid)) {
                        m.put(st.getId(), st);
                    }
                    return m;
                });
                StandardEntity std = stdMap.get(item.standardId());
                if (std == null) {
                    throw notFound();
                }
                if (!std.isActive()) {
                    throw new ApiException(HttpStatus.CONFLICT, "DEPENDENT_RESOURCE_CONFLICT",
                            "Cannot add eligibility scoped to an inactive standard.");
                }
            }
            if (!desired.add(new EligKey(item.subjectId(), item.academicYearId(), item.standardId()))) {
                throw validation("eligibilities", "DUPLICATE_ELIGIBILITY",
                        "Duplicate eligibility entry supplied in request.");
            }
        }

        List<TeacherSubjectEligibilityEntity> existing =
                eligibilityRepository.findBySchoolIdAndTeacherId(auth.schoolId(), teacherId);
        Map<EligKey, TeacherSubjectEligibilityEntity> existingByKey = new HashMap<>();
        for (TeacherSubjectEligibilityEntity e : existing) {
            existingByKey.put(new EligKey(e.getSubjectId(), e.getAcademicYearId(), e.getStandardId()), e);
        }

        // No-op check preserves revisions and emits zero audit events!
        if (existingByKey.keySet().equals(desired)) {
            return getEligibilities(auth, teacherId);
        }

        // Guard against removing an eligibility scoped to an archived academic year
        for (Map.Entry<EligKey, TeacherSubjectEligibilityEntity> e : existingByKey.entrySet()) {
            if (!desired.contains(e.getKey()) && e.getKey().yearId() != null) {
                AcademicYearEntity y = yearsById.get(e.getKey().yearId());
                if (y != null && y.getStatus() == AcademicYearStatus.ARCHIVED) {
                    throw new ApiException(HttpStatus.CONFLICT, "ARCHIVED_ACADEMIC_YEAR",
                            "Cannot remove teacher eligibilities scoped to an archived academic year.");
                }
            }
        }

        Instant now = Instant.now(clock);
        List<TeacherSubjectEligibilityEntity> toDelete = existingByKey.entrySet().stream()
                .filter(e -> !desired.contains(e.getKey()))
                .map(Map.Entry::getValue)
                .toList();
        if (!toDelete.isEmpty()) {
            eligibilityRepository.deleteAll(toDelete);
            entityManager.flush();
        }

        final UUID targetTeacherId = teacher.getId();
        List<TeacherSubjectEligibilityEntity> toInsert = desired.stream()
                .filter(k -> !existingByKey.containsKey(k))
                .map(k -> new TeacherSubjectEligibilityEntity(
                        auth.schoolId(), targetTeacherId, k.subjectId(), k.yearId(), k.standardId(), now))
                .toList();
        if (!toInsert.isEmpty()) {
            eligibilityRepository.saveAllAndFlush(toInsert);
        }

        teacher.bumpEligibilityRevision(now);
        teacher = teacherRepository.saveAndFlush(teacher);
        school.bumpSchedulingConfigRevision(now);
        school = schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "TEACHER_ELIGIBILITIES_REPLACED",
                "teacher",
                teacher.getId(),
                AuditOutcome.SUCCESS,
                Map.of(
                        "count", desired.size(),
                        "eligibilityRevision", teacher.getEligibilityRevision(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));

        return getEligibilities(auth, teacherId);
    }

    private static ApiException validation(String field, String code, String msg) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", msg,
                List.of(new ApiException.FieldViolation(field, code, msg)));
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The requested resource was not found.");
    }
}
