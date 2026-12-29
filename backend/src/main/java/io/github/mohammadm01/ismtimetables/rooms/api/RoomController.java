package io.github.mohammadm01.ismtimetables.rooms.api;

import io.github.mohammadm01.ismtimetables.rooms.application.RoomScheduleService;
import io.github.mohammadm01.ismtimetables.rooms.application.RoomScheduleService.RoomTimetableView;
import io.github.mohammadm01.ismtimetables.rooms.application.RoomService;
import io.github.mohammadm01.ismtimetables.rooms.application.RoomService.BulkRoomSpec;
import io.github.mohammadm01.ismtimetables.rooms.infrastructure.RoomExcelImportService;
import io.github.mohammadm01.ismtimetables.rooms.infrastructure.RoomExcelImportService.RoomImportResult;
import io.github.mohammadm01.ismtimetables.schoolimport.infrastructure.ImportTemplateGenerator;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.AvailableRoomView;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.ClassRoomPolicy;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.LockedLessonRoom;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomAvailabilityOverride;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomCategory;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomReadinessIssue;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomRecord;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomSettings;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.SubjectRoomRequirement;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST API for Phase F13 Optional Classroom, Laboratory, and Resource Allocation.
 * Tenant ownership is strictly resolved via {@link TenantPrincipalPort}.
 */
@RestController
@RequestMapping("/api/v1/rooms")
public class RoomController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final RoomService service;
    private final RoomScheduleService scheduleService;
    private final RoomExcelImportService excelImportService;
    private final ImportTemplateGenerator templateGenerator;

    public RoomController(
            TenantPrincipalPort tenantPrincipalPort,
            RoomService service,
            RoomScheduleService scheduleService,
            RoomExcelImportService excelImportService,
            ImportTemplateGenerator templateGenerator
    ) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.service = service;
        this.scheduleService = scheduleService;
        this.excelImportService = excelImportService;
        this.templateGenerator = templateGenerator;
    }

    public record UpdateRoomSettingsRequest(
            boolean roomSchedulingEnabled,
            int homeRoomBonusWeight,
            int minimizeRoomChangesWeight,
            int minimizeBuildingChangesWeight,
            int preferredSubjectRoomWeight,
            int avoidUnnecessaryLabWeight,
            Long expectedVersion
    ) {
    }

    public record CreateRoomRequest(
            String roomCode,
            String displayName,
            RoomCategory category,
            String customCategoryLabel,
            String building,
            String floorLabel,
            int capacity,
            List<String> equipmentTags,
            String notes
    ) {
    }

    public record UpdateRoomRequest(
            long expectedVersion,
            String roomCode,
            String displayName,
            RoomCategory category,
            String customCategoryLabel,
            String building,
            String floorLabel,
            int capacity,
            List<String> equipmentTags,
            boolean active,
            String notes
    ) {
    }

    public record UpsertClassPolicyRequest(
            Integer studentStrength,
            UUID homeRoomId,
            Set<UUID> permittedRoomIds
    ) {
    }

    public record CreateSubjectRequirementRequest(
            UUID academicYearId,
            UUID subjectId,
            UUID standardId,
            UUID classSectionId,
            RoomCategory requiredCategory,
            List<String> requiredEquipment,
            UUID mandatoryRoomId,
            UUID preferredRoomId,
            boolean roomFree,
            boolean shareAcrossStandards
    ) {
    }

    public record SetLockedLessonRoomRequest(UUID roomId) {
    }

    @GetMapping("/settings")
    public RoomSettings getSettings() {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return service.getSettings(auth.schoolId());
    }

    @PutMapping("/settings")
    public RoomSettings updateSettings(@RequestBody UpdateRoomSettingsRequest req) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return service.updateSettings(
                auth.schoolId(), auth.userId(),
                req.roomSchedulingEnabled(), req.homeRoomBonusWeight(),
                req.minimizeRoomChangesWeight(), req.minimizeBuildingChangesWeight(),
                req.preferredSubjectRoomWeight(), req.avoidUnnecessaryLabWeight(),
                req.expectedVersion()
        );
    }

    @GetMapping
    public List<RoomRecord> listRooms(
            @RequestParam(defaultValue = "false") boolean activeOnly,
            @RequestParam(required = false) RoomCategory category,
            @RequestParam(required = false) String search
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return service.listRooms(auth.schoolId(), activeOnly, category, search);
    }

    @GetMapping("/{roomId}")
    public RoomRecord getRoom(@PathVariable UUID roomId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return service.getRoom(auth.schoolId(), roomId);
    }

    @PostMapping
    public ResponseEntity<RoomRecord> createRoom(@RequestBody CreateRoomRequest req) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        RoomRecord created = service.createRoom(
                auth.schoolId(), auth.userId(), req.roomCode(), req.displayName(),
                req.category(), req.customCategoryLabel(), req.building(), req.floorLabel(),
                req.capacity(), req.equipmentTags(), req.notes()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/bulk")
    public ResponseEntity<List<RoomRecord>> bulkCreate(@RequestBody List<BulkRoomSpec> items) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return ResponseEntity.status(HttpStatus.CREATED).body(
                service.bulkCreateRooms(auth.schoolId(), auth.userId(), items)
        );
    }

    @PutMapping("/{roomId}")
    public RoomRecord updateRoom(@PathVariable UUID roomId, @RequestBody UpdateRoomRequest req) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return service.updateRoom(
                auth.schoolId(), auth.userId(), roomId, req.expectedVersion(),
                req.roomCode(), req.displayName(), req.category(), req.customCategoryLabel(),
                req.building(), req.floorLabel(), req.capacity(), req.equipmentTags(),
                req.active(), req.notes()
        );
    }

    @GetMapping("/{roomId}/availability")
    public List<RoomAvailabilityOverride> listAvailability(
            @PathVariable UUID roomId,
            @RequestParam UUID academicYearId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return service.listAvailability(auth.schoolId(), academicYearId, roomId);
    }

    @PutMapping("/{roomId}/availability")
    public List<RoomAvailabilityOverride> saveAvailability(
            @PathVariable UUID roomId,
            @RequestParam UUID academicYearId,
            @RequestBody List<RoomAvailabilityOverride> entries
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return service.saveAvailability(auth.schoolId(), auth.userId(), academicYearId, roomId, entries);
    }

    @GetMapping("/class-policies")
    public List<ClassRoomPolicy> listClassPolicies(@RequestParam UUID academicYearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return service.listClassPolicies(auth.schoolId(), academicYearId);
    }

    @PutMapping("/class-policies/{classSectionId}")
    public ClassRoomPolicy upsertClassPolicy(
            @PathVariable UUID classSectionId,
            @RequestParam UUID academicYearId,
            @RequestBody UpsertClassPolicyRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return service.saveClassPolicy(
                auth.schoolId(), auth.userId(), academicYearId, classSectionId,
                req.studentStrength(), req.homeRoomId(), req.permittedRoomIds()
        );
    }

    @GetMapping("/subject-requirements")
    public List<SubjectRoomRequirement> listSubjectRequirements(@RequestParam UUID academicYearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return service.listSubjectRequirements(auth.schoolId(), academicYearId);
    }

    @PostMapping("/subject-requirements")
    public ResponseEntity<SubjectRoomRequirement> createSubjectRequirement(
            @RequestBody CreateSubjectRequirementRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        SubjectRoomRequirement created = service.createSubjectRequirement(
                auth.schoolId(), auth.userId(), req.academicYearId(), req.subjectId(),
                req.standardId(), req.classSectionId(), req.requiredCategory(),
                req.requiredEquipment(), req.mandatoryRoomId(), req.preferredRoomId(),
                req.roomFree(), req.shareAcrossStandards()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @DeleteMapping("/subject-requirements/{requirementId}")
    public ResponseEntity<Void> deleteSubjectRequirement(@PathVariable UUID requirementId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        service.deleteSubjectRequirement(auth.schoolId(), auth.userId(), requirementId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/locked-lesson-rooms")
    public List<LockedLessonRoom> listLockedLessonRooms(@RequestParam UUID academicYearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return service.listLockedLessonRooms(auth.schoolId(), academicYearId);
    }

    @PutMapping("/locked-lesson-rooms/{lockId}")
    public ResponseEntity<Void> setLockedLessonRoom(
            @PathVariable UUID lockId,
            @RequestParam UUID academicYearId,
            @RequestBody SetLockedLessonRoomRequest req
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        service.setLockedLessonRoom(auth.schoolId(), auth.userId(), academicYearId, lockId, req.roomId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/readiness")
    public List<RoomReadinessIssue> checkReadiness(@RequestParam UUID academicYearId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return service.checkReadiness(auth.schoolId(), academicYearId);
    }

    @GetMapping("/timetables/{versionId}")
    public RoomTimetableView getRoomTimetable(
            @PathVariable UUID versionId,
            @RequestParam(required = false) UUID roomId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return scheduleService.loadRoomTimetable(auth.schoolId(), versionId, roomId);
    }

    @GetMapping("/timetables/{versionId}/available-rooms")
    public List<AvailableRoomView> getAvailableRoomsForSlot(
            @PathVariable UUID versionId,
            @RequestParam UUID slotId
    ) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        return scheduleService.findAvailableForSlot(auth.schoolId(), versionId, slotId);
    }

    @GetMapping("/timetables/{versionId}/export/xlsx")
    public ResponseEntity<byte[]> exportRoomXlsx(@PathVariable UUID versionId) throws IOException {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        byte[] bytes = scheduleService.exportXlsx(auth.schoolId(), versionId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("rooms-timetable.xlsx").build().toString())
                .body(bytes);
    }

    @GetMapping("/timetables/{versionId}/export/pdf")
    public ResponseEntity<byte[]> exportRoomPdf(@PathVariable UUID versionId) {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        byte[] bytes = scheduleService.exportPdf(auth.schoolId(), versionId);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("rooms-timetable.pdf").build().toString())
                .body(bytes);
    }

    @GetMapping("/import/template")
    public ResponseEntity<byte[]> downloadRoomTemplate(
            @RequestParam(defaultValue = "false") boolean sample
    ) throws IOException {
        tenantPrincipalPort.requireActivePrincipal();
        byte[] base = templateGenerator.generateTemplate(sample);
        byte[] bytes = excelImportService.appendRoomSheetsToTemplate(base, sample);
        String name = sample ? "room-template-fixture-a-sample.xlsx" : "room-template-blank.xlsx";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(name).build().toString())
                .body(bytes);
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<RoomImportResult> importRoomWorkbook(
            @RequestParam UUID academicYearId,
            @RequestParam(defaultValue = "false") boolean enableRoomScheduling,
            @RequestParam("file") org.springframework.web.multipart.MultipartFile file
    ) throws IOException {
        AuthorizedSchool auth = tenantPrincipalPort.requireActivePrincipal();
        RoomImportResult res = excelImportService.importRoomSheets(
                auth, academicYearId, file.getBytes(), enableRoomScheduling);
        return ResponseEntity.status(res.committed() ? HttpStatus.OK : HttpStatus.UNPROCESSABLE_ENTITY).body(res);
    }
}
