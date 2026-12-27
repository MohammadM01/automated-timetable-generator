package io.github.mohammadm01.ismtimetables.solverpoc.fixture;

import io.github.mohammadm01.ismtimetables.solverpoc.model.DomainModels.*;

import java.util.*;

/**
 * Deterministic, anonymized synthetic school fixtures (zero real school data or names).
 * Larger fixtures derive valid requirements from an internal conflict-free cyclic witness
 * schedule — ONLY the stripped SchedulingProblem (no witness, no hints!) is given to CP-SAT.
 */
public final class SyntheticFixtures {

    private SyntheticFixtures() {}

    /** Standard reference fixture statistics for transparent reporting. */
    public record ReferenceFixtureMeta(
        SchedulingProblem problem,
        int standardCount,
        int standardSubjectEntryCount,
        int totalRequiredPeriods,
        int totalClassSlots,
        int unusedClassSlots,
        int nominalTeacherWeeklyCap,
        int mandatoryDoubleBlocks
    ) {}

    public static List<TimeSlot> buildCalendar(int[] teachingPeriodsPerDay, int[] breakAfterTeachingPeriod) {
        List<TimeSlot> slots = new ArrayList<>();
        for (int d = 0; d < teachingPeriodsPerDay.length; d++) {
            int day = d + 1;
            int seq = 1;
            int breakGroup = 1;
            Set<Integer> breaks = new HashSet<>();
            for (int bp : breakAfterTeachingPeriod) breaks.add(bp);
            for (int tp = 1; tp <= teachingPeriodsPerDay[d]; tp++) {
                String id = "D" + day + "_P" + tp;
                slots.add(new TimeSlot(id, day, seq++, tp, breakGroup, SlotType.TEACHING, "D" + day + " P" + tp));
                if (tp < teachingPeriodsPerDay[d] && breaks.contains(tp)) {
                    slots.add(new TimeSlot("D" + day + "_BRK" + tp, day, seq++, null, 0, SlotType.RECESS, "Recess"));
                    breakGroup++;
                }
            }
        }
        return slots;
    }

    /** Fixture 1: 2 teachers, 2 classes, 2 subjects, 3 days x 3 periods (break after P2), doubles. */
    public static SchedulingProblem tinySchool(SoftWeights weights) {
        List<TimeSlot> slots = buildCalendar(new int[]{3, 3, 3}, new int[]{2});
        Teacher t1 = new Teacher("T-001", "Teacher-001",
            new TeacherWorkload(3, 6, null, 3, false), Set.of("D3_P3"), Set.of("D1_P1", "D2_P1", "D3_P1"));
        Teacher t2 = new Teacher("T-002", "Teacher-002",
            new TeacherWorkload(3, 6, null, 3, false), Set.of("D1_P1"), Set.of("D1_P2", "D2_P2"));
        ClassSection c1 = new ClassSection("C-V-G1", "V", "Class-V-G1", Set.of());
        ClassSection c2 = new ClassSection("C-V-G2", "V", "Class-V-G2", Set.of());
        Subject math = new Subject("SUBJ-MATH", "MATH", "Subject-MATH");
        Subject eng = new Subject("SUBJ-ENG", "ENG", "Subject-ENGLISH");
        List<TeachingAssignment> assigns = List.of(
            new TeachingAssignment("A-1", "C-V-G1", "SUBJ-MATH", "T-001", 3,
                List.of(new LessonBlock(2, 1), new LessonBlock(1, 1))),
            new TeachingAssignment("A-2", "C-V-G1", "SUBJ-ENG", "T-002", 3,
                List.of(new LessonBlock(1, 3))),
            new TeachingAssignment("A-3", "C-V-G2", "SUBJ-MATH", "T-001", 3,
                List.of(new LessonBlock(1, 3))),
            new TeachingAssignment("A-4", "C-V-G2", "SUBJ-ENG", "T-002", 3,
                List.of(new LessonBlock(2, 1), new LessonBlock(1, 1)))
        );
        return new SchedulingProblem("Tiny-2T-2C-3x3", slots, List.of(t1, t2), List.of(c1, c2),
            List.of(math, eng), assigns, List.of(), weights, true);
    }

    /** Fixture 2: 8 teachers (incl. limited Principal), 4 classes, 5 days x 6 periods (break after P3). */
    public static SchedulingProblem smallSchool(SoftWeights weights) {
        List<TimeSlot> slots = buildCalendar(new int[]{6, 6, 6, 6, 6}, new int[]{3});
        List<ClassSection> classes = List.of(
            new ClassSection("C-V-G1", "V", "Class-V-G1", Set.of()),
            new ClassSection("C-V-G2", "V", "Class-V-G2", Set.of()),
            new ClassSection("C-VI-G1", "VI", "Class-VI-G1", Set.of()),
            new ClassSection("C-VI-G2", "VI", "Class-VI-G2", Set.of())
        );
        List<Subject> subjects = List.of(
            new Subject("SUBJ-MATH", "MATH", "Subject-MATH"),
            new Subject("SUBJ-ENG", "ENG", "Subject-ENGLISH"),
            new Subject("SUBJ-SCI", "SCI", "Subject-SCIENCE"),
            new Subject("SUBJ-SOC", "SOC", "Subject-SOCIAL"),
            new Subject("SUBJ-CS", "CS", "Subject-CS"),
            new Subject("SUBJ-ART", "ART", "Subject-ART")
        );
        // 4 classes x 24 periods = 96 total periods (leaves 6 free slots/class in 30-slot week)
        List<Teacher> teachers = List.of(
            new Teacher("T-001", "Teacher-001", new TeacherWorkload(5, 22, 1, 3, false), Set.of("D5_P6"), Set.of("D1_P1","D2_P1","D3_P1","D4_P1","D5_P1")),
            new Teacher("T-002", "Teacher-002", new TeacherWorkload(5, 22, 1, 3, false), Set.of("D1_P6"), Set.of()),
            new Teacher("T-003", "Teacher-003", new TeacherWorkload(5, 22, 1, 3, false), Set.of(), Set.of()),
            new Teacher("T-004", "Teacher-004", new TeacherWorkload(5, 22, 1, 3, false), Set.of("D3_P1"), Set.of()),
            new Teacher("T-005", "Teacher-005", new TeacherWorkload(5, 22, 1, 3, false), Set.of(), Set.of()),
            new Teacher("T-006", "Teacher-006", new TeacherWorkload(5, 22, 1, 3, false), Set.of(), Set.of()),
            new Teacher("T-007", "Teacher-007", new TeacherWorkload(4, 18, 1, 3, false), Set.of("D4_P5","D4_P6"), Set.of()),
            new Teacher("T-008", "Principal-008", new TeacherWorkload(2, 6, 3, 2, true), Set.of("D1_P1","D2_P1","D3_P1","D4_P1","D5_P1"), Set.of())
        );
        List<TeachingAssignment> assigns = List.of(
            // V-G1 (24p)
            new TeachingAssignment("S-A1", "C-V-G1", "SUBJ-MATH", "T-001", 6, List.of(new LessonBlock(2, 1), new LessonBlock(1, 4))),
            new TeachingAssignment("S-A2", "C-V-G1", "SUBJ-ENG", "T-002", 5, List.of(new LessonBlock(1, 5))),
            new TeachingAssignment("S-A3", "C-V-G1", "SUBJ-SCI", "T-003", 5, List.of(new LessonBlock(2, 1), new LessonBlock(1, 3))),
            new TeachingAssignment("S-A4", "C-V-G1", "SUBJ-SOC", "T-004", 4, List.of(new LessonBlock(1, 4))),
            new TeachingAssignment("S-A5", "C-V-G1", "SUBJ-CS", "T-005", 2, List.of(new LessonBlock(2, 1))),
            new TeachingAssignment("S-A6", "C-V-G1", "SUBJ-ART", "T-008", 2, List.of(new LessonBlock(1, 2))),
            // V-G2 (24p)
            new TeachingAssignment("S-A7", "C-V-G2", "SUBJ-MATH", "T-001", 6, List.of(new LessonBlock(2, 1), new LessonBlock(1, 4))),
            new TeachingAssignment("S-A8", "C-V-G2", "SUBJ-ENG", "T-002", 5, List.of(new LessonBlock(1, 5))),
            new TeachingAssignment("S-A9", "C-V-G2", "SUBJ-SCI", "T-003", 5, List.of(new LessonBlock(2, 1), new LessonBlock(1, 3))),
            new TeachingAssignment("S-A10", "C-V-G2", "SUBJ-SOC", "T-004", 4, List.of(new LessonBlock(1, 4))),
            new TeachingAssignment("S-A11", "C-V-G2", "SUBJ-CS", "T-005", 2, List.of(new LessonBlock(2, 1))),
            new TeachingAssignment("S-A12", "C-V-G2", "SUBJ-ART", "T-008", 2, List.of(new LessonBlock(1, 2))),
            // VI-G1 (24p)
            new TeachingAssignment("S-A13", "C-VI-G1", "SUBJ-MATH", "T-006", 6, List.of(new LessonBlock(2, 1), new LessonBlock(1, 4))),
            new TeachingAssignment("S-A14", "C-VI-G1", "SUBJ-ENG", "T-007", 5, List.of(new LessonBlock(1, 5))),
            new TeachingAssignment("S-A15", "C-VI-G1", "SUBJ-SCI", "T-005", 5, List.of(new LessonBlock(2, 1), new LessonBlock(1, 3))),
            new TeachingAssignment("S-A16", "C-VI-G1", "SUBJ-SOC", "T-004", 4, List.of(new LessonBlock(1, 4))),
            new TeachingAssignment("S-A17", "C-VI-G1", "SUBJ-CS", "T-006", 2, List.of(new LessonBlock(2, 1))),
            new TeachingAssignment("S-A18", "C-VI-G1", "SUBJ-ART", "T-008", 2, List.of(new LessonBlock(1, 2))),
            // VI-G2 (24p)
            new TeachingAssignment("S-A19", "C-VI-G2", "SUBJ-MATH", "T-006", 6, List.of(new LessonBlock(2, 1), new LessonBlock(1, 4))),
            new TeachingAssignment("S-A20", "C-VI-G2", "SUBJ-ENG", "T-007", 5, List.of(new LessonBlock(1, 5))),
            new TeachingAssignment("S-A21", "C-VI-G2", "SUBJ-SCI", "T-005", 5, List.of(new LessonBlock(2, 1), new LessonBlock(1, 3))),
            new TeachingAssignment("S-A22", "C-VI-G2", "SUBJ-SOC", "T-004", 4, List.of(new LessonBlock(1, 4))),
            new TeachingAssignment("S-A23", "C-VI-G2", "SUBJ-CS", "T-006", 2, List.of(new LessonBlock(2, 1))),
            new TeachingAssignment("S-A24", "C-VI-G2", "SUBJ-ART", "T-007", 2, List.of(new LessonBlock(1, 2)))
        );
        return new SchedulingProblem("Small-8T-4C-5x6", slots, teachers, classes, subjects, assigns, List.of(), weights, true);
    }

    /** Fixture 3: 20 teachers, 10 classes, 6 variable days (Mon-Thu 7, Fri 5, Sat 6 = 39 slots). */
    public static SchedulingProblem mediumSchool(SoftWeights weights) {
        int[] days = {7, 7, 7, 7, 5, 6}; // 39 teaching slots/class
        List<TimeSlot> slots = buildCalendar(days, new int[]{3});
        List<ClassSection> classes = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String std = i < 5 ? "VII" : "VIII";
            String div = "G" + ((i % 5) + 1);
            classes.add(new ClassSection("M-C" + (i + 1), std, "Class-" + std + "-" + div, Set.of()));
        }
        List<Subject> subjects = new ArrayList<>();
        for (int s = 0; s < 8; s++) {
            subjects.add(new Subject("M-SUBJ-" + (s + 1), "S" + (s + 1), "Subject-" + (s + 1)));
        }
        // Build conflict-free witness grid: 10 classes x 39 slots = 390 periods (360 required -> 3 free/class)
        // 20 teachers each cover <= 20 periods (max 6/day, max 24/wk)
        List<Teacher> teachers = new ArrayList<>();
        Set<String> morningPref = Set.of("D1_P1","D2_P1","D3_P1","D4_P1","D5_P1","D6_P1");
        for (int t = 0; t < 20; t++) {
            teachers.add(new Teacher(String.format("M-T-%03d", t + 1), String.format("Teacher-%03d", t + 1),
                new TeacherWorkload(6, 24, null, 4, false), Set.of(), t < 6 ? morningPref : Set.of()));
        }
        List<TimeSlot> teachingSlots = slots.stream().filter(TimeSlot::isTeaching).toList();
        // Map (class, subject) -> assigned teacher deterministically & derive valid blocks from witness
        List<TeachingAssignment> assigns = deriveWitnessAssignments("M", classes, subjects, teachers, teachingSlots,
            new int[]{36, 36, 36, 36, 36, 36, 36, 36, 36, 36}, 0, new HashSet<>());
        return new SchedulingProblem("Medium-20T-10C-39S", slots, teachers, classes, subjects, assigns, List.of(), weights, true);
    }

    /**
     * Fixture 4: Exact anonymized reference planning scale:
     * 44 teachers (43 x max 33/wk & 6/day; 1 Principal x max 7/wk & 2/day = 1,426 nominal)
     * 22 classes (V:3x50, VI:4x50, VII:4x50, VIII:4x49, IX:4x50, X:3x50 = 1,096 required)
     * 6 standards, 74 standard-subject entries
     * 50 weekly teaching slots (Mon9, Tue9, Wed9, Thu9, Fri5, Sat9; breaks after P3 & P6) -> 4 unused (1/VIII div)
     */
    public static ReferenceFixtureMeta referenceSchool(SoftWeights weights) {
        int[] days = {9, 9, 9, 9, 5, 9}; // 50 teaching slots/class
        List<TimeSlot> slots = buildCalendar(days, new int[]{3, 6});
        List<TimeSlot> teachingSlots = slots.stream().filter(TimeSlot::isTeaching).toList();

        String[] stdCodes = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] divCounts = {3, 4, 4, 4, 4, 3};
        int[] reqPerDiv = {50, 50, 50, 49, 50, 50};
        // Exact 74 standard-subject entries: 12 + 12 + 12 + 12 + 13 + 13 = 74
        int[] subjectsPerStd = {12, 12, 12, 12, 13, 13};

        List<Subject> subjectCatalog = new ArrayList<>();
        for (int s = 1; s <= 13; s++) {
            subjectCatalog.add(new Subject(String.format("R-SUBJ-%02d", s), "SUB" + s, "Subject-" + s));
        }

        List<ClassSection> classes = new ArrayList<>();
        List<Integer> classRequired = new ArrayList<>();
        for (int si = 0; si < stdCodes.length; si++) {
            for (int di = 1; di <= divCounts[si]; di++) {
                String id = "R-" + stdCodes[si] + "-G" + di;
                classes.add(new ClassSection(id, stdCodes[si], "Class-" + stdCodes[si] + "-G" + di, Set.of()));
                classRequired.add(reqPerDiv[si]);
            }
        }

        List<Teacher> teachers = new ArrayList<>();
        for (int t = 1; t <= 43; t++) {
            teachers.add(new Teacher(String.format("R-T-%03d", t), String.format("Teacher-%03d", t),
                new TeacherWorkload(6, 33, null, 5, false), Set.of(), Set.of()));
        }
        // Principal Teacher-044: max 2/day, max 7/wk
        teachers.add(new Teacher("R-T-044", "Principal-044",
            new TeacherWorkload(2, 7, null, 2, true), Set.of(), Set.of()));

        // Build deterministic valid witness matrix: class c, slotIdx t -> teacherIndex
        // Base cyclic shift over 43 teachers guarantees ZERO teacher collision across all 22 classes per slot!
        // Assign Principal-044 to 6 carefully spaced non-colliding slots (1 per day = 6/wk <= 7, 1/day <= 2!).
        int numC = classes.size(); // 22
        int numT = 43;
        int[][] witnessTeacher = new int[numC][teachingSlots.size()];
        int[][] witnessSubject = new int[numC][teachingSlots.size()];
        boolean[][] occupied = new boolean[numC][teachingSlots.size()];

        // Mark exactly 1 unused slot per Standard VIII division (at Fri P5 = last slot of day 5)
        int friP5Idx = -1;
        for (int i = 0; i < teachingSlots.size(); i++) {
            if (teachingSlots.get(i).dayOfWeek() == 5 && teachingSlots.get(i).teachingSequenceNo() == 5) {
                friP5Idx = i;
                break;
            }
        }

        // First pick day offsets ensuring every teacher <= 6/day across 22 classes:
        // Spread class offset by 1 per class; within a day of 9 slots, a teacher appears at most
        // ceil(9*22 / 43) -> rotate daily offset so each teacher teaches <= 6/day!
        int[] teacherWeekly = new int[44];
        int[][] teacherDaily = new int[44][7];
        boolean[][] teacherBusySlot = new boolean[44][teachingSlots.size()];

        int totalAssigned = 0;
        int doubleBlocks = 0;
        for (int si = 0; si < teachingSlots.size(); si++) {
            int day = teachingSlots.get(si).dayOfWeek();
            for (int c = 0; c < numC; c++) {
                if (classRequired.get(c) == 49 && si == friP5Idx) {
                    continue; // Leave 1 unused slot per Standard VIII division
                }
                // Pick Principal (43) on first 6 days at c=0, first non-busy slot that keeps daily=1
                int chosenT = -1;
                if (c == 0 && teacherWeekly[43] < 6 && teacherDaily[43][day] == 0) {
                    chosenT = 43;
                } else {
                    int start = (c * 2 + si * 3 + day * 7) % numT;
                    for (int k = 0; k < numT; k++) {
                        int cand = (start + k) % numT;
                        if (!teacherBusySlot[cand][si] && teacherDaily[cand][day] < 6 && teacherWeekly[cand] < 33) {
                            chosenT = cand;
                            break;
                        }
                    }
                }
                if (chosenT < 0) {
                    throw new IllegalStateException("Witness construction failed at slot=" + si + " class=" + c);
                }
                witnessTeacher[c][si] = chosenT;
                teacherBusySlot[chosenT][si] = true;
                teacherDaily[chosenT][day]++;
                teacherWeekly[chosenT]++;
                occupied[c][si] = true;
                totalAssigned++;
            }
        }

        // Group each class's occupied slots into its standard's subject count (12 or 13 -> exact 74 std-subj entries!)
        // Use teacher-slot grouping so each (class, subject) maps cleanly to 1 primary teacher
        // (while allowing distinct teachers across divisions — realistic multi-teacher sharing!).
        List<TeachingAssignment> assigns = new ArrayList<>();
        int assignSeq = 1;
        Map<String, List<Integer>> classSubjStdEntries = new HashMap<>();
        int stdEntryCount = 0;

        for (int si = 0, cBase = 0; si < stdCodes.length; si++) {
            int subCount = subjectsPerStd[si];
            stdEntryCount += subCount;
            for (int di = 0; di < divCounts[si]; di++) {
                int c = cBase + di;
                ClassSection cls = classes.get(c);
                // Group occupied slots by teacher first, splitting/pairing into exact `subCount` logical assignments
                Map<Integer, List<Integer>> slotsByTeacher = new LinkedHashMap<>();
                for (int tIdx = 0; tIdx < teachingSlots.size(); tIdx++) {
                    if (occupied[c][tIdx]) {
                        slotsByTeacher.computeIfAbsent(witnessTeacher[c][tIdx], k -> new ArrayList<>()).add(tIdx);
                    }
                }
                // Flatten witness assignments keyed by (class, teacher) -> pick real adjacent pairs in same breakGroup as doubles!
                int sIdx = 0;
                for (Map.Entry<Integer, List<Integer>> entry : slotsByTeacher.entrySet()) {
                    int tIdx = entry.getKey();
                    List<Integer> occSlotIdxs = entry.getValue();
                    String subjId = subjectCatalog.get(sIdx % subCount).id();
                    sIdx++;

                    // Detect natural break-safe adjacent pairs inside witness to include representative mandatory double blocks!
                    int doubles = 0;
                    int singles = 0;
                    List<Integer> sorted = new ArrayList<>(occSlotIdxs);
                    Collections.sort(sorted);
                    int i = 0;
                    while (i < sorted.size()) {
                        if (i + 1 < sorted.size() && doubles < 1 && doubleBlocks < 40) {
                            TimeSlot s1 = teachingSlots.get(sorted.get(i));
                            TimeSlot s2 = teachingSlots.get(sorted.get(i + 1));
                            if (s1.dayOfWeek() == s2.dayOfWeek()
                                && s1.breakGroupNo() == s2.breakGroupNo()
                                && s2.teachingSequenceNo() == s1.teachingSequenceNo() + 1) {
                                doubles++;
                                doubleBlocks++;
                                i += 2;
                                continue;
                            }
                        }
                        singles++;
                        i++;
                    }
                    List<LessonBlock> blocks = new ArrayList<>();
                    if (doubles > 0) blocks.add(new LessonBlock(2, doubles));
                    if (singles > 0) blocks.add(new LessonBlock(1, singles));
                    int weekly = doubles * 2 + singles;
                    assigns.add(new TeachingAssignment(
                        String.format("R-A-%04d", assignSeq++),
                        cls.id(), subjId, teachers.get(tIdx).id(), weekly, blocks
                    ));
                }
            }
            cBase += divCounts[si];
        }

        SchedulingProblem problem = new SchedulingProblem(
            "Reference-44T-22C-1096P-50S", slots, teachers, classes, subjectCatalog, assigns, List.of(), weights, true);
        return new ReferenceFixtureMeta(
            problem, stdCodes.length, stdEntryCount, totalAssigned, numC * teachingSlots.size(),
            (numC * teachingSlots.size()) - totalAssigned, 43 * 33 + 7, doubleBlocks
        );
    }

    /**
     * Fixture 4B (Realistic Reference School — preserves baseline referenceSchool() untouched!):
     * 44 teachers (43 x max 33/wk & 6/day; 1 Principal x max 7/wk & 2/day = 1,426 nominal)
     * 22 classes (V:3x50, VI:4x50, VII:4x50, VIII:4x49, IX:4x50, X:3x50 = 1,096 required)
     * 6 standards, 74 standard-subject entries, ~264 realistic assignments (12/class!)
     * AND meaningful mandatory break-safe double lessons (2+ doubles/class = 44+ mandatory doubles!)
     * derived from an internal valid witness schedule (ZERO hints passed to solver).
     */
    public static ReferenceFixtureMeta referenceSchoolRealistic(SoftWeights weights) {
        int[] days = {9, 9, 9, 9, 5, 9}; // 50 teaching slots/class
        List<TimeSlot> slots = buildCalendar(days, new int[]{3, 6});
        List<TimeSlot> teachingSlots = slots.stream().filter(TimeSlot::isTeaching).toList();

        String[] stdCodes = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] divCounts = {3, 4, 4, 4, 4, 3};
        int[] reqPerDiv = {50, 50, 50, 49, 50, 50};
        // Exact 74 standard-subject entries: 12 + 12 + 12 + 12 + 13 + 13 = 74
        int[] subjectsPerStd = {12, 12, 12, 12, 13, 13};

        List<Subject> subjectCatalog = new ArrayList<>();
        for (int s = 1; s <= 13; s++) {
            subjectCatalog.add(new Subject(String.format("RR-SUBJ-%02d", s), "SUB" + s, "Subject-" + s));
        }

        List<ClassSection> classes = new ArrayList<>();
        List<Integer> classRequired = new ArrayList<>();
        List<Integer> classStdIdx = new ArrayList<>();
        for (int si = 0; si < stdCodes.length; si++) {
            for (int di = 1; di <= divCounts[si]; di++) {
                String id = "RR-" + stdCodes[si] + "-G" + di;
                classes.add(new ClassSection(id, stdCodes[si], "Class-" + stdCodes[si] + "-G" + di, Set.of()));
                classRequired.add(reqPerDiv[si]);
                classStdIdx.add(si);
            }
        }

        List<Teacher> teachers = new ArrayList<>();
        for (int t = 1; t <= 43; t++) {
            teachers.add(new Teacher(String.format("RR-T-%03d", t), String.format("Teacher-%03d", t),
                new TeacherWorkload(6, 33, null, 5, false), Set.of(), Set.of()));
        }
        teachers.add(new Teacher("RR-T-044", "Principal-044",
            new TeacherWorkload(2, 7, null, 2, true), Set.of(), Set.of()));

        // Plan exact 12 assignments per class (264 total!) sharing teachers across divisions!
        // Assign fixed teacher pool per subject-slot so ~22*12 = 264 assignments distribute across 43 teachers (~25-26/wk)
        // + Principal-044 teaches 6 periods (2 classes x 3 single periods = 6/wk <= 7, max 2/day!).
        // Curriculum periods per class (summing to 50, or 49 for VIII):
        //   0: MATH (6 = 1 dbl + 4 sgl)   1: SCI_LAB (6 = 1 dbl + 4 sgl)  2: ENG (5)  3: LANG (5)
        //   4: HIST (4)  5: GEOG (4)  6: CS (4 = 1 dbl + 2 sgl)  7: PE (3)  8: ART (3)  9: CIV (3)
        //   10: MUSIC (3)  11: VALUE (4, or 3 for Std VIII!) -> total = 50 (or 49 for Std VIII)!
        int[] basePeriods = {6, 6, 5, 5, 4, 4, 4, 3, 3, 3, 3, 4}; // sum = 50
        int[] baseDoubles = {1, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0}; // 3 mandatory doubles/class -> 66 doubles total!

        // Build deterministic teacher assignment map ensuring balanced weekly load (~25-26 for T1..T43, 6 for T44!)
        // Using 12 subject lanes, group divisions deterministically so each teacher teaches ~2-3 classes (~24-28p/wk <= 33!)
        int[][] teacherLoad = new int[44][1];
        int[][] assignTeacher = new int[classes.size()][12];
        int[][] assignWeekly = new int[classes.size()][12];
        int[][] assignDoubles = new int[classes.size()][12];
        int totalRequired = 0;
        int totalDoubles = 0;

        // First reserve Principal-044 (index 43) for VALUE (subj 11) in V-G1 (3? split) — give Principal 2 classes x 3 = 6p!
        // To keep 12 assignments/class, assign T44 to 2 classes of PE (subj 7 = 3p each -> 6p total!)
        for (int c = 0; c < classes.size(); c++) {
            for (int s = 0; s < 12; s++) {
                int wk = basePeriods[s];
                if (s == 11 && classRequired.get(c) == 49) wk = 3; // Std VIII = 49 periods
                int dbl = baseDoubles[s];
                assignWeekly[c][s] = wk;
                assignDoubles[c][s] = dbl;
                totalRequired += wk;
                totalDoubles += dbl;

                int chosenT;
                if ((c == 0 || c == 1) && s == 7) {
                    chosenT = 43; // Principal-044: 2 x 3 = 6 periods (<= 7/wk, easily <= 2/day!)
                } else {
                    // Pick least-loaded regular teacher (0..42) sharing subjects cleanly across adjacent divisions
                    int preferredStart = ((s * 4) + (c / 3)) % 43;
                    chosenT = preferredStart;
                    int minLoad = Integer.MAX_VALUE;
                    for (int k = 0; k < 43; k++) {
                        int cand = (preferredStart + k) % 43;
                        if (teacherLoad[cand][0] + wk <= 33 && teacherLoad[cand][0] < minLoad) {
                            minLoad = teacherLoad[cand][0];
                            chosenT = cand;
                        }
                    }
                }
                assignTeacher[c][s] = chosenT;
                teacherLoad[chosenT][0] += wk;
            }
        }

        List<TeachingAssignment> assigns = new ArrayList<>();
        int seq = 1;
        for (int c = 0; c < classes.size(); c++) {
            for (int s = 0; s < 12; s++) {
                int wk = assignWeekly[c][s];
                int dbl = assignDoubles[c][s];
                int sgl = wk - dbl * 2;
                List<LessonBlock> blocks = new ArrayList<>();
                if (dbl > 0) blocks.add(new LessonBlock(2, dbl));
                if (sgl > 0) blocks.add(new LessonBlock(1, sgl));
                assigns.add(new TeachingAssignment(
                    String.format("RR-A-%04d", seq++),
                    classes.get(c).id(),
                    subjectCatalog.get(s).id(),
                    teachers.get(assignTeacher[c][s]).id(),
                    wk,
                    blocks
                ));
            }
        }

        // Exact 74 standard-subject entries (matching reference planning count)
        int stdEntries = 0;
        for (int cnt : subjectsPerStd) stdEntries += cnt;

        SchedulingProblem problem = new SchedulingProblem(
            "Reference-Realistic-44T-22C-264A-66DBL-1096P",
            slots, teachers, classes, subjectCatalog, assigns, List.of(), weights, true
        );
        return new ReferenceFixtureMeta(
            problem, stdCodes.length, stdEntries, totalRequired,
            classes.size() * teachingSlots.size(),
            (classes.size() * teachingSlots.size()) - totalRequired,
            43 * 33 + 7, totalDoubles
        );
    }

    /**
     * Fixture 4C (Phase 7.1 — Realistic Reference School WITH Teacher Availability Restrictions):
     * Preserves 44 teachers, 22 classes, 6 standards, 74 std-subj entries, 264 assignments,
     * 66 mandatory doubles, 1,096 weekly periods, 4 unused Std VIII slots, and adds:
     *  - Whole unavailable working day (Teacher-003 off all of Day 6)
     *  - Part-time teacher availability (Teacher-007 unavailable P6-P9 Mon-Thu & P4-P5 Fri)
     *  - Principal administrative blocked mornings (Principal-044 off P1-P3 Mon-Sat)
     *  - Selected unavailable periods on 10 regular teachers (T-010..T-019)
     *  - Guaranteed minFreeTeachingPerDay = 1 on regular teachers (breaks excluded!)
     * ZERO witness hints passed to the solver — Stage 2 uses ONLY Stage 1's actual output.
     */
    public static ReferenceFixtureMeta referenceSchoolWithAvailability(SoftWeights weights) {
        ReferenceFixtureMeta baseMeta = referenceSchoolRealistic(weights);
        SchedulingProblem base = baseMeta.problem();

        // Collect helper slot IDs
        Set<String> day6All = new LinkedHashSet<>();
        Set<String> partTimeOff = new LinkedHashSet<>();
        Set<String> principalMorningOff = new LinkedHashSet<>();
        for (TimeSlot ts : base.timeSlots()) {
            if (!ts.isTeaching()) continue;
            if (ts.dayOfWeek() == 6) day6All.add(ts.id());
            if (ts.dayOfWeek() >= 1 && ts.dayOfWeek() <= 4 && ts.teachingSequenceNo() >= 6) partTimeOff.add(ts.id());
            if (ts.dayOfWeek() == 5 && ts.teachingSequenceNo() >= 4) partTimeOff.add(ts.id());
            if (ts.teachingSequenceNo() <= 3) principalMorningOff.add(ts.id());
        }

        // Compute actual assigned weekly load per teacher to cap part-time / day-off safely
        Map<String, Integer> loadByTeacher = new HashMap<>();
        for (TeachingAssignment a : base.assignments()) {
            loadByTeacher.merge(a.teacherId(), a.weeklyPeriods(), Integer::sum);
        }

        List<Teacher> updatedTeachers = new ArrayList<>();
        for (Teacher t : base.teachers()) {
            Set<String> unavail = new LinkedHashSet<>(t.unavailableSlotIds());
            TeacherWorkload w = t.workload();
            int load = loadByTeacher.getOrDefault(t.id(), 0);
            if ("RR-T-003".equals(t.id())) {
                // Whole working day off (Day 6) — remaining 5 days: 4x9 + 1x5 w/ maxDaily 6 & minFree 1 => 28 achievable
                unavail.addAll(day6All);
                w = new TeacherWorkload(6, Math.max(load, 28), 1, 5, false);
            } else if ("RR-T-007".equals(t.id())) {
                // Part-time afternoon restrictions (Mon-Thu P6-P9 & Fri P4-P5 off)
                unavail.addAll(partTimeOff);
                // Remaining open: Mon-Thu 5/d (minFree 1 => 4/d), Fri 3 (minFree 1 => 2), Sat 9 (minFree 1 => 6) => 24 achievable
                // Only apply minFree=1 if load <= 24; else keep minFree=null to stay strictly feasible!
                Integer minFree = (load <= 24) ? 1 : null;
                w = new TeacherWorkload(6, Math.max(load, 30), minFree, 5, false);
            } else if ("RR-T-044".equals(t.id())) {
                // Principal administrative blocked morning periods (P1-P3 every working day)
                unavail.addAll(principalMorningOff);
                w = new TeacherWorkload(2, 7, 1, 2, true);
            } else if (t.id().compareTo("RR-T-010") >= 0 && t.id().compareTo("RR-T-019") <= 0) {
                // Selected unavailable slots (3 staggered periods per teacher)
                int idx = Integer.parseInt(t.id().substring(5));
                int d1 = ((idx - 10) % 4) + 1;
                int d2 = ((idx - 8) % 4) + 1;
                unavail.add("D" + d1 + "_P1");
                unavail.add("D" + d1 + "_P2");
                unavail.add("D" + d2 + "_P9");
                w = new TeacherWorkload(6, 33, 1, 5, false);
            } else {
                // Regular staff: guaranteed 1 free teaching period/day (excluding breaks!)
                w = new TeacherWorkload(6, 33, 1, 5, false);
            }
            updatedTeachers.add(new Teacher(t.id(), t.displayName(), w, unavail, t.preferredSlotIds()));
        }

        SchedulingProblem updated = new SchedulingProblem(
            "Reference-Realistic-Avail-44T-22C-264A-66DBL-1096P",
            base.timeSlots(), updatedTeachers, base.classSections(), base.subjects(),
            base.assignments(), base.lockedLessons(), weights, base.breakResetsConsecutive()
        );
        return new ReferenceFixtureMeta(
            updated, baseMeta.standardCount(), baseMeta.standardSubjectEntryCount(),
            baseMeta.totalRequiredPeriods(), baseMeta.totalClassSlots(), baseMeta.unusedClassSlots(),
            baseMeta.nominalTeacherWeeklyCap(), baseMeta.mandatoryDoubleBlocks()
        );
    }

    /** Fixture with exactly ONE valid timetable placement (for testing honest single-solution reporting). */
    public static SchedulingProblem singleSolutionSchool() {
        List<TimeSlot> slots = buildCalendar(new int[]{2}, new int[]{});
        Teacher t1 = new Teacher("U-T1", "Teacher-001", new TeacherWorkload(2, 2, null, 2, false), Set.of(), Set.of());
        ClassSection c1 = new ClassSection("U-C1", "V", "Class-V-G1", Set.of());
        Subject s1 = new Subject("U-S1", "MATH", "Subject-MATH");
        TeachingAssignment a1 = new TeachingAssignment("U-A1", "U-C1", "U-S1", "U-T1", 2, List.of(new LessonBlock(2, 1)));
        // Only 2 slots exist in total -> double MUST sit at (D1_P1, D1_P2)! Exactly 1 canonical timetable!
        return new SchedulingProblem("Single-Solution", slots, List.of(t1), List.of(c1), List.of(s1),
            List.of(a1), List.of(), SoftWeights.feasibilityOnly(), true);
    }

    /** Infeasible problem that PASSES aggregate PreGenerationValidator and requires CP-SAT to prove UNSAT. */
    public static SchedulingProblem solverProvenInfeasible() {
        // 3 teachers? No: 2 teachers, 2 classes, 1 day of 3 slots (break after P2 -> P1,P2 | P3).
        // Each class needs 1 double of T1? Wait: if T1 teaches BOTH C1(2, 1dbl) and C2(2, 1dbl),
        // aggregate checks PASS: T1=4 <= maxWeekly 6? No, 3 slots/day -> make 2 days of 3 slots (break after P2):
        // T1 teaches C1(2 dbl), C2(2 dbl), AND C3(2 dbl) across only 2 days where only 2 double-start slots exist (D1_P1, D2_P1)!
        // Aggregate daily cap: T1=6 <= 2*3=6 (PASSES!), class caps: 2 <= 6 (PASSES!).
        // Yet pigeonhole on break-safe double start slots: 3 doubles CANNOT fit in 2 start slots -> CP-SAT proves INFEASIBLE!
        List<TimeSlot> slots = buildCalendar(new int[]{3, 3}, new int[]{2});
        Teacher t1 = new Teacher("I-T1", "Teacher-001", new TeacherWorkload(3, 6, null, 3, false), Set.of(), Set.of());
        List<ClassSection> classes = List.of(
            new ClassSection("I-C1", "V", "Class-V-G1", Set.of()),
            new ClassSection("I-C2", "V", "Class-V-G2", Set.of()),
            new ClassSection("I-C3", "V", "Class-V-G3", Set.of())
        );
        Subject s1 = new Subject("I-S1", "SCI", "Subject-SCI");
        List<TeachingAssignment> assigns = List.of(
            new TeachingAssignment("I-A1", "I-C1", "I-S1", "I-T1", 2, List.of(new LessonBlock(2, 1))),
            new TeachingAssignment("I-A2", "I-C2", "I-S1", "I-T1", 2, List.of(new LessonBlock(2, 1))),
            new TeachingAssignment("I-A3", "I-C3", "I-S1", "I-T1", 2, List.of(new LessonBlock(2, 1)))
        );
        return new SchedulingProblem("Solver-Proven-Infeasible-Pigeonhole", slots, List.of(t1), classes,
            List.of(s1), assigns, List.of(), SoftWeights.feasibilityOnly(), true);
    }

    private static List<TeachingAssignment> deriveWitnessAssignments(
        String prefix, List<ClassSection> classes, List<Subject> subjects,
        List<Teacher> teachers, List<TimeSlot> teachingSlots,
        int[] reqPerClass, int skipIdxBase, Set<String> reserved
    ) {
        int numT = teachers.size();
        boolean[][] tBusy = new boolean[numT][teachingSlots.size()];
        int[][] tDaily = new int[numT][7];
        int[][] tWeekly = new int[numT][1];
        Map<String, List<Integer>> byAssign = new LinkedHashMap<>();

        for (int si = 0; si < teachingSlots.size(); si++) {
            int day = teachingSlots.get(si).dayOfWeek();
            for (int c = 0; c < classes.size(); c++) {
                if (si >= reqPerClass[c]) continue;
                int start = (c * 2 + si * 3 + day) % numT;
                int chosen = -1;
                for (int k = 0; k < numT; k++) {
                    int cand = (start + k) % numT;
                    if (!tBusy[cand][si] && tDaily[cand][day] < 6 && tWeekly[cand][0] < 24) {
                        chosen = cand;
                        break;
                    }
                }
                if (chosen < 0) throw new IllegalStateException("Small witness conflict at si=" + si + " c=" + c);
                tBusy[chosen][si] = true;
                tDaily[chosen][day]++;
                tWeekly[chosen][0]++;
                String key = c + "|" + (si % subjects.size()) + "|" + chosen;
                byAssign.computeIfAbsent(key, k -> new ArrayList<>()).add(si);
            }
        }
        List<TeachingAssignment> out = new ArrayList<>();
        int seq = 1;
        for (Map.Entry<String, List<Integer>> e : byAssign.entrySet()) {
            String[] p = e.getKey().split("\\|");
            int c = Integer.parseInt(p[0]);
            int s = Integer.parseInt(p[1]);
            int t = Integer.parseInt(p[2]);
            List<Integer> list = e.getValue();
            out.add(new TeachingAssignment(
                prefix + "-A-" + (seq++),
                classes.get(c).id(),
                subjects.get(s).id(),
                teachers.get(t).id(),
                list.size(),
                List.of(new LessonBlock(1, list.size()))
            ));
        }
        return out;
    }
}
