package io.github.mohammadm01.ismtimetables.reporting.application;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.reporting.api.ReportDtos.ReportExportRequest;
import io.github.mohammadm01.ismtimetables.reporting.api.ReportDtos.ReportSourcesResponse;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ColorMode;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ExportScope;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.PageSize;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.TimetableReportModel;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportSanitizers;
import io.github.mohammadm01.ismtimetables.reporting.domain.TimetableReportBuilder;
import io.github.mohammadm01.ismtimetables.reporting.infrastructure.ExcelReportRenderer;
import io.github.mohammadm01.ismtimetables.reporting.infrastructure.PdfReportRenderer;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableReportReadPort;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableReportReadPort.ReportSourceData;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Orchestrates Phase F7 reporting with strict tenant authorization, snapshot entity
 * validation, bounded concurrency ({@link Semaphore}), safe filenames, zero persistent
 * temporary export files, and audit logging.
 */
@Service
public class ReportService {

    private static final Logger log = LoggerFactory.getLogger(ReportService.class);
    public static final String XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    public static final String PDF_MIME = "application/pdf";

    private final TimetableReportReadPort readPort;
    private final ExcelReportRenderer excelRenderer;
    private final PdfReportRenderer pdfRenderer;
    private final AuditService auditService;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final TransactionTemplate txTemplate;
    private final Semaphore exportPermits;

    public ReportService(
            TimetableReportReadPort readPort,
            ExcelReportRenderer excelRenderer,
            PdfReportRenderer pdfRenderer,
            AuditService auditService,
            ObjectMapper mapper,
            Clock clock,
            PlatformTransactionManager txManager,
            @Value("${ism.reporting.max-concurrent-exports:4}") int maxConcurrentExports
    ) {
        this.readPort = readPort;
        this.excelRenderer = excelRenderer;
        this.pdfRenderer = pdfRenderer;
        this.auditService = auditService;
        this.mapper = mapper;
        this.clock = clock;
        this.txTemplate = new TransactionTemplate(txManager);
        this.exportPermits = new Semaphore(Math.max(1, maxConcurrentExports), true);
    }

    public record ExportBinary(byte[] bytes, String filename, String contentType) {
    }

    public ReportSourcesResponse listSources(AuthorizedSchool auth, UUID academicYearId) {
        return new ReportSourcesResponse(
                academicYearId,
                readPort.listSourcesForSchoolYear(auth.schoolId(), academicYearId)
        );
    }

    public TimetableReportModel buildPreview(AuthorizedSchool auth, ReportExportRequest req) {
        TimetableReportModel model = buildAuthorizedModel(auth, req);
        return model;
    }

    public ExportBinary exportXlsx(AuthorizedSchool auth, ReportExportRequest req) {
        return withPermit(() -> {
            TimetableReportModel model = buildAuthorizedModel(auth, req);
            Set<UUID> selected = validateSelectedIds(model, req.scope(), req.selectedIds());
            ColorMode colorMode = req.colorMode() == null ? ColorMode.COLOR : req.colorMode();
            try {
                byte[] bytes = excelRenderer.render(model, req.scope(), colorMode, selected, true);
                String name = buildFilename(model, req.scope(), "xlsx");
                auditExport(auth, model, "XLSX", req.scope(), bytes.length);
                return new ExportBinary(bytes, name, XLSX_MIME);
            } catch (IOException ex) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "EXPORT_FAILED",
                        "Failed to generate the requested Excel workbook.");
            }
        });
    }

    public ExportBinary exportPdf(AuthorizedSchool auth, ReportExportRequest req) {
        return withPermit(() -> {
            TimetableReportModel model = buildAuthorizedModel(auth, req);
            Set<UUID> selected = validateSelectedIds(model, req.scope(), req.selectedIds());
            PageSize pageSize = req.pageSize() == null ? PageSize.A4 : req.pageSize();
            ColorMode colorMode = req.colorMode() == null ? ColorMode.COLOR : req.colorMode();
            try {
                byte[] bytes = pdfRenderer.render(model, req.scope(), pageSize, colorMode, selected);
                String name = buildFilename(model, req.scope(), "pdf");
                auditExport(auth, model, "PDF", req.scope(), bytes.length);
                return new ExportBinary(bytes, name, PDF_MIME);
            } catch (IOException ex) {
                log.error("PDF export failed: {}", ex.getMessage(), ex);
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "EXPORT_FAILED",
                        "Failed to generate the requested PDF document.");
            }
        });
    }

    private TimetableReportModel buildAuthorizedModel(AuthorizedSchool auth, ReportExportRequest req) {
        ReportSourceData source;
        if (req.versionId() != null) {
            source = readPort.loadVersionForSchool(auth.schoolId(), req.versionId())
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "TIMETABLE_NOT_FOUND",
                            "Timetable version was not found."));
        } else if (req.jobId() != null && req.alternativeId() != null) {
            source = readPort.loadAlternativeForSchool(auth.schoolId(), req.jobId(), req.alternativeId())
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ALTERNATIVE_NOT_FOUND",
                            "Generated timetable alternative was not found."));
        } else {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REPORT_SOURCE",
                    "Specify either versionId or both jobId and alternativeId.");
        }
        if (source.displayMetadataJson() == null || source.displayMetadataJson().isBlank()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "HISTORICAL_METADATA_MISSING",
                    "This legacy timetable does not contain frozen historical display metadata for reporting.");
        }
        SchedulingDisplayMetadata meta = mapper.readValue(source.displayMetadataJson(), SchedulingDisplayMetadata.class);
        return TimetableReportBuilder.build(source, meta, Instant.now(clock));
    }

    private Set<UUID> validateSelectedIds(TimetableReportModel model, ExportScope scope, List<UUID> rawIds) {
        if (rawIds == null || rawIds.isEmpty()) {
            if (scope == ExportScope.CLASS_SINGLE || scope == ExportScope.STANDARD
                    || scope == ExportScope.TEACHER_SINGLE || scope == ExportScope.TEACHERS_MULTIPLE) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "SELECTION_REQUIRED",
                        "Select at least one entity for export scope " + scope.name() + ".");
            }
            return Set.of();
        }
        Set<UUID> selected = new HashSet<>(rawIds);
        Set<UUID> validIds = switch (scope) {
            case CLASS_SINGLE -> model.classes().stream().map(c -> c.classSectionId()).collect(Collectors.toSet());
            case STANDARD -> model.classes().stream().map(c -> c.standardId()).collect(Collectors.toSet());
            case TEACHER_SINGLE, TEACHERS_MULTIPLE -> model.teachers().stream().map(t -> t.teacherId()).collect(Collectors.toSet());
            default -> null;
        };
        if (validIds != null) {
            for (UUID id : selected) {
                if (!validIds.contains(id)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ENTITY_SELECTION",
                            "One or more selected entities do not belong to this immutable timetable snapshot.");
                }
            }
        }
        return selected;
    }

    private static String buildFilename(TimetableReportModel m, ExportScope scope, String ext) {
        String ver = m.header().versionNumber() != null ? "v" + m.header().versionNumber() : "alt";
        String raw = m.header().schoolName() + "-" + m.header().academicYearLabel() + "-"
                + m.header().status().toLowerCase(Locale.ROOT) + "-" + ver + "-"
                + scope.name().toLowerCase(Locale.ROOT).replace('_', '-');
        return ReportSanitizers.safeDownloadFilename(raw, ext);
    }

    private void auditExport(AuthorizedSchool auth, TimetableReportModel m, String format, ExportScope scope, int sizeBytes) {
        UUID entityId = m.header().versionId() != null ? m.header().versionId() : m.header().alternativeId();
        txTemplate.executeWithoutResult(status -> auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(), "REPORT_EXPORTED_" + format,
                "TIMETABLE_REPORT", entityId, AuditOutcome.SUCCESS,
                Map.of("scope", scope.name(), "status", m.header().status(), "bytes", sizeBytes)
        )));
    }

    private <T> T withPermit(java.util.function.Supplier<T> work) {
        boolean acquired = false;
        try {
            acquired = exportPermits.tryAcquire(2, TimeUnit.SECONDS);
            if (!acquired) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "EXPORT_BUSY",
                        "Report export capacity is temporarily busy. Please retry shortly.");
            }
            return work.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "EXPORT_INTERRUPTED",
                    "Report export was interrupted.");
        } finally {
            if (acquired) exportPermits.release();
        }
    }
}
