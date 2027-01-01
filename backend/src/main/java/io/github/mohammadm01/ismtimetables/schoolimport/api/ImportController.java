package io.github.mohammadm01.ismtimetables.schoolimport.api;

import io.github.mohammadm01.ismtimetables.reporting.application.ReportService;
import io.github.mohammadm01.ismtimetables.schoolimport.application.ImportExportService;
import io.github.mohammadm01.ismtimetables.schoolimport.application.ImportExportService.ModuleCounts;
import io.github.mohammadm01.ismtimetables.schoolimport.application.ImportService;
import io.github.mohammadm01.ismtimetables.schoolimport.application.ImportService.PreviewResult;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportColumnAliases;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ConflictMode;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportBatchRecord;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportCommitResult;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportScope;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.SheetMappingProposal;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * REST endpoints for Phase F11 Excel Import & Automated School Onboarding.
 * Tenant ownership is resolved strictly from {@link AuthorizedSchool} (never client body).
 */
@RestController
@RequestMapping("/api/v1/imports")
public class ImportController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final ImportService importService;
    private final ImportExportService exportService;

    public ImportController(
            TenantPrincipalPort tenantPrincipalPort,
            ImportService importService,
            ImportExportService exportService
    ) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.importService = importService;
        this.exportService = exportService;
    }

    public record RemapImportRequest(
            ConflictMode conflictMode,
            java.util.Map<String, java.util.Map<String, String>> mappingOverrides
    ) {
    }

    public record CommitImportRequest(
            ConflictMode conflictMode,
            Long expectedConfigRevision
    ) {
    }

    public record ImportBatchSummaryDto(
            UUID id,
            UUID academicYearId,
            String fileName,
            String scope,
            String conflictMode,
            long baseConfigRevision,
            String status,
            Object summary,
            Object errors,
            Object result,
            String createdAt,
            String committedAt,
            String expiresAt
    ) {
        static ImportBatchSummaryDto from(ImportBatchRecord b) {
            return new ImportBatchSummaryDto(
                    b.id(), b.academicYearId(), b.fileName(), b.scope().name(), b.conflictMode().name(),
                    b.baseConfigRevision(), b.status().name(), b.summary(), b.errors(), b.result(),
                    b.createdAt().toString(),
                    b.committedAt() == null ? null : b.committedAt().toString(),
                    b.expiresAt().toString()
            );
        }
    }

    public record ImportPreviewResponseDto(
            ImportBatchSummaryDto batch,
            List<SheetMappingProposal> mappingProposals
    ) {
    }

    @GetMapping("/templates/blank")
    ResponseEntity<byte[]> blankTemplate() {
        return xlsxResponse(importService.generateBlankTemplate(), "ism-timetables-blank-template.xlsx");
    }

    @GetMapping("/templates/sample")
    ResponseEntity<byte[]> sampleTemplate() {
        return xlsxResponse(importService.generateSampleTemplate(), "ism-timetables-sample-school.xlsx");
    }

    @GetMapping("/templates/rooms")
    ResponseEntity<byte[]> roomsTemplate(
            @RequestParam(value = "sample", defaultValue = "false") boolean sample
    ) {
        String fname = sample ? "iSM-Rooms-Sample.xlsx" : "iSM-Rooms-Template.xlsx";
        return xlsxResponse(exportService.generateRoomsStandaloneTemplate(sample), fname);
    }

    @GetMapping("/templates/{scope}")
    ResponseEntity<byte[]> moduleTemplate(
            @PathVariable ImportScope scope,
            @RequestParam(value = "sample", defaultValue = "false") boolean sample,
            @RequestParam(value = "prefill", defaultValue = "false") boolean prefill,
            @RequestParam(value = "academicYearId", required = false) UUID academicYearId
    ) {
        byte[] bytes = importService.generateModuleTemplate(scope, sample);
        if (prefill && !sample) {
            AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
            bytes = exportService.appendSchoolReferenceSheet(auth, bytes, academicYearId);
        }
        return xlsxResponse(bytes, ImportColumnAliases.templateFileName(scope, sample));
    }

    @GetMapping("/exports/rooms")
    ResponseEntity<byte[]> exportRooms(
            @RequestParam(value = "academicYearId", required = false) UUID academicYearId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return xlsxResponse(exportService.exportRooms(auth, academicYearId), "iSM-Rooms-Export.xlsx");
    }

    @GetMapping("/exports/{scope}")
    ResponseEntity<byte[]> exportModule(
            @PathVariable ImportScope scope,
            @RequestParam(value = "academicYearId", required = false) UUID academicYearId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        String fname = ImportColumnAliases.templateFileName(scope, false).replace("-Template.xlsx", "-Export.xlsx");
        return xlsxResponse(exportService.exportModule(auth, scope, academicYearId), fname);
    }

    @GetMapping("/counts")
    ResponseEntity<ModuleCounts> counts(
            @RequestParam(value = "academicYearId", required = false) UUID academicYearId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(exportService.countRecords(auth, academicYearId));
    }

    @GetMapping
    ResponseEntity<List<ImportBatchSummaryDto>> listRecent(
            @RequestParam(required = false) UUID academicYearId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(importService.listRecent(auth, academicYearId).stream()
                .map(ImportBatchSummaryDto::from).toList());
    }

    @GetMapping("/{batchId}")
    ResponseEntity<ImportBatchSummaryDto> getBatch(@PathVariable UUID batchId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(ImportBatchSummaryDto.from(importService.getBatch(auth, batchId)));
    }

    @GetMapping("/{batchId}/errors.xlsx")
    ResponseEntity<byte[]> downloadErrors(@PathVariable UUID batchId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return xlsxResponse(importService.generateErrorWorkbook(auth, batchId), "ism-import-validation-errors.xlsx");
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<ImportPreviewResponseDto> preview(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "academicYearId", required = false) UUID academicYearId,
            @RequestParam(value = "scope", defaultValue = "FULL_SCHOOL") ImportScope scope,
            @RequestParam(value = "conflictMode", defaultValue = "CREATE_ONLY") ConflictMode conflictMode,
            @RequestParam(value = "headerRow", defaultValue = "1") int headerRow,
            @RequestParam(value = "autoGenerateCodes", defaultValue = "false") boolean autoGenerateCodes
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "FILE_READ_FAILED", "Could not read uploaded file.");
        }
        PreviewResult pr = importService.uploadAndPreview(
                auth, academicYearId, scope, conflictMode, file.getOriginalFilename(), bytes, headerRow, autoGenerateCodes
        );
        return ResponseEntity.ok(new ImportPreviewResponseDto(
                ImportBatchSummaryDto.from(pr.batch()),
                pr.mappingProposals()
        ));
    }

    @PostMapping("/{batchId}/remap")
    ResponseEntity<ImportPreviewResponseDto> remap(
            @PathVariable UUID batchId,
            @RequestBody RemapImportRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        PreviewResult pr = importService.remapBatch(
                auth,
                batchId,
                req == null ? null : req.conflictMode(),
                req == null ? java.util.Map.of() : req.mappingOverrides()
        );
        return ResponseEntity.ok(new ImportPreviewResponseDto(
                ImportBatchSummaryDto.from(pr.batch()),
                pr.mappingProposals()
        ));
    }

    @PostMapping("/{batchId}/commit")
    ResponseEntity<ImportCommitResult> commit(
            @PathVariable UUID batchId,
            @RequestBody(required = false) CommitImportRequest req,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        ImportCommitResult result = importService.commitBatch(
                auth,
                batchId,
                req == null ? null : req.conflictMode(),
                req == null ? null : req.expectedConfigRevision(),
                idempotencyKey
        );
        return ResponseEntity.ok(result);
    }

    private static ResponseEntity<byte[]> xlsxResponse(byte[] bytes, String filename) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(ReportService.XLSX_MIME));
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        headers.setCacheControl("no-store");
        return ResponseEntity.ok().headers(headers).body(bytes);
    }
}
