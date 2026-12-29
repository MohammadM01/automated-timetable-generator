package io.github.mohammadm01.ismtimetables.substitution.api;

import io.github.mohammadm01.ismtimetables.reporting.application.ReportService;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import io.github.mohammadm01.ismtimetables.substitution.application.SubstitutionService;
import io.github.mohammadm01.ismtimetables.substitution.application.SubstitutionService.WorkspaceResponse;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AbsenceCategory;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AbsenceScope;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.CandidateScore;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.MonthlyWorkloadRow;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionDashboardSummary;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionPlanView;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionPolicy;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.TeacherAbsenceRecord;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST API for Phase F12 Automatic Teacher Substitution Management.
 * Tenant ownership is resolved strictly via {@link TenantPrincipalPort}.
 */
@RestController
@RequestMapping("/api/v1/substitutions")
public class SubstitutionController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final SubstitutionService service;

    public SubstitutionController(TenantPrincipalPort tenantPrincipalPort, SubstitutionService service) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.service = service;
    }

    public record CreateAbsenceRequest(
            UUID academicYearId,
            UUID teacherId,
            LocalDate startDate,
            LocalDate endDate,
            AbsenceScope scope,
            List<UUID> slotIds,
            AbsenceCategory category,
            String privateNotes
    ) {}

    public record ManualAssignRequest(
            long expectedVersion,
            UUID substituteTeacherId,
            boolean locked
    ) {}

    public record UpdatePolicyRequest(
            io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.EligibilityMode eligibilityMode,
            boolean allowPrincipalSubstitution,
            boolean respectProtectedFreePeriods,
            int maxSubstitutionsPerDay,
            int maxSubstitutionsPerWeek,
            int weightSubjectMatch,
            int weightClassFamiliarity,
            int weightRecentSubLoad,
            int weightDailyLoad,
            int weightConsecutive,
            int weightFreeTime
    ) {}

    public record ConfirmPlanRequest(long expectedVersion) {}

    @GetMapping("/workspace")
    ResponseEntity<WorkspaceResponse> workspace(
            @RequestParam UUID academicYearId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(service.getWorkspace(auth, academicYearId, date));
    }

    @GetMapping("/summary")
    ResponseEntity<SubstitutionDashboardSummary> summary(@RequestParam UUID academicYearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(service.getDashboardSummary(auth, academicYearId));
    }

    @GetMapping("/policy")
    ResponseEntity<SubstitutionPolicy> getPolicy(@RequestParam UUID academicYearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(service.getPolicy(auth, academicYearId));
    }

    @PutMapping("/policy")
    ResponseEntity<SubstitutionPolicy> updatePolicy(
            @RequestParam UUID academicYearId,
            @RequestBody UpdatePolicyRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        SubstitutionPolicy mapped = new SubstitutionPolicy(
                null, auth.schoolId(), academicYearId,
                req.eligibilityMode(), req.allowPrincipalSubstitution(), req.respectProtectedFreePeriods(),
                req.maxSubstitutionsPerDay(), req.maxSubstitutionsPerWeek(),
                req.weightSubjectMatch(), req.weightClassFamiliarity(), req.weightRecentSubLoad(),
                req.weightDailyLoad(), req.weightConsecutive(), req.weightFreeTime(), 0L
        );
        return ResponseEntity.ok(service.updatePolicy(auth, academicYearId, mapped));
    }

    @GetMapping("/absences")
    ResponseEntity<List<TeacherAbsenceRecord>> listAbsences(
            @RequestParam UUID academicYearId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(service.listAbsences(auth, academicYearId, from, to));
    }

    @PostMapping("/absences")
    ResponseEntity<TeacherAbsenceRecord> createAbsence(@RequestBody CreateAbsenceRequest req) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        TeacherAbsenceRecord created = service.recordAbsence(
                auth, req.academicYearId(), req.teacherId(), req.startDate(), req.endDate(),
                req.scope() == null ? AbsenceScope.FULL_DAY : req.scope(),
                req.slotIds(), req.category(), req.privateNotes()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/absences/{absenceId}/cancel")
    ResponseEntity<TeacherAbsenceRecord> cancelAbsence(@PathVariable UUID absenceId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(service.cancelAbsence(auth, absenceId));
    }

    @PostMapping("/suggest")
    ResponseEntity<SubstitutionPlanView> suggest(
            @RequestParam UUID academicYearId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(service.generateSuggestions(auth, academicYearId, date));
    }

    @GetMapping("/assignments/{assignmentId}/candidates")
    ResponseEntity<List<CandidateScore>> candidates(
            @PathVariable UUID assignmentId,
            @RequestParam UUID academicYearId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(service.getCandidatesForAssignment(auth, assignmentId, academicYearId, date));
    }

    @PutMapping("/plans/{planId}/assignments/{assignmentId}")
    ResponseEntity<SubstitutionPlanView> manualAssign(
            @PathVariable UUID planId,
            @PathVariable UUID assignmentId,
            @RequestBody ManualAssignRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(service.manualAssign(
                auth, planId, assignmentId, req.expectedVersion(), req.substituteTeacherId(), req.locked()));
    }

    @PostMapping("/plans/{planId}/confirm")
    ResponseEntity<SubstitutionPlanView> confirm(
            @PathVariable UUID planId,
            @RequestBody ConfirmPlanRequest req,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(service.confirmPlan(auth, planId, req.expectedVersion(), idempotencyKey));
    }

    @GetMapping("/workload")
    ResponseEntity<List<MonthlyWorkloadRow>> monthlyWorkload(
            @RequestParam int year,
            @RequestParam int month
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(service.getMonthlyWorkload(auth, year, month));
    }

    @GetMapping("/export/xlsx")
    ResponseEntity<byte[]> exportXlsx(
            @RequestParam UUID academicYearId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        try {
            byte[] bytes = service.exportDailyXlsx(auth, academicYearId, date);
            return binary(bytes, ReportService.XLSX_MIME, "substitutions-" + date + ".xlsx");
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "EXPORT_FAILED", "Failed to export Excel report.");
        }
    }

    @GetMapping("/export/pdf")
    ResponseEntity<byte[]> exportPdf(
            @RequestParam UUID academicYearId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        byte[] bytes = service.exportDailyPdf(auth, academicYearId, date);
        return binary(bytes, "application/pdf", "substitutions-" + date + ".pdf");
    }

    private static ResponseEntity<byte[]> binary(byte[] bytes, String mime, String filename) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.parseMediaType(mime));
        h.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        h.setCacheControl("no-store");
        return ResponseEntity.ok().headers(h).body(bytes);
    }
}
