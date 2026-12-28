package io.github.mohammadm01.ismtimetables.scheduler.application;

import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidateDomain;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidateDomainDiagnostic;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidateDomainValidator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndexedSchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.LessonDemandNormalizer;
import io.github.mohammadm01.ismtimetables.scheduler.domain.LessonDemandNormalizer.NormalizationResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SparseCandidateGenerator;
import java.util.List;
import java.util.Objects;

/**
 * Pure Java, DB-free orchestration pipeline preparing an immutable {@link SchedulingProblem}
 * for future Phase 15.1 CP-SAT model construction:
 * <ol>
 *   <li>Dense deterministic indexing ({@link IndexedSchedulingProblem})</li>
 *   <li>Aggregated demand normalization ({@link LessonDemandNormalizer})</li>
 *   <li>Sparse static candidate generation ({@link SparseCandidateGenerator})</li>
 *   <li>Necessary pre-model validation ({@link CandidateDomainValidator})</li>
 * </ol>
 */
public final class SchedulingPreparationService {

    public PreparedSchedulingInput prepare(SchedulingProblem problem, CancellationToken cancellationToken) {
        Objects.requireNonNull(problem, "problem must not be null");
        CancellationToken cancel = cancellationToken == null ? CancellationToken.none() : cancellationToken;
        long startNanos = System.nanoTime();
        if (cancel.isCancelled()) {
            return new PreparedSchedulingInput(null, null, null, List.of(), true, System.nanoTime() - startNanos);
        }

        IndexedSchedulingProblem indexed = IndexedSchedulingProblem.index(problem);
        if (cancel.isCancelled()) {
            return new PreparedSchedulingInput(indexed, null, null, List.of(), true, System.nanoTime() - startNanos);
        }

        NormalizationResult normalization = LessonDemandNormalizer.normalize(indexed);
        if (cancel.isCancelled()) {
            return new PreparedSchedulingInput(indexed, normalization, null, List.of(), true, System.nanoTime() - startNanos);
        }

        CandidateDomain domain = SparseCandidateGenerator.generate(indexed, normalization.demands(), cancel);
        if (cancel.isCancelled()) {
            return new PreparedSchedulingInput(indexed, normalization, domain, List.of(), true, System.nanoTime() - startNanos);
        }

        List<CandidateDomainDiagnostic> diagnostics = CandidateDomainValidator.validate(
                indexed, normalization.demands(), domain);
        long elapsed = System.nanoTime() - startNanos;
        return new PreparedSchedulingInput(indexed, normalization, domain, diagnostics, false, elapsed);
    }

    public record PreparedSchedulingInput(
            IndexedSchedulingProblem indexedProblem,
            NormalizationResult normalization,
            CandidateDomain candidateDomain,
            List<CandidateDomainDiagnostic> diagnostics,
            boolean cancelled,
            long preparationNanos
    ) {
        public PreparedSchedulingInput {
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        }

        public boolean hasBlockingDiagnostics() {
            return diagnostics.stream().anyMatch(CandidateDomainDiagnostic::blocking);
        }
    }
}
