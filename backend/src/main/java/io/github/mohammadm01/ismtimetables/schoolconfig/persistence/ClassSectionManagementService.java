package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.BulkCreateDivisionsRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.BulkCreateDivisionsResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.BulkDivisionsPreviewResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.BulkPreviewItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassSectionListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassSectionResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.CreateClassSectionRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.UpdateClassSectionRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicStructureOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicStructureRules;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages class sections (divisions) and atomic bulk division generation.
 * <p>
 * Moving a class section to another standard is intentionally deferred to protect future
 * curriculum inheritance and scheduling references. Derived display labels ({@code "V G1"})
 * are computed dynamically from the parent standard name and division label (never duplicated in DB).
 * <p>
 * Global lock order: {@code schools} → {@code academic_years} → {@code standards} → {@code class_sections}.
 */
@Service
class ClassSectionManagementService implements AcademicStructureOperations.ClassSections {

    private final SchoolRepository schoolRepository;
    private final AcademicYearRepository yearRepository;
    private final StandardRepository standardRepository;
    private final ClassSectionRepository classSectionRepository;
    private final TeacherRepository teacherRepository;
    private final AuditService auditService;
    private final Clock clock;

    ClassSectionManagementService(
            SchoolRepository schoolRepository,
            AcademicYearRepository yearRepository,
            StandardRepository standardRepository,
            ClassSectionRepository classSectionRepository,
            TeacherRepository teacherRepository,
            AuditService auditService,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.yearRepository = yearRepository;
        this.standardRepository = standardRepository;
        this.classSectionRepository = classSectionRepository;
        this.teacherRepository = teacherRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public ClassSectionListResponse listClassSections(
            AuthorizedSchool auth,
            UUID yearId,
            UUID standardId,
            Boolean active
    ) {
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(ClassSectionManagementService::notFound);

        List<StandardEntity> standards =
                standardRepository.findBySchoolIdAndAcademicYearIdOrderBySortOrderAscIdAsc(auth.schoolId(), yearId);
        Map<UUID, StandardEntity> stdById = new HashMap<>();
        for (StandardEntity s : standards) {
            stdById.put(s.getId(), s);
        }

        List<ClassSectionEntity> sections;
        if (standardId != null) {
            if (!stdById.containsKey(standardId)) {
                throw notFound();
            }
            sections = classSectionRepository.findBySchoolIdAndAcademicYearIdAndStandardIdOrderBySortOrderAscIdAsc(
                    auth.schoolId(), yearId, standardId);
        } else {
            sections = classSectionRepository.findBySchoolIdAndAcademicYearIdOrderByStandardIdAscSortOrderAscIdAsc(
                    auth.schoolId(), yearId);
        }

        // Deterministic ordering: standard.sortOrder, standard.id, section.sortOrder, section.id
        List<ClassSectionResponse> items = sections.stream()
                .filter(c -> active == null || c.isActive() == active)
                .sorted(Comparator
                        .comparingInt((ClassSectionEntity c) -> stdById.get(c.getStandardId()).getSortOrder())
                        .thenComparing(ClassSectionEntity::getStandardId)
                        .thenComparingInt(ClassSectionEntity::getSortOrder)
                        .thenComparing(ClassSectionEntity::getId))
                .map(c -> toResponse(c, stdById.get(c.getStandardId())))
                .toList();

        return new ClassSectionListResponse(items);
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<ClassSectionResponse> getClassSection(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId
    ) {
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(ClassSectionManagementService::notFound);
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, section.getStandardId())
                .orElseThrow(ClassSectionManagementService::notFound);
        return toVersioned(section, standard);
    }

    @Override
    @Transactional
    public VersionedResult<ClassSectionResponse> createClassSection(
            AuthorizedSchool auth,
            UUID yearId,
            CreateClassSectionRequest request
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(ClassSectionManagementService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(ClassSectionManagementService::notFound);
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, request.standardId())
                .orElseThrow(ClassSectionManagementService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        if (!standard.isActive()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DEPENDENT_RESOURCE_CONFLICT",
                    "Cannot create a class section under an inactive standard. Reactivate the standard first."
            );
        }

        String label = normalizeDivisionLabel(request.divisionLabel());
        if (classSectionRepository.existsDivision(auth.schoolId(), yearId, standard.getId(), label)) {
            throw duplicate("A class section with this division label already exists under this standard.");
        }

        UUID teacherId = validateClassTeacher(auth.schoolId(), request.classTeacherId());
        String homeroom = blankToNull(request.homeroomLabel());
        int sortOrder = request.sortOrder() != null
                ? request.sortOrder()
                : classSectionRepository.findMaxSortOrder(auth.schoolId(), yearId, standard.getId()) + 1;

        Instant now = Instant.now(clock);
        ClassSectionEntity saved;
        try {
            saved = classSectionRepository.saveAndFlush(new ClassSectionEntity(
                    auth.schoolId(), yearId, standard.getId(), label, sortOrder,
                    request.studentCapacity() != null ? request.studentCapacity().shortValue() : null,
                    homeroom, teacherId, now
            ));
        } catch (DataIntegrityViolationException ex) {
            throw duplicate("A class section with this division label already exists under this standard.");
        }

        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "CLASS_SECTION_CREATED",
                "class_section",
                saved.getId(),
                AuditOutcome.SUCCESS,
                Map.of(
                        "academicYearId", yearId.toString(),
                        "standardId", standard.getId().toString(),
                        "divisionLabel", saved.getDivisionLabel(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));

        return toVersioned(saved, standard);
    }

    @Override
    @Transactional
    public VersionedResult<ClassSectionResponse> updateClassSection(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            String ifMatch,
            UpdateClassSectionRequest request
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(ClassSectionManagementService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(ClassSectionManagementService::notFound);
        ClassSectionEntity probe = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(ClassSectionManagementService::notFound);
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, probe.getStandardId())
                .orElseThrow(ClassSectionManagementService::notFound);
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(ClassSectionManagementService::notFound);

        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.classSectionEtag(section.getVersionLock()));

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }

        String newLabel = request.divisionLabel() != null
                ? normalizeDivisionLabel(request.divisionLabel()) : section.getDivisionLabel();
        int newOrder = request.sortOrder() != null ? request.sortOrder() : section.getSortOrder();
        Short newCapacity = Boolean.TRUE.equals(request.clearStudentCapacity())
                ? null
                : (request.studentCapacity() != null ? request.studentCapacity().shortValue() : section.getStudentCapacity());
        String newHomeroom = Boolean.TRUE.equals(request.clearHomeroomLabel())
                ? null
                : (request.homeroomLabel() != null ? blankToNull(request.homeroomLabel()) : section.getHomeroomLabel());
        UUID newTeacherId = Boolean.TRUE.equals(request.clearClassTeacher())
                ? null
                : (request.classTeacherId() != null
                        ? validateClassTeacher(auth.schoolId(), request.classTeacherId())
                        : section.getClassTeacherId());
        boolean newActive = request.active() != null ? request.active() : section.isActive();

        boolean activeChanged = section.isActive() != newActive;
        if (activeChanged && newActive && !standard.isActive()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DEPENDENT_RESOURCE_CONFLICT",
                    "Cannot reactivate a class section under an inactive standard. Reactivate the standard first."
            );
        }

        boolean labelChanged = !Objects.equals(section.getDivisionLabel(), newLabel);
        boolean anyChanged = activeChanged
                || labelChanged
                || section.getSortOrder() != newOrder
                || !Objects.equals(section.getStudentCapacity(), newCapacity)
                || !Objects.equals(section.getHomeroomLabel(), newHomeroom)
                || !Objects.equals(section.getClassTeacherId(), newTeacherId);

        if (!anyChanged) {
            return toVersioned(section, standard);
        }

        if (labelChanged && classSectionRepository.existsDivisionExcluding(
                auth.schoolId(), yearId, standard.getId(), newLabel, section.getId())) {
            throw duplicate("A class section with this division label already exists under this standard.");
        }

        Instant now = Instant.now(clock);
        section.update(newLabel, newOrder, newCapacity, newHomeroom, newTeacherId, newActive, now);
        try {
            section = classSectionRepository.saveAndFlush(section);
        } catch (DataIntegrityViolationException ex) {
            throw duplicate("A class section with this division label already exists under this standard.");
        }

        // Metadata edits do NOT bump schedulingConfigRevision; activation/deactivation DOES!
        if (activeChanged) {
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);
        }

        String action = activeChanged
                ? (newActive ? "CLASS_SECTION_REACTIVATED" : "CLASS_SECTION_DEACTIVATED")
                : "CLASS_SECTION_UPDATED";
        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                action,
                "class_section",
                section.getId(),
                AuditOutcome.SUCCESS,
                Map.of(
                        "academicYearId", yearId.toString(),
                        "standardId", standard.getId().toString(),
                        "active", section.isActive(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));

        return toVersioned(section, standard);
    }

    @Override
    @Transactional(readOnly = true)
    public BulkDivisionsPreviewResponse previewBulkDivisions(
            AuthorizedSchool auth,
            UUID yearId,
            UUID standardId,
            BulkCreateDivisionsRequest request
    ) {
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(ClassSectionManagementService::notFound);
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, standardId)
                .orElseThrow(ClassSectionManagementService::notFound);

        List<String> labels = resolveBulkLabels(request);
        List<String> lowerKeys = labels.stream().map(l -> l.toLowerCase(Locale.ROOT)).toList();
        Set<String> existingKeys = new HashSet<>(
                classSectionRepository.findExistingDivisionKeys(auth.schoolId(), yearId, standardId, lowerKeys));

        List<BulkPreviewItem> items = labels.stream()
                .map(label -> new BulkPreviewItem(
                        label,
                        AcademicStructureRules.formatClassDisplayLabel(standard.getName(), label),
                        existingKeys.contains(label.toLowerCase(Locale.ROOT))
                ))
                .toList();

        boolean hasConflicts = !existingKeys.isEmpty();
        return new BulkDivisionsPreviewResponse(standard.getId(), standard.getName(), items.size(), hasConflicts, items);
    }

    @Override
    @Transactional
    public BulkCreateDivisionsResponse bulkCreateDivisions(
            AuthorizedSchool auth,
            UUID yearId,
            UUID standardId,
            BulkCreateDivisionsRequest request
    ) {
        // Global lock order: schools -> academic_years -> standards
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(ClassSectionManagementService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(ClassSectionManagementService::notFound);
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, standardId)
                .orElseThrow(ClassSectionManagementService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        if (!standard.isActive()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DEPENDENT_RESOURCE_CONFLICT",
                    "Cannot create class sections under an inactive standard. Reactivate the standard first."
            );
        }

        List<String> labels = resolveBulkLabels(request);
        List<String> lowerKeys = labels.stream().map(l -> l.toLowerCase(Locale.ROOT)).toList();
        List<String> existingKeys =
                classSectionRepository.findExistingDivisionKeys(auth.schoolId(), yearId, standardId, lowerKeys);
        if (!existingKeys.isEmpty()) {
            throw duplicate("One or more division labels already exist under this standard: "
                    + String.join(", ", existingKeys));
        }

        int nextOrder = classSectionRepository.findMaxSortOrder(auth.schoolId(), yearId, standardId) + 1;
        Instant now = Instant.now(clock);
        List<ClassSectionEntity> toSave = new ArrayList<>(labels.size());
        for (int i = 0; i < labels.size(); i++) {
            toSave.add(new ClassSectionEntity(
                    auth.schoolId(), yearId, standardId, labels.get(i), nextOrder + i,
                    null, null, null, now
            ));
        }

        List<ClassSectionEntity> saved;
        try {
            saved = classSectionRepository.saveAllAndFlush(toSave);
        } catch (DataIntegrityViolationException ex) {
            throw duplicate("One or more division labels already exist under this standard.");
        }

        // Single revision bump for the entire atomic bulk operation!
        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "CLASS_SECTIONS_BULK_CREATED",
                "standard",
                standard.getId(),
                AuditOutcome.SUCCESS,
                Map.of(
                        "academicYearId", yearId.toString(),
                        "createdCount", saved.size(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));

        return new BulkCreateDivisionsResponse(
                standard.getId(),
                standard.getName(),
                saved.size(),
                school.getSchedulingConfigRevision(),
                saved.stream().map(c -> toResponse(c, standard)).toList()
        );
    }

    private static List<String> resolveBulkLabels(BulkCreateDivisionsRequest request) {
        boolean hasPattern = request.prefix() != null || request.startNumber() != null || request.count() != null;
        boolean hasLabels = request.labels() != null;
        if (hasPattern == hasLabels) {
            throw validation("bulk", "INVALID_BULK_MODE",
                    "Specify either numbered generation (prefix, startNumber, count) OR explicit labels, not both or neither.");
        }
        try {
            if (hasPattern) {
                if (request.prefix() == null || request.startNumber() == null || request.count() == null) {
                    throw validation("bulk", "INCOMPLETE_PATTERN",
                            "prefix, startNumber, and count are all required for numbered generation.");
                }
                return AcademicStructureRules.generateNumberedLabels(
                        request.prefix(), request.startNumber(), request.count());
            }
            return AcademicStructureRules.validateExplicitLabels(request.labels());
        } catch (IllegalArgumentException ex) {
            throw validation("bulk", "INVALID_BULK_INPUT", ex.getMessage());
        }
    }

    private UUID validateClassTeacher(UUID schoolId, UUID teacherId) {
        if (teacherId == null) {
            return null;
        }
        TeacherEntity teacher = teacherRepository.findBySchoolIdAndId(schoolId, teacherId)
                .orElseThrow(ClassSectionManagementService::notFound);
        if (!teacher.isActive()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DEPENDENT_RESOURCE_CONFLICT",
                    "Cannot assign an inactive teacher as class teacher."
            );
        }
        return teacher.getId();
    }

    private static String normalizeDivisionLabel(String raw) {
        String label = AcademicStructureRules.normalizeDisplayText(raw);
        if (label.isEmpty() || label.length() > AcademicStructureRules.MAX_DIVISION_LABEL_LENGTH) {
            throw validation("divisionLabel", "INVALID_DIVISION_LABEL",
                    "divisionLabel must be between 1 and " + AcademicStructureRules.MAX_DIVISION_LABEL_LENGTH + " characters.");
        }
        return label;
    }

    private static String blankToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = AcademicStructureRules.normalizeDisplayText(s);
        return t.isEmpty() ? null : t;
    }

    static ClassSectionResponse toResponse(ClassSectionEntity c, StandardEntity s) {
        return new ClassSectionResponse(
                c.getId(),
                c.getAcademicYearId(),
                c.getStandardId(),
                s.getCode(),
                s.getName(),
                c.getDivisionLabel(),
                AcademicStructureRules.formatClassDisplayLabel(s.getName(), c.getDivisionLabel()),
                c.getSortOrder(),
                c.getStudentCapacity() != null ? c.getStudentCapacity().intValue() : null,
                c.getHomeroomLabel(),
                c.getClassTeacherId(),
                c.isActive(),
                c.getAvailabilityRevision(),
                c.getVersionLock()
        );
    }

    private static VersionedResult<ClassSectionResponse> toVersioned(ClassSectionEntity c, StandardEntity s) {
        return new VersionedResult<>(toResponse(c, s), IfMatchValidator.classSectionEtag(c.getVersionLock()));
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
