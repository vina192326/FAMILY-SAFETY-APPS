# Owner-controlled Parent access — 20 feature switches

The private Owner Dashboard controls every Parent account independently. Parent Mode remains FREE, UNLIMITED and LIFETIME; these switches control which app modules a Parent account may use, not subscription entitlement.

## Twenty per-Parent switches

1. `PAIRING` — pair a Kids installation with its temporary OTP.
2. `PLANS_PAYMENTS` — view plans and start payment flows for Kids permits.
3. `LIVE_LOCATION` — view live/last-known location when Kids consent and its grant are active.
4. `LOCATION_HISTORY` — view location history when Kids consent and its grant are active.
5. `APP_USAGE` — view app-usage data when Usage Access and the Kids grant are active.
6. `DEVICE_STATUS` — view device health/status.
7. `SAFETY_ALERTS` — receive/view SOS and Check-In events.
8. `DEVICE_MANAGEMENT` — manage linked Kids device access.
9. `SUPPORT` — use the support contact.
10. `MULTI_DEVICE_LINKING` — link supported additional devices.
11. `MULTIPLE_KIDS_MANAGEMENT` — manage more than one linked Kids installation.
12. `BACKGROUND_SYNC` — allow supported background sync/history ingestion.
13. `DEVICE_REPORTS` — view device reports and telemetry fields.
14. `DEVICE_ACTIVITY_HISTORY` — view and delete activity/history records.
15. `PERMISSION_CENTER` — view the Kids-reported 20-row permission/capability snapshot.
16. `FAMILY_DATA_DASHBOARD` — open the Family Data Dashboard.
17. `SAFE_PLACES_GEOFENCE` — reserved access gate for Safe Places and Geofence screens.
18. `ROUTINES_SCREEN_TIME` — reserved access gate for Routines and Screen Time controls.
19. `DATA_EXPORT` — reserved access gate for export/download actions.
20. `GUARDIAN_MANAGEMENT` — reserved access gate for guardian/family management.

The Owner can toggle any one switch, use Allow All Features or Disable All Features, and save the selection for that Parent only. The backend validates feature names and checks the relevant feature gate on protected API routes. Items marked reserved are stored as Owner policy controls but their product screens/APIs are not yet implemented; they must not be presented as working until their own implementation and tests are complete.

## Account-level controls

- **ACTIVE:** Parent account access is enabled, subject to individual feature switches.
- **SUSPENDED:** temporary or indefinite pause. Temporary suspension accepts 1–525600 minutes; after its deadline access resumes only if the account has not otherwise been blocked.
- **BLACKLISTED:** explicit permanent block until an Owner restores the account. The app cannot authenticate the Parent while this status is active.
- **BLOCKED:** legacy block status retained for existing records; Owner can restore it.
- **DELETED:** soft-delete the Parent access record and revoke all permits and Parent↔Kids bindings. A minimal audit tombstone is retained; this is not a physical erasure of every historical database record.

The Owner can set a display name and a 240-character reason/note. Status, feature and deletion actions are written to the Owner audit log. Destructive actions require confirmation.

## Device permission and consent boundary

These Owner switches are app-level access controls. They cannot grant Android OS permissions remotely. Location, Notifications, Usage Access and other device permissions must be granted on the Kids device by its user/guardian through Android runtime prompts or Settings. A Kids-reported permission snapshot is evidence of the device state, not a remote Owner grant. Kids consent, active capability grants, valid device-bound Permit, and fresh permission evidence remain required for protected data collection and viewing.

## Migration

Flyway migration `V030__owner_parent_20_feature_controls_and_blacklist.sql` adds the `BLACKLISTED` account status and expands existing Parent access records to the 20 feature keys while preserving their prior choices.
