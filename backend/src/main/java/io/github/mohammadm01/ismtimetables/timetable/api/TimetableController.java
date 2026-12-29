package io.github.mohammadm01.ismtimetables.timetable.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.CreateDraftRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.DuplicateVersionRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.EditMoveRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.EditResponse;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.EditRoomRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.EditSwapRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.PublishRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.RenameVersionRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.SuggestionsResponse;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.TimetableDetailResponse;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.TimetableRevisionListResponse;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.TimetableVersionListResponse;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.TimetableVersionStatus;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.VersionCompareResponse;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableService;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableService.VersionedPayload;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
 * Authenticated, CSRF-protected REST API for Phase F6 Timetable Drafts,
 * Manual Editing, Smart Suggestions, Undo/Redo, Version History, Comparison, and Publication.
 */
@RestController
@RequestMapping("/api/v1/timetables")
public class TimetableController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final TimetableService service;

    public TimetableController(TenantPrincipalPort tenantPrincipalPort, TimetableService service) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<TimetableVersionListResponse> listVersions(
            @RequestParam(required = false) UUID academicYearId,
            @RequestParam(required = false) TimetableVersionStatus status
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.listVersions(auth, academicYearId, status));
    }

    @GetMapping("/published")
    public ResponseEntity<TimetableDetailResponse> getPublishedForYear(@RequestParam UUID academicYearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedPayload<TimetableDetailResponse> res = service.getPublishedForYear(auth, academicYearId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @GetMapping("/compare")
    public ResponseEntity<VersionCompareResponse> compareVersions(
            @RequestParam UUID leftId,
            @RequestParam UUID rightId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.compareVersions(auth, leftId, rightId));
    }

    @PostMapping("/drafts")
    public ResponseEntity<TimetableDetailResponse> createDraft(@Valid @RequestBody CreateDraftRequest req) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedPayload<TimetableDetailResponse> res = service.createDraftFromAlternative(auth, req);
        return ResponseEntity.created(URI.create("/api/v1/timetables/" + res.body().version().id()))
                .cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @GetMapping("/{versionId}")
    public ResponseEntity<TimetableDetailResponse> getVersion(@PathVariable UUID versionId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedPayload<TimetableDetailResponse> res = service.getVersion(auth, versionId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @GetMapping("/{versionId}/metadata")
    public ResponseEntity<SchedulingDisplayMetadata> getMetadata(@PathVariable UUID versionId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.getDisplayMetadata(auth, versionId));
    }

    @GetMapping("/{versionId}/revisions")
    public ResponseEntity<TimetableRevisionListResponse> listRevisions(@PathVariable UUID versionId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.listRevisions(auth, versionId));
    }

    @GetMapping("/{versionId}/suggestions")
    public ResponseEntity<SuggestionsResponse> getSuggestions(
            @PathVariable UUID versionId,
            @RequestParam String lessonKey,
            @RequestParam(defaultValue = "12") int limit
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.getSuggestions(auth, versionId, lessonKey, limit));
    }

    @PatchMapping("/{versionId}")
    public ResponseEntity<TimetableDetailResponse> renameDraft(
            @PathVariable UUID versionId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody RenameVersionRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedPayload<TimetableDetailResponse> res = service.renameDraft(auth, versionId, ifMatch, req);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PostMapping("/{versionId}/duplicate")
    public ResponseEntity<TimetableDetailResponse> duplicate(
            @PathVariable UUID versionId,
            @Valid @RequestBody DuplicateVersionRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedPayload<TimetableDetailResponse> res = service.duplicateOrRestoreAsDraft(auth, versionId, req, false);
        return ResponseEntity.created(URI.create("/api/v1/timetables/" + res.body().version().id()))
                .cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PostMapping("/{versionId}/restore")
    public ResponseEntity<TimetableDetailResponse> restoreAsDraft(
            @PathVariable UUID versionId,
            @Valid @RequestBody DuplicateVersionRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedPayload<TimetableDetailResponse> res = service.duplicateOrRestoreAsDraft(auth, versionId, req, true);
        return ResponseEntity.created(URI.create("/api/v1/timetables/" + res.body().version().id()))
                .cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PostMapping("/{versionId}/edits/move")
    public ResponseEntity<EditResponse> moveLesson(
            @PathVariable UUID versionId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody EditMoveRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedPayload<EditResponse> res = service.applyMove(auth, versionId, ifMatch, req);
        HttpStatus status = res.body().applied() ? HttpStatus.OK : HttpStatus.UNPROCESSABLE_ENTITY;
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PostMapping("/{versionId}/edits/swap")
    public ResponseEntity<EditResponse> swapLessons(
            @PathVariable UUID versionId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody EditSwapRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedPayload<EditResponse> res = service.applySwap(auth, versionId, ifMatch, req);
        HttpStatus status = res.body().applied() ? HttpStatus.OK : HttpStatus.UNPROCESSABLE_ENTITY;
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PostMapping("/{versionId}/edits/room")
    public ResponseEntity<EditResponse> reassignRoom(
            @PathVariable UUID versionId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody EditRoomRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedPayload<EditResponse> res = service.applyRoomChange(auth, versionId, ifMatch, req);
        HttpStatus status = res.body().applied() ? HttpStatus.OK : HttpStatus.UNPROCESSABLE_ENTITY;
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PostMapping("/{versionId}/undo")
    public ResponseEntity<TimetableDetailResponse> undo(
            @PathVariable UUID versionId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedPayload<TimetableDetailResponse> res = service.undo(auth, versionId, ifMatch);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PostMapping("/{versionId}/redo")
    public ResponseEntity<TimetableDetailResponse> redo(
            @PathVariable UUID versionId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedPayload<TimetableDetailResponse> res = service.redo(auth, versionId, ifMatch);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PostMapping("/{versionId}/publish")
    public ResponseEntity<TimetableDetailResponse> publish(
            @PathVariable UUID versionId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @RequestBody(required = false) PublishRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedPayload<TimetableDetailResponse> res = service.publishDraft(auth, versionId, ifMatch, req);
        return ResponseEntity.created(URI.create("/api/v1/timetables/" + res.body().version().id()))
                .cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }
}
