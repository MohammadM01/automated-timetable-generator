package io.github.mohammadm01.ismtimetables.generation.domain;

/**
 * Genuine stage-based progress indicator (never fabricated percentages).
 */
public enum GenerationStage {
    QUEUED,
    VALIDATING_INPUT,
    SOLVING,
    OPTIMIZING,
    VALIDATING_OUTPUT,
    PERSISTING,
    DONE
}
