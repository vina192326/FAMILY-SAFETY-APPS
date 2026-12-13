# Ktor backend — Owner authentication baseline

Requires JDK 17+, PostgreSQL 14+, and the schema migrations under `db/migration`.

## Owner authentication

- `POST /v1/private/session` accepts `{"password":"..."}` with optional `userId`.
- A correct configured BCrypt password works without a User ID.
- If a User ID is supplied, it must match `OWNER_USER_ID`.
- Every failed credential combination returns exactly `Invalid User ID or Password.` with HTTP 401. The API does not distinguish which field failed.
- Successful authentication returns a 20-minute bearer session. Only its SHA-256 hash is stored in PostgreSQL.
- `POST /v1/private/password` requires the Owner bearer session plus current and new passwords. It stores a BCrypt hash (cost 12), retires all previously active password hashes, and revokes all sessions so the Owner must sign in again.
- The private Owner Dashboard also manages up to 10 independently valid passwords: `GET /v1/private/passwords` returns IDs/counts only; `POST /v1/private/passwords` adds one; `POST /v1/private/passwords/{id}/replace` replaces one; and `POST /v1/private/passwords/{id}/remove` retires one. Add/replace/remove require an existing password for confirmation. Passwords must be 12–128 characters, at least one active password must remain, and hashes/plaintext are never returned.
- Login attempts are rate-limited per remote IP (8 attempts per 15 minutes) and audited in PostgreSQL.

### Provisioning the initial Owner password set

Migration `V003__seed_initial_owner_password_hashes.sql` contains legacy BCrypt hashes only. Migration `V016__retire_legacy_owner_passwords.sql` deactivates those disclosed legacy hashes and revokes existing sessions. A fresh deployment must set `OWNER_PASSWORD_HASHES` in the hosting provider's secret manager before the first Owner login; `initializeOwnerAuthentication()` inserts those configured BCrypt hashes only when no active Owner password exists. Never add a plaintext password or a new password hash to source control. The private dashboard can then manage up to ten active passwords.

Optional `OWNER_USER_ID` enables the second login field. If it is blank, leave User ID empty; password-only login remains supported.

## Important security notes

The neutral Owner entry is an Android UI concern; hiding it does not protect API endpoints. All Owner actions must require the server-issued Owner bearer token. Parent/Kids tokens must never be accepted for private APIs. Deploy only behind HTTPS, set a strong `TOKEN_PEPPER`, apply database migrations, and configure network-level rate limits and monitoring before production.
