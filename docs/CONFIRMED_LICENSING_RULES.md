# Confirmed licensing and mode rules

This document is the authoritative clarification of the product owner's licensing decisions. If an older README or requirement paragraph conflicts with this file, use these rules for new work and update the older text rather than reviving the previous licensing model.

## Parent Mode

- Parent Mode opens directly to the Parent Dashboard. There is no user login, username, email, password, account-registration form or general Parent account subscription.
- The Parent installation is free to use. A Permit plan is required only when the Parent attempts to link a particular Kids device.
- After a valid Kids OTP is entered, the Parent selects a plan for that exact Parent–Kids relationship and completes payment/verification before the link is activated.
- Every distinct Parent installation + Kids installation relationship requires its own Permit and purchase. One Parent linking another Kids device is a separate purchase. Another Parent linking the same Kids device is also a separate purchase.
- Permit duration and expiry apply to that relationship only. Expiry/revocation blocks the paid remote features for that relationship; it does not delete the Kids installation or force the Kids app to buy anything.
- Renewal applies to the same Parent–Kids relationship and must not create a new Parent account.

## Kids Mode

- Kids Mode is completely free.
- Kids Mode has no login, subscription, Permit, purchase or payment flow.
- Kids generates/displays its short-lived pairing OTP and participates in explicit pairing/consent.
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
