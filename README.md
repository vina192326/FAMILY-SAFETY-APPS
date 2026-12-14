# FAMILY SAFETY — One Android APK

> **Confirmed licensing rules:** See [docs/CONFIRMED_LICENSING_RULES.md](docs/CONFIRMED_LICENSING_RULES.md) for the authoritative Parent/Kids/Owner pricing and Permit rules.\n>\n> **Product vision:** See [docs/PRODUCT_VISION_ROADMAP.md](docs/PRODUCT_VISION_ROADMAP.md) for the future multi Parent/multi Kids architecture, consent model, Android limitations and phased delivery gates.
>
> **AI Studio handoff:** See [docs/AI_STUDIO_FINAL_HANDOFF.md](docs/AI_STUDIO_FINAL_HANDOFF.md) for the three mode acceptance checklist, exact deployment requirements, and a safe AI Studio prompt. The root React/Vite preview is UI-only; it is not the native Android app. A generated provider HTTPS backend URL and PostgreSQL are required for real Parent↔Kids operation. No custom domain is required.

The target product is one Android application with three separated experiences:
- **Parent Mode** — direct Parent Dashboard; no account login.
  Parent installation/account has no login or general subscription; a separate paid Permit is required for each Parent–Kids device link.
- **Kids Mode** — free to use, no subscription/payment; generates a temporary one-use OTP for paid Parent linking or the separate Owner Free Permit flow. No Kids approval/decline is required for paid linking.
- **Private settings entry** — neutral public label; Owner Dashboard is shown only after server-side Owner authentication.

## Repository status

The backend foundation in `backend/` includes:
- Parent/Kids device bootstrap and device-scoped bearer tokens.
- Kids OTP creation/rotation for paid Parent linking and separately for Owner-issued free Permits; Owner can set OTP expiry to never or configure a duration in minutes, hours, days or months (default 10 minutes). OTPs are one-use and replaced on regeneration; Parent and Owner OTP attempts are rate-limited.
- Paid Parent pairing uses a one-use Kids OTP, then plan selection and server-verified payment. Permit issuance automatically activates the exact Parent–Kids link without a Kids approval/decline step.
- Pairing-session-gated subscription plan catalogue after successful Kids OTP verification.
- Server-created Razorpay orders and server-side payment signature   payment-resource verification.
- Unique Permit issuance and device binding in one PostgreSQL transaction after captured payment.
- Kids reconnect for an existing valid Permit without another OTP.
- Parent linked-device and purchase history endpoints.
- Owner password-only authentication with optional User ID, generic invalid-credential message, BCrypt password hashes, rate-limited login, short-lived sessions and password rotation.
- Dynamic history retention foundation: offline retention window, immutable 24-hour timer after first Parent view, and Parent delete controls.

The single Android app module in `app/` now contains separate Parent and Kids screens. Parent mode has no-login device bootstrap, encrypted token storage, linked-device/history APIs, Kids OTP verification → plan catalogue → Razorpay order creation, 24h/7d retention, PDF preference, Kids live telemetry viewer with 15-second polling and Maps deep link, 20-key permission status viewer, and PDF save/share. Kids mode has its own encrypted device token, per-Parent link management, Kids OTP generation for paid linking and Owner Free Permits, one-button 20-step permission/capability wizard, Kids permission snapshot upload, manual sync, and explicit visible foreground live-location sharing that submits telemetry and LOCATION history; optional APP_USAGE history is sent only with Usage Access. Parent remains a viewer/controller; Kids is the data source.

Owner-only Parent account access policy: [20 per-Parent feature switches, suspension, blacklist and delete behavior](docs/OWNER_PARENT_ACCESS_CONTROL.md).

## Parent Mode — remaining work

See [Parent Mode implementation status](docs/PARENT_MODE_IMPLEMENTATION_STATUS.md) for the detailed screen/control checklist. Major outstanding items include:
- Exact Stitch UI parity and full Child Profile CRUD.
- Complete Razorpay checkout UI → payment verification in Parent app → Permit refresh. (Order creation is wired; checkout/verification UI is not.)
- Real map/location/safe-place/geofence and Ring/Pause/Locate/Nudge/Check-In commands.
- Activity charts, app usage, screen-time limits, routines and pause-all controls.
- Live alert/SOS pipeline, push notifications, severity and quiet-hours controls.
- CSV export and local cache expiry. (PDF save and system Share Sheet are now implemented.)
- Persisted settings for guardian roles, timezone, routines, notifications, language/theme, permissions, updates, support, export, deletion and AI opt-out.
- Kids-side native permission rationale/request flows and consented telemetry upload. Parent permission status only displays snapshots submitted by Kids.
- Remaining backend APIs, push registration/event ingestion, automated tests and end-to-end integration. Flyway migrations V001–V012 are applied automatically at backend startup and checked in PostgreSQL CI.

## Build and release status

GitHub Actions verified backend/PostgreSQL integration with all 12 Flyway migrations (run 46219309745) and the backend Docker image build (run 46219872697). The latest Android run (46235626626) successfully assembled the debug APK, but the emulator could not boot because the hosted runner disables hardware acceleration and the Android Emulator requires the TCG software fallback. CI now sets `ANDROID_I_WANT_MY_TCG=yes` (commit e2fbf256d80d9aad9264106c88773d14d20a31d6); rerun result is pending. Physical-device and end-to-end tests remain pending. The app API base URL is configurable through `FAMILY_API_BASE_URL`. Debug builds retain a placeholder for CI; release builds require a real HTTPS URL. **A custom domain is not required**: a managed hosting provider's generated HTTPS hostname is sufficient. However, remote Parent↔Kids pairing and sync still require a deployed public HTTPS backend. A Dockerfile and Compose PostgreSQL/API stack are provided as a deployment starting point. No cloud host, provider-generated endpoint, production secrets, release signing key or Play-ready package is provisioned.

## Security invariants

1. Kids Mode remains free; no Kids login or purchase.
2. Every Parent–Kids relationship needs its own Permit and verified payment; Kids Mode itself has no Permit or payment.
3. A Permit cannot be reused for another Kids installation.
4. Client-side payment success, UPI intent returns, screenshots and UTR strings are not proof of payment.
5. Owner credentials and backend secrets must never be embedded in the APK or repository.

See `docs/FINAL_REQUIREMENTS.md`, `docs/PAIRING_PAYMENT_API.md` and `backend/README.md` for details.

Kids Mode detail and permission matrix: `docs/KIDS_MODE_IMPLEMENTATION_STATUS.md`.

## Google AI Studio — Kids Mode UI

A separate responsive React   Vite Kids Mode design preview is available at the repository root (`src/`, `index.html`, `package.json`). Import this GitHub repository into Google AI Studio Build mode using **Add files ( ) → Import from GitHub**. Setup instructions and limitations: [Google AI Studio Kids Mode guide](docs/GOOGLE_AI_STUDIO_KIDS_MODE.md). This web preview is UI-only; real Android permissions, location, SOS, pairing and Permit actions remain in the native Android app/backend and are not simulated as live services.
