package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.generation.application.SchedulingInputAdapter;
import io.github.mohammadm01.ismtimetables.scheduler.application.SchedulingPreparationService;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentTestScheduleVerifier;
import io.github.mohammadm01.ismtimetables.scheduler.domain.LessonDemand;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.CpSatSchedulingEngine;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchedulingConfigOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
 * <strong>FIXTURE B — Uniform 5×10 Synthetic Stress-Test Fixture</strong> (preserved unchanged from
 * Phase 15.1 for historical comparison against Canonical Fixture A in
 * {@code Phase1511CanonicalReferenceIntegrationTest}).
 * <p>
 * Differs from canonical Fixture A in two test-fixture-only respects:
 * <ul>
 *   <li>Simplified uniform 5-day calendar (Mon–Fri=10, Sat/Sun=closed, no assembly/recess)
 *       originating from {@code Phase14TeachingAssignmentsIntegrationTest}.</li>
 *   <li>Biased double-period assignment loop favoring principal ({@code principalLoad=6, min=6, max=30})
 *       rather than the Phase 14 largest-remaining-capacity rule ({@code principalLoad=2, min=2, max=30}).</li>
 * </ul>
 * Original summary: generates a COMPLETE, CONFLICT-FREE 1,096-period school timetable for the
 * 44-teacher / 22-class / 264-assignment synthetic school through the real production architecture
 * (PG -&gt; Snapshot -&gt; Adapter -&gt; Preparation -&gt; CP-SAT -&gt; Decoder -&gt; Independent verifier),
 * compares w=1 vs w=2, reconciles Phase 15.0 candidate stats (Carry-Forward 3A), and prints real
 * human-readable Markdown timetable evidence.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class Phase151ReferenceSchoolIntegrationTest {

    private static final String MIGRATOR_USER = "ism_p151_migrator";
    private static final String APP_USER = "ism_p151_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_p151_it")
            .withUsername("ism_p151_admin")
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
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SchedulingConfigOperations.SchedulingInputs schedulingInputs;

    private record AuthSession(UUID schoolId, Cookie jsession, Cookie xsrf, String csrfToken) {
    }

    @Test
    void generateCompleteConflictFreeReferenceSchoolTimetableAndReconcileStats() throws Exception {
        AuthSession rf = register("Synthetic Ref P15.1");
        String y = createYear(rf, "2027-2028", "2027-06-01", "2028-04-30", true);
        JsonNode cal = save50PeriodCalendarNoBreak(rf, y);
        String[] stdCodes = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] divCounts = {3, 4, 4, 4, 4, 3};
        List<String> stdIds = new ArrayList<>();
        List<List<String>> classesByStd = new ArrayList<>();
        Map<UUID, String> classLabel = new HashMap<>();
        for (int i = 0; i < 6; i++) {
            String sid = createStd(rf, y, stdCodes[i], stdCodes[i], i + 1);
            stdIds.add(sid);
            List<String> cs = bulkClasses(rf, y, sid, divCounts[i]);
            classesByStd.add(cs);
            for (int d = 0; d < cs.size(); d++) classLabel.put(UUID.fromString(cs.get(d)), stdCodes[i] + " G" + (d + 1));
        }
        String[] sCodes = {"ENG", "HIN", "MAR", "MATH", "SCI", "HIST", "GEOG", "COMP", "PE", "ART", "MUS", "LIB", "LAB"};
        List<String> sIds = new ArrayList<>();
        Map<UUID, String> subjCode = new HashMap<>();
        for (String sc : sCodes) {
            String id = createSubject(rf, sc, "Subj " + sc);
            sIds.add(id);
            subjCode.put(UUID.fromString(id), sc);
        }
        int[][] reqs = {
                {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0},
                {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0},
                {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0},
                {7, 6, 5, 8, 7, 4, 4, 2, 2, 2, 1, 1, 0},
                {7, 5, 5, 8, 7, 4, 4, 3, 2, 1, 0, 1, 3},
                {7, 5, 5, 8, 7, 4, 4, 3, 2, 1, 0, 1, 3}
        };
        for (int i = 0; i < 6; i++) {
            for (int j = 0; j < sCodes.length; j++) {
                if (reqs[i][j] > 0) putReq(rf, y, stdIds.get(i), sIds.get(j), reqs[i][j], j == 12 ? 1 : 0);
            }
        }
        String pTid = upsertPrincipal(rf, y, true, 2, 7);
        UUID principalUuid = UUID.fromString(pTid);
        List<String> tIds = new ArrayList<>();
        Map<UUID, String> teacherCode = new HashMap<>();
        int[] remCap = new int[44];
        tIds.add(pTid);
        teacherCode.put(principalUuid, "PRIN");
        remCap[0] = 7;
        setElig(rf, pTid, sIds);
        for (int t = 1; t < 44; t++) {
            String tid = createTeacher(rf, "Ref T" + t, "T" + t);
            setWorkload(rf, y, tid, true, 6, 30, 0, null);
            setElig(rf, tid, sIds);
            tIds.add(tid);
            teacherCode.put(UUID.fromString(tid), "T" + t);
            remCap[t] = 30;
        }
        List<String[]> singleTas = new ArrayList<>();
        List<String[]> doubleTas = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            for (String cid : classesByStd.get(i)) {
                for (int j = 0; j < sCodes.length; j++) {
                    int demand = reqs[i][j];
                    if (demand == 0) continue;
                    int pick = -1;
                    if (demand == 2 && remCap[0] >= 2) pick = 0;
                    else {
                        for (int t = 1; t < 44; t++) {
                            if (remCap[t] >= demand && (pick == -1 || remCap[t] > remCap[pick])) pick = t;
                        }
                    }
                    remCap[pick] -= demand;
                    String aid = json(postAssign(rf, y, cid, sIds.get(j), tIds.get(pick))).get("id").asText();
                    if (j == 12) doubleTas.add(new String[]{aid, cid, tIds.get(pick)});
                    else if (j == 0) singleTas.add(new String[]{aid, cid, tIds.get(pick)});
                }
            }
        }
        List<String> usedCls = new ArrayList<>();
        List<String> usedTch = new ArrayList<>();
        int ls = 0, ld = 0;
        for (String[] s : singleTas) {
            if (ls >= 4) break;
            if (usedCls.contains(s[1]) || usedTch.contains(s[2])) continue;
            if (postLock(rf, y, s[0], slotId(cal, (ls % 5) + 1, 1), 1, "LS" + ls).getResponse().getStatus() == 201) {
                usedCls.add(s[1]); usedTch.add(s[2]); ls++;
            }
        }
        for (String[] d : doubleTas) {
            if (ld >= 2) break;
            if (usedCls.contains(d[1]) || usedTch.contains(d[2])) continue;
            if (postLock(rf, y, d[0], slotId(cal, (ld % 5) + 1, 3), 2, "LD" + ld).getResponse().getStatus() == 201) {
                usedCls.add(d[1]); usedTch.add(d[2]); ld++;
            }
        }

        // Snapshot retrieval + conversion outside DB TX
        long snapStart = System.nanoTime();
        AuthorizedSchool auth = new AuthorizedSchool(
                UUID.randomUUID(), rf.schoolId(), UUID.randomUUID(), "Synthetic Ref P15.1", "PRINCIPAL");
        SchedulingInputSnapshot snapshot = schedulingInputs.buildPreviewSnapshot(auth, UUID.fromString(y));
        long snapNanos = System.nanoTime() - snapStart;

        long adaptStart = System.nanoTime();
        SchedulingProblem problem = SchedulingInputAdapter.adapt(snapshot);
        long adaptNanos = System.nanoTime() - adaptStart;

        // Carry-Forward 3A: EXACT candidate statistics reconciliation with explicit denominators!
        var prep = new SchedulingPreparationService().prepare(problem, CancellationToken.none());
        int totalDem = prep.normalization().demands().size();
        int activeDem = 0, zeroRemDem = 0;
        int sAct = 0, sMin = Integer.MAX_VALUE, sMax = 0; long sSum = 0;
        int dAct = 0, dMin = Integer.MAX_VALUE, dMax = 0; long dSum = 0;
        for (LessonDemand dm : prep.normalization().demands()) {
            if (dm.remainingCount() == 0) { zeroRemDem++; continue; }
            activeDem++;
            int sz = prep.candidateDomain().candidatesForDemand(dm.demandIndex()).length;
            if (dm.durationPeriods() == 1) { sAct++; sSum += sz; sMin = Math.min(sMin, sz); sMax = Math.max(sMax, sz); }
            else { dAct++; dSum += sz; dMin = Math.min(dMin, sz); dMax = Math.max(dMax, sz); }
        }
        assertThat(activeDem + zeroRemDem).isEqualTo(totalDem);
        assertThat(sSum + dSum).isEqualTo(prep.candidateDomain().totalCandidates());
        System.out.printf(
                "CF_3A_STATS: totalDem=%d activeDem=%d zeroRemDem=%d | "
                        + "single(n=%d sum=%d min=%d max=%d avg=%.2f) | "
                        + "double(n=%d sum=%d min=%d max=%d avg=%.2f) | "
                        + "combined(denom=%d sum=%d avg=%.2f, allDenom=%d avgAll=%.2f)%n",
                totalDem, activeDem, zeroRemDem,
                sAct, sSum, sMin, sMax, (double) sSum / sAct,
                dAct, dSum, dMin, dMax, (double) dSum / dAct,
                activeDem, sSum + dSum, (double) (sSum + dSum) / activeDem,
                totalDem, (double) (sSum + dSum) / totalDem);

        // PRIMARY SOLVE: w=1 reproducible baseline (budget=120s, seed=42)
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingResult r1 = engine.solve(problem,
                new SchedulingOptions(42L, 1, Duration.ofSeconds(120), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1),
                CancellationToken.none());
        assertThat(r1.status()).isEqualTo(SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);

        // Independent test-side verification!
        long valStart = System.nanoTime();
        List<String> violations = IndependentTestScheduleVerifier.verify(problem, r1.lessons());
        long valNanos = System.nanoTime() - valStart;
        assertThat(violations).isEmpty();

        // Exact period & unused slot counts
        int totalScheduledPeriods = r1.lessons().stream().mapToInt(ScheduledLesson::durationPeriods).sum();
        int lockedPeriods = r1.lessons().stream().filter(ScheduledLesson::locked).mapToInt(ScheduledLesson::durationPeriods).sum();
        int generatedPeriods = totalScheduledPeriods - lockedPeriods;
        long doubleBlocks = r1.lessons().stream().filter(l -> l.durationPeriods() == 2).count();
        assertThat(totalScheduledPeriods).isEqualTo(1096);
        assertThat(lockedPeriods).isEqualTo(8);
        assertThat(generatedPeriods).isEqualTo(1088);
        assertThat(doubleBlocks).isEqualTo(7); // IX (4 classes) + X (3 classes) * 1 LAB double each!

        // Teacher workload min/max/avg + Principal load
        Map<UUID, Integer> loadByT = new HashMap<>();
        for (ScheduledLesson l : r1.lessons()) loadByT.merge(l.teacherId(), l.durationPeriods(), Integer::sum);
        int tMin = loadByT.values().stream().mapToInt(Integer::intValue).min().orElse(0);
        int tMax = loadByT.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        double tAvg = loadByT.values().stream().mapToInt(Integer::intValue).average().orElse(0);
        int pLoad = loadByT.getOrDefault(principalUuid, 0);

        // Secondary bounded multi-worker comparison: w=2 (seed=42, budget=120s)
        SchedulingResult r2 = engine.solve(problem,
                new SchedulingOptions(42L, 2, Duration.ofSeconds(120), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1),
                CancellationToken.none());
        assertThat(r2.status()).isEqualTo(SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);
        assertThat(IndependentTestScheduleVerifier.verify(problem, r2.lessons())).isEmpty();

        // Keep SCHEDULING_ENGINE honestly NOT_IMPLEMENTED!
        JsonNode cs = json(mockMvc.perform(get("/api/v1/school/config-status").cookie(rf.jsession()))
                .andExpect(status().isOk()).andReturn());
        assertThat(cs.get("readyForGeneration").asBoolean()).isFalse();
        assertThat(cs.toString()).contains("\"SCHEDULING_ENGINE\"");

        System.out.printf(
                "REF_SOLVE_W1: status=%s snapMs=%.2f adaptMs=%.2f prepMs=%.2f buildMs=%.2f solveMs=%.2f decodeMs=%.2f valMs=%.2f totalMs=%.2f "
                        + "decVars=%d auxVars=%d cons=%d branches=%d conflicts=%d detTime=%.4f heapDeltaMiB=%.2f "
                        + "periods=%d(locked=%d,gen=%d,unused=%d,doubles=%d) tMin=%d tMax=%d tAvg=%.2f pLoad=%d%n",
                r1.status(), snapNanos / 1e6, adaptNanos / 1e6,
                r1.metrics().preparationNanos() / 1e6, r1.metrics().modelBuildNanos() / 1e6,
                r1.metrics().solveWallNanos() / 1e6, r1.metrics().decodeNanos() / 1e6, valNanos / 1e6,
                r1.metrics().totalNanos() / 1e6,
                r1.metrics().decisionVariables(), r1.metrics().auxiliaryVariables(), r1.metrics().totalConstraints(),
                r1.metrics().numBranches(), r1.metrics().numConflicts(), r1.metrics().deterministicTime(),
                r1.metrics().estimatedHeapBytes() / (1024.0 * 1024.0),
                totalScheduledPeriods, lockedPeriods, generatedPeriods, (22 * 50) - totalScheduledPeriods, doubleBlocks,
                tMin, tMax, tAvg, pLoad);
        System.out.printf(
                "REF_SOLVE_W2: status=%s solveMs=%.2f totalMs=%.2f branches=%d conflicts=%d detTime=%.4f%n",
                r2.status(), r2.metrics().solveWallNanos() / 1e6, r2.metrics().totalNanos() / 1e6,
                r2.metrics().numBranches(), r2.metrics().numConflicts(), r2.metrics().deterministicTime());

        // Print real human-readable Markdown timetable projections directly from decoded w=1 output!
        UUID vG1 = UUID.fromString(classesByStd.get(0).get(0));
        UUID ixG1 = UUID.fromString(classesByStd.get(4).get(0));
        UUID sharedT = UUID.fromString(tIds.get(1));
        printClassTable("CLASS V G1", vG1, problem, r1.lessons(), subjCode, teacherCode);
        printClassTable("CLASS IX G1", ixG1, problem, r1.lessons(), subjCode, teacherCode);
        printTeacherTable("SHARED TEACHER T1", sharedT, problem, r1.lessons(), subjCode, classLabel);
        printTeacherTable("PRINCIPAL (PRIN)", principalUuid, problem, r1.lessons(), subjCode, classLabel);
    }

    private static void printClassTable(String title, UUID classId, SchedulingProblem prob, List<ScheduledLesson> lessons,
                                        Map<UUID, String> subjCode, Map<UUID, String> teacherCode) {
        Map<String, String> cell = new HashMap<>();
        for (ScheduledLesson l : lessons) {
            if (!l.classSectionId().equals(classId)) continue;
            String tag = subjCode.get(l.subjectId()) + "(" + teacherCode.get(l.teacherId()) + ")"
                    + (l.durationPeriods() == 2 ? "[DBL]" : "") + (l.locked() ? "[LOCK]" : "");
            for (UUID sid : l.occupiedSlotIds()) cell.put(sid.toString(), tag);
        }
        System.out.println("TABLE_START:" + title);
        System.out.println("| Day | P1 | P2 | P3 | P4 | P5 | P6 | P7 | P8 | P9 | P10 |");
        System.out.println("|---|---|---|---|---|---|---|---|---|---|---|");
        String[] dNames = {"", "Mon", "Tue", "Wed", "Thu", "Fri"};
        for (int dow = 1; dow <= 5; dow++) {
            StringBuilder row = new StringBuilder("| ").append(dNames[dow]).append(" |");
            for (int p = 1; p <= 10; p++) {
                final int d = dow, seq = p;
                UUID sid = prob.teachingSlots().stream()
                        .filter(s -> s.dayOfWeek() == d && s.sequenceNo() == seq).findFirst().orElseThrow().slotId();
                row.append(" ").append(cell.getOrDefault(sid.toString(), "FREE")).append(" |");
            }
            System.out.println(row);
        }
        System.out.println("TABLE_END:" + title);
    }

    private static void printTeacherTable(String title, UUID teacherId, SchedulingProblem prob, List<ScheduledLesson> lessons,
                                          Map<UUID, String> subjCode, Map<UUID, String> classLabel) {
        Map<String, String> cell = new HashMap<>();
        int total = 0;
        for (ScheduledLesson l : lessons) {
            if (!l.teacherId().equals(teacherId)) continue;
            total += l.durationPeriods();
            String tag = classLabel.get(l.classSectionId()) + ":" + subjCode.get(l.subjectId())
                    + (l.durationPeriods() == 2 ? "[DBL]" : "") + (l.locked() ? "[LOCK]" : "");
            for (UUID sid : l.occupiedSlotIds()) cell.put(sid.toString(), tag);
        }
        System.out.println("TABLE_START:" + title + " (total=" + total + ")");
        System.out.println("| Day | P1 | P2 | P3 | P4 | P5 | P6 | P7 | P8 | P9 | P10 | Load |");
        System.out.println("|---|---|---|---|---|---|---|---|---|---|---|---|");
        String[] dNames = {"", "Mon", "Tue", "Wed", "Thu", "Fri"};
        for (int dow = 1; dow <= 5; dow++) {
            int dayLoad = 0;
            StringBuilder row = new StringBuilder("| ").append(dNames[dow]).append(" |");
            for (int p = 1; p <= 10; p++) {
                final int d = dow, seq = p;
                UUID sid = prob.teachingSlots().stream()
                        .filter(s -> s.dayOfWeek() == d && s.sequenceNo() == seq).findFirst().orElseThrow().slotId();
                String v = cell.get(sid.toString());
                if (v != null) dayLoad++;
                row.append(" ").append(v == null ? "FREE" : v).append(" |");
            }
            row.append(" ").append(dayLoad).append(" |");
            System.out.println(row);
        }
        System.out.println("TABLE_END:" + title);
    }

    // ---------------- Helpers ----------------

    private AuthSession register(String name) throws Exception {
        MvcResult cr = mockMvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie xsrf = cr.getResponse().getCookie("XSRF-TOKEN");
        String tok = json(cr).get("token").asText();
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(xsrf).header("X-XSRF-TOKEN", tok).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "schoolName", name, "timezone", "Asia/Kolkata", "principalName", "Principal",
                                "email", "p151." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu",
                                "password", "SynthP151Pass!1234"))))
                .andExpect(status().isCreated()).andReturn();
        Cookie postXsrf = reg.getResponse().getCookie("XSRF-TOKEN");
        UUID sid = UUID.fromString(json(reg).get("membership").get("schoolId").asText());
        return new AuthSession(sid, reg.getResponse().getCookie("JSESSIONID"),
                postXsrf != null ? postXsrf : xsrf, postXsrf != null ? postXsrf.getValue() : tok);
    }

    private String createYear(AuthSession a, String label, String s, String e, boolean act) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("label", label, "startDate", s, "endDate", e))))
                .andExpect(status().isCreated()).andReturn();
        String id = json(res).get("id").asText();
        if (act) {
            mockMvc.perform(patch("/api/v1/academic-years/" + id)
                            .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                            .header(HttpHeaders.IF_MATCH, res.getResponse().getHeader(HttpHeaders.ETAG))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                    .andExpect(status().isOk());
        }
        return id;
    }

    private JsonNode save50PeriodCalendarNoBreak(AuthSession a, String y) throws Exception {
        List<Map<String, Object>> days = new ArrayList<>();
        for (int dow = 1; dow <= 5; dow++) {
            List<Map<String, Object>> slots = new ArrayList<>();
            int m = 8 * 60;
            for (int p = 1; p <= 10; p++) {
                slots.add(Map.of("sequenceNo", p, "slotType", "TEACHING", "label", "P" + p,
                        "startTime", String.format("%02d:%02d", m / 60, m % 60),
                        "endTime", String.format("%02d:%02d", (m + 40) / 60, (m + 40) % 60)));
                m += 40;
            }
            days.add(Map.of("dayOfWeek", dow, "isWorkingDay", true, "slots", slots));
        }
        days.add(Map.of("dayOfWeek", 6, "isWorkingDay", false, "slots", List.of()));
        days.add(Map.of("dayOfWeek", 7, "isWorkingDay", false, "slots", List.of()));
        return json(mockMvc.perform(put("/api/v1/academic-years/" + y + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r0\"").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", days))))
                .andExpect(status().isOk()).andReturn());
    }

    private static String slotId(JsonNode cal, int dow, int seq) {
        for (JsonNode d : cal.get("days")) {
            if (d.get("dayOfWeek").asInt() == dow) {
                for (JsonNode s : d.get("slots")) {
                    if (s.get("sequenceNo").asInt() == seq) return s.get("id").asText();
                }
            }
        }
        throw new IllegalArgumentException("Slot not found dow=" + dow + " seq=" + seq);
    }

    private String createStd(AuthSession a, String y, String code, String name, int order) throws Exception {
        return json(mockMvc.perform(post("/api/v1/academic-years/" + y + "/standards")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("code", code, "name", name, "sortOrder", order))))
                .andExpect(status().isCreated()).andReturn()).get("id").asText();
    }

    private List<String> bulkClasses(AuthSession a, String y, String stdId, int count) throws Exception {
        JsonNode items = json(mockMvc.perform(post("/api/v1/academic-years/" + y + "/standards/" + stdId + "/class-sections/bulk")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("prefix", "G", "startNumber", 1, "count", count))))
                .andExpect(status().isCreated()).andReturn()).get("items");
        List<String> out = new ArrayList<>();
        for (JsonNode n : items) out.add(n.get("id").asText());
        return out;
    }

    private String createSubject(AuthSession a, String code, String name) throws Exception {
        return json(mockMvc.perform(post("/api/v1/subjects")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", code, "name", name, "colorHex", "#2563EB", "category", "CORE"))))
                .andExpect(status().isCreated()).andReturn()).get("id").asText();
    }

    private void putReq(AuthSession a, String y, String stdId, String subjId, int weekly, int doubles) throws Exception {
        List<Map<String, Integer>> blocks = new ArrayList<>();
        int s = weekly - (2 * doubles);
        if (s > 0) blocks.add(Map.of("durationPeriods", 1, "count", s));
        if (doubles > 0) blocks.add(Map.of("durationPeriods", 2, "count", doubles));
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/standards/" + stdId + "/subject-requirements/" + subjId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("weeklyPeriods", weekly, "blocks", blocks))))
                .andExpect(status().isOk());
    }

    private String createTeacher(AuthSession a, String name, String code) throws Exception {
        return json(mockMvc.perform(post("/api/v1/teachers")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "teacherCode", code, "displayName", name, "employmentType", "FULL_TIME"))))
                .andExpect(status().isCreated()).andReturn()).get("id").asText();
    }

    private String upsertPrincipal(AuthSession a, String y, boolean en, int maxD, int maxW) throws Exception {
        return json(mockMvc.perform(put("/api/v1/academic-years/" + y + "/principal-profile")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "teachingEnabled", en,
                                "workloadPolicy", Map.of("teachingEnabled", en, "maxDailyPeriods", maxD, "maxWeeklyPeriods", maxW)))))
                .andExpect(status().isOk()).andReturn()).get("teacherId").asText();
    }

    private void setWorkload(AuthSession a, String y, String tid, boolean en, int maxD, int maxW,
                             Integer minFreeD, Integer maxConsec) throws Exception {
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/teachers/" + tid + "/workload-policy")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "teachingEnabled", en, "maxDailyPeriods", maxD, "maxWeeklyPeriods", maxW,
                                "minFreePeriodsPerDay", minFreeD))))
                .andExpect(status().isOk());
    }

    private void setElig(AuthSession a, String tid, List<String> subjIds) throws Exception {
        String etag = mockMvc.perform(get("/api/v1/teachers/" + tid + "/eligibilities").cookie(a.jsession()))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Map<String, String>> eligs = subjIds.stream().map(id -> Map.of("subjectId", id)).toList();
        mockMvc.perform(put("/api/v1/teachers/" + tid + "/eligibilities")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, etag).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("eligibilities", eligs))))
                .andExpect(status().isOk());
    }

    private MvcResult postAssign(AuthSession a, String y, String cid, String sid, String tid) throws Exception {
        return mockMvc.perform(post("/api/v1/academic-years/" + y + "/teaching-assignments")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "classSectionId", cid, "subjectId", sid, "teacherId", tid))))
                .andReturn();
    }

    private MvcResult postLock(AuthSession a, String y, String taId, String slotId, int dur, String reason) throws Exception {
        return mockMvc.perform(post("/api/v1/academic-years/" + y + "/locked-lessons")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "teachingAssignmentId", taId, "startTimeSlotId", slotId,
                                "durationPeriods", dur, "lockReason", reason))))
                .andReturn();
    }

    private JsonNode json(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }
}
