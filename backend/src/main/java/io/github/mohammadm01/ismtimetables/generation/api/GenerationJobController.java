package io.github.mohammadm01.ismtimetables.generation.api;

import io.github.mohammadm01.ismtimetables.generation.api.GenerationJobDtos.AlternativePlacementsResponse;
import io.github.mohammadm01.ismtimetables.generation.api.GenerationJobDtos.GenerationAlternativeListResponse;
import io.github.mohammadm01.ismtimetables.generation.api.GenerationJobDtos.GenerationJobPageResponse;
import io.github.mohammadm01.ismtimetables.generation.api.GenerationJobDtos.GenerationJobResponse;
import io.github.mohammadm01.ismtimetables.generation.api.GenerationJobDtos.SubmitGenerationJobRequest;
import io.github.mohammadm01.ismtimetables.generation.application.GenerationJobService;
import io.github.mohammadm01.ismtimetables.generation.domain.GenerationJobStatus;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authenticated, CSRF-protected REST API for asynchronous timetable generation jobs.
 * Always derives tenant ownership strictly from {@link TenantPrincipalPort}.
 */
@RestController
@RequestMapping("/api/v1/generation-jobs")
public class GenerationJobController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final GenerationJobService service;

    public GenerationJobController(TenantPrincipalPort tenantPrincipalPort, GenerationJobService service) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<GenerationJobResponse> submitJob(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody SubmitGenerationJobRequest body
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        GenerationJobResponse job = service.submitJob(auth, idempotencyKey, body);
        return ResponseEntity.accepted()
                .location(URI.create("/api/v1/generation-jobs/" + job.jobId()))
                .header("Retry-After", "2")
                .cacheControl(CacheControl.noStore())
                .body(job);
    }

    @GetMapping
    public ResponseEntity<GenerationJobPageResponse> listJobs(
            @RequestParam(required = false) UUID academicYearId,
            @RequestParam(required = false) GenerationJobStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.listJobs(auth, academicYearId, status, page, size));
    }

    @GetMapping("/{jobId}")
    public ResponseEntity<GenerationJobResponse> getJob(@PathVariable UUID jobId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.getJob(auth, jobId));
    }

    @PostMapping("/{jobId}/execute")
    public ResponseEntity<GenerationJobResponse> executeJob(@PathVariable UUID jobId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        GenerationJobResponse job = service.executeJob(auth, jobId);
        if (job.status().isTerminal()) {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(job);
        }
        return ResponseEntity.accepted()
                .header("Retry-After", "3")
                .cacheControl(CacheControl.noStore())
                .body(job);
    }

    @PostMapping("/{jobId}/cancellation")
    public ResponseEntity<GenerationJobResponse> cancelJob(@PathVariable UUID jobId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.accepted()
                .cacheControl(CacheControl.noStore())
                .body(service.cancelJob(auth, jobId));
    }

    @GetMapping({"/{jobId}/alternatives", "/{jobId}/candidates"})
    public ResponseEntity<GenerationAlternativeListResponse> listAlternatives(@PathVariable UUID jobId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.listAlternatives(auth, jobId));
    }

    @GetMapping("/{jobId}/alternatives/{alternativeId}/placements")
    public ResponseEntity<AlternativePlacementsResponse> getAlternativePlacements(
            @PathVariable UUID jobId,
            @PathVariable UUID alternativeId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.getAlternativePlacements(auth, jobId, alternativeId));
    }

    @GetMapping("/{jobId}/metadata")
    public ResponseEntity<SchedulingDisplayMetadata> getJobMetadata(@PathVariable UUID jobId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.getJobDisplayMetadata(auth, jobId));
    }
}
