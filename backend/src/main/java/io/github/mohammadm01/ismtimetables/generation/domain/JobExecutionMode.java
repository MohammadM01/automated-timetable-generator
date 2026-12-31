package io.github.mohammadm01.ismtimetables.generation.domain;

/**
 * Execution strategy for timetable generation jobs.
 * <ul>
 *   <li>{@link #BACKGROUND_WORKER}: persistent daemon worker pool polling PostgreSQL (local/Docker/VM hosts).</li>
 *   <li>{@link #REQUEST_BOUND}: executes bounded CP-SAT jobs strictly inside an active authenticated HTTP request
 *       with zero idle daemon polling threads (Vercel Fluid Compute / serverless container hosts).</li>
 * </ul>
 */
public enum JobExecutionMode {
    BACKGROUND_WORKER,
    REQUEST_BOUND
}
