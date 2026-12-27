package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.BulkCreateDivisionsRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.BulkCreateDivisionsResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.BulkDivisionsPreviewResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassCapacityResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassSectionListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassSectionResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassUnavailabilityResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.CreateClassSectionRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.CreateStandardRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ReplaceClassUnavailabilityRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.StandardListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.StandardResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.UpdateClassSectionRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.UpdateStandardRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicStructureOperations;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for Phase 12 Academic Structure: standards, class sections,
 * atomic bulk division creation, sparse/whole-day class unavailability, and capacity analysis.
 */
@RestController
@RequestMapping("/api/v1/academic-years/{yearId}")
public class AcademicStructureController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final AcademicStructureOperations.Standards standards;
    private final AcademicStructureOperations.ClassSections classSections;
    private final AcademicStructureOperations.ClassAvailability classAvailability;

    public AcademicStructureController(
            TenantPrincipalPort tenantPrincipalPort,
            AcademicStructureOperations.Standards standards,
            AcademicStructureOperations.ClassSections classSections,
            AcademicStructureOperations.ClassAvailability classAvailability
    ) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.standards = standards;
        this.classSections = classSections;
        this.classAvailability = classAvailability;
    }

    @GetMapping("/standards")
    public ResponseEntity<StandardListResponse> listStandards(
            @PathVariable UUID yearId,
            @RequestParam(required = false) Boolean active
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(standards.listStandards(auth, yearId, active));
    }

    @GetMapping("/standards/{standardId}")
    public ResponseEntity<StandardResponse> getStandard(
            @PathVariable UUID yearId,
            @PathVariable UUID standardId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<StandardResponse> res = standards.getStandard(auth, yearId, standardId);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @PostMapping("/standards")
    public ResponseEntity<StandardResponse> createStandard(
            @PathVariable UUID yearId,
            @Valid @RequestBody CreateStandardRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<StandardResponse> res = standards.createStandard(auth, yearId, request);
        return ResponseEntity.created(URI.create("/api/v1/academic-years/" + yearId + "/standards/" + res.body().id()))
                .header(HttpHeaders.ETAG, res.etag())
                .body(res.body());
    }

    @PatchMapping("/standards/{standardId}")
    public ResponseEntity<StandardResponse> updateStandard(
            @PathVariable UUID yearId,
            @PathVariable UUID standardId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateStandardRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<StandardResponse> res = standards.updateStandard(auth, yearId, standardId, ifMatch, request);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @GetMapping("/class-sections")
    public ResponseEntity<ClassSectionListResponse> listClassSections(
            @PathVariable UUID yearId,
            @RequestParam(required = false) UUID standardId,
            @RequestParam(required = false) Boolean active
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(classSections.listClassSections(auth, yearId, standardId, active));
    }

    @GetMapping("/class-sections/{classSectionId}")
    public ResponseEntity<ClassSectionResponse> getClassSection(
            @PathVariable UUID yearId,
            @PathVariable UUID classSectionId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<ClassSectionResponse> res = classSections.getClassSection(auth, yearId, classSectionId);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @PostMapping("/class-sections")
    public ResponseEntity<ClassSectionResponse> createClassSection(
            @PathVariable UUID yearId,
            @Valid @RequestBody CreateClassSectionRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<ClassSectionResponse> res = classSections.createClassSection(auth, yearId, request);
        return ResponseEntity.created(URI.create("/api/v1/academic-years/" + yearId + "/class-sections/" + res.body().id()))
                .header(HttpHeaders.ETAG, res.etag())
                .body(res.body());
    }

    @PatchMapping("/class-sections/{classSectionId}")
    public ResponseEntity<ClassSectionResponse> updateClassSection(
            @PathVariable UUID yearId,
            @PathVariable UUID classSectionId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateClassSectionRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<ClassSectionResponse> res = classSections.updateClassSection(
                auth, yearId, classSectionId, ifMatch, request);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @PostMapping("/standards/{standardId}/class-sections/bulk-preview")
    public ResponseEntity<BulkDivisionsPreviewResponse> previewBulkDivisions(
            @PathVariable UUID yearId,
            @PathVariable UUID standardId,
            @Valid @RequestBody BulkCreateDivisionsRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(classSections.previewBulkDivisions(auth, yearId, standardId, request));
    }

    @PostMapping("/standards/{standardId}/class-sections/bulk")
    public ResponseEntity<BulkCreateDivisionsResponse> bulkCreateDivisions(
            @PathVariable UUID yearId,
            @PathVariable UUID standardId,
            @Valid @RequestBody BulkCreateDivisionsRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.status(201).body(classSections.bulkCreateDivisions(auth, yearId, standardId, request));
    }

    @GetMapping("/class-sections/{classSectionId}/unavailability")
    public ResponseEntity<ClassUnavailabilityResponse> getClassUnavailability(
            @PathVariable UUID yearId,
            @PathVariable UUID classSectionId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<ClassUnavailabilityResponse> res = classAvailability.getUnavailability(
                auth, yearId, classSectionId);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @PutMapping("/class-sections/{classSectionId}/unavailability")
    public ResponseEntity<ClassUnavailabilityResponse> replaceClassUnavailability(
            @PathVariable UUID yearId,
            @PathVariable UUID classSectionId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody ReplaceClassUnavailabilityRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<ClassUnavailabilityResponse> res = classAvailability.replaceUnavailability(
                auth, yearId, classSectionId, ifMatch, request);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @GetMapping("/class-sections/{classSectionId}/capacity")
    public ResponseEntity<ClassCapacityResponse> getClassCapacity(
            @PathVariable UUID yearId,
            @PathVariable UUID classSectionId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(classAvailability.getCapacity(auth, yearId, classSectionId));
    }
}
