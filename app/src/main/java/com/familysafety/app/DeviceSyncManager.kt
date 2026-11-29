package com.familysafety.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant

/** Coordinates the existing encrypted offline outbox with the authenticated Kids API. */
internal class DeviceSyncManager(private val context: Context) {
    suspend fun syncOnce(): SyncResult = withContext(Dispatchers.IO) {
        val api = KidsApi(context)
        // Refresh the existing authenticated device binding before attempting uploads.
        api.reconnect() // Authenticated Kids heartbeat + persistent binding refresh.
        runCatching { api.linkedParentDevices() } // Refresh the complete multi-parent authorization set.
        var flushFailed = false
        runCatching { api.flushPendingSync() }.onFailure { flushFailed = true }
        val permissions = api.uploadPermissions(permissionSnapshot(context))
        val telemetry = collectKidsTelemetry(context, backgroundWorker = true)
        val capturedAt = Instant.now().toString()
        val upload = if (telemetry.length() == 0) JSONObject().put("status", "NO_CONSENTED_DATA")
            else api.uploadTelemetry(capturedAt, telemetry)
        val history = if (KidsAccessGrantStore.active(context, "DEVICE_STATUS") && telemetry.length() > 0)
            api.uploadHistory("TELEMETRY", capturedAt, telemetry)
            else JSONObject().put("status", "NOT_ENABLED")
        SyncResult(
            queued = flushFailed || permissions.optString("status") == "QUEUED" ||
                upload.optString("status") == "QUEUED" || history.optString("status") == "QUEUED",
            network = telemetry.optString("networkType", "unknown"),
            capturedAt = capturedAt
        )
    }
}

internal data class SyncResult(val queued: Boolean, val network: String, val capturedAt: String)
