# Owner-controlled manual payment receiving

## Behaviour
- Owner Console stores exactly one receiving method in `payment_receiving_settings`. Saving another method replaces the active record; deleting it removes the row, so Parent/Public views return `active=false`.
- Supported methods: `UPI`, `GOOGLE_PAY_UPI`, `BANK_ACCOUNT`, `BUSINESS_BANK_ACCOUNT`, and `QR_CODE`.
- QR uploads are restricted to PNG/JPEG/WebP data URIs and 2.5 MB on the server (the Android picker applies a stricter 1.8 MB limit).
- Public read endpoint: `GET /v1/public/payment-receiving`. Parent pairing flow uses `GET /v1/parent/payment-receiving?pairingSessionId=...`, which requires the authenticated Parent device and a valid pairing session.
- Parent submits a transaction/UTR reference with `POST /v1/parent/payment-submissions`. The server snapshots the active receiving method and the selected public plan price, ties the request to the exact Kids device, and prevents duplicate transaction IDs per Parent.
- Owner reviews pending submissions in Owner Console. Approving creates a device-bound Permit and Parent/Kids binding in one database transaction. Rejecting never issues a Permit.
- Lifetime access remains a separate Owner-only approval flow. Razorpay remains an optional legacy checkout fallback when no manual method is active; manual payments do not require Razorpay credentials.

## Owner endpoints
- `GET /v1/private/settings/payment-receiving`
- `POST /v1/private/settings/payment-receiving`
- `DELETE /v1/private/settings/payment-receiving`
- `GET /v1/private/payment-submissions`
- `POST /v1/private/payment-submissions/{submissionId}/approve`
- `POST /v1/private/payment-submissions/{submissionId}/reject`

All Owner endpoints require a valid Owner session. Public/Parent endpoints return only the active receiving method. Payment details are intentionally visible to a Parent selecting a plan; do not store card numbers, passwords, OTPs, or other banking credentials here.

## Operational verification still required
Run backend migration/tests and Android CI after merge. On a staging deployment, configure a test UPI/bank method, submit a test transaction reference, verify that the Parent sees the active details, approve it in Owner Console, and confirm that only the selected Kids device receives the Permit. Also test method replacement, deactivation/deletion, invalid UPI/IFSC, duplicate transaction IDs, expired pairing sessions, and QR upload size/type rejection. Manual verification means an Owner must independently confirm the transfer in their bank/UPI statement; a submitted transaction reference alone is not proof of payment.
