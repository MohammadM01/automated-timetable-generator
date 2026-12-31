package io.github.mohammadm01.ismtimetables.datamanagement.api;

import io.github.mohammadm01.ismtimetables.datamanagement.api.RecordManagementDtos.*;
import io.github.mohammadm01.ismtimetables.datamanagement.application.RecordManagementService;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for dependency-aware permanent deletion, teacher reassignment,
 * and bulk activation/deactivation/deletion across school modules.
 */
@RestController
@RequestMapping("/api/v1")
public class RecordManagementController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final RecordManagementService recordManagementService;

    public RecordManagementController(
            TenantPrincipalPort tenantPrincipalPort,
            RecordManagementService recordManagementService
    ) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.recordManagementService = recordManagementService;
    }

    // --- Teachers ---
    @GetMapping("/teachers/{teacherId}/deletion-preview")
    public DeletionPreviewResponse previewTeacherDeletion(@PathVariable UUID teacherId) {
        return recordManagementService.previewTeacherDeletion(tenantPrincipalPort.requireActivePrincipal(), teacherId);
    }

    @PostMapping("/teachers/{teacherId}/reassign")
    public TeacherReassignResponse reassignTeacher(
            @PathVariable UUID teacherId,
            @Valid @RequestBody TeacherReassignRequest request
    ) {
        return recordManagementService.reassignTeacher(tenantPrincipalPort.requireActivePrincipal(), teacherId, request);
    }

    @DeleteMapping("/teachers/{teacherId}")
    public DeleteResultResponse deleteTeacher(
            @PathVariable UUID teacherId,
            @RequestParam(defaultValue = "false") boolean cascadeAssignments,
            @RequestParam(defaultValue = "true") boolean clearClassTeacher
    ) {
        return recordManagementService.deleteTeacher(tenantPrincipalPort.requireActivePrincipal(), teacherId, cascadeAssignments, clearClassTeacher);
    }

    @PostMapping("/teachers/bulk-action")
    public BulkActionResponse bulkTeachers(@Valid @RequestBody BulkActionRequest request) {
        return recordManagementService.bulkTeachers(tenantPrincipalPort.requireActivePrincipal(), request);
    }

    // --- Standards & Class Sections ---
    @GetMapping("/academic-structure/standards/{standardId}/deletion-preview")
    public DeletionPreviewResponse previewStandardDeletion(@PathVariable UUID standardId) {
        return recordManagementService.previewStandardDeletion(tenantPrincipalPort.requireActivePrincipal(), standardId);
    }

    @DeleteMapping("/academic-structure/standards/{standardId}")
    public DeleteResultResponse deleteStandard(
            @PathVariable UUID standardId,
            @RequestParam(defaultValue = "false") boolean cascade
    ) {
        return recordManagementService.deleteStandard(tenantPrincipalPort.requireActivePrincipal(), standardId, cascade);
    }

    @GetMapping("/academic-structure/class-sections/{classSectionId}/deletion-preview")
    public DeletionPreviewResponse previewClassSectionDeletion(@PathVariable UUID classSectionId) {
        return recordManagementService.previewClassSectionDeletion(tenantPrincipalPort.requireActivePrincipal(), classSectionId);
    }

    @DeleteMapping("/academic-structure/class-sections/{classSectionId}")
    public DeleteResultResponse deleteClassSection(
            @PathVariable UUID classSectionId,
            @RequestParam(defaultValue = "false") boolean cascade
    ) {
        return recordManagementService.deleteClassSection(tenantPrincipalPort.requireActivePrincipal(), classSectionId, cascade);
    }

    @PostMapping("/academic-structure/class-sections/bulk-action")
    public BulkActionResponse bulkClassSections(@Valid @RequestBody BulkActionRequest request) {
        return recordManagementService.bulkClassSections(tenantPrincipalPort.requireActivePrincipal(), request);
    }

    // --- Subjects ---
    @GetMapping("/curriculum/subjects/{subjectId}/deletion-preview")
    public DeletionPreviewResponse previewSubjectDeletion(@PathVariable UUID subjectId) {
        return recordManagementService.previewSubjectDeletion(tenantPrincipalPort.requireActivePrincipal(), subjectId);
    }

    @DeleteMapping("/curriculum/subjects/{subjectId}")
    public DeleteResultResponse deleteSubject(
            @PathVariable UUID subjectId,
            @RequestParam(defaultValue = "false") boolean cascade
    ) {
        return recordManagementService.deleteSubject(tenantPrincipalPort.requireActivePrincipal(), subjectId, cascade);
    }

    @PostMapping("/curriculum/subjects/bulk-action")
    public BulkActionResponse bulkSubjects(@Valid @RequestBody BulkActionRequest request) {
        return recordManagementService.bulkSubjects(tenantPrincipalPort.requireActivePrincipal(), request);
    }

    // --- Rooms ---
    @GetMapping("/rooms/{roomId}/deletion-preview")
    public DeletionPreviewResponse previewRoomDeletion(@PathVariable UUID roomId) {
        return recordManagementService.previewRoomDeletion(tenantPrincipalPort.requireActivePrincipal(), roomId);
    }

    @DeleteMapping("/rooms/{roomId}")
    public DeleteResultResponse deleteRoom(
            @PathVariable UUID roomId,
            @RequestParam(defaultValue = "false") boolean cascade
    ) {
        return recordManagementService.deleteRoom(tenantPrincipalPort.requireActivePrincipal(), roomId, cascade);
    }

    @PostMapping("/rooms/bulk-action")
    public BulkActionResponse bulkRooms(@Valid @RequestBody BulkActionRequest request) {
        return recordManagementService.bulkRooms(tenantPrincipalPort.requireActivePrincipal(), request);
    }

    // --- Timetables, Generation Jobs, Substitutions, Imports, Academic Years, Rules ---
    @DeleteMapping("/timetables/{versionId}")
    public DeleteResultResponse deleteTimetableDraft(@PathVariable UUID versionId) {
        return recordManagementService.deleteTimetableDraft(tenantPrincipalPort.requireActivePrincipal(), versionId);
    }

    @PostMapping("/timetables/bulk-delete")
    public BulkActionResponse bulkDeleteTimetableDrafts(@Valid @RequestBody BulkDeleteIdsRequest request) {
        return recordManagementService.bulkDeleteTimetableDrafts(tenantPrincipalPort.requireActivePrincipal(), request);
    }

    @DeleteMapping("/generation-jobs/{jobId}")
    public DeleteResultResponse deleteGenerationJob(@PathVariable UUID jobId) {
        return recordManagementService.deleteGenerationJob(tenantPrincipalPort.requireActivePrincipal(), jobId);
    }

    @PostMapping("/generation-jobs/bulk-delete")
    public BulkActionResponse bulkDeleteGenerationJobs(@Valid @RequestBody BulkDeleteIdsRequest request) {
        return recordManagementService.bulkDeleteGenerationJobs(tenantPrincipalPort.requireActivePrincipal(), request);
    }

    @DeleteMapping("/substitutions/absences/{absenceId}")
    public DeleteResultResponse deleteTeacherAbsence(@PathVariable UUID absenceId) {
        return recordManagementService.deleteTeacherAbsence(tenantPrincipalPort.requireActivePrincipal(), absenceId);
    }

    @DeleteMapping("/substitutions/plans/{planId}")
    public DeleteResultResponse deleteSubstitutionPlan(@PathVariable UUID planId) {
        return recordManagementService.deleteSubstitutionPlan(tenantPrincipalPort.requireActivePrincipal(), planId);
    }

    @DeleteMapping("/imports/{batchId}")
    public DeleteResultResponse deleteImportBatch(@PathVariable UUID batchId) {
        return recordManagementService.deleteImportBatch(tenantPrincipalPort.requireActivePrincipal(), batchId);
    }

    @DeleteMapping("/academic-years/{yearId}")
    public DeleteResultResponse deleteAcademicYear(@PathVariable UUID yearId) {
        return recordManagementService.deleteAcademicYear(tenantPrincipalPort.requireActivePrincipal(), yearId);
    }

    @DeleteMapping("/scheduling-rules/profiles/{profileId}")
    public DeleteResultResponse deleteRuleProfile(@PathVariable UUID profileId) {
        return recordManagementService.deleteRuleProfile(tenantPrincipalPort.requireActivePrincipal(), profileId);
    }
}
