package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.CreateSubjectRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.SubjectPageResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.SubjectResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.UpdateSubjectRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.CurriculumOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicStructureRules;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LessonBlockRules;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SubjectCategory;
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
 * Manages the school-scoped reusable subject catalogue with normalized uniqueness,
 * Unicode names, deterministic pagination, optimistic locking, and dependency-safe
 * soft deactivation.
 * <p>
 * Global lock order: {@code schools} → {@code subjects}.
 */
@Service
class SubjectCatalogueService implements CurriculumOperations.Subjects {

    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("name", "code", "category", "createdAt");

    private final SchoolRepository schoolRepository;
    private final SubjectRepository subjectRepository;
    private final SubjectRequirementRepository requirementRepository;
    private final AuditService auditService;
    private final Clock clock;

    SubjectCatalogueService(
            SchoolRepository schoolRepository,
            SubjectRepository subjectRepository,
            SubjectRequirementRepository requirementRepository,
            AuditService auditService,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.subjectRepository = subjectRepository;
        this.requirementRepository = requirementRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public SubjectPageResponse listSubjects(
            AuthorizedSchool auth,
            Boolean active,
            String search,
            int page,
            int size,
            String sort
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(MAX_PAGE_SIZE, Math.max(1, size));
        Sort springSort = parseSort(sort);

        Specification<SubjectEntity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("schoolId"), auth.schoolId()));
            if (active != null) {
                predicates.add(cb.equal(root.get("active"), active));
            }
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("name")), pattern),
                        cb.like(cb.lower(root.get("code")), pattern)
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        Page<SubjectEntity> result = subjectRepository.findAll(spec, PageRequest.of(safePage, safeSize, springSort));
        return new SubjectPageResponse(
                result.getContent().stream().map(SubjectCatalogueService::toResponse).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<SubjectResponse> getSubject(AuthorizedSchool auth, UUID subjectId) {
        SubjectEntity s = subjectRepository.findBySchoolIdAndId(auth.schoolId(), subjectId)
                .orElseThrow(SubjectCatalogueService::notFound);
        return toVersioned(s);
    }

    @Override
    @Transactional
    public VersionedResult<SubjectResponse> createSubject(AuthorizedSchool auth, CreateSubjectRequest request) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(SubjectCatalogueService::notFound);

        String code = normalizeCode(request.code());
        String name = normalizeName(request.name());
        String colorHex = normalizeColor(request.colorHex());

        if (subjectRepository.existsCode(auth.schoolId(), code)) {
            throw duplicate("A subject with this code already exists in your school.");
        }
        if (subjectRepository.existsName(auth.schoolId(), name)) {
            throw duplicate("A subject with this name already exists in your school.");
        }

        Instant now = Instant.now(clock);
        SubjectEntity saved;
        try {
            saved = subjectRepository.saveAndFlush(new SubjectEntity(
                    auth.schoolId(), code, name, colorHex, request.category(), now));
        } catch (DataIntegrityViolationException ex) {
            throw duplicate("A subject with this code or name already exists in your school.");
        }

        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "SUBJECT_CREATED",
                "subject",
                saved.getId(),
                AuditOutcome.SUCCESS,
                Map.of("code", saved.getCode(), "category", saved.getCategory().name())
        ));

        return toVersioned(saved);
    }

    @Override
    @Transactional
    public VersionedResult<SubjectResponse> updateSubject(
            AuthorizedSchool auth,
            UUID subjectId,
            String ifMatch,
            UpdateSubjectRequest request
    ) {
        // Global lock order: schools -> subjects
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(SubjectCatalogueService::notFound);
        SubjectEntity subject = subjectRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), subjectId)
                .orElseThrow(SubjectCatalogueService::notFound);

        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.subjectEtag(subject.getVersionLock()));

        String newName = request.name() != null ? normalizeName(request.name()) : subject.getName();
        String newColor = request.colorHex() != null ? normalizeColor(request.colorHex()) : subject.getColorHex();
        SubjectCategory newCat = request.category() != null ? request.category() : subject.getCategory();
        boolean newActive = request.active() != null ? request.active() : subject.isActive();

        boolean activeChanged = subject.isActive() != newActive;
        boolean nameChanged = !Objects.equals(subject.getName(), newName);
        boolean anyChanged = activeChanged
                || nameChanged
                || !Objects.equals(subject.getColorHex(), newColor)
                || subject.getCategory() != newCat;

        if (!anyChanged) {
            return toVersioned(subject);
        }

        if (nameChanged && subjectRepository.existsNameExcluding(auth.schoolId(), newName, subject.getId())) {
            throw duplicate("A subject with this name already exists in your school.");
        }

        // Reject deactivating a subject actively referenced by curriculum requirements!
        if (activeChanged && !newActive
                && requirementRepository.existsBySchoolIdAndSubjectIdAndActiveTrue(auth.schoolId(), subject.getId())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DEPENDENT_RESOURCE_CONFLICT",
                    "Cannot deactivate a subject referenced by active curriculum requirements. Deactivate or remove those requirements first."
            );
        }

        Instant now = Instant.now(clock);
        subject.update(newName, newColor, newCat, newActive, now);
        try {
            subject = subjectRepository.saveAndFlush(subject);
        } catch (DataIntegrityViolationException ex) {
            throw duplicate("A subject with this name already exists in your school.");
        }

        // Cosmetic rename/color/category edits do NOT bump schedulingConfigRevision; activation/deactivation DOES!
        if (activeChanged) {
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);
        }

        String action = activeChanged
                ? (newActive ? "SUBJECT_REACTIVATED" : "SUBJECT_DEACTIVATED")
                : "SUBJECT_UPDATED";
        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                action,
                "subject",
                subject.getId(),
                AuditOutcome.SUCCESS,
                Map.of("active", subject.isActive(), "category", subject.getCategory().name())
        ));

        return toVersioned(subject);
    }

    private static String normalizeCode(String raw) {
        String code = AcademicStructureRules.normalizeCode(raw);
        if (code.isEmpty() || code.length() > LessonBlockRules.MAX_SUBJECT_CODE_LENGTH) {
            throw validation("code", "INVALID_SUBJECT_CODE",
                    "Subject code must be between 1 and " + LessonBlockRules.MAX_SUBJECT_CODE_LENGTH + " characters.");
        }
        return code;
    }

    private static String normalizeName(String raw) {
        String name = AcademicStructureRules.normalizeDisplayText(raw);
        if (name.isEmpty() || name.length() > LessonBlockRules.MAX_SUBJECT_NAME_LENGTH) {
            throw validation("name", "INVALID_SUBJECT_NAME",
                    "Subject name must be between 1 and " + LessonBlockRules.MAX_SUBJECT_NAME_LENGTH + " characters.");
        }
        return name;
    }

    private static String normalizeColor(String raw) {
        try {
            return LessonBlockRules.normalizeColorHex(raw);
        } catch (IllegalArgumentException ex) {
            throw validation("colorHex", "INVALID_COLOR_HEX", ex.getMessage());
        }
    }

    private static Sort parseSort(String sortParam) {
        if (sortParam == null || sortParam.isBlank()) {
            return Sort.by(Sort.Order.asc("name"), Sort.Order.asc("id"));
        }
        String[] parts = sortParam.split(",", 2);
        String field = parts[0].trim();
        if (!ALLOWED_SORT_FIELDS.contains(field)) {
            throw validation("sort", "INVALID_SORT_FIELD",
                    "Allowed sort fields: name, code, category, createdAt.");
        }
        Sort.Direction dir = parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim())
                ? Sort.Direction.DESC : Sort.Direction.ASC;
        return Sort.by(new Sort.Order(dir, field), Sort.Order.asc("id"));
    }

    static SubjectResponse toResponse(SubjectEntity s) {
        return new SubjectResponse(
                s.getId(), s.getCode(), s.getName(), s.getColorHex(),
                s.getCategory(), s.isActive(), s.getVersionLock()
        );
    }

    private static VersionedResult<SubjectResponse> toVersioned(SubjectEntity s) {
        return new VersionedResult<>(toResponse(s), IfMatchValidator.subjectEtag(s.getVersionLock()));
    }

    private static ApiException duplicate(String msg) {
        return new ApiException(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE", msg);
    }

    private static ApiException validation(String field, String code, String msg) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", msg,
                List.of(new ApiException.FieldViolation(field, code, msg)));
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The requested resource was not found.");
    }
}
