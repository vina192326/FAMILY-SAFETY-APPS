package com.familysafety.app

import android.os.Bundle
import android.net.Uri
import android.util.Base64
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.launch
import org.json.JSONArray

class OwnerDashboardActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val api = OwnerApi(this)
        var qrDataUri by mutableStateOf("")
        val qrPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) runCatching {
                val mime = contentResolver.getType(uri) ?: "image/png"
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: byteArrayOf()
                require(bytes.isNotEmpty() && bytes.size <= 1_800_000) { "QR image must be smaller than 1.8 MB." }
                require(mime in listOf("image/png", "image/jpeg", "image/webp")) { "Choose PNG, JPEG or WebP." }
                qrDataUri = "data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
            }.onFailure { android.widget.Toast.makeText(this, it.message ?: "QR image could not be loaded", android.widget.Toast.LENGTH_LONG).show() }
        }
        setContent { OwnerDashboard(api, qrDataUri, { qrPicker.launch("image/*") }, { qrDataUri = it }) }
    }
}

@Composable
private fun OwnerDashboard(api: OwnerApi, qrDataUri: String, onPickQr: () -> Unit, onQrDataChange: (String) -> Unit) {
    var loggedIn by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var editingPlanId by remember { mutableStateOf<String?>(null) }
    var planActive by remember { mutableStateOf(true) }
    var durationValue by remember { mutableStateOf("1") }
    var durationUnit by remember { mutableStateOf("HOURS") }
    var requests by remember { mutableStateOf(JSONArray()) }
    var freeGrants by remember { mutableStateOf(JSONArray()) }
    var parentAccounts by remember { mutableStateOf(JSONArray()) }
    var auditRows by remember { mutableStateOf(JSONArray()) }
    var selectedKidsParentId by remember { mutableStateOf("") }
    var kidsDeviceRows by remember { mutableStateOf(JSONArray()) }
    var confirmRemoveKids by remember { mutableStateOf("") }
    var confirmDeleteParent by remember { mutableStateOf("") }
    var pendingParentNote by remember { mutableStateOf("") }
    var freeParentId by remember { mutableStateOf("") }
    var freeKidsId by remember { mutableStateOf("") }
    var freeDurationValue by remember { mutableStateOf("1") }
    var freeDurationUnit by remember { mutableStateOf("HOURS") }
    var extendPermitId by remember { mutableStateOf("") }
    var extendDurationValue by remember { mutableStateOf("1") }
    var extendDurationUnit by remember { mutableStateOf("DAYS") }
    var plans by remember { mutableStateOf(JSONArray()) }
    var ownerPasswords by remember { mutableStateOf(JSONArray()) }
    var passwordCurrent by remember { mutableStateOf("") }
    var passwordNew by remember { mutableStateOf("") }
    var whatsapp by remember { mutableStateOf("") }
    var paymentMethod by remember { mutableStateOf("UPI") }
    var paymentLabel by remember { mutableStateOf("Payment") }
    var upiId by remember { mutableStateOf("") }
    var bankName by remember { mutableStateOf("") }
    var accountName by remember { mutableStateOf("") }
    var accountNumber by remember { mutableStateOf("") }
    var ifsc by remember { mutableStateOf("") }
    var paymentActive by remember { mutableStateOf(false) }
    var submissions by remember { mutableStateOf(JSONArray()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        scope.launch {
            busy = true
            runCatching {
                requests = api.lifetimeRequests()
                freeGrants = api.freeAccessGrants()
                parentAccounts = api.parentAccessAccounts()
                auditRows = api.parentAccessAudit()
                plans = api.plans()
                ownerPasswords = api.ownerPasswords().optJSONArray("passwords") ?: JSONArray()
                whatsapp = api.supportNumber()
                submissions = api.paymentSubmissions()
                val settings = api.paymentReceiving()
                paymentMethod = settings.optString("methodType", "UPI")
                paymentLabel = settings.optString("displayName", "Payment")
                paymentActive = settings.optBoolean("active")
                onQrDataChange(settings.optString("qrDataUri"))
                val details = settings.optJSONObject("details") ?: org.json.JSONObject()
                upiId = details.optString("upiId")
                bankName = details.optString("bankName")
                accountName = details.optString("accountName")
                accountNumber = details.optString("accountNumber")
                ifsc = details.optString("ifsc")
            }.onFailure { message = it.message ?: "Owner dashboard refresh failed" }
            busy = false
        }
    }

    MaterialTheme {
        Scaffold { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!loggedIn) {
                    item { OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Password") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)) }
                    item {
                        Button(enabled = password.isNotBlank() && !busy, onClick = {
                            scope.launch {
                                busy = true
                                runCatching { api.login(password); loggedIn = true; password = ""; refresh() }
                                    .onFailure { message = it.message ?: "Owner authentication failed" }
                                busy = false
                            }
                        }) { Text(if (busy) "Please wait…" else "Continue") }
                    }
                } else {
                    item { Text("Owner password settings", style = MaterialTheme.typography.titleLarge) }
                    item { Text("Active passwords: ${ownerPasswords.length()} / 10. Passwords are stored as secure hashes; they cannot be viewed after saving.", style = MaterialTheme.typography.bodySmall) }
                    item { OutlinedTextField(passwordCurrent, { passwordCurrent = it }, Modifier.fillMaxWidth(), label = { Text("An existing Owner password (confirmation)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)) }
                    item { OutlinedTextField(passwordNew, { passwordNew = it }, Modifier.fillMaxWidth(), label = { Text("Add a new password (12–128 characters)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)) }
                    item {
                        Button(enabled = !busy && passwordCurrent.isNotBlank() && passwordNew.length in 12..128 && ownerPasswords.length() < 10, onClick = {
                            scope.launch {
                                busy = true
                                runCatching {
                                    api.addOwnerPassword(passwordCurrent, passwordNew)
                                    ownerPasswords = api.ownerPasswords().optJSONArray("passwords") ?: JSONArray()
                                    passwordNew = ""
                                    message = "Additional Owner password saved and verified."
                                }.onFailure { message = it.message ?: "Could not add Owner password" }
                                busy = false
                            }
                        }) { Text("Add password") }
                    }
                    items((0 until ownerPasswords.length()).toList()) { index ->
                        val row = ownerPasswords.optJSONObject(index) ?: org.json.JSONObject()
                        Card(Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text("Owner password #${index + 1}", style = MaterialTheme.typography.titleMedium)
                                    Text("Added: ${row.optString("createdAt")}", style = MaterialTheme.typography.bodySmall)
                                }
                                Column {
                                    TextButton(enabled = !busy && passwordCurrent.isNotBlank() && passwordNew.length in 12..128, onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching {
                                                api.replaceOwnerPassword(row.optLong("id"), passwordCurrent, passwordNew)
                                                ownerPasswords = api.ownerPasswords().optJSONArray("passwords") ?: JSONArray()
                                                passwordNew = ""
                                                message = "Selected Owner password updated."
                                            }.onFailure { message = it.message ?: "Could not update password" }
                                            busy = false
                                        }
                                    }) { Text("Edit") }
                                    TextButton(enabled = !busy && ownerPasswords.length() > 1 && passwordCurrent.isNotBlank(), onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching {
                                                api.removeOwnerPassword(row.optLong("id"), passwordCurrent)
                                                ownerPasswords = api.ownerPasswords().optJSONArray("passwords") ?: JSONArray()
                                                message = "Selected password removed."
                                            }.onFailure { message = it.message ?: "Could not remove password" }
                                            busy = false
                                        }
                                    }) { Text("Remove") }
                                }
                            }
                        }
                    }
                    item { Text("Parent access policy: FREE • UNLIMITED • LIFETIME", style = MaterialTheme.typography.titleMedium) }
                    item { Text("Parent Mode remains free permanently. This does not waive any separate Kids-device consent or device permission requirements.", style = MaterialTheme.typography.bodySmall) }
                    item { Divider() }
                    item { Text("Subscription plans", style = MaterialTheme.typography.titleLarge) }
                    item { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Plan name") }) }
                    item { OutlinedTextField(amount, { amount = it.filter { ch -> ch.isDigit() || ch == '.' }.take(10) }, Modifier.fillMaxWidth(), label = { Text("Price (INR)") }) }
                    item { OutlinedTextField(durationValue, { durationValue = it.filter(Char::isDigit).take(7) }, Modifier.fillMaxWidth(), label = { Text("Duration value") }) }
                    item { OutlinedTextField(durationUnit, { durationUnit = it.uppercase().filter(Char::isLetter).take(7) }, Modifier.fillMaxWidth(), label = { Text("Unit: MINUTES / HOURS / DAYS / MONTHS / YEARS") }) }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Checkbox(checked = planActive, onCheckedChange = { planActive = it })
                            Text("Plan active (available to Parents)", modifier = Modifier.padding(top = 12.dp))
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = !busy && name.isNotBlank() && amount.isNotBlank() && durationValue.isNotBlank(), onClick = {
                                scope.launch {
                                    busy = true
                                    runCatching {
                                        val price = (amount.toDouble() * 100).toLong()
                                        val id = editingPlanId
                                        val savedId = if (id == null)
                                            api.createPlan(name.trim(), price, durationValue.toInt(), durationUnit, planActive).getString("id")
                                        else api.updatePlan(id, name.trim(), price, durationValue.toInt(), durationUnit, planActive).getString("id")
                                        plans = api.plans()
                                        val saved = (0 until plans.length()).mapNotNull { plans.optJSONObject(it) }
                                            .firstOrNull { it.optString("id") == savedId }
                                        if (saved == null || saved.optString("name") != name.trim() ||
                                            saved.optLong("amountPaise") != price ||
                                            saved.optInt("durationValue") != durationValue.toInt() ||
                                            saved.optString("durationUnit") != durationUnit ||
                                            saved.optBoolean("active") != planActive)
                                            throw IllegalStateException("Plan save could not be verified from the server.")
                                        name = ""; amount = ""; durationValue = "1"; durationUnit = "HOURS"
                                        editingPlanId = null; planActive = true
                                        message = if (id == null) "Plan created and loaded from server." else "Plan updated and verified from server."
                                    }.onFailure { message = it.message ?: "Plan could not be saved" }
                                    busy = false
                                }
                            }) { Text(if (editingPlanId == null) "Create paid plan" else "Save plan changes") }
                            if (editingPlanId != null) OutlinedButton(enabled = !busy, onClick = {
                                editingPlanId = null; name = ""; amount = ""; durationValue = "1"; durationUnit = "HOURS"; planActive = true
                            }) { Text("Cancel edit") }
                        }
                    }
                    item { Text("Configured plans: ${plans.length()}") }
                    items((0 until plans.length()).toList()) { index ->
                        val plan = plans.optJSONObject(index) ?: org.json.JSONObject()
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text(plan.optString("name"), style = MaterialTheme.typography.titleMedium)
                                Text("₹${plan.optLong("amountPaise") / 100.0} • ${plan.optInt("durationValue")} ${plan.optString("durationUnit")}", style = MaterialTheme.typography.bodySmall)
                                Text(if (plan.optBoolean("active") && plan.optBoolean("isPublic")) "PUBLIC • ACTIVE" else "HIDDEN / INACTIVE", style = MaterialTheme.typography.labelSmall)
                                TextButton(onClick = {
                                    editingPlanId = plan.optString("id")
                                    name = plan.optString("name")
                                    amount = (plan.optLong("amountPaise") / 100.0).toString()
                                    durationValue = plan.optInt("durationValue").toString()
                                    durationUnit = plan.optString("durationUnit")
                                    planActive = plan.optBoolean("active")
                                    message = "Editing ${plan.optString("name")}"
                                }) { Text("Edit plan") }
                            }
                        }
                    }
                    item { Divider() }
                    item { Divider() }
                    item { Text("Owner Master Parent Account Control", style = MaterialTheme.typography.titleLarge) }
                    item { Text("Private Owner-only controls. Changes are applied per Parent account. Block/Delete require confirmation.", style = MaterialTheme.typography.bodySmall) }
                    item { Text("Public Parent Accounts: ${parentAccounts.length()}", style = MaterialTheme.typography.titleMedium) }
                    if (parentAccounts.length() == 0) item { Text("No Parent accounts registered yet.") }
                    items((0 until parentAccounts.length()).toList()) { index ->
                        val account = parentAccounts.optJSONObject(index) ?: org.json.JSONObject()
                        val parentId = account.optString("parentDeviceId")
                        val currentFeatures = account.optJSONArray("enabledFeatures") ?: JSONArray()
                        val featureKeys = listOf(
                            "PAIRING","PLANS_PAYMENTS","LIVE_LOCATION","LOCATION_HISTORY","APP_USAGE","DEVICE_STATUS",
                            "SAFETY_ALERTS","DEVICE_MANAGEMENT","SUPPORT","MULTI_DEVICE_LINKING","MULTIPLE_KIDS_MANAGEMENT",
                            "BACKGROUND_SYNC","DEVICE_REPORTS","DEVICE_ACTIVITY_HISTORY","PERMISSION_CENTER",
                            "FAMILY_DATA_DASHBOARD","SAFE_PLACES_GEOFENCE","ROUTINES_SCREEN_TIME","DATA_EXPORT","GUARDIAN_MANAGEMENT"
                        )
                        val featureLabels = mapOf(
                            "PAIRING" to "Parent / Kids Pairing",
                            "PLANS_PAYMENTS" to "Plans & Payments",
                            "LIVE_LOCATION" to "Live Location",
                            "LOCATION_HISTORY" to "Location History",
                            "APP_USAGE" to "App Usage Monitoring",
                            "DEVICE_STATUS" to "Device Health / Status",
                            "SAFETY_ALERTS" to "Emergency / Safety Alerts",
                            "DEVICE_MANAGEMENT" to "Device Management",
                            "SUPPORT" to "Support",
                            "MULTI_DEVICE_LINKING" to "Multi-Device Linking",
                            "MULTIPLE_KIDS_MANAGEMENT" to "Multiple Kids Management",
                            "BACKGROUND_SYNC" to "Background Synchronization",
                            "DEVICE_REPORTS" to "Device Reports",
                            "DEVICE_ACTIVITY_HISTORY" to "Device Activity History",
                            "PERMISSION_CENTER" to "20-Item Permission Centre",
                            "FAMILY_DATA_DASHBOARD" to "Family Data Dashboard",
                            "SAFE_PLACES_GEOFENCE" to "Safe Places & Geofence",
                            "ROUTINES_SCREEN_TIME" to "Routines & Screen Time",
                            "DATA_EXPORT" to "Data Export / Downloads",
                            "GUARDIAN_MANAGEMENT" to "Guardian / Family Management"
                        )
                        val selected = remember(parentId, currentFeatures.toString()) {
                            mutableStateListOf<String>().apply {
                                for (i in 0 until currentFeatures.length()) add(currentFeatures.optString(i))
                            }
                        }
                        var selectedStatus by remember(parentId, account.optString("accountStatus")) {
                            mutableStateOf(account.optString("accountStatus", "ACTIVE"))
                        }
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("Parent: ${account.optString("displayName").ifBlank { parentId }}", style = MaterialTheme.typography.titleMedium)
                                Text("Account ID: $parentId", style = MaterialTheme.typography.bodySmall)
                                Text("Parent Device ID: $parentId", style = MaterialTheme.typography.bodySmall)
                                Text("Last seen: ${account.optString("lastSeenAt", "Unknown")}", style = MaterialTheme.typography.bodySmall)
                                Text("Plan: ${account.optString("subscriptionPlan", "NONE")} • Payment: ${account.optString("paymentStatus", "UNPAID")}", style = MaterialTheme.typography.bodySmall)
                                Text("Permit: ${account.optString("permitStatus", "NONE")} • Expiry: ${account.optString("expiryDate", "—")}", style = MaterialTheme.typography.bodySmall)
                                val linkedKids = account.optJSONArray("connectedKidsDevices") ?: JSONArray()
                                Text("Connected Kids devices: ${linkedKids.length()}", style = MaterialTheme.typography.labelMedium)
                                for (kidIndex in 0 until linkedKids.length()) {
                                    val kid = linkedKids.optJSONObject(kidIndex) ?: org.json.JSONObject()
                                    Text("Kids: ${kid.optString("kidsDeviceId")} • Device: ${kid.optString("deviceStatus")} • Permit: ${kid.optString("permitStatus")} • ${kid.optString("planName")} • ${kid.optString("expiresAt")}", style = MaterialTheme.typography.bodySmall)
                                }
                                var editedDisplayName by remember(parentId) { mutableStateOf(account.optString("displayName")) }
                                var accessNote by remember(parentId) { mutableStateOf(account.optString("note")) }
                                var temporaryDisableHours by remember(parentId) { mutableStateOf("24") }
                                Text("Account status: $selectedStatus", style = MaterialTheme.typography.labelLarge)
                                if (account.optString("suspendedUntil").isNotBlank())
                                    Text("Temporary disable until: ${account.optString("suspendedUntil")}", style = MaterialTheme.typography.bodySmall)
                                OutlinedTextField(editedDisplayName, { editedDisplayName = it.take(100) },
                                    modifier = Modifier.fillMaxWidth(), label = { Text("Edit account display name") }, singleLine = true)
                                OutlinedTextField(accessNote, { accessNote = it.take(240) },
                                    modifier = Modifier.fillMaxWidth(), label = { Text("Owner note / reason (max 240 characters)") }, minLines = 2)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("ACTIVE","SUSPENDED","BLACKLISTED").forEach { status ->
                                        TextButton(enabled = !busy && selectedStatus != status, onClick = {
                                            if (status == "BLACKLISTED") { pendingParentNote = accessNote; confirmDeleteParent = "BLACKLIST:$parentId" }
                                            else scope.launch {
                                                busy = true
                                                runCatching {
                                                    api.updateParentAccess(parentId, status, JSONArray(selected.toList()), note = accessNote, displayName = editedDisplayName)
                                                    selectedStatus = status
                                                    parentAccounts = api.parentAccessAccounts()
                                                    auditRows = api.parentAccessAudit()
                                                    message = "Parent account status updated: $status"
                                                }.onFailure { message = it.message ?: "Account status update failed" }
                                                busy = false
                                            }
                                        }) { Text(status) }
                                    }
                                    TextButton(enabled = !busy && selectedStatus != "ACTIVE", onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching {
                                                api.updateParentAccess(parentId, "ACTIVE", JSONArray(selected.toList()), note = accessNote, displayName = editedDisplayName)
                                                selectedStatus = "ACTIVE"
                                                parentAccounts = api.parentAccessAccounts()
                                                auditRows = api.parentAccessAudit()
                                                message = "Parent account restored and activated."
                                            }.onFailure { message = it.message ?: "Restore failed" }
                                            busy = false
                                        }
                                    }) { Text("Restore / Unblock") }
                                }
                                OutlinedTextField(temporaryDisableHours, { temporaryDisableHours = it.filter(Char::isDigit).take(4) },
                                    modifier = Modifier.fillMaxWidth(), label = { Text("Temporary disable duration (hours)") }, singleLine = true)
                                OutlinedButton(enabled = !busy && (temporaryDisableHours.toIntOrNull() ?: 0) in 1..8760,
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching {
                                                api.updateParentAccess(parentId, "SUSPENDED", JSONArray(selected.toList()),
                                                    note = accessNote, displayName = editedDisplayName,
                                                    temporaryDisableMinutes = temporaryDisableHours.toInt() * 60)
                                                selectedStatus = "SUSPENDED"
                                                parentAccounts = api.parentAccessAccounts()
                                                auditRows = api.parentAccessAudit()
                                                message = "Parent temporarily disabled for $temporaryDisableHours hours."
                                            }.onFailure { message = it.message ?: "Temporary disable failed" }
                                            busy = false
                                        }
                                    }, modifier = Modifier.fillMaxWidth()) { Text("Temporary Disable") }
                                Text("Individual feature access", style = MaterialTheme.typography.titleSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(enabled = !busy, onClick = { selected.clear(); selected.addAll(featureKeys) }) { Text("Allow All Features") }
                                    TextButton(enabled = !busy, onClick = { selected.clear() }) { Text("Disable All Features") }
                                }
                                Text("Active: ${selected.joinToString().ifBlank { "None" }}", style = MaterialTheme.typography.bodySmall)
                                Text("Disabled: ${featureKeys.filterNot { selected.contains(it) }.joinToString().ifBlank { "None" }}", style = MaterialTheme.typography.bodySmall)
                                featureKeys.forEach { key ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(featureLabels[key] ?: key, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                        Checkbox(checked = selected.contains(key), enabled = !busy, onCheckedChange = { enabled ->
                                            if (enabled && !selected.contains(key)) selected.add(key)
                                            if (!enabled) selected.remove(key)
                                        })
                                    }
                                }
                                Button(enabled = !busy, onClick = {
                                    scope.launch {
                                        busy = true
                                        runCatching {
                                            api.updateParentAccess(parentId, selectedStatus, JSONArray(selected.toList()), note = accessNote, displayName = editedDisplayName)
                                            parentAccounts = api.parentAccessAccounts()
                                            auditRows = api.parentAccessAudit()
                                            message = "Individual features saved for this Parent account."
                                        }.onFailure { message = it.message ?: "Feature settings could not be saved" }
                                        busy = false
                                    }
                                }, modifier = Modifier.fillMaxWidth()) { Text("Save Individual Feature Settings") }
                                OutlinedButton(enabled = !busy, onClick = { confirmDeleteParent = "DELETE:$parentId" }, modifier = Modifier.fillMaxWidth()) { Text("Delete access & revoke all Parent permits") }
                                OutlinedButton(enabled = !busy, onClick = {
                                    scope.launch {
                                        busy = true
                                        runCatching {
                                            val result = api.parentAccessAudit(parentId)
                                            auditRows = result
                                            message = "Loaded account action history."
                                        }.onFailure { message = it.message ?: "Unable to load account history" }
                                        busy = false
                                    }
                                }, modifier = Modifier.fillMaxWidth()) { Text("View Account Action History") }
                                OutlinedButton(enabled = !busy, onClick = {
                                    scope.launch {
                                        busy = true
                                        runCatching {
                                            selectedKidsParentId = parentId
                                            kidsDeviceRows = api.parentKidsDevices(parentId)
                                            message = "Loaded linked Kids devices for this Parent only."
                                        }.onFailure { message = it.message ?: "Unable to load Kids devices" }
                                        busy = false
                                    }
                                }, modifier = Modifier.fillMaxWidth()) { Text("Manage Connected Kids Devices") }
                            }
                        }
                    }
                    if (selectedKidsParentId.isNotBlank()) {
                        item { Text("Individual Kids Device Control • Parent: $selectedKidsParentId", style = MaterialTheme.typography.titleMedium) }
                        if (kidsDeviceRows.length() == 0) item { Text("No linked Kids devices for this Parent.") }
                        items((0 until kidsDeviceRows.length()).toList()) { index ->
                            val device = kidsDeviceRows.optJSONObject(index) ?: org.json.JSONObject()
                            val kidsId = device.optString("kidsDeviceId")
                            val available = listOf("LIVE_LOCATION","LOCATION_HISTORY","APP_USAGE","DEVICE_STATUS","SAFETY_ALERTS","BACKGROUND_SYNC","DEVICE_REPORTS","DEVICE_ACTIVITY_HISTORY")
                            val featuresJson = device.optJSONArray("enabledFeatures") ?: JSONArray()
                            val selectedDeviceFeatures = remember(kidsId, featuresJson.toString()) {
                                mutableStateListOf<String>().apply { for (i in 0 until featuresJson.length()) add(featuresJson.optString(i)) }
                            }
                            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Kids Device: $kidsId", style = MaterialTheme.typography.titleSmall)
                                Text("Device: ${device.optString("deviceStatus")} • Permit: ${device.optString("permitStatus")} • Plan: ${device.optString("planName")}", style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(enabled = !busy, onClick = { selectedDeviceFeatures.clear(); selectedDeviceFeatures.addAll(available) }) { Text("Allow All Device Features") }
                                    TextButton(enabled = !busy, onClick = { selectedDeviceFeatures.clear() }) { Text("Disable All Device Features") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    listOf("ACTIVE","SUSPENDED","BLOCKED").forEach { state ->
                                        TextButton(enabled = !busy, onClick = {
                                            scope.launch {
                                                busy = true
                                                runCatching {
                                                    api.updateKidsDeviceAccess(selectedKidsParentId,kidsId,state,JSONArray(selectedDeviceFeatures.toList()))
                                                    kidsDeviceRows = api.parentKidsDevices(selectedKidsParentId)
                                                    auditRows = api.parentAccessAudit()
                                                    message = "Kids device access set to $state for this Parent link."
                                                }.onFailure { message = it.message ?: "Device access update failed" }
                                                busy = false
                                            }
                                        }) { Text(if (state == "ACTIVE" && device.optString("deviceStatus") == "BLOCKED") "Unblock" else if (state == "ACTIVE" && device.optString("deviceStatus") == "SUSPENDED") "Restore" else state) }
                                    }
                                    TextButton(enabled = !busy, onClick = { confirmRemoveKids = "$selectedKidsParentId|$kidsId" }) { Text("Disconnect / Remove") }
                                }
                                available.forEach { feature ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(feature.replace('_',' '), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                        Checkbox(checked = selectedDeviceFeatures.contains(feature), enabled = !busy, onCheckedChange = { on ->
                                            if (on && !selectedDeviceFeatures.contains(feature)) selectedDeviceFeatures.add(feature)
                                            if (!on) selectedDeviceFeatures.remove(feature)
                                        })
                                    }
                                }
                                Button(enabled = !busy, onClick = {
                                    scope.launch {
                                        busy = true
                                        runCatching {
                                            api.updateKidsDeviceAccess(selectedKidsParentId,kidsId,device.optString("deviceStatus","ACTIVE"),JSONArray(selectedDeviceFeatures.toList()))
                                            kidsDeviceRows = api.parentKidsDevices(selectedKidsParentId)
                                            message = "Kids device feature settings saved."
                                        }.onFailure { message = it.message ?: "Device feature settings failed" }
                                        busy = false
                                    }
                                }) { Text("Save Device Features") }
                            } }
                        }
                    }
                    item { if (confirmRemoveKids.isNotBlank()) {
                        val parts = confirmRemoveKids.split("|")
                        AlertDialog(onDismissRequest = { confirmRemoveKids = "" },
                            title = { Text("Remove Kids device link?") },
                            text = { Text("This revokes only this Parent–Kids link and its Permit. Other Parent links for this Kids device are not changed.") },
                            confirmButton = { TextButton(onClick = {
                                confirmRemoveKids = ""
                                scope.launch {
                                    busy = true
                                    runCatching {
                                        api.updateKidsDeviceAccess(parts[0],parts[1],"REMOVED",JSONArray())
                                        kidsDeviceRows = api.parentKidsDevices(parts[0])
                                        auditRows = api.parentAccessAudit()
                                        message = "This Parent–Kids link was removed."
                                    }.onFailure { message = it.message ?: "Device removal failed" }
                                    busy = false
                                }
                            }) { Text("Confirm Remove") } },
                            dismissButton = { TextButton(onClick = { confirmRemoveKids = "" }) { Text("Cancel") } })
                    } }
                    item { if (confirmDeleteParent.startsWith("BLOCK:")) {
                        val target = confirmDeleteParent.removePrefix("BLOCK:")
                        AlertDialog(onDismissRequest = { confirmDeleteParent = "" },
                            title = { Text("Confirm Parent block") },
                            text = { Text("Block this Parent account? The account will lose access until Owner restores it.") },
                            confirmButton = { TextButton(onClick = {
                                confirmDeleteParent = ""
                                scope.launch {
                                    busy = true
                                    runCatching {
                                        val selectedAccount = (0 until parentAccounts.length()).mapNotNull { parentAccounts.optJSONObject(it) }
                                            .firstOrNull { it.optString("parentDeviceId") == target }
                                        val features = selectedAccount?.optJSONArray("enabledFeatures") ?: JSONArray()
                                        api.updateParentAccess(target, "BLOCKED", features, confirmed = true, displayName = selectedAccount?.optString("displayName"))
                                        parentAccounts = api.parentAccessAccounts()
                                        auditRows = api.parentAccessAudit()
                                        message = "Parent account blocked."
                                    }.onFailure { message = it.message ?: "Block failed" }
                                    busy = false
                                }
                            }) { Text("Confirm Block") } },
                            dismissButton = { TextButton(onClick = { confirmDeleteParent = "" }) { Text("Cancel") } })
                    } }
                    item { if (confirmDeleteParent.startsWith("BLACKLIST:")) {
                        val target = confirmDeleteParent.removePrefix("BLACKLIST:")
                        AlertDialog(onDismissRequest = { confirmDeleteParent = "" },
                            title = { Text("Blacklist this Parent?") },
                            text = { Text("This permanently blocks this Parent account until the Owner explicitly restores it. Linked Kids access through this Parent will be blocked. The Owner note will be recorded in the audit log.") },
                            confirmButton = { TextButton(onClick = {
                                confirmDeleteParent = ""
                                scope.launch {
                                    busy = true
                                    runCatching {
                                        val selectedAccount = (0 until parentAccounts.length()).mapNotNull { parentAccounts.optJSONObject(it) }
                                            .firstOrNull { it.optString("parentDeviceId") == target }
                                        val features = selectedAccount?.optJSONArray("enabledFeatures") ?: JSONArray()
                                        api.updateParentAccess(target, "BLACKLISTED", features, note = pendingParentNote, confirmed = true,
                                            displayName = selectedAccount?.optString("displayName"))
                                        parentAccounts = api.parentAccessAccounts()
                                        auditRows = api.parentAccessAudit()
                                        message = "Parent added to blacklist."
                                    }.onFailure { message = it.message ?: "Blacklist action failed" }
                                    busy = false
                                }
                            }) { Text("Confirm Blacklist") } },
                            dismissButton = { TextButton(onClick = { confirmDeleteParent = "" }) { Text("Cancel") } })
                    } }
                    item { if (confirmDeleteParent.startsWith("DELETE:")) {
                        val target = confirmDeleteParent.removePrefix("DELETE:")
                        AlertDialog(onDismissRequest = { confirmDeleteParent = "" },
                            title = { Text("Delete Parent access and revoke permits?") },
                            text = { Text("This soft-deletes the Parent access record, revokes all linked permits and keeps a minimal audit record. The Parent loses access; restoration, if needed, requires an explicit Owner action and new pairing/permits.") },
                            confirmButton = { TextButton(onClick = {
                                confirmDeleteParent = ""
                                scope.launch {
                                    busy = true
                                    runCatching {
                                        api.deleteParentAccess(target)
                                        parentAccounts = api.parentAccessAccounts()
                                        auditRows = api.parentAccessAudit()
                                        message = "Parent account access deleted and revoked."
                                    }.onFailure { message = it.message ?: "Delete failed" }
                                    busy = false
                                }
                            }) { Text("Delete permanently") } },
                            dismissButton = { TextButton(onClick = { confirmDeleteParent = "" }) { Text("Cancel") } })
                    } }
                    item { Text("Owner Action History", style = MaterialTheme.typography.titleMedium) }
                    if (auditRows.length() == 0) item { Text("No Owner access actions recorded yet.", style = MaterialTheme.typography.bodySmall) }
                    items((0 until auditRows.length()).toList()) { index ->
                        val audit = auditRows.optJSONObject(index) ?: org.json.JSONObject()
                        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(10.dp)) {
                            Text(audit.optString("action"), style = MaterialTheme.typography.titleSmall)
                            Text("By: ${audit.optString("actor", "OWNER")} • Parent: ${audit.optString("parentDeviceId")} • Kids: ${audit.optString("kidsDeviceId")}", style = MaterialTheme.typography.bodySmall)
                            Text((audit.optJSONObject("details")?.toString() ?: ""), style = MaterialTheme.typography.bodySmall)
                            Text(audit.optString("createdAt"), style = MaterialTheme.typography.bodySmall)
                        } }
                    }
                    item { Divider() }
                    item { Text("Individual Free Access Approval", style = MaterialTheme.typography.titleLarge) }
                    item { Text("Only Owner can issue a temporary free Permit to one selected Parent + Kids device pair. Device IDs stay in this private dashboard.", style = MaterialTheme.typography.bodySmall) }
                    item { OutlinedTextField(freeParentId, { freeParentId = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Parent Device ID") }, singleLine = true) }
                    item { OutlinedTextField(freeKidsId, { freeKidsId = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Kids Device ID") }, singleLine = true) }
                    item { OutlinedTextField(freeDurationValue, { freeDurationValue = it.filter(Char::isDigit).take(5) }, Modifier.fillMaxWidth(), label = { Text("Free duration value") }, singleLine = true) }
                    item { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("HOURS", "DAYS", "MONTHS", "YEARS").forEach { unit ->
                            TextButton(onClick = { freeDurationUnit = unit }) { Text(if (freeDurationUnit == unit) "✓ $unit" else unit) }
                        }
                    } }
                    item { Button(enabled = !busy && freeParentId.isNotBlank() && freeKidsId.isNotBlank() && freeDurationValue.toIntOrNull() != null, onClick = {
                        scope.launch {
                            busy = true
                            runCatching {
                                val grant = api.grantFreeAccess(freeParentId,freeKidsId,freeDurationValue.toInt(),freeDurationUnit)
                                freeGrants = api.freeAccessGrants()
                                auditRows = api.parentAccessAudit()
                                message = "Free access approved. Expires: " + grant.optString("expiresAt")
                                freeParentId = ""; freeKidsId = ""; freeDurationValue = "1"; freeDurationUnit = "HOURS"
                            }.onFailure { message = it.message ?: "Free access could not be approved" }
                            busy = false
                        }
                    }) { Text("Approve Free Access") } }
                    item { Text("Owner-issued Free Access records", style = MaterialTheme.typography.titleMedium) }
                    if (freeGrants.length() == 0) item { Text("No Owner-issued free access records.") }
                    items((0 until freeGrants.length()).toList()) { index ->
                        val grant = freeGrants.optJSONObject(index) ?: org.json.JSONObject()
                        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Parent: ${grant.optString("parentDeviceId")}")
                            Text("Kids: ${grant.optString("kidsDeviceId")}")
                            Text("Duration: ${grant.optInt("durationValue")} ${grant.optString("durationUnit")}")
                            Text("Expires: ${grant.optString("expiresAt")}")
                            Text(if (grant.optBoolean("revoked")) "REVOKED" else if (grant.optBoolean("active")) "ACTIVE" else "EXPIRED")
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (!grant.optBoolean("revoked") && grant.optBoolean("active")) {
                                    OutlinedButton(enabled = !busy, onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching {
                                                api.revokeFreeAccess(grant.optString("permitId"))
                                                freeGrants = api.freeAccessGrants()
                                                auditRows = api.parentAccessAudit()
                                                message = "Free access revoked."
                                            }.onFailure { message = it.message ?: "Unable to revoke free access" }
                                            busy = false
                                        }
                                    }) { Text("Deactivate / Revoke") }
                                } else if (grant.optBoolean("revoked")) {
                                    OutlinedButton(enabled = !busy, onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching {
                                                api.activateFreeAccess(grant.optString("permitId"))
                                                freeGrants = api.freeAccessGrants()
                                                auditRows = api.parentAccessAudit()
                                                message = "Free access activated again."
                                            }.onFailure { message = it.message ?: "Permit cannot be reactivated" }
                                            busy = false
                                        }
                                    }) { Text("Activate") }
                                }
                                OutlinedButton(enabled = !busy, onClick = {
                                    extendPermitId = grant.optString("permitId")
                                    extendDurationValue = "1"
                                    extendDurationUnit = "DAYS"
                                }) { Text("Extend duration") }
                            }
                        } }
                    }
                    item { if (extendPermitId.isNotBlank()) {
                        AlertDialog(onDismissRequest = { extendPermitId = "" },
                            title = { Text("Extend Free Permit") },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(extendDurationValue, { extendDurationValue = it.filter(Char::isDigit).take(5) },
                                        label = { Text("Additional duration") }, singleLine = true)
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        listOf("HOURS","DAYS","MONTHS","YEARS").forEach { unit ->
                                            TextButton(onClick = { extendDurationUnit = unit }) {
                                                Text(if (extendDurationUnit == unit) "✓ $unit" else unit)
                                            }
                                        }
                                    }
                                }
                            },
                            confirmButton = { TextButton(enabled = !busy && (extendDurationValue.toIntOrNull() ?: 0) > 0, onClick = {
                                val permit = extendPermitId
                                val value = extendDurationValue.toIntOrNull() ?: 0
                                val unit = extendDurationUnit
                                extendPermitId = ""
                                scope.launch {
                                    busy = true
                                    runCatching {
                                        val result = api.extendFreeAccess(permit,value,unit)
                                        freeGrants = api.freeAccessGrants()
                                        auditRows = api.parentAccessAudit()
                                        message = "Free Permit extended until ${result.optString("expiresAt")}."
                                    }.onFailure { message = it.message ?: "Free Permit extension failed" }
                                    busy = false
                                }
                            }) { Text("Extend") } },
                            dismissButton = { TextButton(onClick = { extendPermitId = "" }) { Text("Cancel") } })
                    } }
                    item { Divider() }
                    item { Text("Owner controlled payment receiving", style = MaterialTheme.typography.titleLarge) }
                    item { Text("Only one method is stored at a time. Saving replaces the previous method; deactivation hides payment details from Parents.", style = MaterialTheme.typography.bodySmall) }
                    item { Text("Current type: $paymentMethod", style = MaterialTheme.typography.labelLarge) }
                    item { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("UPI", "GOOGLE_PAY_UPI", "BANK_ACCOUNT", "BUSINESS_BANK_ACCOUNT", "QR_CODE").forEach { type ->
                            TextButton(onClick = { paymentMethod = type }) { Text(type.replace('_', ' ')) }
                        }
                    } }
                    item { OutlinedTextField(paymentLabel, { paymentLabel = it }, Modifier.fillMaxWidth(), label = { Text("Public display name") }) }
                    if (paymentMethod == "UPI" || paymentMethod == "GOOGLE_PAY_UPI") item { OutlinedTextField(upiId, { upiId = it }, Modifier.fillMaxWidth(), label = { Text("UPI ID") }) }
                    if (paymentMethod == "BANK_ACCOUNT" || paymentMethod == "BUSINESS_BANK_ACCOUNT") {
                        item { OutlinedTextField(accountName, { accountName = it }, Modifier.fillMaxWidth(), label = { Text("Account holder / business name") }) }
                        item { OutlinedTextField(accountNumber, { accountNumber = it.filter(Char::isLetterOrDigit).take(34) }, Modifier.fillMaxWidth(), label = { Text("Account number") }) }
                        item { OutlinedTextField(bankName, { bankName = it }, Modifier.fillMaxWidth(), label = { Text("Bank name") }) }
                        item { OutlinedTextField(ifsc, { ifsc = it.uppercase().take(11) }, Modifier.fillMaxWidth(), label = { Text("IFSC") }) }
                    }
                    if (paymentMethod == "QR_CODE") {
                        item { Button(onClick = onPickQr) { Text("Upload payment QR code") } }
                        item { Text(if (qrDataUri.isNotBlank()) "QR image selected." else "Choose a PNG, JPEG or WebP QR image.", style = MaterialTheme.typography.bodySmall) }
                        item { if (qrDataUri.isNotBlank()) OutlinedButton(onClick = { onQrDataChange("") }) { Text("Clear selected QR") } }
                    }
                    item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Checkbox(checked = paymentActive, onCheckedChange = { paymentActive = it })
                        Text("Activate this payment method", modifier = Modifier.padding(top = 12.dp))
                    } }
                    item { Button(enabled = !busy && paymentLabel.isNotBlank(), onClick = {
                        scope.launch {
                            busy = true
                            runCatching {
                                val details = org.json.JSONObject()
                                if (paymentMethod == "UPI" || paymentMethod == "GOOGLE_PAY_UPI") details.put("upiId", upiId.trim())
                                if (paymentMethod == "BANK_ACCOUNT" || paymentMethod == "BUSINESS_BANK_ACCOUNT") details.put("accountName", accountName.trim()).put("accountNumber", accountNumber.trim()).put("bankName", bankName.trim()).put("ifsc", ifsc.trim())
                                api.savePaymentReceiving(paymentMethod, paymentLabel.trim(), details, if (paymentMethod == "QR_CODE") qrDataUri else null, paymentActive)
                                val persisted = api.paymentReceiving()
                                val persistedDetails = persisted.optJSONObject("details") ?: org.json.JSONObject()
                                val expectedQr = if (paymentMethod == "QR_CODE") qrDataUri else ""
                                val detailsMatch = persistedDetails.length() == details.length() &&
                                    details.keys().asSequence().all { key -> persistedDetails.optString(key) == details.optString(key) }
                                if (persisted.optString("methodType") != paymentMethod ||
                                    persisted.optString("displayName") != paymentLabel.trim() ||
                                    persisted.optBoolean("active") != paymentActive ||
                                    !detailsMatch || persisted.optString("qrDataUri") != expectedQr)
                                    throw IllegalStateException("Payment settings save could not be verified from the server.")
                                paymentMethod = persisted.optString("methodType", paymentMethod)
                                paymentLabel = persisted.optString("displayName", paymentLabel)
                                paymentActive = persisted.optBoolean("active")
                                onQrDataChange(persisted.optString("qrDataUri"))
                                upiId = persistedDetails.optString("upiId")
                                accountName = persistedDetails.optString("accountName")
                                accountNumber = persistedDetails.optString("accountNumber")
                                bankName = persistedDetails.optString("bankName")
                                ifsc = persistedDetails.optString("ifsc")
                                message = "Payment settings saved and verified from server."
                                refresh()
                            }.onFailure { message = it.message ?: "Payment settings could not be saved" }
                            busy = false
                        }
                    }) { Text("Save payment settings") } }
                    item { OutlinedButton(enabled = !busy, onClick = { scope.launch { busy = true; runCatching { api.deletePaymentReceiving(); paymentActive = false; message = "Payment method deactivated and hidden."; refresh() }.onFailure { message = it.message ?: "Unable to deactivate" }; busy = false } }) { Text("Deactivate / Delete payment method") } }
                    item { Text("Pending manual payment verification", style = MaterialTheme.typography.titleLarge) }
                    if (submissions.length() == 0) item { Text("No pending transaction references.") }
                    items((0 until submissions.length()).toList()) { index ->
                        val row = submissions.optJSONObject(index) ?: org.json.JSONObject()
                        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("Transaction: ${row.optString("transactionId")}", style = MaterialTheme.typography.titleMedium)
                            Text("Amount: ₹${row.optLong("amountPaise") / 100.0} • Kids: ${row.optString("kidsDeviceId")}", style = MaterialTheme.typography.bodySmall)
                            Text("Parent: ${row.optString("parentDeviceId")} • ${row.optString("submittedAt")}", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = !busy, onClick = { scope.launch { busy = true; runCatching { api.approvePaymentSubmission(row.optString("submissionId")); message = "Payment verified and Permit approved."; refresh() }.onFailure { message = it.message ?: "Approval failed" }; busy = false } }) { Text("Verify & approve Permit") }
                                OutlinedButton(enabled = !busy, onClick = { scope.launch { busy = true; runCatching { api.rejectPaymentSubmission(row.optString("submissionId")); message = "Submission rejected."; refresh() }.onFailure { message = it.message ?: "Rejection failed" }; busy = false } }) { Text("Reject") }
                            }
                        } }
                    }
                    item { Divider() }
                    item { Text("Lifetime access requests", style = MaterialTheme.typography.titleLarge) }
                    if (requests.length() == 0) item { Text("No pending Lifetime requests.") }
                    items((0 until requests.length()).toList()) { index ->
                        val row = requests.optJSONObject(index) ?: org.json.JSONObject()
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Parent: ${row.optString("parentDeviceId")}")
                                Text("Kids: ${row.optString("kidsDeviceId")}")
                                Text("Requested: ${row.optString("requestedAt")}")
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(enabled = !busy, onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching { api.approveLifetime(row.optString("requestId")); message = "Lifetime Permit issued." ; refresh() }
                                                .onFailure { message = it.message ?: "Approval failed" }
                                            busy = false
                                        }
                                    }) { Text("Approve") }
                                    OutlinedButton(enabled = !busy, onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching { api.rejectLifetime(row.optString("requestId")); message = "Request rejected."; refresh() }
                                                .onFailure { message = it.message ?: "Rejection failed" }
                                            busy = false
                                        }
                                    }) { Text("Reject") }
                                }
                            }
                        }
                    }
                    item { Divider() }
                    item { Text("WhatsApp support number", style = MaterialTheme.typography.titleLarge) }
                    item { OutlinedTextField(whatsapp, { whatsapp = it.filter(Char::isDigit).take(15) }, Modifier.fillMaxWidth(), label = { Text("Country code + number") }) }
                    item {
                        Button(enabled = !busy && whatsapp.length in 8..15, onClick = {
                            scope.launch {
                                busy = true
                                runCatching {
                                    api.saveSupportNumber(whatsapp)
                                    val persisted = api.supportNumber()
                                    if (persisted != whatsapp.filter(Char::isDigit)) throw IllegalStateException("WhatsApp number save could not be verified from the server.")
                                    whatsapp = persisted
                                    message = "WhatsApp support number saved and verified from server."
                                }.onFailure { message = it.message ?: "Unable to save support number" }
                                busy = false
                            }
                        }) { Text("Save WhatsApp number") }
                    }
                    item { OutlinedButton(onClick = { refresh() }, enabled = !busy) { Text("Refresh Owner data") } }
                }
                if (message.isNotBlank()) item { Text(message, color = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}
