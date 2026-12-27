package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.CreateTeacherRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherPageResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.UpdateTeacherRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.TeacherOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EmploymentType;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import jakarta.persistence.criteria.Predicate;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages teacher directory CRUD, allowlisted pagination/search, Unicode names,
 * normalized per-school teacher codes, and soft deactivation/reactivation.
 */
@Service
class TeacherManagementService implements TeacherOperations.Directory {

    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("displayName", "teacherCode", "createdAt", "employmentType");

    private final SchoolRepository schoolRepository;
    private final TeacherRepository teacherRepository;
    private final AuditService auditService;
    private final Clock clock;

    TeacherManagementService(
            SchoolRepository schoolRepository,
            TeacherRepository teacherRepository,
            AuditService auditService,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.teacherRepository = teacherRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public TeacherPageResponse listTeachers(
            AuthorizedSchool auth,
            String search,
            Boolean active,
            EmploymentType employmentType,
            Boolean principalProfile,
            int page,
            int size,
            String sort
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(MAX_PAGE_SIZE, Math.max(1, size));
        Sort springSort = parseAllowlistedSort(sort);

        Specification<TeacherEntity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("schoolId"), auth.schoolId()));
            if (active != null) {
                predicates.add(cb.equal(root.get("active"), active));
            }
            if (employmentType != null) {
                predicates.add(cb.equal(root.get("employmentType"), employmentType));
            }
            if (principalProfile != null) {
                predicates.add(cb.equal(root.get("principalProfile"), principalProfile));
            }
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("displayName")), pattern),
                        cb.like(cb.lower(cb.coalesce(root.get("teacherCode"), "")), pattern)
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        Page<TeacherEntity> result = teacherRepository.findAll(spec, PageRequest.of(safePage, safeSize, springSort));
        return new TeacherPageResponse(
                result.getContent().stream().map(TeacherManagementService::toResponse).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Override
    @Transactional
    public VersionedResult<TeacherResponse> createTeacher(AuthorizedSchool auth, CreateTeacherRequest request) {
        String displayName = normalizeName(request.displayName());
        String code = normalizeCode(request.teacherCode());

        if (code != null && teacherRepository.existsCode(auth.schoolId(), code)) {
            throw duplicateCode();
        }

        Instant now = Instant.now(clock);
        TeacherEntity teacher;
        try {
            // Ordinary teacher creation NEVER sets userId or principalProfile=true (no privilege escalation!).
            teacher = teacherRepository.saveAndFlush(new TeacherEntity(
                    auth.schoolId(), null, code, displayName, request.employmentType(), false, now));
        } catch (DataIntegrityViolationException ex) {
            throw duplicateCode();
        }

        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(TeacherManagementService::notFound);
        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "TEACHER_CREATED",
                "teacher",
                teacher.getId(),
                AuditOutcome.SUCCESS,
                Map.of("employmentType", teacher.getEmploymentType().name(), "hasCode", code != null)
        ));

        return toVersioned(teacher);
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<TeacherResponse> getTeacher(AuthorizedSchool auth, UUID teacherId) {
        TeacherEntity teacher = teacherRepository.findBySchoolIdAndId(auth.schoolId(), teacherId)
                .orElseThrow(TeacherManagementService::notFound);
        return toVersioned(teacher);
    }

    @Override
    @Transactional
    public VersionedResult<TeacherResponse> updateTeacher(
            AuthorizedSchool auth,
            UUID teacherId,
            String ifMatch,
            UpdateTeacherRequest request
    ) {
        // Global lock order: schools -> teachers
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(TeacherManagementService::notFound);
        TeacherEntity teacher = teacherRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), teacherId)
                .orElseThrow(TeacherManagementService::notFound);

        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.teacherEtag(teacher.getVersionLock()));

        String newName = request.displayName() != null ? normalizeName(request.displayName()) : teacher.getDisplayName();
        String newCode = request.teacherCode() != null ? normalizeCode(request.teacherCode()) : teacher.getTeacherCode();
        EmploymentType newType = request.employmentType() != null ? request.employmentType() : teacher.getEmploymentType();
        boolean newActive = request.active() != null ? request.active() : teacher.isActive();

        if (newCode != null && !newCode.equalsIgnoreCase(teacher.getTeacherCode())
                && teacherRepository.existsCodeExcluding(auth.schoolId(), newCode, teacher.getId())) {
            throw duplicateCode();
        }

        boolean activeChanged = teacher.isActive() != newActive;
        boolean anyChanged = activeChanged
                || !Objects.equals(teacher.getDisplayName(), newName)
                || !Objects.equals(teacher.getTeacherCode(), newCode)
                || teacher.getEmploymentType() != newType;

        if (!anyChanged) {
            return toVersioned(teacher);
        }

        Instant now = Instant.now(clock);
        teacher.updateProfile(newCode, newName, newType, newActive, now);
        try {
            teacher = teacherRepository.saveAndFlush(teacher);
        } catch (DataIntegrityViolationException ex) {
            throw duplicateCode();
        }

        // Cosmetic displayName/code edit does NOT bump schedulingConfigRevision; activation/deactivation DOES!
        if (activeChanged) {
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);
        }

        String action = activeChanged
                ? (newActive ? "TEACHER_REACTIVATED" : "TEACHER_DEACTIVATED")
                : "TEACHER_UPDATED";
        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                action,
                "teacher",
                teacher.getId(),
                AuditOutcome.SUCCESS,
                Map.of("active", teacher.isActive(), "employmentType", teacher.getEmploymentType().name())
        ));

        return toVersioned(teacher);
    }

    static String normalizeName(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "VALIDATION_FAILED",
                    "displayName must not be blank.",
                    List.of(new ApiException.FieldViolation("displayName", "BLANK_NAME", "displayName must not be blank."))
            );
        }
        return raw.trim();
    }

    static String normalizeCode(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed.toUpperCase(Locale.ROOT);
    }

    private static Sort parseAllowlistedSort(String sortParam) {
        if (sortParam == null || sortParam.isBlank()) {
            return Sort.by(Sort.Order.asc("displayName"), Sort.Order.asc("id"));
        }
        String[] parts = sortParam.split(",", 2);
        String field = parts[0].trim();
        if (!ALLOWED_SORT_FIELDS.contains(field)) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "VALIDATION_FAILED",
                    "Unsupported sort field.",
                    List.of(new ApiException.FieldViolation("sort", "INVALID_SORT_FIELD",
                            "Allowed sort fields: displayName, teacherCode, createdAt, employmentType."))
            );
        }
        Sort.Direction dir = parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim())
                ? Sort.Direction.DESC : Sort.Direction.ASC;
        return Sort.by(new Sort.Order(dir, field), Sort.Order.asc("id"));
    }

    static TeacherResponse toResponse(TeacherEntity t) {
        return new TeacherResponse(
                t.getId(),
                t.getTeacherCode(),
                t.getDisplayName(),
                t.getEmploymentType(),
                t.isPrincipalProfile(),
                t.isActive(),
                t.getAvailabilityRevision(),
                t.getVersionLock()
        );
    }

    private static VersionedResult<TeacherResponse> toVersioned(TeacherEntity t) {
        return new VersionedResult<>(toResponse(t), IfMatchValidator.teacherEtag(t.getVersionLock()));
    }

    private static ApiException duplicateCode() {
        return new ApiException(
                HttpStatus.CONFLICT,
                "DUPLICATE_RESOURCE",
                "A teacher with this code already exists in your school."
        );
    }

    private static ApiException notFound() {
        return new ApiException(
                HttpStatus.NOT_FOUND,
                "RESOURCE_NOT_FOUND",
                "The requested resource was not found."
        );
    }
}
