# Google AI Studio handoff — FAMILY SAFETY (3 modes)

## Important: what AI Studio can and cannot run

This repository contains:
- A native Android application in `app/` with Parent Mode, Kids Mode and the hidden Owner Console.
- A Kotlin/Ktor + PostgreSQL backend in `backend/`.
- A separate React/Vite Kids Mode UI preview at the repository root.

The root React/Vite preview is a UI prototype. It does **not** run Android permissions, background location, native services, OTP pairing, payment verification, Owner authentication, or database operations. Do not present the preview as a working Android app.

Google AI Studio can inspect and help edit the imported source, but a real three-mode end-to-end test requires building the Android APK and deploying the backend with PostgreSQL.

## Required work before calling the product complete

1. Inspect the full Android app and backend. Preserve the current visual design and one-APK / three-mode architecture.
2. Build Android: `gradle :app:assembleDebug`.
3. Build and test backend: `gradle -p backend clean build`.
4. Run the backend with PostgreSQL and verify all Flyway migrations and API flows.
5. Run the app on at least two physical Android devices (one Parent, one Kids) and verify OTP pairing, permissions, location consent, offline sync, SOS/check-in, history, payment, Permit and Owner workflows.
6. Fix every compile error, runtime crash, broken button, unimplemented screen, and API/schema mismatch. Do not fake data or show success when a server action failed.
7. Rebuild and rerun tests after the last code change. Report the exact test results and remaining external setup.

## Three-mode acceptance checklist

### Kids Mode
- Opens without login or payment.
- Creates/reuses a stable device identity and displays a time-limited pairing OTP.
- Explains and requests only disclosed Android permissions.
- Location sharing is visibly enabled by the child and uses a foreground location notification.
- SOS and Check-In create real backend events.
- Telemetry and history queue safely offline and sync after connectivity returns.
- Reconnects to its existing valid Permit without requiring a new purchase.
- Parent/guardian links and access requests can be reviewed/revoked.

### Parent Mode
- Opens without conventional account login; creates/reuses a Parent device identity.
- Validates Kids OTP and shows server-returned plans and payment receiving details.
- Manual UPI/QR/bank payment accepts a transaction reference but never treats the reference or screenshot as proof of funds.
- Owner verifies receipt before approving; server issues a Permit bound to the exact Kids and Parent devices.
- Razorpay is optional and must verify payment server-side before Permit issuance.
- Shows only real Kids telemetry, SOS/check-in events, permission snapshots and history.
- Refresh, delete, retention and Permit status actions must call working backend APIs.

### Owner Mode
- Hidden entry remains separate from Parent and Kids screens.
- Owner authentication is server-side; never put a password or secret in the APK.
- Existing subscription plans can be edited and saved to PostgreSQL.
- Payment method / QR / UPI / bank details can be changed, deactivated and reloaded from the server.
- WhatsApp support number persists and reloads.
- Pending manual payment references can be approved/rejected; approval issues a device-bound Permit only after real bank/UPI verification.
- Lifetime access remains Owner-approved and is never shown as a public paid plan.
- Every save action must reload the value from the API and compare it before showing success.

## Deployment configuration (custom domain is NOT required)

The Android app currently reads the API address from Gradle property or environment variable `FAMILY_API_BASE_URL`. The default `https://api.example.invalid` is a placeholder and cannot connect to a real backend.

Deploy the Ktor backend and PostgreSQL on a provider that supplies a public HTTPS hostname (for example a generated provider subdomain). Then build the APK with that exact hostname:

```bash
gradle :app:assembleDebug -PFAMILY_API_BASE_URL=https://YOUR-PROVIDER-HOSTNAME
```

Configure backend secrets in the host's secret manager:
- `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`
- `TOKEN_PEPPER` (long random secret)
- `HISTORY_ENCRYPTION_KEY_BASE64` (32-byte key encoded as Base64)
- `OWNER_PASSWORD_HASHES` (BCrypt hash or hashes; never a plaintext password)
- Optional `OWNER_USER_ID`
- `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET` only if Razorpay is enabled.

The Owner login will not work until a valid BCrypt hash is configured. The app cannot pair devices across networks until a reachable HTTPS backend and PostgreSQL are deployed. No custom domain is needed, but a backend URL and secrets are mandatory.

## Prompt for AI Studio

> Treat this repository as an existing native Android + Kotlin backend project, not as a request to replace it with a web mockup. Preserve the existing UI and one-APK architecture with separate Parent, Kids and hidden Owner modes. Inspect all source files, resolve every compile error and API/database mismatch, and implement only real end-to-end actions. Never use mock data, never claim a save/payment/Permit succeeded unless the server confirms it, and never put secrets in the Android app or frontend. Build the Android debug APK and backend, run PostgreSQL migrations/tests, and provide a three-mode acceptance report. Explicitly distinguish code that passes automated tests from flows that still require a deployed HTTPS backend, configured secrets, payment sandbox credentials, or physical Android devices. Do not mark the product production-ready until those tests pass.

## Current limitations to disclose

A successful debug APK build alone does not prove that all three modes work end-to-end. A deployed HTTPS API, PostgreSQL, Owner password hash, secret configuration, payment provider setup (if enabled), physical-device tests and release signing are external steps. AI Studio's web preview is not a substitute for those native/device/backend tests.


## Owner contact and password setup (verified 2026-11-29)

- The WhatsApp support contact is already seeded by migration `V018__seed_whatsapp_support_contact.sql` as `917091523681` (India country code +91). This is the same contact number supplied by the repository owner. The migration uses `ON CONFLICT DO NOTHING`, so an existing Owner-edited database value is preserved rather than overwritten.
- The three legacy Owner password hashes from `V003` are explicitly retired by migration `V016`. Do not add a plaintext password or a password hash to Git. Configure a fresh BCrypt hash for the Owner-selected password as the backend deployment secret `OWNER_PASSWORD_HASHES`. The application accepts a comma-separated list of BCrypt hashes and normalizes the `$2y$` prefix.
- To generate a cost-12 BCrypt hash on a machine with Apache `htpasswd`, run `htpasswd -bnBC 12 '' 'YOUR_NEW_OWNER_PASSWORD' | cut -d: -f2`. Put the resulting hash (not the plaintext password) into the backend host's secret manager under `OWNER_PASSWORD_HASHES`, then restart/redeploy the backend. Avoid shell history when entering a real password; use a secure password manager or an interactive hashing tool.
- A repository commit cannot configure a not-yet-identified hosting provider's runtime secret or prove that the Owner login works. After deployment, verify sign-in over the real HTTPS API and then rotate the password from Owner settings if needed.
