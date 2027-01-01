package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.ApplyAutoAssignRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.ApplyAutoAssignResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.AssignmentCoverageResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.AutoAssignPreviewResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.CreateTeachingAssignmentRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.EligibleTeacherCandidateListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeacherWorkloadDetailResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeachingAssignmentPageResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeachingAssignmentResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.UpdateTeachingAssignmentRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.TeachingAssignmentOperations;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for Phase 14 Teaching Assignments, Curriculum Coverage Reconciliation,
 * Advisory Teacher Candidates, and Teacher Workload Detail.
 */
@RestController
@RequestMapping("/api/v1/academic-years/{yearId}")
public class TeachingAssignmentController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final TeachingAssignmentOperations operations;

    public TeachingAssignmentController(
            TenantPrincipalPort tenantPrincipalPort,
            TeachingAssignmentOperations operations
    ) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.operations = operations;
    }

    @GetMapping("/teaching-assignments")
    public ResponseEntity<TeachingAssignmentPageResponse> listAssignments(
            @PathVariable UUID yearId,
            @RequestParam(required = false) UUID classSectionId,
            @RequestParam(required = false) UUID standardId,
            @RequestParam(required = false) UUID teacherId,
            @RequestParam(required = false) UUID subjectId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(operations.listAssignments(
                        auth, yearId, classSectionId, standardId, teacherId, subjectId, page, size, sort));
    }

    @GetMapping("/teaching-assignments/coverage")
    public ResponseEntity<AssignmentCoverageResponse> getCoverage(@PathVariable UUID yearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(operations.getCoverage(auth, yearId));
    }

    @GetMapping("/teaching-assignments/candidates")
    public ResponseEntity<EligibleTeacherCandidateListResponse> getCandidates(
            @PathVariable UUID yearId,
            @RequestParam UUID classSectionId,
            @RequestParam UUID subjectId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(operations.getCandidates(auth, yearId, classSectionId, subjectId));
    }

    @GetMapping("/teaching-assignments/{assignmentId}")
    public ResponseEntity<TeachingAssignmentResponse> getAssignment(
            @PathVariable UUID yearId,
            @PathVariable UUID assignmentId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<TeachingAssignmentResponse> res = operations.getAssignment(auth, yearId, assignmentId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(res.etag())
                .body(res.body());
    }

    @PostMapping("/teaching-assignments")
    public ResponseEntity<TeachingAssignmentResponse> createAssignment(
            @PathVariable UUID yearId,
            @Valid @RequestBody CreateTeachingAssignmentRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<TeachingAssignmentResponse> res = operations.createAssignment(auth, yearId, request);
        return ResponseEntity.created(URI.create(
                        "/api/v1/academic-years/" + yearId + "/teaching-assignments/" + res.body().id()))
                .cacheControl(CacheControl.noStore())
                .eTag(res.etag())
                .body(res.body());
    }

    @PatchMapping("/teaching-assignments/{assignmentId}")
    public ResponseEntity<TeachingAssignmentResponse> reassignAssignment(
            @PathVariable UUID yearId,
            @PathVariable UUID assignmentId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateTeachingAssignmentRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<TeachingAssignmentResponse> res = operations.reassignAssignment(
                auth, yearId, assignmentId, ifMatch, request);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(res.etag())
                .body(res.body());
    }

    @DeleteMapping("/teaching-assignments/{assignmentId}")
    public ResponseEntity<Void> deleteAssignment(
            @PathVariable UUID yearId,
            @PathVariable UUID assignmentId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        operations.deleteAssignment(auth, yearId, assignmentId, ifMatch);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/teachers/{teacherId}/workload-detail")
    public ResponseEntity<TeacherWorkloadDetailResponse> getTeacherWorkloadDetail(
            @PathVariable UUID yearId,
            @PathVariable UUID teacherId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(operations.getTeacherWorkloadDetail(auth, yearId, teacherId));
    }

    @PostMapping("/teaching-assignments/auto-assign/preview")
    public ResponseEntity<AutoAssignPreviewResponse> previewAutoAssign(@PathVariable UUID yearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(operations.previewAutoAssign(auth, yearId));
    }

    @PostMapping("/teaching-assignments/auto-assign/apply")
    public ResponseEntity<ApplyAutoAssignResponse> applyAutoAssign(
            @PathVariable UUID yearId,
            @Valid @RequestBody ApplyAutoAssignRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(operations.applyAutoAssign(auth, yearId, request));
    }
}
