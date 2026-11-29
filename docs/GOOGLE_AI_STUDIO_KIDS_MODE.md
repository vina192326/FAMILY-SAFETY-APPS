# Google AI Studio — Kids Mode UI starter

This repository now includes a standalone React + Vite Kids Mode web preview at the repository root.

## Import into Google AI Studio

1. Open https://aistudio.google.com/ and select Build mode.
2. In the prompt input, select Add files (+) then Import from GitHub.
3. Connect GitHub if prompted and choose repository vina192326/FAMILY-SAFETY-APPS on branch main.
4. Let AI Studio import the repository and initialize the preview.
5. Review the source in the Code tab. If it asks for a start command, use npm run dev.
6. Continue iterating in AI Studio. Review file changes before syncing them back to GitHub.

Google's current guide: https://ai.google.dev/gemini-api/docs/aistudio-build-mode

## Included screens

- Responsive Kids Mode navigation and overview dashboard.
- Setup progress and 20-step permission/capability checklist.
- Per-capability sharing controls and duration selectors.
- Safety check-in confirmation preview.
- Device status and connection readiness.
- Mobile layout and clear preview-only disclosures.

## Important limitations

This browser preview cannot grant Android OS permissions, collect device location, read app usage, send SOS/check-in messages, generate a real pairing OTP, or activate a Permit. Buttons update local preview state only. No real data is collected or sent.

The native Android implementation remains under app/ and the Kotlin backend remains under backend/. Existing backend APIs require device-token authentication. Do not put device tokens, Owner credentials, Razorpay secrets, database passwords, FCM service-account keys, or any private secret in frontend code or GitHub.

Before real device features can be enabled:
- Deploy a public HTTPS backend.
- Implement a server-side authenticated session for this web interface. Never expose Kids device bearer tokens in browser local storage.
- Connect native Android permissions and services for real OS-level collection.
- Complete payment/Permit verification and push delivery on the backend.
- Test consent, Stop/Start, expiry, offline replay, retention and revocation end to end.

## Local run

    npm install
    npm run dev

Importing the GitHub repository does not publish it publicly. Publishing to Cloud Run is a separate action and may incur Google Cloud charges.
