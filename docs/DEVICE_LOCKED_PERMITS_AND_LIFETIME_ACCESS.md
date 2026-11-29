# Device-locked Plans, Permit Recovery and Lifetime Access

## Scope
This change adds backend-authoritative subscription duration validation, per-Kids-device Permit identity, reinstall-stable device registration, Owner-managed plan creation, and Owner-approved Lifetime Access. It does not redesign the existing Parent/Kids screens.

Parent and Kids remain device-registered without conventional account login. The Parent identity available to the backend is the registered Parent device ID; there is no separate Parent account ID in the current no-login model.

## Paid plans
- Owner-only: `POST /v1/private/subscription/plans` creates a priced plan; `GET /v1/private/subscription/plans` lists plans.
- Owner can configure these requested choices: 1, 2, 6, 12 or 24 hours; 2, 7, 15 or 30 days; 3, 6, 9 or 18 months; 1 or 2 years. Custom durations are also accepted.
- Allowed duration units are MINUTES, HOURS, DAYS, MONTHS and YEARS. The server enforces a minimum of 60 minutes and a maximum of 2 years (730 days / 24 months / 2 years).
- The Parent plan catalogue returns only active, public, non-lifetime plans.
- Amounts are stored in paise; no price is invented or seeded by this change. Owner must configure the amount before the plan becomes purchasable.
- The existing Razorpay order/signature/provider verification remains the only paid Permit issuance path.

## Device lock and recovery
- Permit rows are bound to immutable `kids_device_id` and `parent_device_id`; a database trigger rejects changes to either identity.
- A Permit cannot be transferred to a different Kids device. A new Kids device has a new registration identity and requires its own verified purchase or Owner approval.
- Kids and Parent app bootstrap fingerprints now derive from the Android `ANDROID_ID` with separate app-role namespaces and SHA-256. Existing signed installations update their stored fingerprint through an authenticated identity-refresh endpoint before they are reinstalled.
- Ordinary reinstall on the same Android device and same app signing identity can re-register to the existing server device row and recover its Permit/binding. A factory reset, Android ID change, app-signing identity change, or unavailable Android ID is not guaranteed to recover automatically; it requires a separate verified recovery procedure. IMEI/serial-number collection is not used.
- Server-side `starts_at` and `expires_at` are authoritative. Disconnects do not pause or restart expiry. Expired permits stay expired; reconnect does not reset their clock.
- Lifetime permits have `expires_at=NULL`, are bound to the same Kids and Parent device IDs, and are not renewable.

## Lifetime access
- Parent creates a request with `POST /v1/parent/lifetime-requests` using a valid pairing session.
- Owner reviews pending requests using `GET /v1/private/lifetime-requests`.
- Only an authenticated Owner can approve or reject using:
  - `POST /v1/private/lifetime-requests/{requestId}/approve`
  - `POST /v1/private/lifetime-requests/{requestId}/reject`
- Lifetime plans are non-public, inactive in the purchase catalogue, and excluded from Parent plan display. Their internal placeholder amount is never exposed to Parents and cannot be purchased.
- Parent permit details are available from `GET /v1/parent/permit-status?kidsDeviceId=...`; Lifetime status reports `isLifetime=true`, no expiry and no renewal requirement.
- Public WhatsApp contact is already read from `GET /v1/support/contact`; only Owner-authenticated `/v1/private/settings/support` can change it.

## API additions
- `POST /v1/kids/device-identity`, `POST /v1/parent/device-identity`: authenticated fingerprint upgrade for existing installs.
- `GET/POST /v1/private/subscription/plans`: Owner plan management.
- `POST /v1/parent/lifetime-requests`: request Lifetime review.
- `GET /v1/private/lifetime-requests`: Owner queue.
- Owner approve/reject endpoints listed above.
- `GET /v1/parent/permit-status?kidsDeviceId=...`: activation, expiry, remaining seconds and Lifetime status.
- `GET /v1/parent/permit-renewals`: previous/replacement Permit IDs, plan, paid amount and renewal timestamp.

## Deployment and verification
- Flyway migration V020 is mirrored in the classpath migration directory used by the deployed service.
- CI verifies all 20 migrations, the multi-parent composite keys, and Lifetime schema.
- Production payment verification still requires real Razorpay credentials and a configured webhook secret in the deployment secret manager. No secrets belong in Git or chat.
- Reinstall recovery must be verified on a physical Android device using the same signed APK before claiming end-to-end success. Android ID is stable across ordinary reinstall in the normal Android app-signing scope, but it is not an unforgeable hardware attestation.


## Android app integration update (2026-11-29)
- Parent app now opens Razorpay Checkout using the server-created order ID and configured public Key ID.
- On the Razorpay success callback, the app sends the payment ID and signature to the backend. The backend independently checks HMAC, payment status, amount, currency and order ID before issuing the Permit.
- Payment callback identifiers are retained locally until server verification succeeds. The Parent screen includes a verification retry action so a network delay does not instruct the user to pay again.
- Parent can request Lifetime Access from the verified pairing screen; the app opens the configured WhatsApp support contact with a request message. Lifetime is still absent from the paid plan catalogue and has no public price.
- Parent Child Profile now displays Permit ID/code, plan, activation time, exact expiry/NEVER, status, renewal label and renewal history.
- A password-protected Owner Console was added behind a discreet seven-tap gesture on the existing app title; it can create paid plans, review/approve/reject Lifetime requests, and update the WhatsApp support number. The existing Parent dashboard layout is not redesigned.
- Owner Console password is masked on entry. Owner authentication is still enforced by the backend and requires deployment-configured Owner password hash and TOKEN_PEPPER.

## Remaining release gates
- Android CI must pass after the Razorpay SDK and Owner Console additions; emulator smoke test result must be reviewed.
- Configure Razorpay Key ID/Secret and webhook secret in the deployment secret manager; do not place secrets in source.
- Configure the Owner password hash, optional Owner ID and TOKEN_PEPPER in deployment secrets.
- Set a real HTTPS API base URL at Android build time. A custom domain is not required; the hosting provider HTTPS hostname is sufficient.
- Run sandbox payment/capture/webhook tests, and a physical-device same-signature uninstall/reinstall test. A debug APK build alone does not prove production payment or physical recovery.
