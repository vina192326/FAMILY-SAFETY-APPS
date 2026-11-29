# Kids Access Duration & Approval Settings

Status: SPECIFICATION COMMITTED — Android UI, API, persistence and end-to-end tests remain to be implemented.

## User experience
Add a Kids Settings screen named "Access & Sharing Duration". It lists each separately controllable data capability with:
- what is shared and why;
- current state (off, awaiting guardian approval, active, expiring, expired, revoked);
- selected duration and exact local expiry time;
- a duration picker;
- Approve / Request guardian approval / Stop sharing actions.

Duration choices:
- 1 hour, 2 hours, 6 hours, 12 hours;
- 1 day, 2 days, 7 days;
- 1 month, 2 months, 3 months, 6 months;
- 1 year, 2 years;
- Lifetime (no scheduled expiry, but always revocable).

### Lifetime change, Stop/Start, and persistent device pairing
- Lifetime is an active sharing duration, not a permanent lock. The child can change a Lifetime grant to any supported shorter duration at any time. The server must atomically replace the duration and calculate the new expiry from the change time; the old Lifetime state must no longer authorize collection.
- Each capability has one clear toggle control: while active it reads **Stop**; after stopping it reads **Start**. Stop immediately changes that capability's app-level grant to stopped/revoked, blocks new collection and uploads for that capability, and records who stopped it and when. It must not silently unlink the device, delete the pairing, or revoke the separate device Permit.
- Start re-enables only the selected capability after the child confirms the current duration and all required guardian approvals and Android OS permissions are valid. If an OS permission is missing, show the required Android Settings/request flow and keep the capability stopped until permission is actually granted. Start must not silently grant OS permissions.
- A stopped capability stays stopped across app restart, reboot, offline/online transitions, and background/foreground changes. It must not auto-start merely because the device reconnects. A deliberate Start action is required.
- Keep the Parent–Kids device binding persistent independently of capability sharing state. Do not impose an automatic pairing/connection expiry solely because a capability was stopped or its sharing duration expired. Reconnect using the existing valid binding without a new OTP while the app installation/device identity and server-side binding remain valid; a reinstall, cleared app data, explicit unlink/revoke, device replacement, or security action may require re-pairing.
- “Link remains forever while both apps are installed” is a product goal, not a guarantee of continuous network reachability. Offline devices cannot communicate until connectivity returns; Android may stop processes or services. Show Connected / Offline / Last seen accurately. A data-sharing Stop must never be presented as Unpair/Disconnect.
- Stop/Start controls are per capability. A global Stop All may be added only with clear confirmation and a separate Start All action; it must not change device pairing.


Allow a different duration for each capability, rather than one blanket grant for every permission. Capabilities include location sharing, app-usage summary, device status/telemetry, location history, and safety notifications. Never bundle camera, microphone, SMS, contacts, call logs, accessibility remote control, screen capture, or arbitrary device control into this feature; those are not requested or necessary for the current product.

## Approval and safeguards
- The child can see, choose, request, approve where age-appropriate, pause, and revoke sharing from the Kids app.
- For sensitive or legally guardian-controlled processing, a guardian must separately approve; the child's UI must clearly show "Waiting for parent approval" until then. Do not bypass parental-consent requirements.
- The parent cannot silently enable a permission the Android OS has not granted. Runtime permission must be granted on the Kids device through Android's system UI.
- A grant is a time-limited app-level sharing authorization, not a promise that Android will keep a service alive. The OS or device user can revoke permissions, stop the app, disable connectivity, or apply battery restrictions at any time.
- Lifetime means no scheduled expiry for that app-level sharing choice. It does not mean irrevocable, hidden, guaranteed 24/7 background operation, or override of Android permission controls.
- Display an always-visible status/notification while background location sharing is active, with a Stop control. Re-check runtime permission and service state on app resume, before collection, and after reboot.
- No secret camera/microphone capture, SMS/call-log scraping, hidden overlays, or remote tapping/swiping.

## Backend model
Persist one row per (kids_device_id, capability), with:
- grant_id, kids_device_id, capability, selected_duration_code;
- child_decision, guardian_decision and their timestamps;
- Android permission snapshot (granted/denied/last_checked_at);
- granted_at, expires_at nullable for lifetime, revoked_at;
- created_at, updated_at, version for optimistic concurrency.

Use server UTC time. Duration calculations:
- hours/days use exact elapsed durations;
- month/year use calendar arithmetic in UTC with documented end-of-month behavior;
- lifetime has expires_at = NULL.
Reject unsupported duration/capability combinations. Enforce device ownership and role authorization on every request. A grant cannot change Android runtime permission state.

Suggested endpoints:
- GET /v1/kids/access-grants
- PUT /v1/kids/access-grants/{capability}
- POST /v1/kids/access-grants/{capability}/request-guardian-approval
- POST /v1/parent/access-grants/{grantId}/approve
- POST /v1/kids/access-grants/{grantId}/revoke
- POST /v1/kids/permissions/snapshot

Expiry worker marks grants expired and stops app-level collection where possible; it does not claim to revoke OS permission. Repeated approvals are idempotent. Stop/Start and duration changes must be authenticated, versioned, idempotent where practical, and audited. The collection/upload authorization check must reject stopped, revoked, expired, unapproved, or OS-permission-denied grants. Device pairing/Permit validity is checked independently and is not changed by a capability Stop.

## Acceptance tests
1. Every duration choice stores the correct server expiry.
2. Lifetime stores null expiry and remains revocable.
3. Child can revoke immediately; API denies subsequent collection.
4. Guardian-required capability remains pending until guardian approves.
5. OS permission denied/revoked blocks collection even if the app-level grant is active.
6. App restart, reboot, offline/online and foreground/background transitions re-check actual permission/service status.
7. Expired grants cannot upload or retrieve new data.
8. One child's grant never authorizes another Kids device.
9. UI displays selected duration, expiry and actual Android permission status separately.
10. No false claim of uninterrupted 24-hour/lifetime Android access.
11. A Lifetime grant can be changed to a shorter duration and the new expiry is enforced.
12. Stop blocks further collection/upload for that capability and survives restart/reboot/offline transitions.
13. Stop does not unlink the Kids device, expire its valid Permit, or force a new OTP.
14. Start is shown after Stop and works only after fresh child confirmation, guardian approval if required, and actual Android permission validation.
15. Expired/stopped capabilities do not auto-start on reconnect; the persistent device binding can reconnect independently.
16. Device status distinguishes paired/bound from online/offline and displays last-seen time.
