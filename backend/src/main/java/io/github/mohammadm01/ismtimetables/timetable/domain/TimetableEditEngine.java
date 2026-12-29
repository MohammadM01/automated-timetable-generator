package io.github.mohammadm01.ismtimetables.timetable.domain;

import io.github.mohammadm01.ismtimetables.scheduler.domain.CanonicalTimetableFingerprint;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduleValidationResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduleViolation;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Pure, framework-free manual timetable edit engine.
 * <p>
 * Applies atomic MOVE and SWAP operations (single or consecutive double-period blocks),
 * validates every candidate exclusively through {@link IndependentScheduleValidator},
 * translates violations into plain-English conflict details using immutable snapshot metadata,
 * and computes bounded smart move/swap suggestions ranked by resulting soft penalty
 * without invoking CP-SAT.
 */
public final class TimetableEditEngine {

    private static final String[] DAY_NAMES = {
        "", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"
    };

    private TimetableEditEngine() {
    }

    public static String lessonKey(ScheduledLesson l) {
        return l.assignmentId() + "|" + l.durationPeriods() + "|" + l.startSlotId() + "|" + (l.locked() ? "L" : "G");
    }

    public record ConflictDetail(
            String code,
            String constraintId,
            UUID teacherId,
            String teacherName,
            UUID classSectionId,
            String className,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            Integer dayOfWeek,
            String dayLabel,
            UUID slotId,
            String slotLabel,
            String message
    ) {
    }

    public record EditOutcome(
            boolean valid,
            List<ScheduledLesson> resultingLessons,
            List<ScheduledLesson> beforeLessons,
            List<ScheduledLesson> afterLessons,
            String canonicalHash,
            Long qualityScore,
            Long qualityDelta,
            ScheduleValidationResult validation,
            List<ConflictDetail> conflicts,
            String summaryMessage
    ) {
    }

    public record MoveSuggestion(
            String kind, // "MOVE" | "SWAP"
            String targetLessonKey,
            UUID targetDayId,
            int targetDayOfWeek,
            String targetDayLabel,
            UUID targetStartSlotId,
            String targetStartSlotLabel,
            List<UUID> targetOccupiedSlotIds,
            String swapPartnerSummary,
            Long resultingQualityScore,
            Long qualityDelta
    ) {
    }

    public static EditOutcome applyMove(
            SchedulingProblem problem,
            SchedulingDisplayMetadata metadata,
            List<ScheduledLesson> currentLessons,
            String sourceKey,
            UUID targetDayId,
            UUID targetStartSlotId
    ) {
        Objects.requireNonNull(problem, "problem must not be null");
        int sourceIdx = findLessonIndex(currentLessons, sourceKey);
        if (sourceIdx < 0) {
            return reject("LESSON_NOT_FOUND", "CON-H03", "The selected lesson could not be found in this timetable.");
        }
        ScheduledLesson source = currentLessons.get(sourceIdx);
        if (source.locked()) {
            return reject("LOCKED_LESSON_IMMOVABLE", "CON-H17",
                    "Locked lessons are pinned by school policy and cannot be moved or swapped.");
        }

        List<UUID> targetSlots = resolveConsecutiveSlots(problem, targetDayId, targetStartSlotId, source.durationPeriods());
        if (targetSlots == null) {
            return reject("INVALID_TARGET_SLOTS", "CON-H05",
                    buildInvalidBlockMessage(metadata, source, targetDayId, targetStartSlotId));
        }

        if (source.startSlotId().equals(targetStartSlotId) && source.dayId().equals(targetDayId)) {
            return reject("NO_CHANGE", "INTEGRITY", "Select a different day or period to move this lesson.");
        }

        ScheduledLesson moved = new ScheduledLesson(
                source.assignmentId(), source.classSectionId(), source.subjectId(), source.teacherId(),
                targetDayId, targetStartSlotId, source.durationPeriods(), targetSlots, false
        );

        List<ScheduledLesson> proposed = new ArrayList<>(currentLessons);
        proposed.set(sourceIdx, moved);
        return evaluate(problem, metadata, currentLessons, proposed, List.of(source), List.of(moved),
                buildMoveSummary(metadata, source, targetDayId, targetStartSlotId));
    }

    public static EditOutcome applySwap(
            SchedulingProblem problem,
            SchedulingDisplayMetadata metadata,
            List<ScheduledLesson> currentLessons,
            String keyA,
            String keyB
    ) {
        Objects.requireNonNull(problem, "problem must not be null");
        if (keyA.equals(keyB)) {
            return reject("INVALID_SWAP", "INTEGRITY", "Cannot swap a lesson with itself.");
        }
        int idxA = findLessonIndex(currentLessons, keyA);
        int idxB = findLessonIndex(currentLessons, keyB);
        if (idxA < 0 || idxB < 0) {
            return reject("LESSON_NOT_FOUND", "CON-H03", "One or both selected lessons could not be found.");
        }
        ScheduledLesson a = currentLessons.get(idxA);
        ScheduledLesson b = currentLessons.get(idxB);
        if (a.locked() || b.locked()) {
            return reject("LOCKED_LESSON_IMMOVABLE", "CON-H17",
                    "Locked lessons are pinned by school policy and cannot be swapped.");
        }
        if (a.durationPeriods() != b.durationPeriods()) {
            return reject("DURATION_MISMATCH", "CON-H04",
                    "Only lessons of the same duration (single with single, double with double) can be swapped directly.");
        }

        ScheduledLesson newA = new ScheduledLesson(
                a.assignmentId(), a.classSectionId(), a.subjectId(), a.teacherId(),
                b.dayId(), b.startSlotId(), a.durationPeriods(), b.occupiedSlotIds(), false
        );
        ScheduledLesson newB = new ScheduledLesson(
                b.assignmentId(), b.classSectionId(), b.subjectId(), b.teacherId(),
                a.dayId(), a.startSlotId(), b.durationPeriods(), a.occupiedSlotIds(), false
        );

        List<ScheduledLesson> proposed = new ArrayList<>(currentLessons);
        proposed.set(idxA, newA);
        proposed.set(idxB, newB);
        return evaluate(problem, metadata, currentLessons, proposed, List.of(a, b), List.of(newA, newB),
                buildSwapSummary(metadata, a, b));
    }

    public static EditOutcome evaluateFull(
            SchedulingProblem problem,
            SchedulingDisplayMetadata metadata,
            List<ScheduledLesson> baselineLessons,
            List<ScheduledLesson> proposedLessons,
            List<ScheduledLesson> beforeDelta,
            List<ScheduledLesson> afterDelta,
            String summaryMessage
    ) {
        return evaluate(problem, metadata, baselineLessons, proposedLessons, beforeDelta, afterDelta, summaryMessage);
    }

    /**
     * Bounded smart move & swap suggestion finder.
     * Pre-filters candidate slots & same-duration lessons by hard clash/availability in O(1),
     * then validates up to {@code maxCandidates} candidates through IndependentScheduleValidator
     * and ranks the valid ones by lowest resulting soft penalty.
     */
    public static List<MoveSuggestion> suggestMovesAndSwaps(
            SchedulingProblem problem,
            SchedulingDisplayMetadata metadata,
            List<ScheduledLesson> currentLessons,
            String sourceKey,
            int maxResults
    ) {
        int idx = findLessonIndex(currentLessons, sourceKey);
        if (idx < 0) return List.of();
        ScheduledLesson source = currentLessons.get(idx);
        if (source.locked()) return List.of();

        ScheduleValidationResult baseVal = IndependentScheduleValidator.validate(problem, currentLessons);
        Long baseScore = baseVal.qualityScore();

        Set<String> classOccupied = new HashSet<>();
        Set<String> teacherOccupied = new HashSet<>();
        for (int i = 0; i < currentLessons.size(); i++) {
            if (i == idx) continue;
            ScheduledLesson l = currentLessons.get(i);
            for (UUID sid : l.occupiedSlotIds()) {
                classOccupied.add(l.classSectionId() + ":" + sid);
                teacherOccupied.add(l.teacherId() + ":" + sid);
            }
        }

        List<MoveSuggestion> suggestions = new ArrayList<>();
        int checked = 0;
        final int maxChecks = 120;

        // 1. Candidate empty MOVES (same class & teacher free across all target slots)
        for (TimeSlotSpec slot : problem.teachingSlots()) {
            if (checked >= maxChecks) break;
            if (slot.slotId().equals(source.startSlotId())) continue;
            List<UUID> targetSlots = resolveConsecutiveSlots(problem, slot.dayId(), slot.slotId(), source.durationPeriods());
            if (targetSlots == null) continue;
            boolean clash = false;
            for (UUID sid : targetSlots) {
                if (classOccupied.contains(source.classSectionId() + ":" + sid)
                        || teacherOccupied.contains(source.teacherId() + ":" + sid)) {
                    clash = true;
                    break;
                }
            }
            if (clash) continue;
            checked++;
            EditOutcome out = applyMove(problem, metadata, currentLessons, sourceKey, slot.dayId(), slot.slotId());
            if (out.valid()) {
                suggestions.add(new MoveSuggestion(
                        "MOVE", null, slot.dayId(), slot.dayOfWeek(), dayLabel(slot.dayOfWeek()),
                        slot.slotId(), slotLabel(metadata, slot.slotId(), slot.teachingSequenceNo()),
                        targetSlots, null, out.qualityScore(),
                        baseScore != null && out.qualityScore() != null ? out.qualityScore() - baseScore : null
                ));
            }
        }

        // 2. Candidate same-class OR same-teacher same-duration SWAPS
        for (ScheduledLesson other : currentLessons) {
            if (checked >= maxChecks) break;
            if (other.locked() || other.durationPeriods() != source.durationPeriods()) continue;
            String otherKey = lessonKey(other);
            if (otherKey.equals(sourceKey)) continue;
            if (!other.classSectionId().equals(source.classSectionId())
                    && !other.teacherId().equals(source.teacherId())) {
                continue;
            }
            checked++;
            EditOutcome out = applySwap(problem, metadata, currentLessons, sourceKey, otherKey);
            if (out.valid()) {
                TimeSlotSpec tSlot = findSlot(problem, other.startSlotId());
                int dow = tSlot != null ? tSlot.dayOfWeek() : 0;
                suggestions.add(new MoveSuggestion(
                        "SWAP", otherKey, other.dayId(), dow, dayLabel(dow),
                        other.startSlotId(),
                        slotLabel(metadata, other.startSlotId(), tSlot != null ? tSlot.teachingSequenceNo() : 0),
                        other.occupiedSlotIds(),
                        describeLesson(metadata, other),
                        out.qualityScore(),
                        baseScore != null && out.qualityScore() != null ? out.qualityScore() - baseScore : null
                ));
            }
        }

        suggestions.sort(Comparator
                .comparing(MoveSuggestion::resultingQualityScore, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(MoveSuggestion::targetDayOfWeek)
                .thenComparing(MoveSuggestion::kind));
        return suggestions.size() > maxResults ? suggestions.subList(0, maxResults) : suggestions;
    }

    public static List<UUID> resolveConsecutiveSlots(
            SchedulingProblem problem,
            UUID dayId,
            UUID startSlotId,
            int duration
    ) {
        TimeSlotSpec first = null;
        Map<Integer, TimeSlotSpec> bySeqOnDay = new HashMap<>();
        for (TimeSlotSpec s : problem.teachingSlots()) {
            if (!s.dayId().equals(dayId)) continue;
            bySeqOnDay.put(s.sequenceNo(), s);
            if (s.slotId().equals(startSlotId)) first = s;
        }
        if (first == null) return null;
        if (duration == 1) return List.of(first.slotId());
        if (duration == 2) {
            if (!first.adjacentToNextTeachingSlot()) return null;
            TimeSlotSpec second = bySeqOnDay.get(first.sequenceNo() + 1);
            if (second == null || second.breakGroupNo() != first.breakGroupNo()) return null;
            return List.of(first.slotId(), second.slotId());
        }
        return null;
    }

    private static EditOutcome evaluate(
            SchedulingProblem problem,
            SchedulingDisplayMetadata metadata,
            List<ScheduledLesson> baseline,
            List<ScheduledLesson> proposed,
            List<ScheduledLesson> beforeDelta,
            List<ScheduledLesson> afterDelta,
            String summaryMessage
    ) {
        ScheduleValidationResult baseVal = IndependentScheduleValidator.validate(problem, baseline);
        ScheduleValidationResult nextVal = IndependentScheduleValidator.validate(problem, proposed);
        Long delta = baseVal.qualityScore() != null && nextVal.qualityScore() != null
                ? nextVal.qualityScore() - baseVal.qualityScore()
                : null;
        if (!nextVal.valid()) {
            List<ConflictDetail> conflicts = humanizeViolations(nextVal.violations(), metadata, problem, proposed);
            return new EditOutcome(
                    false, List.of(), beforeDelta, afterDelta, null,
                    nextVal.qualityScore(), delta, nextVal, conflicts,
                    conflicts.isEmpty() ? "Edit violates scheduling rules." : conflicts.get(0).message()
            );
        }
        String hash = CanonicalTimetableFingerprint.of(proposed).sha256Hex();
        return new EditOutcome(
                true, proposed, beforeDelta, afterDelta, hash,
                nextVal.qualityScore(), delta, nextVal, List.of(), summaryMessage
        );
    }

    public static List<ConflictDetail> humanizeViolations(
            List<ScheduleViolation> violations,
            SchedulingDisplayMetadata metadata,
            SchedulingProblem problem,
            List<ScheduledLesson> proposedLessons
    ) {
        Map<UUID, SchedulingDisplayMetadata.TeacherMetadata> teachers = metadata == null ? Map.of()
                : metadata.teachers().stream().collect(HashMap::new, (m, t) -> m.put(t.teacherId(), t), Map::putAll);
        Map<UUID, SchedulingDisplayMetadata.ClassMetadata> classes = metadata == null ? Map.of()
                : metadata.classes().stream().collect(HashMap::new, (m, c) -> m.put(c.classSectionId(), c), Map::putAll);
        Map<UUID, SchedulingDisplayMetadata.SubjectMetadata> subjects = metadata == null ? Map.of()
                : metadata.subjects().stream().collect(HashMap::new, (m, s) -> m.put(s.subjectId(), s), Map::putAll);

        List<ConflictDetail> out = new ArrayList<>();
        for (ScheduleViolation v : violations) {
            if (!v.isHardError()) continue;
            var t = v.teacherId() != null ? teachers.get(v.teacherId()) : null;
            var c = v.classSectionId() != null ? classes.get(v.classSectionId()) : null;
            var s = v.subjectId() != null ? subjects.get(v.subjectId()) : null;
            String dLabel = v.dayOfWeek() != null ? dayLabel(v.dayOfWeek()) : "";
            String sLabel = v.slotId() != null ? slotLabel(metadata, v.slotId(), v.sequenceNo() != null ? v.sequenceNo() : 0) : "";

            String friendly = v.message();
            if ("TEACHER_COLLISION".equals(v.code()) && t != null && v.slotId() != null) {
                List<String> clashingClasses = new ArrayList<>();
                for (ScheduledLesson l : proposedLessons) {
                    if (l.teacherId().equals(v.teacherId()) && l.occupiedSlotIds().contains(v.slotId())) {
                        var lc = classes.get(l.classSectionId());
                        clashingClasses.add(lc != null ? lc.displayName() : "another class");
                    }
                }
                friendly = t.displayName() + " cannot be scheduled on " + dLabel + " " + sLabel
                        + " because they are already assigned to " + String.join(" and ", clashingClasses) + ".";
            } else if ("CLASS_COLLISION".equals(v.code()) && c != null && v.slotId() != null) {
                friendly = c.displayName() + " already has another subject scheduled on " + dLabel + " " + sLabel + ".";
            }
            out.add(new ConflictDetail(
                    v.code(), v.constraintId(),
                    v.teacherId(), t != null ? t.displayName() : null,
                    v.classSectionId(), c != null ? c.displayName() : null,
                    v.subjectId(), s != null ? s.code() : null, s != null ? s.name() : null,
                    v.dayOfWeek(), dLabel.isEmpty() ? null : dLabel,
                    v.slotId(), sLabel.isEmpty() ? null : sLabel,
                    friendly
            ));
        }
        return out;
    }

    private static EditOutcome reject(String code, String constraintId, String msg) {
        return new EditOutcome(
                false, List.of(), List.of(), List.of(), null, null, null, null,
                List.of(new ConflictDetail(code, constraintId, null, null, null, null, null, null, null, null, null, null, null, msg)),
                msg
        );
    }

    private static int findLessonIndex(List<ScheduledLesson> lessons, String key) {
        for (int i = 0; i < lessons.size(); i++) {
            if (lessonKey(lessons.get(i)).equals(key)) return i;
        }
        return -1;
    }

    private static TimeSlotSpec findSlot(SchedulingProblem problem, UUID slotId) {
        for (TimeSlotSpec s : problem.teachingSlots()) {
            if (s.slotId().equals(slotId)) return s;
        }
        return null;
    }

    private static String dayLabel(int dow) {
        return (dow >= 1 && dow <= 7) ? DAY_NAMES[dow] : "Day " + dow;
    }

    private static String slotLabel(SchedulingDisplayMetadata metadata, UUID slotId, int fallbackSeq) {
        if (metadata != null) {
            for (var d : metadata.days()) {
                for (var s : d.slots()) {
                    if (s.slotId().equals(slotId)) return s.label();
                }
            }
        }
        return "P" + fallbackSeq;
    }

    private static String describeLesson(SchedulingDisplayMetadata metadata, ScheduledLesson l) {
        if (metadata == null) return "Lesson";
        String subj = metadata.subjects().stream().filter(s -> s.subjectId().equals(l.subjectId()))
                .map(SchedulingDisplayMetadata.SubjectMetadata::name).findFirst().orElse("Subject");
        String cls = metadata.classes().stream().filter(c -> c.classSectionId().equals(l.classSectionId()))
                .map(SchedulingDisplayMetadata.ClassMetadata::displayName).findFirst().orElse("Class");
        return subj + " (" + cls + ")";
    }

    private static String buildMoveSummary(
            SchedulingDisplayMetadata metadata, ScheduledLesson source, UUID targetDayId, UUID targetSlotId
    ) {
        int dow = 0;
        if (metadata != null) {
            for (var d : metadata.days()) {
                if (d.dayId().equals(targetDayId)) { dow = d.dayOfWeek(); break; }
            }
        }
        return "Moved " + describeLesson(metadata, source) + " to " + dayLabel(dow) + " "
                + slotLabel(metadata, targetSlotId, 0);
    }

    private static String buildSwapSummary(SchedulingDisplayMetadata metadata, ScheduledLesson a, ScheduledLesson b) {
        return "Swapped " + describeLesson(metadata, a) + " with " + describeLesson(metadata, b);
    }

    private static String buildInvalidBlockMessage(
            SchedulingDisplayMetadata metadata, ScheduledLesson source, UUID dayId, UUID slotId
    ) {
        if (source.durationPeriods() == 2) {
            return describeLesson(metadata, source)
                    + " is a mandatory double block and cannot start at " + slotLabel(metadata, slotId, 0)
                    + " because it would cross a break or end of day.";
        }
        return "The selected target period is not a valid teaching slot.";
    }

    /**
     * Reassigns the room of an existing lesson (preserving exact time slots and double-block continuity).
     * Rejects locked lesson room changes and any violation detected by {@link IndependentScheduleValidator}.
     */
    public static EditOutcome applyRoomChange(
            SchedulingProblem problem,
            SchedulingDisplayMetadata metadata,
            List<ScheduledLesson> currentLessons,
            String targetLessonKey,
            UUID targetRoomId
    ) {
        Objects.requireNonNull(problem, "problem must not be null");
        Objects.requireNonNull(currentLessons, "currentLessons must not be null");
        int idx = -1;
        for (int i = 0; i < currentLessons.size(); i++) {
            if (lessonKey(currentLessons.get(i)).equals(targetLessonKey)) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            return new EditOutcome(false, currentLessons, List.of(), List.of(),
                    CanonicalTimetableFingerprint.of(currentLessons).sha256Hex(),
                    null, null, null,
                    List.of(new ConflictDetail("LESSON_NOT_FOUND", "INTEGRITY", null, null, null, null,
                            null, null, null, null, null, null, null, "Selected lesson was not found.")),
                    "Selected lesson was not found.");
        }
        ScheduledLesson source = currentLessons.get(idx);
        if (source.locked()) {
            return new EditOutcome(false, currentLessons, List.of(source), List.of(source),
                    CanonicalTimetableFingerprint.of(currentLessons).sha256Hex(),
                    null, null, null,
                    List.of(new ConflictDetail("LOCKED_LESSON", "CON-H17", source.teacherId(), null,
                            source.classSectionId(), null, source.subjectId(), null, null, null, null,
                            source.startSlotId(), null, "Locked lesson room cannot be changed directly.")),
                    "Locked lesson room cannot be changed directly.");
        }
        ScheduledLesson updated = new ScheduledLesson(
                source.assignmentId(), source.classSectionId(), source.subjectId(),
                source.teacherId(), source.dayId(), source.startSlotId(),
                source.durationPeriods(), source.occupiedSlotIds(), source.locked(), targetRoomId
        );
        List<ScheduledLesson> candidate = new ArrayList<>(currentLessons);
        candidate.set(idx, updated);
        ScheduleValidationResult beforeVal = IndependentScheduleValidator.validate(problem, currentLessons);
        ScheduleValidationResult afterVal = IndependentScheduleValidator.validate(problem, candidate);
        String hash = CanonicalTimetableFingerprint.of(candidate).sha256Hex();
        Long qBefore = beforeVal.qualityScore();
        Long qAfter = afterVal.qualityScore();
        Long delta = (qBefore != null && qAfter != null) ? (qAfter - qBefore) : null;
        if (!afterVal.valid()) {
            List<ConflictDetail> conflicts = afterVal.violations().stream()
                    .filter(ScheduleViolation::isHardError)
                    .map(v -> new ConflictDetail(
                            v.code(), v.constraintId(), v.teacherId(), null,
                            v.classSectionId(), null, v.subjectId(), null, null,
                            v.dayOfWeek(), dayLabel(v.dayOfWeek() != null ? v.dayOfWeek() : 0),
                            v.slotId(), slotLabel(metadata, v.slotId(), v.sequenceNo() != null ? v.sequenceNo() : 0),
                            v.message()))
                    .toList();
            return new EditOutcome(false, currentLessons, List.of(source), List.of(updated),
                    hash, qAfter, delta, afterVal, conflicts,
                    conflicts.isEmpty() ? "Room change violates scheduling constraints." : conflicts.get(0).message());
        }
        String roomLabel = problem.rooms().stream()
                .filter(r -> r.roomId().equals(targetRoomId))
                .map(SchedulingProblem.RoomSpec::roomCode)
                .findFirst().orElse(targetRoomId == null ? "Room-free" : targetRoomId.toString().substring(0, 6));
        return new EditOutcome(true, List.copyOf(candidate), List.of(source), List.of(updated),
                hash, qAfter, delta, afterVal, List.of(),
                "Changed room for " + describeLesson(metadata, source) + " to " + roomLabel);
    }
}
