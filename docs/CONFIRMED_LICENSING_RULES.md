# Confirmed licensing and mode rules

This document is the authoritative clarification of the product owner's licensing decisions. If an older README or requirement paragraph conflicts with this file, use these rules for new work and update the older text rather than reviving the previous licensing model.

## Parent Mode

- Parent Mode opens directly to the Parent Dashboard. There is no user login, username, email, password, account-registration form or general Parent account subscription.
- The Parent installation is free to use. A Permit plan is required only when the Parent attempts to link a particular Kids device.
- Paid Parent checkout uses the Kids Device ID and a Kids-side explicit approve/decline request; no OTP or Owner verification is required. After Kids approves, Parent selects a public plan and completes server-side payment verification.
- Owner OTP verification is exclusively for Owner-issued free Permits. Owner selects one Parent device, enters a fresh one-time Kids OTP, selects an active plan, and the server issues a free Permit for that exact Parent–Kids pair. The plan duration sets the Permit expiry.
- Every distinct Parent installation + Kids installation relationship requires its own Permit. Paid links require a separate verified purchase; Owner may exceptionally issue a free Permit only through the OTP-verified Owner flow. Each additional Parent–Kids pair is a separate relationship.
- Permit duration and expiry apply to that relationship only. Expiry/revocation stops remote access and data collection for that relationship; it does not delete the Kids installation or affect other Parent links. Renewal requires a fresh valid Permit.
- Renewal applies to the same Parent–Kids relationship and must not create a new Parent account.

## Kids Mode

- Kids Mode is completely free.
- Kids Mode has no login, subscription, Permit, purchase or payment flow.
- Kids displays its Device ID for paid-link requests and explicitly approves or declines each Parent request. Kids generates a short-lived, one-use OTP only when Owner is issuing a free Permit; paid plan checkout never uses that OTP.
- Never create or assign a Kids-owned Permit. The Permit belongs to the Parent–Kids relationship.

## Owner Dashboard

- Owner has a separate private password entry. The dashboard opens only after the backend verifies the Owner password.
- Owner dashboard access is unlimited, lifetime-free, and requires no Permit, subscription or payment.
- Parent/Kids device credentials must never authenticate Owner routes.
- The Owner password must never be hardcoded in the Android APK or committed as plaintext to Git. Store a BCrypt hash in backend deployment secrets/configuration, use short-lived Owner sessions, rate-limit attempts and audit authentication/admin actions.

## Payment and Permit security

- A plan must be selected for each new Parent–Kids link attempt.
- Manual UPI/bank transfer submissions remain pending until the Owner independently verifies the transaction against their bank/UPI records. Screenshot or UTR alone is not proof.
- Gateway payments are verified server-side; never trust a client success flag.
- Payment approval, Permit creation and activation of the exact Parent–Kids binding must be one atomic, idempotent database transaction.
- Reject duplicate transaction IDs and duplicate activation attempts. Never transfer a Permit between Parent or Kids installations.
- Keep the pairing record on expiry so the Parent can renew the same relationship; enforce expiry on every protected backend operation.

## Required acceptance tests

1. Parent dashboard opens without asking for user credentials.
2. Kids dashboard opens without login or payment and can generate an OTP.
3. A Parent cannot complete a new Kids link without selecting a plan and successful server-side payment/Owner approval.
4. Parent A + Kids X and Parent B + Kids X require two separate Permits.
5. Parent A + Kids X and Parent A + Kids Y require two separate Permits.
6. Expiry/revocation blocks only the affected Parent–Kids relationship.
7. Kids continues to operate without any Permit purchase.
8. Owner dashboard opens only with valid Owner password; Owner has no paid plan/Permit.
9. Manual payment approval is audited and idempotent; rejected/pending submissions never activate a link.
