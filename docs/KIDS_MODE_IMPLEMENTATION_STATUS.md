# Kids Mode implementation status — 29 Nov 2026

Repository: vina192326/FAMILY-SAFETY-APPS, branch main.
Source review plus successful debug APK CI build on commit `f3b9e1fd2b1f63bc7f38fae85d489efa6d0ed38a` (run `46216886139`). This is not a physical-device acceptance test or a signed release APK.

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
- Production HTTPS backend, PostgreSQL deployment, migrations V006–V012, encryption/token secrets, Razorpay credentials and FCM configuration.
- FCM push delivery for SOS/Check-In (Parent currently polls every 30 seconds while Alerts is open); no push credentials or deployment config exist.
- Secure Parent command queue for any future supported in-app controls; arbitrary device touch/click/swipe remains intentionally unsupported.
- Full location history route visualization and safe places/geofences.
- Full app usage durations/charts and robust foreground-app reporting; Usage Access is optional and Android may return incomplete data.
- Multi-parent invitation/approval, auto-renew mandate, full payment history, exports for all media, and account/device revocation flows.
- Automated Android UI/unit tests, PostgreSQL integration tests, emulator and physical-device acceptance tests, release signing and production APK. Backend expiry-policy unit tests pass; the debug APK build passed on commit `f3b9e1f` (run `46216886139`). Newer server-side permission-enforcement and guardian-approval changes are still being rebuilt.

## Safety boundary
This app does not implement covert Accessibility clicks/swipes, hidden camera/microphone capture, SMS or call-log scraping, arbitrary remote phone calls, silent DND/volume override, or silent full-device lock. Android permissions are granted only on the Kids device by the person using it. Any later remote command must be visible, consent-based, authenticated, limited to the linked device and auditable.
