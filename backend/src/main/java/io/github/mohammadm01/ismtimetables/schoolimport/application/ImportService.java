package io.github.mohammadm01.ismtimetables.schoolimport.application;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassSectionResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.CreateClassSectionRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.CreateStandardRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.StandardResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.CreateSubjectRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.LessonBlockDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.ReplaceTeacherEligibilitiesRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.SubjectResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.TeacherEligibilityItemDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.UpdateSubjectRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.UpsertSubjectRequirementRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.CreateLockedLessonRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarTimeSlotDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.ReplaceCalendarRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.WorkingDayLayoutDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.CreateTeacherRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.ReplaceTeacherAvailabilityRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherSlotPreferenceDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.UpdateTeacherRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.UpsertPrincipalProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.UpsertWorkloadPolicyRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.CreateTeachingAssignmentRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeachingAssignmentResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.UpdateTeachingAssignmentRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicCalendarOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicStructureOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.AssignmentItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.AvailabilityItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.BulkImportCommand;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.BulkImportOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.CurriculumItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.DivisionItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.EligibilityItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.LockedLessonItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.StandardItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.SubjectItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.TeacherItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.WorkloadItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.CurriculumOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchedulingConfigOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchoolConfigOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.TeacherOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.TeachingAssignmentOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EmploymentType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.PreferenceType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SlotType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SubjectCategory;
import io.github.mohammadm01.ismtimetables.schoolimport.application.ImportValidator.ExistingSnapshot;
import io.github.mohammadm01.ismtimetables.schoolimport.application.ImportValidator.ValidationResult;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportColumnAliases;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.AssignmentRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.AvailabilityRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.BatchStatus;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.CalendarSlotRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ConflictMode;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.CurriculumRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.DivisionRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.EligibilityRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportBatchRecord;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportCommitResult;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportIssue;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportPreviewSummary;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportScope;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportSheetType;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.IssueSeverity;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.LockedLessonRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ParsedImportPayload;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.RawSheetData;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.SheetMappingProposal;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.StandardRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.SubjectRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.TeacherRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.WorkloadRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportSecurityLimits;
import io.github.mohammadm01.ismtimetables.schoolimport.infrastructure.ImportBatchStore;
import io.github.mohammadm01.ismtimetables.schoolimport.infrastructure.ImportTemplateGenerator;
import io.github.mohammadm01.ismtimetables.schoolimport.infrastructure.SecureXlsxParser;
import io.github.mohammadm01.ismtimetables.schoolimport.infrastructure.SecureXlsxParser.SecureParseResult;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates Phase F11 Excel Import & Automated School Onboarding strictly through
 * existing {@code schoolconfig} public application facades — zero direct table bypass,
 * zero duplicate business rules, atomic all-or-nothing commit, tenant-scoped batch storage.
 */
@Service
public class ImportService {

    private final ImportSecurityLimits limits;
    private final SecureXlsxParser parser;
    private final ImportTemplateGenerator templateGenerator;
    private final ImportValidator validator;
    private final ImportBatchStore batchStore;
    private final SchoolConfigOperations schoolConfig;
    private final AcademicCalendarOperations calendarOps;
    private final AcademicStructureOperations.Standards standardOps;
    private final AcademicStructureOperations.ClassSections classOps;
    private final CurriculumOperations.Subjects subjectOps;
    private final CurriculumOperations.Requirements requirementOps;
    private final CurriculumOperations.TeacherEligibilities eligibilityOps;
    private final TeacherOperations.Directory teacherOps;
    private final TeacherOperations.Workload workloadOps;
    private final TeacherOperations.Availability availabilityOps;
    private final TeacherOperations.PrincipalProfile principalOps;
    private final TeachingAssignmentOperations assignmentOps;
    private final SchedulingConfigOperations.LockedLessons lockedOps;
    private final BulkSchoolConfigImportOperations bulkImportOps;
    private final AuditService auditService;
    private final Clock clock;

    public ImportService(
            ImportSecurityLimits limits,
            SecureXlsxParser parser,
            ImportTemplateGenerator templateGenerator,
            ImportValidator validator,
            ImportBatchStore batchStore,
            SchoolConfigOperations schoolConfig,
            AcademicCalendarOperations calendarOps,
            AcademicStructureOperations.Standards standardOps,
            AcademicStructureOperations.ClassSections classOps,
            CurriculumOperations.Subjects subjectOps,
            CurriculumOperations.Requirements requirementOps,
            CurriculumOperations.TeacherEligibilities eligibilityOps,
            TeacherOperations.Directory teacherOps,
            TeacherOperations.Workload workloadOps,
            TeacherOperations.Availability availabilityOps,
            TeacherOperations.PrincipalProfile principalOps,
            TeachingAssignmentOperations assignmentOps,
            SchedulingConfigOperations.LockedLessons lockedOps,
            BulkSchoolConfigImportOperations bulkImportOps,
            AuditService auditService,
            Clock clock
    ) {
        this.limits = limits;
        this.parser = parser;
        this.templateGenerator = templateGenerator;
        this.validator = validator;
        this.batchStore = batchStore;
        this.schoolConfig = schoolConfig;
        this.calendarOps = calendarOps;
        this.standardOps = standardOps;
        this.classOps = classOps;
        this.subjectOps = subjectOps;
        this.requirementOps = requirementOps;
        this.eligibilityOps = eligibilityOps;
        this.teacherOps = teacherOps;
        this.workloadOps = workloadOps;
        this.availabilityOps = availabilityOps;
        this.principalOps = principalOps;
        this.assignmentOps = assignmentOps;
        this.lockedOps = lockedOps;
        this.bulkImportOps = bulkImportOps;
        this.auditService = auditService;
        this.clock = clock;
    }

    public record PreviewResult(ImportBatchRecord batch, List<SheetMappingProposal> mappingProposals) {
    }

    public byte[] generateModuleTemplate(ImportScope scope, boolean sample) {
        try {
            return templateGenerator.generateModuleTemplate(scope, sample);
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "TEMPLATE_FAILED",
                    "Failed to generate Excel template.");
        }
    }

    public byte[] generateBlankTemplate() {
        try {
            return templateGenerator.generateTemplate(false);
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "TEMPLATE_FAILED",
                    "Failed to generate blank Excel template.");
        }
    }

    public byte[] generateSampleTemplate() {
        try {
            return templateGenerator.generateTemplate(true);
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "TEMPLATE_FAILED",
                    "Failed to generate sample Excel workbook.");
        }
    }

    public byte[] generateErrorWorkbook(AuthorizedSchool auth, UUID batchId) {
        ImportBatchRecord batch = requireBatch(auth, batchId);
        try {
            return templateGenerator.generateErrorWorkbook(batch.fileName(), batch.errors());
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "ERROR_EXPORT_FAILED",
                    "Failed to generate validation error workbook.");
        }
    }

    public List<ImportBatchRecord> listRecent(AuthorizedSchool auth, UUID academicYearId) {
        return batchStore.listRecent(auth.schoolId(), academicYearId, 20);
    }

    public ImportBatchRecord getBatch(AuthorizedSchool auth, UUID batchId) {
        return requireBatch(auth, batchId);
    }

    public PreviewResult uploadAndPreview(
            AuthorizedSchool auth,
            UUID academicYearId,
            ImportScope scope,
            ConflictMode conflictMode,
            String fileName,
            byte[] fileBytes
    ) {
        return uploadAndPreview(auth, academicYearId, scope, conflictMode, fileName, fileBytes, 1, false);
    }

    public PreviewResult uploadAndPreview(
            AuthorizedSchool auth,
            UUID academicYearId,
            ImportScope scope,
            ConflictMode conflictMode,
            String fileName,
            byte[] fileBytes,
            int headerRow,
            boolean autoGenerateCodes
    ) {
        if (ImportColumnAliases.requiresAcademicYear(scope) && academicYearId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ACADEMIC_YEAR_REQUIRED",
                    "Select an academic year before importing " + scope.name().toLowerCase(Locale.ROOT).replace('_', ' ') + ".");
        }
        if (academicYearId != null) {
            calendarOps.getAcademicYear(auth, academicYearId);
        }
        long baseRev = schoolConfig.getConfigCompleteness(auth, academicYearId).schedulingConfigRevision();
        SecureParseResult parsed = parser.parse(fileBytes, headerRow);
        Instant now = Instant.now(clock);
        UUID batchId = UUID.randomUUID();

        if (!parsed.securityIssues().isEmpty()) {
            ImportPreviewSummary sum = new ImportPreviewSummary(0, 0, 0, 0, 0, 0, parsed.securityIssues().size(), List.of());
            ImportBatchRecord rec = new ImportBatchRecord(
                    batchId, auth.schoolId(), academicYearId, auth.userId(), null,
                    safeFileName(fileName), parsed.sha256(), scope, conflictMode, baseRev,
                    BatchStatus.VALIDATION_FAILED, Map.of(), sum, parsed.securityIssues(),
                    ParsedImportPayload.empty(), null, 0L, null,
                    now.plus(Duration.ofMinutes(limits.batchTtlMinutes())), now, now
            );
            batchStore.insert(rec);
            return new PreviewResult(rec, List.of());
        }

        // Match uploaded sheets to expected sheet types (respecting module scope!)
        Map<ImportSheetType, RawSheetData> typedSheets = new EnumMap<>(ImportSheetType.class);
        Map<String, RawSheetData> rawSheetsByType = new LinkedHashMap<>();
        List<SheetMappingProposal> proposals = new ArrayList<>();
        Map<String, Map<String, String>> mappingMap = new LinkedHashMap<>();
        boolean anyAmbiguous = false;

        for (RawSheetData raw : parsed.sheets().values()) {
            ImportSheetType st = ImportColumnAliases.detectSheetType(raw.sheetName());
            if (st == null && scope != ImportScope.FULL_SCHOOL && parsed.sheets().size() == 1) {
                // Single-sheet user workbook (e.g. "Sheet1"): treat it as the explicitly requested scope!
                for (ImportSheetType cand : ImportSheetType.values()) {
                    if (cand.scope() == scope) {
                        st = cand;
                        break;
                    }
                }
            }
            if (st == null) continue;
            if (scope != ImportScope.FULL_SCHOOL && st.scope() != scope) continue;
            if (st == ImportSheetType.TEACHERS && autoGenerateCodes) {
                raw = injectGeneratedTeacherCodes(auth, raw);
            }
            typedSheets.put(st, raw);
            rawSheetsByType.put(st.name(), raw);
            SheetMappingProposal prop = ImportColumnAliases.proposeMapping(
                    st, raw.sheetName(), raw.headers(), Map.of(), sampleValues(raw));
            proposals.add(prop);
            mappingMap.put(st.name(), prop.mappedFields());
            if (prop.needsConfirmation()) anyAmbiguous = true;
        }

        if (typedSheets.isEmpty()) {
            List<ImportIssue> noSheets = List.of(new ImportIssue(
                    "Workbook", 0, "Sheets", safeFileName(fileName), IssueSeverity.ERROR,
                    "NO_RECOGNIZED_SHEETS",
                    "No matching sheets were found for import scope " + scope.name() + ".",
                    "Download the master template and keep the standard sheet names."
            ));
            ImportPreviewSummary sum = new ImportPreviewSummary(0, 0, 0, 0, 0, 0, 1, List.of());
            ImportBatchRecord rec = new ImportBatchRecord(
                    batchId, auth.schoolId(), academicYearId, auth.userId(), null,
                    safeFileName(fileName), parsed.sha256(), scope, conflictMode, baseRev,
                    BatchStatus.VALIDATION_FAILED, Map.of(), sum, noSheets,
                    ParsedImportPayload.empty(), null, 0L, null,
                    now.plus(Duration.ofMinutes(limits.batchTtlMinutes())), now, now
            );
            batchStore.insert(rec);
            return new PreviewResult(rec, List.of());
        }

        ExistingSnapshot snapshot = loadExistingSnapshot(auth, academicYearId);
        ValidationResult vr = validator.parseAndValidate(typedSheets, mappingMap, conflictMode, snapshot);
        boolean hasErrors = vr.summary().errors() > 0
                || vr.issues().stream().anyMatch(i -> i.severity() == IssueSeverity.ERROR);
        BatchStatus status = anyAmbiguous
                ? BatchStatus.NEEDS_MAPPING
                : hasErrors ? BatchStatus.VALIDATION_FAILED : BatchStatus.VALIDATED;

        ImportBatchRecord rec = new ImportBatchRecord(
                batchId, auth.schoolId(), academicYearId, auth.userId(), null,
                safeFileName(fileName), parsed.sha256(), scope, conflictMode, baseRev,
                status, mappingMap, vr.summary(), vr.issues(), vr.payload().withRawSheets(rawSheetsByType), null,
                0L, null, now.plus(Duration.ofMinutes(limits.batchTtlMinutes())), now, now
        );
        batchStore.insert(rec);
        return new PreviewResult(rec, proposals);
    }

    public PreviewResult remapBatch(
            AuthorizedSchool auth,
            UUID batchId,
            ConflictMode requestedConflictMode,
            Map<String, Map<String, String>> mappingOverrides
    ) {
        ImportBatchRecord batch = requireBatch(auth, batchId);
        if (batch.status() == BatchStatus.COMMITTED) {
            throw new ApiException(HttpStatus.CONFLICT, "IMPORT_ALREADY_COMMITTED",
                    "This import batch has already been committed.");
        }
        if (batch.expiresAt().isBefore(Instant.now(clock))) {
            throw new ApiException(HttpStatus.GONE, "IMPORT_BATCH_EXPIRED",
                    "This import preview has expired. Please upload the workbook again.");
        }
        Map<String, RawSheetData> rawSheets = batch.payload().rawSheets();
        if (rawSheets == null || rawSheets.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REMAP_DATA_UNAVAILABLE",
                    "Column remapping data is no longer available for this batch. Re-upload the workbook.");
        }

        Map<ImportSheetType, RawSheetData> typedSheets = new EnumMap<>(ImportSheetType.class);
        Map<String, Map<String, String>> nextMapping = new LinkedHashMap<>();
        List<SheetMappingProposal> proposals = new ArrayList<>();
        boolean anyAmbiguous = false;

        for (var entry : rawSheets.entrySet()) {
            ImportSheetType st = ImportSheetType.valueOf(entry.getKey());
            RawSheetData raw = entry.getValue();
            Map<String, String> mergedOverrides = new LinkedHashMap<>();
            // Preserve valid existing mappings first
            if (batch.mapping() != null && batch.mapping().containsKey(st.name())) {
                mergedOverrides.putAll(batch.mapping().get(st.name()));
            }
            if (mappingOverrides != null && mappingOverrides.containsKey(st.name())) {
                for (var ov : mappingOverrides.get(st.name()).entrySet()) {
                    mergedOverrides.put(ov.getKey(), ov.getValue() == null ? "" : ov.getValue());
                }
            }
            // Reject duplicate target mappings pointing to the exact same source header!
            Set<String> usedSourceHeaders = new HashSet<>();
            for (var kv : mergedOverrides.entrySet()) {
                String hdr = kv.getValue();
                if (hdr == null || hdr.isBlank()) continue;
                if (!raw.headers().contains(hdr)) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_SOURCE_COLUMN",
                            "Column '" + hdr + "' does not exist on sheet " + raw.sheetName() + ".");
                }
                if (!usedSourceHeaders.add(hdr)) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "DUPLICATE_COLUMN_MAPPING",
                            "Column '" + hdr + "' is mapped to multiple target fields on sheet " + raw.sheetName() + ".");
                }
            }
            SheetMappingProposal prop = ImportColumnAliases.proposeMapping(
                    st, raw.sheetName(), raw.headers(), mergedOverrides, sampleValues(raw));
            typedSheets.put(st, raw);
            proposals.add(prop);
            nextMapping.put(st.name(), prop.mappedFields());
            if (prop.needsConfirmation()) anyAmbiguous = true;
        }

        ConflictMode effectiveMode = requestedConflictMode != null ? requestedConflictMode : batch.conflictMode();
        long currentRev = schoolConfig.getConfigCompleteness(auth, batch.academicYearId()).schedulingConfigRevision();
        ExistingSnapshot snapshot = loadExistingSnapshot(auth, batch.academicYearId());
        ValidationResult vr = validator.parseAndValidate(typedSheets, nextMapping, effectiveMode, snapshot);
        boolean hasErrors = vr.summary().errors() > 0
                || vr.issues().stream().anyMatch(i -> i.severity() == IssueSeverity.ERROR);
        BatchStatus nextStatus = anyAmbiguous
                ? BatchStatus.NEEDS_MAPPING
                : hasErrors ? BatchStatus.VALIDATION_FAILED : BatchStatus.VALIDATED;
        Instant now = Instant.now(clock);
        ParsedImportPayload nextPayload = vr.payload().withRawSheets(rawSheets);

        batchStore.updateRevalidated(auth.schoolId(), batch.id(), nextStatus, effectiveMode, currentRev,
                nextMapping, vr.summary(), vr.issues(), nextPayload, now);
        ImportBatchRecord updated = requireBatch(auth, batch.id());
        return new PreviewResult(updated, proposals);
    }

    public List<SheetMappingProposal> buildProposalsForBatch(ImportBatchRecord batch) {
        Map<String, RawSheetData> rawSheets = batch.payload().rawSheets();
        if (rawSheets == null || rawSheets.isEmpty()) return List.of();
        List<SheetMappingProposal> out = new ArrayList<>();
        for (var e : rawSheets.entrySet()) {
            ImportSheetType st = ImportSheetType.valueOf(e.getKey());
            RawSheetData raw = e.getValue();
            Map<String, String> existingMap = batch.mapping() == null ? Map.of() : batch.mapping().getOrDefault(st.name(), Map.of());
            out.add(ImportColumnAliases.proposeMapping(st, raw.sheetName(), raw.headers(), existingMap, sampleValues(raw)));
        }
        return out;
    }

    @Transactional
    public ImportCommitResult commitBatch(
            AuthorizedSchool auth,
            UUID batchId,
            ConflictMode overrideConflictMode,
            Long expectedConfigRevision,
            String idempotencyKey
    ) {
        // Idempotent replay check
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<ImportBatchRecord> existing = batchStore.findByIdempotencyKey(auth.schoolId(), idempotencyKey.trim());
            if (existing.isPresent() && existing.get().status() == BatchStatus.COMMITTED && existing.get().result() != null) {
                return existing.get().result();
            }
        }

        ImportBatchRecord batch = batchStore.findByIdForUpdate(auth.schoolId(), batchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "IMPORT_BATCH_NOT_FOUND",
                        "Import batch not found."));

        if (batch.status() == BatchStatus.COMMITTED && batch.result() != null) {
            return batch.result();
        }
        if (batch.expiresAt().isBefore(Instant.now(clock))) {
            throw new ApiException(HttpStatus.GONE, "IMPORT_BATCH_EXPIRED",
                    "This import preview has expired. Please upload the workbook again.");
        }
        if (batch.status() != BatchStatus.VALIDATED) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "IMPORT_BATCH_NOT_READY",
                    "Resolve all validation errors and column mappings before confirming import.");
        }

        long currentRev = schoolConfig.getConfigCompleteness(auth, batch.academicYearId()).schedulingConfigRevision();
        long expected = expectedConfigRevision != null ? expectedConfigRevision : batch.baseConfigRevision();
        if (currentRev != expected || currentRev != batch.baseConfigRevision()) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, "PRECONDITION_FAILED",
                    "School configuration changed after preview was generated. Re-validate the workbook before committing.");
        }

        if (overrideConflictMode != null && overrideConflictMode != batch.conflictMode()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "CONFLICT_MODE_MISMATCH",
                    "Conflict mode changed after preview. Re-validate the workbook before committing.");
        }
        ConflictMode mode = batch.conflictMode();
        UUID yearId = batch.academicYearId();
        ParsedImportPayload p = batch.payload();

        int created = 0;
        int updated = 0;
        int skipped = 0;
        Map<String, Integer> perCreated = new LinkedHashMap<>();
        Map<String, Integer> perUpdated = new LinkedHashMap<>();

        // 1. Calendar (single call reusing full calendar overlap/break/btree_gist validation)
        boolean calendarChanged = false;
        boolean calendarHadExisting = false;
        if (!p.calendar().isEmpty()) {
            VersionedResult<CalendarResponse> curCal = calendarOps.getCalendar(auth, yearId);
            calendarHadExisting = curCal.body().weeklyTeachingCapacity() > 0;
            if (!calendarHadExisting || mode == ConflictMode.CREATE_AND_UPDATE) {
                Map<Integer, List<CalendarSlotRow>> byDay = new HashMap<>();
                for (CalendarSlotRow r : p.calendar()) byDay.computeIfAbsent(r.dayOfWeek(), k -> new ArrayList<>()).add(r);
                List<WorkingDayLayoutDto> days = new ArrayList<>();
                for (int dow = 1; dow <= 7; dow++) {
                    List<CalendarSlotRow> rawSlots = new ArrayList<>(byDay.getOrDefault(dow, List.of()));
                    rawSlots.sort(Comparator.comparingInt(CalendarSlotRow::sequenceNo));
                    boolean working = rawSlots.stream().anyMatch(CalendarSlotRow::workingDay);
                    List<CalendarTimeSlotDto> slots = new ArrayList<>();
                    if (working) {
                        for (CalendarSlotRow sr : rawSlots) {
                            slots.add(new CalendarTimeSlotDto(null, sr.sequenceNo(), null, null,
                                    SlotType.valueOf(sr.slotType().toUpperCase(Locale.ROOT)),
                                    sr.label(), normTime(sr.startTime()), normTime(sr.endTime())));
                        }
                    }
                    days.add(new WorkingDayLayoutDto(dow, working, null, slots));
                }
                calendarOps.replaceCalendar(auth, yearId, curCal.etag(), new ReplaceCalendarRequest(days));
                calendarChanged = true;
            }
        }

        // 2-11. Batched dependency-ordered commit inside schoolconfig (1 lock, ~20 queries, 1 revision bump!)
        boolean updateExisting = mode == ConflictMode.CREATE_AND_UPDATE || mode == ConflictMode.UPDATE_ONLY;
        boolean createMissing = mode != ConflictMode.UPDATE_ONLY;
        BulkImportCommand bulkCmd = new BulkImportCommand(
                yearId,
                updateExisting,
                createMissing,
                calendarChanged,
                calendarChanged ? p.calendar().size() : 0,
                p.standards().stream().map(r -> new StandardItem(r.code(), r.name(), r.sortOrder())).toList(),
                p.divisions().stream().map(r -> new DivisionItem(r.standardCode(), r.code(), r.name())).toList(),
                p.subjects().stream().map(r -> new SubjectItem(r.code(), r.name(), r.category(), r.colorHex())).toList(),
                p.teachers().stream().map(r -> new TeacherItem(r.teacherCode(), r.displayName(), r.employmentType(), r.principalProfile(), r.active())).toList(),
                p.workloads().stream().map(r -> new WorkloadItem(r.teacherCode(), r.teachingEnabled(), r.maxDailyPeriods(), r.maxWeeklyPeriods(), r.minFreePeriodsPerDay(), r.maxConsecutivePeriods(), r.targetWeeklyPeriods())).toList(),
                p.availabilities().stream().map(r -> new AvailabilityItem(r.teacherCode(), r.dayOfWeek(), r.sequenceNo(), r.state(), r.reason())).toList(),
                p.curriculum().stream().map(r -> new CurriculumItem(r.standardCode(), r.divisionCode(), r.subjectCode(), r.weeklyPeriods(), r.singlePeriods(), r.doubleBlocks(), r.dailyMaxPeriods(), r.minDistinctDays())).toList(),
                p.eligibilities().stream().map(r -> new EligibilityItem(r.teacherCode(), r.subjectCode(), r.standardCode())).toList(),
                p.assignments().stream().map(r -> new AssignmentItem(r.standardCode(), r.divisionCode(), r.subjectCode(), r.teacherCode())).toList(),
                p.lockedLessons().stream().map(r -> new LockedLessonItem(r.rowNumber(), r.standardCode(), r.divisionCode(), r.subjectCode(), r.teacherCode(), r.dayOfWeek(), r.teachingSequenceNo(), r.durationPeriods(), r.reason())).toList()
        );
        BulkImportOutcome outcome = bulkImportOps.applyBulkImport(auth, bulkCmd);
        skipped = outcome.skippedCount() + (!calendarChanged && !p.calendar().isEmpty() ? p.calendar().size() : 0);
        long resultingRev = outcome.resultingConfigRevision();
        Instant committedAt = Instant.now(clock);
        ImportCommitResult result = new ImportCommitResult(
                outcome.createdCount(), outcome.updatedCount(), skipped,
                resultingRev, outcome.perSheetCreated(), outcome.perSheetUpdated(), committedAt);

        String safeKey = (idempotencyKey == null || idempotencyKey.isBlank()) ? null : idempotencyKey.trim();
        batchStore.markCommitted(auth.schoolId(), batch.id(), safeKey, result, committedAt);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "IMPORT_COMMITTED",
                "IMPORT_BATCH",
                batch.id(),
                AuditOutcome.SUCCESS,
                Map.of(
                        "scope", batch.scope().name(),
                        "conflictMode", mode.name(),
                        "created", outcome.createdCount(),
                        "updated", outcome.updatedCount(),
                        "skipped", skipped,
                        "queryGroups", outcome.queryGroupsExecuted(),
                        "resultingConfigRevision", resultingRev
                )
        ));
        return result;
    }

    private ExistingSnapshot loadExistingSnapshot(AuthorizedSchool auth, UUID yearId) {
        Map<String, StandardResponse> stdByCode = new HashMap<>();
        Map<String, ClassSectionResponse> divByKey = new HashMap<>();
        Map<UUID, String> divKeyById = new HashMap<>();
        if (yearId != null) {
            for (StandardResponse s : standardOps.listStandards(auth, yearId, null).items()) {
                stdByCode.put(norm(s.code()), s);
            }
            for (ClassSectionResponse c : classOps.listClassSections(auth, yearId, null, null).items()) {
                String k = norm(c.standardCode()) + ":" + norm(c.divisionLabel());
                divByKey.put(k, c);
                divKeyById.put(c.id(), k);
            }
        }
        Map<String, SubjectResponse> subjByCode = new HashMap<>();
        int sPage = 0;
        while (true) {
            var sp = subjectOps.listSubjects(auth, null, null, sPage, 100, "code,asc");
            for (SubjectResponse s : sp.items()) subjByCode.put(norm(s.code()), s);
            sPage++;
            if (sPage >= sp.totalPages() || sp.items().isEmpty()) break;
        }
        Map<String, TeacherResponse> tchByCode = new HashMap<>();
        int tPage = 0;
        while (true) {
            var tp = teacherOps.listTeachers(auth, null, null, null, null, tPage, 100, "displayName,asc");
            for (TeacherResponse t : tp.items()) {
                if (t.teacherCode() != null) tchByCode.put(norm(t.teacherCode()), t);
            }
            tPage++;
            if (tPage >= tp.totalPages() || tp.items().isEmpty()) break;
        }
        // Single bulk query scoped strictly to school-wide + current academic year!
        var eligSnap = bulkImportOps.loadEligibilityCodesByTeacherCode(auth, yearId);
        Map<String, Set<String>> eligCodes = eligSnap.subjectCodesByTeacherCode();
        Map<String, TeachingAssignmentResponse> assignByKey = new HashMap<>();
        int existingCalDays = 0;
        if (yearId != null) {
            int aPage = 0;
            while (true) {
                var ap = assignmentOps.listAssignments(auth, yearId, null, null, null, null, aPage, 100, "createdAt,asc");
                for (TeachingAssignmentResponse a : ap.items()) {
                    String dk = divKeyById.get(a.classSectionId());
                    if (dk != null) assignByKey.put(dk + ":" + norm(a.subjectCode()), a);
                }
                aPage++;
                if (aPage >= ap.totalPages() || ap.items().isEmpty()) break;
            }
            existingCalDays = calendarOps.getCalendar(auth, yearId).body().weeklyTeachingCapacity();
        }
        return new ExistingSnapshot(stdByCode, divByKey, subjByCode, tchByCode, assignByKey, eligCodes, existingCalDays,
                yearId != null, eligSnap.scopedKeysByTeacherCode());
    }

    private RawSheetData injectGeneratedTeacherCodes(AuthorizedSchool auth, RawSheetData raw) {
        Set<String> usedCodes = new HashSet<>();
        for (TeacherResponse t : teacherOps.listTeachers(auth, null, null, null, null, 0, 500, "displayName,asc").items()) {
            if (t.teacherCode() != null && !t.teacherCode().isBlank()) {
                usedCodes.add(norm(t.teacherCode()));
            }
        }
        SheetMappingProposal prop = ImportColumnAliases.proposeMapping(
                ImportSheetType.TEACHERS, raw.sheetName(), raw.headers(), Map.of());
        String codeHeader = prop.mappedFields().get("teacherCode");
        List<String> headers = new ArrayList<>(raw.headers());
        int codeCol = codeHeader == null ? -1 : headers.indexOf(codeHeader);
        if (codeCol < 0) {
            headers.add(0, "Teacher Code");
            codeCol = 0;
        } else {
            for (var r : raw.rows()) {
                if (codeCol < r.values().size() && r.values().get(codeCol) != null && !r.values().get(codeCol).isBlank()) {
                    usedCodes.add(norm(r.values().get(codeCol)));
                }
            }
        }
        int seq = 1;
        boolean addedCol = codeHeader == null;
        List<io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.RawRow> nextRows = new ArrayList<>(raw.rows().size());
        for (var r : raw.rows()) {
            List<String> vals = new ArrayList<>(r.values());
            if (addedCol) {
                vals.add(0, "");
            }
            while (vals.size() <= codeCol) vals.add("");
            if (vals.get(codeCol) == null || vals.get(codeCol).isBlank()) {
                String candidate;
                do {
                    candidate = String.format("T%03d", seq++);
                } while (usedCodes.contains(norm(candidate)));
                usedCodes.add(norm(candidate));
                vals.set(codeCol, candidate);
            }
            nextRows.add(new io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.RawRow(r.rowNumber(), vals));
        }
        return new RawSheetData(raw.sheetName(), headers, nextRows);
    }

    private static Map<String, List<String>> sampleValues(RawSheetData raw) {
        Map<String, List<String>> samples = new LinkedHashMap<>();
        for (int c = 0; c < raw.headers().size(); c++) {
            String hdr = raw.headers().get(c);
            if (hdr == null || hdr.isBlank()) continue;
            List<String> vals = new ArrayList<>(3);
            for (var row : raw.rows()) {
                if (c >= row.values().size()) continue;
                String v = row.values().get(c);
                if (v != null && !v.isBlank() && !vals.contains(v)) {
                    vals.add(v.length() > 40 ? v.substring(0, 40) + "…" : v);
                    if (vals.size() == 3) break;
                }
            }
            samples.put(hdr, vals);
        }
        return samples;
    }

    private ImportBatchRecord requireBatch(AuthorizedSchool auth, UUID batchId) {
        return batchStore.findById(auth.schoolId(), batchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "IMPORT_BATCH_NOT_FOUND",
                        "Import batch not found."));
    }

    private static UpsertWorkloadPolicyRequest toWorkloadReq(WorkloadRow w, boolean isPrincipal) {
        if (w == null) {
            return new UpsertWorkloadPolicyRequest(true, isPrincipal ? 2 : 6, isPrincipal ? 7 : 33, null, null, 0, null, isPrincipal ? 2 : null);
        }
        int maxD = w.maxDailyPeriods() != null ? w.maxDailyPeriods() : (w.teachingEnabled() ? (isPrincipal ? 2 : 6) : 0);
        int maxW = w.maxWeeklyPeriods() != null ? w.maxWeeklyPeriods() : (w.teachingEnabled() ? (isPrincipal ? 7 : 33) : 0);
        return new UpsertWorkloadPolicyRequest(
                w.teachingEnabled(), maxD, maxW, null, w.targetWeeklyPeriods(),
                w.minFreePeriodsPerDay() != null ? w.minFreePeriodsPerDay() : 0, null,
                w.maxConsecutivePeriods() != null ? w.maxConsecutivePeriods() : (isPrincipal ? 2 : null)
        );
    }

    private static String normTime(String raw) {
        if (raw == null || raw.isBlank()) return "08:00";
        String t = raw.trim();
        if (t.length() == 4 && t.charAt(1) == ':') t = "0" + t;
        return t.length() > 5 ? t.substring(0, 5) : t;
    }

    private static String safeFileName(String raw) {
        if (raw == null || raw.isBlank()) return "import.xlsx";
        String cleaned = raw.replaceAll("[^A-Za-z0-9._-]", "_");
        return cleaned.length() > 160 ? cleaned.substring(0, 160) : cleaned;
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
