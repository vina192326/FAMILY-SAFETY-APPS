# Smart Background Engine and Live Session — implementation notes

## Added Kotlin components
- `SmartBackgroundService.kt`: short-lived scheduler bootstrap; it does not keep a hidden process alive.
- `BackgroundMonitoringWorker.kt`: WorkManager periodic (15-minute minimum) and network-constrained retry work.
- `DeviceSyncManager.kt`: reuses the existing authenticated Kids API, permission snapshots, telemetry collector and encrypted offline outbox.
- `KidsModeViewModel.kt`: exposes engine sync state as StateFlow without changing the existing screen layout.
- `TouchSessionManager.kt`: local approval, 1–30 minute expiry and explicit stop for a visible session.
- `ScreenSharingManager.kt`: obtains Android MediaProjection only after the system consent result is returned on the Kids device.
- `LiveTouchControlService.kt`: limited session lifecycle endpoint.
- `RemoteTouchController.kt`: only accepts session-end lifecycle action; it does not inject taps, swipes, keystrokes or Accessibility gestures.

## Integration
- The periodic worker is scheduled when Kids Mode opens and after device reboot.
- It uses Android WorkManager and a connected-network constraint. Android may defer background work because of Doze, battery optimization, force-stop, OEM restrictions or permission revocation.
- Offline telemetry and safety events continue to use the pre-existing encrypted bounded outbox and retry path. A sync is attempted when connectivity returns.
- Existing location updates remain in the already-visible location foreground service and continue to require the Kids device's permissions and active sharing grants.
- No UI layout, colors, buttons or existing screens were changed.

## Platform and release limits
- A 15-minute WorkManager interval is not a live GPS stream. Android background execution is best-effort; continuous location depends on the existing user-visible location foreground service and Android's background-location rules.
- Geofence monitoring and device connection history have not been added as fully working end-to-end features.
- Live screen capture is not a background feature: Android requires a fresh MediaProjection consent dialog on the Kids device. This commit adds the consent-bound manager, not a complete encoded video transport, screen-reflection viewer, WebRTC pipeline or Parent dashboard player.
- Arbitrary remote touch injection is intentionally unsupported. Android accessibility gesture execution would grant broad control over another person's device. The code provides only a bounded, locally approved session lifecycle; the child retains control.
- Firebase Firestore/FCM are not configured in this repository. The existing backend remains the authenticated Kotlin/PostgreSQL API. Firebase project configuration, `google-services.json`, FCM credentials, Firestore security rules and deployed backend endpoints are required before Firebase transport or push delivery can be claimed.
- Multiple child-device data isolation still depends on backend device/guardian authorization; this client-side addition does not create a new multi-device Firestore model.
- No production live status, live screen reflection or real-time touch feature is claimed from this code alone.

## Verification
- Previous Android emulator run `46242705405` assembled the debug APK but failed before the test ran because the Compose UI test dependency had no explicit version. The dependency is now pinned to `1.7.6`.
- The Android lifecycle tests in `KidsBackgroundComponentsTest.kt` cover local session approval/stop and reject remote touch injection. New background/session files and integration require a fresh Android CI run. Do not treat them as verified until the Android build and emulator smoke test pass.
