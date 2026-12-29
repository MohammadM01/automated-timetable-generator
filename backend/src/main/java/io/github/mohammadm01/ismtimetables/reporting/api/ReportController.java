package io.github.mohammadm01.ismtimetables.reporting.api;

import io.github.mohammadm01.ismtimetables.reporting.api.ReportDtos.ReportExportRequest;
import io.github.mohammadm01.ismtimetables.reporting.api.ReportDtos.ReportSourcesResponse;
import io.github.mohammadm01.ismtimetables.reporting.application.ReportService;
import io.github.mohammadm01.ismtimetables.reporting.application.ReportService.ExportBinary;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.TimetableReportModel;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authenticated, CSRF-protected REST API for Phase F7 Excel, PDF, and Print Preview reports.
 */
@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final ReportService service;

    public ReportController(TenantPrincipalPort tenantPrincipalPort, ReportService service) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.service = service;
    }

    @GetMapping("/sources")
    public ResponseEntity<ReportSourcesResponse> listSources(@RequestParam UUID academicYearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.listSources(auth, academicYearId));
    }

    @PostMapping("/preview")
    public ResponseEntity<TimetableReportModel> preview(@Valid @RequestBody ReportExportRequest req) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.buildPreview(auth, req));
    }

    @PostMapping("/export/xlsx")
    public ResponseEntity<byte[]> exportXlsx(@Valid @RequestBody ReportExportRequest req) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return downloadResponse(service.exportXlsx(auth, req));
    }

    @PostMapping("/export/pdf")
    public ResponseEntity<byte[]> exportPdf(@Valid @RequestBody ReportExportRequest req) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return downloadResponse(service.exportPdf(auth, req));
    }

    private static ResponseEntity<byte[]> downloadResponse(ExportBinary bin) {
        ContentDisposition cd = ContentDisposition.attachment()
                .filename(bin.filename(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(bin.contentType()))
                .contentLength(bin.bytes().length)
                .body(bin.bytes());
    }
}
