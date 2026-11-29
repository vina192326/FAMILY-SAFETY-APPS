# Ktor backend

Requires JDK 17+, PostgreSQL 14+, and real Razorpay credentials for paid flows.

## Database setup

Flyway migrations V001–V014 are packaged under `src/main/resources/db/migration/` and run automatically at backend startup before API routes are served. Flyway records applied versions in `flyway_schema_history`, validates migration checksums, and stops startup if a migration fails. Back up the production database before deploying a migration-changing release. The original SQL files remain in `db/migration/` as the source audit trail. Add subscription plans explicitly; no plan prices have been invented. Amounts are in paise; duration units are MINUTES, HOURS, DAYS, MONTHS or YEARS; `capabilities` is a JSON array.

## Run

Set variables from `.env.example` in a secret manager and run `gradle run`. `DATABASE_PASSWORD` must be set; startup rejects the placeholder value. Generate a dedicated 32-byte AES key for history payload encryption (for example `openssl rand -base64 32`) and set it as `HISTORY_ENCRYPTION_KEY_BASE64`. Keep it in a KMS/secret manager, never in source control or the APK.

## Container deployment

1. Copy the root `.env.example` to `.env`.
2. Set a unique long `DATABASE_PASSWORD`, a random `TOKEN_PEPPER`, and generate `HISTORY_ENCRYPTION_KEY_BASE64` with `openssl rand -base64 32`.
3. **A custom domain is not required.** Deploy the API on a managed host that provides its own HTTPS hostname (for example, a provider-generated `*.onrender.com` or equivalent URL). Set `PUBLIC_BASE_URL` to that exact HTTPS hostname. The hosting provider must terminate TLS; never publish the raw API port without HTTPS.
4. Start the database and API with `docker compose up --build -d`.
5. Check `http://127.0.0.1:8080/health` on the server and verify Flyway versions in `flyway_schema_history`.
6. Build the Android release only after the provider-generated HTTPS API URL is reachable: `gradle :app:assembleRelease -PFAMILY_API_BASE_URL=https://your-service-hostname.example`. Use the exact hostname supplied by the hosting provider; do not invent one.

The Compose stack binds port 8080 to loopback only; do not expose the raw API port publicly. Terminate TLS at a reverse proxy, enable backups and monitoring, and keep `.env` out of source control. Do not enable paid plans until real Razorpay live credentials, webhook verification and payment end-to-end tests are configured. A custom domain is optional. The app still needs a public HTTPS backend endpoint for remote Parent↔Kids pairing and sync; a provider-generated hostname is sufficient. The Compose file is only a deployment starting point, not proof that a cloud host, database, or endpoint has been provisioned. Local-only operation without a hosted endpoint cannot provide remote cross-network pairing, approvals, or sync.
## Implemented API

- Device bootstrap for Parent and Kids; Kids bootstrap creates a 10-minute pairing OTP.
- Authenticated Kids OTP rotation.
- Parent OTP validation with 15-minute attempt throttling and 15-minute pairing sessions.
- Plan catalogue available only after a valid pairing session.
- Razorpay order creation on the server.
- Payment verification: signature validation plus independent Razorpay payment lookup; requires exact order ID, amount, currency and captured status.
- Razorpay `payment.captured` webhook: raw-body HMAC signature verification, unique event-ID ledger, amount/currency/order validation, and transactional idempotent Permit issuance; authenticated payment verification returns the existing Permit if the webhook won the race.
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

## Razorpay webhook

Configure `RAZORPAY_WEBHOOK_SECRET` in the deployment secret manager and register `POST /v1/webhooks/razorpay` in the Razorpay dashboard using the provider-generated HTTPS API URL. Subscribe to `payment.captured`. The endpoint verifies the HMAC-SHA256 signature against the exact raw request body, requires the event ID header, stores processed event IDs in a unique database ledger, checks order amount/currency/payment status, and issues a Permit/binding transactionally. Repeated events are idempotent; a webhook arriving after the authenticated payment-verification endpoint confirms the same payment does not issue a second Permit. Test with Razorpay sandbox before enabling live payments. The webhook is code-complete but is not live until the endpoint and secret are configured with the provider.

## Not yet production complete

- Android application module, UI integration, device-side Keystore storage, Downloads/Share sheet/PDF generation and scheduled local-cache purge.
- Media binary/object-storage integration; current history API stores encrypted JSON payload/metadata, not large photo/video binary objects.
- Owner UI and authenticated Owner dashboard routes.
- Subscription-plan administration/seed data and payment live-credential setup.
- Integration tests against Razorpay sandbox, FCM push delivery for SOS events, and full security review. Flyway migration execution is automatic and exercised against PostgreSQL in GitHub Actions. Offline history retention can be set to 24, 48, 72 or 168 hours (1, 2, 3 or 7 days).

Never expose this service publicly until HTTPS, gateway webhook handling, deployment secret management, monitoring and end-to-end tests are complete. UPI intent return values, screenshots, local flags and manually entered UTRs are never proof of payment.
