# Ktor backend

Requires JDK 17+, PostgreSQL 14+, and real Razorpay credentials for paid flows.

## Database setup

Apply SQL migrations in filename order:
1. `db/migration/V001__initial_schema.sql`
2. `db/migration/V002__owner_auth.sql`
3. `db/migration/V003__seed_initial_owner_password_hashes.sql`
4. `db/migration/V004__pairing_otp_rate_limit.sql`
5. `db/migration/V005__dynamic_history_retention.sql`
6. `db/migration/V006__parent_history_retention_preference.sql`
7. `db/migration/V007__kids_permission_status.sql`
8. `db/migration/V008__kids_live_telemetry.sql`
9. `db/migration/V009__kids_access_grants.sql`
10. `db/migration/V010__kids_access_grant_audit.sql`
11. `db/migration/V011__kids_safety_events.sql`

The repository does not yet include an automatic migration runner. Apply migrations with your PostgreSQL migration process before starting the API. Add subscription plans explicitly; no plan prices have been invented. Amounts are in paise; duration units are MINUTES, HOURS, DAYS, MONTHS or YEARS; `capabilities` is a JSON array.

## Run

Set variables from `.env.example` in a secret manager and run `gradle run`. `DATABASE_PASSWORD` must be set; startup rejects the placeholder value. Generate a dedicated 32-byte AES key for history payload encryption (for example `openssl rand -base64 32`) and set it as `HISTORY_ENCRYPTION_KEY_BASE64`. Keep it in a KMS/secret manager, never in source control or the APK.

## Implemented API

- Device bootstrap for Parent and Kids; Kids bootstrap creates a 10-minute pairing OTP.
- Authenticated Kids OTP rotation.
- Parent OTP validation with 15-minute attempt throttling and 15-minute pairing sessions.
- Plan catalogue available only after a valid pairing session.
- Razorpay order creation on the server.
- Payment verification: signature validation plus independent Razorpay payment lookup; requires exact order ID, amount, currency and captured status.
- Permit issuance and device binding in a single PostgreSQL transaction after verified payment.
- Kids reconnect keeps the device binding independently of Permit status; an expired/revoked Permit still blocks data sharing.
- Kids location sharing uses a visible foreground service and a Stop notification action; reboot recovery requires the Kids-granted background location permission.
- Parent linked-device and purchase-history endpoints.
- Owner password-only login with optional User ID, generic invalid-credential response, BCrypt hashes, short-lived sessions, rate limiting and password rotation.
- Encrypted Kids history ingestion for location/app usage/telemetry/media metadata; unviewed cloud records expire after 7 days.
- First Parent history read starts a non-resetting 24-hour expiry timer; a server-side scheduled purge runs every 60 seconds.
- Parent can permanently delete an individual history record; PDF-before-delete preference is stored per Parent device.
- Kids per-capability access grants support duration expiry, Lifetime, Stop/Start, guardian approval and audit history.
- Kids SOS and Check-In events are stored server-side; Parent can poll and acknowledge events; Kids can cancel an open SOS.

## History retention API

- `POST /v1/kids/history` — Kids device uploads one JSON history record; AES-256-GCM encrypted at rest. Payload limit: 1 MiB. Requires an active Permit/binding.
- `GET /v1/parent/history?kidsDeviceId=<uuid>` — authenticated Parent reads history; this first view starts the 24-hour timer for all currently visible records for that linked Kids device. The response includes `viewedAt` and authoritative `deleteAt` timestamps.
- `DELETE /v1/parent/history/{recordId}` — immediately deletes a record and records a minimal deletion audit entry.
- `GET /v1/parent/history/preferences`, `PUT /v1/parent/history/preferences` — reads/updates `savePdfBeforeDelete` preference.

Retention behavior: data not yet viewed is retained for at most 7 days from server receipt. The first successful history read sets a fixed 24-hour countdown; subsequent reads do not reset it. The backend deletes expired records every minute. Downloads/shares must not pause cloud expiry; they create separate Parent-controlled local copies. The Android app must clear its cache at the returned `deleteAt` and, when the PDF preference is enabled, immediately generate/save the PDF locally after viewing (do not wait until the last minute).

## Not yet production complete

- Razorpay webhook signature verification and idempotent event processing.
- Android application module, UI integration, device-side Keystore storage, Downloads/Share sheet/PDF generation and scheduled local-cache purge.
- Media binary/object-storage integration; current history API stores encrypted JSON payload/metadata, not large photo/video binary objects.
- Owner UI and authenticated Owner dashboard routes.
- Subscription-plan administration/seed data and payment live-credential setup.
- Integration tests against Razorpay sandbox, FCM push delivery for SOS events, and full security review. Flyway migration execution is now automatic and is exercised against PostgreSQL in GitHub Actions.

Never expose this service publicly until HTTPS, gateway webhook handling, deployment secret management, monitoring and end-to-end tests are complete. UPI intent return values, screenshots, local flags and manually entered UTRs are never proof of payment.
