package io.github.mohammadm01.ismtimetables.reporting.api;

import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ColorMode;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ExportScope;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.PageSize;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableReportReadPort.ReportSourceSummary;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * Public REST request/response DTOs for Phase F7 Reporting & Export APIs.
 * Never exposes raw internal snapshot JSON.
 */
public final class ReportDtos {

    private ReportDtos() {
    }

    public record ReportExportRequest(
            UUID versionId,
            UUID jobId,
            UUID alternativeId,
            @NotNull(message = "scope is required.") ExportScope scope,
            @Size(max = 100) List<UUID> selectedIds,
            PageSize pageSize,
            ColorMode colorMode
    ) {
    }

    public record ReportSourcesResponse(
            UUID academicYearId,
            List<ReportSourceSummary> sources
    ) {
    }
}
