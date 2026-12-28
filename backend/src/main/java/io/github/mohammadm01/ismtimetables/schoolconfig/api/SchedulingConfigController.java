package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.CreateLockedLessonRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.CreateRuleProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.LockedLessonListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.LockedLessonResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.MoveLockedLessonRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.ReplaceSubjectSlotPrefsRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.RuleProfileListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.RuleProfileResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.SubjectSlotPrefsResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.UpdateRuleProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchedulingConfigOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for Phase 14.1 Scheduling Rule Profiles, Subject Slot Preferences (FR-028),
 * Pre-Placed Locked Lessons (CON-H17), and Solver-Independent Input Preview.
 */
@RestController
@RequestMapping("/api/v1/academic-years/{yearId}")
public class SchedulingConfigController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final SchedulingConfigOperations.RuleProfiles ruleProfiles;
    private final SchedulingConfigOperations.SubjectPreferences subjectPrefs;
    private final SchedulingConfigOperations.LockedLessons lockedLessons;
    private final SchedulingConfigOperations.SchedulingInputs schedulingInputs;

    public SchedulingConfigController(
            TenantPrincipalPort tenantPrincipalPort,
            SchedulingConfigOperations.RuleProfiles ruleProfiles,
            SchedulingConfigOperations.SubjectPreferences subjectPrefs,
            SchedulingConfigOperations.LockedLessons lockedLessons,
            SchedulingConfigOperations.SchedulingInputs schedulingInputs
    ) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.ruleProfiles = ruleProfiles;
        this.subjectPrefs = subjectPrefs;
        this.lockedLessons = lockedLessons;
        this.schedulingInputs = schedulingInputs;
    }

    // ---- Rule Profiles ----

    @GetMapping("/rule-profiles")
    public ResponseEntity<RuleProfileListResponse> listProfiles(@PathVariable UUID yearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ruleProfiles.listProfiles(auth, yearId));
    }

    @GetMapping("/rule-profiles/effective")
    public ResponseEntity<RuleProfileResponse> getEffectiveProfile(@PathVariable UUID yearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<RuleProfileResponse> res = ruleProfiles.getEffectiveProfile(auth, yearId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PostMapping("/rule-profiles")
    public ResponseEntity<RuleProfileResponse> createProfile(
            @PathVariable UUID yearId,
            @Valid @RequestBody CreateRuleProfileRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<RuleProfileResponse> res = ruleProfiles.createProfile(auth, yearId, request);
        return ResponseEntity.created(URI.create("/api/v1/academic-years/" + yearId + "/rule-profiles/" + res.body().id()))
                .cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PutMapping("/rule-profiles/{profileId}")
    public ResponseEntity<RuleProfileResponse> updateProfile(
            @PathVariable UUID yearId,
            @PathVariable UUID profileId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateRuleProfileRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<RuleProfileResponse> res = ruleProfiles.updateProfile(auth, yearId, profileId, ifMatch, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PostMapping("/rule-profiles/{profileId}/reset-defaults")
    public ResponseEntity<RuleProfileResponse> resetDefaults(
            @PathVariable UUID yearId,
            @PathVariable UUID profileId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<RuleProfileResponse> res = ruleProfiles.resetDefaults(auth, yearId, profileId, ifMatch);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PostMapping("/rule-profiles/{profileId}/activate")
    public ResponseEntity<RuleProfileResponse> activateProfile(
            @PathVariable UUID yearId,
            @PathVariable UUID profileId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<RuleProfileResponse> res = ruleProfiles.activateProfile(auth, yearId, profileId, ifMatch);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    // ---- Subject Slot Preferences (FR-028) ----

    @GetMapping("/standards/{standardId}/subjects/{subjectId}/slot-preferences")
    public ResponseEntity<SubjectSlotPrefsResponse> getStandardPrefs(
            @PathVariable UUID yearId,
            @PathVariable UUID standardId,
            @PathVariable UUID subjectId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<SubjectSlotPrefsResponse> res = subjectPrefs.getStandardPrefs(auth, yearId, standardId, subjectId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PutMapping("/standards/{standardId}/subjects/{subjectId}/slot-preferences")
    public ResponseEntity<SubjectSlotPrefsResponse> replaceStandardPrefs(
            @PathVariable UUID yearId,
            @PathVariable UUID standardId,
            @PathVariable UUID subjectId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody ReplaceSubjectSlotPrefsRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<SubjectSlotPrefsResponse> res =
                subjectPrefs.replaceStandardPrefs(auth, yearId, standardId, subjectId, ifMatch, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @DeleteMapping("/standards/{standardId}/subjects/{subjectId}/slot-preferences")
    public ResponseEntity<Void> clearStandardPrefs(
            @PathVariable UUID yearId,
            @PathVariable UUID standardId,
            @PathVariable UUID subjectId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        subjectPrefs.clearStandardPrefs(auth, yearId, standardId, subjectId, ifMatch);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/class-sections/{classSectionId}/subjects/{subjectId}/slot-preferences")
    public ResponseEntity<SubjectSlotPrefsResponse> getClassPrefs(
            @PathVariable UUID yearId,
            @PathVariable UUID classSectionId,
            @PathVariable UUID subjectId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<SubjectSlotPrefsResponse> res =
                subjectPrefs.getClassPrefs(auth, yearId, classSectionId, subjectId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PutMapping("/class-sections/{classSectionId}/subjects/{subjectId}/slot-preferences")
    public ResponseEntity<SubjectSlotPrefsResponse> replaceClassPrefs(
            @PathVariable UUID yearId,
            @PathVariable UUID classSectionId,
            @PathVariable UUID subjectId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody ReplaceSubjectSlotPrefsRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<SubjectSlotPrefsResponse> res =
                subjectPrefs.replaceClassPrefs(auth, yearId, classSectionId, subjectId, ifMatch, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @DeleteMapping("/class-sections/{classSectionId}/subjects/{subjectId}/slot-preferences")
    public ResponseEntity<Void> clearClassPrefs(
            @PathVariable UUID yearId,
            @PathVariable UUID classSectionId,
            @PathVariable UUID subjectId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        subjectPrefs.clearClassPrefs(auth, yearId, classSectionId, subjectId, ifMatch);
        return ResponseEntity.noContent().build();
    }

    // ---- Locked Lessons (CON-H17) ----

    @GetMapping("/locked-lessons")
    public ResponseEntity<LockedLessonListResponse> listLocks(
            @PathVariable UUID yearId,
            @RequestParam(required = false) UUID classSectionId,
            @RequestParam(required = false) UUID teacherId,
            @RequestParam(required = false) UUID subjectId,
            @RequestParam(required = false) Integer dayOfWeek
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(lockedLessons.listLocks(auth, yearId, classSectionId, teacherId, subjectId, dayOfWeek));
    }

    @GetMapping("/locked-lessons/{lockId}")
    public ResponseEntity<LockedLessonResponse> getLock(
            @PathVariable UUID yearId,
            @PathVariable UUID lockId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<LockedLessonResponse> res = lockedLessons.getLock(auth, yearId, lockId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PostMapping("/locked-lessons")
    public ResponseEntity<LockedLessonResponse> createLock(
            @PathVariable UUID yearId,
            @Valid @RequestBody CreateLockedLessonRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<LockedLessonResponse> res = lockedLessons.createLock(auth, yearId, request);
        return ResponseEntity.created(URI.create("/api/v1/academic-years/" + yearId + "/locked-lessons/" + res.body().id()))
                .cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @PatchMapping("/locked-lessons/{lockId}")
    public ResponseEntity<LockedLessonResponse> moveLock(
            @PathVariable UUID yearId,
            @PathVariable UUID lockId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody MoveLockedLessonRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<LockedLessonResponse> res = lockedLessons.moveLock(auth, yearId, lockId, ifMatch, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).eTag(res.etag()).body(res.body());
    }

    @DeleteMapping("/locked-lessons/{lockId}")
    public ResponseEntity<Void> deleteLock(
            @PathVariable UUID yearId,
            @PathVariable UUID lockId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        lockedLessons.deleteLock(auth, yearId, lockId, ifMatch);
        return ResponseEntity.noContent().build();
    }

    // ---- Solver-Independent Input Preview ----

    @GetMapping("/scheduling-inputs/preview")
    public ResponseEntity<SchedulingInputSnapshot> previewSchedulingInputs(@PathVariable UUID yearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(schedulingInputs.buildPreviewSnapshot(auth, yearId));
    }
}
