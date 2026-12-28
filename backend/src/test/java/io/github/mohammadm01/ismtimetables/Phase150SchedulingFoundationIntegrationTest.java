package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.generation.application.SchedulingInputAdapter;
import io.github.mohammadm01.ismtimetables.scheduler.application.SchedulingPreparationService;
import io.github.mohammadm01.ismtimetables.scheduler.application.SchedulingPreparationService.PreparedSchedulingInput;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.LessonDemand;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.OrToolsRuntimeInitializer;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchedulingConfigOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.util.ArrayList;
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
 * Phase 15.0 integration test verifying end-to-end persistence-detached conversion:
 * {@code SchedulingInputSnapshot} (loaded inside REPEATABLE_READ transaction)
 * -> {@code SchedulingInputAdapter} (outside transaction / closed persistence context)
 * -> {@code SchedulingPreparationService} (indexing, demand normalization, sparse candidates, validation)
 * on the full 44-teacher, 22-class, 264-assignment, 1,096-period synthetic reference school.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class Phase150SchedulingFoundationIntegrationTest {

    private static final String MIGRATOR_USER = "ism_p150_migrator";
    private static final String APP_USER = "ism_p150_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_p150_it")
            .withUsername("ism_p150_admin")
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
    void fullReferenceSchoolSnapshotAdaptsAndPreparesOutsideTransaction() throws Exception {
        AuthSession rf = register("Synthetic Ref P15.0");
        String y = createYear(rf, "2027-2028", "2027-06-01", "2028-04-30", true);
        JsonNode cal = save50PeriodCalendarNoBreak(rf, y);
        String[] stdCodes = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] divCounts = {3, 4, 4, 4, 4, 3};
        List<String> stdIds = new ArrayList<>();
        List<List<String>> classesByStd = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String sid = createStd(rf, y, stdCodes[i], stdCodes[i], i + 1);
            stdIds.add(sid);
            classesByStd.add(bulkClasses(rf, y, sid, divCounts[i]));
        }
        String[] sCodes = {"ENG", "HIN", "MAR", "MATH", "SCI", "HIST", "GEOG", "COMP", "PE", "ART", "MUS", "LIB", "LAB"};
        List<String> sIds = new ArrayList<>();
        for (String sc : sCodes) sIds.add(createSubject(rf, sc, "Subj " + sc));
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
        List<String> tIds = new ArrayList<>();
        int[] remCap = new int[44];
        tIds.add(pTid);
        remCap[0] = 7;
        setElig(rf, pTid, sIds);
        for (int t = 1; t < 44; t++) {
            String tid = createTeacher(rf, "Ref T" + t, "RT" + t);
            setWorkload(rf, y, tid, true, 6, 30, 0, null);
            setElig(rf, tid, sIds);
            tIds.add(tid);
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

        // Lock 4 singles + 2 doubles (non-overlapping) = 8 locked, 1,088 remaining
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

        // 1. Load snapshot inside REPEATABLE_READ transaction (returns detached deeply immutable record!)
        AuthorizedSchool auth = new AuthorizedSchool(
                UUID.randomUUID(), rf.schoolId(), UUID.randomUUID(), "Synthetic Ref P15.0", "PRINCIPAL");
        SchedulingInputSnapshot snapshot = schedulingInputs.buildPreviewSnapshot(auth, UUID.fromString(y));
        assertThat(snapshot.inputsValid()).isTrue();
        assertThat(snapshot.totalRequiredPeriods()).isEqualTo(1096);
        assertThat(snapshot.totalLockedPeriods()).isEqualTo(8);
        assertThat(snapshot.totalRemainingPeriods()).isEqualTo(1088);

        // 2. Convert & prepare COMPLETELY OUTSIDE any Spring transaction / persistence context!
        long heapBefore = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        SchedulingProblem problem = SchedulingInputAdapter.adapt(snapshot);
        PreparedSchedulingInput prep = new SchedulingPreparationService().prepare(problem, CancellationToken.none());
        long heapAfter = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();

        assertThat(prep.cancelled()).isFalse();
        assertThat(prep.hasBlockingDiagnostics()).isFalse();
        assertThat(prep.indexedProblem().numTeachers()).isEqualTo(44);
        assertThat(prep.indexedProblem().numClasses()).isEqualTo(22);
        assertThat(prep.indexedProblem().numSlots()).isEqualTo(50);
        assertThat(prep.indexedProblem().numAssignments()).isEqualTo(264);
        assertThat(prep.normalization().totalRequiredPeriods()).isEqualTo(1096);
        assertThat(prep.normalization().totalLockedPeriods()).isEqualTo(8);
        assertThat(prep.normalization().totalRemainingPeriods()).isEqualTo(1088);
        assertThat(prep.normalization().lockedSingles()).isEqualTo(4);
        assertThat(prep.normalization().lockedDoubles()).isEqualTo(2);

        // Measure min/max/avg candidate domain size across active remaining demands
        int minDom = Integer.MAX_VALUE;
        int maxDom = 0;
        long sumDom = 0;
        int activeDemands = 0;
        for (LessonDemand dm : prep.normalization().demands()) {
            if (dm.remainingCount() == 0) continue;
            int sz = prep.candidateDomain().candidatesForDemand(dm.demandIndex()).length;
            minDom = Math.min(minDom, sz);
            maxDom = Math.max(maxDom, sz);
            sumDom += sz;
            activeDemands++;
        }
        double avgDom = activeDemands == 0 ? 0.0 : (double) sumDom / activeDemands;

        // 3. Verify native init does NOT flip SCHEDULING_ENGINE to ready in config-status!
        OrToolsRuntimeInitializer.shared().initializeOnce();
        JsonNode cs = json(mockMvc.perform(get("/api/v1/school/config-status").cookie(rf.jsession()))
                .andExpect(status().isOk()).andReturn());
        assertThat(cs.get("readyForGeneration").asBoolean()).isFalse();
        assertThat(cs.toString()).contains("\"SCHEDULING_ENGINE\"");

        System.out.printf(
                "PHASE15_0_REF_PREP: teachers=%d classes=%d slots=%d assigns=%d demands=%d sDem=%d dDem=%d "
                        + "req=%d locked=%d(s=%d,d=%d) rem=%d(s=%d,d=%d) totalCands=%d sCands=%d dCands=%d "
                        + "domMin=%d domMax=%d domAvg=%.2f prepMs=%.3f heapDeltaBytes=%d blocking=%d%n",
                prep.indexedProblem().numTeachers(), prep.indexedProblem().numClasses(),
                prep.indexedProblem().numSlots(), prep.indexedProblem().numAssignments(),
                prep.normalization().demands().size(),
                prep.normalization().demands().stream().filter(d -> d.durationPeriods() == 1).count(),
                prep.normalization().demands().stream().filter(d -> d.durationPeriods() == 2).count(),
                prep.normalization().totalRequiredPeriods(),
                prep.normalization().totalLockedPeriods(), prep.normalization().lockedSingles(), prep.normalization().lockedDoubles(),
                prep.normalization().totalRemainingPeriods(), prep.normalization().remainingSingles(), prep.normalization().remainingDoubles(),
                prep.candidateDomain().totalCandidates(),
                prep.candidateDomain().singleCandidateCount(), prep.candidateDomain().doubleCandidateCount(),
                minDom, maxDom, avgDom,
                prep.preparationNanos() / 1_000_000.0,
                heapAfter - heapBefore,
                prep.diagnostics().size());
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
                                "email", "p150." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu",
                                "password", "SynthP150Pass!1234"))))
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
