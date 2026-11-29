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
        runCatching { api.flushPendingSync() }
        val permissions = api.uploadPermissions(permissionSnapshot(context))
        val telemetry = collectKidsTelemetry(context, backgroundWorker = true)
        val upload = if (telemetry.length() == 0) JSONObject().put("status", "NO_CONSENTED_DATA")
            else api.uploadTelemetry(Instant.now().toString(), telemetry)
        SyncResult(
            queued = permissions.optString("status") == "QUEUED" || upload.optString("status") == "QUEUED",
            network = telemetry.optString("networkType", "unknown"),
            capturedAt = Instant.now().toString()
        )
    }
}

internal data class SyncResult(val queued: Boolean, val network: String, val capturedAt: String)
