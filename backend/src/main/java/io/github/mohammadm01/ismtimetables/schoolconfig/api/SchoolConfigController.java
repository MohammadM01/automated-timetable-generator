package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.ConfigCompletenessResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.SchoolProfileResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.SchoolSettingsResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.UpdateSchoolProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.UpdateSchoolSettingsRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchoolConfigOperations;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authenticated principal endpoints for school profile, settings, and readiness status.
 */
@RestController
@RequestMapping("/api/v1/school")
public class SchoolConfigController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final SchoolConfigOperations schoolConfigOperations;

    public SchoolConfigController(
            TenantPrincipalPort tenantPrincipalPort,
            SchoolConfigOperations schoolConfigOperations
    ) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.schoolConfigOperations = schoolConfigOperations;
    }

    @GetMapping
    public ResponseEntity<SchoolProfileResponse> getProfile() {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<SchoolProfileResponse> result = schoolConfigOperations.getSchoolProfile(school);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @PatchMapping
    public ResponseEntity<SchoolProfileResponse> updateProfile(
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateSchoolProfileRequest body
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<SchoolProfileResponse> result =
                schoolConfigOperations.updateSchoolProfile(school, ifMatch, body);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @GetMapping("/settings")
    public ResponseEntity<SchoolSettingsResponse> getSettings() {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<SchoolSettingsResponse> result = schoolConfigOperations.getSchoolSettings(school);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @PutMapping("/settings")
    public ResponseEntity<SchoolSettingsResponse> updateSettings(
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateSchoolSettingsRequest body
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<SchoolSettingsResponse> result =
                schoolConfigOperations.updateSchoolSettings(school, ifMatch, body);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @GetMapping("/config-status")
    public ResponseEntity<ConfigCompletenessResponse> getConfigStatus(
            @RequestParam(required = false) UUID academicYearId
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(schoolConfigOperations.getConfigCompleteness(school, academicYearId));
    }
}
