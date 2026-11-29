# FAMILY SAFETY — Consolidated Completion Register
Updated: 2026-11-29
Repository: vina192326/FAMILY-SAFETY-APPS
Source of truth: latest user requirements + Stitch design audit + current tracked Android/backend source.

## Product invariants
- One Android application/package and one APK, with separate Parent, Kids, and discreet Owner areas.
- Parent opens directly with no email, username, or password.
- Kids mode is free and does not require account credentials or payment to use basic app functions.
- Kids device generates a short-lived pairing OTP; Parent enters it.
- A distinct, paid, server-verified Permit is required for each linked Kids installation. A Permit must never bind to two Kids devices.
- Existing valid device binding reconnects without asking for a new OTP.
- Owner entry is discreet under a neutral label; server-side authentication is mandatory. User ID is optional only if password-only authentication is configured; all failures return the same generic login message.
- Approved Stitch visual language and screen structure must be preserved. New behavior must not fabricate data.
- Sensitive collection is disclosed, purpose-limited, consent-based, and revocable. No covert camera/microphone, SMS/call-log scraping, arbitrary Accessibility clicks/swipes, or silent full-device control.

## Critical Android permission truth
An Android runtime permission grant is not a 24-hour service guarantee. The user/system can revoke it at any time; Android can kill processes, restrict background work, delay location, disable notifications, apply battery restrictions, or stop background location after policy/OS changes. The app can maintain an explicit foreground service only while OS rules and the user's permission allow it, with a visible persistent notification. On every resume/restart, re-check permission and service state; show accurate paused/revoked/stale status; never claim uninterrupted access. Background location requires separate user-granted "Allow all the time" access where supported. Usage Access is a separate special access and can be revoked. A 24-hour permit/session window is a backend authorization lease, not a way to override Android permissions.

## Current repository facts (source inspection)
- Android Gradle project and a single app module exist.
- Parent MainActivity uses Compose with five tabs (Home, Devices, Activity, Alerts, Settings), ParentApi bootstrap, device list, history, preference calls and some PDF/export code.
- KidsModeActivity and KidsApi exist in the same app module; the 20-row setup wizard tracks capabilities. The source status says foreground/background location, notifications, optional Usage Access, manual sync and visible live-location service exist.
- Manifest currently declares Internet/network, coarse/fine/background location, location foreground service, Usage Stats, notifications, and two activities plus a location service declaration. Some listed services/classes and features must be verified against actual source/build.
- Parent and Kids tokens are stored separately using Android Keystore AES-GCM.
- API base URL still defaults to https://api.example.invalid; no production backend deployment is configured.
- Existing docs explicitly say payment SDK checkout, verified Permit UX, FCM commands, alerts/SOS, offline queue, exports, many settings, tests and release signing remain incomplete.
- Backend source and migrations exist, but deployment secrets, live PostgreSQL, gateway credentials, webhook, push configuration and end-to-end tests are not evidenced here.
- Prior Android debug APK assembly succeeded in run 46235626626. The Ubuntu 24.04 emulator installation step succeeded and the Kids Mode UiAutomator smoke test is currently running; no pass/fail result is available yet.

## Single-line ordered completion register

| # | Area / step | Current status | Required completion / acceptance evidence |
|---:|---|---|---|
| 1 | Repository inventory and approved Stitch design mapping | PARTIAL | Map every HTML screen, image, route, button, link, modal and setting to a native screen/action; compare screenshots for visual parity. |
| 2 | One-APK project and package | SOURCE EXISTS / BUILD UNVERIFIED | Successful clean Gradle assemble, install and launch; verify Parent/Kids/Owner remain in one package. |
| 3 | App entry, neutral role selection and navigation | PARTIAL | Parent opens directly; Kids entry available; neutral "Other" opens only secure Owner auth; deep links/back stack tested. |
| 4 | Parent no-login bootstrap | SOURCE EXISTS | Install/reinstall/clear-data behavior, secure device identity, token rotation/revocation and multi-parent ownership tested. |
| 5 | Kids free no-login bootstrap | SOURCE EXISTS | No plan/payment gate for Kids app use; unique device identity and token lifecycle tested. |
| 6 | Kids-generated OTP | SOURCE EXISTS | Cryptographically random, short TTL, one-time use, rate limits, invalidation/rotation and replay tests. |
| 7 | Parent OTP entry and verification | PARTIAL | Real UI validation, attempt throttling, OTP expiry and pairing session tests. |
| 8 | Plan catalogue and durations | PARTIAL | Minutes/hours/days/months/years, clear price/validity/history/permission terms; server-owned prices and timezone-safe validity. |
| 9 | Payment checkout | INCOMPLETE | Real gateway SDK/order, idempotency, cancellation/failure/pending states; no client-side success trust. |
| 10 | Payment webhook and reconciliation | INCOMPLETE | Verify gateway signature and captured status server-to-server; duplicate/out-of-order webhook tests. |
| 11 | Unique Permit issuance | PARTIAL | Issue only after verified captured payment; unique device-bound permit; no reuse; expiry/renew/revoke/refund handling. |
| 12 | Existing binding reconnect | PARTIAL | Reconnect without OTP only while binding+permit valid; device replacement/revoke/reinstall tests. |
| 13 | Parent dashboard Home | PARTIAL | All Stitch cards/actions backed by real data and API; empty/loading/error/stale states. |
| 14 | Child profile CRUD | INCOMPLETE | Create/edit/archive/delete, validation, multiple children and one-permit-per-installation. |
| 15 | Devices and diagnostics | INCOMPLETE | Last-seen, battery/network, app version, permission health, ping, unlink/revoke and diagnostics. |
| 16 | Parent Permission Centre (20 states) | PARTIAL | Show actual Kids-reported state and last checked time; explain Android Settings steps; never remotely grant permissions. |
| 17 | Kids permission wizard | SOURCE PARTIAL | Validate every row against Android API level; request only justified permissions; allow decline; re-check after Settings return/reboot. |
| 18 | Live location foreground service | PARTIAL | User-started, visible notification, stop control, foreground-service policy compliance and tested OS kill/restart behavior. |
| 19 | 24-hour permission/access expectation | NOT GUARANTEED BY ANDROID | Implement backend 24-hour lease if desired, but permission is revalidated continuously; no guarantee against OS/user revocation or process termination. |
| 20 | Location history and map | INCOMPLETE | Authenticated encrypted records, freshness, route rendering, export and 7-day/24-hour retention integration. |
| 21 | Safe places/geofences | INCOMPLETE | Parent-created geofences, opt-in events, false-positive controls, background-location limitations and tests. |
| 22 | App usage and screen-time | PARTIAL | Usage Access explanation, aggregate-only collection, duration charts, local schedules and revocation handling. |
| 23 | Routines, bedtime, downtime | INCOMPLETE | Persisted timezone-aware schedules; Kids-visible reminders; no stealth device lock. |
| 24 | Alerts and notifications | INCOMPLETE | FCM token lifecycle, authenticated delivery, retry/ack, severity filters, notification permissions and delivery tests. |
| 25 | SOS and safety check-in | INCOMPLETE | Explicit Kids action, guardian routing, delivery receipts, offline fallback and false-alarm cancellation. |
| 26 | Parent commands (ring/nudge/pause/locate) | INCOMPLETE | Only supported, visible, consent-based commands; server auth, target binding, expiry, acknowledgement and audit. |
| 27 | Touch/accessibility control | NOT IMPLEMENTED / RESTRICTED | Do not implement covert remote tapping/swiping or screen scraping. Any future assistive feature must be user-enabled, visible, narrowly scoped and policy compliant. |
| 28 | History ingestion/encryption | SOURCE PARTIAL | Verify AES-GCM key management, tenant/device isolation, schema migrations and integration tests. |
| 29 | Offline retention up to 7 days | SOURCE PARTIAL | Durable encrypted storage, quota limits, expiry job, parent-offline simulation and exact UTC timestamps. |
| 30 | First-view 24-hour deletion | SOURCE PARTIAL | Immutable server deadline on first authenticated view; repeated views do not reset; scheduler and deletion audit tests. |
| 31 | PDF-before-delete preference | PARTIAL | Generate PDF before deletion, verify local write success, retry/failure UX, no deletion claim before expiry job succeeds. |
| 32 | Download/share/delete per item | INCOMPLETE | Android Downloads/Share Sheet, authorization, local cache cleanup, immediate cloud delete and race tests. Downloaded user-owned copies are not auto-deleted by cloud policy; disclose this. |
| 33 | Owner discreet entry | PARTIAL | Neutral label only; no public Owner/Admin/Master label; rate-limited backend auth and generic failure. |
| 34 | Owner password rotation | PARTIAL | Provision secrets securely; no plaintext/hash seed in public repo; strong password, session revoke, recovery and audit. |
| 35 | Owner dashboard and controls | INCOMPLETE | Authorized APIs for plan/code/device/support/feature config; RBAC, audit log and destructive-action confirmation. |
| 36 | Settings persistence | INCOMPLETE | Every Stitch setting maps to persisted API or documented local setting; search, validation, reset and migration tests. |
| 37 | Privacy, export and deletion | INCOMPLETE | Data export, account/device revoke, retention deletion, cache cleanup, backup lifecycle and deletion proof. |
| 38 | Localization/theme/accessibility | INCOMPLETE | Language/theme persistence, screen reader labels, contrast, font scaling and small-screen layout. |
| 39 | Backend production deployment | BLOCKED | Real HTTPS host, PostgreSQL, migrations, secrets, monitoring, backups, restore drill and environment separation. |
| 40 | Security hardening | INCOMPLETE | TLS, authz isolation, rate limits, replay/idempotency, secret rotation, dependency scan, threat model and audit. |
| 41 | Backend automated tests | INCOMPLETE | Unit/integration tests for OTP, payment, permit, history expiry, role isolation and owner auth. |
| 42 | Android automated tests | SMOKE TEST RERUN PENDING | Added UiAutomator smoke test that launches Parent Mode, opens Kids Mode offline, and checks the Kids privacy introduction, Safety Check-In and 20-step permission wizard. In run 46235626626 the Ubuntu 24.04 emulator package installation succeeded, but emulator boot failed because software CPU emulation was not enabled. The CI workflow now sets `ANDROID_I_WANT_MY_TCG=yes`; rerun result is pending. Full per-button, permission and failure-path test coverage remains. |
| 43 | CI build and APK artifact | PRIOR DEBUG APK VERIFIED; CURRENT BUILD RUNNING | Earlier debug artifact 15292224148 was built and downloaded, but is not the latest workflow output. Run 46235626626 has successfully assembled the debug APK; artifact upload is pending until the emulator smoke-test step completes. |
| 44 | Emulator end-to-end tests | IN PROGRESS; SMOKE TEST RESULT PENDING | Run 46235626626 has installed/configured the Ubuntu 24.04 emulator and is executing the initial Kids Mode UI smoke test. After it passes, broader pairing, access-duration, Stop/Start, Parent approval, SOS/Check-In, offline replay, expiry and permission-revocation tests are still required. |
| 45 | Physical-device tests | NOT RUN | Test supported Android versions/OEM battery policies, background permission, reboot, network loss and notification delivery. No device/ADB test was available in this session. |
| 46 | Release signing and distribution | NOT STARTED | Secure signing key outside repository, versioning, release build, signature verification and upgrade test. |


| 47 | Kids per-capability Access Duration, Lifetime change, Stop/Start & persistent pairing | SOURCE IMPLEMENTED / DEBUG APK BUILT; DEVICE TESTS PENDING | Added per-capability duration and expiry UI, Lifetime-to-shorter change, Stop/Start/Cancel, Parent approval, V009/V010 schema, server telemetry/history grant checks, immutable audit, persistent pairing independent of Permit, encrypted bounded offline outbox, WorkManager retry, visible location Stop notification and permission-gated reboot recovery. Android debug APK artifact verified on run 46217766682; offline SOS cancellation recovery and daily aggregate app-usage summaries compile. Backend safety-event authorization CI passed on run 46217655712; full duration expiry tests passed on run 46217838438. SOS/Check-In remain available after Permit expiry while binding remains valid. Install/device tests, migrations and production API/database remain. See `docs/KIDS_ACCESS_DURATION_APPROVAL.md`. |
| 49 | Kids backend schema migrations and deployment bootstrap | CI VERIFIED; PRODUCTION DEPLOYMENT PENDING | Flyway V001–V012 packaged in classpath resources and auto-run at startup. PostgreSQL 16 integration passed on run 46219309745 with an assertion that all 12 migrations succeeded. Docker image build passed on run 46219872697. Dockerfile, Compose DB/API stack and `.env.example` added. Still requires real production secrets, hosting provider and generated HTTPS endpoint, live device tests. A custom domain is optional. |\n| 48 | Kids SOS, Check-In, Parent acknowledgement and safety event flow | DEBUG APK BUILT; DEVICE TESTS PENDING | Added V011 safety-event table, Kids SOS confirmation and Check-In UI, optional location only when LOCATION grant is active, encrypted offline event queue, Kids cancellation/status refresh, Parent Alerts feed with acknowledge action and 30-second polling. SOS/Check-In delivery and acknowledgement are authorized by the persistent non-revoked binding, not by paid Permit validity. Fixed offline SOS cancel state recovery on 2026-11-29. FCM push delivery and production deployment remain unconfigured. |

## Latest implementation update (2026-11-29)\n- Kids source includes encrypted offline sync, visible location Stop control, permission-gated boot recovery, SOS/Check-In, Parent acknowledgement and daily aggregate app-usage summaries. Android debug APK assembly succeeded in run 46222168262, but the emulator smoke test failed because the runner never created `emulator-5554`. Workflow was pinned to Ubuntu 24.04 in commit `96791487798aced41cfd73259a12d048974e7ff6`; run `46235626626` is in progress. The previous debug artifact 15292224148 is available but predates the latest instrumentation-test workflow.\n- Backend Flyway migrations V001–V012 are packaged in application resources and run automatically before API startup. PostgreSQL 16 CI integration run 46219309745 passed: backend tests/build, API health check, and all 12 Flyway migrations. Docker image build passed on run 46219872697.\n- Android release build now refuses placeholder/non-HTTPS API URLs; debug CI remains buildable. Dockerfile and Compose PostgreSQL/API deployment scaffold added; no cloud host or provider-generated HTTPS endpoint, TLS termination or production secrets provisioned. A custom domain is not required.\n- Device pairing reconnect remains bound after Permit expiry/revocation; data sharing is still blocked by an inactive Permit.\n- Emulator smoke test remains unverified until run 46235626626 completes. Physical-device tests, production deployment, release signing and push notification delivery remain outstanding.\n\n## Important acceptance rules
- "Permission granted for 24 hours" must never be represented as guaranteed uninterrupted Android access. Display a 24-hour authorization/access lease only as a server-side policy while separately showing live Android permission/service status.
- A permission request is not proof of grant. Re-check actual Android permission/AppOps state on resume and before collection.
- No fake location, fake usage, fake alert, fake payment, fake OTP verification or fake build success.
- Payment success must come from verified server-side gateway evidence.
- Permit is one Kids installation only; enforce with database unique constraints and transaction locks.
- History expiry uses server UTC timestamps and an idempotent deletion worker. Downloaded files are user-controlled local copies and must not be falsely promised to auto-delete from the phone.
- Owner authentication must not expose password hashes in public repository if they are usable for offline guessing. Production hashes and peppers belong in secret-managed deployment configuration.
- Preserve Stitch visual style; do not claim pixel parity until screenshot comparison is performed.

## Current truthful release status
NOT COMPLETE. Android debug APK assembly passed in run 46235626626, but the Kids Mode emulator smoke test did not execute because the hosted runner disabled hardware acceleration and the emulator exited without TCG fallback. CI was updated in commit e2fbf256d80d9aad9264106c88773d14d20a31d6 to enable `ANDROID_I_WANT_MY_TCG=yes`; rerun result is pending. Production API URL remains placeholder; no production database/payment/FCM configuration is evidenced; end-to-end and physical-device tests have not run. This register is a complete ordered backlog, not a claim that all items have been implemented.
