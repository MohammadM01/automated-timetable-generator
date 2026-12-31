package io.github.mohammadm01.ismtimetables.timetable.application;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.generation.application.GenerationSnapshotReadPort;
import io.github.mohammadm01.ismtimetables.generation.application.GenerationSnapshotReadPort.AlternativeSnapshotSeed;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CanonicalTimetableFingerprint;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduleValidationResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftPenaltyItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.CreateDraftRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.DuplicateVersionRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.EditMoveRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.EditResponse;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.EditRoomRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.EditSwapRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.PublishRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.RenameVersionRequest;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.SuggestionsResponse;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.TimetableDetailResponse;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.TimetableRevisionListResponse;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.TimetableRevisionResponse;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.TimetableVersionListResponse;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.TimetableVersionStatus;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.TimetableVersionSummaryResponse;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.VersionCompareResponse;
import io.github.mohammadm01.ismtimetables.timetable.domain.TimetableEditEngine;
import io.github.mohammadm01.ismtimetables.timetable.domain.TimetableEditEngine.EditOutcome;
import io.github.mohammadm01.ismtimetables.timetable.infrastructure.TimetableStore;
import io.github.mohammadm01.ismtimetables.timetable.infrastructure.TimetableStore.RevisionRecord;
import io.github.mohammadm01.ismtimetables.timetable.infrastructure.TimetableStore.VersionFullRecord;
import io.github.mohammadm01.ismtimetables.timetable.infrastructure.TimetableStore.VersionRecord;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Orchestrates the complete Phase F6 timetable lifecycle:
 * Generated Alternative -> Editable Draft -> Validated Revision -> Published Timetable -> Superseded Version.
 * <p>
 * Every mutation enforces tenant ownership, optimistic ETag ({@code If-Match}), and full
 * backend re-validation through {@link IndependentScheduleValidator}.
 */
@Service
public class TimetableService {

    private final TimetableStore store;
    private final GenerationSnapshotReadPort snapshotPort;
    private final AuditService auditService;
    private final ObjectMapper mapper;
    private final Clock clock;

    public TimetableService(
            TimetableStore store,
            GenerationSnapshotReadPort snapshotPort,
            AuditService auditService,
            ObjectMapper mapper,
            Clock clock
    ) {
        this.store = store;
        this.snapshotPort = snapshotPort;
        this.auditService = auditService;
        this.mapper = mapper;
        this.clock = clock;
    }

    public record VersionedPayload<T>(T body, String etag) {
    }

    @Transactional
    public VersionedPayload<TimetableDetailResponse> createDraftFromAlternative(
            AuthorizedSchool auth,
            CreateDraftRequest req
    ) {
        AlternativeSnapshotSeed seed = snapshotPort
                .loadAlternativeSeedForSchool(auth.schoolId(), req.jobId(), req.alternativeId())
                .orElseThrow(() -> notFound("Generated timetable alternative was not found."));

        // Re-validate independently before accepting into a draft!
        SchedulingProblem problem = mapper.readValue(seed.inputSnapshotJson(), SchedulingProblem.class);
        ScheduleValidationResult validation = IndependentScheduleValidator.validate(problem, seed.lessons());
        if (!validation.valid()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_TIMETABLE",
                    "This generated alternative failed independent validation and cannot become a draft.");
        }

        UUID versionId = UUID.randomUUID();
        int versionNo = store.nextVersionNumberForYear(auth.schoolId(), seed.academicYearId());
        String actorName = snapshotPort.findUserFullName(auth.userId());
        Instant now = Instant.now(clock);
        int totalPeriods = seed.lessons().stream().mapToInt(ScheduledLesson::durationPeriods).sum();

        List<SoftPenaltyItem> breakdown = validation.penaltyEvaluation() != null
                ? validation.penaltyEvaluation().breakdown()
                : List.of();
        String breakdownJson = mapper.writeValueAsString(breakdown);
        String placementsJson = mapper.writeValueAsString(seed.lessons());
        String hash = CanonicalTimetableFingerprint.of(seed.lessons()).sha256Hex();

        store.insertVersion(
                versionId, auth.schoolId(), seed.academicYearId(), versionNo,
                req.name().trim(), TimetableVersionStatus.DRAFT,
                seed.jobId(), seed.alternativeId(), seed.alternativeCode(), null,
                seed.snapshotConfigRevision(), seed.snapshotCalendarRevision(),
                seed.inputSnapshotJson(), seed.displayMetadataJson(), placementsJson,
                hash, validation.qualityScore(), breakdownJson,
                seed.lessons().size(), totalPeriods, 0,
                auth.userId(), actorName, null, null, null, null, now
        );
        store.insertRevision(
                UUID.randomUUID(), auth.schoolId(), versionId, 0, "INITIAL", null,
                "Created draft from " + seed.alternativeCode(),
                "[]", "[]", hash, validation.qualityScore(), 0L,
                auth.userId(), actorName, now
        );
        auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(), "TIMETABLE_DRAFT_CREATED",
                "TIMETABLE_VERSION", versionId, AuditOutcome.SUCCESS,
                Map.of("sourceJobId", seed.jobId().toString(),
                        "sourceAlternativeCode", seed.alternativeCode(),
                        "versionNumber", versionNo)
        ));

        VersionFullRecord saved = store.findFullForSchool(auth.schoolId(), versionId, false).orElseThrow();
        return toVersionedDetail(saved, snapshotPort.currentConfigRevision(auth.schoolId()));
    }

    @Transactional
    public VersionedPayload<TimetableDetailResponse> duplicateOrRestoreAsDraft(
            AuthorizedSchool auth,
            UUID sourceVersionId,
            DuplicateVersionRequest req,
            boolean isRestore
    ) {
        VersionFullRecord source = store.findFullForSchool(auth.schoolId(), sourceVersionId, false)
                .orElseThrow(() -> notFound("Source timetable version was not found."));
        VersionRecord sh = source.header();
        UUID newId = UUID.randomUUID();
        int versionNo = store.nextVersionNumberForYear(auth.schoolId(), sh.academicYearId());
        String actorName = snapshotPort.findUserFullName(auth.userId());
        Instant now = Instant.now(clock);

        String placementsJson = mapper.writeValueAsString(source.lessons());
        String breakdownJson = mapper.writeValueAsString(sh.qualityBreakdown());

        store.insertVersion(
                newId, auth.schoolId(), sh.academicYearId(), versionNo,
                req.name().trim(), TimetableVersionStatus.DRAFT,
                sh.sourceJobId(), sh.sourceAlternativeId(), sh.sourceAlternativeCode(), sh.id(),
                sh.snapshotConfigRevision(), sh.snapshotCalendarRevision(),
                source.inputSnapshotJson(), source.displayMetadataJson(), placementsJson,
                sh.canonicalHash(), sh.qualityScore(), breakdownJson,
                sh.totalLessons(), sh.totalPeriods(), 0,
                auth.userId(), actorName, null, null, null, null, now
        );
        store.insertRevision(
                UUID.randomUUID(), auth.schoolId(), newId, 0, isRestore ? "RESTORE" : "DUPLICATE", null,
                (isRestore ? "Restored" : "Duplicated") + " from v" + sh.versionNumber() + " (" + sh.name() + ")",
                "[]", "[]", sh.canonicalHash(), sh.qualityScore(), 0L,
                auth.userId(), actorName, now
        );
        auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(),
                isRestore ? "TIMETABLE_RESTORED_TO_DRAFT" : "TIMETABLE_DUPLICATED",
                "TIMETABLE_VERSION", newId, AuditOutcome.SUCCESS,
                Map.of("sourceVersionId", sh.id().toString(), "versionNumber", versionNo)
        ));

        VersionFullRecord saved = store.findFullForSchool(auth.schoolId(), newId, false).orElseThrow();
        return toVersionedDetail(saved, snapshotPort.currentConfigRevision(auth.schoolId()));
    }

    public TimetableVersionListResponse listVersions(
            AuthorizedSchool auth,
            UUID academicYearId,
            TimetableVersionStatus status
    ) {
        long currentRev = snapshotPort.currentConfigRevision(auth.schoolId());
        List<TimetableVersionSummaryResponse> items = store.listForSchool(auth.schoolId(), academicYearId, status)
                .stream()
                .map(v -> toSummary(v, currentRev))
                .toList();
        return new TimetableVersionListResponse(items);
    }

    public VersionedPayload<TimetableDetailResponse> getVersion(AuthorizedSchool auth, UUID versionId) {
        VersionFullRecord rec = store.findFullForSchool(auth.schoolId(), versionId, false)
                .orElseThrow(() -> notFound("Timetable version was not found."));
        return toVersionedDetail(rec, snapshotPort.currentConfigRevision(auth.schoolId()));
    }

    public VersionedPayload<TimetableDetailResponse> getPublishedForYear(AuthorizedSchool auth, UUID academicYearId) {
        VersionFullRecord rec = store.findCurrentPublishedForSchoolYear(auth.schoolId(), academicYearId)
                .orElseThrow(() -> notFound("No published timetable exists for this academic year yet."));
        return toVersionedDetail(rec, snapshotPort.currentConfigRevision(auth.schoolId()));
    }

    public SchedulingDisplayMetadata getDisplayMetadata(AuthorizedSchool auth, UUID versionId) {
        if (store.findHeaderForSchool(auth.schoolId(), versionId).isEmpty()) {
            throw notFound("Timetable version was not found.");
        }
        String metaJson = store.findDisplayMetadataJsonForSchool(auth.schoolId(), versionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DISPLAY_METADATA_UNAVAILABLE",
                        "Historical display metadata is not available for this legacy timetable."));
        return mapper.readValue(metaJson, SchedulingDisplayMetadata.class);
    }

    public TimetableRevisionListResponse listRevisions(AuthorizedSchool auth, UUID versionId) {
        VersionRecord header = store.findHeaderForSchool(auth.schoolId(), versionId)
                .orElseThrow(() -> notFound("Timetable version was not found."));
        List<TimetableRevisionResponse> items = store.listRevisionsForSchool(auth.schoolId(), versionId)
                .stream()
                .map(TimetableService::toRevisionResponse)
                .toList();
        return new TimetableRevisionListResponse(header.id(), header.currentRevisionNo(), header.maxRevisionNo(), items);
    }

    public SuggestionsResponse getSuggestions(AuthorizedSchool auth, UUID versionId, String lessonKey, int limit) {
        VersionFullRecord rec = store.findFullForSchool(auth.schoolId(), versionId, false)
                .orElseThrow(() -> notFound("Timetable version was not found."));
        if (rec.header().status() != TimetableVersionStatus.DRAFT) {
            return new SuggestionsResponse(lessonKey, List.of());
        }
        SchedulingProblem problem = mapper.readValue(rec.inputSnapshotJson(), SchedulingProblem.class);
        SchedulingDisplayMetadata meta = readMetaOrNull(rec.displayMetadataJson());
        int safeLimit = Math.max(1, Math.min(30, limit));
        return new SuggestionsResponse(
                lessonKey,
                TimetableEditEngine.suggestMovesAndSwaps(problem, meta, rec.lessons(), lessonKey, safeLimit)
        );
    }

    @Transactional
    public VersionedPayload<TimetableDetailResponse> renameDraft(
            AuthorizedSchool auth,
            UUID versionId,
            String ifMatch,
            RenameVersionRequest req
    ) {
        long expected = parseIfMatch(ifMatch);
        VersionRecord existing = store.findHeaderForSchool(auth.schoolId(), versionId)
                .orElseThrow(() -> notFound("Timetable version was not found."));
        ensureDraft(existing);
        if (!store.renameDraft(auth.schoolId(), versionId, expected, req.name().trim(), Instant.now(clock))) {
            throw preconditionFailed();
        }
        VersionFullRecord updated = store.findFullForSchool(auth.schoolId(), versionId, false).orElseThrow();
        return toVersionedDetail(updated, snapshotPort.currentConfigRevision(auth.schoolId()));
    }

    @Transactional
    public VersionedPayload<EditResponse> applyMove(
            AuthorizedSchool auth,
            UUID versionId,
            String ifMatch,
            EditMoveRequest req
    ) {
        long expected = parseIfMatch(ifMatch);
        VersionFullRecord rec = store.findFullForSchool(auth.schoolId(), versionId, true)
                .orElseThrow(() -> notFound("Timetable version was not found."));
        ensureDraft(rec.header());
        String idemKey = normalizeKey(req.idempotencyKey());
        if (idemKey != null) {
            Optional<RevisionRecord> prior = store.findRevisionByIdempotency(auth.schoolId(), versionId, idemKey);
            if (prior.isPresent()) {
                return buildAlreadyAppliedResponse(rec, prior.get(), auth.schoolId());
            }
        }
        checkLock(rec.header(), expected);
        SchedulingProblem problem = mapper.readValue(rec.inputSnapshotJson(), SchedulingProblem.class);
        SchedulingDisplayMetadata meta = readMetaOrNull(rec.displayMetadataJson());
        EditOutcome outcome = TimetableEditEngine.applyMove(
                problem, meta, rec.lessons(), req.lessonKey(), req.targetDayId(), req.targetStartSlotId());
        return commitEditOutcome(auth, rec, "MOVE", idemKey, outcome);
    }

    @Transactional
    public VersionedPayload<EditResponse> applySwap(
            AuthorizedSchool auth,
            UUID versionId,
            String ifMatch,
            EditSwapRequest req
    ) {
        long expected = parseIfMatch(ifMatch);
        VersionFullRecord rec = store.findFullForSchool(auth.schoolId(), versionId, true)
                .orElseThrow(() -> notFound("Timetable version was not found."));
        ensureDraft(rec.header());
        String idemKey = normalizeKey(req.idempotencyKey());
        if (idemKey != null) {
            Optional<RevisionRecord> prior = store.findRevisionByIdempotency(auth.schoolId(), versionId, idemKey);
            if (prior.isPresent()) {
                return buildAlreadyAppliedResponse(rec, prior.get(), auth.schoolId());
            }
        }
        checkLock(rec.header(), expected);
        SchedulingProblem problem = mapper.readValue(rec.inputSnapshotJson(), SchedulingProblem.class);
        SchedulingDisplayMetadata meta = readMetaOrNull(rec.displayMetadataJson());
        EditOutcome outcome = TimetableEditEngine.applySwap(
                problem, meta, rec.lessons(), req.lessonKeyA(), req.lessonKeyB());
        return commitEditOutcome(auth, rec, "SWAP", idemKey, outcome);
    }

    @Transactional
    public VersionedPayload<EditResponse> applyRoomChange(
            AuthorizedSchool auth,
            UUID versionId,
            String ifMatch,
            EditRoomRequest req
    ) {
        long expected = parseIfMatch(ifMatch);
        VersionFullRecord rec = store.findFullForSchool(auth.schoolId(), versionId, true)
                .orElseThrow(() -> notFound("Timetable version was not found."));
        ensureDraft(rec.header());
        String idemKey = normalizeKey(req.idempotencyKey());
        if (idemKey != null) {
            Optional<RevisionRecord> prior = store.findRevisionByIdempotency(auth.schoolId(), versionId, idemKey);
            if (prior.isPresent()) {
                return buildAlreadyAppliedResponse(rec, prior.get(), auth.schoolId());
            }
        }
        checkLock(rec.header(), expected);
        SchedulingProblem problem = mapper.readValue(rec.inputSnapshotJson(), SchedulingProblem.class);
        SchedulingDisplayMetadata meta = readMetaOrNull(rec.displayMetadataJson());
        EditOutcome outcome = TimetableEditEngine.applyRoomChange(
                problem, meta, rec.lessons(), req.lessonKey(), req.targetRoomId());
        // Recorded under 'MOVE' action_type to preserve V12 ck_tr_action constraint without an extra migration
        return commitEditOutcome(auth, rec, "MOVE", idemKey, outcome);
    }

    @Transactional
    public VersionedPayload<TimetableDetailResponse> undo(AuthorizedSchool auth, UUID versionId, String ifMatch) {
        long expected = parseIfMatch(ifMatch);
        VersionFullRecord rec = store.findFullForSchool(auth.schoolId(), versionId, true)
                .orElseThrow(() -> notFound("Timetable version was not found."));
        VersionRecord h = rec.header();
        ensureDraft(h);
        checkLock(h, expected);
        if (h.currentRevisionNo() <= 0) {
            throw new ApiException(HttpStatus.CONFLICT, "NOTHING_TO_UNDO", "There are no edits left to undo.");
        }

        RevisionRecord rev = store.findActiveRevision(auth.schoolId(), versionId, h.currentRevisionNo())
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "REVISION_MISSING", "Undo history entry missing."));
        List<ScheduledLesson> reverted = replaceLessons(rec.lessons(), rev.afterLessons(), rev.beforeLessons());
        SchedulingProblem problem = mapper.readValue(rec.inputSnapshotJson(), SchedulingProblem.class);
        ScheduleValidationResult val = IndependentScheduleValidator.validate(problem, reverted);
        if (!val.valid()) {
            throw new ApiException(HttpStatus.CONFLICT, "UNDO_VALIDATION_FAILED",
                    "Undo could not restore a valid timetable state.");
        }

        int newCur = h.currentRevisionNo() - 1;
        int totalPeriods = reverted.stream().mapToInt(ScheduledLesson::durationPeriods).sum();
        List<SoftPenaltyItem> breakdown = val.penaltyEvaluation() != null ? val.penaltyEvaluation().breakdown() : List.of();
        String hash = CanonicalTimetableFingerprint.of(reverted).sha256Hex();
        boolean ok = store.updateDraftState(
                auth.schoolId(), versionId, h.versionLock(),
                mapper.writeValueAsString(reverted), hash, val.qualityScore(),
                mapper.writeValueAsString(breakdown),
                reverted.size(), totalPeriods, newCur, h.maxRevisionNo(),
                Math.max(0, h.manualEditCount() - 1), Instant.now(clock)
        );
        if (!ok) throw preconditionFailed();

        auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(), "TIMETABLE_EDIT_UNDONE",
                "TIMETABLE_VERSION", versionId, AuditOutcome.SUCCESS,
                Map.of("fromRevision", h.currentRevisionNo(), "toRevision", newCur)
        ));
        return toVersionedDetail(store.findFullForSchool(auth.schoolId(), versionId, false).orElseThrow(),
                snapshotPort.currentConfigRevision(auth.schoolId()));
    }

    @Transactional
    public VersionedPayload<TimetableDetailResponse> redo(AuthorizedSchool auth, UUID versionId, String ifMatch) {
        long expected = parseIfMatch(ifMatch);
        VersionFullRecord rec = store.findFullForSchool(auth.schoolId(), versionId, true)
                .orElseThrow(() -> notFound("Timetable version was not found."));
        VersionRecord h = rec.header();
        ensureDraft(h);
        checkLock(h, expected);
        if (h.currentRevisionNo() >= h.maxRevisionNo()) {
            throw new ApiException(HttpStatus.CONFLICT, "NOTHING_TO_REDO", "There are no undone edits to redo.");
        }

        RevisionRecord rev = store.findActiveRevision(auth.schoolId(), versionId, h.currentRevisionNo() + 1)
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "NOTHING_TO_REDO", "No redo entry available."));
        List<ScheduledLesson> reapplied = replaceLessons(rec.lessons(), rev.beforeLessons(), rev.afterLessons());
        SchedulingProblem problem = mapper.readValue(rec.inputSnapshotJson(), SchedulingProblem.class);
        ScheduleValidationResult val = IndependentScheduleValidator.validate(problem, reapplied);
        if (!val.valid()) {
            throw new ApiException(HttpStatus.CONFLICT, "REDO_VALIDATION_FAILED",
                    "Redo could not restore a valid timetable state.");
        }

        int newCur = h.currentRevisionNo() + 1;
        int totalPeriods = reapplied.stream().mapToInt(ScheduledLesson::durationPeriods).sum();
        List<SoftPenaltyItem> breakdown = val.penaltyEvaluation() != null ? val.penaltyEvaluation().breakdown() : List.of();
        String hash = CanonicalTimetableFingerprint.of(reapplied).sha256Hex();
        boolean ok = store.updateDraftState(
                auth.schoolId(), versionId, h.versionLock(),
                mapper.writeValueAsString(reapplied), hash, val.qualityScore(),
                mapper.writeValueAsString(breakdown),
                reapplied.size(), totalPeriods, newCur, h.maxRevisionNo(),
                h.manualEditCount() + 1, Instant.now(clock)
        );
        if (!ok) throw preconditionFailed();

        auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(), "TIMETABLE_EDIT_REDONE",
                "TIMETABLE_VERSION", versionId, AuditOutcome.SUCCESS,
                Map.of("fromRevision", h.currentRevisionNo(), "toRevision", newCur)
        ));
        return toVersionedDetail(store.findFullForSchool(auth.schoolId(), versionId, false).orElseThrow(),
                snapshotPort.currentConfigRevision(auth.schoolId()));
    }

    @Transactional
    public VersionedPayload<TimetableDetailResponse> publishDraft(
            AuthorizedSchool auth,
            UUID draftId,
            String ifMatch,
            PublishRequest req
    ) {
        long expected = parseIfMatch(ifMatch);
        VersionFullRecord draft = store.findFullForSchool(auth.schoolId(), draftId, true)
                .orElseThrow(() -> notFound("Timetable draft was not found."));
        VersionRecord dh = draft.header();
        ensureDraft(dh);
        checkLock(dh, expected);

        if (!snapshotPort.isAcademicYearActive(auth.schoolId(), dh.academicYearId())) {
            throw new ApiException(HttpStatus.CONFLICT, "ACADEMIC_YEAR_NOT_ACTIVE",
                    "Only an active academic year can have a timetable published.");
        }

        long currentConfigRev = snapshotPort.currentConfigRevision(auth.schoolId());
        if (currentConfigRev != dh.snapshotConfigRevision()) {
            throw new ApiException(HttpStatus.CONFLICT, "STALE_CONFIGURATION",
                    "School configuration changed after this draft was created (snapshot r"
                            + dh.snapshotConfigRevision() + ", current r" + currentConfigRev
                            + "). Generate a fresh timetable for the updated configuration before publishing.");
        }

        SchedulingProblem problem = mapper.readValue(draft.inputSnapshotJson(), SchedulingProblem.class);
        ScheduleValidationResult val = IndependentScheduleValidator.validate(problem, draft.lessons());
        if (!val.valid()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "TIMETABLE_VALIDATION_FAILED",
                    "Cannot publish a timetable containing hard constraint violations (" + val.hardViolationCount() + ").");
        }

        int expectedPeriods = problem.assignments().stream().mapToInt(a -> a.requiredWeeklyPeriods()).sum();
        int actualPeriods = draft.lessons().stream().mapToInt(ScheduledLesson::durationPeriods).sum();
        if (actualPeriods != expectedPeriods) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INCOMPLETE_WEEKLY_DEMAND",
                    "Cannot publish: scheduled periods (" + actualPeriods + ") do not match required (" + expectedPeriods + ").");
        }

        // Atomic publication: allocate version_number (locks academic_years), supersede current PUBLISHED, insert immutable PUBLISHED snapshot!
        Instant now = Instant.now(clock);
        int pubVersionNo = store.nextVersionNumberForYear(auth.schoolId(), dh.academicYearId());
        store.supersedeCurrentPublished(auth.schoolId(), dh.academicYearId(), now);

        UUID pubId = UUID.randomUUID();
        String actorName = snapshotPort.findUserFullName(auth.userId());
        List<SoftPenaltyItem> breakdown = val.penaltyEvaluation() != null ? val.penaltyEvaluation().breakdown() : List.of();
        String hash = CanonicalTimetableFingerprint.of(draft.lessons()).sha256Hex();
        String note = req != null && req.note() != null && !req.note().isBlank() ? req.note().trim() : null;

        store.insertVersion(
                pubId, auth.schoolId(), dh.academicYearId(), pubVersionNo,
                dh.name(), TimetableVersionStatus.PUBLISHED,
                dh.sourceJobId(), dh.sourceAlternativeId(), dh.sourceAlternativeCode(), dh.id(),
                dh.snapshotConfigRevision(), dh.snapshotCalendarRevision(),
                draft.inputSnapshotJson(), draft.displayMetadataJson(),
                mapper.writeValueAsString(draft.lessons()),
                hash, val.qualityScore(), mapper.writeValueAsString(breakdown),
                draft.lessons().size(), actualPeriods, dh.manualEditCount(),
                dh.createdByUserId(), dh.createdByName(),
                auth.userId(), actorName, now, note, now
        );
        store.insertRevision(
                UUID.randomUUID(), auth.schoolId(), pubId, 0, "PUBLISH", null,
                "Published from draft v" + dh.versionNumber() + " (" + dh.name() + ")",
                "[]", "[]", hash, val.qualityScore(), 0L,
                auth.userId(), actorName, now
        );

        auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(), "TIMETABLE_PUBLISHED",
                "TIMETABLE_VERSION", pubId, AuditOutcome.SUCCESS,
                Map.of("draftVersionId", dh.id().toString(),
                        "academicYearId", dh.academicYearId().toString(),
                        "versionNumber", pubVersionNo,
                        "totalPeriods", actualPeriods)
        ));

        VersionFullRecord published = store.findFullForSchool(auth.schoolId(), pubId, false).orElseThrow();
        return toVersionedDetail(published, currentConfigRev);
    }

    public VersionCompareResponse compareVersions(AuthorizedSchool auth, UUID leftId, UUID rightId) {
        VersionFullRecord left = store.findFullForSchool(auth.schoolId(), leftId, false)
                .orElseThrow(() -> notFound("Left timetable version was not found."));
        VersionFullRecord right = store.findFullForSchool(auth.schoolId(), rightId, false)
                .orElseThrow(() -> notFound("Right timetable version was not found."));

        Map<String, String> leftMap = new HashMap<>();
        Map<String, String> rightMap = new HashMap<>();
        for (ScheduledLesson l : left.lessons()) {
            for (UUID s : l.occupiedSlotIds()) leftMap.put(l.classSectionId() + ":" + s, l.assignmentId().toString());
        }
        for (ScheduledLesson l : right.lessons()) {
            for (UUID s : l.occupiedSlotIds()) rightMap.put(l.classSectionId() + ":" + s, l.assignmentId().toString());
        }
        Set<String> changed = new HashSet<>();
        for (var e : leftMap.entrySet()) {
            if (!e.getValue().equals(rightMap.get(e.getKey()))) changed.add(e.getKey());
        }
        for (var e : rightMap.entrySet()) {
            if (!e.getValue().equals(leftMap.get(e.getKey()))) changed.add(e.getKey());
        }
        List<String> sortedKeys = changed.stream().sorted().toList();
        long currentRev = snapshotPort.currentConfigRevision(auth.schoolId());
        Long delta = left.header().qualityScore() != null && right.header().qualityScore() != null
                ? right.header().qualityScore() - left.header().qualityScore()
                : null;
        return new VersionCompareResponse(
                toSummary(left.header(), currentRev),
                toSummary(right.header(), currentRev),
                sortedKeys.size(),
                sortedKeys,
                delta
        );
    }

    private VersionedPayload<EditResponse> commitEditOutcome(
            AuthorizedSchool auth,
            VersionFullRecord rec,
            String actionType,
            String idemKey,
            EditOutcome outcome
    ) {
        long currentRev = snapshotPort.currentConfigRevision(auth.schoolId());
        if (!outcome.valid()) {
            return new VersionedPayload<>(
                    new EditResponse(false, toDetail(rec, currentRev), null, outcome.conflicts(), outcome.summaryMessage()),
                    etag(rec.header().versionLock())
            );
        }

        VersionRecord h = rec.header();
        Instant now = Instant.now(clock);
        int nextRevNo = h.currentRevisionNo() + 1;

        // New edit after undo invalidates old redo branch WITHOUT deleting audit rows!
        if (h.currentRevisionNo() < h.maxRevisionNo()) {
            store.invalidateRedoBranch(auth.schoolId(), h.id(), h.currentRevisionNo());
        }

        List<SoftPenaltyItem> breakdown = outcome.validation().penaltyEvaluation() != null
                ? outcome.validation().penaltyEvaluation().breakdown()
                : List.of();
        int totalPeriods = outcome.resultingLessons().stream().mapToInt(ScheduledLesson::durationPeriods).sum();
        String actorName = snapshotPort.findUserFullName(auth.userId());
        UUID revId = UUID.randomUUID();

        store.insertRevision(
                revId, auth.schoolId(), h.id(), nextRevNo, actionType, idemKey,
                outcome.summaryMessage(),
                mapper.writeValueAsString(outcome.beforeLessons()),
                mapper.writeValueAsString(outcome.afterLessons()),
                outcome.canonicalHash(), outcome.qualityScore(), outcome.qualityDelta(),
                auth.userId(), actorName, now
        );

        boolean ok = store.updateDraftState(
                auth.schoolId(), h.id(), h.versionLock(),
                mapper.writeValueAsString(outcome.resultingLessons()),
                outcome.canonicalHash(), outcome.qualityScore(),
                mapper.writeValueAsString(breakdown),
                outcome.resultingLessons().size(), totalPeriods,
                nextRevNo, nextRevNo, h.manualEditCount() + 1, now
        );
        if (!ok) throw preconditionFailed();

        auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(), "TIMETABLE_MANUAL_" + actionType,
                "TIMETABLE_VERSION", h.id(), AuditOutcome.SUCCESS,
                Map.of("revisionNo", nextRevNo, "summary", outcome.summaryMessage())
        ));

        VersionFullRecord updated = store.findFullForSchool(auth.schoolId(), h.id(), false).orElseThrow();
        RevisionRecord savedRev = store.findActiveRevision(auth.schoolId(), h.id(), nextRevNo).orElseThrow();
        return new VersionedPayload<>(
                new EditResponse(true, toDetail(updated, currentRev), toRevisionResponse(savedRev), List.of(), outcome.summaryMessage()),
                etag(updated.header().versionLock())
        );
    }

    private VersionedPayload<EditResponse> buildAlreadyAppliedResponse(
            VersionFullRecord rec,
            RevisionRecord rev,
            UUID schoolId
    ) {
        long currentRev = snapshotPort.currentConfigRevision(schoolId);
        return new VersionedPayload<>(
                new EditResponse(true, toDetail(rec, currentRev), toRevisionResponse(rev), List.of(), rev.summaryMessage()),
                etag(rec.header().versionLock())
        );
    }

    private static List<ScheduledLesson> replaceLessons(
            List<ScheduledLesson> current,
            List<ScheduledLesson> toRemove,
            List<ScheduledLesson> toAdd
    ) {
        Set<String> removeKeys = new HashSet<>();
        for (ScheduledLesson l : toRemove) removeKeys.add(TimetableEditEngine.lessonKey(l));
        List<ScheduledLesson> result = new ArrayList<>(current.size());
        for (ScheduledLesson l : current) {
            if (!removeKeys.remove(TimetableEditEngine.lessonKey(l))) {
                result.add(l);
            }
        }
        result.addAll(toAdd);
        return result;
    }

    private SchedulingDisplayMetadata readMetaOrNull(String json) {
        return json == null ? null : mapper.readValue(json, SchedulingDisplayMetadata.class);
    }

    private static void ensureDraft(VersionRecord h) {
        if (h.status() != TimetableVersionStatus.DRAFT) {
            throw new ApiException(HttpStatus.CONFLICT, "IMMUTABLE_TIMETABLE_VERSION",
                    "Published and superseded timetable versions are immutable. Duplicate or restore as a new draft to edit.");
        }
    }

    private static long parseIfMatch(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, "PRECONDITION_REQUIRED",
                    "If-Match header is required when updating this timetable.");
        }
        String trimmed = ifMatch.trim();
        if (trimmed.startsWith("W/") || trimmed.startsWith("w/")) {
            throw preconditionFailed();
        }
        if (!trimmed.startsWith("\"tv-v") || !trimmed.endsWith("\"")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ETAG", "Malformed If-Match ETag value.");
        }
        String digits = trimmed.substring(5, trimmed.length() - 1);
        try {
            long parsed = Long.parseLong(digits);
            if (parsed < 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ETAG", "Malformed If-Match ETag value.");
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ETAG", "Malformed If-Match ETag value.");
        }
    }

    private static void checkLock(VersionRecord h, long expected) {
        if (h.versionLock() != expected) {
            throw preconditionFailed();
        }
    }

    private static String etag(long lock) {
        return "\"tv-v" + lock + "\"";
    }

    private static String normalizeKey(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }

    private VersionedPayload<TimetableDetailResponse> toVersionedDetail(VersionFullRecord rec, long currentRev) {
        return new VersionedPayload<>(toDetail(rec, currentRev), etag(rec.header().versionLock()));
    }

    private TimetableDetailResponse toDetail(VersionFullRecord rec, long currentRev) {
        return new TimetableDetailResponse(
                toSummary(rec.header(), currentRev),
                rec.header().qualityBreakdown(),
                rec.lessons()
        );
    }

    private static TimetableVersionSummaryResponse toSummary(VersionRecord v, long currentRev) {
        return new TimetableVersionSummaryResponse(
                v.id(), v.academicYearId(), v.versionNumber(), v.name(), v.status(),
                v.sourceJobId(), v.sourceAlternativeId(), v.sourceAlternativeCode(), v.sourceVersionId(),
                v.snapshotConfigRevision(), v.snapshotCalendarRevision(), currentRev,
                currentRev != v.snapshotConfigRevision(),
                v.hasDisplayMetadata(),
                v.canonicalHash(), v.qualityScore(), v.valid(), v.hardViolationCount(),
                v.totalLessons(), v.totalPeriods(),
                v.currentRevisionNo(), v.maxRevisionNo(), v.manualEditCount(),
                v.status() == TimetableVersionStatus.DRAFT && v.currentRevisionNo() > 0,
                v.status() == TimetableVersionStatus.DRAFT && v.currentRevisionNo() < v.maxRevisionNo(),
                v.createdByName(), v.publishedByName(), v.publishedAt(), v.supersededAt(),
                v.publicationNote(), v.createdAt(), v.updatedAt(), v.versionLock()
        );
    }

    private static TimetableRevisionResponse toRevisionResponse(RevisionRecord r) {
        return new TimetableRevisionResponse(
                r.id(), r.revisionNo(), r.actionType(), r.activeBranch(),
                r.summaryMessage(), r.beforeLessons(), r.afterLessons(),
                r.canonicalHash(), r.qualityScore(), r.qualityDelta(),
                r.actorName(), r.createdAt()
        );
    }

    private static ApiException preconditionFailed() {
        return new ApiException(HttpStatus.PRECONDITION_FAILED, "PRECONDITION_FAILED",
                "This timetable draft was updated in another session. Refresh to review the latest version.");
    }

    private static ApiException notFound(String msg) {
        return new ApiException(HttpStatus.NOT_FOUND, "TIMETABLE_NOT_FOUND", msg);
    }
}
