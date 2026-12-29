package io.github.mohammadm01.ismtimetables.substitution.infrastructure;

import io.github.mohammadm01.ismtimetables.config.AppProperties;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AbsenceCategory;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AbsenceScope;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AbsenceStatus;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AssignmentSource;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AssignmentStatus;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.DailyHistoryRow;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.EligibilityMode;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.MonthlyWorkloadRow;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.PlanStatus;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionPolicy;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Tenant-scoped JDBC repository for Phase F12 substitution tables ({@code V14}).
 * Every query strictly filters by {@code school_id}.
 */
@Repository
public class SubstitutionStore {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final String s;

    public SubstitutionStore(JdbcTemplate jdbc, ObjectMapper mapper, AppProperties props) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.s = props.databaseSchema();
    }

    public SubstitutionPolicy loadPolicy(UUID schoolId, UUID yearId) {
        List<SubstitutionPolicy> rows = jdbc.query(
                "SELECT * FROM " + s + ".substitution_policies WHERE school_id = ? AND academic_year_id = ?",
                (rs, i) -> new SubstitutionPolicy(
                        rs.getObject("id", UUID.class),
                        rs.getObject("school_id", UUID.class),
                        rs.getObject("academic_year_id", UUID.class),
                        EligibilityMode.valueOf(rs.getString("eligibility_mode")),
                        rs.getBoolean("allow_principal_substitution"),
                        rs.getBoolean("respect_protected_free_periods"),
                        rs.getInt("max_substitutions_per_day"),
                        rs.getInt("max_substitutions_per_week"),
                        rs.getInt("weight_subject_match"),
                        rs.getInt("weight_class_familiarity"),
                        rs.getInt("weight_recent_sub_load"),
                        rs.getInt("weight_daily_load"),
                        rs.getInt("weight_consecutive"),
                        rs.getInt("weight_free_time"),
                        rs.getLong("version_lock")
                ),
                schoolId, yearId
        );
        return rows.isEmpty() ? SubstitutionPolicy.defaults(schoolId, yearId) : rows.get(0);
    }

    public SubstitutionPolicy upsertPolicy(SubstitutionPolicy p, Instant now) {
        UUID id = p.id() != null ? p.id() : UUID.randomUUID();
        jdbc.update(
                "INSERT INTO " + s + ".substitution_policies ("
                        + "id, school_id, academic_year_id, eligibility_mode, allow_principal_substitution, "
                        + "respect_protected_free_periods, max_substitutions_per_day, max_substitutions_per_week, "
                        + "weight_subject_match, weight_class_familiarity, weight_recent_sub_load, "
                        + "weight_daily_load, weight_consecutive, weight_free_time, version_lock, created_at, updated_at"
                        + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,0,?,?) "
                        + "ON CONFLICT (school_id, academic_year_id) DO UPDATE SET "
                        + "eligibility_mode = EXCLUDED.eligibility_mode, "
                        + "allow_principal_substitution = EXCLUDED.allow_principal_substitution, "
                        + "respect_protected_free_periods = EXCLUDED.respect_protected_free_periods, "
                        + "max_substitutions_per_day = EXCLUDED.max_substitutions_per_day, "
                        + "max_substitutions_per_week = EXCLUDED.max_substitutions_per_week, "
                        + "weight_subject_match = EXCLUDED.weight_subject_match, "
                        + "weight_class_familiarity = EXCLUDED.weight_class_familiarity, "
                        + "weight_recent_sub_load = EXCLUDED.weight_recent_sub_load, "
                        + "weight_daily_load = EXCLUDED.weight_daily_load, "
                        + "weight_consecutive = EXCLUDED.weight_consecutive, "
                        + "weight_free_time = EXCLUDED.weight_free_time, "
                        + "version_lock = " + s + ".substitution_policies.version_lock + 1, "
                        + "updated_at = EXCLUDED.updated_at",
                id, p.schoolId(), p.academicYearId(), p.eligibilityMode().name(),
                p.allowPrincipalSubstitution(), p.respectProtectedFreePeriods(),
                p.maxSubstitutionsPerDay(), p.maxSubstitutionsPerWeek(),
                p.weightSubjectMatch(), p.weightClassFamiliarity(), p.weightRecentSubLoad(),
                p.weightDailyLoad(), p.weightConsecutive(), p.weightFreeTime(),
                Timestamp.from(now), Timestamp.from(now)
        );
        return loadPolicy(p.schoolId(), p.academicYearId());
    }

    public record RawAbsence(
            UUID id, UUID schoolId, UUID yearId, UUID teacherId,
            LocalDate startDate, LocalDate endDate, AbsenceScope scope,
            List<UUID> slotIds, AbsenceCategory category, String privateNotes,
            AbsenceStatus status, long versionLock, Instant createdAt, Instant updatedAt
    ) {}

    public boolean hasOverlappingActiveAbsence(
            UUID schoolId, UUID yearId, UUID teacherId,
            LocalDate start, LocalDate end, UUID excludeId
    ) {
        Integer cnt = excludeId == null
                ? jdbc.queryForObject(
                        "SELECT count(*) FROM " + s + ".teacher_absences "
                                + "WHERE school_id = ? AND academic_year_id = ? AND teacher_id = ? AND status = 'ACTIVE' "
                                + "AND start_date <= ? AND end_date >= ?",
                        Integer.class, schoolId, yearId, teacherId, Date.valueOf(end), Date.valueOf(start))
                : jdbc.queryForObject(
                        "SELECT count(*) FROM " + s + ".teacher_absences "
                                + "WHERE school_id = ? AND academic_year_id = ? AND teacher_id = ? AND status = 'ACTIVE' "
                                + "AND id <> ? AND start_date <= ? AND end_date >= ?",
                        Integer.class, schoolId, yearId, teacherId, excludeId, Date.valueOf(end), Date.valueOf(start));
        return cnt != null && cnt > 0;
    }

    public void insertAbsence(RawAbsence a, UUID userId) {
        jdbc.update(
                "INSERT INTO " + s + ".teacher_absences ("
                        + "id, school_id, academic_year_id, teacher_id, start_date, end_date, scope, "
                        + "slot_ids_jsonb, category, private_notes, status, created_by_user_id, version_lock, created_at, updated_at"
                        + ") VALUES (?,?,?,?,?,?,?,?::jsonb,?,?,?,?,0,?,?)",
                a.id(), a.schoolId(), a.yearId(), a.teacherId(),
                Date.valueOf(a.startDate()), Date.valueOf(a.endDate()), a.scope().name(),
                toJson(a.slotIds()), a.category().name(), a.privateNotes(),
                a.status().name(), userId, Timestamp.from(a.createdAt()), Timestamp.from(a.updatedAt())
        );
    }

    public int updateAbsence(UUID schoolId, UUID id, long expectedVersion, LocalDate start, LocalDate end,
                             AbsenceScope scope, List<UUID> slotIds, AbsenceCategory cat, String notes, Instant now) {
        return jdbc.update(
                "UPDATE " + s + ".teacher_absences SET start_date = ?, end_date = ?, scope = ?, "
                        + "slot_ids_jsonb = ?::jsonb, category = ?, private_notes = ?, "
                        + "version_lock = version_lock + 1, updated_at = ? "
                        + "WHERE school_id = ? AND id = ? AND version_lock = ? AND status = 'ACTIVE'",
                Date.valueOf(start), Date.valueOf(end), scope.name(), toJson(slotIds), cat.name(), notes,
                Timestamp.from(now), schoolId, id, expectedVersion
        );
    }

    public int cancelAbsence(UUID schoolId, UUID id, UUID userId, Instant now) {
        return jdbc.update(
                "UPDATE " + s + ".teacher_absences SET status = 'CANCELLED', cancelled_by_user_id = ?, "
                        + "cancelled_at = ?, version_lock = version_lock + 1, updated_at = ? "
                        + "WHERE school_id = ? AND id = ? AND status = 'ACTIVE'",
                userId, Timestamp.from(now), Timestamp.from(now), schoolId, id
        );
    }

    public Optional<RawAbsence> findAbsence(UUID schoolId, UUID id) {
        List<RawAbsence> rows = jdbc.query(
                "SELECT * FROM " + s + ".teacher_absences WHERE school_id = ? AND id = ?",
                this::mapAbsence, schoolId, id
        );
        return rows.stream().findFirst();
    }

    public List<RawAbsence> listActiveAbsencesOnDate(UUID schoolId, UUID yearId, LocalDate date) {
        return jdbc.query(
                "SELECT * FROM " + s + ".teacher_absences "
                        + "WHERE school_id = ? AND academic_year_id = ? AND status = 'ACTIVE' "
                        + "AND start_date <= ? AND end_date >= ? ORDER BY created_at ASC",
                this::mapAbsence, schoolId, yearId, Date.valueOf(date), Date.valueOf(date)
        );
    }

    public List<RawAbsence> listAbsencesInRange(UUID schoolId, UUID yearId, LocalDate from, LocalDate to) {
        return jdbc.query(
                "SELECT * FROM " + s + ".teacher_absences "
                        + "WHERE school_id = ? AND academic_year_id = ? "
                        + "AND start_date <= ? AND end_date >= ? ORDER BY start_date DESC, created_at DESC",
                this::mapAbsence, schoolId, yearId, Date.valueOf(to), Date.valueOf(from)
        );
    }

    public record RawPlan(
            UUID id, UUID schoolId, UUID yearId, LocalDate planDate, UUID publishedVersionId,
            PlanStatus status, String idempotencyKey, int totalAffected, int covered, int uncovered,
            long solverDurationMs, EligibilityMode eligibilityMode, String reviewReason,
            Instant confirmedAt, long versionLock
    ) {}

    public Optional<RawPlan> findPlanByDate(UUID schoolId, UUID yearId, LocalDate date) {
        List<RawPlan> rows = jdbc.query(
                "SELECT * FROM " + s + ".substitution_plans "
                        + "WHERE school_id = ? AND academic_year_id = ? AND plan_date = ?",
                this::mapPlan, schoolId, yearId, Date.valueOf(date)
        );
        return rows.stream().findFirst();
    }

    public Optional<RawPlan> findPlanByIdForUpdate(UUID schoolId, UUID planId) {
        List<RawPlan> rows = jdbc.query(
                "SELECT * FROM " + s + ".substitution_plans WHERE school_id = ? AND id = ? FOR UPDATE",
                this::mapPlan, schoolId, planId
        );
        return rows.stream().findFirst();
    }

    public Optional<RawPlan> findPlanById(UUID schoolId, UUID planId) {
        List<RawPlan> rows = jdbc.query(
                "SELECT * FROM " + s + ".substitution_plans WHERE school_id = ? AND id = ?",
                this::mapPlan, schoolId, planId
        );
        return rows.stream().findFirst();
    }

    public Optional<RawPlan> findPlanByIdempotencyKey(UUID schoolId, String key) {
        List<RawPlan> rows = jdbc.query(
                "SELECT * FROM " + s + ".substitution_plans WHERE school_id = ? AND idempotency_key = ?",
                this::mapPlan, schoolId, key
        );
        return rows.stream().findFirst();
    }

    public void upsertPlanHeader(RawPlan p, Instant now) {
        jdbc.update(
                "INSERT INTO " + s + ".substitution_plans ("
                        + "id, school_id, academic_year_id, plan_date, published_version_id, plan_status, "
                        + "total_affected_periods, covered_periods, uncovered_periods, solver_duration_ms, "
                        + "eligibility_mode, review_reason, version_lock, created_at, updated_at"
                        + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,0,?,?) "
                        + "ON CONFLICT (school_id, academic_year_id, plan_date) DO UPDATE SET "
                        + "published_version_id = EXCLUDED.published_version_id, "
                        + "plan_status = EXCLUDED.plan_status, "
                        + "total_affected_periods = EXCLUDED.total_affected_periods, "
                        + "covered_periods = EXCLUDED.covered_periods, "
                        + "uncovered_periods = EXCLUDED.uncovered_periods, "
                        + "solver_duration_ms = EXCLUDED.solver_duration_ms, "
                        + "eligibility_mode = EXCLUDED.eligibility_mode, "
                        + "review_reason = EXCLUDED.review_reason, "
                        + "version_lock = " + s + ".substitution_plans.version_lock + 1, "
                        + "updated_at = EXCLUDED.updated_at",
                p.id(), p.schoolId(), p.yearId(), Date.valueOf(p.planDate()), p.publishedVersionId(),
                p.status().name(), p.totalAffected(), p.covered(), p.uncovered(),
                p.solverDurationMs(), p.eligibilityMode().name(), p.reviewReason(),
                Timestamp.from(now), Timestamp.from(now)
        );
    }

    public int markPlanConfirmed(UUID schoolId, UUID planId, long expectedVersion, String idemKey,
                                 UUID userId, int covered, int uncovered, Instant now) {
        return jdbc.update(
                "UPDATE " + s + ".substitution_plans SET plan_status = 'CONFIRMED', idempotency_key = ?, "
                        + "confirmed_by_user_id = ?, confirmed_at = ?, covered_periods = ?, uncovered_periods = ?, "
                        + "review_reason = NULL, version_lock = version_lock + 1, updated_at = ? "
                        + "WHERE school_id = ? AND id = ? AND version_lock = ?",
                idemKey, userId, Timestamp.from(now), covered, uncovered, Timestamp.from(now),
                schoolId, planId, expectedVersion
        );
    }

    public void flagFuturePlansNeedsReview(UUID schoolId, UUID yearId, UUID newPublishedVersionId, LocalDate today) {
        jdbc.update(
                "UPDATE " + s + ".substitution_plans SET plan_status = 'NEEDS_REVIEW', "
                        + "review_reason = 'Published timetable changed; review and re-confirm substitutions.', "
                        + "version_lock = version_lock + 1, updated_at = now() "
                        + "WHERE school_id = ? AND academic_year_id = ? AND plan_date >= ? "
                        + "AND published_version_id <> ? AND plan_status IN ('DRAFT', 'CONFIRMED')",
                schoolId, yearId, Date.valueOf(today), newPublishedVersionId
        );
    }

    public record RawAssignment(
            UUID id, UUID schoolId, UUID planId, LocalDate planDate, UUID publishedVersionId,
            UUID blockGroupId, UUID classSectionId, UUID subjectId, UUID originalTeacherId,
            UUID substituteTeacherId, UUID timeSlotId, int teachingSequenceNo, int durationPeriods,
            AssignmentStatus status, AssignmentSource source, boolean locked,
            String eligibilityTier, int score, String explanation, long versionLock
    ) {}

    public List<RawAssignment> listAssignmentsForPlan(UUID schoolId, UUID planId) {
        return jdbc.query(
                "SELECT * FROM " + s + ".substitution_assignments "
                        + "WHERE school_id = ? AND plan_id = ? AND assignment_status <> 'CANCELLED' "
                        + "ORDER BY teaching_sequence_no ASC, class_section_id ASC",
                this::mapAssignment, schoolId, planId
        );
    }

    public void cancelUnlockedAssignmentsForPlan(UUID schoolId, UUID planId, Instant now) {
        jdbc.update(
                "UPDATE " + s + ".substitution_assignments SET assignment_status = 'CANCELLED', "
                        + "substitute_teacher_id = NULL, version_lock = version_lock + 1, updated_at = ? "
                        + "WHERE school_id = ? AND plan_id = ? AND locked = false AND assignment_status <> 'CANCELLED'",
                Timestamp.from(now), schoolId, planId
        );
    }

    public void insertAssignment(RawAssignment a, Instant now) {
        jdbc.update(
                "INSERT INTO " + s + ".substitution_assignments ("
                        + "id, school_id, plan_id, plan_date, published_version_id, block_group_id, "
                        + "class_section_id, subject_id, original_teacher_id, substitute_teacher_id, "
                        + "time_slot_id, teaching_sequence_no, duration_periods, assignment_status, "
                        + "source, locked, eligibility_tier, score, explanation, version_lock, created_at, updated_at"
                        + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0,?,?)",
                a.id(), a.schoolId(), a.planId(), Date.valueOf(a.planDate()), a.publishedVersionId(),
                a.blockGroupId(), a.classSectionId(), a.subjectId(), a.originalTeacherId(),
                a.substituteTeacherId(), a.timeSlotId(), a.teachingSequenceNo(), a.durationPeriods(),
                a.status().name(), a.source().name(), a.locked(), a.eligibilityTier(), a.score(),
                truncate(a.explanation(), 300), Timestamp.from(now), Timestamp.from(now)
        );
    }

    public int updateAssignmentManual(UUID schoolId, UUID assignmentId, long expectedVersion,
                                      UUID subTeacherId, AssignmentStatus status, boolean locked,
                                      String tier, String explanation, Instant now) {
        return jdbc.update(
                "UPDATE " + s + ".substitution_assignments SET substitute_teacher_id = ?, assignment_status = ?, "
                        + "source = 'MANUAL', locked = ?, eligibility_tier = ?, explanation = ?, "
                        + "version_lock = version_lock + 1, updated_at = ? "
                        + "WHERE school_id = ? AND id = ? AND version_lock = ?",
                subTeacherId, status.name(), locked, tier, truncate(explanation, 300),
                Timestamp.from(now), schoolId, assignmentId, expectedVersion
        );
    }

    public int confirmAllAssignmentsForPlan(UUID schoolId, UUID planId, Instant now) {
        return jdbc.update(
                "UPDATE " + s + ".substitution_assignments SET assignment_status = 'CONFIRMED', "
                        + "version_lock = version_lock + 1, updated_at = ? "
                        + "WHERE school_id = ? AND plan_id = ? AND assignment_status = 'SUGGESTED' AND substitute_teacher_id IS NOT NULL",
                Timestamp.from(now), schoolId, planId
        );
    }

    public int cancelAssignment(UUID schoolId, UUID assignmentId, Instant now) {
        return jdbc.update(
                "UPDATE " + s + ".substitution_assignments SET assignment_status = 'UNCOVERED', "
                        + "substitute_teacher_id = NULL, locked = false, source = 'MANUAL', "
                        + "explanation = 'Substitution cancelled by principal.', version_lock = version_lock + 1, updated_at = ? "
                        + "WHERE school_id = ? AND id = ? AND assignment_status IN ('SUGGESTED', 'CONFIRMED')",
                Timestamp.from(now), schoolId, assignmentId
        );
    }

    public Map<UUID, Integer> countConfirmedSubPeriodsInRange(UUID schoolId, LocalDate from, LocalDate to) {
        Map<UUID, Integer> out = new HashMap<>();
        jdbc.query(
                "SELECT substitute_teacher_id, count(*) AS cnt FROM " + s + ".substitution_assignments "
                        + "WHERE school_id = ? AND assignment_status = 'CONFIRMED' "
                        + "AND substitute_teacher_id IS NOT NULL AND plan_date BETWEEN ? AND ? "
                        + "GROUP BY substitute_teacher_id",
                rs -> {
                    out.put(rs.getObject("substitute_teacher_id", UUID.class), rs.getInt("cnt"));
                },
                schoolId, Date.valueOf(from), Date.valueOf(to)
        );
        return out;
    }

    public Map<UUID, Set<UUID>> loadBusySubSlotsOnDate(UUID schoolId, LocalDate date, UUID excludePlanId) {
        Map<UUID, Set<UUID>> out = new HashMap<>();
        if (excludePlanId == null) {
            jdbc.query(
                    "SELECT substitute_teacher_id, time_slot_id FROM " + s + ".substitution_assignments "
                            + "WHERE school_id = ? AND plan_date = ? AND substitute_teacher_id IS NOT NULL "
                            + "AND assignment_status = 'CONFIRMED'",
                    rs -> {
                        out.computeIfAbsent(rs.getObject("substitute_teacher_id", UUID.class), k -> new HashSet<>())
                                .add(rs.getObject("time_slot_id", UUID.class));
                    },
                    schoolId, Date.valueOf(date)
            );
        }
        return out;
    }

    public List<MonthlyWorkloadRow> listMonthlyWorkload(UUID schoolId, LocalDate from, LocalDate to) {
        return jdbc.query(
                "SELECT a.substitute_teacher_id, t.teacher_code, t.display_name, "
                        + "count(*) AS periods, count(DISTINCT a.plan_date) AS days "
                        + "FROM " + s + ".substitution_assignments a "
                        + "JOIN " + s + ".teachers t ON t.school_id = a.school_id AND t.id = a.substitute_teacher_id "
                        + "WHERE a.school_id = ? AND a.assignment_status = 'CONFIRMED' "
                        + "AND a.substitute_teacher_id IS NOT NULL AND a.plan_date BETWEEN ? AND ? "
                        + "GROUP BY a.substitute_teacher_id, t.teacher_code, t.display_name "
                        + "ORDER BY periods DESC, t.display_name ASC",
                (rs, i) -> new MonthlyWorkloadRow(
                        rs.getObject("substitute_teacher_id", UUID.class),
                        rs.getString("teacher_code"),
                        rs.getString("display_name"),
                        rs.getInt("periods"),
                        rs.getInt("days")
                ),
                schoolId, Date.valueOf(from), Date.valueOf(to)
        );
    }

    public List<DailyHistoryRow> listHistory(UUID schoolId, UUID yearId, int limit) {
        return jdbc.query(
                "SELECT id, plan_date, plan_status, total_affected_periods, covered_periods, "
                        + "uncovered_periods, review_reason, confirmed_at "
                        + "FROM " + s + ".substitution_plans "
                        + "WHERE school_id = ? AND academic_year_id = ? "
                        + "ORDER BY plan_date DESC LIMIT ?",
                (rs, i) -> new DailyHistoryRow(
                        rs.getObject("id", UUID.class),
                        rs.getDate("plan_date").toLocalDate(),
                        PlanStatus.valueOf(rs.getString("plan_status")),
                        rs.getInt("total_affected_periods"),
                        rs.getInt("covered_periods"),
                        rs.getInt("uncovered_periods"),
                        rs.getString("review_reason") != null,
                        rs.getTimestamp("confirmed_at") == null ? null : rs.getTimestamp("confirmed_at").toInstant()
                ),
                schoolId, yearId, Math.max(1, Math.min(limit, 60))
        );
    }

    private RawAbsence mapAbsence(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new RawAbsence(
                rs.getObject("id", UUID.class),
                rs.getObject("school_id", UUID.class),
                rs.getObject("academic_year_id", UUID.class),
                rs.getObject("teacher_id", UUID.class),
                rs.getDate("start_date").toLocalDate(),
                rs.getDate("end_date").toLocalDate(),
                AbsenceScope.valueOf(rs.getString("scope")),
                fromJsonList(rs.getString("slot_ids_jsonb")),
                AbsenceCategory.valueOf(rs.getString("category")),
                rs.getString("private_notes"),
                AbsenceStatus.valueOf(rs.getString("status")),
                rs.getLong("version_lock"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }

    private RawPlan mapPlan(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new RawPlan(
                rs.getObject("id", UUID.class),
                rs.getObject("school_id", UUID.class),
                rs.getObject("academic_year_id", UUID.class),
                rs.getDate("plan_date").toLocalDate(),
                rs.getObject("published_version_id", UUID.class),
                PlanStatus.valueOf(rs.getString("plan_status")),
                rs.getString("idempotency_key"),
                rs.getInt("total_affected_periods"),
                rs.getInt("covered_periods"),
                rs.getInt("uncovered_periods"),
                rs.getLong("solver_duration_ms"),
                EligibilityMode.valueOf(rs.getString("eligibility_mode")),
                rs.getString("review_reason"),
                rs.getTimestamp("confirmed_at") == null ? null : rs.getTimestamp("confirmed_at").toInstant(),
                rs.getLong("version_lock")
        );
    }

    private RawAssignment mapAssignment(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new RawAssignment(
                rs.getObject("id", UUID.class),
                rs.getObject("school_id", UUID.class),
                rs.getObject("plan_id", UUID.class),
                rs.getDate("plan_date").toLocalDate(),
                rs.getObject("published_version_id", UUID.class),
                rs.getObject("block_group_id", UUID.class),
                rs.getObject("class_section_id", UUID.class),
                rs.getObject("subject_id", UUID.class),
                rs.getObject("original_teacher_id", UUID.class),
                rs.getObject("substitute_teacher_id", UUID.class),
                rs.getObject("time_slot_id", UUID.class),
                rs.getInt("teaching_sequence_no"),
                rs.getInt("duration_periods"),
                AssignmentStatus.valueOf(rs.getString("assignment_status")),
                AssignmentSource.valueOf(rs.getString("source")),
                rs.getBoolean("locked"),
                rs.getString("eligibility_tier"),
                rs.getInt("score"),
                rs.getString("explanation"),
                rs.getLong("version_lock")
        );
    }

    private String toJson(Object val) {
        try { return mapper.writeValueAsString(val); }
        catch (Exception ex) { throw new IllegalStateException("JSON serialization failed", ex); }
    }

    private List<UUID> fromJsonList(String json) {
        try {
            if (json == null || json.isBlank()) return List.of();
            return mapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
