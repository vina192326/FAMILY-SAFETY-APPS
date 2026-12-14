# Confirmed licensing and mode rules

This document is the authoritative record of the product owner's licensing decisions.

## Parent Mode

- Parent Mode opens directly to the Parent Dashboard. There is no user login, username, email, password, account registration form or general Parent account subscription.
- The Parent installation is free to use. A Permit plan is required only when the Parent attempts to link a particular Kids device.
- Paid Parent linking uses a fresh, one-use, 6-digit OTP generated on the target Kids device. Parent enters the OTP; the backend verifies and consumes it, then opens a short-lived plan session for that exact Parent-Kids pair. Kids does not receive a separate paid-link Approve/Decline request.
- After OTP verification, Parent selects a public plan and completes server-side payment verification. The Permit and device binding are activated atomically; once the Permit is issued, the link is connected automatically.
- Owner can separately use a fresh one-time Kids OTP to issue a free Permit: Owner selects one Parent device, enters the OTP, selects an active plan, and the server issues a free Permit for that exact Parent-Kids pair. Paid Parent OTP verification and Owner free-permit verification are separate server operations.
- Every distinct Parent installation plus Kids installation relationship requires its own Permit. Paid links require a separate verified purchase; Owner may exceptionally issue a free Permit only through the OTP-verified Owner flow.
- Permit duration and expiry apply to that relationship only. Expiry/revocation stops remote access and data collection for that relationship; it does not delete the Kids installation or affect other Parent links. Renewal requires a fresh valid Permit.
- Renewal applies to the same Parent-Kids relationship and must not create a new Parent account.

## Kids Mode

- Kids Mode is completely free and has no login, subscription, Permit, purchase or payment flow.
- Kids displays its Device ID and generates a one-use OTP for Parent paid linking or Owner-issued free Permit verification. Owner controls whether OTPs expire; when enabled, the duration is editable in minutes, hours, days or months. Default is 10 minutes. When disabled, the OTP has no time expiry but remains single-use and is invalidated when a replacement is generated.
- Paid Parent linking does not require a separate Kids Approve/Decline action.
- Never create or assign a Kids-owned Permit. The Permit belongs to the Parent-Kids relationship.
- Each OTP is single-use. Generating a replacement invalidates any previous unconsumed OTP for that Kids device.


- Owner Dashboard includes global Kids OTP expiry settings; changes apply to newly generated OTPs. OTPs already generated retain the expiry value assigned at generation time.

## Owner Dashboard

- Owner has a separate private password entry. The dashboard opens only after the backend verifies the Owner password.
- Owner dashboard access is unlimited, lifetime-free, and requires no Permit, subscription or payment.
- Parent/Kids device credentials must never authenticate Owner routes.
- The Owner password must never be hardcoded in the Android APK or committed as plaintext to Git. Store a BCrypt hash in backend deployment secrets/configuration, use short-lived Owner sessions, rate-limit attempts and audit authentication/admin actions.

## Payment and Permit security

- A plan must be selected for each new Parent-Kids link attempt.
- Manual UPI/bank transfer submissions remain pending until the Owner independently verifies the transaction against their bank/UPI records. Screenshot or UTR alone is not proof.
- Gateway payments are verified server-side; never trust a client success flag.
- Payment approval, Permit creation and activation of the exact Parent-Kids binding must be one atomic, idempotent database transaction.
- Reject duplicate transaction IDs and duplicate activation attempts. Never transfer a Permit between Parent or Kids installations.
- Keep the pairing record on expiry so the Parent can renew the same relationship; enforce expiry on every protected backend operation.
- Parent paid-link OTP verification is rate-limited to 8 attempts per Parent device per 15 minutes. OTP values are stored as hashes and consumed transactionally.

## Required acceptance tests

1. Parent dashboard opens without asking for user credentials.
2. Kids dashboard opens without login or payment and can generate a 6-digit, 10-minute, one-use OTP.
3. A Parent cannot open a paid plan session without a valid Kids OTP.
4. A Parent cannot complete a new Kids link without selecting a plan and successful server-side payment or Owner approval.
5. Paid linking never waits for Kids Approve/Decline; a verified Permit automatically activates the exact Parent-Kids binding.
6. Parent A plus Kids X and Parent B plus Kids X require two separate Permits.
7. Parent A plus Kids X and Parent A plus Kids Y require two separate Permits.
8. Expiry/revocation blocks only the affected Parent-Kids relationship.
9. Kids continues to operate without any Permit purchase.
10. Owner dashboard opens only with valid Owner password; Owner has no paid plan/Permit.
11. Manual payment approval is audited and idempotent; rejected/pending submissions never activate a link.
