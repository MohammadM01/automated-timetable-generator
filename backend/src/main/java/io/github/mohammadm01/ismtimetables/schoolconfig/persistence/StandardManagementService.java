package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.CreateStandardRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.StandardListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.StandardResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.UpdateStandardRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicStructureOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicStructureRules;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import io.github.mohammadm01.ismtimetables.schoolconfig.persistence.ClassSectionRepository.StandardClassCounts;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages dynamic academic-year-scoped standards with deterministic ordering,
 * normalized duplicate protection, aggregated class counts (zero N+1),
 * and dependency-safe soft deactivation.
 * <p>
 * Global lock order: {@code schools} → {@code academic_years} → {@code standards}.
 */
@Service
class StandardManagementService implements AcademicStructureOperations.Standards {

    private final SchoolRepository schoolRepository;
    private final AcademicYearRepository yearRepository;
    private final StandardRepository standardRepository;
    private final ClassSectionRepository classSectionRepository;
    private final AuditService auditService;
    private final Clock clock;

    StandardManagementService(
            SchoolRepository schoolRepository,
            AcademicYearRepository yearRepository,
            StandardRepository standardRepository,
            ClassSectionRepository classSectionRepository,
            AuditService auditService,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.yearRepository = yearRepository;
        this.standardRepository = standardRepository;
        this.classSectionRepository = classSectionRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public StandardListResponse listStandards(AuthorizedSchool auth, UUID yearId, Boolean active) {
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(StandardManagementService::notFound);

        List<StandardEntity> standards = active == null
                ? standardRepository.findBySchoolIdAndAcademicYearIdOrderBySortOrderAscIdAsc(auth.schoolId(), yearId)
                : standardRepository.findBySchoolIdAndAcademicYearIdAndActiveOrderBySortOrderAscIdAsc(
                        auth.schoolId(), yearId, active);

        Map<UUID, StandardClassCounts> countsByStd = loadCounts(auth.schoolId(), yearId);
        return new StandardListResponse(standards.stream()
                .map(s -> toResponse(s, countsByStd.get(s.getId())))
                .toList());
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<StandardResponse> getStandard(AuthorizedSchool auth, UUID yearId, UUID standardId) {
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, standardId)
                .orElseThrow(StandardManagementService::notFound);
        Map<UUID, StandardClassCounts> countsByStd = loadCounts(auth.schoolId(), yearId);
        return toVersioned(standard, countsByStd.get(standard.getId()));
    }

    @Override
    @Transactional
    public VersionedResult<StandardResponse> createStandard(
            AuthorizedSchool auth,
            UUID yearId,
            CreateStandardRequest request
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(StandardManagementService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(StandardManagementService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }

        String code = normalizeCode(request.code());
        String name = normalizeName(request.name());

        if (standardRepository.existsCode(auth.schoolId(), yearId, code)) {
            throw duplicate("A standard with this code already exists in this academic year.");
        }
        if (standardRepository.existsName(auth.schoolId(), yearId, name)) {
            throw duplicate("A standard with this name already exists in this academic year.");
        }

        Instant now = Instant.now(clock);
        StandardEntity saved;
        try {
            saved = standardRepository.saveAndFlush(new StandardEntity(
                    auth.schoolId(), yearId, code, name, request.sortOrder(), now));
        } catch (DataIntegrityViolationException ex) {
            throw duplicate("A standard with this code or name already exists in this academic year.");
        }

        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "STANDARD_CREATED",
                "standard",
                saved.getId(),
                AuditOutcome.SUCCESS,
                Map.of(
                        "academicYearId", yearId.toString(),
                        "code", saved.getCode(),
                        "sortOrder", saved.getSortOrder(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));

        return toVersioned(saved, null);
    }

    @Override
    @Transactional
    public VersionedResult<StandardResponse> updateStandard(
            AuthorizedSchool auth,
            UUID yearId,
            UUID standardId,
            String ifMatch,
            UpdateStandardRequest request
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(StandardManagementService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(StandardManagementService::notFound);
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, standardId)
                .orElseThrow(StandardManagementService::notFound);

        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.standardEtag(standard.getVersionLock()));

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }

        String newName = request.name() != null ? normalizeName(request.name()) : standard.getName();
        int newOrder = request.sortOrder() != null ? request.sortOrder() : standard.getSortOrder();
        boolean newActive = request.active() != null ? request.active() : standard.isActive();

        boolean activeChanged = standard.isActive() != newActive;
        boolean nameChanged = !Objects.equals(standard.getName(), newName);
        boolean orderChanged = standard.getSortOrder() != newOrder;

        if (!activeChanged && !nameChanged && !orderChanged) {
            Map<UUID, StandardClassCounts> counts = loadCounts(auth.schoolId(), yearId);
            return toVersioned(standard, counts.get(standard.getId()));
        }

        if (nameChanged && standardRepository.existsNameExcluding(auth.schoolId(), yearId, newName, standard.getId())) {
            throw duplicate("A standard with this name already exists in this academic year.");
        }

        // Prevent deactivating a standard that still owns active class sections!
        if (activeChanged && !newActive
                && classSectionRepository.existsBySchoolIdAndAcademicYearIdAndStandardIdAndActiveTrue(
                        auth.schoolId(), yearId, standard.getId())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DEPENDENT_RESOURCE_CONFLICT",
                    "Cannot deactivate a standard that has active class sections. Deactivate its class sections first."
            );
        }

        Instant now = Instant.now(clock);
        standard.update(newName, newOrder, newActive, now);
        try {
            standard = standardRepository.saveAndFlush(standard);
        } catch (DataIntegrityViolationException ex) {
            throw duplicate("A standard with this name already exists in this academic year.");
        }

        // Cosmetic rename / reorder does NOT bump schedulingConfigRevision; activation/deactivation DOES!
        if (activeChanged) {
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);
        }

        String action = activeChanged
                ? (newActive ? "STANDARD_REACTIVATED" : "STANDARD_DEACTIVATED")
                : "STANDARD_UPDATED";
        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                action,
                "standard",
                standard.getId(),
                AuditOutcome.SUCCESS,
                Map.of(
                        "academicYearId", yearId.toString(),
                        "active", standard.isActive(),
                        "sortOrder", standard.getSortOrder(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));

        Map<UUID, StandardClassCounts> counts = loadCounts(auth.schoolId(), yearId);
        return toVersioned(standard, counts.get(standard.getId()));
    }

    private Map<UUID, StandardClassCounts> loadCounts(UUID schoolId, UUID yearId) {
        Map<UUID, StandardClassCounts> map = new HashMap<>();
        for (StandardClassCounts c : classSectionRepository.countGroupedByStandard(schoolId, yearId)) {
            map.put(c.getStandardId(), c);
        }
        return map;
    }

    private static String normalizeCode(String raw) {
        String code = AcademicStructureRules.normalizeCode(raw);
        if (code.isEmpty() || code.length() > AcademicStructureRules.MAX_STANDARD_CODE_LENGTH) {
            throw validation("code", "INVALID_STANDARD_CODE",
                    "Standard code must be between 1 and " + AcademicStructureRules.MAX_STANDARD_CODE_LENGTH + " characters.");
        }
        return code;
    }

    private static String normalizeName(String raw) {
        String name = AcademicStructureRules.normalizeDisplayText(raw);
        if (name.isEmpty() || name.length() > AcademicStructureRules.MAX_STANDARD_NAME_LENGTH) {
            throw validation("name", "INVALID_STANDARD_NAME",
                    "Standard name must be between 1 and " + AcademicStructureRules.MAX_STANDARD_NAME_LENGTH + " characters.");
        }
        return name;
    }

    static StandardResponse toResponse(StandardEntity s, StandardClassCounts counts) {
        long total = counts != null ? counts.getTotalCount() : 0L;
        long active = counts != null ? counts.getActiveCount() : 0L;
        long inactive = counts != null ? counts.getInactiveCount() : 0L;
        return new StandardResponse(
                s.getId(),
                s.getAcademicYearId(),
                s.getCode(),
                s.getName(),
                s.getSortOrder(),
                s.isActive(),
                total,
                active,
                inactive,
                s.getVersionLock()
        );
    }

    private static VersionedResult<StandardResponse> toVersioned(StandardEntity s, StandardClassCounts counts) {
        return new VersionedResult<>(toResponse(s, counts), IfMatchValidator.standardEtag(s.getVersionLock()));
    }

    private static ApiException archivedYear() {
        return new ApiException(
                HttpStatus.CONFLICT,
                "ARCHIVED_ACADEMIC_YEAR",
                "Cannot modify academic structure for an archived academic year."
        );
    }

    private static ApiException duplicate(String message) {
        return new ApiException(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE", message);
    }

    private static ApiException validation(String field, String code, String message) {
        return new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "VALIDATION_FAILED",
                message,
                List.of(new ApiException.FieldViolation(field, code, message))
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
