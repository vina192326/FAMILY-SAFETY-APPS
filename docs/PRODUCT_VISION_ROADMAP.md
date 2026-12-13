# FAMILY-SAFETY-APPS — Product Vision & Future Roadmap

## Product vision

Build one transparent, consent-based Android family safety and device-management application with two primary experiences:

- **Parent Mode — Remote Controller:** manage an authorized family, multiple Kids devices, multiple Parent devices, device status, permissions, alerts and supported remote sessions.
- **Kids Mode — Remote Device:** identify the device, show every linked Parent, manage consent and permissions, report status, and provide clear controls to pause, disconnect or revoke access.

The private Owner console remains an administrative product-management surface; it is not a third monitoring role and must not bypass device-owner consent.

This document records the requested future direction. It is a roadmap, not a claim that every item is already implemented.

## Product principles

1. Real features only: no fake online indicators, simulated remote-control buttons, or placeholder success states.
2. Consent before capability: sensitive collection or control requires an explicit, understandable action on the Kids device and a visible active-session indicator.
3. Least privilege: each Parent, device, feature and session receives only the minimum required capability.
4. Revocable by design: Kids user/guardian can revoke a Parent, a device link, a permission or an active session at any time.
5. Resilient, not secretly persistent: reconnect after temporary network loss and reboot where Android permits; never hide the app or bypass OS controls.
6. Auditable: record pairing, approvals, permission changes, session starts/stops, unpairing and Owner actions.
7. Honest offline behavior: show last-seen time and cached last-known data while offline; never imply that a disconnected device can receive or execute a live command.

## Multi-device relationship model

Support a many-to-many family graph:

- One Kids installation can be linked to multiple Parent installations.
- One Parent installation can manage multiple Kids installations.
- A family may contain multiple guardians with roles such as Primary Guardian, Guardian, and View-only.
- Each relationship has its own status, approved capabilities, creation time, last-used time and revocation record.
- A Parent's access to one Kids device must not automatically grant access to another Kids device.
- A Kids device can see all linked Parent devices and revoke a specific Parent relationship.

Suggested server entities (names are conceptual and can be adapted to the existing schema):

- users/accounts
- devices (immutable device UUID, role, public display name, platform/version, created/last-seen)
- families
- family_memberships (user/device, role, status)
- device_links (parent_device_id, kids_device_id, approved_by, status, paired_at, revoked_at)
- pairing_challenges (hashed one-time code, expiry, attempts, consumed_at)
- capability_grants (link/device, capability, scope, consent evidence, status, expiry)
- device_presence (online lease, last_seen, network/app version; never store raw secrets)
- remote_sessions (session type, participants, consent, start/end, audit metadata)
- audit_events and push_tokens

Enforce uniqueness and authorization in the backend/database, not only in Android UI. Use transaction-safe pairing and revocation. Do not use a permanent reusable pairing code.

## Secure pairing and authentication

1. Generate a cryptographically random installation UUID and device key pair on first setup; keep private keys in Android Keystore.
2. Parent requests a pairing challenge. Server issues a short-lived, single-use code/QR/deep link bound to the intended family and Kids device.
3. Kids device displays the requesting Parent identity and requested access. The Kids user/guardian explicitly approves or rejects.
4. Exchange the challenge for short-lived, device-bound access/refresh credentials. Store tokens encrypted; rotate and revoke them server-side.
5. Apply rate limits, attempt throttling, expiry, replay protection and audit events.
6. For additional Parents, require an existing Primary Guardian's approval or an explicit Kids-device approval according to family policy.
7. Unpair/revoke invalidates server credentials and grants immediately. If the target device is offline, revocation is enforced at its next contact; the server must deny all new requests immediately.

A device UUID identifies an installation; it is not an authentication secret. Do not rely on IMEI, phone number, MAC address or other changeable/restricted hardware identifiers.

## Connectivity and background reliability

Target behavior:

- HTTPS APIs for durable operations.
- Authenticated WebSocket for live status, commands and acknowledgements while the app is active/allowed.
- Firebase Cloud Messaging for wake-up hints and notifications, not as a guaranteed always-on command channel.
- WorkManager for deferrable, retryable sync and reconciliation.
- Foreground service only for user-visible, currently active work that meets Android foreground-service type and policy requirements.
- Boot receiver may schedule eligible recovery work after reboot; it cannot guarantee unrestricted background execution.
- Exponential backoff with jitter, network-change detection, token refresh, heartbeat/lease expiry and idempotent reconnect.
- Presence states: Online, Connecting, Offline, Permission needed, App restricted and Last seen. Derive Online from a fresh server heartbeat/lease, not from a stale local flag.

Android may stop background work due to Doze, battery optimization, OEM task killers, force-stop, revoked permissions or restricted app standby. Force-stop generally prevents automatic restart until the user launches the app. A powered-off device cannot be remotely awakened. Explain these states in-app rather than promising uninterrupted 24/7 operation.

## Recommended service architecture

Keep the current HTTPS backend and PostgreSQL as the authoritative source for accounts, device links, permissions, billing/permits and audit history. Introduce Firebase components where they add value:

- Firebase Authentication: optional identity provider/sign-in federation, mapped to the existing backend account model. Do not create two independent sources of account authorization.
- Firebase Cloud Messaging: push notifications and best-effort wake-up hints.
- Firestore or Realtime Database: ephemeral presence and WebRTC signaling only, with strict per-family/device security rules and short TTL cleanup. Never trust client-written online=true as authoritative.
- Secure WebSocket: authenticated real-time application channel, scoped to the authorized device links.
- WebRTC: encrypted peer media transport for an explicitly approved live session; use TURN relay for restrictive NAT/mobile networks. Signaling authorizes the session but does not itself grant camera/microphone/screen consent.
- PostgreSQL: canonical relational state and transactional multi-device access control.
- FCM + backend outbox: reliable event notification pattern; push delivery is best-effort and must not be treated as proof of execution.

Do not add Firebase until environment configuration, security rules, token verification, emulator tests and a migration/rollback plan are ready. Keep secrets out of APKs and source control.

## Parent dashboard

- Family overview and multiple Kids devices, searchable/filterable.
- Multiple Parent/guardian device list and role management.
- Device identity, model, app version, battery (when reported), online state and last-seen time.
- Per-Kids connection and permission status; no cross-device privilege inheritance.
- Pair, approve, unpair, revoke and rename flows.
- Connection/session history and auditable notifications.
- Last-known data clearly labeled with timestamp.
- Remote actions only when that exact capability is granted and device is reachable.

## Kids dashboard

- List of all linked Parents/guardians with identity, role and link date.
- Pending pairing requests with requested scope and explicit approve/reject.
- Per-Parent and per-feature consent controls.
- Current connection state and last successful sync.
- Active session indicator with a clear Stop button.
- Start/stop eligible background sharing and sync.
- Revoke one Parent, revoke all Parent links, or uninstall; explain server-side consequences.
- Permission rationale, Android Settings shortcut and current permission evidence.
- Privacy/security event history.

## Capability and permission model

The requested 20 rows should be implemented as capabilities, not as a promise that Android lets the Owner remotely toggle OS permissions. Separate app policy from OS-granted permission state.

| Capability | Correct implementation boundary |
|---|---|
| 1. Parent Full Access | Server-side role and per-device grant; never bypass Kids consent |
| 2. Kids Remote Access | Per-link access grant and Kids-side visibility |
| 3. Touch Control | Only supported, explicitly approved interaction; Android has no general silent remote-touch API |
| 4. Background Access | User-visible eligible background work and Android restrictions |
| 5. Screen Access | Session-specific consent and supported Android APIs |
| 6. Screen Sharing | MediaProjection consent for each session; persistent visible notification |
| 7. Offline Access | Read-only cached/last-known information; no live remote commands while offline |
| 8. Online Access | Authenticated connection and presence state |
| 9. Remote Connection | Per-device authorization, secure transport and revocation |
| 10. Persistent Connection | Persistent link record plus best-effort reconnect, not guaranteed always-on execution |
| 11. Auto Start on Boot | Eligible boot recovery work subject to Android/OEM limits |
| 12. Accessibility Access | User manually enables in Settings; only narrow, disclosed accessibility purpose |
| 13. Notification Access | User manually grants special access; disclose exactly what is read and why |
| 14. Microphone Access | Runtime permission and explicit active-session consent/indicator |
| 15. Camera Access | Runtime permission and explicit active-session consent/indicator |
| 16. File and Storage Access | Scoped Storage / Storage Access Framework; request only necessary files |
| 17. Location Access | Runtime/background permission as applicable, foreground notification and clear sharing state |
| 18. Device Management Access | Device Admin / managed-device APIs only for eligible disclosed policies; not covert control |
| 19. Battery Optimization Management | Explain the setting and let the user open Android settings; do not silently change it |
| 20. Background Internet Synchronization | WorkManager/eligible foreground work, constraints and retry policy |

The UI should show three separate facts for each row: Owner policy (Allowed/Blocked), Android permission (Granted/Not granted/Not applicable) and Kids consent (Granted/Revoked/Not requested). A feature is usable only when all required gates pass. Owner policy cannot grant Android permission or override a Kids user's revocation.

## Privacy and security controls

- TLS for all network traffic; modern encrypted WebRTC media.
- Device-bound tokens, key rotation, short-lived access tokens and server-side revocation.
- Encrypt sensitive local tokens/data with Android Keystore-backed keys.
- Strict authorization on every API, WebSocket topic, Firestore path and media-session request.
- No broad family-wide access by default; enforce link-specific and capability-specific checks.
- Visible notification/indicator during location, microphone, camera or screen sharing.
- Explicit session start/stop, consent timestamp, purpose and audit trail.
- Rate limits, abuse detection, replay protection, secure logging and retention/deletion policy.
- Never collect contacts, messages, files, audio, video or screen content unless the exact feature is disclosed, necessary, separately consented and legally/policy compliant.
- Provide privacy policy, data export/deletion workflow and guardian dispute/recovery process.

## Delivery roadmap and acceptance gates

### Phase 0 — Foundation and truthful status
- Document the current implementation inventory and identify existing API/schema reuse.
- Add a capability registry and separate Owner policy / Android permission / Kids consent states.
- Add explicit Online/Offline/Last Seen semantics and UI labels.
- Add integration tests proving denied/revoked grants block APIs.

Gate: no UI control claims a capability works unless a real backend/Android implementation and test exist.

### Phase 1 — Multi-device identity and pairing
- Device registration, UUID/key identity, QR + one-time pairing code.
- Many-to-many Parent↔Kids link schema and migration.
- Guardian roles, invitation approval, duplicate/replay/rate-limit protections.
- Link list, unlink one Parent, revoke all, audit log.

Gate: automated tests for one-to-many and many-to-many, unauthorized Parent denial, code expiry/replay, concurrent pairing and revocation.

### Phase 2 — Presence and resilient synchronization
- Heartbeat/lease, last-seen, online/offline transitions.
- WebSocket presence/events, FCM notification, WorkManager sync/retry.
- Boot recovery where permitted; OEM/battery restriction guidance.
- Connection history and reconnect integration tests.

Gate: tests for network loss/recovery, app process death, reboot, stale lease and token revocation. Document force-stop and powered-off limitations.

### Phase 3 — Permission center and safety events
- Implement capability registry end-to-end.
- Kids-side permission rationale, Android system prompts/settings and consent ledger.
- SOS/Check-In event delivery, FCM notification and audit history.
- Per-Parent and per-Kids scoping.

Gate: permission denial, revocation and multi-guardian access tests on real Android devices.

### Phase 4 — Approved real-time sessions
- Start with a narrowly scoped screen-sharing session using MediaProjection.
- Add WebRTC signaling, TURN, session authorization, visible notification and Stop control.
- Add camera/microphone only as separate opt-in session types.
- Do not implement unrestricted remote touch control; investigate only Android-supported, policy-compliant managed-device use cases.

Gate: every session requires fresh consent, shows a visible indicator, stops on revoke/disconnect and leaves an audit record.

### Phase 5 — Production hardening and release
- Firebase project setup, security rules, FCM credentials and backend token verification.
- HTTPS production deployment, database backups/migrations, monitoring and incident response.
- Privacy/legal review, Play policy review, accessibility and localization.
- Test Android 10 through current supported releases across Pixel and major OEM devices, Wi-Fi/mobile data, battery saver, reboot, screen lock and force-stop.
- Generate signed release APK/AAB only after secrets and signing keys are securely configured.

Gate: reproducible CI, API/integration/security tests, physical-device matrix, documented limitations and rollback plan.

## Release deliverables

- Android source and backend source.
- Database migrations and environment variable reference.
- Firebase project setup and security rules.
- Android permission manifest and per-permission rationale.
- Local/debug build instructions and CI-produced debug APK.
- Signed release APK/AAB only after the owner supplies a secure signing configuration.
- Test plan, device compatibility results, privacy policy and known-limitations document.

## Current implementation versus roadmap

Existing code and PRs must be checked before each phase. The current Owner Parent access work includes 20 app-level feature switches, but Safe Places/Geofence, Routines/Screen Time, Data Export and Guardian Management are future gates until their screens/APIs are built. Existing Kids permission snapshots do not remotely grant Android permissions. The requested multi-Parent/multi-Kids graph, Firebase presence/signaling, WebSocket sessions and WebRTC media are roadmap work until their full end-to-end implementation and tests are merged.


## Kids low-disturbance notification policy

The Kids experience should be quiet by default without concealing sensitive activity or bypassing Android privacy controls.

- Keep one low-importance, ongoing notification for the app's persistent family-safety/background connection when Android requires a foreground-service notification. Use the clear label **“Family Suraksha ON”**; do not use sound, vibration, heads-up display or repeated reminders for routine heartbeats, reconnect attempts, syncs or ordinary status refreshes.
- When an explicitly approved Touch Control session is active, update that same ongoing notification to **“Family Suraksha ON · Touch Control Active”** and provide a clear Stop action. Do not create duplicate notifications for each heartbeat or command.
- If Touch Control is not active, do not imply that it is active. The ongoing connection notification must not be used to disguise camera, microphone, screen capture or location collection.
- Pairing requests, permission requests and other actions that require a Kids-device decision must remain visible and understandable. They may be grouped or delivered quietly where Android permits, but must not be silently approved, hidden, or made impossible to review.
- Camera, microphone, screen capture and location sessions must have their own accurate, visible in-app/session state and any Android-required system indicators or foreground-service notification. Never suppress Android privacy indicators, runtime permission dialogs, MediaProjection consent, or OS notifications required by platform policy.
- Respect the user's Android notification settings. If notification permission is denied or the user disables the channel, show the resulting limitation in the app; do not claim guaranteed persistent background operation.
- Use a dedicated low-importance notification channel for routine connection status and separate appropriately important channels for genuine safety alerts or decisions. Do not downgrade urgent SOS/safety alerts merely to achieve a quiet experience.
- Acceptance tests: routine sync/reconnect produces no repeated alerts; exactly one ongoing connection notification is maintained when required; Touch Control updates that notification and Stop ends the session; sensitive session indicators remain visible; permission denial/revocation is respected; Android 10+ behavior is verified on physical devices.

This is a product requirement, not yet proof that the notification behavior is implemented. Implementation must audit all notification producers and foreground services, consolidate routine status into one channel/notification, and pass the acceptance tests above.
