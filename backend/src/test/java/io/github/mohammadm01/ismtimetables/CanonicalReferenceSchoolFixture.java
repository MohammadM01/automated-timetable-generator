package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Shared test fixture builder for <strong>FIXTURE A — Canonical Variable-Day Reference School</strong>.
 * <p>
 * Preserves the documented reference configuration from {@code docs/02-capacity-estimation.md}
 * and Phases 12–13.1:
 * <ul>
 *   <li>Calendar: Mon=9, Tue=9, Wed=9, Thu=9, Fri=5, Sat=9, Sun=closed (50 teaching periods/wk),
 *       with ASSEMBLY on Mon–Thu &amp; Sat and RECESS after P3 on every working day.</li>
 *   <li>6 standards (V–X), 22 classes (3,4,4,4,4,3), 1,100 available slots, 1,096 required,
 *       4 unallocated in Standard VIII, 7 mandatory LAB double blocks (IX: 4, X: 3).</li>
 *   <li>44 teachers incl. principal (maxDaily=2, maxWeekly=7; 43 full-time maxDaily=6, maxWeekly=33).</li>
 *   <li>Phase 14 exact largest-remaining-capacity assignment rule => principal assigned 2 periods,
 *       min=2, max=30, avg=24.91 across 264 assignments.</li>
 * </ul>
 * Kept strictly separate from Phase 15.1's simplified uniform 5x10 <strong>FIXTURE B</strong>.
 */
final class CanonicalReferenceSchoolFixture {

    static final String[] STD_CODES = {"V", "VI", "VII", "VIII", "IX", "X"};
    static final int[] DIV_COUNTS = {3, 4, 4, 4, 4, 3};
    static final String[] SUBJ_CODES = {"ENG", "HIN", "MAR", "MATH", "SCI", "HIST", "GEOG", "COMP", "PE", "ART", "MUS", "LIB", "LAB"};
    static final int[][] REQS = {
            {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0},
            {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0},
            {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0},
            {7, 6, 5, 8, 7, 4, 4, 2, 2, 2, 1, 1, 0},
            {7, 5, 5, 8, 7, 4, 4, 3, 2, 1, 0, 1, 3},
            {7, 5, 5, 8, 7, 4, 4, 3, 2, 1, 0, 1, 3}
    };

    private CanonicalReferenceSchoolFixture() {
    }

    record SeededSchool(
            UUID schoolId,
            UUID yearId,
            Cookie jsession,
            Cookie xsrf,
            String csrfToken,
            UUID principalId,
            List<UUID> teacherIds,
            Map<UUID, String> teacherLabels,
            Map<UUID, String> classLabels,
            Map<UUID, String> subjectCodes,
            Map<UUID, Integer> assignedWeeklyByTeacher,
            UUID vG1Id,
            UUID viiiG1Id,
            UUID ixG1Id,
            UUID sampleSharedTeacherId,
            int lockedSingles,
            int lockedDoubles
    ) {
    }

    static SeededSchool seedFixtureA(MockMvc mockMvc, ObjectMapper mapper) throws Exception {
        MvcResult cr = mockMvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie xsrf = cr.getResponse().getCookie("XSRF-TOKEN");
        String tok = mapper.readTree(cr.getResponse().getContentAsString()).get("token").asText();
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(xsrf).header("X-XSRF-TOKEN", tok).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "schoolName", "Canonical Fixture A School",
                                "timezone", "Asia/Kolkata",
                                "principalName", "Canonical Principal",
                                "email", "fixA." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu",
                                "password", "SynthFixAPass!1234"))))
                .andExpect(status().isCreated()).andReturn();
        Cookie postXsrf = reg.getResponse().getCookie("XSRF-TOKEN");
        Cookie jsession = reg.getResponse().getCookie("JSESSIONID");
        Cookie effXsrf = postXsrf != null ? postXsrf : xsrf;
        String effTok = postXsrf != null ? postXsrf.getValue() : tok;
        UUID schoolId = UUID.fromString(mapper.readTree(reg.getResponse().getContentAsString())
                .get("membership").get("schoolId").asText());

        // Academic year (ACTIVE)
        MvcResult yRes = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(jsession, effXsrf).header("X-XSRF-TOKEN", effTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "label", "2027-2028", "startDate", "2027-06-01", "endDate", "2028-04-30"))))
                .andExpect(status().isCreated()).andReturn();
        UUID yearId = UUID.fromString(mapper.readTree(yRes.getResponse().getContentAsString()).get("id").asText());
        mockMvc.perform(patch("/api/v1/academic-years/" + yearId)
                        .cookie(jsession, effXsrf).header("X-XSRF-TOKEN", effTok)
                        .header(HttpHeaders.IF_MATCH, yRes.getResponse().getHeader(HttpHeaders.ETAG))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());

        // Canonical 6-day variable calendar: Mon-Thu=9 (ASM+REC after P3), Fri=5 (REC after P3), Sat=9 (ASM+REC after P3), Sun=closed
        List<Map<String, Object>> days = new ArrayList<>();
        for (int dow : List.of(1, 2, 3, 4, 6)) {
            days.add(buildCanonicalDay(dow, 9, true));
        }
        days.add(buildCanonicalDay(5, 5, false));
        days.add(Map.of("dayOfWeek", 7, "isWorkingDay", false, "slots", List.of()));
        JsonNode cal = mapper.readTree(mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/calendar")
                        .cookie(jsession, effXsrf).header("X-XSRF-TOKEN", effTok)
                        .header(HttpHeaders.IF_MATCH, "\"cal-r0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("days", days))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(cal.get("weeklyTeachingCapacity").asInt()).isEqualTo(50);

        // Standards & 22 class sections
        List<UUID> stdIds = new ArrayList<>();
        List<List<UUID>> classesByStd = new ArrayList<>();
        Map<UUID, String> classLabels = new HashMap<>();
        for (int i = 0; i < STD_CODES.length; i++) {
            UUID sid = UUID.fromString(mapper.readTree(mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/standards")
                            .cookie(jsession, effXsrf).header("X-XSRF-TOKEN", effTok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("code", STD_CODES[i], "name", STD_CODES[i], "sortOrder", i + 1))))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asText());
            stdIds.add(sid);
            JsonNode items = mapper.readTree(mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/standards/" + sid + "/class-sections/bulk")
                            .cookie(jsession, effXsrf).header("X-XSRF-TOKEN", effTok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("prefix", "G", "startNumber", 1, "count", DIV_COUNTS[i]))))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("items");
            List<UUID> cls = new ArrayList<>();
            for (int d = 0; d < items.size(); d++) {
                UUID cid = UUID.fromString(items.get(d).get("id").asText());
                cls.add(cid);
                classLabels.put(cid, STD_CODES[i] + " G" + (d + 1));
            }
            classesByStd.add(cls);
        }

        // Subjects & 74 standard requirements (LAB in IX & X includes 1 mandatory double + 1 single = 3)
        List<UUID> subjIds = new ArrayList<>();
        Map<UUID, String> subjectCodes = new HashMap<>();
        for (String sc : SUBJ_CODES) {
            UUID sid = UUID.fromString(mapper.readTree(mockMvc.perform(post("/api/v1/subjects")
                            .cookie(jsession, effXsrf).header("X-XSRF-TOKEN", effTok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "code", sc, "name", "Subj " + sc, "colorHex", "#2563EB", "category", "CORE"))))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asText());
            subjIds.add(sid);
            subjectCodes.put(sid, sc);
        }
        for (int i = 0; i < STD_CODES.length; i++) {
            for (int j = 0; j < SUBJ_CODES.length; j++) {
                int w = REQS[i][j];
                if (w == 0) continue;
                int doubles = (j == 12) ? 1 : 0;
                int singles = w - (2 * doubles);
                List<Map<String, Integer>> blocks = new ArrayList<>();
                if (singles > 0) blocks.add(Map.of("durationPeriods", 1, "count", singles));
                if (doubles > 0) blocks.add(Map.of("durationPeriods", 2, "count", doubles));
                mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/standards/" + stdIds.get(i) + "/subject-requirements/" + subjIds.get(j))
                                .cookie(jsession, effXsrf).header("X-XSRF-TOKEN", effTok)
                                .header(HttpHeaders.IF_NONE_MATCH, "*")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of("weeklyPeriods", w, "blocks", blocks))))
                        .andExpect(status().isOk());
            }
        }

        // Principal (maxDaily=2, maxWeekly=7) + 43 full-time teachers (maxDaily=6, maxWeekly=33 on 6-day calendar!)
        UUID principalId = UUID.fromString(mapper.readTree(mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/principal-profile")
                        .cookie(jsession, effXsrf).header("X-XSRF-TOKEN", effTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "teachingEnabled", true,
                                "workloadPolicy", Map.of("teachingEnabled", true, "maxDailyPeriods", 2, "maxWeeklyPeriods", 7)))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("teacherId").asText());
        List<UUID> teacherIds = new ArrayList<>();
        Map<UUID, String> teacherLabels = new HashMap<>();
        int[] remCap = new int[44];
        teacherIds.add(principalId);
        teacherLabels.put(principalId, "PRIN");
        remCap[0] = 7;
        setElig(mockMvc, mapper, jsession, effXsrf, effTok, principalId, subjIds);

        for (int t = 1; t < 44; t++) {
            UUID tid = UUID.fromString(mapper.readTree(mockMvc.perform(post("/api/v1/teachers")
                            .cookie(jsession, effXsrf).header("X-XSRF-TOKEN", effTok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "teacherCode", "T" + t, "displayName", "Ref T" + t, "employmentType", "FULL_TIME"))))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asText());
            mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/teachers/" + tid + "/workload-policy")
                            .cookie(jsession, effXsrf).header("X-XSRF-TOKEN", effTok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "teachingEnabled", true, "maxDailyPeriods", 6, "maxWeeklyPeriods", 33,
                                    "minFreePeriodsPerDay", 0))))
                    .andExpect(status().isOk());
            setElig(mockMvc, mapper, jsession, effXsrf, effTok, tid, subjIds);
            teacherIds.add(tid);
            teacherLabels.put(tid, "T" + t);
            // Match Phase 14's exact 30-period allocation pool so principal=2, min=2, max=30, avg=24.91!
            remCap[t] = 30;
        }

        // Exact Phase 14 largest-remaining-capacity assignment rule across ALL 44 teachers (no special principal override!)
        Map<UUID, Integer> assignedByTeacher = new HashMap<>();
        List<String[]> singleTas = new ArrayList<>();
        List<String[]> doubleTas = new ArrayList<>();
        int totalCreated = 0;
        for (int i = 0; i < STD_CODES.length; i++) {
            for (UUID cid : classesByStd.get(i)) {
                for (int j = 0; j < SUBJ_CODES.length; j++) {
                    int w = REQS[i][j];
                    if (w == 0) continue;
                    int chosen = -1, bestRem = -1;
                    for (int k = 0; k < 44; k++) {
                        if (remCap[k] >= w && remCap[k] > bestRem) {
                            bestRem = remCap[k];
                            chosen = k;
                        }
                    }
                    assertThat(chosen).isGreaterThanOrEqualTo(0);
                    UUID tid = teacherIds.get(chosen);
                    MvcResult ar = mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/teaching-assignments")
                                    .cookie(jsession, effXsrf).header("X-XSRF-TOKEN", effTok)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(mapper.writeValueAsString(Map.of(
                                            "classSectionId", cid.toString(),
                                            "subjectId", subjIds.get(j).toString(),
                                            "teacherId", tid.toString()))))
                            .andExpect(status().isCreated()).andReturn();
                    String aid = mapper.readTree(ar.getResponse().getContentAsString()).get("id").asText();
                    remCap[chosen] -= w;
                    assignedByTeacher.merge(tid, w, Integer::sum);
                    totalCreated++;
                    if (j == 12) doubleTas.add(new String[]{aid, cid.toString(), tid.toString()});
                    else if (j == 0) singleTas.add(new String[]{aid, cid.toString(), tid.toString()});
                }
            }
        }
        assertThat(totalCreated).isEqualTo(264);
        assertThat(assignedByTeacher.get(principalId)).isEqualTo(2);

        // Lock 4 singles (Mon-Thu P1) + 2 doubles (Mon-Tue P4-P5, safely AFTER RECESS!) = 8 locked, 1,088 remaining!
        List<String> usedCls = new ArrayList<>();
        List<String> usedTch = new ArrayList<>();
        int ls = 0, ld = 0;
        for (String[] s : singleTas) {
            if (ls >= 4) break;
            if (usedCls.contains(s[1]) || usedTch.contains(s[2])) continue;
            String slotId = teachingSlotId(cal, ls + 1, 1); // Mon..Thu P1
            int st = postLock(mockMvc, mapper, jsession, effXsrf, effTok, yearId, s[0], slotId, 1, "CanS" + ls);
            if (st == 201) { usedCls.add(s[1]); usedTch.add(s[2]); ls++; }
        }
        for (String[] d : doubleTas) {
            if (ld >= 2) break;
            if (usedCls.contains(d[1]) || usedTch.contains(d[2])) continue;
            String slotId = teachingSlotId(cal, ld + 1, 4); // Mon..Tue P4-P5 (same breakGroup AFTER RECESS!)
            int st = postLock(mockMvc, mapper, jsession, effXsrf, effTok, yearId, d[0], slotId, 2, "CanD" + ld);
            if (st == 201) { usedCls.add(d[1]); usedTch.add(d[2]); ld++; }
        }
        assertThat(ls).isEqualTo(4);
        assertThat(ld).isEqualTo(2);

        return new SeededSchool(
                schoolId, yearId, jsession, effXsrf, effTok,
                principalId, teacherIds, teacherLabels, classLabels, subjectCodes, assignedByTeacher,
                classesByStd.get(0).get(0),
                classesByStd.get(3).get(0),
                classesByStd.get(4).get(0),
                teacherIds.get(1),
                ls, ld
        );
    }

    private static Map<String, Object> buildCanonicalDay(int dow, int periods, boolean assembly) {
        List<Map<String, Object>> slots = new ArrayList<>();
        int seq = 1;
        int min = 8 * 60;
        if (assembly) {
            slots.add(slot(seq++, "ASSEMBLY", "Assembly", fmt(min), fmt(min + 15)));
            min += 15;
        }
        for (int p = 1; p <= periods; p++) {
            slots.add(slot(seq++, "TEACHING", "P" + p, fmt(min), fmt(min + 40)));
            min += 40;
            if (p == 3) {
                slots.add(slot(seq++, "RECESS", "Short Recess", fmt(min), fmt(min + 15)));
                min += 15;
            }
        }
        return Map.of("dayOfWeek", dow, "isWorkingDay", true, "slots", slots);
    }

    private static Map<String, Object> slot(int seq, String type, String label, String start, String end) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sequenceNo", seq);
        m.put("slotType", type);
        m.put("label", label);
        m.put("startTime", start);
        m.put("endTime", end);
        return m;
    }

    private static String fmt(int mins) {
        return String.format("%02d:%02d", mins / 60, mins % 60);
    }

    private static String teachingSlotId(JsonNode cal, int dow, int teachingSeq) {
        for (JsonNode d : cal.get("days")) {
            if (d.get("dayOfWeek").asInt() == dow) {
                for (JsonNode s : d.get("slots")) {
                    if ("TEACHING".equals(s.get("slotType").asText())
                            && s.get("teachingSequenceNo").asInt() == teachingSeq) {
                        return s.get("id").asText();
                    }
                }
            }
        }
        throw new IllegalArgumentException("Teaching slot not found dow=" + dow + " tSeq=" + teachingSeq);
    }

    private static void setElig(MockMvc mockMvc, ObjectMapper mapper, Cookie jsession, Cookie xsrf, String tok,
                                UUID tid, List<UUID> subjIds) throws Exception {
        String etag = mockMvc.perform(get("/api/v1/teachers/" + tid + "/eligibilities").cookie(jsession))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Map<String, String>> eligs = subjIds.stream().map(id -> Map.of("subjectId", id.toString())).toList();
        mockMvc.perform(put("/api/v1/teachers/" + tid + "/eligibilities")
                        .cookie(jsession, xsrf).header("X-XSRF-TOKEN", tok)
                        .header(HttpHeaders.IF_MATCH, etag).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("eligibilities", eligs))))
                .andExpect(status().isOk());
    }

    private static int postLock(MockMvc mockMvc, ObjectMapper mapper, Cookie jsession, Cookie xsrf, String tok,
                                UUID yearId, String taId, String slotId, int dur, String reason) throws Exception {
        return mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/locked-lessons")
                        .cookie(jsession, xsrf).header("X-XSRF-TOKEN", tok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "teachingAssignmentId", taId, "startTimeSlotId", slotId,
                                "durationPeriods", dur, "lockReason", reason))))
                .andReturn().getResponse().getStatus();
    }
}
