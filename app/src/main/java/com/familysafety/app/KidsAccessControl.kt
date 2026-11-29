package com.familysafety.app

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Process
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.time.Instant
import java.time.ZoneOffset

internal data class AccessDuration(val code: String, val label: String, val seconds: Long?)

// Kids-controlled, per-capability sharing grants; the server remains authoritative for uploads.
internal object KidsAccessGrantStore {
    val durations = listOf(
        AccessDuration("1H", "1 hour", 3600),
        AccessDuration("2H", "2 hours", 7200),
        AccessDuration("6H", "6 hours", 21600),
        AccessDuration("12H", "12 hours", 43200),
        AccessDuration("1D", "1 day", 86400),
        AccessDuration("2D", "2 days", 172800),
        AccessDuration("7D", "7 days", 604800),
        AccessDuration("1M", "1 month", null),
        AccessDuration("2M", "2 months", null),
        AccessDuration("3M", "3 months", null),
        AccessDuration("6M", "6 months", null),
        AccessDuration("1Y", "1 year", null),
        AccessDuration("2Y", "2 years", null),
        AccessDuration("LIFETIME", "Lifetime", null)
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences("kids_access_grants_v1", Context.MODE_PRIVATE)

    fun durationCode(context: Context, capability: String): String =
        prefs(context).getString("${capability}_duration", "LIFETIME") ?: "LIFETIME"

    private fun duration(context: Context, capability: String): AccessDuration =
        durations.firstOrNull { it.code == durationCode(context, capability) } ?: durations.last()

    fun active(context: Context, capability: String): Boolean {
        val p = prefs(context)
        if (p.getBoolean("${capability}_pending", false) || !p.getBoolean("${capability}_enabled", false)) return false
        val expiry = p.getLong("${capability}_expires_at", 0L)
        if (expiry > 0L && System.currentTimeMillis() >= expiry) {
            p.edit().putBoolean("${capability}_enabled", false).putBoolean("${capability}_expired", true)
                .putString("${capability}_state", "EXPIRED").apply()
            return false
        }
        return true
    }

    fun pending(context: Context, capability: String): Boolean =
        prefs(context).getBoolean("${capability}_pending", false)

    fun setPending(context: Context, capability: String, pending: Boolean) {
        prefs(context).edit().putBoolean("${capability}_pending", pending)
            .putString("${capability}_state", if (pending) "PENDING_GUARDIAN" else "STOPPED").apply()
    }

    fun setSyncPending(context: Context, capability: String) {
        prefs(context).edit().putBoolean("${capability}_enabled", false)
            .putBoolean("${capability}_pending", false)
            .putString("${capability}_state", "PENDING_SYNC").apply()
    }

    fun statusLabel(context: Context, capability: String): String {
        val p = prefs(context)
        val state = p.getString("${capability}_state", "STOPPED") ?: "STOPPED"
        val expiry = p.getLong("${capability}_expires_at", 0L)
        return when {
            state == "ACTIVE" && expiry > 0L && expiry - System.currentTimeMillis() <= 24L * 60 * 60 * 1000 -> "EXPIRING SOON"
            state == "ACTIVE" -> "ON"
            state == "PENDING_GUARDIAN" -> "WAITING FOR PARENT APPROVAL"
            state == "PENDING_SYNC" -> "WAITING FOR SECURE SYNC"
            state == "EXPIRED" -> "EXPIRED"
            state == "REVOKED" -> "REVOKED"
            else -> "STOPPED"
        }
    }


    fun durationLabel(context: Context, capability: String): String = duration(context, capability).label

    fun setDuration(context: Context, capability: String, code: String) {
        val selected = durations.firstOrNull { it.code == code } ?: return
        val p = prefs(context)
        val now = System.currentTimeMillis()
        val expiry = when (selected.code) {
            "LIFETIME" -> 0L
            "1M" -> java.time.ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneOffset.UTC).plusMonths(1).toInstant().toEpochMilli()
            "2M" -> java.time.ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneOffset.UTC).plusMonths(2).toInstant().toEpochMilli()
            "3M" -> java.time.ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneOffset.UTC).plusMonths(3).toInstant().toEpochMilli()
            "6M" -> java.time.ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneOffset.UTC).plusMonths(6).toInstant().toEpochMilli()
            "1Y" -> java.time.ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneOffset.UTC).plusYears(1).toInstant().toEpochMilli()
            "2Y" -> java.time.ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneOffset.UTC).plusYears(2).toInstant().toEpochMilli()
            else -> selected.seconds?.let { now + it * 1000L } ?: 0L
        }
        p.edit().putString("${capability}_duration", selected.code)
            .putLong("${capability}_expires_at", expiry)
            .putBoolean("${capability}_expired", false).apply()
    }

    fun setServerExpiry(context: Context, capability: String, expiresAt: String?) {
        val expiry = if (expiresAt.isNullOrBlank() || expiresAt == "null") 0L
            else runCatching { java.time.OffsetDateTime.parse(expiresAt).toInstant().toEpochMilli() }
                .getOrElse { runCatching { Instant.parse(expiresAt).toEpochMilli() }.getOrDefault(0L) }
        prefs(context).edit().putLong("${capability}_expires_at", expiry).apply()
    }

    fun setEnabled(context: Context, capability: String, enabled: Boolean) {
        val p = prefs(context)
        if (enabled) {
            val expiry = p.getLong("${capability}_expires_at", 0L)
            if (expiry > 0L && System.currentTimeMillis() >= expiry) return
        }
        p.edit().putBoolean("${capability}_enabled", enabled)
            .putBoolean("${capability}_pending", false)
            .putBoolean("${capability}_expired", false)
            .putString("${capability}_state", if (enabled) "ACTIVE" else "STOPPED").apply()
    }

    fun expiryLabel(context: Context, capability: String): String {
        val expiry = prefs(context).getLong("${capability}_expires_at", 0L)
        return if (expiry == 0L) "No scheduled expiry" else
            runCatching {
                java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a")
                    .withZone(java.time.ZoneId.systemDefault()).format(Instant.ofEpochMilli(expiry))
            }.getOrDefault("Expiry unavailable")
    }

    fun applyServerSnapshot(context: Context, rows: JSONArray) {
        val seen = mutableSetOf<String>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val capability = row.optString("capability")
            val code = row.optString("durationCode")
            if (capability.isBlank() || durations.none { it.code == code }) continue
            seen.add(capability)
            setDuration(context, capability, code)
            setServerExpiry(context, capability, row.optString("expiresAt").takeUnless { it == "null" || it.isBlank() })
            val serverState = row.optString("state")
            when (serverState) {
                "ACTIVE" -> setEnabled(context, capability, true)
                "PENDING_GUARDIAN" -> { setEnabled(context, capability, false); setPending(context, capability, true) }
                else -> {
                    setEnabled(context, capability, false)
                    prefs(context).edit().putString("${capability}_state", serverState).apply()
                }
            }
        }
        listOf("LOCATION", "APP_USAGE", "DEVICE_STATUS", "LOCATION_HISTORY", "SAFETY_NOTIFICATIONS")
            .filterNot { it in seen }
            .forEach { missing ->
                setEnabled(context, missing, false)
                setPending(context, missing, false)
                prefs(context).edit().putString("${missing}_state", "STOPPED").apply()
            }
    }
}

private data class AccessCapability(val key: String, val title: String, val detail: String)

private fun accessOsPermissionReady(context: Context, capability: String): Boolean = when (capability) {
    "LOCATION", "LOCATION_HISTORY" ->
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    "SAFETY_NOTIFICATIONS" -> android.os.Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    "APP_USAGE" -> runCatching {
        (context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager)
            .checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)
    else -> true
}

private fun openAccessSettings(context: Context, capability: String) {
    val intent = when (capability) {
        "APP_USAGE" -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        "SAFETY_NOTIFICATIONS" -> if (android.os.Build.VERSION.SDK_INT >= 26) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        }
        else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
    }
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
internal fun KidsAccessControlPanel(
    context: Context,
    api: KidsApi,
    onLocationChanged: (Boolean) -> Unit
) {
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val capabilities = listOf(
        AccessCapability("LOCATION", "Location sharing", "Shares location only while enabled and Android location permission is granted."),
        AccessCapability("APP_USAGE", "App usage summary", "Optional usage summary; Android Usage Access and guardian approval are checked separately."),
        AccessCapability("DEVICE_STATUS", "Device status", "Battery and network status shared with the linked Parent."),
        AccessCapability("LOCATION_HISTORY", "Location history", "Stores location history only while this access is enabled; guardian approval may be required."),
        AccessCapability("SAFETY_NOTIFICATIONS", "Safety notifications", "Safety and pairing notifications for this linked family.")
    )
    var revision by remember { mutableStateOf(0) }
    var pending by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf("Changes are saved on this device. Server authorization is checked before data upload.") }

    LaunchedEffect(Unit) {
        runCatching { KidsAccessGrantStore.applyServerSnapshot(context, api.accessGrants()) }
            .onSuccess {
                val locationReady = (KidsAccessGrantStore.active(context, "LOCATION") ||
                    KidsAccessGrantStore.active(context, "LOCATION_HISTORY")) &&
                    accessOsPermissionReady(context, "LOCATION")
                onLocationChanged(locationReady)
                revision++
            }
            .onFailure { feedback = "Server status unavailable. Local settings are retained; sharing uploads remain subject to server authorization." }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    runCatching { KidsAccessGrantStore.applyServerSnapshot(context, api.accessGrants()) }
                        .onSuccess {
                            val locationReady = (KidsAccessGrantStore.active(context, "LOCATION") ||
                                KidsAccessGrantStore.active(context, "LOCATION_HISTORY")) &&
                                accessOsPermissionReady(context, "LOCATION")
                            onLocationChanged(locationReady)
                            revision++
                        }
                        .onFailure { feedback = "Offline: last saved access state is shown; server status will refresh when connected." }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Access & Sharing Duration", style = MaterialTheme.typography.titleLarge)
        Text("Choose how long each item can be shared. Lifetime can be changed to a shorter period at any time. Stop does not unlink your Parent device.")
        OutlinedButton(onClick = {
            scope.launch {
                runCatching { KidsAccessGrantStore.applyServerSnapshot(context, api.accessGrants()) }
                    .onSuccess { feedback = "Parent approval and server access status refreshed."; revision++ }
                    .onFailure { feedback = "Unable to refresh approval status while offline." }
            }
        }) { Text("Refresh Parent approval status") }
        capabilities.forEach { capability ->
            val enabled = KidsAccessGrantStore.active(context, capability.key)
            val waiting = KidsAccessGrantStore.pending(context, capability.key)
            val duration = KidsAccessGrantStore.durationLabel(context, capability.key)
            var menuOpen by remember(capability.key, revision) { mutableStateOf(false) }
            Card {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(capability.title, style = MaterialTheme.typography.titleMedium)
                    Text(capability.detail, style = MaterialTheme.typography.bodySmall)
                    Text("Status: ${KidsAccessGrantStore.statusLabel(context, capability.key)} • Duration: $duration")
                    if (capability.key == "LOCATION" || capability.key == "LOCATION_HISTORY" ||
                        capability.key == "APP_USAGE" || capability.key == "SAFETY_NOTIFICATIONS") {
                        Text("Android access: ${if (accessOsPermissionReady(context, capability.key)) "Ready" else "Not granted — sharing paused"}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Expiry: ${KidsAccessGrantStore.expiryLabel(context, capability.key)}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { menuOpen = true }) { Text("Change duration") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            KidsAccessGrantStore.durations.forEach { option ->
                                DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                    val wasActive = KidsAccessGrantStore.active(context, capability.key)
                                    KidsAccessGrantStore.setDuration(context, capability.key, option.code)
                                    if (wasActive) {
                                        KidsAccessGrantStore.setSyncPending(context, capability.key)
                                        KidsPendingSyncStore.discardForCapability(context, capability.key)
                                        if (capability.key == "LOCATION" || capability.key == "LOCATION_HISTORY") onLocationChanged(false)
                                    }
                                    menuOpen = false
                                    revision++
                                    scope.launch {
                                        runCatching {
                                            api.changeAccessGrant(capability.key, option.code, if (wasActive) "START" else "CHANGE_DURATION")
                                        }.onSuccess { result ->
                                            val status = result.optString("status")
                                            if (status != "QUEUED" && result.has("expiresAt")) {
                                                KidsAccessGrantStore.setServerExpiry(context, capability.key,
                                                    result.optString("expiresAt").takeUnless { it == "null" || it.isBlank() })
                                            }
                                            when (status) {
                                                "ACTIVE" -> {
                                                    KidsAccessGrantStore.setEnabled(context, capability.key, true)
                                                    feedback = "Duration updated and sharing is active until the new expiry. Pairing is unchanged."
                                                }
                                                "PENDING_GUARDIAN" -> {
                                                    KidsAccessGrantStore.setEnabled(context, capability.key, false)
                                                    KidsAccessGrantStore.setPending(context, capability.key, true)
                                                    feedback = "Waiting for Parent approval. Sharing remains paused."
                                                }
                                                "QUEUED" -> {
                                                    KidsAccessGrantStore.setSyncPending(context, capability.key)
                                                    feedback = "Duration request is encrypted and queued. Sharing stays paused until the server confirms it."
                                                }
                                                else -> feedback = "Duration saved; sharing remains stopped until Start is confirmed."
                                            }
                                            revision++
                                        }.onFailure {
                                            if (wasActive) KidsAccessGrantStore.setSyncPending(context, capability.key)
                                            feedback = "Duration update could not be verified. Sharing stays paused; reconnect and retry."
                                            revision++
                                        }
                                    }
                                })
                            }
                        }
                        Button(onClick = {
                            if (enabled || waiting) {
                                KidsAccessGrantStore.setEnabled(context, capability.key, false)
                                KidsPendingSyncStore.discardForCapability(context, capability.key)
                                if (capability.key == "LOCATION" || capability.key == "LOCATION_HISTORY") onLocationChanged(false)
                                revision++
                                scope.launch {
                                    runCatching { api.changeAccessGrant(capability.key, KidsAccessGrantStore.durationCode(context, capability.key), "STOP") }
                                        .onSuccess { result -> feedback = if (result.optString("status") == "QUEUED") "Stopped on this Kids device. Server Stop is queued securely until the internet returns; pairing is unchanged." else "Sharing stopped. Device pairing and Permit were not changed." }
                                        .onFailure { feedback = "Stopped locally. Server will enforce the stop when the app reconnects." }
                                }
                            } else pending = capability.key
                        }) { Text(when { enabled -> "Stop"; waiting -> "Cancel request"; else -> "Start" }) }
                    }
                }
            }
        }
        Text(feedback, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    val confirmKey = pending
    if (confirmKey != null) {
        val capability = capabilities.first { it.key == confirmKey }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Start ${capability.title}?") },
            text = { Text("Confirm sharing for ${KidsAccessGrantStore.durationLabel(context, confirmKey)}. Android permissions and any required Parent approval must be valid. Start never changes device pairing.") },
            confirmButton = {
                Button(onClick = {
                    if (!accessOsPermissionReady(context, confirmKey)) {
                        feedback = when (confirmKey) {
                            "APP_USAGE" -> "Enable Usage Access in Android Settings first. Sharing remains stopped."
                            "SAFETY_NOTIFICATIONS" -> "Allow Family Safety notifications in Android Settings first. Sharing remains stopped."
                            else -> "Grant the required Android location permission on this Kids device first. Sharing remains stopped."
                        }
                        openAccessSettings(context, confirmKey)
                        pending = null
                    } else {
                        scope.launch {
                            runCatching {
                                api.changeAccessGrant(confirmKey, KidsAccessGrantStore.durationCode(context, confirmKey), "START")
                            }.onSuccess { result ->
                                val startStatus = result.optString("status")
                                if (startStatus != "QUEUED" && result.has("expiresAt")) {
                                    KidsAccessGrantStore.setServerExpiry(context, confirmKey,
                                        result.optString("expiresAt").takeUnless { it == "null" || it.isBlank() })
                                }
                                when (startStatus) {
                                    "ACTIVE" -> {
                                        KidsAccessGrantStore.setEnabled(context, confirmKey, true)
                                        if (confirmKey == "LOCATION" || confirmKey == "LOCATION_HISTORY") onLocationChanged(true)
                                        feedback = "Sharing started. Parent–Kids pairing remains connected."
                                    }
                                    "PENDING_GUARDIAN" -> {
                                        KidsAccessGrantStore.setEnabled(context, confirmKey, false)
                                        KidsAccessGrantStore.setPending(context, confirmKey, true)
                                        feedback = "Waiting for Parent approval. Sharing remains stopped until approved."
                                    }
                                    "QUEUED" -> {
                                        KidsAccessGrantStore.setSyncPending(context, confirmKey)
                                        if (confirmKey == "LOCATION" || confirmKey == "LOCATION_HISTORY") onLocationChanged(false)
                                        feedback = "Start request is encrypted and queued. Sharing remains paused until the server confirms it."
                                    }
                                    else -> feedback = "Server did not activate this access. It remains stopped."
                                }
                                revision++
                            }.onFailure { feedback = "Could not verify Start with server. Access remains stopped; try again online." }
                            pending = null
                        }
                    }
                }) { Text("Confirm Start") }
            },
            dismissButton = { OutlinedButton(onClick = { pending = null }) { Text("Cancel") } }
        )
    }
}
