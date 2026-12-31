package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.AcademicTermResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.AcademicYearListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.AcademicYearResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CreateAcademicTermRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CreateAcademicYearRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.ReplaceCalendarRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.UpdateAcademicTermRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.UpdateAcademicYearRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicCalendarOperations;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authenticated principal endpoints for academic years, terms, and dynamic weekly calendars.
 */
@RestController
@RequestMapping("/api/v1/academic-years")
public class AcademicCalendarController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final AcademicCalendarOperations calendarOperations;

    public AcademicCalendarController(
            TenantPrincipalPort tenantPrincipalPort,
            AcademicCalendarOperations calendarOperations
    ) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.calendarOperations = calendarOperations;
    }

    @GetMapping
    public ResponseEntity<AcademicYearListResponse> listYears() {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new AcademicYearListResponse(calendarOperations.listAcademicYears(school)));
    }

    @GetMapping("/{yearId}")
    public ResponseEntity<AcademicYearResponse> getYear(@PathVariable UUID yearId) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<AcademicYearResponse> result = calendarOperations.getAcademicYear(school, yearId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @PostMapping
    public ResponseEntity<AcademicYearResponse> createYear(@Valid @RequestBody CreateAcademicYearRequest body) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<AcademicYearResponse> result = calendarOperations.createAcademicYear(school, body);
        return ResponseEntity.created(URI.create("/api/v1/academic-years/" + result.body().id()))
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @PatchMapping("/{yearId}")
    public ResponseEntity<AcademicYearResponse> updateYear(
            @PathVariable UUID yearId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateAcademicYearRequest body
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<AcademicYearResponse> result =
                calendarOperations.updateAcademicYear(school, yearId, ifMatch, body);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @PostMapping("/{yearId}/terms")
    public ResponseEntity<AcademicTermResponse> createTerm(
            @PathVariable UUID yearId,
            @Valid @RequestBody CreateAcademicTermRequest body
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        AcademicTermResponse created = calendarOperations.createAcademicTerm(school, yearId, body);
        return ResponseEntity.created(URI.create("/api/v1/academic-years/" + yearId + "/terms/" + created.id()))
                .cacheControl(CacheControl.noStore())
                .body(created);
    }

    @PatchMapping("/{yearId}/terms/{termId}")
    public ResponseEntity<AcademicTermResponse> updateTerm(
            @PathVariable UUID yearId,
            @PathVariable UUID termId,
            @Valid @RequestBody UpdateAcademicTermRequest body
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        AcademicTermResponse updated = calendarOperations.updateAcademicTerm(school, yearId, termId, body);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(updated);
    }

    @DeleteMapping("/{yearId}/terms/{termId}")
    public ResponseEntity<Void> deleteTerm(
            @PathVariable UUID yearId,
            @PathVariable UUID termId
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        calendarOperations.deleteAcademicTerm(school, yearId, termId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{yearId}/calendar")
    public ResponseEntity<CalendarResponse> getCalendar(@PathVariable UUID yearId) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<CalendarResponse> result = calendarOperations.getCalendar(school, yearId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }

    @PutMapping("/{yearId}/calendar")
    public ResponseEntity<CalendarResponse> replaceCalendar(
            @PathVariable UUID yearId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody ReplaceCalendarRequest body
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<CalendarResponse> result =
                calendarOperations.replaceCalendar(school, yearId, ifMatch, body);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(result.etag())
                .body(result.body());
    }
}
