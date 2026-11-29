# Three-Mode End-to-End Audit — 2026-11-29

Repository: `vina192326/FAMILY-SAFETY-APPS`
Branch: `main`
Audit scope: Android app entry through Kids, Parent and private Owner paths. Source inspection is not a substitute for a real-device/payment/provider acceptance test.

## Required entry behavior

| Mode | Required entry | Source audit |
|---|---|---|
| Kids | No account login, password, subscription or payment for basic Kids use | Kids device bootstrap uses a locally generated installation fingerprint and a device-scoped token; Kids screen creates/rotates its own OTP. |
| Parent | No account login; Parent dashboard opens directly | Parent bootstrap creates a local install identity and stores its bearer token encrypted with Android Keystore. OTP is required only to establish a new Kids relationship. |
| Private Owner | Password required; optional User ID; no public Owner/Admin label | Backend login endpoint and password-rotation endpoint exist. Native Owner login screen, concealed entry and dashboard UI/API are not present in the Android app. |

## Kids Mode — code present, end-to-end acceptance incomplete

Present in source:
- No-login bootstrap and device-scoped token.
- Kids-generated, short-lived pairing OTP and rotation.
- Twenty permission/capability status steps; dangerous/unrelated permissions are explicitly not requested.
- Explicit SOS and Safety Check-In controls.
- Kids access-grant duration/Stop/Start/approval endpoints and local state.
- Visible location foreground service with Stop action, permission checks, background sync and encrypted bounded offline queue.
- Kids-side multi-parent list/heartbeat/disconnect API client methods.

Still incomplete or not accepted:
- The Kids screen does not expose complete per-Parent device management controls for listing/revoking each Parent from the screen.
- Real-time multi-device behavior is heartbeat/background-work based, not an always-on instant channel.
- Live payment/Permit activation is not required for basic Kids use, but paid sharing activation depends on the Parent flow and deployed payment provider.
- Full geofence/safe places, production push delivery, robust route/map history and physical-device OEM/background tests remain incomplete.
- The latest Android smoke test previously failed at the Parent-to-Kids navigation assertion. New tests now check the resumed Kids Activity and Kids screen sections separately; their CI run is pending.

## Parent Mode — no-login foundation, workflow incomplete

Present in source:
- Direct Parent dashboard, no email/password/account login.
- Parent device bootstrap and encrypted token storage.
- Kids OTP validation and server-side plan catalogue.
- Backend Razorpay order creation and payment verification endpoints, including gateway-side captured-payment lookup.
- Parent device list, permission status, telemetry, history, safety events and acknowledgement APIs.
- Parent-side multi-Kids list/heartbeat/disconnect API methods.

Still incomplete or not accepted:
- The native payment screen currently states that payment capture and Permit activation are not integrated in the APK. There is no complete Razorpay checkout → callback → verification → Permit refresh flow in the Android UI.
- No live gateway credentials, registered webhook URL or production backend configuration have been provided.
- Multi-device APIs are not fully surfaced as per-device management controls in the existing screens.
- Child profile CRUD, complete settings, geofences, charts, FCM push and full export/deletion flows are incomplete.
- Several visible detail actions are placeholders that explicitly say no live endpoint is connected.
- No Parent end-to-end UI test or physical-device acceptance test is present.

## Owner Dashboard — backend authentication only

Present in source:
- `POST /v1/private/session` validates BCrypt password hashes and optional configured User ID.
- Generic invalid-credential response and IP-based login throttling.
- Short-lived Owner bearer sessions.
- `POST /v1/private/password` changes password and revokes existing Owner sessions.
- Owner password hashes are provisioned from deployment secret `OWNER_PASSWORD_HASHES`; no Owner password should be stored in the APK or repository.

Still incomplete:
- No Owner login screen, neutral/hidden entry gesture, dashboard UI, dashboard data API, device/Permit/plan management API or Owner-specific tests.
- The original migration included hashes for credentials previously disclosed in chat. Migration V016 retires those legacy hashes and revokes sessions. A fresh BCrypt hash must be provisioned in the deployment secret before Owner login can work in a new database. Do not reuse previously shared passwords.

## Two-way multi-device linking

Implemented in backend source:
- Migration V015 changes the relationship key to `(kids_device_id, parent_device_id)`.
- Parent and Kids can list their linked counterpart devices.
- Each relationship has its own Permit and independent disconnect/revoke API.
- Parent and Kids heartbeat endpoints expose last-seen/online status.
- Binding inserts support renewal/relink of the same pair after revocation/expiry.
- Migration V015 is packaged under Flyway classpath resources.
- Payment webhook binding check now scopes to the Parent–Kids pair rather than blocking every additional Parent for a Kids device.

Acceptance still required:
- Automated database scenario with 1 Kids + 2 Parents and 1 Parent + 2 Kids.
- Verify revoking one relationship leaves the other active.
- Verify expiry, renewal, duplicate webhook and concurrent payment behavior.
- Verify on multiple physical Android devices with real network transitions.

## CI and release evidence

- Backend run `46249083289` for commit `24045d46e0ae8e50ebc6a695cccf5d454fd0d486` passed Kotlin build/tests and automatic Flyway migrations through V015; Docker image step was still running at the time of audit.
- Migration V016 retires legacy Owner password hashes. A new backend CI run is pending to verify all 16 migrations and Docker image.
- Android run `46245897324` built the debug APK, but its emulator smoke test failed at the Kids Mode navigation assertion. Debug APK upload nevertheless succeeded. New navigation/screen tests are pending in current Android CI.
- Backend automated tests currently cover duration expiry, retention preferences and Razorpay webhook signature validation. They do not yet cover Owner login, OTP/payment/Permit integration or multi-device relationship behavior.
- No signed release APK or physical-device test is verified.

## External deployment requirements

- A public HTTPS backend and PostgreSQL deployment are required for remote Parent↔Kids operation.
- A custom domain is not required; a hosting provider's generated HTTPS hostname is sufficient.
- Real Razorpay keys/webhook secret and webhook registration are required before paid Permit activation can be tested.
- FCM credentials are required for push delivery; current Parent alert refresh is polling-based.
- Production Owner login requires a fresh BCrypt hash in `OWNER_PASSWORD_HASHES`, plus normal database/token secrets.
- Release signing requires a signing key held outside the repository.

## Verdict

**NOT COMPLETE.** Kids and Parent no-login entry foundations exist, but the Parent payment/Permit UI path is unfinished; Owner has authentication backend only and no dashboard UI/API; Android emulator acceptance has a failed prior run and pending rerun; production provider and physical-device tests remain outstanding. Do not advertise all three modes as complete until every acceptance item above is verified.
