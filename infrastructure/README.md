# iSM Timetables — Local Infrastructure

Dedicated Docker Compose PostgreSQL environment for **iSM Timetables** local development.

## Files

| File | Purpose | Tracked? |
| --- | --- | --- |
| `compose.yaml` | Pinned PostgreSQL service (`postgres:17.12-bookworm`), localhost-only port, named volume, healthcheck | Yes |
| `initdb/01-init-roles.sh` | One-time bootstrap script creating `btree_gist`, separate migration/runtime roles, and `ism_app` schema | Yes |
| `.env.example` | Safe placeholder template for required local variables | Yes |
| `.env` | Developer-local randomly generated passwords | **No** (gitignored) |
| `start-local-backend.ps1` | Helper to load `.env` into process env only, activate local Java 21, and run the backend JAR | Yes |

## First-Time Setup

1. Copy `.env.example` to `.env` (in this directory):
   ```powershell
   Copy-Item infrastructure\.env.example infrastructure\.env
   ```
2. Replace every `CHANGE_ME_*` value in `infrastructure\.env` with a strong random password:
   ```powershell
   $b = New-Object byte[] 24
   [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
   [Convert]::ToBase64String($b) -replace '[+/=]',''
   ```
3. Start PostgreSQL and wait until healthy:
   ```powershell
   docker compose -p ism-timetables -f infrastructure/compose.yaml --env-file infrastructure/.env up -d --wait
   ```

## Stop / Restart Without Losing Data

- Stop container (preserves named volume `ism_timetables_pgdata`):
  ```powershell
  docker compose -p ism-timetables -f infrastructure/compose.yaml --env-file infrastructure/.env stop
  ```
- Remove container and network while **preserving** database volume:
  ```powershell
  docker compose -p ism-timetables -f infrastructure/compose.yaml --env-file infrastructure/.env down
  ```
- **Never** run `docker compose down -v` on a database containing data you want to keep.

## Database Role Strategy

| Role Variable | Purpose | Privileges |
| --- | --- | --- |
| `POSTGRES_ADMIN_USER` | Container bootstrap & extension/role provisioning | Superuser (Docker init & manual admin only) |
| `DB_MIGRATOR_USER` | Flyway migration / schema owner | `NOSUPERUSER`, `NOCREATEDB`, `NOCREATEROLE`, `NOBYPASSRLS`, owns `ism_app` |
| `DB_APP_USER` | Spring Boot runtime pool (HikariCP) | `NOSUPERUSER`, `NOCREATEDB`, `NOCREATEROLE`, `NOBYPASSRLS`, `USAGE` + DML only (no DDL) |

> **Important Note on Existing Volumes:** Docker runs scripts inside `/docker-entrypoint-initdb.d/` **only once**, when the `ism_timetables_pgdata` volume is brand new and empty. Updating `01-init-roles.sh` later will **not** re-run it automatically against an existing volume — apply any future role/extension changes explicitly via a controlled migration or admin SQL script.

## Networking & Safety

- Bound strictly to `127.0.0.1:${DB_PORT:-5432}:5432` (never exposed to `0.0.0.0` / LAN).
- If port `5432` is already occupied on your machine, update both `DB_PORT` and `DB_URL` in `infrastructure/.env` (e.g., `5433`).
- Memory limit is set to `512m` for local development efficiency.
- `btree_gist` is installed during bootstrap so Flyway's non-superuser migration role never requires superuser rights.

## Inspecting Flyway History (Non-Secret)

```powershell
docker exec ism-timetables-postgres psql -U ism_pg_admin -d ism_timetables -c "SELECT installed_rank, version, description, script, checksum, success FROM ism_app.flyway_schema_history ORDER BY installed_rank;"
```

## Persistent Dev DB vs. Temporary Review DB Note (Phase F2 Audit)

- **Persistent development database:** `ism-timetables-postgres` (`127.0.0.1:5432`, started via `docker compose` + `infrastructure/start-local-backend.ps1` using gitignored `infrastructure/.env`). Flyway `V1`–`V9`, `0` schools.
- **Temporary review database (preserved, do not delete):** `ism-f11-temp-pg` (`127.0.0.1:55432`), launched for the Phase F1.1 manual UI review. Holds 4 synthetic Playwright QA schools (`Sunrise Model High School`) plus 1 manually registered school (`AB English High School`, `01a2be21-a68a-7026-bade-c57e4b4a5810`). Never blindly copy synthetic QA rows into the persistent DB; selective single-school migration requires explicit project-owner approval.
- **Automated Phase F2 E2E tests** run strictly against an isolated ephemeral container (`ism-f2-test-pg`, port `55433`, removed immediately after verification) so neither database above is polluted.
