package com.familysafety.backend

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private val familyRandom = SecureRandom()
private val familyJson = Json { ignoreUnknownKeys = true }
private val familyHttp = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(8)).build()
internal val familyDb by lazy {
    HikariDataSource(HikariConfig().apply {
        jdbcUrl = System.getenv("DATABASE_URL") ?: "jdbc:postgresql://localhost:5432/familysafety"
        username = System.getenv("DATABASE_USER") ?: "familysafety"
        password = System.getenv("DATABASE_PASSWORD") ?: "CHANGE_ME"
        maximumPoolSize = 8
    })
}
internal fun familyEnv(k: String) = System.getenv(k).orEmpty()
private fun familySha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
private fun familyToken() = ByteArray(32).also(familyRandom::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
private fun familyOtp() = (100000 + familyRandom.nextInt(900000)).toString()
private fun familyHashToken(s: String) = familySha(s + familyEnv("TOKEN_PEPPER"))
private fun familyHmac(secret: String, value: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
    return mac.doFinal(value.toByteArray()).joinToString("") { "%02x".format(it) }
}
private fun familyBasicAuth() = Base64.getEncoder().encodeToString("${familyEnv("RAZORPAY_KEY_ID")}:${familyEnv("RAZORPAY_KEY_SECRET")}".toByteArray())

@Serializable data class DeviceBootstrapRequest(val installFingerprint: String)
@Serializable data class DeviceIdentityRefreshRequest(val installFingerprint: String)
@Serializable data class DeviceBootstrapResponse(val deviceId: String, val deviceToken: String, val pairingOtp: String? = null, val otpExpiresAt: String? = null)
@Serializable data class OtpResponse(val pairingOtp: String, val expiresAt: String?)
@Serializable data class KidsOtpExpirySettingsRequest(val expiryEnabled: Boolean, val durationValue: Int, val durationUnit: String)
@Serializable data class PairingOtpRequest(val otp: String)
@Serializable data class PairingRequestCreate(val kidsDeviceId: String)
@Serializable data class PairingSessionResponse(val pairingSessionId: String, val expiresAt: String, val kidsDeviceId: String)
@Serializable data class FamilyPlan(val id: String, val name: String, val amountPaise: Long, val currency: String, val durationValue: Int, val durationUnit: String, val historyDays: Int, val capabilities: List<String>)
@Serializable data class CreateOrderRequest(val planId: String, val pairingSessionId: String)
@Serializable data class CreateOrderResponse(val orderId: String, val gatewayOrderId: String, val amountPaise: Long, val currency: String, val keyId: String)
@Serializable data class VerifyPaymentRequest(val orderId: String, val gatewayPaymentId: String, val gatewaySignature: String)
@Serializable data class VerifyPaymentResponse(val status: String, val permitCode: String, val expiresAt: String, val kidsDeviceId: String)
@Serializable data class ParentDeviceSummary(val kidsDeviceId: String, val permitCode: String, val planName: String, val expiresAt: String, val bindingStatus: String, val isLifetime: Boolean = false)
@Serializable data class ParentPurchaseSummary(val orderId: String, val planName: String, val amountPaise: Long, val currency: String, val paymentStatus: String, val permitCode: String?, val createdAt: String)
@Serializable data class FamilyError(val error: String)
@Serializable data class KidsPermissionItem(val key: String, val granted: Boolean, val required: Boolean = false, val detail: String? = null)
@Serializable data class KidsPermissionSnapshotRequest(val permissions: List<KidsPermissionItem>)
@Serializable data class ParentPermissionStatus(val key: String, val granted: Boolean, val required: Boolean, val detail: String? = null, val lastCheckedAt: String)
private val supportedKidsPermissions = setOf(
    "LOCATION_FOREGROUND", "LOCATION_BACKGROUND", "NOTIFICATIONS", "USAGE_ACCESS",
    "ACCESSIBILITY_CONTROL", "CAMERA", "MICROPHONE", "CONTACTS", "CALL_LOGS",
    "PHONE_STATE", "SMS", "PHOTOS_MEDIA", "FILES", "BLUETOOTH_NEARBY",
    "WIFI_NETWORK_STATE", "BATTERY_OPTIMIZATION", "DISPLAY_OVER_APPS",
    "DEVICE_ADMIN_LOCK", "EXACT_ALARMS", "FULL_SCREEN_INTENT"
)

/** Permission evidence must be recent; a stale Kids snapshot is not treated as consent. */
internal fun kidsPermissionIsFreshAndGranted(kidsId: UUID, permissionKey: String): Boolean =
    familyDb.connection.use { c ->
        c.prepareStatement("""SELECT 1 FROM kid_permission_status
            WHERE kids_device_id=? AND permission_key=? AND granted=true
              AND last_checked_at > now() - interval '30 minutes'""").use { p ->
            p.setObject(1, kidsId); p.setString(2, permissionKey)
            p.executeQuery().use { it.next() }
        }
    }

internal fun io.ktor.server.application.ApplicationCall.deviceId(role: String): UUID? {
    val raw = request.headers[HttpHeaders.Authorization]?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")?.trim() ?: return null
    return familyDb.connection.use { c ->
        c.prepareStatement("""SELECT d.id FROM app_devices d
            LEFT JOIN parent_access_controls a ON a.parent_device_id=d.id
            WHERE d.token_hash=? AND d.role=?
              AND (d.role <> 'PARENT' OR COALESCE(a.account_status,'ACTIVE')='ACTIVE' OR
                   (a.account_status='SUSPENDED' AND a.suspended_until IS NOT NULL AND a.suspended_until<=now()))""").use { p ->
            p.setString(1, familyHashToken(raw)); p.setString(2, role)
            p.executeQuery().use { r -> if (r.next()) r.getObject(1, UUID::class.java) else null }
        }
    }
}
internal suspend fun io.ktor.server.application.ApplicationCall.familyFail(message: String, status: HttpStatusCode = HttpStatusCode.BadRequest) {
    respond(status, FamilyError(message))
}

fun Route.familyApiRoutes() {
    route("/v1") {
        post("/kids/bootstrap") { bootstrapFamilyDevice("KIDS") }
        post("/parent/bootstrap") { bootstrapFamilyDevice("PARENT") }
        post("/kids/device-identity") { refreshDeviceIdentity("KIDS") }
        post("/parent/device-identity") { refreshDeviceIdentity("PARENT") }


        post("/kids/permissions") {
            val kidsId = call.deviceId("KIDS") ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val req = runCatching { call.receive<KidsPermissionSnapshotRequest>() }.getOrNull()
                ?: return@post call.familyFail("PERMISSION_SNAPSHOT_INVALID")
            if (req.permissions.size > 20 || req.permissions.any { it.key !in supportedKidsPermissions || (it.detail?.length ?: 0) > 240 })
                return@post call.familyFail("PERMISSION_SNAPSHOT_INVALID")
            familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    req.permissions.distinctBy { it.key }.forEach { item ->
                        c.prepareStatement(
                            """INSERT INTO kid_permission_status(kids_device_id,permission_key,granted,required,detail,last_checked_at)
                               VALUES(?,?,?,?,?,now()) ON CONFLICT(kids_device_id,permission_key) DO UPDATE
                               SET granted=EXCLUDED.granted,required=EXCLUDED.required,detail=EXCLUDED.detail,last_checked_at=now()"""
                        ).use { p ->
                            p.setObject(1,kidsId); p.setString(2,item.key); p.setBoolean(3,item.granted)
                            p.setBoolean(4,item.required); p.setString(5,item.detail); p.executeUpdate()
                        }
                    }
                    c.commit()
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            }
            call.respond(mapOf("status" to "RECORDED", "count" to req.permissions.distinctBy { it.key }.size))
        }

        get("/parent/permissions") {
            val parentId = call.deviceId("PARENT") ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "DEVICE_STATUS") ||
                !parentFeatureAllowed(parentId, "PERMISSION_CENTER"))
                return@get call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val kidsId = call.request.queryParameters["kidsDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@get call.familyFail("KIDS_DEVICE_ID_REQUIRED")
            val allowed = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT 1 FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                    WHERE b.kids_device_id=? AND b.parent_device_id=? AND b.revoked_at IS NULL AND p.revoked_at IS NULL AND (p.is_lifetime OR p.expires_at>now())""").use { p ->
                    p.setObject(1,kidsId); p.setObject(2,parentId); p.executeQuery().use { it.next() }
                }
            }
            if (!allowed) return@get call.familyFail("DEVICE_NOT_LINKED", HttpStatusCode.Forbidden)
            val rows = familyDb.connection.use { c ->
                c.prepareStatement("SELECT permission_key,granted,required,detail,last_checked_at FROM kid_permission_status WHERE kids_device_id=? ORDER BY permission_key").use { p ->
                    p.setObject(1,kidsId); p.executeQuery().use { r ->
                        buildList { while(r.next()) add(ParentPermissionStatus(r.getString(1),r.getBoolean(2),r.getBoolean(3),r.getString(4),r.getObject(5).toString())) }
                    }
                }
            }
            call.respond(rows)
        }

        get("/private/settings/kids-otp-expiry") {
            if (!ownerSessionValid(call)) return@get call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val settings = familyDb.connection.use { c ->
                c.prepareStatement("SELECT expiry_enabled,duration_value,duration_unit FROM kids_otp_expiry_settings WHERE singleton=true").use { p ->
                    p.executeQuery().use { r -> if (r.next()) Triple(r.getBoolean(1),r.getInt(2),r.getString(3)) else Triple(true,10,"MINUTES") }
                }
            }
            call.respond(mapOf("expiryEnabled" to settings.first, "durationValue" to settings.second, "durationUnit" to settings.third))
        }

        post("/private/settings/kids-otp-expiry") {
            if (!ownerSessionValid(call)) return@post call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val req = runCatching { call.receive<KidsOtpExpirySettingsRequest>() }.getOrNull()
                ?: return@post call.familyFail("OTP_EXPIRY_SETTINGS_INVALID")
            val unit = req.durationUnit.uppercase()
            val valid = when (unit) {
                "MINUTES" -> req.durationValue in 1..525600
                "HOURS" -> req.durationValue in 1..8760
                "DAYS" -> req.durationValue in 1..365
                "MONTHS" -> req.durationValue in 1..12
                else -> false
            }
            if (!valid) return@post call.familyFail("OTP_EXPIRY_SETTINGS_INVALID")
            familyDb.connection.use { c ->
                c.prepareStatement("""INSERT INTO kids_otp_expiry_settings(singleton,expiry_enabled,duration_value,duration_unit,updated_at)
                    VALUES(TRUE,?,?,?,now()) ON CONFLICT(singleton) DO UPDATE SET
                    expiry_enabled=EXCLUDED.expiry_enabled,duration_value=EXCLUDED.duration_value,
                    duration_unit=EXCLUDED.duration_unit,updated_at=now()""").use { p ->
                    p.setBoolean(1, req.expiryEnabled); p.setInt(2, req.durationValue); p.setString(3, unit); p.executeUpdate()
                }
            }
            call.respond(mapOf("saved" to true, "expiryEnabled" to req.expiryEnabled, "durationValue" to req.durationValue, "durationUnit" to unit))
        }

        post("/kids/pairing-otp/rotate") {
            val kidsId = call.deviceId("KIDS") ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val otp = familyOtp()
            val expiry = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val config = c.prepareStatement("SELECT expiry_enabled,duration_value,duration_unit FROM kids_otp_expiry_settings WHERE singleton=true").use { p ->
                        p.executeQuery().use { r -> if (r.next()) Triple(r.getBoolean(1),r.getInt(2),r.getString(3)) else Triple(true,10,"MINUTES") }
                    }
                    val now = OffsetDateTime.now(ZoneOffset.UTC)
                    val expiresAt = if (!config.first) null else when (config.third.uppercase()) {
                        "MINUTES" -> now.plusMinutes(config.second.toLong())
                        "HOURS" -> now.plusHours(config.second.toLong())
                        "DAYS" -> now.plusDays(config.second.toLong())
                        "MONTHS" -> now.plusMonths(config.second.toLong())
                        else -> now.plusMinutes(10)
                    }
                    c.prepareStatement("UPDATE pairing_otps SET consumed_at=now() WHERE kids_device_id=? AND consumed_at IS NULL").use { p ->
                        p.setObject(1, kidsId); p.executeUpdate()
                    }
                    c.prepareStatement("INSERT INTO pairing_otps(kids_device_id,otp_hash,expires_at) VALUES(?,?,?)").use { p ->
                        p.setObject(1, kidsId); p.setString(2, familySha(otp + familyEnv("TOKEN_PEPPER")))
                        if (expiresAt == null) p.setNull(3, java.sql.Types.TIMESTAMP_WITH_TIMEZONE) else p.setObject(3, expiresAt)
                        p.executeUpdate()
                    }
                    c.commit(); expiresAt
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            }
            call.respond(OtpResponse(otp, expiry?.toString()))
        }

        post("/parent/pairing/validate") {
            val parentId = call.deviceId("PARENT") ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "PAIRING") || !parentFeatureAllowed(parentId, "PLANS_PAYMENTS"))
                return@post call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val req = runCatching { call.receive<PairingOtpRequest>() }.getOrNull()
                ?: return@post call.familyFail("PAIRING_OTP_INVALID")
            if (!req.otp.matches(Regex("[0-9]{6}"))) return@post call.familyFail("PAIRING_OTP_INVALID", HttpStatusCode.Forbidden)
            val pepper = familyEnv("TOKEN_PEPPER")
            if (pepper.isBlank()) return@post call.familyFail("SERVER_SECURITY_CONFIGURATION_MISSING", HttpStatusCode.ServiceUnavailable)
            val attemptAllowed = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val parentExists = c.prepareStatement("SELECT id FROM app_devices WHERE id=? AND role='PARENT' FOR UPDATE").use { p ->
                        p.setObject(1, parentId)
                        p.executeQuery().use { it.next() }
                    }
                    if (!parentExists) { c.rollback(); return@use false }
                    val count = c.prepareStatement("""SELECT count(*) FROM parent_pairing_otp_attempts
                        WHERE parent_device_id=? AND attempted_at>now()-interval '15 minutes'""").use { p ->
                        p.setObject(1, parentId)
                        p.executeQuery().use { r -> r.next(); r.getInt(1) }
                    }
                    if (count >= 8) { c.rollback(); false } else {
                        c.prepareStatement("INSERT INTO parent_pairing_otp_attempts(parent_device_id) VALUES(?)").use { p ->
                            p.setObject(1, parentId); p.executeUpdate()
                        }
                        c.commit()
                        true
                    }
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            }
            if (!attemptAllowed) return@post call.familyFail("OTP_RATE_LIMITED", HttpStatusCode.TooManyRequests)
            val otpHash = familySha(req.otp + pepper)
            val session = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val kidsId = c.prepareStatement("""SELECT o.id,o.kids_device_id
                        FROM pairing_otps o JOIN app_devices k ON k.id=o.kids_device_id AND k.role='KIDS'
                        WHERE o.otp_hash=? AND o.consumed_at IS NULL AND (o.expires_at IS NULL OR o.expires_at>now())
                        ORDER BY o.created_at DESC LIMIT 1 FOR UPDATE OF o""").use { p ->
                        p.setString(1, otpHash)
                        p.executeQuery().use { r -> if (r.next()) r.getObject(2, UUID::class.java) else null }
                    } ?: run { c.rollback(); return@use null }
                    val parentActive = c.prepareStatement("""SELECT 1 FROM app_devices p
                        LEFT JOIN parent_access_controls a ON a.parent_device_id=p.id
                        WHERE p.id=? AND p.role='PARENT' AND
                          (COALESCE(a.account_status,'ACTIVE')='ACTIVE' OR
                           (a.account_status='SUSPENDED' AND a.suspended_until IS NOT NULL AND a.suspended_until<=now()))""").use { p ->
                        p.setObject(1, parentId); p.executeQuery().use { it.next() }
                    }
                    if (!parentActive) { c.rollback(); return@use null }
                    val sessionId = UUID.randomUUID()
                    val sessionExpiry = OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(15)
                    c.prepareStatement("INSERT INTO pairing_sessions(id,parent_device_id,kids_device_id,expires_at) VALUES(?,?,?,?)").use { p ->
                        p.setObject(1, sessionId); p.setObject(2, parentId); p.setObject(3, kidsId); p.setObject(4, sessionExpiry); p.executeUpdate()
                    }
                    c.prepareStatement("UPDATE pairing_otps SET consumed_at=now() WHERE otp_hash=? AND consumed_at IS NULL").use { p ->
                        p.setString(1, otpHash)
                        if (p.executeUpdate() != 1) throw IllegalStateException("PAIRING_OTP_ALREADY_USED")
                    }
                    c.commit()
                    Triple(sessionId, kidsId, sessionExpiry)
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            } ?: return@post call.familyFail("PAIRING_OTP_INVALID_OR_EXPIRED", HttpStatusCode.Forbidden)
            call.respond(mapOf("status" to "OTP_VERIFIED", "pairingSessionId" to session.first.toString(),
                "kidsDeviceId" to session.second.toString(), "expiresAt" to session.third.toString()))
        }

        get("/parent/plans") {
            val parentId = call.deviceId("PARENT") ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "PLANS_PAYMENTS")) return@get call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val sessionId = call.request.queryParameters["pairingSessionId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@get call.familyFail("PAIRING_SESSION_REQUIRED")
            val valid = familyDb.connection.use { c ->
                c.prepareStatement("SELECT 1 FROM pairing_sessions WHERE id=? AND parent_device_id=? AND expires_at>now()").use { p ->
                    p.setObject(1, sessionId); p.setObject(2, parentId); p.executeQuery().use { it.next() }
                }
            }
            if (!valid) return@get call.familyFail("PAIRING_SESSION_INVALID", HttpStatusCode.Forbidden)
            val plans = familyDb.connection.use { c ->
                c.prepareStatement("SELECT id,name,amount_paise,currency,duration_value,duration_unit,history_days,capabilities::text FROM subscription_plans WHERE active=true AND is_public=true AND is_lifetime_plan=false ORDER BY amount_paise").use { p ->
                    p.executeQuery().use { r ->
                        buildList {
                            while (r.next()) add(FamilyPlan(r.getObject(1).toString(), r.getString(2), r.getLong(3), r.getString(4), r.getInt(5), r.getString(6), r.getInt(7), familyJson.decodeFromString(r.getString(8))))
                        }
                    }
                }
            }
            call.respond(plans)
        }

        post("/parent/payments/orders") {
            val parentId = call.deviceId("PARENT") ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "PLANS_PAYMENTS")) return@post call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val req = call.receive<CreateOrderRequest>()
            val sessionId = runCatching { UUID.fromString(req.pairingSessionId) }.getOrNull() ?: return@post call.familyFail("PAIRING_SESSION_INVALID")
            val planId = runCatching { UUID.fromString(req.planId) }.getOrNull() ?: return@post call.familyFail("PLAN_UNAVAILABLE")
            val target = familyDb.connection.use { c ->
                c.prepareStatement("SELECT s.kids_device_id,p.amount_paise,p.currency FROM pairing_sessions s JOIN subscription_plans p ON p.id=? WHERE s.id=? AND s.parent_device_id=? AND s.expires_at>now() AND p.active=true AND p.is_public=true AND p.is_lifetime_plan=false").use { p ->
                    p.setObject(1, planId); p.setObject(2, sessionId); p.setObject(3, parentId)
                    p.executeQuery().use { r -> if (r.next()) Triple(r.getObject(1, UUID::class.java), r.getLong(2), r.getString(3)) else null }
                }
            } ?: return@post call.familyFail("PLAN_OR_PAIRING_SESSION_INVALID", HttpStatusCode.Forbidden)
            val key = familyEnv("RAZORPAY_KEY_ID")
            val secret = familyEnv("RAZORPAY_KEY_SECRET")
            if (key.isBlank() || secret.isBlank()) return@post call.familyFail("PAYMENT_GATEWAY_NOT_CONFIGURED", HttpStatusCode.ServiceUnavailable)
            val localId = UUID.randomUUID()
            val payload = buildJsonObject { put("amount", target.second); put("currency", target.third); put("receipt", localId.toString()) }.toString()
            val gatewayResponse = runCatching {
                familyHttp.send(HttpRequest.newBuilder(URI("https://api.razorpay.com/v1/orders"))
                    .header("Authorization", "Basic ${familyBasicAuth()}")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload)).build(), HttpResponse.BodyHandlers.ofString())
            }.getOrNull() ?: return@post call.familyFail("PAYMENT_GATEWAY_UNAVAILABLE", HttpStatusCode.BadGateway)
            if (gatewayResponse.statusCode() !in 200..299) return@post call.familyFail("GATEWAY_ORDER_CREATE_FAILED", HttpStatusCode.BadGateway)
            val gatewayOrderId = runCatching { familyJson.parseToJsonElement(gatewayResponse.body()).jsonObject["id"]?.jsonPrimitive?.content }.getOrNull()
                ?: return@post call.familyFail("GATEWAY_INVALID_RESPONSE", HttpStatusCode.BadGateway)
            familyDb.connection.use { c ->
                c.prepareStatement("INSERT INTO payment_orders(id,parent_device_id,kids_device_id,pairing_session_id,plan_id,gateway_order_id,amount_paise,currency,status) VALUES(?,?,?,?,?,?,?,?,'CREATED')").use { p ->
                    p.setObject(1, localId); p.setObject(2, parentId); p.setObject(3, target.first); p.setObject(4, sessionId)
                    p.setObject(5, planId); p.setString(6, gatewayOrderId); p.setLong(7, target.second); p.setString(8, target.third); p.executeUpdate()
                }
            }
            call.respond(CreateOrderResponse(localId.toString(), gatewayOrderId, target.second, target.third, key))
        }

        post("/parent/payments/verify") {
            val parentId = call.deviceId("PARENT") ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "PLANS_PAYMENTS")) return@post call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val req = call.receive<VerifyPaymentRequest>()
            val orderId = runCatching { UUID.fromString(req.orderId) }.getOrNull() ?: return@post call.familyFail("ORDER_INVALID")
            val order = familyDb.connection.use { c ->
                c.prepareStatement("SELECT gateway_order_id,amount_paise,currency,kids_device_id,plan_id,status FROM payment_orders WHERE id=? AND parent_device_id=?").use { p ->
                    p.setObject(1, orderId); p.setObject(2, parentId)
                    p.executeQuery().use { r -> if (r.next()) arrayOf(r.getString(1), r.getLong(2), r.getString(3), r.getObject(4, UUID::class.java), r.getObject(5, UUID::class.java), r.getString(6)) else null }
                }
            } ?: return@post call.familyFail("ORDER_NOT_FOUND", HttpStatusCode.NotFound)
            val key = familyEnv("RAZORPAY_KEY_ID")
            val secret = familyEnv("RAZORPAY_KEY_SECRET")
            if (key.isBlank() || secret.isBlank()) return@post call.familyFail("PAYMENT_GATEWAY_NOT_CONFIGURED", HttpStatusCode.ServiceUnavailable)
            val expected = familyHmac(secret, "${order[0]}|${req.gatewayPaymentId}")
            if (!MessageDigest.isEqual(expected.toByteArray(), req.gatewaySignature.lowercase().toByteArray()))
                return@post call.familyFail("PAYMENT_SIGNATURE_INVALID", HttpStatusCode.Forbidden)
            val gatewayPayment = runCatching {
                familyHttp.send(HttpRequest.newBuilder(URI("https://api.razorpay.com/v1/payments/${req.gatewayPaymentId}"))
                    .header("Authorization", "Basic ${familyBasicAuth()}").GET().build(), HttpResponse.BodyHandlers.ofString())
            }.getOrNull() ?: return@post call.familyFail("PAYMENT_GATEWAY_UNAVAILABLE", HttpStatusCode.BadGateway)
            if (gatewayPayment.statusCode() !in 200..299) return@post call.familyFail("GATEWAY_PAYMENT_LOOKUP_FAILED", HttpStatusCode.BadGateway)
            val payment = runCatching { familyJson.parseToJsonElement(gatewayPayment.body()).jsonObject }.getOrNull()
                ?: return@post call.familyFail("GATEWAY_INVALID_RESPONSE", HttpStatusCode.BadGateway)
            val paidOrder = payment["order_id"]?.jsonPrimitive?.content
            val paidAmount = payment["amount"]?.jsonPrimitive?.longOrNull
            val paidCurrency = payment["currency"]?.jsonPrimitive?.content
            val paidStatus = payment["status"]?.jsonPrimitive?.content
            if (paidOrder != order[0] || paidAmount != order[1] || paidCurrency != order[2] || paidStatus != "captured")
                return@post call.familyFail("PAYMENT_NOT_CAPTURED_OR_MISMATCH", HttpStatusCode.PaymentRequired)

            val result = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val currentOrder = c.prepareStatement("SELECT status,gateway_payment_id FROM payment_orders WHERE id=? FOR UPDATE").use { p ->
                        p.setObject(1, orderId)
                        p.executeQuery().use { r ->
                            if (!r.next()) throw IllegalStateException("ORDER_NOT_FOUND")
                            r.getString(1) to r.getString(2)
                        }
                    }
                    if (currentOrder.first == "CAPTURED") {
                        if (currentOrder.second != req.gatewayPaymentId)
                            throw IllegalStateException("ORDER_ALREADY_PROCESSED")
                        val existingPermit = c.prepareStatement(
                            "SELECT public_code,expires_at FROM permits WHERE payment_order_id=?"
                        ).use { p ->
                            p.setObject(1, orderId)
                            p.executeQuery().use { r -> if (r.next()) r.getString(1) to r.getObject(2).toString() else null }
                        } ?: throw IllegalStateException("PERMIT_NOT_FOUND")
                        c.commit()
                        return@use VerifyPaymentResponse(
                            "VERIFIED_AND_LINKED", existingPermit.first, existingPermit.second, (order[3] as UUID).toString()
                        )
                    }
                    if (currentOrder.first != "CREATED") throw IllegalStateException("ORDER_ALREADY_PROCESSED")
                    val duration = c.prepareStatement("SELECT duration_value,duration_unit FROM subscription_plans WHERE id=? AND active=true").use { p ->
                        p.setObject(1, order[4]); p.executeQuery().use { r -> if (r.next()) r.getInt(1) to r.getString(2) else null }
                    } ?: throw IllegalStateException("PLAN_UNAVAILABLE")
                    val previousPermit = c.prepareStatement("""SELECT p.id,p.expires_at,p.is_lifetime
                        FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                        WHERE b.kids_device_id=? AND b.parent_device_id=? AND b.revoked_at IS NULL FOR UPDATE""").use { p ->
                        p.setObject(1, order[3]); p.setObject(2, parentId)
                        p.executeQuery().use { r -> if (r.next()) Triple(r.getObject(1, UUID::class.java),
                            r.getObject(2, OffsetDateTime::class.java)?.toInstant(), r.getBoolean(3)) else null }
                    }
                    if (previousPermit?.third == true) throw IllegalStateException("LIFETIME_PERMIT_NO_RENEWAL")
                    val previousPermitId = previousPermit?.first
                    val now = Instant.now()
                    val expiryBase = previousPermit?.second?.takeIf { it.isAfter(now) } ?: now
                    val expiry = when (duration.second) {
                        "MINUTES" -> expiryBase.plusSeconds(duration.first * 60L)
                        "HOURS" -> expiryBase.plusSeconds(duration.first * 3600L)
                        "DAYS" -> expiryBase.plusSeconds(duration.first * 86400L)
                        "MONTHS" -> expiryBase.atZone(ZoneOffset.UTC).plusMonths(duration.first.toLong()).toInstant()
                        "YEARS" -> expiryBase.atZone(ZoneOffset.UTC).plusYears(duration.first.toLong()).toInstant()
                        else -> throw IllegalStateException("INVALID_PLAN_DURATION")
                    }
                    c.prepareStatement("UPDATE payment_orders SET status='CAPTURED',gateway_payment_id=?,verified_at=now() WHERE id=?").use { p ->
                        p.setString(1, req.gatewayPaymentId); p.setObject(2, orderId); p.executeUpdate()
                    }
                    val permitCode = "FS-" + familyToken().uppercase()
                    val permitId = UUID.randomUUID()
                    c.prepareStatement("INSERT INTO permits(id,public_code,kids_device_id,parent_device_id,plan_id,payment_order_id,starts_at,expires_at) VALUES(?,?,?,?,?,?,?,?)").use { p ->
                        p.setObject(1, permitId); p.setString(2, permitCode); p.setObject(3, order[3]); p.setObject(4, parentId)
                        p.setObject(5, order[4]); p.setObject(6, orderId)
                        p.setObject(7, OffsetDateTime.ofInstant(now, ZoneOffset.UTC)); p.setObject(8, OffsetDateTime.ofInstant(expiry, ZoneOffset.UTC)); p.executeUpdate()
                    }
                    if (previousPermitId != null) {
                        c.prepareStatement("""INSERT INTO permit_renewal_history(previous_permit_id,replacement_permit_id,payment_order_id)
                            VALUES(?,?,?)""").use { p ->
                            p.setObject(1, previousPermitId); p.setObject(2, permitId); p.setObject(3, orderId); p.executeUpdate()
                        }
                    }
                    c.prepareStatement("""INSERT INTO device_bindings(kids_device_id,parent_device_id,permit_id)
                        VALUES(?,?,?) ON CONFLICT(kids_device_id,parent_device_id) DO UPDATE
                        SET permit_id=EXCLUDED.permit_id,bound_at=now(),revoked_at=NULL""").use { p ->
                        p.setObject(1, order[3]); p.setObject(2, parentId); p.setObject(3, permitId); p.executeUpdate()
                    }
                    c.commit()
                    VerifyPaymentResponse("VERIFIED_AND_LINKED", permitCode, expiry.toString(), (order[3] as UUID).toString())
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            }
            call.respond(result)
        }

        get("/parent/devices") {
            val parentId = call.deviceId("PARENT") ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "DEVICE_MANAGEMENT"))
                return@get call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val devices = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT b.kids_device_id,p.public_code,s.name,
                    CASE WHEN p.is_lifetime THEN 'NEVER' ELSE p.expires_at::text END,
                    CASE WHEN b.revoked_at IS NOT NULL OR p.revoked_at IS NOT NULL OR
                        (NOT p.is_lifetime AND p.expires_at<=now()) THEN 'INACTIVE' ELSE 'ACTIVE' END,p.is_lifetime
                    FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                    JOIN subscription_plans s ON s.id=p.plan_id
                    LEFT JOIN parent_kids_device_controls x ON x.parent_device_id=b.parent_device_id AND x.kids_device_id=b.kids_device_id
                    WHERE b.parent_device_id=? AND b.revoked_at IS NULL
                      AND COALESCE(x.device_status,'ACTIVE')='ACTIVE' ORDER BY b.bound_at DESC""").use { p ->
                    p.setObject(1, parentId)
                    p.executeQuery().use { r ->
                        buildList {
                            while (r.next()) add(ParentDeviceSummary(r.getObject(1).toString(), r.getString(2), r.getString(3), r.getString(4), r.getString(5), r.getBoolean(6)))
                        }
                    }
                }
            }
            call.respond(devices)
        }

        get("/parent/purchases") {
            val parentId = call.deviceId("PARENT") ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "PLANS_PAYMENTS")) return@get call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val purchases = familyDb.connection.use { c ->
                c.prepareStatement("SELECT o.id,s.name,o.amount_paise,o.currency,o.status,p.public_code,o.created_at FROM payment_orders o JOIN subscription_plans s ON s.id=o.plan_id LEFT JOIN permits p ON p.payment_order_id=o.id WHERE o.parent_device_id=? ORDER BY o.created_at DESC").use { p ->
                    p.setObject(1, parentId)
                    p.executeQuery().use { r ->
                        buildList {
                            while (r.next()) add(ParentPurchaseSummary(r.getObject(1).toString(), r.getString(2), r.getLong(3), r.getString(4), r.getString(5), r.getString(6), r.getObject(7).toString()))
                        }
                    }
                }
            }
            call.respond(purchases)
        }

        post("/kids/reconnect") {
            val kidsId = call.deviceId("KIDS") ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            familyDb.connection.use { c ->
                c.prepareStatement("UPDATE app_devices SET last_seen_at=now() WHERE id=? AND role='KIDS'").use { p ->
                    p.setObject(1, kidsId); p.executeUpdate()
                }
            }
            val binding = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT p.public_code,CASE WHEN p.is_lifetime THEN 'NEVER' ELSE p.expires_at::text END,b.parent_device_id,p.is_lifetime,
                    CASE WHEN p.revoked_at IS NOT NULL THEN 'REVOKED'
                         WHEN (NOT p.is_lifetime AND p.expires_at<=now()) THEN 'EXPIRED' ELSE 'ACTIVE' END
                    FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                    WHERE b.kids_device_id=? AND b.revoked_at IS NULL""").use { p ->
                    p.setObject(1, kidsId)
                    p.executeQuery().use { r ->
                        if (r.next()) listOf(r.getString(1), r.getString(2), r.getObject(3).toString(), r.getString(5), r.getBoolean(4).toString()) else null
                    }
                }
            } ?: return@post call.familyFail("DEVICE_LINK_REVOKED", HttpStatusCode.Forbidden)
            // Pairing persists independently of a subscription Permit. An expired/revoked Permit
            // blocks data access, but does not force a new OTP unless the binding itself is revoked.
            call.respond(mapOf("status" to "BOUND", "permit" to binding[0], "expiresAt" to binding[1],
                "parentDeviceId" to binding[2], "permitStatus" to binding[3], "isLifetime" to binding[4].toBoolean(), "canShareData" to (binding[3] == "ACTIVE")))
        }
    }
}

private suspend fun io.ktor.server.routing.RoutingContext.bootstrapFamilyDevice(role: String) {
    val request = runCatching { call.receive<DeviceBootstrapRequest>() }.getOrNull()
        ?: return call.familyFail("INVALID_BOOTSTRAP_REQUEST")
    if (request.installFingerprint.length !in 16..128) return call.familyFail("INSTALL_FINGERPRINT_INVALID")
    val token = familyToken()
    val otp = if (role == "KIDS") familyOtp() else null
    val expiry = if (otp != null) familyDb.connection.use { c ->
        val config = c.prepareStatement("SELECT expiry_enabled,duration_value,duration_unit FROM kids_otp_expiry_settings WHERE singleton=true").use { p ->
            p.executeQuery().use { r -> if (r.next()) Triple(r.getBoolean(1),r.getInt(2),r.getString(3)) else Triple(true,10,"MINUTES") }
        }
        if (!config.first) null else {
            val now = OffsetDateTime.now(ZoneOffset.UTC)
            when (config.third.uppercase()) {
                "MINUTES" -> now.plusMinutes(config.second.toLong())
                "HOURS" -> now.plusHours(config.second.toLong())
                "DAYS" -> now.plusDays(config.second.toLong())
                "MONTHS" -> now.plusMonths(config.second.toLong())
                else -> now.plusMinutes(10)
            }
        }
    } else null
    val deviceId = familyDb.connection.use { c ->
        c.prepareStatement("INSERT INTO app_devices(role,install_fingerprint,token_hash) VALUES(?,?,?) ON CONFLICT(role,install_fingerprint) DO UPDATE SET last_seen_at=now(),token_hash=EXCLUDED.token_hash RETURNING id").use { p ->
            p.setString(1, role); p.setString(2, request.installFingerprint); p.setString(3, familyHashToken(token))
            p.executeQuery().use { r -> r.next(); r.getObject(1, UUID::class.java) }
        }
    }
    if (otp != null) {
        familyDb.connection.use { c ->
            c.prepareStatement("INSERT INTO pairing_otps(kids_device_id,otp_hash,expires_at) VALUES(?,?,?)").use { p ->
                p.setObject(1, deviceId); p.setString(2, familySha(otp + familyEnv("TOKEN_PEPPER")))
                if (expiry == null) p.setNull(3, java.sql.Types.TIMESTAMP_WITH_TIMEZONE) else p.setObject(3, expiry)
                p.executeUpdate()
            }
        }
    }
    call.respond(DeviceBootstrapResponse(deviceId.toString(), token, otp, expiry?.toString()))
}

private suspend fun io.ktor.server.routing.RoutingContext.refreshDeviceIdentity(role: String) {
    val id = call.deviceId(role) ?: return call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
    val req = runCatching { call.receive<DeviceIdentityRefreshRequest>() }.getOrNull()
        ?: return call.familyFail("DEVICE_IDENTITY_INVALID")
    if (!req.installFingerprint.matches(Regex("[a-fA-F0-9]{64}"))) return call.familyFail("DEVICE_IDENTITY_INVALID")
    val changed = familyDb.connection.use { c ->
        c.prepareStatement("UPDATE app_devices SET install_fingerprint=?,last_seen_at=now() WHERE id=? AND role=? AND NOT EXISTS (SELECT 1 FROM app_devices other WHERE other.role=? AND other.install_fingerprint=? AND other.id<>?)").use { p ->
            p.setString(1,req.installFingerprint); p.setObject(2,id); p.setString(3,role); p.setString(4,role); p.setString(5,req.installFingerprint); p.setObject(6,id); p.executeUpdate()
        }
    }
    if (changed != 1) return call.familyFail("DEVICE_IDENTITY_CONFLICT", HttpStatusCode.Conflict)
    call.respond(mapOf("status" to "DEVICE_IDENTITY_VERIFIED", "deviceId" to id.toString()))
}
