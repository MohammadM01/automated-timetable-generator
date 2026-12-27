package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.CreateTeacherRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherPageResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.UpdateTeacherRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.TeacherOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EmploymentType;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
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
 * Authenticated principal endpoints for teacher directory CRUD and search.
 */
@RestController
@RequestMapping("/api/v1/teachers")
public class TeacherController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final TeacherOperations.Directory directory;

    public TeacherController(TenantPrincipalPort tenantPrincipalPort, TeacherOperations.Directory directory) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.directory = directory;
    }

    @GetMapping
    public ResponseEntity<TeacherPageResponse> listTeachers(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) EmploymentType employmentType,
            @RequestParam(required = false) Boolean isPrincipalProfile,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(directory.listTeachers(school, search, active, employmentType, isPrincipalProfile, page, size, sort));
    }

    @PostMapping
    public ResponseEntity<TeacherResponse> createTeacher(@Valid @RequestBody CreateTeacherRequest body) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<TeacherResponse> result = directory.createTeacher(school, body);
        return ResponseEntity.created(URI.create("/api/v1/teachers/" + result.body().id()))
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @GetMapping("/{teacherId}")
    public ResponseEntity<TeacherResponse> getTeacher(@PathVariable UUID teacherId) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<TeacherResponse> result = directory.getTeacher(school, teacherId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @PatchMapping("/{teacherId}")
    public ResponseEntity<TeacherResponse> updateTeacher(
            @PathVariable UUID teacherId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateTeacherRequest body
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<TeacherResponse> result = directory.updateTeacher(school, teacherId, ifMatch, body);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }
}
