package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.BulkRestoreWorkloadDefaultsApplyResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.BulkRestoreWorkloadDefaultsPreviewResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.BulkRestoreWorkloadDefaultsRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.PrincipalProfileResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.ReplaceTeacherAvailabilityRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherAvailabilityResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherWorkloadSummaryResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.UpsertPrincipalProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.UpsertWorkloadPolicyRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.WorkloadPolicyResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.TeacherOperations;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Academic-year-scoped teacher workload, availability, summary, and principal teaching profile APIs.
 */
@RestController
@RequestMapping("/api/v1/academic-years/{yearId}")
public class PrincipalAndYearTeacherController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final TeacherOperations.Workload workload;
    private final TeacherOperations.Availability availability;
    private final TeacherOperations.PrincipalProfile principalProfile;

    public PrincipalAndYearTeacherController(
            TenantPrincipalPort tenantPrincipalPort,
            TeacherOperations.Workload workload,
            TeacherOperations.Availability availability,
            TeacherOperations.PrincipalProfile principalProfile
    ) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.workload = workload;
        this.availability = availability;
        this.principalProfile = principalProfile;
    }

    @GetMapping("/teachers/{teacherId}/workload-policy")
    public ResponseEntity<WorkloadPolicyResponse> getWorkloadPolicy(
            @PathVariable UUID yearId,
            @PathVariable UUID teacherId
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<WorkloadPolicyResponse> result = workload.getWorkloadPolicy(school, yearId, teacherId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @PutMapping("/teachers/{teacherId}/workload-policy")
    public ResponseEntity<WorkloadPolicyResponse> upsertWorkloadPolicy(
            @PathVariable UUID yearId,
            @PathVariable UUID teacherId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpsertWorkloadPolicyRequest body
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<WorkloadPolicyResponse> result =
                workload.upsertWorkloadPolicy(school, yearId, teacherId, ifMatch, body);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @GetMapping("/teachers/{teacherId}/availability")
    public ResponseEntity<TeacherAvailabilityResponse> getAvailability(
            @PathVariable UUID yearId,
            @PathVariable UUID teacherId
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<TeacherAvailabilityResponse> result = availability.getAvailability(school, yearId, teacherId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @PutMapping("/teachers/{teacherId}/availability")
    public ResponseEntity<TeacherAvailabilityResponse> replaceAvailability(
            @PathVariable UUID yearId,
            @PathVariable UUID teacherId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody ReplaceTeacherAvailabilityRequest body
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<TeacherAvailabilityResponse> result =
                availability.replaceAvailability(school, yearId, teacherId, ifMatch, body);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @GetMapping("/teachers/{teacherId}/workload-summary")
    public ResponseEntity<TeacherWorkloadSummaryResponse> getWorkloadSummary(
            @PathVariable UUID yearId,
            @PathVariable UUID teacherId
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(workload.getWorkloadSummary(school, yearId, teacherId));
    }

    @PostMapping("/teachers/workload-defaults/preview")
    public ResponseEntity<BulkRestoreWorkloadDefaultsPreviewResponse> previewBulkRestoreWorkloadDefaults(
            @PathVariable UUID yearId,
            @Valid @RequestBody BulkRestoreWorkloadDefaultsRequest body
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(workload.previewBulkRestoreWorkloadDefaults(school, yearId, body));
    }

    @PostMapping("/teachers/workload-defaults/apply")
    public ResponseEntity<BulkRestoreWorkloadDefaultsApplyResponse> applyBulkRestoreWorkloadDefaults(
            @PathVariable UUID yearId,
            @Valid @RequestBody BulkRestoreWorkloadDefaultsRequest body
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(workload.applyBulkRestoreWorkloadDefaults(school, yearId, body));
    }

    @GetMapping("/principal-profile")
    public ResponseEntity<PrincipalProfileResponse> getPrincipalProfile(@PathVariable UUID yearId) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(principalProfile.getPrincipalProfile(school, yearId));
    }

    @PutMapping("/principal-profile")
    public ResponseEntity<PrincipalProfileResponse> upsertPrincipalProfile(
            @PathVariable UUID yearId,
            @Valid @RequestBody UpsertPrincipalProfileRequest body
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(principalProfile.upsertPrincipalProfile(school, yearId, body));
    }
}
