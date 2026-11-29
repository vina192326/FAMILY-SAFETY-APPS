# Owner Master Access Control

This feature is available only from the private Owner Dashboard. The public Parent UI and Kids Mode do not expose Owner controls.

## Parent account controls

Owner can list Parent device accounts, edit the Owner-assigned display name, set account status to ACTIVE, SUSPENDED, BLOCKED, or DELETED, restore/unblock an account, configure Parent feature flags, and review audit history.

- Temporary suspension uses `suspended_until`; Parent authentication resumes automatically after expiry.
- BLOCKED and DELETED require explicit confirmation.
- Delete is a reversible Owner soft-delete: Parent authentication is denied, all linked bindings and permits are revoked, and Owner can restore the Parent account. Restored accounts must pair Kids devices and obtain permits again.
- Parent Account ID currently maps to the Parent device UUID because the existing app schema has no separate email/username account identity.

## Parent feature flags

The current backend-enforced feature keys are:

- `PAIRING`
- `PLANS_PAYMENTS`
- `LIVE_LOCATION`
- `LOCATION_HISTORY`
- `APP_USAGE`
- `DEVICE_STATUS`
- `SAFETY_ALERTS`
- `DEVICE_MANAGEMENT`
- `SUPPORT`
- `MULTI_DEVICE_LINKING`
- `MULTIPLE_KIDS_MANAGEMENT`
- `BACKGROUND_SYNC`
- `DEVICE_REPORTS`
- `DEVICE_ACTIVITY_HISTORY`

These flags apply to both Free and Paid Parent accounts. Backend request handlers enforce the corresponding flags; telemetry/history payload fields are filtered by the Parent and Parent-Kids device settings.

## Individual Kids device controls

Controls are scoped to a specific Parent–Kids pair in `parent_kids_device_controls`. ACTIVE, SUSPENDED, BLOCKED and REMOVED states are supported. Feature controls are scoped to that pair. Removing one pair revokes only its binding and permit; it does not revoke other Parent links for the same Kids device.

The current per-device feature keys are `LIVE_LOCATION`, `LOCATION_HISTORY`, `APP_USAGE`, `DEVICE_STATUS`, `SAFETY_ALERTS`, `BACKGROUND_SYNC`, `DEVICE_REPORTS`, and `DEVICE_ACTIVITY_HISTORY`.

## Free access

Owner-issued non-lifetime permits can be granted, listed, revoked/deactivated, reactivated before expiry, and extended. Grant, activate, revoke and extend actions are written to `owner_access_audit`. Feature access is controlled by the same Parent and Parent-Kids feature settings.

## Audit

`owner_access_audit` records the Owner action, target type, Parent/Kids IDs, details and timestamp. The Owner-only audit endpoint returns the latest 500 actions, optionally filtered by Parent device ID.

## Migrations

- V023: Parent account access controls
- V024: Owner access audit
- V025: per-Parent Kids device controls
- V026: Parent display name and timed suspension
- V027: additional multi-device and background sync feature keys
- V028: per-device background sync
- V029: device reports and activity history feature keys

## Not implemented in this repository

Live Screen Sharing and Geofence have no production service/API in the current app, so no functional Owner toggle is advertised for them. Arbitrary Remote Touch Control is intentionally not implemented; the app does not provide covert or unrestricted remote clicks/swipes. These require separate consent-based product design and native/backend implementation before Owner controls can be meaningfully enabled.
