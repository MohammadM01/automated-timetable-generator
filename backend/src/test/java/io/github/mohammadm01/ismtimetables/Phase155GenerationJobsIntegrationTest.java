package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.CanonicalReferenceSchoolFixture.SeededSchool;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationJobStore;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationWorkerManager;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentScheduleValidator;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * End-to-end Phase 15.5 integration tests against real PostgreSQL 17 Testcontainers:
 * V10 migration, idempotency, active-job uniqueness, SKIP LOCKED worker claiming,
 * lease fencing, crash recovery, cooperative cancellation, stale detection, tenant isolation,
 * auth/CSRF protection, and Canonical Fixture A 3-alternative generation &amp; retrieval.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class Phase155GenerationJobsIntegrationTest {

    private static final String MIGRATOR_USER = "ism_p155_migrator";
    private static final String APP_USER = "ism_p155_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_p155_it")
            .withUsername("ism_p155_admin")
            .withPassword(ADMIN_PASSWORD)
            .withEnv("DB_SCHEMA", "ism_app")
            .withEnv("DB_MIGRATOR_USER", MIGRATOR_USER)
            .withEnv("DB_MIGRATOR_PASSWORD", MIGRATOR_PASSWORD)
            .withEnv("DB_APP_USER", APP_USER)
            .withEnv("DB_APP_PASSWORD", APP_PASSWORD)
            .withCopyFileToContainer(
                    MountableFile.forHostPath(
                            Path.of("..", "infrastructure", "initdb", "01-init-roles.sh").toAbsolutePath(),
                            0755
                    ),
                    "/docker-entrypoint-initdb.d/01-init-roles.sh"
            );

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", POSTGRES::getJdbcUrl);
        registry.add("DB_SCHEMA", () -> "ism_app");
        registry.add("DB_APP_USER", () -> APP_USER);
        registry.add("DB_APP_PASSWORD", () -> APP_PASSWORD);
        registry.add("DB_MIGRATOR_USER", () -> MIGRATOR_USER);
        registry.add("DB_MIGRATOR_PASSWORD", () -> MIGRATOR_PASSWORD);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private GenerationJobStore store;
    @Autowired private GenerationWorkerManager workerManager;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void fullGenerationLifecycleConcurrencyRecoverySecurityAndFixtureA() throws Exception {
        // 0. Verify V10 migration applied using migrator credentials (runtime role has zero access to flyway_schema_history!)
        try (var conn = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), MIGRATOR_USER, MIGRATOR_PASSWORD);
             var st = conn.createStatement();
             var rs = st.executeQuery("SELECT max(installed_rank) FROM ism_app.flyway_schema_history WHERE success = true")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getInt(1)).isGreaterThanOrEqualTo(10);
        }

        // 1. Seed School A (Canonical Fixture A: 44T, 22C, 1,096P, 7 doubles, 8 locked)
        SeededSchool schoolA = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);

        // 2. Unauthenticated & missing-CSRF checks
        mockMvc.perform(get("/api/v1/generation-jobs"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        // 3. Submit with Idempotency-Key -> 202 + Location + Retry-After
        String payload = mapper.writeValueAsString(Map.of(
                "academicYearId", schoolA.yearId().toString(),
                "requestedAlternatives", 3,
                "executionMode", "FEASIBILITY_ONLY",
                "timeBudgetSeconds", 20,
                "randomSeed", 42
        ));
        MvcResult sub1 = mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "idem-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isAccepted())
                .andExpect(header().exists("Location"))
                .andExpect(header().string("Retry-After", "2"))
                .andReturn();
        JsonNode job1Json = mapper.readTree(sub1.getResponse().getContentAsString());
        UUID job1Id = UUID.fromString(job1Json.get("jobId").asText());
        assertThat(job1Json.get("status").asText()).isEqualTo("QUEUED");
        assertThat(job1Json.get("stale").asBoolean()).isFalse();

        // 4. Idempotent retry with exact same key & payload replays SAME jobId!
        MvcResult replay = mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "idem-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isAccepted())
                .andReturn();
        assertThat(mapper.readTree(replay.getResponse().getContentAsString()).get("jobId").asText())
                .isEqualTo(job1Id.toString());

        // 5. Conflicting reuse of same Idempotency-Key -> 409 IDEMPOTENCY_KEY_CONFLICT
        String diffPayload = mapper.writeValueAsString(Map.of(
                "academicYearId", schoolA.yearId().toString(),
                "requestedAlternatives", 2,
                "executionMode", "FEASIBILITY_ONLY",
                "timeBudgetSeconds", 20,
                "randomSeed", 99
        ));
        mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "idem-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(diffPayload))
                .andExpect(status().isConflict());

        // 6. Second active submission without same key -> 409 ACTIVE_JOB_EXISTS (DB partial unique index!)
        mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict());

        // 7. Two workers competing via FOR UPDATE SKIP LOCKED -> only ONE claims job1!
        try (var pool = Executors.newFixedThreadPool(2)) {
            Instant now = Instant.now();
            Future<Boolean> c1 = pool.submit((Callable<Boolean>) () ->
                    store.claimNextJob("w1", UUID.randomUUID(), now, now.plusSeconds(60)).isPresent());
            Future<Boolean> c2 = pool.submit((Callable<Boolean>) () ->
                    store.claimNextJob("w2", UUID.randomUUID(), now, now.plusSeconds(60)).isPresent());
            int claimedCount = (c1.get() ? 1 : 0) + (c2.get() ? 1 : 0);
            assertThat(claimedCount).isEqualTo(1);
        }

        // Verify stale worker fencing: completing with wrong leaseToken returns false & writes 0 rows!
        var runningJob = store.findJobByIdForSchool(schoolA.schoolId(), job1Id).orElseThrow();
        boolean fenced = store.completeAtomically(runningJob, UUID.randomUUID(),
                io.github.mohammadm01.ismtimetables.generation.domain.GenerationJobStatus.FAILED,
                io.github.mohammadm01.ismtimetables.generation.domain.GenerationTerminationReason.SOLVER_ERROR,
                List.of(), 0, 0, 0L, 10L, null, null, "STALE", "stale", Instant.now());
        assertThat(fenced).isFalse();

        // Force lease expiry -> crash recovery requeues job1 to QUEUED (attempt 1 < max 3)!
        jdbc.update("UPDATE ism_app.generation_jobs SET lease_expires_at = now() - interval '5 seconds' WHERE id = ?", job1Id);
        int recovered = store.recoverExpiredLeases(Instant.now());
        assertThat(recovered).isEqualTo(1);
        assertThat(store.findJobByIdForSchool(schoolA.schoolId(), job1Id).orElseThrow().status())
                .isEqualTo(io.github.mohammadm01.ismtimetables.generation.domain.GenerationJobStatus.QUEUED);

        // 8. Real worker solves Canonical Fixture A (3 distinct validated alternatives!)
        boolean executed = workerManager.runSinglePass("worker-real-1");
        assertThat(executed).isTrue();

        MvcResult pollRes = mockMvc.perform(get("/api/v1/generation-jobs/" + job1Id)
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode done = mapper.readTree(pollRes.getResponse().getContentAsString());
        assertThat(done.get("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(done.get("returnedAlternatives").asInt()).isEqualTo(3);

        // 8b. Verify V11 immutable historical display metadata endpoint (zero sensitive fields / raw solver JSON)
        MvcResult metaRes = mockMvc.perform(get("/api/v1/generation-jobs/" + job1Id + "/metadata")
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk())
                .andReturn();
        String metaBody = metaRes.getResponse().getContentAsString();
        JsonNode metaJson = mapper.readTree(metaBody);
        assertThat(metaJson.get("classes")).hasSize(22);
        assertThat(metaJson.get("teachers")).hasSize(44);
        assertThat(metaJson.get("assignments")).hasSize(264);
        assertThat(metaBody).doesNotContain("password").doesNotContain("email");
        assertThat(done.get("attemptCount").asInt()).isEqualTo(2);
        assertThat(done.get("minPairwiseDiversityPct").asDouble()).isGreaterThan(0.0);
        // Never leaks input snapshot JSON!
        assertThat(done.has("inputSnapshotJson")).isFalse();

        // 9. Retrieve alternatives (+ /candidates alias) & full placements for alt-1
        MvcResult altsRes = mockMvc.perform(get("/api/v1/generation-jobs/" + job1Id + "/alternatives")
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode alts = mapper.readTree(altsRes.getResponse().getContentAsString());
        assertThat(alts.get("items").size()).isEqualTo(3);
        UUID alt1Id = UUID.fromString(alts.get("items").get(0).get("alternativeId").asText());

        mockMvc.perform(get("/api/v1/generation-jobs/" + job1Id + "/candidates")
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk());

        MvcResult placeRes = mockMvc.perform(get("/api/v1/generation-jobs/" + job1Id + "/alternatives/" + alt1Id + "/placements")
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode pl = mapper.readTree(placeRes.getResponse().getContentAsString());
        assertThat(pl.get("valid").asBoolean()).isTrue();
        assertThat(pl.get("hardViolationCount").asInt()).isZero();
        assertThat(pl.get("periodCount").asInt()).isEqualTo(1096);

        // 10. DB check constraint refuses invalid alternative directly!
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> jdbc.update(
                "INSERT INTO ism_app.generation_job_alternatives "
                        + "(id,school_id,academic_year_id,job_id,alternative_code,rank,seed,canonical_hash,"
                        + "solver_status,optimal_proven,validation_valid,hard_violation_count,"
                        + "generation_duration_ms,mutable_lesson_count,min_changed_placements,min_diversity_pct,"
                        + "avg_diversity_pct,quality_breakdown_json,placements_json) "
                        + "VALUES (?,?,?,?, 'alt-bad', 4, 1, repeat('a',64), 'FEASIBLE', false, false, 2, 10, 10, 0, 0, 0, '[]'::jsonb, '[]'::jsonb)",
                UUID.randomUUID(), schoolA.schoolId(), schoolA.yearId(), job1Id
        ))).isInstanceOf(DataIntegrityViolationException.class);

        // 11. Config mutation marks completed job & alternatives stale!
        jdbc.update("UPDATE ism_app.schools SET scheduling_config_revision = scheduling_config_revision + 1 WHERE id = ?",
                schoolA.schoolId());
        MvcResult staleCheck = mockMvc.perform(get("/api/v1/generation-jobs/" + job1Id)
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(mapper.readTree(staleCheck.getResponse().getContentAsString()).get("stale").asBoolean()).isTrue();

        // 12. Queued cancellation -> CANCELLED immediately; terminal cancel -> 409!
        mockMvc.perform(post("/api/v1/generation-jobs/" + job1Id + "/cancellation")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isConflict());

        MvcResult q2 = mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID job2Id = UUID.fromString(mapper.readTree(q2.getResponse().getContentAsString()).get("jobId").asText());
        MvcResult cancelledRes = mockMvc.perform(post("/api/v1/generation-jobs/" + job2Id + "/cancellation")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isAccepted())
                .andReturn();
        assertThat(mapper.readTree(cancelledRes.getResponse().getContentAsString()).get("status").asText())
                .isEqualTo("CANCELLED");

        // 13. Crash recovery exhaustion: attempt_count == max_attempts -> FAILED/WORKER_CRASH_EXHAUSTED
        MvcResult q3 = mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID job3Id = UUID.fromString(mapper.readTree(q3.getResponse().getContentAsString()).get("jobId").asText());
        jdbc.update("UPDATE ism_app.generation_jobs SET status='RUNNING', attempt_count=max_attempts, lease_expires_at = now() - interval '10 seconds' WHERE id = ?", job3Id);
        store.recoverExpiredLeases(Instant.now());
        var exh = store.findJobByIdForSchool(schoolA.schoolId(), job3Id).orElseThrow();
        assertThat(exh.status()).isEqualTo(io.github.mohammadm01.ismtimetables.generation.domain.GenerationJobStatus.FAILED);
        assertThat(exh.terminationReason()).isEqualTo(io.github.mohammadm01.ismtimetables.generation.domain.GenerationTerminationReason.WORKER_CRASH_EXHAUSTED);

        // 14. History pagination
        MvcResult listRes = mockMvc.perform(get("/api/v1/generation-jobs?page=0&size=2")
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode listJson = mapper.readTree(listRes.getResponse().getContentAsString());
        assertThat(listJson.get("totalElements").asLong()).isEqualTo(3L);
        assertThat(listJson.get("items").size()).isEqualTo(2);

        // 15. Cross-school tenant isolation (School B cannot view/cancel School A job, and incomplete config -> 422!)
        var crB = mockMvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie xsrfB = crB.getResponse().getCookie("XSRF-TOKEN");
        String tokB = mapper.readTree(crB.getResponse().getContentAsString()).get("token").asText();
        var regB = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(xsrfB).header("X-XSRF-TOKEN", tokB).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "schoolName", "Tenant B School",
                                "timezone", "Asia/Kolkata",
                                "principalName", "Principal B",
                                "email", "b." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu",
                                "password", "TenantBPassword!1234"))))
                .andExpect(status().isCreated()).andReturn();
        Cookie jsB = regB.getResponse().getCookie("JSESSIONID");
        Cookie xsrfB2 = regB.getResponse().getCookie("XSRF-TOKEN");
        if (xsrfB2 == null) xsrfB2 = xsrfB;
        String tokB2 = xsrfB2.getValue();

        mockMvc.perform(get("/api/v1/generation-jobs/" + job1Id).cookie(jsB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/generation-jobs/" + job1Id + "/alternatives").cookie(jsB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/generation-jobs/" + job1Id + "/alternatives/" + alt1Id + "/placements").cookie(jsB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/generation-jobs/" + job1Id + "/cancellation")
                        .cookie(jsB, xsrfB2).header("X-XSRF-TOKEN", tokB2))
                .andExpect(status().isNotFound());

        // Incomplete School B academic year -> 422 INVALID_SCHEDULING_INPUT with 0 job rows created!
        var yrB = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(jsB, xsrfB2).header("X-XSRF-TOKEN", tokB2).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "label", "2026-2027", "startDate", "2026-06-01", "endDate", "2027-04-30"))))
                .andExpect(status().isCreated()).andReturn();
        String yearBId = mapper.readTree(yrB.getResponse().getContentAsString()).get("id").asText();
        mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(jsB, xsrfB2).header("X-XSRF-TOKEN", tokB2).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("academicYearId", yearBId))))
                .andExpect(status().isUnprocessableEntity());
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM ism_app.generation_jobs WHERE academic_year_id = ?::uuid",
                Integer.class, yearBId)).isZero();

        // Sanity: keep import reference active for static analysis
        assertThat(IndependentScheduleValidator.class).isNotNull();
    }
}
