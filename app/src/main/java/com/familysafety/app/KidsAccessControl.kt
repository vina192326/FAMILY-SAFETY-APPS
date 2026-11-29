package com.familysafety.app

import android.content.Context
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneOffset

internal data class AccessDuration(val code: String, val label: String, val seconds: Long?)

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

    private fun duration(context: Context, capability: String): AccessDuration =
        durations.firstOrNull { it.code == prefs(context).getString("${capability}_duration", "LIFETIME") }
            ?: durations.last()

    fun active(context: Context, capability: String): Boolean {
        val p = prefs(context)
        if (!p.getBoolean("${capability}_enabled", false)) return false
        val expiry = p.getLong("${capability}_expires_at", 0L)
        if (expiry > 0L && System.currentTimeMillis() >= expiry) {
            p.edit().putBoolean("${capability}_enabled", false).putBoolean("${capability}_expired", true).apply()
            return false
        }
        return true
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

    fun setEnabled(context: Context, capability: String, enabled: Boolean) {
        val p = prefs(context)
        if (enabled) {
            val expiry = p.getLong("${capability}_expires_at", 0L)
            if (expiry > 0L && System.currentTimeMillis() >= expiry) return
        }
        p.edit().putBoolean("${capability}_enabled", enabled)
            .putBoolean("${capability}_expired", false).apply()
    }

    fun expiryLabel(context: Context, capability: String): String {
        val expiry = prefs(context).getLong("${capability}_expires_at", 0L)
        return if (expiry == 0L) "No scheduled expiry" else
            runCatching { Instant.ofEpochMilli(expiry).toString() }.getOrDefault("Expiry unavailable")
    }
}

private data class AccessCapability(val key: String, val title: String, val detail: String)

@Composable
internal fun KidsAccessControlPanel(
    context: Context,
    onLocationChanged: (Boolean) -> Unit
) {
    val capabilities = listOf(
        AccessCapability("LOCATION", "Location sharing", "Shares location only while enabled and Android location permission is granted."),
        AccessCapability("APP_USAGE", "App usage summary", "Optional usage summary; Android Usage Access is checked separately."),
        AccessCapability("DEVICE_STATUS", "Device status", "Battery and network status shared with the linked Parent."),
        AccessCapability("LOCATION_HISTORY", "Location history", "Stores location history only while this access is enabled."),
        AccessCapability("SAFETY_NOTIFICATIONS", "Safety notifications", "Safety and pairing notifications for this linked family.")
    )
    var revision by remember { mutableStateOf(0) }
    var pending by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Access & Sharing Duration", style = MaterialTheme.typography.titleLarge)
        Text("Choose how long each item can be shared. Lifetime can be changed to a shorter period at any time. Stop does not unlink your Parent device.")
        capabilities.forEach { capability ->
            val enabled = KidsAccessGrantStore.active(context, capability.key)
            val duration = KidsAccessGrantStore.durationLabel(context, capability.key)
            var menuOpen by remember(capability.key, revision) { mutableStateOf(false) }
            Card {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(capability.title, style = MaterialTheme.typography.titleMedium)
                    Text(capability.detail, style = MaterialTheme.typography.bodySmall)
                    Text("Status: ${if (enabled) "ON" else "STOPPED"} • Duration: $duration")
                    Text("Expiry: ${KidsAccessGrantStore.expiryLabel(context, capability.key)}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { menuOpen = true }) { Text("Change duration") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            KidsAccessGrantStore.durations.forEach { option ->
                                DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                    KidsAccessGrantStore.setDuration(context, capability.key, option.code)
                                    menuOpen = false
                                    revision++
                                    if (capability.key == "LOCATION" && !KidsAccessGrantStore.active(context, "LOCATION")) onLocationChanged(false)
                                })
                            }
                        }
                        Button(onClick = {
                            if (enabled) {
                                KidsAccessGrantStore.setEnabled(context, capability.key, false)
                                if (capability.key == "LOCATION") onLocationChanged(false)
                                revision++
                            } else pending = capability.key
                        }) { Text(if (enabled) "Stop" else "Start") }
                    }
                }
            }
        }
    }
    val confirmKey = pending
    if (confirmKey != null) {
        val capability = capabilities.first { it.key == confirmKey }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Start ${capability.title}?") },
            text = { Text("Confirm that you want to start sharing for ${KidsAccessGrantStore.durationLabel(context, confirmKey)}. Required Android permissions and any required guardian approval must also be valid. Device pairing will remain separate.") },
            confirmButton = {
                Button(onClick = {
                    KidsAccessGrantStore.setEnabled(context, confirmKey, true)
                    if (confirmKey == "LOCATION" && KidsAccessGrantStore.active(context, "LOCATION")) onLocationChanged(true)
                    pending = null
                    revision++
                }) { Text("Confirm Start") }
            },
            dismissButton = { OutlinedButton(onClick = { pending = null }) { Text("Cancel") } }
        )
    }
}
