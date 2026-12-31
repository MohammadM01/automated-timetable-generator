package io.github.mohammadm01.ismtimetables.datamanagement.application;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.datamanagement.api.RecordManagementDtos.*;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dependency-aware safe deletion, atomic teacher reassignment, and bulk CRUD
 * operations across school configuration, scheduling, rooms, timetables,
 * substitutions, and imports. Strictly scoped by {@code school_id}.
 */
@Service
public class RecordManagementService {

    private final JdbcTemplate jdbcTemplate;
    private final AuditService auditService;
    private final String schema;

    public RecordManagementService(
            JdbcTemplate jdbcTemplate,
            AuditService auditService,
            @Value("${ism.app.database-schema:ism_app}") String schema
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditService = auditService;
        if (!schema.matches("^[a-z_][a-z0-9_]{0,62}$")) {
            throw new IllegalArgumentException("Invalid database schema identifier");
        }
        this.schema = schema;
    }

    private String t(String name) {
        return schema + "." + name;
    }

    // -------------------------------------------------------------------------
    // TEACHERS
    // -------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public DeletionPreviewResponse previewTeacherDeletion(AuthorizedSchool school, UUID teacherId) {
        UUID sid = school.schoolId();
        Map<String, Object> teacher = requireRow(
                "SELECT id, teacher_code, display_name, user_id, is_principal_profile FROM " + t("teachers") + " WHERE school_id = ? AND id = ?",
                sid, teacherId
        );
        String label = teacher.get("display_name") + " (" + teacher.get("teacher_code") + ")";
        boolean ownerLinked = teacher.get("user_id") != null || Boolean.TRUE.equals(teacher.get("is_principal_profile"));

        List<AssignmentSummary> assignments = loadTeacherAssignments(sid, teacherId);
        int weeklyPeriods = assignments.stream().mapToInt(AssignmentSummary::weeklyPeriods).sum();
        long fixedPeriods = count("SELECT count(*) FROM " + t("locked_lessons") + " WHERE school_id = ? AND teacher_id = ?", sid, teacherId);
        long subAssignments = count(
                "SELECT count(*) FROM " + t("substitution_assignments")
                        + " WHERE school_id = ? AND (original_teacher_id = ? OR substitute_teacher_id = ?)",
                sid, teacherId, teacherId
        );
        long absences = count("SELECT count(*) FROM " + t("teacher_absences") + " WHERE school_id = ? AND teacher_id = ?", sid, teacherId);
        long classTeacherLinks = count("SELECT count(*) FROM " + t("class_sections") + " WHERE school_id = ? AND class_teacher_id = ?", sid, teacherId);
        long eligibilities = count("SELECT count(*) FROM " + t("teacher_subject_eligibilities") + " WHERE school_id = ? AND teacher_id = ?", sid, teacherId);
        long workloadPolicies = count("SELECT count(*) FROM " + t("teacher_workload_policies") + " WHERE school_id = ? AND teacher_id = ?", sid, teacherId);
        long availabilityRows = count("SELECT count(*) FROM " + t("teacher_slot_preferences") + " WHERE school_id = ? AND teacher_id = ?", sid, teacherId);
        long publishedRefs = count(
                "SELECT count(*) FROM " + t("timetable_versions")
                        + " WHERE school_id = ? AND status IN ('PUBLISHED','SUPERSEDED') AND current_placements_json::text LIKE ?",
                sid, "%" + teacherId + "%"
        );

        Map<String, Long> deps = new LinkedHashMap<>();
        deps.put("teaching_assignments", (long) assignments.size());
        deps.put("weekly_periods", (long) weeklyPeriods);
        deps.put("fixed_periods", fixedPeriods);
        deps.put("substitution_assignments", subAssignments);
        deps.put("teacher_absences", absences);
        deps.put("class_teacher_assignments", classTeacherLinks);
        deps.put("subject_eligibilities", eligibilities);
        deps.put("workload_policies", workloadPolicies);
        deps.put("availability_overrides", availabilityRows);
        deps.put("published_timetable_references", publishedRefs);

        List<String> blockers = new ArrayList<>();
        if (!assignments.isEmpty()) {
            blockers.add(assignments.size() + " teaching assignment(s) (" + weeklyPeriods + " weekly periods) are still assigned to this teacher. Reassign them or remove them explicitly.");
        }
        if (absences > 0) {
            blockers.add(absences + " teacher absence record(s) reference this teacher.");
        }

        List<String> warnings = new ArrayList<>();
        if (ownerLinked) {
            warnings.add("This is the principal teaching profile. Deleting it removes only the teaching record — your login account and school ownership remain protected.");
        }
        if (publishedRefs > 0) {
            warnings.add("Referenced by " + publishedRefs + " published/historical timetable version(s). Existing historical snapshot names are preserved.");
        }
        if (subAssignments > 0) {
            warnings.add("Referenced by " + subAssignments + " substitution record(s). Existing historical substitution records are preserved.");
        }
        if (classTeacherLinks > 0) {
            warnings.add("Assigned as class teacher for " + classTeacherLinks + " class(es). Those class-teacher links will be cleared.");
        }

        List<ReplacementTeacherOption> replacements = loadReplacementOptions(sid, teacherId, assignments);
        return new DeletionPreviewResponse(
                "teacher",
                teacherId,
                label,
                ownerLinked,
                blockers.isEmpty(),
                true,
                blockers,
                warnings,
                deps,
                assignments,
                replacements
        );
    }

    @Transactional
    public TeacherReassignResponse reassignTeacher(AuthorizedSchool school, UUID sourceTeacherId, TeacherReassignRequest request) {
        UUID sid = school.schoolId();
        lockSchool(sid);
        requireRow("SELECT id FROM " + t("teachers") + " WHERE school_id = ? AND id = ?", sid, sourceTeacherId);

        int reassigned = 0;
        int movedLocks = 0;
        Map<UUID, Integer> addedWeeklyByTarget = new HashMap<>();

        for (AssignmentReassignmentItem item : request.reassignments()) {
            if (item.targetTeacherId().equals(sourceTeacherId)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_REASSIGNMENT", "Cannot reassign an assignment to the same teacher.");
            }
            Map<String, Object> assignment = requireRow(
                    "SELECT id, academic_year_id, class_section_id, subject_id, teacher_id FROM " + t("teaching_assignments")
                            + " WHERE school_id = ? AND id = ? AND teacher_id = ?",
                    sid, item.assignmentId(), sourceTeacherId
            );
            UUID yearId = (UUID) assignment.get("academic_year_id");
            UUID classSectionId = (UUID) assignment.get("class_section_id");
            UUID subjectId = (UUID) assignment.get("subject_id");
            UUID targetId = item.targetTeacherId();

            Map<String, Object> targetTeacher = requireRow(
                    "SELECT id, display_name, is_active FROM " + t("teachers") + " WHERE school_id = ? AND id = ?",
                    sid, targetId
            );
            if (!Boolean.TRUE.equals(targetTeacher.get("is_active"))) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "TEACHER_INACTIVE", "Replacement teacher " + targetTeacher.get("display_name") + " is inactive.");
            }

            // Validate subject eligibility (standard-scoped or school-wide for this subject)
            UUID standardId = jdbcTemplate.queryForObject(
                    "SELECT standard_id FROM " + t("class_sections") + " WHERE school_id = ? AND id = ?",
                    UUID.class, sid, classSectionId
            );
            long eligible = count(
                    "SELECT count(*) FROM " + t("teacher_subject_eligibilities")
                            + " WHERE school_id = ? AND teacher_id = ? AND subject_id = ? AND (standard_id IS NULL OR standard_id = ?)",
                    sid, targetId, subjectId, standardId
            );
            if (eligible == 0) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "TEACHER_NOT_ELIGIBLE",
                        "Teacher " + targetTeacher.get("display_name") + " is not eligible for this subject.");
            }

            // Validate workload capacity
            int periods = resolveWeeklyPeriods(sid, yearId, standardId, classSectionId, subjectId);
            int currentPeriods = computeTeacherWeeklyPeriods(sid, yearId, targetId);
            int pendingPeriods = addedWeeklyByTarget.getOrDefault(targetId, 0);
            Integer maxWeekly = jdbcTemplate.query(
                    "SELECT max_weekly_periods FROM " + t("teacher_workload_policies")
                            + " WHERE school_id = ? AND academic_year_id = ? AND teacher_id = ?",
                    rs -> rs.next() ? rs.getInt(1) : null,
                    sid, yearId, targetId
            );
            if (maxWeekly != null && (currentPeriods + pendingPeriods + periods) > maxWeekly) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WORKLOAD_EXCEEDED",
                        "Reassigning this load exceeds " + targetTeacher.get("display_name") + "'s weekly limit (" + maxWeekly + " periods).");
            }
            addedWeeklyByTarget.put(targetId, pendingPeriods + periods);

            // Validate fixed period availability & move locks safely (handling composite FK)
            List<Map<String, Object>> locks = jdbcTemplate.queryForList(
                    "SELECT id, start_time_slot_id, duration_periods, lock_reason FROM " + t("locked_lessons")
                            + " WHERE school_id = ? AND academic_year_id = ? AND teaching_assignment_id = ?",
                    sid, yearId, item.assignmentId()
            );
            List<LockedSlotCopy> lockCopies = new ArrayList<>();
            for (Map<String, Object> lock : locks) {
                UUID lockId = (UUID) lock.get("id");
                List<UUID> slotIds = jdbcTemplate.query(
                        "SELECT time_slot_id FROM " + t("locked_lesson_slots") + " WHERE school_id = ? AND locked_lesson_id = ?",
                        (rs, rn) -> rs.getObject(1, UUID.class),
                        sid, lockId
                );
                for (UUID slotId : slotIds) {
                    long blocked = count(
                            "SELECT count(*) FROM " + t("teacher_slot_preferences")
                                    + " WHERE school_id = ? AND academic_year_id = ? AND teacher_id = ? AND time_slot_id = ? AND preference_type = 'UNAVAILABLE'",
                            sid, yearId, targetId, slotId
                    );
                    if (blocked > 0) {
                        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "TEACHER_UNAVAILABLE",
                                "Replacement teacher " + targetTeacher.get("display_name") + " is unavailable during a fixed period slot.");
                    }
                    long collision = count(
                            "SELECT count(*) FROM " + t("locked_lesson_slots")
                                    + " WHERE school_id = ? AND academic_year_id = ? AND teacher_id = ? AND time_slot_id = ?",
                            sid, yearId, targetId, slotId
                    );
                    if (collision > 0) {
                        throw new ApiException(HttpStatus.CONFLICT, "FIXED_PERIOD_CONFLICT",
                                "Replacement teacher " + targetTeacher.get("display_name") + " already has a fixed period in that slot.");
                    }
                }
                List<UUID> roomIds = jdbcTemplate.query(
                        "SELECT room_id FROM " + t("locked_lesson_rooms") + " WHERE school_id = ? AND lock_id = ?",
                        (rs, rn) -> rs.getObject(1, UUID.class),
                        sid, lockId
                );
                lockCopies.add(new LockedSlotCopy(lockId, yearId, classSectionId, (UUID) lock.get("start_time_slot_id"),
                        ((Number) lock.get("duration_periods")).intValue(), (String) lock.get("lock_reason"), slotIds, roomIds));
            }

            // Temporarily remove locked lessons referencing old (assignment_id, teacher_id), update assignment, re-insert locks with new teacher_id
            for (LockedSlotCopy lc : lockCopies) {
                jdbcTemplate.update("DELETE FROM " + t("locked_lessons") + " WHERE school_id = ? AND id = ?", sid, lc.lockId());
            }
            jdbcTemplate.update(
                    "UPDATE " + t("teaching_assignments") + " SET teacher_id = ?, version_lock = version_lock + 1, updated_at = now() WHERE school_id = ? AND id = ?",
                    targetId, sid, item.assignmentId()
            );
            for (LockedSlotCopy lc : lockCopies) {
                jdbcTemplate.update(
                        "INSERT INTO " + t("locked_lessons")
                                + " (id, school_id, academic_year_id, teaching_assignment_id, class_section_id, teacher_id, start_time_slot_id, duration_periods, lock_reason)"
                                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        lc.lockId(), sid, lc.yearId(), item.assignmentId(), lc.classSectionId(), targetId,
                        lc.startSlotId(), lc.durationPeriods(), lc.reason()
                );
                for (UUID slotId : lc.slotIds()) {
                    jdbcTemplate.update(
                            "INSERT INTO " + t("locked_lesson_slots")
                                    + " (school_id, academic_year_id, locked_lesson_id, class_section_id, teacher_id, time_slot_id)"
                                    + " VALUES (?, ?, ?, ?, ?, ?)",
                            sid, lc.yearId(), lc.lockId(), lc.classSectionId(), targetId, slotId
                    );
                }
                for (UUID roomId : lc.roomIds()) {
                    jdbcTemplate.update(
                            "INSERT INTO " + t("locked_lesson_rooms") + " (school_id, academic_year_id, lock_id, room_id) VALUES (?, ?, ?, ?)",
                            sid, lc.yearId(), lc.lockId(), roomId
                    );
                }
                movedLocks++;
            }
            reassigned++;
        }

        int updatedClassLinks = 0;
        if (request.newClassTeacherId() != null) {
            requireRow("SELECT id FROM " + t("teachers") + " WHERE school_id = ? AND id = ? AND is_active = true", sid, request.newClassTeacherId());
            updatedClassLinks = jdbcTemplate.update(
                    "UPDATE " + t("class_sections") + " SET class_teacher_id = ?, version_lock = version_lock + 1, updated_at = now() WHERE school_id = ? AND class_teacher_id = ?",
                    request.newClassTeacherId(), sid, sourceTeacherId
            );
        }

        boolean deleted = false;
        if (request.deleteAfterReassign()) {
            DeleteResultResponse del = deleteTeacherInternal(school, sourceTeacherId, false, true);
            deleted = del.deleted();
        } else {
            bumpSchoolRevision(sid);
        }

        auditService.record(new AuditCommand(
                sid, school.userId(), "TEACHER_REASSIGNED", "teacher", sourceTeacherId, AuditOutcome.SUCCESS,
                Map.of("reassigned", reassigned, "movedLockedLessons", movedLocks, "deletedSource", deleted)
        ));

        return new TeacherReassignResponse(
                sourceTeacherId, reassigned, movedLocks, updatedClassLinks, deleted,
                deleted
                        ? "Reassigned " + reassigned + " assignment(s) and deleted the teacher profile."
                        : "Reassigned " + reassigned + " assignment(s) successfully."
        );
    }

    @Transactional
    public DeleteResultResponse deleteTeacher(AuthorizedSchool school, UUID teacherId, boolean cascadeAssignments, boolean clearClassTeacher) {
        return deleteTeacherInternal(school, teacherId, cascadeAssignments, clearClassTeacher);
    }

    private DeleteResultResponse deleteTeacherInternal(AuthorizedSchool school, UUID teacherId, boolean cascadeAssignments, boolean clearClassTeacher) {
        UUID sid = school.schoolId();
        Map<String, Long> removed = callJsonDelete(
                "SELECT " + t("fn_delete_teacher_safe") + "(?, ?, ?, ?)::text",
                "TEACHER_HAS_DEPENDENCIES",
                "This teacher still has dependent assignments or absences. Reassign or enable dependency removal first.",
                sid, teacherId, cascadeAssignments, clearClassTeacher
        );
        auditService.record(new AuditCommand(
                sid, school.userId(), "TEACHER_DELETED", "teacher", teacherId, AuditOutcome.SUCCESS,
                Map.of("removed", removed)
        ));
        return new DeleteResultResponse("teacher", teacherId, true, removed, "Teacher permanently deleted. Login accounts and historical timetables remain protected.");
    }

    @Transactional
    public BulkActionResponse bulkTeachers(AuthorizedSchool school, BulkActionRequest request) {
        UUID sid = school.schoolId();
        lockSchool(sid);
        List<BulkItemResult> results = new ArrayList<>();
        int ok = 0;
        for (UUID id : new HashSet<>(request.ids())) {
            try {
                if (request.action() == BulkActionType.ACTIVATE || request.action() == BulkActionType.DEACTIVATE) {
                    boolean active = request.action() == BulkActionType.ACTIVATE;
                    int updated = jdbcTemplate.update(
                            "UPDATE " + t("teachers") + " SET is_active = ?, version_lock = version_lock + 1, updated_at = now() WHERE school_id = ? AND id = ?",
                            active, sid, id
                    );
                    if (updated == 0) {
                        results.add(new BulkItemResult(id, false, "NOT_FOUND", "Teacher not found."));
                    } else {
                        ok++;
                        results.add(new BulkItemResult(id, true, "OK", active ? "Activated." : "Deactivated."));
                    }
                } else {
                    deleteTeacherInternal(school, id, request.cascadeDependencies(), true);
                    ok++;
                    results.add(new BulkItemResult(id, true, "DELETED", "Deleted."));
                }
            } catch (ApiException ex) {
                results.add(new BulkItemResult(id, false, ex.errorCode(), ex.getMessage()));
            }
        }
        bumpSchoolRevision(sid);
        if (request.action() == BulkActionType.DELETE) {
            auditService.record(new AuditCommand(
                    sid, school.userId(), "TEACHERS_BULK_DELETED", "teacher", null, AuditOutcome.SUCCESS,
                    Map.of("requested", request.ids().size(), "succeeded", ok)
            ));
        }
        return new BulkActionResponse(request.action(), request.ids().size(), ok, results.size() - ok, results);
    }

    // -------------------------------------------------------------------------
    // STANDARDS & CLASS SECTIONS
    // -------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public DeletionPreviewResponse previewStandardDeletion(AuthorizedSchool school, UUID standardId) {
        UUID sid = school.schoolId();
        Map<String, Object> std = requireRow("SELECT id, code, name FROM " + t("standards") + " WHERE school_id = ? AND id = ?", sid, standardId);
        long classes = count("SELECT count(*) FROM " + t("class_sections") + " WHERE school_id = ? AND standard_id = ?", sid, standardId);
        long reqs = count("SELECT count(*) FROM " + t("subject_requirements") + " WHERE school_id = ? AND standard_id = ?", sid, standardId);
        long elig = count("SELECT count(*) FROM " + t("teacher_subject_eligibilities") + " WHERE school_id = ? AND standard_id = ?", sid, standardId);
        long prefs = count("SELECT count(*) FROM " + t("subject_slot_preferences") + " WHERE school_id = ? AND standard_id = ?", sid, standardId);
        long roomReqs = count("SELECT count(*) FROM " + t("subject_room_requirements") + " WHERE school_id = ? AND standard_id = ?", sid, standardId);
        Map<String, Long> deps = new LinkedHashMap<>();
        deps.put("class_sections", classes);
        deps.put("curriculum_requirements", reqs);
        deps.put("teacher_eligibilities", elig);
        deps.put("subject_slot_preferences", prefs);
        deps.put("subject_room_requirements", roomReqs);
        List<String> blockers = classes > 0 ? List.of(classes + " class division(s) belong to this standard.") : List.of();
        return new DeletionPreviewResponse("standard", standardId, std.get("name") + " (" + std.get("code") + ")", false, blockers.isEmpty(), true, blockers, List.of(), deps, List.of(), List.of());
    }

    @Transactional
    public DeleteResultResponse deleteStandard(AuthorizedSchool school, UUID standardId, boolean cascade) {
        UUID sid = school.schoolId();
        Map<String, Long> removed = callJsonDelete(
                "SELECT " + t("fn_delete_standard_safe") + "(?, ?, ?)::text",
                "STANDARD_HAS_CLASSES",
                "Delete or enable cascade removal for the class division(s) inside this standard first.",
                sid, standardId, cascade
        );
        auditService.record(new AuditCommand(sid, school.userId(), "STANDARD_DELETED", "standard", standardId, AuditOutcome.SUCCESS, Map.of("removed", removed)));
        return new DeleteResultResponse("standard", standardId, true, removed, "Standard deleted permanently.");
    }

    @Transactional(readOnly = true)
    public DeletionPreviewResponse previewClassSectionDeletion(AuthorizedSchool school, UUID classSectionId) {
        UUID sid = school.schoolId();
        Map<String, Object> cs = requireRow(
                "SELECT cs.id, cs.division_label, s.name AS std_name FROM " + t("class_sections") + " cs JOIN " + t("standards") + " s ON s.id = cs.standard_id AND s.school_id = cs.school_id WHERE cs.school_id = ? AND cs.id = ?",
                sid, classSectionId
        );
        Map<String, Long> deps = new LinkedHashMap<>();
        deps.put("teaching_assignments", count("SELECT count(*) FROM " + t("teaching_assignments") + " WHERE school_id = ? AND class_section_id = ?", sid, classSectionId));
        deps.put("fixed_periods", count("SELECT count(*) FROM " + t("locked_lessons") + " WHERE school_id = ? AND class_section_id = ?", sid, classSectionId));
        deps.put("curriculum_overrides", count("SELECT count(*) FROM " + t("subject_requirements") + " WHERE school_id = ? AND class_section_id = ?", sid, classSectionId));
        deps.put("subject_slot_preferences", count("SELECT count(*) FROM " + t("subject_slot_preferences") + " WHERE school_id = ? AND class_section_id = ?", sid, classSectionId));
        deps.put("class_room_policies", count("SELECT count(*) FROM " + t("class_room_policies") + " WHERE school_id = ? AND class_section_id = ?", sid, classSectionId));
        deps.put("subject_room_requirements", count("SELECT count(*) FROM " + t("subject_room_requirements") + " WHERE school_id = ? AND class_section_id = ?", sid, classSectionId));
        deps.put("availability_overrides", count("SELECT count(*) FROM " + t("class_slot_unavailabilities") + " WHERE school_id = ? AND class_section_id = ?", sid, classSectionId));
        List<String> blockers = deps.get("teaching_assignments") > 0 ? List.of(deps.get("teaching_assignments") + " teaching assignment(s) exist for this class.") : List.of();
        return new DeletionPreviewResponse("class_section", classSectionId, cs.get("std_name") + " " + cs.get("division_label"), false, blockers.isEmpty(), true, blockers, List.of("Historical published timetable snapshots remain preserved."), deps, List.of(), List.of());
    }

    @Transactional
    public DeleteResultResponse deleteClassSection(AuthorizedSchool school, UUID classSectionId, boolean cascade) {
        return deleteClassSectionInternal(school, classSectionId, cascade);
    }

    private DeleteResultResponse deleteClassSectionInternal(AuthorizedSchool school, UUID classSectionId, boolean cascade) {
        UUID sid = school.schoolId();
        Map<String, Long> removed = callJsonDelete(
                "SELECT " + t("fn_delete_class_section_safe") + "(?, ?, ?)::text",
                "CLASS_HAS_DEPENDENCIES",
                "This class has dependent teaching assignments. Confirm dependency removal to delete it.",
                sid, classSectionId, cascade
        );
        auditService.record(new AuditCommand(sid, school.userId(), "CLASS_DELETED", "class_section", classSectionId, AuditOutcome.SUCCESS, Map.of("removed", removed)));
        return new DeleteResultResponse("class_section", classSectionId, true, removed, "Class division deleted permanently.");
    }

    @Transactional
    public BulkActionResponse bulkClassSections(AuthorizedSchool school, BulkActionRequest request) {
        UUID sid = school.schoolId();
        lockSchool(sid);
        List<BulkItemResult> results = new ArrayList<>();
        int ok = 0;
        for (UUID id : new HashSet<>(request.ids())) {
            try {
                if (request.action() == BulkActionType.ACTIVATE || request.action() == BulkActionType.DEACTIVATE) {
                    boolean active = request.action() == BulkActionType.ACTIVATE;
                    int updated = jdbcTemplate.update(
                            "UPDATE " + t("class_sections") + " SET is_active = ?, version_lock = version_lock + 1, updated_at = now() WHERE school_id = ? AND id = ?",
                            active, sid, id
                    );
                    if (updated == 0) results.add(new BulkItemResult(id, false, "NOT_FOUND", "Class not found."));
                    else { ok++; results.add(new BulkItemResult(id, true, "OK", active ? "Activated." : "Deactivated.")); }
                } else {
                    deleteClassSectionInternal(school, id, request.cascadeDependencies());
                    ok++;
                    results.add(new BulkItemResult(id, true, "DELETED", "Deleted."));
                }
            } catch (ApiException ex) {
                results.add(new BulkItemResult(id, false, ex.errorCode(), ex.getMessage()));
            }
        }
        bumpSchoolRevision(sid);
        return new BulkActionResponse(request.action(), request.ids().size(), ok, results.size() - ok, results);
    }

    // -------------------------------------------------------------------------
    // SUBJECTS
    // -------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public DeletionPreviewResponse previewSubjectDeletion(AuthorizedSchool school, UUID subjectId) {
        UUID sid = school.schoolId();
        Map<String, Object> subj = requireRow("SELECT id, code, name FROM " + t("subjects") + " WHERE school_id = ? AND id = ?", sid, subjectId);
        Map<String, Long> deps = new LinkedHashMap<>();
        deps.put("teaching_assignments", count("SELECT count(*) FROM " + t("teaching_assignments") + " WHERE school_id = ? AND subject_id = ?", sid, subjectId));
        deps.put("curriculum_requirements", count("SELECT count(*) FROM " + t("subject_requirements") + " WHERE school_id = ? AND subject_id = ?", sid, subjectId));
        deps.put("teacher_eligibilities", count("SELECT count(*) FROM " + t("teacher_subject_eligibilities") + " WHERE school_id = ? AND subject_id = ?", sid, subjectId));
        deps.put("subject_room_requirements", count("SELECT count(*) FROM " + t("subject_room_requirements") + " WHERE school_id = ? AND subject_id = ?", sid, subjectId));
        deps.put("subject_slot_preferences", count("SELECT count(*) FROM " + t("subject_slot_preferences") + " WHERE school_id = ? AND subject_id = ?", sid, subjectId));
        long fixed = count(
                "SELECT count(*) FROM " + t("locked_lessons") + " ll JOIN " + t("teaching_assignments") + " ta ON ta.id = ll.teaching_assignment_id AND ta.school_id = ll.school_id WHERE ll.school_id = ? AND ta.subject_id = ?",
                sid, subjectId
        );
        deps.put("fixed_periods", fixed);
        List<String> blockers = deps.get("teaching_assignments") > 0 ? List.of(deps.get("teaching_assignments") + " teaching assignment(s) reference this subject.") : List.of();
        return new DeletionPreviewResponse("subject", subjectId, subj.get("name") + " (" + subj.get("code") + ")", false, blockers.isEmpty(), true, blockers, List.of("Historical published timetable snapshots remain preserved."), deps, List.of(), List.of());
    }

    @Transactional
    public DeleteResultResponse deleteSubject(AuthorizedSchool school, UUID subjectId, boolean cascade) {
        UUID sid = school.schoolId();
        Map<String, Long> removed = callJsonDelete(
                "SELECT " + t("fn_delete_subject_safe") + "(?, ?, ?)::text",
                "SUBJECT_HAS_DEPENDENCIES",
                "This subject has dependent teaching assignments. Confirm dependency removal to delete it.",
                sid, subjectId, cascade
        );
        auditService.record(new AuditCommand(sid, school.userId(), "SUBJECT_DELETED", "subject", subjectId, AuditOutcome.SUCCESS, Map.of("removed", removed)));
        return new DeleteResultResponse("subject", subjectId, true, removed, "Subject deleted permanently.");
    }

    @Transactional
    public BulkActionResponse bulkSubjects(AuthorizedSchool school, BulkActionRequest request) {
        UUID sid = school.schoolId();
        lockSchool(sid);
        List<BulkItemResult> results = new ArrayList<>();
        int ok = 0;
        for (UUID id : new HashSet<>(request.ids())) {
            try {
                if (request.action() == BulkActionType.ACTIVATE || request.action() == BulkActionType.DEACTIVATE) {
                    boolean active = request.action() == BulkActionType.ACTIVATE;
                    int updated = jdbcTemplate.update(
                            "UPDATE " + t("subjects") + " SET is_active = ?, version_lock = version_lock + 1, updated_at = now() WHERE school_id = ? AND id = ?",
                            active, sid, id
                    );
                    if (updated == 0) results.add(new BulkItemResult(id, false, "NOT_FOUND", "Subject not found."));
                    else { ok++; results.add(new BulkItemResult(id, true, "OK", active ? "Activated." : "Deactivated.")); }
                } else {
                    deleteSubject(school, id, request.cascadeDependencies());
                    ok++;
                    results.add(new BulkItemResult(id, true, "DELETED", "Deleted."));
                }
            } catch (ApiException ex) {
                results.add(new BulkItemResult(id, false, ex.errorCode(), ex.getMessage()));
            }
        }
        bumpSchoolRevision(sid);
        return new BulkActionResponse(request.action(), request.ids().size(), ok, results.size() - ok, results);
    }

    // -------------------------------------------------------------------------
    // ROOMS
    // -------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public DeletionPreviewResponse previewRoomDeletion(AuthorizedSchool school, UUID roomId) {
        UUID sid = school.schoolId();
        Map<String, Object> room = requireRow("SELECT id, room_code, display_name FROM " + t("rooms") + " WHERE school_id = ? AND id = ?", sid, roomId);
        Map<String, Long> deps = new LinkedHashMap<>();
        deps.put("availability_overrides", count("SELECT count(*) FROM " + t("room_availability_overrides") + " WHERE school_id = ? AND room_id = ?", sid, roomId));
        deps.put("class_home_room_links", count("SELECT count(*) FROM " + t("class_room_policies") + " WHERE school_id = ? AND home_room_id = ?", sid, roomId));
        deps.put("subject_mandatory_links", count("SELECT count(*) FROM " + t("subject_room_requirements") + " WHERE school_id = ? AND mandatory_room_id = ?", sid, roomId));
        deps.put("subject_preferred_links", count("SELECT count(*) FROM " + t("subject_room_requirements") + " WHERE school_id = ? AND preferred_room_id = ?", sid, roomId));
        deps.put("locked_lesson_rooms", count("SELECT count(*) FROM " + t("locked_lesson_rooms") + " WHERE school_id = ? AND room_id = ?", sid, roomId));
        long blocking = deps.get("subject_mandatory_links") + deps.get("locked_lesson_rooms");
        List<String> blockers = blocking > 0 ? List.of("Referenced as a mandatory room or pinned to fixed period(s).") : List.of();
        return new DeletionPreviewResponse("room", roomId, room.get("display_name") + " (" + room.get("room_code") + ")", false, blockers.isEmpty(), true, blockers, List.of("Historical published timetable snapshots remain preserved."), deps, List.of(), List.of());
    }

    @Transactional
    public DeleteResultResponse deleteRoom(AuthorizedSchool school, UUID roomId, boolean cascade) {
        UUID sid = school.schoolId();
        Map<String, Long> removed = callJsonDelete(
                "SELECT " + t("fn_delete_room_safe") + "(?, ?, ?)::text",
                "ROOM_HAS_DEPENDENCIES",
                "This room is linked to mandatory subject requirements or fixed periods.",
                sid, roomId, cascade
        );
        auditService.record(new AuditCommand(sid, school.userId(), "ROOM_DELETED", "room", roomId, AuditOutcome.SUCCESS, Map.of("removed", removed)));
        return new DeleteResultResponse("room", roomId, true, removed, "Room deleted permanently.");
    }

    @Transactional
    public BulkActionResponse bulkRooms(AuthorizedSchool school, BulkActionRequest request) {
        UUID sid = school.schoolId();
        lockSchool(sid);
        List<BulkItemResult> results = new ArrayList<>();
        int ok = 0;
        for (UUID id : new HashSet<>(request.ids())) {
            try {
                if (request.action() == BulkActionType.ACTIVATE || request.action() == BulkActionType.DEACTIVATE) {
                    boolean active = request.action() == BulkActionType.ACTIVATE;
                    int updated = jdbcTemplate.update(
                            "UPDATE " + t("rooms") + " SET active = ?, version_lock = version_lock + 1, updated_at = now() WHERE school_id = ? AND id = ?",
                            active, sid, id
                    );
                    if (updated == 0) results.add(new BulkItemResult(id, false, "NOT_FOUND", "Room not found."));
                    else { ok++; results.add(new BulkItemResult(id, true, "OK", active ? "Activated." : "Deactivated.")); }
                } else {
                    deleteRoom(school, id, request.cascadeDependencies());
                    ok++;
                    results.add(new BulkItemResult(id, true, "DELETED", "Deleted."));
                }
            } catch (ApiException ex) {
                results.add(new BulkItemResult(id, false, ex.errorCode(), ex.getMessage()));
            }
        }
        bumpSchoolRevision(sid);
        return new BulkActionResponse(request.action(), request.ids().size(), ok, results.size() - ok, results);
    }

    // -------------------------------------------------------------------------
    // TIMETABLES, GENERATION JOBS, SUBSTITUTIONS, IMPORTS, YEARS, RULES
    // -------------------------------------------------------------------------

    @Transactional
    public DeleteResultResponse deleteTimetableDraft(AuthorizedSchool school, UUID versionId) {
        UUID sid = school.schoolId();
        try {
            Integer deleted = jdbcTemplate.queryForObject("SELECT " + t("fn_delete_timetable_draft") + "(?, ?)", Integer.class, sid, versionId);
            if (deleted == null || deleted == 0) {
                throw new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Timetable draft not found.");
            }
            return new DeleteResultResponse("timetable_draft", versionId, true, Map.of("timetable_versions", 1L), "Draft timetable deleted permanently.");
        } catch (DataAccessException ex) {
            Throwable root = ex.getMostSpecificCause();
            if (root != null && root.getMessage() != null && root.getMessage().contains("CANNOT_DELETE_IMMUTABLE_TIMETABLE")) {
                throw new ApiException(HttpStatus.CONFLICT, "IMMUTABLE_TIMETABLE", "Published and superseded timetables cannot be deleted individually. Use Data management → Clear timetables with the published option enabled.");
            }
            throw ex;
        }
    }

    @Transactional
    public BulkActionResponse bulkDeleteTimetableDrafts(AuthorizedSchool school, BulkDeleteIdsRequest request) {
        List<BulkItemResult> results = new ArrayList<>();
        int ok = 0;
        for (UUID id : new HashSet<>(request.ids())) {
            try {
                deleteTimetableDraft(school, id);
                ok++;
                results.add(new BulkItemResult(id, true, "DELETED", "Draft deleted."));
            } catch (ApiException ex) {
                results.add(new BulkItemResult(id, false, ex.errorCode(), ex.getMessage()));
            }
        }
        return new BulkActionResponse(BulkActionType.DELETE, request.ids().size(), ok, results.size() - ok, results);
    }

    @Transactional
    public DeleteResultResponse deleteGenerationJob(AuthorizedSchool school, UUID jobId) {
        UUID sid = school.schoolId();
        try {
            Integer deleted = jdbcTemplate.queryForObject("SELECT " + t("fn_delete_generation_job") + "(?, ?)", Integer.class, sid, jobId);
            if (deleted == null || deleted == 0) {
                throw new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Generation job not found.");
            }
            return new DeleteResultResponse("generation_job", jobId, true, Map.of("generation_jobs", 1L), "Generation job and its alternatives deleted permanently.");
        } catch (DataAccessException ex) {
            Throwable root = ex.getMostSpecificCause();
            String sqlState = (root instanceof SQLException sqle) ? sqle.getSQLState() : "";
            if ("55P03".equals(sqlState) || (root != null && String.valueOf(root.getMessage()).contains("ACTIVE_GENERATION_JOB"))) {
                throw new ApiException(HttpStatus.CONFLICT, "ACTIVE_GENERATION_JOB", "Cancel the running or queued job before deleting it.");
            }
            throw ex;
        }
    }

    @Transactional
    public BulkActionResponse bulkDeleteGenerationJobs(AuthorizedSchool school, BulkDeleteIdsRequest request) {
        List<BulkItemResult> results = new ArrayList<>();
        int ok = 0;
        for (UUID id : new HashSet<>(request.ids())) {
            try {
                deleteGenerationJob(school, id);
                ok++;
                results.add(new BulkItemResult(id, true, "DELETED", "Job deleted."));
            } catch (ApiException ex) {
                results.add(new BulkItemResult(id, false, ex.errorCode(), ex.getMessage()));
            }
        }
        return new BulkActionResponse(BulkActionType.DELETE, request.ids().size(), ok, results.size() - ok, results);
    }

    @Transactional
    public DeleteResultResponse deleteTeacherAbsence(AuthorizedSchool school, UUID absenceId) {
        return callSimpleDelete(school.schoolId(), "teacher_absence", absenceId, "teacher_absence", "Absence record deleted permanently.");
    }

    @Transactional
    public DeleteResultResponse deleteSubstitutionPlan(AuthorizedSchool school, UUID planId) {
        UUID sid = school.schoolId();
        Integer deleted = jdbcTemplate.queryForObject("SELECT " + t("fn_delete_substitution_plan") + "(?, ?)", Integer.class, sid, planId);
        if (deleted == null || deleted == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Substitution plan not found.");
        }
        return new DeleteResultResponse("substitution_plan", planId, true, Map.of("substitution_plans", 1L), "Substitution plan deleted permanently.");
    }

    @Transactional
    public DeleteResultResponse deleteImportBatch(AuthorizedSchool school, UUID batchId) {
        return callSimpleDelete(school.schoolId(), "import_batch", batchId, "import_batch", "Import history entry removed.");
    }

    @Transactional
    public DeleteResultResponse deleteAcademicYear(AuthorizedSchool school, UUID yearId) {
        return callSimpleDelete(school.schoolId(), "empty_academic_year", yearId, "academic_year", "Empty academic year deleted permanently.");
    }

    @Transactional
    public DeleteResultResponse deleteRuleProfile(AuthorizedSchool school, UUID profileId) {
        return callSimpleDelete(school.schoolId(), "scheduling_rule_profile", profileId, "scheduling_rule_profile", "Rule profile deleted.");
    }

    private DeleteResultResponse callSimpleDelete(UUID schoolId, String kind, UUID id, String entityType, String successMsg) {
        try {
            Integer deleted = jdbcTemplate.queryForObject("SELECT " + t("fn_delete_simple_scoped_record") + "(?, ?, ?)", Integer.class, schoolId, kind, id);
            if (deleted == null || deleted == 0) {
                throw new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The requested resource was not found.");
            }
            return new DeleteResultResponse(entityType, id, true, Map.of(entityType, 1L), successMsg);
        } catch (DataAccessException ex) {
            Throwable root = ex.getMostSpecificCause();
            String msg = root != null && root.getMessage() != null ? root.getMessage() : "";
            if (msg.contains("ACADEMIC_YEAR_NOT_EMPTY")) {
                throw new ApiException(HttpStatus.CONFLICT, "ACADEMIC_YEAR_NOT_EMPTY", "This academic year contains data. Use Data management → Reset academic year to clear it safely.");
            }
            if (msg.contains("DEFAULT_RULE_PROFILE")) {
                throw new ApiException(HttpStatus.CONFLICT, "DEFAULT_RULE_PROFILE", "The default scheduling rule profile cannot be deleted.");
            }
            throw ex;
        }
    }

    private Map<String, Long> callJsonDelete(String sql, String depCode, String depMsg, Object... args) {
        try {
            String json = jdbcTemplate.queryForObject(sql, String.class, args);
            Map<String, Long> out = new LinkedHashMap<>();
            if (json != null && json.startsWith("{")) {
                String inner = json.substring(1, json.length() - 1).trim();
                if (!inner.isEmpty()) {
                    for (String pair : inner.split(",")) {
                        String[] kv = pair.split(":");
                        if (kv.length == 2) {
                            String k = kv[0].trim().replace("\"", "");
                            if (!"deleted".equals(k)) {
                                out.put(k, Long.parseLong(kv[1].trim()));
                            }
                        }
                    }
                }
            }
            return out;
        } catch (DataAccessException ex) {
            Throwable root = ex.getMostSpecificCause();
            String msg = root != null && root.getMessage() != null ? root.getMessage() : "";
            String sqlState = (root instanceof SQLException sqle) ? sqle.getSQLState() : "";
            if ("P0002".equals(sqlState) || msg.contains("NOT_FOUND")) {
                throw new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The requested resource was not found.");
            }
            if (msg.contains(depCode)) {
                throw new ApiException(HttpStatus.CONFLICT, depCode, depMsg);
            }
            throw ex;
        }
    }

    // -------------------------------------------------------------------------
    // HELPERS
    // -------------------------------------------------------------------------

    private List<AssignmentSummary> loadTeacherAssignments(UUID sid, UUID teacherId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT ta.id, ta.academic_year_id, cs.standard_id, ta.class_section_id, st.name || ' ' || cs.division_label AS class_label,"
                        + " ta.subject_id, subj.code AS subject_code, subj.name AS subject_name"
                        + " FROM " + t("teaching_assignments") + " ta"
                        + " JOIN " + t("class_sections") + " cs ON cs.id = ta.class_section_id AND cs.school_id = ta.school_id"
                        + " JOIN " + t("standards") + " st ON st.id = cs.standard_id AND st.school_id = ta.school_id"
                        + " JOIN " + t("subjects") + " subj ON subj.id = ta.subject_id AND subj.school_id = ta.school_id"
                        + " WHERE ta.school_id = ? AND ta.teacher_id = ? ORDER BY class_label, subject_code",
                sid, teacherId
        );
        List<AssignmentSummary> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            UUID aid = (UUID) r.get("id");
            UUID yearId = (UUID) r.get("academic_year_id");
            UUID stdId = (UUID) r.get("standard_id");
            UUID csId = (UUID) r.get("class_section_id");
            UUID subjId = (UUID) r.get("subject_id");
            int wp = resolveWeeklyPeriods(sid, yearId, stdId, csId, subjId);
            long locks = count("SELECT count(*) FROM " + t("locked_lessons") + " WHERE school_id = ? AND teaching_assignment_id = ?", sid, aid);
            out.add(new AssignmentSummary(aid, yearId, stdId, csId, (String) r.get("class_label"), subjId, (String) r.get("subject_code"), (String) r.get("subject_name"), wp, locks));
        }
        return out;
    }

    private List<ReplacementTeacherOption> loadReplacementOptions(UUID sid, UUID excludedTeacherId, List<AssignmentSummary> assignments) {
        if (assignments.isEmpty()) {
            return List.of();
        }
        Set<UUID> neededSubjects = new HashSet<>();
        UUID refYearId = assignments.getFirst().academicYearId();
        for (AssignmentSummary a : assignments) neededSubjects.add(a.subjectId());

        List<Map<String, Object>> candidates = jdbcTemplate.queryForList(
                "SELECT t.id, t.teacher_code, t.display_name, t.is_active,"
                        + " (SELECT twp.max_weekly_periods FROM " + t("teacher_workload_policies") + " twp WHERE twp.school_id = t.school_id AND twp.academic_year_id = ? AND twp.teacher_id = t.id) AS max_weekly"
                        + " FROM " + t("teachers") + " t WHERE t.school_id = ? AND t.id <> ? AND t.is_active = true ORDER BY t.display_name",
                refYearId, sid, excludedTeacherId
        );
        List<ReplacementTeacherOption> options = new ArrayList<>();
        for (Map<String, Object> c : candidates) {
            UUID tid = (UUID) c.get("id");
            List<UUID> eligSubjs = jdbcTemplate.query(
                    "SELECT DISTINCT subject_id FROM " + t("teacher_subject_eligibilities") + " WHERE school_id = ? AND teacher_id = ?",
                    (rs, rn) -> rs.getObject(1, UUID.class), sid, tid
            );
            boolean matchesAny = eligSubjs.stream().anyMatch(neededSubjects::contains);
            if (!matchesAny) continue;
            int currentPeriods = computeTeacherWeeklyPeriods(sid, refYearId, tid);
            Integer maxWeekly = c.get("max_weekly") != null ? ((Number) c.get("max_weekly")).intValue() : null;
            options.add(new ReplacementTeacherOption(tid, (String) c.get("teacher_code"), (String) c.get("display_name"), true, currentPeriods, maxWeekly, eligSubjs));
        }
        return options;
    }

    private int computeTeacherWeeklyPeriods(UUID sid, UUID yearId, UUID teacherId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT ta.class_section_id, cs.standard_id, ta.subject_id FROM " + t("teaching_assignments") + " ta"
                        + " JOIN " + t("class_sections") + " cs ON cs.id = ta.class_section_id AND cs.school_id = ta.school_id"
                        + " WHERE ta.school_id = ? AND ta.academic_year_id = ? AND ta.teacher_id = ? AND ta.is_active = true",
                sid, yearId, teacherId
        );
        int sum = 0;
        for (Map<String, Object> r : rows) {
            sum += resolveWeeklyPeriods(sid, yearId, (UUID) r.get("standard_id"), (UUID) r.get("class_section_id"), (UUID) r.get("subject_id"));
        }
        return sum;
    }

    private int resolveWeeklyPeriods(UUID sid, UUID yearId, UUID standardId, UUID classSectionId, UUID subjectId) {
        Integer divOverride = jdbcTemplate.query(
                "SELECT weekly_periods FROM " + t("subject_requirements")
                        + " WHERE school_id = ? AND academic_year_id = ? AND class_section_id = ? AND subject_id = ? AND is_active = true LIMIT 1",
                rs -> rs.next() ? rs.getInt(1) : null, sid, yearId, classSectionId, subjectId
        );
        if (divOverride != null) return divOverride;
        Integer stdDefault = jdbcTemplate.query(
                "SELECT weekly_periods FROM " + t("subject_requirements")
                        + " WHERE school_id = ? AND academic_year_id = ? AND standard_id = ? AND class_section_id IS NULL AND subject_id = ? AND is_active = true LIMIT 1",
                rs -> rs.next() ? rs.getInt(1) : null, sid, yearId, standardId, subjectId
        );
        return stdDefault != null ? stdDefault : 0;
    }

    private void lockSchool(UUID schoolId) {
        jdbcTemplate.queryForObject("SELECT id FROM " + t("schools") + " WHERE id = ? FOR UPDATE", UUID.class, schoolId);
    }

    private void bumpSchoolRevision(UUID schoolId) {
        jdbcTemplate.update(
                "UPDATE " + t("schools") + " SET scheduling_config_revision = scheduling_config_revision + 1, version_lock = version_lock + 1, updated_at = now() WHERE id = ?",
                schoolId
        );
    }

    private Map<String, Object> requireRow(String sql, Object... args) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql, args);
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The requested resource was not found.");
        }
        return rows.getFirst();
    }

    private long count(String sql, Object... args) {
        Long val = jdbcTemplate.queryForObject(sql, Long.class, args);
        return val != null ? val : 0L;
    }

    private record LockedSlotCopy(
            UUID lockId,
            UUID yearId,
            UUID classSectionId,
            UUID startSlotId,
            int durationPeriods,
            String reason,
            List<UUID> slotIds,
            List<UUID> roomIds
    ) {
    }
}
