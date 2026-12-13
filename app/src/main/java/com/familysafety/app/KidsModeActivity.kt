package com.familysafety.app

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.BroadcastReceiver
import android.app.PendingIntent
import android.content.Intent
import android.app.Service
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.IBinder
import android.os.Looper
import android.location.Location
import android.location.LocationListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

// Pairing reconnect is checked separately from subscription and sharing grants.
class KidsModeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KidsSyncScheduler.schedulePeriodic(this)
        BackgroundMonitoringWorker.schedule(this)
        BackgroundMonitoringWorker.runWhenConnected(this)
        setContent { KidsModeScreen(KidsApi(this)) }
    }

    override fun onResume() {
        super.onResume()
        KidsSyncScheduler.enqueue(this)
        lifecycleScope.launch {
            runCatching { KidsApi(this@KidsModeActivity).uploadPermissions(permissionSnapshot(this@KidsModeActivity)) }
        }
    }
}

private data class KidsPermissionStep(
    val key: String,
    val title: String,
    val reason: String,
    val action: String,
    val runtimePermission: String? = null,
    val requiredForCore: Boolean = false
)

private val kidsPermissionSteps = listOf(
    KidsPermissionStep("LOCATION_FOREGROUND", "Location while using the app", "Shares the Kids phone's location with linked guardians when location sharing is enabled.", "runtime", Manifest.permission.ACCESS_FINE_LOCATION, true),
    KidsPermissionStep("LOCATION_BACKGROUND", "Background location", "Allows opted-in family location updates while the Kids app is not open. Android may require a separate Settings confirmation.", "background"),
    KidsPermissionStep("NOTIFICATIONS", "Notifications", "Shows pairing status, guardian requests, safety notices and visible device-control requests.", "runtime", if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null, true),
    KidsPermissionStep("USAGE_ACCESS", "App usage summary", "Optional app-time summary. Android opens its special Usage Access settings; the child can decline.", "usage"),
    KidsPermissionStep("ACCESSIBILITY_CONTROL", "Accessibility service", "Not requested. Remote clicking, swiping or reading other apps is not part of this app's supported controls.", "skip"),
    KidsPermissionStep("CAMERA", "Camera", "Not requested. Family Safety does not secretly access or capture camera images.", "skip"),
    KidsPermissionStep("MICROPHONE", "Microphone", "Not requested. Family Safety does not record ambient audio or calls.", "skip"),
    KidsPermissionStep("CONTACTS", "Contacts", "Not requested. Contacts are not needed for location, safety check-ins or device status.", "skip"),
    KidsPermissionStep("CALL_LOGS", "Call logs", "Not requested. Call-history scraping is not part of this app.", "skip"),
    KidsPermissionStep("PHONE_STATE", "Phone state", "Not requested unless a separately disclosed phone feature is added.", "skip"),
    KidsPermissionStep("SMS", "SMS", "Not requested. Messages and OTPs are not read.", "skip"),
    KidsPermissionStep("PHOTOS_MEDIA", "Photos and media", "Not requested. No photo or media collection is required for core safety features.", "skip"),
    KidsPermissionStep("FILES", "Files", "Not requested. The app does not scan personal files.", "skip"),
    KidsPermissionStep("BLUETOOTH_NEARBY", "Bluetooth nearby devices", "Not required for current location, check-in and device-status features.", "skip"),
    KidsPermissionStep("WIFI_NETWORK_STATE", "Network state", "Reads only whether the device is connected by Wi-Fi or mobile data; it does not read Wi-Fi passwords.", "capability"),
    KidsPermissionStep("BATTERY_OPTIMIZATION", "Battery optimization", "Optional. Review Android battery settings if background updates are being delayed. No silent exemption is requested.", "battery"),
    KidsPermissionStep("DISPLAY_OVER_APPS", "Display over other apps", "Not requested. The app does not draw hidden overlays over other apps.", "skip"),
    KidsPermissionStep("DEVICE_ADMIN_LOCK", "Device administrator / remote lock", "Not requested. This app does not silently take device-admin control or remotely lock the whole phone.", "skip"),
    KidsPermissionStep("EXACT_ALARMS", "Exact alarms", "Not required for the current safety sync. No exact-alarm access is requested.", "skip"),
    KidsPermissionStep("FULL_SCREEN_INTENT", "Full-screen notifications", "Not requested. Safety notifications remain normal, visible Android notifications.", "skip")
)

internal class KidsApi(private val context: Context) {
    private val prefs = context.getSharedPreferences("family_kids", Context.MODE_PRIVATE)
    private val baseUrl = BuildConfig.API_BASE_URL.trimEnd('/')

    private fun key(): javax.crypto.SecretKey {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("family_kids_token_key", null) as? javax.crypto.SecretKey)?.let { return it }
        val generator = javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(android.security.keystore.KeyGenParameterSpec.Builder(
            "family_kids_token_key",
            android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }

    private fun saveToken(token: String) {
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(token.toByteArray())
        prefs.edit().putString("iv", android.util.Base64.encodeToString(cipher.iv, android.util.Base64.NO_WRAP))
            .putString("token", android.util.Base64.encodeToString(encrypted, android.util.Base64.NO_WRAP)).apply()
    }

    private fun token(): String? = runCatching {
        val iv = android.util.Base64.decode(prefs.getString("iv", null), android.util.Base64.NO_WRAP)
        val data = android.util.Base64.decode(prefs.getString("token", null), android.util.Base64.NO_WRAP)
        javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").run {
            init(javax.crypto.Cipher.DECRYPT_MODE, key(), javax.crypto.spec.GCMParameterSpec(128, iv))
            doFinal(data).toString(Charsets.UTF_8)
        }
    }.getOrNull()

    private suspend fun request(path: String, method: String = "GET", body: JSONObject? = null, authenticated: Boolean = true): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val connection = (java.net.URL(baseUrl + path).openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 12000
                readTimeout = 15000
                setRequestProperty("Accept", "application/json")
                if (authenticated) token()?.let { setRequestProperty("Authorization", "Bearer $it") }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    outputStream.use { it.write(body.toString().toByteArray()) }
                }
            }
            try {
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val content = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) error("Server returned HTTP $code: $content")
                content
            } finally { connection.disconnect() }
        }

    private fun stableDeviceFingerprint(): String {
        val androidId = android.provider.Settings.Secure.getString(context.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID).orEmpty()
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(("family-safety:kids:" + androidId).toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    suspend fun bootstrap(): JSONObject {
        val fingerprint = stableDeviceFingerprint()
        if (token() != null) {
            val existingId = prefs.getString("device_id", "").orEmpty()
            request("/v1/kids/device-identity", "POST",
                JSONObject().put("installFingerprint", fingerprint))
            return JSONObject().put("deviceId", existingId).put("existing", true)
        }
        val result = JSONObject(request("/v1/kids/bootstrap", "POST",
            JSONObject().put("installFingerprint", fingerprint), false))
        saveToken(result.getString("deviceToken"))
        prefs.edit().putString("device_id", result.getString("deviceId")).apply()
        return result
    }

    fun currentDeviceId(): String = prefs.getString("device_id", "").orEmpty()

    suspend fun reconnect(): JSONObject = JSONObject(request("/v1/kids/reconnect", "POST", JSONObject()))

    suspend fun pendingPairingRequests(): JSONArray = JSONArray(request("/v1/kids/pairing/requests"))

    suspend fun approvePairingRequest(requestId: String): JSONObject =
        JSONObject(request("/v1/kids/pairing/requests/$requestId/approve", "POST", JSONObject()))

    suspend fun rejectPairingRequest(requestId: String): JSONObject =
        JSONObject(request("/v1/kids/pairing/requests/$requestId/reject", "POST", JSONObject()))

    /** Lists every Parent installation authorized for this Kids device. */
    suspend fun linkedParentDevices(): JSONArray = JSONArray(request("/v1/kids/device-links"))

    /** Sends an authenticated heartbeat; the server derives online/offline state. */
    suspend fun heartbeat(): JSONObject = JSONObject(request("/v1/kids/heartbeat", "POST", JSONObject()))

    /** Revokes only the selected Parent device link and its associated Permit. */
    suspend fun disconnectParentDevice(parentDeviceId: String): JSONObject =
        JSONObject(request("/v1/kids/device-links/$parentDeviceId", "DELETE"))
    suspend fun rotateOtp(): JSONObject = JSONObject(request("/v1/kids/pairing-otp/rotate", "POST", JSONObject()))
    private fun queueOnNetworkFailure(error: Exception): Boolean =
        !Regex("HTTP 4[0-9]{2}").containsMatchIn(error.message.orEmpty())

    suspend fun uploadPermissions(rows: JSONArray): JSONObject {
        val body = JSONObject().put("permissions", rows)
        return try { JSONObject(request("/v1/kids/permissions", "POST", body)) }
        catch (e: Exception) {
            if (!queueOnNetworkFailure(e)) throw e
            KidsPendingSyncStore.enqueue(context, "/v1/kids/permissions", body, emptyList())
            JSONObject().put("status", "QUEUED")
        }
    }

    suspend fun uploadTelemetry(capturedAt: String, payload: JSONObject): JSONObject {
        if (payload.length() == 0) return JSONObject().put("status", "EMPTY")
        val body = JSONObject().put("capturedAt", capturedAt).put("payloadJson", payload.toString())
        val required = buildList {
            if (payload.has("latitude") || payload.has("longitude")) add("LOCATION")
            if (payload.has("foregroundAppLabel")) add("APP_USAGE")
            if (payload.has("batteryPercent") || payload.has("charging") || payload.has("networkType") || payload.has("screenState")) add("DEVICE_STATUS")
        }
        return try { JSONObject(request("/v1/kids/telemetry", "POST", body)) }
        catch (e: Exception) {
            if (!queueOnNetworkFailure(e)) throw e
            KidsPendingSyncStore.enqueue(context, "/v1/kids/telemetry", body, required)
            JSONObject().put("status", "QUEUED")
        }
    }

    suspend fun uploadHistory(recordType: String, occurredAt: String, payload: JSONObject): JSONObject {
        val body = JSONObject().put("recordType", recordType).put("occurredAt", occurredAt).put("payloadJson", payload.toString())
        val capability = when (recordType) {
            "LOCATION" -> "LOCATION_HISTORY"
            "APP_USAGE" -> "APP_USAGE"
            else -> "DEVICE_STATUS"
        }
        return try { JSONObject(request("/v1/kids/history", "POST", body)) }
        catch (e: Exception) {
            if (!queueOnNetworkFailure(e)) throw e
            KidsPendingSyncStore.enqueue(context, "/v1/kids/history", body, listOf(capability))
            JSONObject().put("status", "QUEUED")
        }
    }

    suspend fun flushPendingSync() {
        val queued = KidsPendingSyncStore.pending(context)
        for (i in 0 until queued.length()) {
            val item = queued.optJSONObject(i) ?: continue
            val id = item.optString("id")
            val required = item.optJSONArray("requiredCapabilities") ?: JSONArray()
            var stillAllowed = true
            for (j in 0 until required.length()) {
                if (!KidsAccessGrantStore.active(context, required.optString(j))) stillAllowed = false
            }
            if (!stillAllowed) {
                KidsPendingSyncStore.remove(context, id)
                continue
            }
            try {
                request(item.optString("path"), "POST", JSONObject(item.optString("body")))
                KidsPendingSyncStore.remove(context, id)
            } catch (e: Exception) {
                if (Regex("HTTP 4[0-9]{2}").containsMatchIn(e.message.orEmpty())) {
                    KidsPendingSyncStore.remove(context, id)
                } else throw e
            }
        }
    }

    suspend fun changeAccessGrant(capability: String, durationCode: String, action: String): JSONObject {
        val body = JSONObject().put("durationCode", durationCode).put("action", action)
        return try { JSONObject(request("/v1/kids/access-grants/$capability", "POST", body)) }
        catch (e: Exception) {
            if (!queueOnNetworkFailure(e)) throw e
            KidsPendingSyncStore.enqueue(context, "/v1/kids/access-grants/$capability", body, emptyList())
            JSONObject().put("status", "QUEUED").put("capability", capability).put("durationCode", durationCode)
                .put("pairingChanged", false)
        }
    }
    suspend fun accessGrants(): JSONArray = JSONArray(request("/v1/kids/access-grants"))

    suspend fun safetyEvents(): JSONArray = JSONArray(request("/v1/kids/safety-events"))

    suspend fun sendSafetyEvent(eventType: String, message: String, location: JSONObject?): JSONObject {
        val body = JSONObject().put("eventType", eventType).put("message", message)
        if (location != null && location.has("latitude") && location.has("longitude")) {
            body.put("latitude", location.getDouble("latitude")).put("longitude", location.getDouble("longitude"))
        }
        val requiredCapabilities = if (location != null) listOf("LOCATION") else emptyList()
        return try { JSONObject(request("/v1/kids/safety-events", "POST", body)) }
        catch (e: Exception) {
            if (!queueOnNetworkFailure(e)) throw e
            KidsPendingSyncStore.enqueue(context, "/v1/kids/safety-events", body, requiredCapabilities)
            JSONObject().put("status", "QUEUED").put("eventType", eventType)
        }
    }

    suspend fun cancelSafetyEvent(eventId: String): JSONObject {
        val path = "/v1/kids/safety-events/$eventId/cancel"
        return try { JSONObject(request(path, "POST", JSONObject())) }
        catch (e: Exception) {
            if (!queueOnNetworkFailure(e)) throw e
            KidsPendingSyncStore.enqueue(context, path, JSONObject(), emptyList())
            JSONObject().put("status", "QUEUED").put("eventId", eventId)
        }
    }

    fun deviceId(): String = prefs.getString("device_id", "").orEmpty()
}

internal fun permissionGranted(context: Context, key: String): Boolean = when (key) {
    "LOCATION_FOREGROUND" -> context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    "LOCATION_BACKGROUND" -> Build.VERSION.SDK_INT < 29 || context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    "NOTIFICATIONS" -> Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    "USAGE_ACCESS" -> @Suppress("DEPRECATION")
        (context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager)
            .checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    "WIFI_NETWORK_STATE" -> true
    "BATTERY_OPTIMIZATION" -> if (Build.VERSION.SDK_INT >= 23) {
        val power = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        power.isIgnoringBatteryOptimizations(context.packageName)
    } else true
    else -> false
}

internal fun permissionSnapshot(context: Context): JSONArray {
    val array = JSONArray()
    kidsPermissionSteps.forEach { step ->
        val granted = permissionGranted(context, step.key)
        val detail = when {
            step.action == "skip" -> "Not requested: not needed for the currently enabled Family Safety features"
            step.action == "capability" -> "Network connectivity state only"
            step.action == "battery" && !granted -> "Optional setting not enabled"
            else -> if (granted) "Granted on Kids device" else "Not granted / not enabled"
        }
        array.put(JSONObject().put("key", step.key).put("granted", granted)
            .put("required", step.requiredForCore).put("detail", detail))
    }
    return array
}

internal fun collectKidsTelemetry(context: Context, backgroundWorker: Boolean = false): JSONObject {
    val payload = JSONObject()
    if (KidsAccessGrantStore.active(context, "DEVICE_STATUS")) {
        payload.put("batteryPercent", runCatching {
            val intent = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) (level * 100 / scale) else JSONObject.NULL
        }.getOrNull() ?: JSONObject.NULL)
        payload.put("charging", runCatching {
            val intent = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            when (intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
                BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> "true"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> "false"
                else -> "unknown"
            }
        }.getOrDefault("unknown"))
        payload.put("networkType", runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            when {
                caps == null -> "offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
                else -> "other"
            }
        }.getOrDefault("unknown"))
        payload.put("screenState", runCatching {
            val power = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (power.isInteractive) "interactive" else "screen_off"
        }.getOrDefault("unknown"))
        payload.put("availableStorageBytes", runCatching {
            android.os.StatFs(context.filesDir.absolutePath).availableBytes
        }.getOrDefault(0L))
        payload.put("batteryTemperatureC", runCatching {
            val intent = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1) / 10.0
        }.getOrDefault(-1.0))
        payload.put("networkValidated", runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false))
    }
    if (KidsAccessGrantStore.active(context, "LOCATION") && permissionGranted(context, "LOCATION_FOREGROUND") &&
        (!backgroundWorker || permissionGranted(context, "LOCATION_BACKGROUND"))) {
        runCatching {
            val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val location = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .firstNotNullOfOrNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            location?.let {
                payload.put("latitude", it.latitude)
                payload.put("longitude", it.longitude)
                payload.put("accuracyMeters", it.accuracy.toDouble())
            }
        }
    }
    if (KidsAccessGrantStore.active(context, "APP_USAGE") && permissionGranted(context, "USAGE_ACCESS")) {
        runCatching {
            val now = System.currentTimeMillis()
            val dayStart = java.util.Calendar.getInstance().apply {
                timeInMillis = now
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis
            val stats = (context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager)
                .queryUsageStats(UsageStatsManager.INTERVAL_DAILY, dayStart, now).orEmpty()
            val used = stats.filter { it.totalTimeInForeground > 0L }
            val latest = used.maxByOrNull { it.lastTimeUsed }
            if (latest != null) {
                val label = context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(latest.packageName, 0)).toString()
                payload.put("foregroundAppLabel", label.take(80))
            }
            val summaries = JSONArray()
            val ranked = used.mapNotNull { usage ->
                runCatching {
                    val appLabel = context.packageManager.getApplicationLabel(
                        context.packageManager.getApplicationInfo(usage.packageName, 0)
                    ).toString().take(80)
                    appLabel to usage.totalTimeInForeground
                }.getOrNull()
            }.sortedByDescending { it.second }
            ranked.take(10).forEach { (appLabel, foregroundMs) ->
                summaries.put(JSONObject().put("appLabel", appLabel)
                    .put("usageMinutes", (foregroundMs / 60000L).toInt()))
            }
            payload.put("usageMinutesToday", (ranked.sumOf { it.second } / 60000L).toInt())
            payload.put("topAppsToday", summaries)
        }
    }
    return payload
}

internal fun kidsAppUsageHistoryPayload(source: JSONObject): JSONObject = JSONObject().apply {
    if (source.has("foregroundAppLabel")) put("foregroundAppLabel", source.optString("foregroundAppLabel"))
    if (source.has("usageMinutesToday")) put("usageMinutesToday", source.optInt("usageMinutesToday"))
    if (source.has("topAppsToday")) put("topAppsToday", source.optJSONArray("topAppsToday") ?: JSONArray())
}

@Composable
private fun KidsModeScreen(api: KidsApi) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ready by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var otp by remember { mutableStateOf("") }
    var expiry by remember { mutableStateOf("") }
    var stepIndex by remember { mutableIntStateOf(-1) }
    var refresh by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("This Kids device shares only the safety information described in each step.") }
    var pairingStatus by remember { mutableStateOf("Checking Parent link…") }
    var isPaired by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var sosConfirm by remember { mutableStateOf(false) }
    var safetyBusy by remember { mutableStateOf(false) }
    var safetyMessage by remember { mutableStateOf("Use SOS if you need urgent help. Check-In tells your linked Parent that you are safe.") }
    var lastSosId by remember { mutableStateOf("") }
    var lastSosQueued by remember { mutableStateOf(false) }
    var latestSafetyEvents by remember { mutableStateOf(JSONArray()) }
    var linkedParents by remember { mutableStateOf(JSONArray()) }
    var pendingPairingRequests by remember { mutableStateOf(JSONArray()) }
    var kidsDeviceId by remember { mutableStateOf("") }
    var parentToRemove by remember { mutableStateOf("") }
    var linksBusy by remember { mutableStateOf(false) }

    val runtimeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val granted = result.values.any { it }
        message = if (granted) "Location/notification permission result saved on this Kids device." else "Permission declined. You can continue without it."
        refresh++
        scope.launch { runCatching { api.uploadPermissions(permissionSnapshot(context)) }.onFailure { error = it.message } }
    }

    LaunchedEffect(Unit) {
        runCatching { api.bootstrap(); kidsDeviceId = api.currentDeviceId() }.onFailure { error = it.message }
        lastSosQueued = KidsPendingSyncStore.hasQueuedSafetyEvent(context, "SOS")
        val linkResult = runCatching { api.reconnect() }
        val link = linkResult.getOrNull()
        if (link != null) {
            isPaired = true
            pairingStatus = if (link.optString("permitStatus") == "ACTIVE") "Paired — Permit active"
                else "Paired — Permit ${link.optString("permitStatus").lowercase()}; data sharing is paused"
            otp = ""
            expiry = ""
        } else {
            val reason = linkResult.exceptionOrNull()?.message.orEmpty()
            if (reason.contains("DEVICE_LINK_REVOKED") || reason.contains("NO_VALID_BINDING")) {
                isPaired = false
                pairingStatus = "Not paired — generate a code for Parent"
                runCatching { api.rotateOtp() }.onSuccess { code ->
                    otp = code.optString("pairingOtp")
                    expiry = code.optString("expiresAt")
                }.onFailure { error = it.message }
            } else {
                pairingStatus = "Offline — saved device link is retained; reconnect when online"
                error = "Server is offline. Existing local pairing information has not been cleared."
            }
        }
        runCatching { linkedParents = api.linkedParentDevices() }
        ready = true
        runCatching { api.uploadPermissions(permissionSnapshot(context)) }.onFailure { error = it.message }
    }

    LaunchedEffect(ready) {
        if (ready) {
            while (true) {
                runCatching { pendingPairingRequests = api.pendingPairingRequests() }
                kotlinx.coroutines.delay(5000)
            }
        }
    }

    MaterialTheme(colorScheme = androidx.compose.material3.lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF1E3A8A), secondary = androidx.compose.ui.graphics.Color(0xFF0D9488))) {
        Surface(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item {
                    Text("FAMILY SAFETY • KIDS MODE", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text("Your device. Your permissions.", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text("This device sends only the safety data you choose to enable. You can decline optional permissions.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Parent link: $pairingStatus", fontWeight = FontWeight.SemiBold)
                            Text("Kids Device ID (share with Parent for paid linking)", fontWeight = FontWeight.Bold)
                            Text(if (kidsDeviceId.isBlank()) "Loading device ID…" else kidsDeviceId, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("Owner Free Permit OTP — only generate this when Owner is granting free access. Paid plans do not use this OTP.", fontWeight = FontWeight.Bold)
                            Text(if (otp.isBlank()) "No free-access OTP generated." else otp, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            if (expiry.isNotBlank()) Text("Expires: $expiry", fontSize = 11.sp)
                            OutlinedButton(enabled = ready && !busy, onClick = {
                                scope.launch { busy = true; runCatching { val code = api.rotateOtp(); otp = code.optString("pairingOtp"); expiry = code.optString("expiresAt"); message = "One-time Owner Free Permit OTP generated. Paid plans do not use it." }.onFailure { error = it.message }; busy = false }
                            }) { Text("Generate Owner Free Permit OTP") }
                            OutlinedButton(enabled = ready && !busy, onClick = {
                                scope.launch {
                                    busy = true
                                    runCatching { api.reconnect() }.onSuccess { link ->
                                        isPaired = true
                                        pairingStatus = if (link.optString("permitStatus") == "ACTIVE") "Paired — Permit active"
                                            else "Paired — Permit ${link.optString("permitStatus").lowercase()}; data sharing is paused"
                                        otp = "Device already paired"
                                        expiry = ""
                                        message = "Existing Parent link refreshed. No new OTP was needed."
                                    }.onFailure { failure ->
                                        if (failure.message.orEmpty().contains("DEVICE_LINK_REVOKED")) {
                                            isPaired = false
                                            pairingStatus = "Not paired — generate a code for Parent"
                                            runCatching { api.rotateOtp() }.onSuccess { code ->
                                                otp = code.optString("pairingOtp")
                                                expiry = code.optString("expiresAt")
                                            }.onFailure { error = it.message }
                                        } else {
                                            pairingStatus = "Offline — saved link is retained"
                                            error = failure.message
                                        }
                                    }
                                    busy = false
                                }
                            }) { Text("Refresh Parent link") }
                        }
                    }
                }
                item {
                    Card {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Connected Parent devices", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text("Every Parent link is listed separately. You can disconnect one Parent without removing other Parent links.")
                            if (linkedParents.length() == 0) {
                                Text("No Parent device links are currently available. Refresh when this device is online.")
                            } else {
                                for (index in 0 until linkedParents.length()) {
                                    val parent = linkedParents.optJSONObject(index) ?: JSONObject()
                                    val parentId = parent.optString("deviceId")
                                    val status = parent.optString("linkStatus", "UNKNOWN")
                                    Text("Parent device: $parentId", fontWeight = FontWeight.SemiBold)
                                    Text("Status: $status • ${if (parent.optBoolean("online")) "Online" else "Offline"}")
                                    Text("Last seen: ${parent.optString("lastSeenAt", "Unknown")}", fontSize = 11.sp)
                                    if (status == "ACTIVE") {
                                        OutlinedButton(
                                            enabled = ready && !linksBusy && parentId.isNotBlank(),
                                            onClick = { parentToRemove = parentId },
                                            modifier = Modifier.fillMaxWidth()
                                        ) { Text("Disconnect this Parent") }
                                    }
                                }
                            }
                            OutlinedButton(
                                enabled = ready && !linksBusy,
                                onClick = {
                                    scope.launch {
                                        linksBusy = true
                                        runCatching { linkedParents = api.linkedParentDevices() }
                                            .onFailure { error = it.message }
                                        linksBusy = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (linksBusy) "Refreshing…" else "Refresh Parent devices") }
                        }
                    }
                }
                item {
                    Card {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("New Parent link requests", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text("Paid linking does not use OTP. Review each Parent device and approve only the Parent you want to connect.")
                            if (pendingPairingRequests.length() == 0) Text("No pending Parent requests.")
                            for (index in 0 until pendingPairingRequests.length()) {
                                val request = pendingPairingRequests.optJSONObject(index) ?: JSONObject()
                                val requestId = request.optString("requestId")
                                val parentId = request.optString("parentDeviceId")
                                Text("Parent device: $parentId", fontWeight = FontWeight.SemiBold)
                                Text("Request expires: ${request.optString("expiresAt")}", fontSize = 11.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(enabled = !busy && requestId.isNotBlank(), onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching {
                                                api.approvePairingRequest(requestId)
                                                pendingPairingRequests = api.pendingPairingRequests()
                                                linkedParents = api.linkedParentDevices()
                                                message = "Parent request approved. Parent can now select a paid plan."
                                            }.onFailure { error = it.message }
                                            busy = false
                                        }
                                    }) { Text("Approve Parent") }
                                    OutlinedButton(enabled = !busy && requestId.isNotBlank(), onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching {
                                                api.rejectPairingRequest(requestId)
                                                pendingPairingRequests = api.pendingPairingRequests()
                                                message = "Parent request declined."
                                            }.onFailure { error = it.message }
                                            busy = false
                                        }
                                    }) { Text("Decline") }
                                }
                            }
                        }
                    }
                }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Safety Check-In", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text("SOS and Check-In are sent only when you press the button. If location sharing is active, the current available location may be included.")
                            Button(enabled = ready && isPaired && !safetyBusy, onClick = { sosConfirm = true }, modifier = Modifier.fillMaxWidth()) {
                                Text(if (safetyBusy) "Sending…" else "SOS — I need help")
                            }
                            OutlinedButton(enabled = ready && isPaired && !safetyBusy, onClick = {
                                scope.launch {
                                    safetyBusy = true
                                    runCatching {
                                        val available = collectKidsTelemetry(context)
                                        val location = if (KidsAccessGrantStore.active(context, "LOCATION") &&
                                            available.has("latitude") && available.has("longitude")) {
                                            JSONObject().put("latitude", available.getDouble("latitude"))
                                                .put("longitude", available.getDouble("longitude"))
                                        } else null
                                        api.sendSafetyEvent("CHECK_IN", "I'm safe", location)
                                    }.onSuccess { result ->
                                        safetyMessage = if (result.optString("status") == "QUEUED")
                                            "Check-In is saved securely on this device and has not reached Parent yet. It will retry when online."
                                        else "Check-In sent to Parent. Waiting for acknowledgement."
                                    }.onFailure { safetyMessage = "Check-In not sent: ${it.message}" }
                                    safetyBusy = false
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("I'm Safe — Check-In") }
                            OutlinedButton(enabled = !safetyBusy && isPaired, onClick = {
                                scope.launch {
                                    safetyBusy = true
                                    runCatching { api.safetyEvents() }.onSuccess { rows ->
                                        latestSafetyEvents = rows
                                        val latest = rows.optJSONObject(0)
                                        lastSosQueued = KidsPendingSyncStore.hasQueuedSafetyEvent(context, "SOS")
                                        if (latest != null) {
                                            lastSosId = if (latest.optString("eventType") == "SOS" && latest.optString("state") == "OPEN") latest.optString("id") else ""
                                            safetyMessage = "${latest.optString("eventType")} status: ${latest.optString("state")}. ${if (latest.optString("state") == "ACKNOWLEDGED") "Parent has acknowledged." else "Refresh to check for a response."}"
                                        } else safetyMessage = "No SOS or Check-In events have been sent from this device yet."
                                    }.onFailure { safetyMessage = "Could not refresh Parent response: ${it.message}" }
                                    safetyBusy = false
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Refresh Parent response") }
                            if (latestSafetyEvents.length() > 0) {
                                val latest = latestSafetyEvents.optJSONObject(0) ?: JSONObject()
                                Text("Latest event: ${latest.optString("eventType")} • ${latest.optString("state")}",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            if (lastSosId.isNotBlank() || lastSosQueued) {
                                OutlinedButton(enabled = !safetyBusy, onClick = {
                                    scope.launch {
                                        safetyBusy = true
                                        if (lastSosQueued && lastSosId.isBlank()) {
                                            KidsPendingSyncStore.discardQueuedSafetyEvent(context, "SOS")
                                            safetyMessage = "Offline SOS cancelled before delivery."
                                            lastSosQueued = false
                                        } else {
                                            runCatching { api.cancelSafetyEvent(lastSosId) }
                                                .onSuccess { safetyMessage = if (it.optString("status") == "QUEUED") "SOS cancellation queued until online." else "SOS cancelled."; lastSosId = ""; lastSosQueued = false }
                                                .onFailure { safetyMessage = "Could not cancel SOS: ${it.message}" }
                                        }
                                        safetyBusy = false
                                    }
                                }, modifier = Modifier.fillMaxWidth()) { Text("Cancel SOS") }
                            }
                            Text(safetyMessage, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                item { Text("20-step permission setup", fontWeight = FontWeight.Bold, fontSize = 19.sp) }
                item { LinearProgressIndicator(progress = { if (stepIndex < 0) 0f else (stepIndex + 1) / 20f }, modifier = Modifier.fillMaxWidth()) }
                item {
                    Button(enabled = ready && stepIndex < 0, onClick = { stepIndex = 0; message = "Step 1 of 20. Read the explanation before continuing." }, modifier = Modifier.fillMaxWidth()) {
                        Text("Start Setup — 20 steps")
                    }
                }
                if (stepIndex in 0..19) {
                    val step = kidsPermissionSteps[stepIndex]
                    item {
                        Card {
                            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("STEP ${stepIndex + 1} / 20", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                                Text(step.title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                Text(step.reason)
                                Text(if (permissionGranted(context, step.key)) "Current status: ON" else "Current status: OFF / not required", fontWeight = FontWeight.SemiBold)
                                when (step.action) {
                                    "runtime" -> Button(onClick = {
                                        val permission = step.runtimePermission
                                        if (permission == null) { refresh++; stepIndex++; }
                                        else runtimeLauncher.launch(if (step.key == "LOCATION_FOREGROUND") arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION) else arrayOf(permission))
                                    }, modifier = Modifier.fillMaxWidth()) { Text("Allow on this device") }
                                    "background" -> Button(onClick = {
                                        if (Build.VERSION.SDK_INT >= 29) context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                                        else { refresh++; stepIndex++ }
                                    }, modifier = Modifier.fillMaxWidth()) { Text("Open Android permission settings") }
                                    "usage" -> Button(onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, modifier = Modifier.fillMaxWidth()) { Text("Open Usage Access settings") }
                                    "battery" -> Button(onClick = { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }, modifier = Modifier.fillMaxWidth()) { Text("Review battery settings") }
                                    "capability" -> Button(onClick = { refresh++; message = "This is an Android system capability; no runtime permission prompt is needed." }, modifier = Modifier.fillMaxWidth()) { Text("Continue") }
                                    else -> Button(onClick = { refresh++; message = "This access is not requested by the current Family Safety feature set." }, modifier = Modifier.fillMaxWidth()) { Text("Skip — not needed") }
                                }
                                OutlinedButton(onClick = {
                                    refresh++
                                    stepIndex = (stepIndex + 1).coerceAtMost(20)
                                    scope.launch { runCatching { api.uploadPermissions(permissionSnapshot(context)) }.onFailure { error = it.message } }
                                }, modifier = Modifier.fillMaxWidth()) { Text("Next step") }
                            }
                        }
                    }
                } else if (stepIndex >= 20) {
                    item {
                        Card {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Setup review complete", fontWeight = FontWeight.Bold)
                                Text("You can revisit Android Settings at any time. Only enabled and supported permissions are reported to the linked Parent.")
                                OutlinedButton(onClick = { stepIndex = 0; message = "Review the 20 permission steps again." }) {
                                    Text("Review all 20 steps again")
                                }
                            }
                        }
                    }
                }
                item {
                    KidsAccessControlPanel(context, api) { requestedEnabled ->
                        val locationOrHistoryActive = KidsAccessGrantStore.active(context, "LOCATION") ||
                            KidsAccessGrantStore.active(context, "LOCATION_HISTORY")
                        val osLocationReady = permissionGranted(context, "LOCATION_FOREGROUND")
                        val shouldRun = locationOrHistoryActive && osLocationReady
                        if (!shouldRun) {
                            context.stopService(Intent(context, KidsLocationShareService::class.java))
                            message = if (!osLocationReady && locationOrHistoryActive)
                                "Android location access was revoked or is missing. Location service is paused; pairing remains connected."
                            else "Location collection stopped. Parent–Kids pairing remains linked."
                        } else if (requestedEnabled || locationOrHistoryActive) {
                            runCatching { context.startForegroundService(Intent(context, KidsLocationShareService::class.java)) }
                                .onSuccess {
                                    message = if (!requestedEnabled) "Another approved location feature remains active. Pairing is unchanged."
                                        else "Approved location feature started with a visible Android notification. Pairing remains linked."
                                }
                                .onFailure { message = "Unable to start location service: ${it.message}" }
                        }
                    }
                }
                item {
                    Button(enabled = ready && !busy, onClick = {
                        scope.launch {
                            busy = true
                            runCatching {
                                api.uploadPermissions(permissionSnapshot(context))
                                api.uploadTelemetry(Instant.now().toString(), collectKidsTelemetry(context))
                                message = "Permission status and latest device snapshot sent to the linked Parent, if a valid Permit is active."
                            }.onFailure { error = it.message }
                            busy = false
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Syncing…" else "Sync with Parent now") }
                }
                item { Text("Device ID: ${api.deviceId()}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                item { Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (error != null) item { Text(error!!, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    if (parentToRemove.isNotBlank()) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!linksBusy) parentToRemove = "" },
            title = { Text("Disconnect this Parent?") },
            text = { Text("This revokes only this Parent device's link and Permit. Other linked Parent devices remain connected. The disconnected Parent will no longer receive new data from this Kids device.") },
            confirmButton = {
                Button(enabled = !linksBusy, onClick = {
                    val selectedParent = parentToRemove
                    parentToRemove = ""
                    scope.launch {
                        linksBusy = true
                        runCatching {
                            api.disconnectParentDevice(selectedParent)
                            linkedParents = api.linkedParentDevices()
                            val activeRemaining = (0 until linkedParents.length()).count {
                                linkedParents.optJSONObject(it)?.optString("linkStatus") == "ACTIVE"
                            }
                            isPaired = activeRemaining > 0
                            pairingStatus = if (isPaired) "Paired — ${activeRemaining} Parent device(s) linked"
                                else "No active Parent links — generate a new pairing code"
                            if (!isPaired) {
                                otp = api.rotateOtp().optString("pairingOtp")
                            }
                            message = "Selected Parent device disconnected. Other Parent links were not changed."
                        }.onFailure { error = it.message ?: "Could not disconnect this Parent" }
                        linksBusy = false
                    }
                }) { Text("Disconnect") }
            },
            dismissButton = {
                OutlinedButton(enabled = !linksBusy, onClick = { parentToRemove = "" }) { Text("Cancel") }
            }
        )
    }
    if (sosConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { sosConfirm = false },
            title = { Text("Send emergency SOS?") },
            text = { Text("This sends an SOS alert to your linked Parent. If the phone is offline, the alert is queued and is not delivered until internet returns. If you are in immediate danger, contact local emergency services too.") },
            confirmButton = {
                Button(onClick = {
                    sosConfirm = false
                    scope.launch {
                        safetyBusy = true
                        runCatching {
                            val available = collectKidsTelemetry(context)
                            val location = if (KidsAccessGrantStore.active(context, "LOCATION") &&
                                available.has("latitude") && available.has("longitude")) {
                                JSONObject().put("latitude", available.getDouble("latitude"))
                                    .put("longitude", available.getDouble("longitude"))
                            } else null
                            api.sendSafetyEvent("SOS", "Emergency help requested", location)
                        }.onSuccess { result ->
                            lastSosId = result.optString("id")
                            lastSosQueued = result.optString("status") == "QUEUED"
                            safetyMessage = if (lastSosQueued)
                                "SOS saved securely offline. It has NOT reached Parent yet; it will retry when connected."
                            else "SOS sent to Parent. Keep the phone connected if possible."
                        }.onFailure { safetyMessage = "SOS not sent: ${it.message}" }
                        safetyBusy = false
                    }
                }) { Text("Send SOS") }
            },
            dismissButton = { OutlinedButton(onClick = { sosConfirm = false }) { Text("Cancel") } }
        )
    }
}


class KidsLocationShareService : Service() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.IO)
    private lateinit var locationManager: LocationManager
    private lateinit var api: KidsApi
    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!permissionGranted(this@KidsLocationShareService, "LOCATION_FOREGROUND")) {
                stopSelf()
                return
            }
            val liveLocationActive = KidsAccessGrantStore.active(this@KidsLocationShareService, "LOCATION")
            val locationHistoryActive = KidsAccessGrantStore.active(this@KidsLocationShareService, "LOCATION_HISTORY")
            if (!liveLocationActive && !locationHistoryActive) {
                stopSelf()
                return
            }
            serviceScope.launch {
                runCatching {
                    api.uploadPermissions(permissionSnapshot(this@KidsLocationShareService))
                    val payload = collectKidsTelemetry(this@KidsLocationShareService)
                    if (liveLocationActive) {
                        payload.put("latitude", location.latitude)
                        payload.put("longitude", location.longitude)
                        payload.put("accuracyMeters", location.accuracy.toDouble())
                    }
                    if (!KidsAccessGrantStore.active(this@KidsLocationShareService, "DEVICE_STATUS")) {
                        payload.remove("batteryPercent")
                        payload.remove("charging")
                        payload.remove("networkType")
                    }
                    if (!KidsAccessGrantStore.active(this@KidsLocationShareService, "APP_USAGE")) {
                        payload.remove("foregroundAppLabel")
                    }
                    val captured = Instant.now().toString()
                    if (payload.length() > 0) api.uploadTelemetry(captured, payload)
                    if (locationHistoryActive) {
                        api.uploadHistory("LOCATION", captured, JSONObject()
                            .put("latitude", location.latitude)
                            .put("longitude", location.longitude)
                            .put("accuracyMeters", location.accuracy.toDouble()))
                    }
                    if (KidsAccessGrantStore.active(this@KidsLocationShareService, "APP_USAGE") && payload.has("usageMinutesToday")) {
                        api.uploadHistory("APP_USAGE", captured, kidsAppUsageHistoryPayload(payload))
                    }
                }
            }
        }
        @Suppress("DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        api = KidsApi(this)
        val channelId = "kids_location_sharing"
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(channelId, "Family location sharing", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
        val stopIntent = Intent(this, KidsLocationStopReceiver::class.java).setAction(KidsLocationStopReceiver.ACTION_STOP)
        val stopPendingIntent = PendingIntent.getBroadcast(
            this, 202, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("Family Safety location service is active")
                .setContentText("Only Kids-approved location features are collected. Use Stop sharing to pause both. A valid Permit is required for uploads.")
                .addAction(android.R.drawable.ic_media_pause, "Stop sharing", stopPendingIntent)
                .setOngoing(true).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("Family Safety location service is active")
                .setContentText("Only Kids-approved location features are active. Use Stop sharing to pause both.")
                .addAction(android.R.drawable.ic_media_pause, "Stop sharing", stopPendingIntent)
                .setOngoing(true).build()
        }
        startForeground(201, notification)
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!KidsAccessGrantStore.active(this, "LOCATION") &&
            !KidsAccessGrantStore.active(this, "LOCATION_HISTORY")) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return START_NOT_STICKY
        }
        runCatching {
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 15000L, 10f, listener, Looper.getMainLooper())
            }
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 15000L, 10f, listener, Looper.getMainLooper())
            }
        }.onFailure { stopSelf() }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { locationManager.removeUpdates(listener) }
        serviceJob.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}


internal class KidsLocationStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_STOP) return
        KidsAccessGrantStore.setEnabled(context, "LOCATION", false)
        KidsAccessGrantStore.setPending(context, "LOCATION", false)
        KidsAccessGrantStore.setEnabled(context, "LOCATION_HISTORY", false)
        KidsAccessGrantStore.setPending(context, "LOCATION_HISTORY", false)
        KidsPendingSyncStore.discardForCapability(context, "LOCATION")
        KidsPendingSyncStore.discardForCapability(context, "LOCATION_HISTORY")
        context.stopService(Intent(context, KidsLocationShareService::class.java))
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val api = KidsApi(context)
                runCatching { api.changeAccessGrant("LOCATION", KidsAccessGrantStore.durationCode(context, "LOCATION"), "STOP") }
                runCatching { api.changeAccessGrant("LOCATION_HISTORY", KidsAccessGrantStore.durationCode(context, "LOCATION_HISTORY"), "STOP") }
            } finally { pendingResult.finish() }
        }
    }

    companion object { const val ACTION_STOP = "com.familysafety.app.STOP_LOCATION_SHARING" }
}

internal class KidsLocationBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val locationEnabled = KidsAccessGrantStore.active(context, "LOCATION") ||
            KidsAccessGrantStore.active(context, "LOCATION_HISTORY")
        val backgroundAllowed = Build.VERSION.SDK_INT < 29 ||
            context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (locationEnabled && backgroundAllowed && permissionGranted(context, "LOCATION_FOREGROUND")) {
            runCatching { context.startForegroundService(Intent(context, KidsLocationShareService::class.java)) }
        }
        KidsSyncScheduler.schedulePeriodic(context)
        KidsSyncScheduler.enqueue(context)
        BackgroundMonitoringWorker.schedule(context)
        BackgroundMonitoringWorker.runWhenConnected(context)
    }
}
