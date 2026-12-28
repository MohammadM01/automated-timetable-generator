package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.ClassCurriculumResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.CreateSubjectRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.EffectiveSubjectRequirementListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.EffectiveSubjectRequirementResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.ReplaceTeacherEligibilitiesRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.SubjectPageResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.SubjectResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.TeacherEligibilitiesResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.UpdateSubjectRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.UpsertSubjectRequirementRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.CurriculumOperations;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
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
 * REST endpoints for Phase 13 Subject Catalogue, Standard Curriculum Requirements,
 * Complete Division Overrides (BR-023), Effective Class Curriculum, and Teacher Eligibilities.
 */
@RestController
@RequestMapping("/api/v1")
public class CurriculumController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final CurriculumOperations.Subjects subjects;
    private final CurriculumOperations.Requirements requirements;
    private final CurriculumOperations.TeacherEligibilities eligibilities;

    public CurriculumController(
            TenantPrincipalPort tenantPrincipalPort,
            CurriculumOperations.Subjects subjects,
            CurriculumOperations.Requirements requirements,
            CurriculumOperations.TeacherEligibilities eligibilities
    ) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.subjects = subjects;
        this.requirements = requirements;
        this.eligibilities = eligibilities;
    }

    @GetMapping("/subjects")
    public ResponseEntity<SubjectPageResponse> listSubjects(
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) String sort
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(subjects.listSubjects(auth, active, search, page, size, sort));
    }

    @GetMapping("/subjects/{subjectId}")
    public ResponseEntity<SubjectResponse> getSubject(@PathVariable UUID subjectId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<SubjectResponse> res = subjects.getSubject(auth, subjectId);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @PostMapping("/subjects")
    public ResponseEntity<SubjectResponse> createSubject(@Valid @RequestBody CreateSubjectRequest request) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<SubjectResponse> res = subjects.createSubject(auth, request);
        return ResponseEntity.created(URI.create("/api/v1/subjects/" + res.body().id()))
                .header(HttpHeaders.ETAG, res.etag())
                .body(res.body());
    }

    @PatchMapping("/subjects/{subjectId}")
    public ResponseEntity<SubjectResponse> updateSubject(
            @PathVariable UUID subjectId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateSubjectRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<SubjectResponse> res = subjects.updateSubject(auth, subjectId, ifMatch, request);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @GetMapping("/academic-years/{yearId}/subject-requirements")
    public ResponseEntity<EffectiveSubjectRequirementListResponse> listEffectiveRequirements(
            @PathVariable UUID yearId,
            @RequestParam(required = false) UUID standardId,
            @RequestParam(required = false) UUID classSectionId,
            @RequestParam(defaultValue = "true") boolean includeInherited
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.ok(requirements.listEffectiveRequirements(
                auth, yearId, standardId, classSectionId, includeInherited));
    }

    @GetMapping("/academic-years/{yearId}/class-sections/{classSectionId}/curriculum")
    public ResponseEntity<ClassCurriculumResponse> getClassCurriculum(
            @PathVariable UUID yearId,
            @PathVariable UUID classSectionId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<ClassCurriculumResponse> res = requirements.getClassCurriculum(auth, yearId, classSectionId);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @GetMapping("/academic-years/{yearId}/standards/{standardId}/subject-requirements/{subjectId}")
    public ResponseEntity<EffectiveSubjectRequirementResponse> getStandardRequirement(
            @PathVariable UUID yearId,
            @PathVariable UUID standardId,
            @PathVariable UUID subjectId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<EffectiveSubjectRequirementResponse> res = requirements.getStandardRequirement(
                auth, yearId, standardId, subjectId);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @PutMapping("/academic-years/{yearId}/standards/{standardId}/subject-requirements/{subjectId}")
    public ResponseEntity<EffectiveSubjectRequirementResponse> upsertStandardRequirement(
            @PathVariable UUID yearId,
            @PathVariable UUID standardId,
            @PathVariable UUID subjectId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            @Valid @RequestBody UpsertSubjectRequirementRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<EffectiveSubjectRequirementResponse> res = requirements.upsertStandardRequirement(
                auth, yearId, standardId, subjectId, ifMatch, ifNoneMatch, request);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @DeleteMapping("/academic-years/{yearId}/standards/{standardId}/subject-requirements/{subjectId}")
    public ResponseEntity<Void> deactivateStandardRequirement(
            @PathVariable UUID yearId,
            @PathVariable UUID standardId,
            @PathVariable UUID subjectId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        requirements.deactivateStandardRequirement(auth, yearId, standardId, subjectId, ifMatch);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/academic-years/{yearId}/class-sections/{classSectionId}/subject-requirements/{subjectId}")
    public ResponseEntity<EffectiveSubjectRequirementResponse> getDivisionOverride(
            @PathVariable UUID yearId,
            @PathVariable UUID classSectionId,
            @PathVariable UUID subjectId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<EffectiveSubjectRequirementResponse> res = requirements.getDivisionOverride(
                auth, yearId, classSectionId, subjectId);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @PutMapping("/academic-years/{yearId}/class-sections/{classSectionId}/subject-requirements/{subjectId}")
    public ResponseEntity<EffectiveSubjectRequirementResponse> upsertDivisionOverride(
            @PathVariable UUID yearId,
            @PathVariable UUID classSectionId,
            @PathVariable UUID subjectId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            @Valid @RequestBody UpsertSubjectRequirementRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<EffectiveSubjectRequirementResponse> res = requirements.upsertDivisionOverride(
                auth, yearId, classSectionId, subjectId, ifMatch, ifNoneMatch, request);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @DeleteMapping("/academic-years/{yearId}/class-sections/{classSectionId}/subject-requirements/{subjectId}")
    public ResponseEntity<Void> deleteDivisionOverride(
            @PathVariable UUID yearId,
            @PathVariable UUID classSectionId,
            @PathVariable UUID subjectId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        requirements.deleteDivisionOverride(auth, yearId, classSectionId, subjectId, ifMatch);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/teachers/{teacherId}/eligibilities")
    public ResponseEntity<TeacherEligibilitiesResponse> getTeacherEligibilities(@PathVariable UUID teacherId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<TeacherEligibilitiesResponse> res = eligibilities.getEligibilities(auth, teacherId);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }

    @PutMapping("/teachers/{teacherId}/eligibilities")
    public ResponseEntity<TeacherEligibilitiesResponse> replaceTeacherEligibilities(
            @PathVariable UUID teacherId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody ReplaceTeacherEligibilitiesRequest request
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        VersionedResult<TeacherEligibilitiesResponse> res = eligibilities.replaceEligibilities(
                auth, teacherId, ifMatch, request);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, res.etag()).body(res.body());
    }
}
