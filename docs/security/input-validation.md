# Input Validation & API Safety Hygiene — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design)

---

## 1. Dual Validation Strategy (UX + Security Authority)
- **Frontend (`React Hook Form + Zod`):** Fast UX feedback only — **never** a security boundary.
- **Backend (`Jakarta Bean Validation + Domain Validators`):** **Authoritative gate** for every request body, query param, path UUID, and header.

---

## 2. Specific Controls
1. **Strict Bounds:** Explicit `@Size`, `@Min`, `@Max`, `@Email`, `@Pattern` matching OpenAPI schemas (e.g., `password` `12..128`, `search` max `100`, `size` `1..100`, `requestedAlternatives` `1..5`, `colorHex` `^#[0-9A-Fa-f]{6}$`, `Idempotency-Key` `16..128` printable ASCII).
2. **Allowlisted Sorting & Enums:** `?sort=` accepts strictly allowlisted field names per endpoint (mapped to JPA/SQL properties via switch/map — **never** concatenated into JPQL/SQL!).
3. **Parameterized Queries Only:** Spring Data JPA / `PreparedStatement` bind parameters everywhere; zero string-concatenated SQL.
4. **Domain Invariants Beyond Annotations:** Lesson block sums (`BR-005`), assignment reconciliation under `FOR UPDATE` (`BR-006`), teacher caps (`BR-007`), break/day boundaries (`BR-008`), cross-tenant entity ownership (`BR-002`).
5. **Output & Header Encoding:** React auto-escapes rendered text (never `dangerouslySetInnerHTML` on school/teacher text!); `Content-Disposition` filename sanitized to `[a-zA-Z0-9_-]`; `X-Correlation-Id` validated to UUID/safe token (preventing log injection / CRLF!).
6. **Request Body Limits:** Server JSON payload cap (proposed default `1 MB` for standard API routes; `2 MB` for logo multipart upload).
7. **Rejecting Unexpected JSON Types:** Invalid UUIDs, malformed dates, out-of-range numbers, and unknown enums return **`400 MALFORMED_REQUEST`** cleanly.
