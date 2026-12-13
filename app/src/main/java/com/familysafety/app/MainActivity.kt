package com.familysafety.app

import android.os.Bundle
import android.widget.Toast
import android.content.Intent
import android.net.Uri
import android.content.ContentValues
import android.graphics.Paint
import android.graphics.BitmapFactory
import android.util.Base64
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.Duration
import org.json.JSONArray
import org.json.JSONObject
import com.razorpay.Checkout
import com.razorpay.PaymentData
import com.razorpay.PaymentResultWithDataListener
import androidx.lifecycle.lifecycleScope

private val Navy = Color(0xFF1E3A8A)
private val Blue = Color(0xFF2563EB)
private val Teal = Color(0xFF0D9488)
private val Canvas = Color(0xFFF8FAFC)
private val Ink = Color(0xFF0F172A)
private val Muted = Color(0xFF475569)
private val Danger = Color(0xFFEF4444)

class MainActivity : ComponentActivity(), PaymentResultWithDataListener {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Checkout.preload(applicationContext)
        val api = ParentApi(this)
        setContent { FamilyParentApp(api) }
    }

    fun launchRazorpay(order: JSONObject) {
        val localOrderId = order.optString("orderId")
        if (localOrderId.isBlank()) {
            Toast.makeText(this, "Payment order is invalid.", Toast.LENGTH_LONG).show()
            return
        }
        getSharedPreferences("family_parent", MODE_PRIVATE).edit()
            .putString("pending_payment_order_id", localOrderId).apply()
        val options = JSONObject().apply {
            put("name", "FAMILY SAFETY")
            put("description", "Parent subscription")
            put("currency", order.optString("currency", "INR"))
            put("amount", order.optLong("amountPaise"))
            put("order_id", order.optString("gatewayOrderId"))
            put("key", order.optString("keyId"))
            put("prefill", JSONObject())
            put("theme", JSONObject().put("color", "#1E3A8A"))
        }
        try {
            Checkout().open(this, options)
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: "Unable to open payment gateway", Toast.LENGTH_LONG).show()
        }
    }

    private fun verifyPendingPayment() {
        val prefs = getSharedPreferences("family_parent", MODE_PRIVATE)
        val localOrderId = prefs.getString("pending_payment_order_id", "").orEmpty()
        val paymentId = prefs.getString("pending_payment_id", "").orEmpty()
        val signature = prefs.getString("pending_payment_signature", "").orEmpty()
        lifecycleScope.launch {
            runCatching {
                check(localOrderId.isNotBlank() && paymentId.isNotBlank() && signature.isNotBlank()) {
                    "No payment verification is pending on this device."
                }
                ParentApi(this@MainActivity).verifyPayment(localOrderId, paymentId, signature)
            }.onSuccess { result ->
                prefs.edit().remove("pending_payment_order_id").remove("pending_payment_id")
                    .remove("pending_payment_signature").putString("last_permit_code", result.optString("permitCode")).apply()
                Toast.makeText(this@MainActivity, "Payment verified. Permit ${result.optString("permitCode")} is active.", Toast.LENGTH_LONG).show()
            }.onFailure { error ->
                Toast.makeText(this@MainActivity, "Verification is still pending. Do not pay again; retry verification later. ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun retryPendingPaymentVerification() = verifyPendingPayment()

    override fun onPaymentSuccess(razorpayPaymentID: String?, paymentData: PaymentData?) {
        val paymentId = paymentData?.paymentId ?: razorpayPaymentID.orEmpty()
        val signature = paymentData?.signature.orEmpty()
        getSharedPreferences("family_parent", MODE_PRIVATE).edit()
            .putString("pending_payment_id", paymentId)
            .putString("pending_payment_signature", signature).apply()
        verifyPendingPayment()
    }

    override fun onPaymentError(code: Int, response: String?, paymentData: PaymentData?) {
        Toast.makeText(this, "Payment not completed: ${response ?: "Cancelled"}", Toast.LENGTH_LONG).show()
    }
}

private enum class Tab(val label: String) {
    Home("Home"), Devices("Devices"), Activity("Activity"), Alerts("Alerts"), Settings("Settings")
}

@Composable
private fun FamilyParentApp(api: ParentApi) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var tab by remember { mutableStateOf(Tab.Home) }
    var page by remember { mutableStateOf("Dashboard") }
    var deviceId by remember { mutableStateOf("") }
    var devices by remember { mutableStateOf(JSONArray()) }
    var history by remember { mutableStateOf(JSONArray()) }
    var safetyEvents by remember { mutableStateOf(JSONArray()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf("Connecting securely…") }
    var pdfPreference by remember { mutableStateOf(false) }
    var retentionHours by remember { mutableIntStateOf(168) }
    var search by remember { mutableStateOf("") }
    var selectedDevice by remember { mutableStateOf("") }
    var ownerTapCount by remember { mutableIntStateOf(0) }

    fun refresh() {
        scope.launch {
            busy = true
            error = null
            try {
                deviceId = api.bootstrap()
                runCatching { api.heartbeat() }
                devices = api.devices()
                val mergedSafetyEvents = JSONArray()
                for (i in 0 until devices.length()) {
                    val kidsId = devices.optJSONObject(i)?.optString("kidsDeviceId").orEmpty()
                    if (kidsId.isNotBlank()) {
                        runCatching { api.safetyEvents(kidsId) }.onSuccess { rows ->
                            for (j in 0 until rows.length()) rows.optJSONObject(j)?.let { mergedSafetyEvents.put(it) }
                        }
                    }
                }
                safetyEvents = mergedSafetyEvents
                val prefs = api.historyPreferences()
                pdfPreference = prefs.optBoolean("savePdfBeforeDelete", false)
                retentionHours = prefs.optInt("retentionHours", 168)
                info = if (devices.length() == 0) "No Kids device is linked yet" else "${devices.length()} linked device(s)"
            } catch (e: Exception) {
                error = e.message ?: "Unable to connect to Family Safety server"
                info = "Offline / server unavailable"
            } finally { busy = false }
        }
    }
    LaunchedEffect(Unit) {
        refresh()
        while (true) {
            delay(60_000)
            runCatching { api.heartbeat() }
        }
    }
    LaunchedEffect(tab) {
        if (tab == Tab.Alerts) {
            refresh()
            while (true) {
                delay(30_000)
                refresh()
            }
        }
    }

    MaterialTheme(colorScheme = lightColorScheme(primary = Navy, secondary = Teal, background = Canvas, surface = Color.White, error = Danger)) {
        Scaffold(
            containerColor = Canvas,
            topBar = {
                Column(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 18.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = Navy, shape = RoundedCornerShape(12.dp)) {
                            Icon(Icons.Default.Shield, null, tint = Color.White, modifier = Modifier.padding(9.dp).size(22.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("FAMILY SAFETY", color = Teal, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable {
                                    ownerTapCount += 1
                                    if (ownerTapCount >= 7) {
                                        ownerTapCount = 0
                                        context.startActivity(Intent(context, OwnerDashboardActivity::class.java))
                                    }
                                })
                            Text(if (page == "Dashboard") tab.label else page, color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = { context.startActivity(Intent(context, KidsModeActivity::class.java)) }) { Text("Kids Mode") }
                        IconButton(onClick = { tab = Tab.Alerts; page = "Dashboard" }) {
                            Icon(Icons.Default.Notifications, null, tint = Navy)
                        }
                    }
                }
            },
            bottomBar = {
                NavigationBar(containerColor = Color.White) {
                    Tab.values().forEach { item ->
                        NavigationBarItem(
                            selected = tab == item && page == "Dashboard",
                            onClick = { tab = item; page = "Dashboard" },
                            icon = { Icon(when(item) {
                                Tab.Home -> Icons.Default.Home
                                Tab.Devices -> Icons.Default.Devices
                                Tab.Activity -> Icons.Default.Timeline
                                Tab.Alerts -> Icons.Default.Notifications
                                Tab.Settings -> Icons.Default.Settings
                            }, contentDescription = item.label) },
                            label = { Text(item.label, fontSize = 10.sp) }
                        )
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (error != null) {
                    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF1F2))) {
                        Column(Modifier.padding(12.dp)) {
                            Text("Connection unavailable", color = Danger, fontWeight = FontWeight.Bold)
                            Text(error!!, color = Muted, fontSize = 12.sp)
                            TextButton(onClick = { refresh() }) { Text("Retry") }
                        }
                    }
                }
                when {
                    page != "Dashboard" -> DetailPage(page, onBack = { page = "Dashboard" }, api = api, selectedDevice = selectedDevice,
                        onSelectedDevice = { selectedDevice = it },
                        pdfPreference = pdfPreference, onPdfPreference = { pdfPreference = it })
                    tab == Tab.Home -> HomePage(info, devices, busy, onAction = { action ->
                        when(action) {
                            "Add Child" -> page = "Child Profile"
                            "Link Device" -> page = "Pair Device"
                            "Check-In" -> page = "Check-In"
                            "Downtime" -> page = "Routines"
                            else -> page = action
                        }
                    }, onDevice = { id -> selectedDevice = id; page = "Child Profile" }, onHistory = { id -> selectedDevice = id; page = "History" })
                    tab == Tab.Devices -> DevicesPage(devices, onAction = { page = it; if (it == "Pair Device") selectedDevice = "" })
                    tab == Tab.Activity -> ActivityPage(devices, onOpen = { id -> selectedDevice = id; page = "History" }, onReports = { page = "Reports" })
                    tab == Tab.Alerts -> AlertsPage(
                        events = safetyEvents,
                        busy = busy,
                        onRefresh = { refresh() },
                        onAcknowledge = { eventId ->
                            scope.launch {
                                runCatching { api.acknowledgeSafetyEvent(eventId) }
                                    .onSuccess { refresh() }
                                    .onFailure { error = it.message }
                            }
                        },
                        onOpen = { page = it }
                    )
                    else -> SettingsPage(search, { search = it }, pdfPreference, retentionHours, { enabled ->
                        pdfPreference = enabled
                        scope.launch { runCatching { val saved = api.saveHistoryPreferences(enabled, retentionHours); pdfPreference = saved.optBoolean("savePdfBeforeDelete", enabled) }.onFailure { error = it.message } }
                    }, { hours ->
                        retentionHours = hours
                        scope.launch { runCatching { val saved = api.saveHistoryPreferences(pdfPreference, hours); retentionHours = saved.optInt("retentionHours", hours) }.onFailure { error = it.message } }
                    }, onOpen = { setting ->
                        if (setting == "WhatsApp Fast Support") {
                            scope.launch {
                                runCatching {
                                    val number = api.supportContact().optString("whatsappNumber").filter { it.isDigit() }
                                    check(number.length in 8..15) { "WhatsApp support is not configured yet." }
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$number")))
                                }.onFailure { error = it.message ?: "Unable to open WhatsApp support" }
                            }
                        } else page = setting
                    })
                }
            }
        }
    }
}

@Composable
private fun HomePage(info: String, devices: JSONArray, busy: Boolean, onAction: (String) -> Unit, onDevice: (String) -> Unit, onHistory: (String) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(18.dp)) {
                    Text("FAMILY SAFETY • PARENT MODE", color = Teal, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text("Your family at a glance", color = Ink, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    Text(info, color = Muted, fontSize = 12.sp)
                }
            }
        }
        item { SectionTitle("Monitored Children", "${devices.length()} linked") }
        if (devices.length() == 0) item {
            EmptyCard("No Kids device linked", "Add a child profile, enter the Kids Device ID, and approve the Parent request on the Kids device.", "Link Device") { onAction("Link Device") }
        }
        items((0 until devices.length()).toList()) { i ->
            val d = devices.optJSONObject(i) ?: JSONObject()
            ChildCard(d, onOpen = { onDevice(d.optString("kidsDeviceId")) }, onHistory = { onHistory(d.optString("kidsDeviceId")) })
        }
        item { SectionTitle("Parent Controls", "Instant tools") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionTile("Add Child", "Profile & age", Icons.Default.PersonAdd, Modifier.weight(1f)) { onAction("Add Child") }
                ActionTile("Link Device", "Kids approval", Icons.Default.QrCodeScanner, Modifier.weight(1f)) { onAction("Link Device") }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionTile("Check-In", "Request status", Icons.Default.LocationOn, Modifier.weight(1f)) { onAction("Check-In") }
                ActionTile("Downtime", "Bedtime & focus", Icons.Default.DarkMode, Modifier.weight(1f)) { onAction("Downtime") }
            }
        }
        item { StatusCard("Background sync", "Server connection status is shown above. Device telemetry appears only after a Kids device is linked and sends data.") }
    }
}

@Composable
private fun ChildCard(d: JSONObject, onOpen: () -> Unit, onHistory: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(color = Color(0xFFE0E7FF), shape = RoundedCornerShape(50)) { Icon(Icons.Default.ChildCare, null, tint = Navy, modifier = Modifier.padding(12.dp)) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Kids device", fontWeight = FontWeight.Bold, color = Ink)
                    Text(d.optString("kidsDeviceId"), fontSize = 10.sp, color = Muted)
                }
                AssistChip(onClick = onOpen, label = { Text(d.optString("bindingStatus", "UNKNOWN")) })
            }
            Text("Plan: ${d.optString("planName")} • Permit expires: ${d.optString("expiresAt")}", fontSize = 12.sp, color = Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpen, modifier = Modifier.weight(1f)) { Text("Device details") }
                Button(onClick = onHistory, modifier = Modifier.weight(1f)) { Text("History") }
            }
        }
    }
}

@Composable
private fun DevicesPage(devices: JSONArray, onAction: (String) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Devices & Diagnostics", "${devices.length()} linked") }
        item { ActionTile("Pair a Kids device", "Kids approval + plan + payment", Icons.Default.AddLink, Modifier.fillMaxWidth()) { onAction("Pair Device") } }
        items((0 until devices.length()).toList()) { i ->
            val d = devices.optJSONObject(i) ?: JSONObject()
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(16.dp)) {
                    Text(d.optString("kidsDeviceId"), color = Ink, fontWeight = FontWeight.Bold)
                    Text("${d.optString("planName")} • ${d.optString("bindingStatus")}", color = Muted, fontSize = 12.sp)
                    Text("Permit: ${d.optString("permitCode")}", color = Muted, fontSize = 12.sp)
                    Text("Expires: ${d.optString("expiresAt")}", color = Muted, fontSize = 12.sp)
                    TextButton(onClick = { onAction("Device Diagnostics") }) { Text("Run Diagnostics") }
                }
            }
        }
        item { StatusCard("Diagnostics", "Live ping, battery, location freshness and unlink/revoke actions require Kids telemetry and device-management endpoints. No sample values are shown.") }
    }
}

@Composable
private fun ActivityPage(devices: JSONArray, onOpen: (String) -> Unit, onReports: () -> Unit) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Activity & Screen Time", "History") }
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Today", "7 Days", "30 Days").forEach { FilterChip(selected = it == "Today", onClick = {}, label = { Text(it) }) }
        } }
        if (devices.length() == 0) item { EmptyCard("No activity available", "Link a Kids device and allow the relevant transparent permissions before activity appears.", "Link Device") { onReports() } }
        items((0 until devices.length()).toList()) { i ->
            val d = devices.optJSONObject(i) ?: JSONObject()
            ActionTile("Open device history", d.optString("kidsDeviceId"), Icons.Default.History, Modifier.fillMaxWidth()) { onOpen(d.optString("kidsDeviceId")) }
        }
        item { ActionTile("Reports & Exports", "PDF / CSV", Icons.Default.PictureAsPdf, Modifier.fillMaxWidth(), onReports) }
        item { StatusCard("Activity data", "Screen-time charts and app usage are not fabricated. They appear after the Kids app submits permitted telemetry.") }
    }
}

@Composable
private fun AlertsPage(
    events: JSONArray,
    busy: Boolean,
    onRefresh: () -> Unit,
    onAcknowledge: (String) -> Unit,
    onOpen: (String) -> Unit
) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SectionTitle("Alerts & Emergency Centre", "Kids SOS and Check-In")
                }
                TextButton(onClick = onRefresh, enabled = !busy) { Text(if (busy) "Refreshing…" else "Refresh") }
            }
        }
        if (events.length() == 0) item {
            EmptyCard("No safety events", "SOS and Check-In events sent by a linked Kids device will appear here. Alerts refresh every 30 seconds while this tab is open.", "Alert settings") { onOpen("Notification Settings") }
        }
        items((0 until events.length()).toList()) { index ->
            val event = events.optJSONObject(index) ?: JSONObject()
            val eventId = event.optString("id")
            val eventType = event.optString("eventType", "SAFETY EVENT")
            val state = event.optString("state", "OPEN")
            Card(colors = CardDefaults.cardColors(containerColor = if (eventType == "SOS") Color(0xFFFFF1F2) else Color.White)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (eventType == "SOS") "SOS — HELP REQUESTED" else "SAFETY CHECK-IN",
                            Modifier.weight(1f), color = if (eventType == "SOS") Danger else Ink, fontWeight = FontWeight.Bold)
                        Text(state, color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(event.optString("message"), color = Ink)
                    Text("Kids device: ${event.optString("kidsDeviceId")}", color = Muted, fontSize = 11.sp)
                    Text("Sent: ${event.optString("createdAt")}", color = Muted, fontSize = 11.sp)
                    if (!event.isNull("latitude") && !event.isNull("longitude")) {
                        Text("Shared location: ${event.optString("latitude")}, ${event.optString("longitude")}", color = Muted, fontSize = 11.sp)
                    }
                    if (state == "OPEN") {
                        Button(onClick = { onAcknowledge(eventId) }, enabled = eventId.isNotBlank()) {
                            Text("Acknowledge")
                        }
                    } else if (state == "ACKNOWLEDGED") {
                        Text("Parent acknowledged this event.", color = Teal, fontSize = 12.sp)
                    } else {
                        Text("This event was cancelled by Kids.", color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }
        item { ActionTile("Location & Safe Places", "Map, routes and geofences", Icons.Default.Map, Modifier.fillMaxWidth()) { onOpen("Location & Safe Places") } }
        item { ActionTile("Quiet Hours & Sounds", "Notification behavior", Icons.Default.NotificationsActive, Modifier.fillMaxWidth()) { onOpen("Notification Settings") } }
    }
}

@Composable
private fun SettingsPage(search: String, onSearch: (String) -> Unit, pdf: Boolean, retentionHours: Int, onPdf: (Boolean) -> Unit, onRetention: (Int) -> Unit, onOpen: (String) -> Unit) {
    val groups = listOf(
        "Account & Security" to listOf("Parent profile", "Active Sessions", "Security & Privacy"),
        "Family & Guardians" to listOf("Managed Child Profiles", "Guardian Permissions", "Family Timezone", "Kids Mode Setup"),
        "Safety Policies & Routines" to listOf("Bedtime & School Routines", "Safe Geofences & Places", "Emergency SOS Escalation"),
        "Privacy, Data & Compliance" to listOf("Data Retention Schedule", "Save History as PDF Before Auto-Delete", "AI Insights Opt-Out", "Export Family Data", "Delete Account & Wipe Vault"),
        "Appearance & Language" to listOf("Language / भाषा", "App Theme"),
        "Support & Legal" to listOf("WhatsApp Fast Support", "Android Permission Health", "Check Updates")
    )
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { OutlinedTextField(search, onSearch, Modifier.fillMaxWidth(), label = { Text("Search settings, routines, privacy…") }, singleLine = true) }
        groups.forEach { (group, options) ->
            val visible = options.filter { it.contains(search, true) || group.contains(search, true) }
            if (visible.isNotEmpty()) {
                item { Text(group.uppercase(), color = Teal, fontWeight = FontWeight.Bold, fontSize = 11.sp) }
                items(visible) { option ->
                    if (option == "Data Retention Schedule") {
                        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                                Text("Unviewed history retention", color = Ink, fontWeight = FontWeight.SemiBold)
                                Text("Keep data while Parent is offline. First successful view starts the separate 24-hour deletion timer.", color = Muted, fontSize = 11.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(selected = retentionHours == 24, onClick = { onRetention(24) }, label = { Text("24 hours") })
                                    FilterChip(selected = retentionHours == 168, onClick = { onRetention(168) }, label = { Text("7 days") })
                                }
                            }
                        }
                    } else if (option == "Save History as PDF Before Auto-Delete") {
                        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("📄 Save History as PDF Before Auto-Delete", color = Ink, fontWeight = FontWeight.SemiBold)
                                    Text("Save a local report when viewed history is opened.", color = Muted, fontSize = 11.sp)
                                }
                                Switch(pdf, onPdf)
                            }
                        }
                    } else {
                        Card(Modifier.clickable { onOpen(option) }, colors = CardDefaults.cardColors(containerColor = Color.White)) {
                            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(option, Modifier.weight(1f), color = Ink)
                                Icon(Icons.Default.ChevronRight, null, tint = Muted)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailPage(page: String, onBack: () -> Unit, api: ParentApi, selectedDevice: String, onSelectedDevice: (String) -> Unit, pdfPreference: Boolean, onPdfPreference: (Boolean) -> Unit) {
    var activePage by remember(page) { mutableStateOf(page) }
    var kidsIdInput by remember { mutableStateOf("") }
    var pairingSessionId by remember { mutableStateOf("") }
    var planList by remember { mutableStateOf(JSONArray()) }
    var selectedPlanId by remember { mutableStateOf("") }
    var createdOrder by remember { mutableStateOf<JSONObject?>(null) }
    var paymentReceiving by remember { mutableStateOf(JSONObject().put("active", false)) }
    var transactionId by remember { mutableStateOf("") }
    var records by remember { mutableStateOf(JSONArray()) }
    var permissionRows by remember { mutableStateOf(JSONArray()) }
    var accessGrantRows by remember { mutableStateOf(JSONArray()) }
    var permitRows by remember { mutableStateOf(JSONArray()) }
    var renewalRows by remember { mutableStateOf(JSONArray()) }
    var telemetry by remember { mutableStateOf<JSONObject?>(null) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("This section is ready for its authenticated service integration.") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    LaunchedEffect(activePage, selectedDevice) {
        if (activePage == "Child Profile" && selectedDevice.isNotBlank()) {
            runCatching {
                accessGrantRows = api.accessGrants(selectedDevice)
                permitRows = api.permitStatus(selectedDevice)
                renewalRows = api.permitRenewalHistory()
            }.onFailure { message = it.message ?: "Access requests unavailable" }
        }
        if (activePage == "Live Family Data" && selectedDevice.isNotBlank()) {
            while (true) {
                runCatching { telemetry = api.liveTelemetry(selectedDevice) }
                delay(15_000)
            }
        }
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { TextButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null); Text(" Back") } }
        item { Text(activePage, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink) }
        when (activePage) {
            "Kids Mode Setup" -> {
                item { StatusCard("Kids device setup", "Open this screen on the child device. It creates a separate Kids device identity, generates the six-digit pairing code and guides the child through 20 transparent permission steps. Use one installation per child device.") }
                item { Button(onClick = { context.startActivity(Intent(context, KidsModeActivity::class.java)) }) { Text("Open Kids Mode setup") } }
            }
            "Child Profile" -> {
                item { StatusCard("Linked Kids device", """Device ID: $selectedDevice
Use the linked-device data reported by the Kids app. Permissions are requested on the Kids device.""") }
                item { Button(onClick = { scope.launch { runCatching { permitRows = api.permitStatus(selectedDevice); renewalRows = api.permitRenewalHistory() }.onFailure { message = it.message ?: "Permit status unavailable" } } }) { Text("Refresh Permit status") } }
                items((0 until permitRows.length()).toList()) { index ->
                    val permit = permitRows.optJSONObject(index) ?: JSONObject()
                    val lifetime = permit.optBoolean("isLifetime")
                    val remaining = permit.optLong("remainingSeconds", -1L)
                    val remainingLabel = when {
                        lifetime -> "NEVER EXPIRES"
                        remaining < 0 -> "Not available"
                        else -> "${remaining / 86400} days ${(remaining % 86400) / 3600} hours ${(remaining % 3600) / 60} minutes"
                    }
                    StatusCard(if (lifetime) "LIFETIME ACCESS" else "Subscription Permit",
                        """Plan: ${permit.optString("plan")}
Status: ${permit.optString("permitStatus")}
Permit: ${permit.optString("permitCode")}
Activated: ${permit.optString("activatedAt")}
Expiry: ${permit.optString("expiryLabel")}
Remaining: $remainingLabel
Renewal: ${permit.optString("renewalLabel")}""")
                }
                if (renewalRows.length() > 0) item { Text("Renewal history", fontWeight = FontWeight.Bold, color = Ink) }
                items((0 until renewalRows.length()).toList()) { index ->
                    val renewal = renewalRows.optJSONObject(index) ?: JSONObject()
                    Text("${renewal.optString("planName")} • ${renewal.optString("renewedAt")} • ${renewal.optString("previousPermitCode")} → ${renewal.optString("replacementPermitCode")}", color = Muted, fontSize = 12.sp)
                }
                item { Button(onClick = { activePage = "Live Family Data" }) { Text("Open Live Family Data") } }
                item { OutlinedButton(onClick = { activePage = "Android Permission Health" }) { Text("Open Permission Centre") } }
                item { OutlinedButton(onClick = { activePage = "History" }) { Text("Open History & Reports") } }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Kids access requests", fontWeight = FontWeight.Bold, color = Ink)
                        TextButton(onClick = { scope.launch { runCatching { accessGrantRows = api.accessGrants(selectedDevice) }.onFailure { message = it.message ?: "Refresh failed" } } }) { Text("Refresh") }
                    }
                }
                if (accessGrantRows.length() == 0) item { Text("No access requests have been submitted by this Kids device.", color = Muted, fontSize = 12.sp) }
                items((0 until accessGrantRows.length()).toList()) { index ->
                    val grant = accessGrantRows.optJSONObject(index) ?: JSONObject()
                    val capability = grant.optString("capability")
                    val grantState = grant.optString("state")
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(capability.replace('_', ' '), color = Ink, fontWeight = FontWeight.Bold)
                            Text("Status: $grantState • Duration: ${grant.optString("durationCode")}", color = Muted, fontSize = 12.sp)
                            Text("Expiry: ${grant.optString("expiresAt", "No scheduled expiry")}", color = Muted, fontSize = 11.sp)
                            if (grantState == "PENDING_GUARDIAN") {
                                Button(onClick = {
                                    scope.launch {
                                        loading = true
                                        runCatching {
                                            api.approveAccessGrant(selectedDevice, capability)
                                            accessGrantRows = api.accessGrants(selectedDevice)
                                            message = "Access approved. Kids device must still have the required Android permission and choose Start."
                                        }.onFailure { message = it.message ?: "Approval failed" }
                                        loading = false
                                    }
                                }, enabled = !loading) { Text(if (loading) "Approving…" else "Approve this access") }
                            }
                        }
                    }
                }
            }
            "Pair Device" -> {
                item { Text("Enter the Kids Device ID shown in Kids Mode. The Kids device will receive a request and must approve this Parent before plans are shown. Paid plans do not use OTP verification.", color = Muted) }
                item { OutlinedTextField(kidsIdInput, { kidsIdInput = it.trim().take(64) }, Modifier.fillMaxWidth(), label = { Text("Kids Device ID") }, singleLine = true) }
                item {
                    Button(enabled = kidsIdInput.isNotBlank() && !loading, onClick = {
                        scope.launch {
                            loading = true
                            runCatching {
                                val request = api.requestKidsPairing(kidsIdInput.trim())
                                val requestId = request.getString("requestId")
                                message = "Request sent to Kids device. Waiting for approval…"
                                var approved = false
                                var rejected = false
                                for (attempt in 0 until 120) {
                                    delay(2000)
                                    val status = api.pairingRequestStatus(requestId)
                                    when (status.optString("status")) {
                                        "APPROVED" -> {
                                            pairingSessionId = status.getString("pairingSessionId")
                                            onSelectedDevice(status.getString("kidsDeviceId"))
                                            planList = api.plans(pairingSessionId)
                                            activePage = "Select Plan"
                                            message = "Kids device approved this Parent. Select a paid plan."
                                            approved = true
                                            break
                                        }
                                        "REJECTED" -> { rejected = true; break }
                                        "EXPIRED" -> break
                                    }
                                }
                                if (!approved) message = if (rejected) "Kids device declined this Parent request."
                                    else "Still waiting for Kids approval. If the request expires, send a new one."
                            }.onFailure { message = it.message ?: "Unable to request Kids approval" }
                            loading = false
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (loading) "Waiting for Kids approval…" else "Request Kids approval") }
                }
            }
            "Select Plan" -> {
                item { Text("Choose a plan for this Parent–Kids link. Each different Parent–Kids pair needs its own Permit and verified payment. Kids Mode remains free.", color = Muted) }
                items((0 until planList.length()).toList()) { i ->
                    val plan = planList.optJSONObject(i) ?: JSONObject()
                    val id = plan.optString("id")
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Row(Modifier.fillMaxWidth().clickable { selectedPlanId = id }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selectedPlanId == id, onClick = { selectedPlanId = id })
                            Column(Modifier.weight(1f)) {
                                Text(plan.optString("name"), color = Ink, fontWeight = FontWeight.Bold)
                                Text("${plan.optString("currency")} ${plan.optLong("amountPaise") / 100.0} • ${plan.optString("durationValue")} ${plan.optString("durationUnit")}", color = Muted, fontSize = 12.sp)
                            }
                        }
                    }
                }
                item { Button(enabled = selectedPlanId.isNotBlank() && !loading, onClick = { scope.launch { loading = true; runCatching {
                    paymentReceiving = api.paymentReceiving(pairingSessionId)
                    if (paymentReceiving.optBoolean("active")) {
                        transactionId = ""; activePage = "Manual Payment"; message = "Owner payment details loaded."
                    } else {
                        createdOrder = api.createPaymentOrder(selectedPlanId, pairingSessionId)
                        message = "No manual payment method is active. Gateway checkout is available if configured."
                        activePage = "Payment Order"
                    }
                }.onFailure { message = it.message ?: "Unable to load payment options" }; loading = false } }) { Text(if (loading) "Loading payment options…" else "Continue to payment") } }
            }
            "Manual Payment" -> {
                val method = paymentReceiving.optString("methodType")
                val details = paymentReceiving.optJSONObject("details") ?: JSONObject()
                val qrData = paymentReceiving.optString("qrDataUri")
                item {
                    val qrBitmap = remember(qrData) {
                        runCatching {
                            val bytes = Base64.decode(qrData.substringAfter(",", ""), Base64.DEFAULT)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                        }.getOrNull()
                    }
                    StatusCard("Owner payment details • ${paymentReceiving.optString("displayName")}",
                        "Method: $method\nOnly the currently active Owner payment method is shown here. Verify the recipient details before transferring.")
                    if (method == "QR_CODE" && qrBitmap != null) {
                        Image(bitmap = qrBitmap, contentDescription = "Owner payment QR code",
                            modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp))
                    }
                }
                items(details.keys().asSequence().toList()) { key ->
                    Text("$key: ${details.optString(key)}", color = Ink, fontSize = 13.sp)
                }
                item { OutlinedTextField(transactionId, { transactionId = it.take(160) },
                    Modifier.fillMaxWidth(), label = { Text("UPI / Bank Transaction ID or UTR") }, singleLine = true) }
                item { Text("After paying, submit the transaction reference. Owner will verify it and approve this Kids device Permit.", color = Muted, fontSize = 12.sp) }
                item { Button(enabled = transactionId.trim().length >= 4 && !loading, onClick = {
                    scope.launch {
                        loading = true
                        runCatching {
                            val result = api.submitManualPayment(selectedPlanId, pairingSessionId, transactionId.trim())
                            message = "Payment reference submitted. Status: ${result.optString("status")}. Permit remains pending until Owner approval."
                            activePage = "Child Profile"
                        }.onFailure { message = it.message ?: "Transaction submission failed" }
                        loading = false
                    }
                }) { Text(if (loading) "Submitting…" else "Submit transaction for Owner verification") } }
            }
            "Payment Order" -> {
                item { Text("Complete payment securely. The server verifies the captured payment before issuing the device-locked Permit.", color = Muted) }
                item { createdOrder?.let { order ->
                    StatusCard("Payment pending", """Amount: ${order.optLong("amountPaise") / 100.0} ${order.optString("currency")}
Permit activates only after server verification.""")
                    Button(onClick = {
                        val activity = context as? MainActivity
                        if (activity != null) activity.launchRazorpay(order)
                        else message = "Open this screen in the Parent app to continue."
                    }) { Text("Pay securely with Razorpay") }
                    OutlinedButton(onClick = {
                        val activity = context as? MainActivity
                        if (activity != null) activity.retryPendingPaymentVerification()
                    }) { Text("Retry payment verification (do not pay again)") }
                } }
            }
            "Live Family Data" -> {
                item { Button(onClick = { scope.launch { loading = true; runCatching { telemetry = api.liveTelemetry(selectedDevice); message = "Latest Kids device snapshot loaded." }.onFailure { message = it.message ?: "No live data available" }; loading = false } }, enabled = selectedDevice.isNotBlank() && !loading) { Text(if (loading) "Refreshing…" else "Refresh live data") } }
                item { telemetry?.let { live ->
                    val payload = runCatching { JSONObject(live.optString("payloadJson")) }.getOrElse { JSONObject() }
                    val captured = live.optString("capturedAt")
                    val ageMinutes = runCatching { Duration.between(Instant.parse(captured), Instant.now()).toMinutes() }.getOrDefault(Long.MAX_VALUE)
                    val freshness = if (ageMinutes <= 5) "FRESH • updated ${ageMinutes} min ago" else "STALE • last report ${ageMinutes} min ago"
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusCard("Device snapshot • $freshness", """Captured: $captured
Battery: ${payload.optString("batteryPercent", "Not reported")}%
Charging: ${payload.optString("charging", "Not reported")}
Network: ${payload.optString("networkType", "Not reported")}
Foreground app: ${payload.optString("foregroundAppLabel", "Not reported")}
Latitude: ${payload.optString("latitude", "Not reported")}
Longitude: ${payload.optString("longitude", "Not reported")}""")
                        val lat = payload.optDouble("latitude", Double.NaN)
                        val lon = payload.optDouble("longitude", Double.NaN)
                        if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) {
                            Button(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon"))) }) { Text("View location in Maps") }
                        }
                    }
                } }
                item { StatusCard("Live data source", "This screen displays only the latest encrypted snapshot submitted by the linked Kids app. It does not generate or simulate location or app usage.") }
            }
            "Android Permission Health" -> {
                item { Button(onClick = { scope.launch { loading = true; runCatching { permissionRows = api.permissionStatus(selectedDevice); message = "Permission snapshot refreshed from Kids device." }.onFailure { message = it.message ?: "Permission status unavailable" }; loading = false } }, enabled = selectedDevice.isNotBlank() && !loading) { Text(if (loading) "Loading…" else "Refresh permission status") } }
                items((0 until permissionRows.length()).toList()) { i ->
                    val row = permissionRows.optJSONObject(i) ?: JSONObject()
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text(row.optString("key"), color = Ink, fontWeight = FontWeight.SemiBold); Text(row.optString("detail"), color = Muted, fontSize = 11.sp); Text("Checked: ${row.optString("lastCheckedAt")}", color = Muted, fontSize = 10.sp) }
                            AssistChip(onClick = {}, label = { Text(if (row.optBoolean("granted")) "Granted" else "Not granted") })
                        }
                    }
                }
                if (permissionRows.length() == 0) item { StatusCard("No Kids permission report", "The Kids app must request permissions on its own device and submit a status snapshot. Parent cannot silently grant Android permissions.") }
            }
            "History" -> {
                item { Button(onClick = {
                    scope.launch { loading = true; runCatching {
                        records = api.history(selectedDevice)
                        if (pdfPreference && records.length() > 0) message = "History loaded. PDF saved: ${saveHistoryPdf(context, records)}"
                        else message = "History loaded from server."
                    }.onFailure { message = it.message ?: "History unavailable" }; loading = false }
                }) { Text(if (loading) "Loading…" else "Load History") } }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = records.length() > 0, onClick = { runCatching { message = "PDF saved: ${saveHistoryPdf(context, records)}" }.onFailure { message = it.message ?: "PDF export failed" } }) { Text("Save PDF") }
                        OutlinedButton(enabled = records.length() > 0, onClick = { runCatching { shareHistoryPdf(context, records); message = "Share sheet opened." }.onFailure { message = it.message ?: "Share failed" } }) { Text("Share PDF") }
                    }
                }
                item { Text("Data will auto-delete 24 hours after first view. Downloaded copies do not stop cloud deletion.", color = Muted, fontSize = 12.sp) }
                items((0 until records.length()).toList()) { i ->
                    val r = records.optJSONObject(i) ?: JSONObject()
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.padding(12.dp)) {
                            Text(r.optString("recordType"), fontWeight = FontWeight.Bold, color = Ink)
                            Text("Delete at: ${r.optString("deleteAt")}", fontSize = 11.sp, color = Muted)
                            Text(r.optString("payloadJson"), fontSize = 11.sp, color = Muted)
                            TextButton(onClick = { scope.launch { runCatching { api.deleteHistory(r.optString("id")); message = "Deleted from cloud." }.onFailure { message = it.message ?: "Delete failed" } } }) { Text("Delete") }
                        }
                    }
                }
            }
            else -> {
                item { StatusCard("Not yet connected", "The approved design is preserved as the target. This control must not show success until its backend/device integration is implemented.") }
            }
        }
        item { Text(message, color = Muted, fontSize = 12.sp) }
    }
}


private fun buildHistoryPdf(context: android.content.Context, records: JSONArray): Uri {
    check(Build.VERSION.SDK_INT >= 29) { "PDF export to Downloads requires Android 10 or later" }
    val pdf = PdfDocument()
    val text = Paint().apply { textSize = 10f; isAntiAlias = true }
    val title = Paint().apply { textSize = 16f; isFakeBoldText = true }
    var number = 1
    var page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, number).create())
    var y = 42f
    page.canvas.drawText("FAMILY SAFETY — HISTORY REPORT", 36f, y, title)
    y += 28f
    for (index in 0 until records.length()) {
        val record = records.optJSONObject(index) ?: JSONObject()
        val lines = listOf(
            record.optString("recordType") + " | " + record.optString("occurredAt"),
            "Record: " + record.optString("id"),
            "Delete at: " + record.optString("deleteAt"),
            record.optString("payloadJson").take(160)
        )
        if (y > 790f) {
            pdf.finishPage(page)
            number += 1
            page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, number).create())
            y = 42f
        }
        lines.forEach { line -> page.canvas.drawText(line.take(105), 36f, y, text); y += 16f }
        y += 8f
    }
    pdf.finishPage(page)
    val filename = "FamilySafety-History-" + System.currentTimeMillis() + ".pdf"
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
        put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FamilySafety")
    }
    val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: run { pdf.close(); error("Unable to create PDF in Downloads") }
    try {
        context.contentResolver.openOutputStream(uri)?.use { pdf.writeTo(it) } ?: error("Unable to write PDF")
    } finally { pdf.close() }
    return uri
}

private fun saveHistoryPdf(context: android.content.Context, records: JSONArray): String =
    buildHistoryPdf(context, records).lastPathSegment ?: "PDF saved in Downloads"

private fun shareHistoryPdf(context: android.content.Context, records: JSONArray) {
    val uri = buildHistoryPdf(context, records)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share family history"))
}

@Composable
private fun SectionTitle(title: String, trailing: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
        Text(trailing, color = Teal, fontSize = 11.sp)
    }
}

@Composable
private fun EmptyCard(title: String, body: String, action: String, onAction: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(18.dp)) {
            Text(title, color = Ink, fontWeight = FontWeight.Bold)
            Text(body, color = Muted, fontSize = 12.sp)
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun StatusCard(title: String, body: String) {
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFEFF6FF))) {
        Column(Modifier.padding(16.dp)) {
            Text(title, color = Navy, fontWeight = FontWeight.Bold)
            Text(body, color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ActionTile(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(modifier.clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(color = Color(0xFFE0E7FF), shape = RoundedCornerShape(12.dp)) {
                Icon(icon, null, tint = Navy, modifier = Modifier.padding(10.dp).size(22.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(subtitle, color = Muted, fontSize = 10.sp)
            }
        }
    }
}
