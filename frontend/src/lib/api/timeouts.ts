/**
 * Centralized operation-specific HTTP timeouts (milliseconds).
 * Aligned with Spring Boot cold starts (~16s on serverless containers),
 * Neon PostgreSQL scale-to-zero wakeups, and Vercel Fluid Compute (300s max).
 */
export const API_TIMEOUTS = {
  /** Initial /me session restoration & post-bfcache verification */
  SESSION: 45_000,
  /** Sign-in, registration, and sign-out requests */
  AUTH: 45_000,
  /** Standard authenticated read/write API calls */
  READ: 30_000,
  /** Excel workbook upload, validation, remap, and commit */
  IMPORT: 60_000,
  /** Heavy XLSX / Apache FOP PDF report previews and exports */
  EXPORT: 90_000,
  /** Generation job creation (captures immutable snapshot) */
  GENERATION_SUBMIT: 45_000,
  /**
   * Request-bound CP-SAT generation execution.
   * Strictly below Vercel's 120s external rewrite proxy TTFB timeout (margin: 15s),
   * while backend max budget is 60s (leaving 45s for cold start, DB wake-up, and persistence).
   */
  GENERATION_EXECUTE: 105_000,
} as const;
