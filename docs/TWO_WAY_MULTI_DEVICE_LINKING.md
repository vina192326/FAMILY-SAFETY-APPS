# Two-Way Multi-Device Linking

This feature keeps the existing screens unchanged and exposes per-installation link management through authenticated APIs.

## Relationship model

- One Kids installation may have multiple Parent installations.
- One Parent installation may have multiple Kids installations.
- Every installation has its own server-generated UUID and bearer token.
- Each Parent–Kids relationship has its own verified Permit and revocation state.
- Reconnecting an already authorized installation does not require entering the pairing OTP again.
- Adding a new Parent to a Kids installation still requires that Kids installation's current one-time OTP; the OTP is consumed once and is not a recurring login code.
- Expiring a Permit stops protected data access but does not silently erase the relationship. A Parent or Kids installation can explicitly revoke its own relationship.

## Authenticated endpoints

| Endpoint | Role | Purpose |
|---|---|---|
| GET /v1/parent/device-links | Parent | List all linked Kids devices, per-device status and last-seen time |
| DELETE /v1/parent/device-links/{kidsDeviceId} | Parent | Revoke only this Parent-to-Kids relationship |
| GET /v1/kids/device-links | Kids | List all authorized Parent devices, per-device status and last-seen time |
| DELETE /v1/kids/device-links/{parentDeviceId} | Kids | Revoke only the selected Parent relationship |
| POST /v1/parent/heartbeat | Parent | Update this Parent installation's last-seen timestamp |
| POST /v1/kids/heartbeat | Kids | Update this Kids installation's last-seen timestamp |

The Kids reconnect endpoint also updates last-seen time and retains the existing device binding. Android Kids background synchronization refreshes the full Parent-link set. Parent Mode sends a foreground heartbeat every 60 seconds.

## Online status

The API marks a device online when its authenticated last-seen timestamp is within 20 minutes. This accommodates Android background scheduling limits; it is not a persistent socket or guaranteed instantaneous push channel.

## Database

Migration V015 changes the binding primary key from Kids-only to the pair (kids_device_id, parent_device_id). Permit IDs remain unique, so each relationship can be revoked independently.

## Deployment

No custom domain is required. Apply Flyway migrations on the deployed PostgreSQL backend and use the provider's HTTPS hostname as API_BASE_URL. The app's current UI is not redesigned by this feature.
