package com.familysafety.app

import android.os.Bundle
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
        setContent { OwnerDashboard(api) }
    }
}

@Composable
private fun OwnerDashboard(api: OwnerApi) {
    var loggedIn by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var userId by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var durationValue by remember { mutableStateOf("1") }
    var durationUnit by remember { mutableStateOf("HOURS") }
    var requests by remember { mutableStateOf(JSONArray()) }
    var plans by remember { mutableStateOf(JSONArray()) }
    var whatsapp by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        scope.launch {
            busy = true
            runCatching {
                requests = api.lifetimeRequests()
                plans = api.plans()
                whatsapp = api.supportNumber()
            }.onFailure { message = it.message ?: "Owner dashboard refresh failed" }
            busy = false
        }
    }

    MaterialTheme {
        Scaffold { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { Text("Owner Console", style = MaterialTheme.typography.titleLarge) }
                if (!loggedIn) {
                    item { Text("Secure Owner access", style = MaterialTheme.typography.titleLarge) }
                    item { OutlinedTextField(userId, { userId = it }, Modifier.fillMaxWidth(), label = { Text("Owner ID (if configured)") }, singleLine = true) }
                    item { OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Owner password") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)) }
                    item {
                        Button(enabled = password.isNotBlank() && !busy, onClick = {
                            scope.launch {
                                busy = true
                                runCatching { api.login(password, userId); loggedIn = true; password = ""; refresh() }
                                    .onFailure { message = it.message ?: "Owner authentication failed" }
                                busy = false
                            }
                        }) { Text(if (busy) "Signing in…" else "Sign in") }
                    }
                } else {
                    item { Text("Subscription plans", style = MaterialTheme.typography.titleLarge) }
                    item { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Plan name") }) }
                    item { OutlinedTextField(amount, { amount = it.filter { ch -> ch.isDigit() || ch == '.' }.take(10) }, Modifier.fillMaxWidth(), label = { Text("Price (INR)") }) }
                    item { OutlinedTextField(durationValue, { durationValue = it.filter(Char::isDigit).take(7) }, Modifier.fillMaxWidth(), label = { Text("Duration value") }) }
                    item { OutlinedTextField(durationUnit, { durationUnit = it.uppercase().filter(Char::isLetter).take(7) }, Modifier.fillMaxWidth(), label = { Text("Unit: MINUTES / HOURS / DAYS / MONTHS / YEARS") }) }
                    item {
                        Button(enabled = !busy && name.isNotBlank() && amount.isNotBlank() && durationValue.isNotBlank(), onClick = {
                            scope.launch {
                                busy = true
                                runCatching {
                                    api.createPlan(name.trim(), (amount.toDouble() * 100).toLong(), durationValue.toInt(), durationUnit)
                                    name = ""; amount = ""; durationValue = "1"; durationUnit = "HOURS"
                                    plans = api.plans(); message = "Plan created."
                                }.onFailure { message = it.message ?: "Plan could not be created" }
                                busy = false
                            }
                        }) { Text("Create paid plan") }
                    }
                    item { Text("Configured plans: ${plans.length()}") }
                    items((0 until plans.length()).toList()) { index ->
                        val plan = plans.optJSONObject(index) ?: org.json.JSONObject()
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text(plan.optString("name"), style = MaterialTheme.typography.titleMedium)
                                Text("₹${plan.optLong("amountPaise") / 100.0} • ${plan.optInt("durationValue")} ${plan.optString("durationUnit")}", style = MaterialTheme.typography.bodySmall)
                                Text(if (plan.optBoolean("active") && plan.optBoolean("isPublic")) "PUBLIC • ACTIVE" else "HIDDEN / INACTIVE", style = MaterialTheme.typography.labelSmall)
                            }
                        }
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
                                runCatching { api.saveSupportNumber(whatsapp); message = "WhatsApp support number saved." }
                                    .onFailure { message = it.message ?: "Unable to save support number" }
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
