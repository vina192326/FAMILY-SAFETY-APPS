# Kids Mode implementation status — 29 Nov 2026

Repository: vina192326/FAMILY-SAFETY-APPS, branch main.
Source review plus successful Android debug APK assembly in run `46235626626` (step 7 succeeded). The Kids Mode UiAutomator test did not execute: the hosted runner disables hardware acceleration, and Android Emulator exited because software CPU emulation requires `ANDROID_I_WANT_MY_TCG=yes`. CI was updated in commit `e2fbf256d80d9aad9264106c88773d14d20a31d6` to enable that documented TCG fallback; the rerun result is pending. This is not a physical-device acceptance test or a signed release APK.

## Architecture
- One Android APK, one app module. Parent Mode and Kids Mode have separate screens, separate device bootstrap tokens and separate encrypted token storage in Android Keystore.
- Parent Mode is a viewer/controller and does not request the child's device permissions.
- Kids Mode creates a Kids device identity, rotates a six-digit pairing OTP and displays the OTP expiry for the Parent to enter.
- Parent verifies OTP, chooses the plan, creates a payment order. Complete payment checkout/verification UI and Permit activation still need to be finished and tested.
- Kids Mode is accessible from the Parent dashboard's "Kids Mode" entry and Settings → Family & Guardians → Kids Mode Setup. On the child phone, open the same APK and tap Kids Mode.

## One-button 20-step permission wizard
The Kids screen has one "Start Setup — 20 steps" button. It guides through the following permission/capability states in sequence and uploads a 20-row snapshot to the backend.

| # | Permission/state | Implementation |
|---:|---|---|
| 1 | Foreground location | Android runtime request for coarse + fine location |
| 2 | Background location | Separate Android Settings step; user must enable explicitly |
| 3 | Notifications | Android runtime request on Android 13+ |
| 4 | Usage access | Opens Android Usage Access settings; optional |
| 5 | Accessibility control | Explicitly not requested; remote click/swipe not supported |
| 6 | Camera | Not requested |
| 7 | Microphone | Not requested |
| 8 | Contacts | Not requested |
| 9 | Call logs | Not requested |
| 10 | Phone state | Not requested |
| 11 | SMS | Not requested |
| 12 | Photos/media | Not requested |
| 13 | Files | Not requested |
| 14 | Bluetooth nearby | Not requested |
| 15 | Wi-Fi/network state | Normal network-state capability; no dangerous runtime prompt |
| 16 | Battery optimization | Optional Android settings review |
| 17 | Display over other apps | Not requested |
| 18 | Device admin / whole-phone lock | Not requested |
| 19 | Exact alarms | Not requested |
| 20 | Full-screen intent | Not requested |

The list is 20 tracked permission states, not 20 permissions that should all be granted. Dangerous or unrelated access is not silently enabled. The child/phone user can decline optional items.

## Kids → Parent data
- Kids bootstrap and OTP rotation use the existing authenticated /v1/kids/bootstrap and /v1/kids/pairing-otp/rotate APIs.
- Permission snapshot is submitted to POST /v1/kids/permissions and Parent reads GET /v1/parent/permissions.
- Manual "Sync with Parent now" submits permission state and a latest telemetry snapshot.
- Kids Access & Sharing Duration supports per-capability 1h/2h/6h/12h/1d/2d/7d/1m/2m/3m/6m/1y/2y/Lifetime, server expiry, Stop/Start/Cancel, pending guardian approval, and active/expiring/expired/revoked states.
- Location and Location History are separate grants. A visible foreground-service notification includes a Stop sharing action. Reboot recovery is attempted only if the app still has the necessary Kids-granted background location and foreground location permission.
- Location updates are requested at 15-second intervals / 10-metre minimum displacement where Android providers deliver updates. Live location uploads only when LOCATION is active; LOCATION history is stored only when LOCATION_HISTORY is active. App usage is sent only with Usage Access and active APP_USAGE grant.
- A bounded AES-GCM encrypted outbox queues network-failed permission, telemetry, history, access-change and safety-event requests (maximum 500 queued items, maximum 7 days). WorkManager retries when connected, refreshes OS permission snapshots before replay, and refreshes server grants after queued Stop/Start changes. Stop disables local collection and removes queued data for that capability; queued SOS/Check-In events are retained but their location coordinates are stripped if location consent is revoked.
- Kids has explicit SOS, I'm Safe Check-In, online SOS cancellation, offline SOS cancellation before delivery, and Parent-response refresh. Parent Alerts polls and acknowledges events while the Alerts tab is open.
- Backend encrypts latest telemetry and history records with AES-256-GCM. Telemetry, history and SOS coordinates require a matching active grant plus a fresh (last 30 minutes) Kids-reported Android permission snapshot. Parent dashboard polls latest telemetry every 15 seconds and shows freshness/stale status.
- Telemetry requires a valid, non-revoked and unexpired Permit binding. Before payment/Permit activation, uploads are rejected; the Kids UI must not claim Parent can view live data yet.

## Not implemented / blocked
- End-to-end Razorpay checkout, payment verification screen, Permit refresh and reconnection UX.
- Production HTTPS backend and PostgreSQL deployment, production encryption/token secrets, Razorpay credentials and FCM configuration. Flyway V001–V014 are packaged and auto-run at backend startup; PostgreSQL CI verifies all 14 migrations. A custom domain is optional: a hosting provider-generated HTTPS hostname can be used.
- FCM push delivery for SOS/Check-In (Parent currently polls every 30 seconds while Alerts is open); no push credentials or deployment config exist.
- Secure Parent command queue for any future supported in-app controls; arbitrary device touch/click/swipe remains intentionally unsupported.
- Full location history route visualization and safe places/geofences.
- Full app usage durations/charts and robust foreground-app reporting; Usage Access is optional and Android may return incomplete data.
- Multi-parent invitation/approval, auto-renew mandate, full payment history, exports for all media, and account/device revocation flows.
- Broader automated Android UI/unit tests and failure-path coverage; emulator acceptance (smoke test is added but emulator boot failed on hosted runner); physical-device acceptance; release signing and production APK. PostgreSQL integration tests and Docker image build passed (runs `46219309745` and `46219872697`). Backend expiry-policy tests pass. Production deployment and payment/FCM end-to-end tests remain blocked on provider setup and real credentials.

## Safety boundary
This app does not implement covert Accessibility clicks/swipes, hidden camera/microphone capture, SMS or call-log scraping, arbitrary remote phone calls, silent DND/volume override, or silent full-device lock. Android permissions are granted only on the Kids device by the person using it. Any later remote command must be visible, consent-based, authenticated, limited to the linked device and auditable.


## Latest verification update — 2026-11-29
- React/Vite Kids Mode preview build passed in GitHub Actions run 46236571131.
- Android debug APK assembly passed in run 46236217418, but the hosted x86_64 emulator did not finish booting within 300 seconds; the UiAutomator test did not start and APK artifact upload was skipped.
- Android CI now allows 600 seconds for emulator boot (commit 5dff60510f02201beebc10167f8399c4a2556b96). Verification run 46236930777 is queued; no emulator test result or APK artifact is claimed until that run completes.
- The web preview is not a production-connected Android app. Payment gateway credentials, a deployed HTTPS backend, PostgreSQL production configuration and push credentials remain external release gates.


## Additional backend hardening — 2026-11-29
- Added a Razorpay `payment.captured` webhook endpoint at `POST /v1/webhooks/razorpay`. It verifies HMAC-SHA256 against the exact raw body, requires a webhook event ID, checks captured payment/order/amount/currency, and creates the Permit plus device binding in one database transaction.
- Added Flyway V013 webhook event ledger. Event IDs are claimed atomically with a unique constraint so webhook retries cannot issue duplicate Permits. A webhook arriving after the same payment was already confirmed by the authenticated verification endpoint is recorded as already verified.
- Added unit tests for valid, wrong-secret, modified-body and malformed Razorpay signatures.
- Hardened safety event creation and Parent event access to require an active, non-revoked, unexpired Permit.
- Hardened history listing so records past their server-authoritative `deleteAt` deadline are not returned even if the scheduled purge has not yet run.
- Added Flyway V014 and backend validation for 24/48/72/168-hour (1/2/3/7-day) offline retention choices; default remains 7 days.
- Live Razorpay activation remains blocked until the webhook URL is registered in Razorpay and `RAZORPAY_WEBHOOK_SECRET` is configured in the deployment secret manager. No credentials belong in GitHub source or chat.


## CI verification follow-up — 2026-11-29
- Full backend CI run 46237526728 completed successfully: Kotlin build/tests, automatic PostgreSQL application of all 14 Flyway migrations, and Docker image build all passed.
- Follow-up commit 5d56f2080377318dc4d89f73f817fcf6b59ec18b makes authenticated payment verification idempotent if the Razorpay webhook has already issued the same Permit. Its backend build/tests and 14-migration PostgreSQL verification passed in run 46237706363; Docker image build was still running at the time of this update.
- Android debug APK assembly continues to pass. The previous hosted emulator run did not produce a completed smoke-test result. CI was changed to use the lighter Android 34 default system image with software acceleration, a 30-minute job limit, and APK artifact upload even if the smoke test fails. New verification run 46237801751 is pending; do not treat the emulator test as passed until it completes.

- Final backend run 46237706363 completed successfully after the payment-verification idempotency fix: backend build/tests, all 14 PostgreSQL migrations, and Docker image build all passed.


## Android UI smoke-test follow-up — 29 Nov 2026
- The Android 34 emulator booted and executed the Kids Mode instrumentation test in runs 46237801751 and 46237751794. APK assembly succeeded and the debug APK artifact was uploaded in both runs.
- The UI test failed at its first check because UiAutomator text lookup did not detect the Compose-rendered Parent dashboard button. The app source does contain the Kids Mode entry in the dashboard top bar; this failure is a test-selector failure, not evidence that the Kids screen itself crashed.
- Updated the instrumentation test to use Compose semantics for locating and clicking the Parent dashboard's Kids Mode control, then UiAutomator for the separately launched Kids activity. Added the matching Compose UI test dependencies.
- Verification runs 46242596114 and 46242598182 were automatically started by the commits. Their final result must be checked before claiming the emulator smoke test passes.
- Debug APK assembly is verified, but it is not a signed release APK. Production backend URL, deployment secrets, Razorpay webhook activation, Firebase/FCM configuration and physical-device acceptance remain external release gates.

- The smoke-test selector was further corrected to scroll the Kids screen before checking the Safety Check-In and 20-step setup sections, which are below the initial viewport. Latest verification run 46242705405 (commit 11e51dc85931f0dd55fae8060b41dc05a893f86c) is running; its final outcome is not yet available.
