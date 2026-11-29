package com.familysafety.backend

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.delete
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Serializable data class SavePaymentReceivingRequest(
    val methodType: String,
    val displayName: String,
    val details: Map<String, String> = emptyMap(),
    val qrDataUri: String? = null,
    val active: Boolean = true
)
@Serializable data class SubmitManualPaymentRequest(
    val pairingSessionId: String,
    val planId: String,
    val transactionId: String
)
@Serializable data class ManualPaymentReviewRequest(val note: String = "")

private val receivingJson = Json { ignoreUnknownKeys = true }
private val receivingTypes = setOf("UPI", "GOOGLE_PAY_UPI", "BANK_ACCOUNT", "BUSINESS_BANK_ACCOUNT", "QR_CODE")

fun Route.ownerControlledPaymentRoutes() {
    route("/v1") {
        get("/public/payment-receiving") {
            val row = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT method_type,display_name,details::text,qr_data_uri,updated_at
                    FROM payment_receiving_settings WHERE singleton_key=true AND active=true""").use { p ->
                    p.executeQuery().use { r -> if (r.next()) mapOf(
                        "methodType" to r.getString(1), "displayName" to r.getString(2),
                        "details" to receivingJson.parseToJsonElement(r.getString(3)),
                        "qrDataUri" to r.getString(4), "updatedAt" to r.getObject(5).toString(), "active" to true
                    ) else null }
                }
            }
            call.respond(row ?: mapOf("active" to false))
        }

        get("/parent/payment-receiving") {
            val parentId = call.deviceId("PARENT") ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val sessionId = call.request.queryParameters["pairingSessionId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@get call.familyFail("PAIRING_SESSION_REQUIRED")
            val valid = familyDb.connection.use { c ->
                c.prepareStatement("SELECT 1 FROM pairing_sessions WHERE id=? AND parent_device_id=? AND expires_at>now()").use { p ->
                    p.setObject(1,sessionId); p.setObject(2,parentId); p.executeQuery().use { it.next() }
                }
            }
            if (!valid) return@get call.familyFail("PAIRING_SESSION_INVALID", HttpStatusCode.Forbidden)
            val row = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT method_type,display_name,details::text,qr_data_uri,updated_at
                    FROM payment_receiving_settings WHERE singleton_key=true AND active=true""").use { p ->
                    p.executeQuery().use { r -> if (r.next()) mapOf(
                        "methodType" to r.getString(1), "displayName" to r.getString(2),
                        "details" to receivingJson.parseToJsonElement(r.getString(3)),
                        "qrDataUri" to r.getString(4), "updatedAt" to r.getObject(5).toString(), "active" to true
                    ) else null }
                }
            }
            call.respond(row ?: mapOf("active" to false))
        }

        get("/private/settings/payment-receiving") {
            if (!ownerSessionValid(call)) return@get call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val row = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT method_type,display_name,details::text,qr_data_uri,active,updated_at
                    FROM payment_receiving_settings WHERE singleton_key=true""").use { p ->
                    p.executeQuery().use { r -> if (r.next()) mapOf(
                        "methodType" to r.getString(1), "displayName" to r.getString(2),
                        "details" to receivingJson.parseToJsonElement(r.getString(3)),
                        "qrDataUri" to r.getString(4), "active" to r.getBoolean(5),
                        "updatedAt" to r.getObject(6).toString()
                    ) else mapOf("active" to false) }
                }
            }
            call.respond(row)
        }

        post("/private/settings/payment-receiving") {
            if (!ownerSessionValid(call)) return@post call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val req = runCatching { call.receive<SavePaymentReceivingRequest>() }.getOrNull()
                ?: return@post call.familyFail("PAYMENT_SETTINGS_INVALID")
            val type = req.methodType.uppercase()
            val details = req.details.mapKeys { it.key.trim() }.mapValues { it.value.trim() }
            val validDetails = when (type) {
                "UPI", "GOOGLE_PAY_UPI" -> details["upiId"].orEmpty().matches(Regex("[A-Za-z0-9._-]{2,}@[A-Za-z]{2,}"))
                "BANK_ACCOUNT", "BUSINESS_BANK_ACCOUNT" ->
                    details["accountName"].orEmpty().isNotBlank() &&
                    details["accountNumber"].orEmpty().length in 6..34 &&
                    details["ifsc"].orEmpty().matches(Regex("[A-Za-z]{4}0[A-Za-z0-9]{6}")) &&
                    details["bankName"].orEmpty().isNotBlank()
                "QR_CODE" -> req.qrDataUri.orEmpty().let {
                    it.startsWith("data:image/") && it.length <= 2_500_000 &&
                        (it.startsWith("data:image/png;base64,") || it.startsWith("data:image/jpeg;base64,") ||
                         it.startsWith("data:image/webp;base64,"))
                }
                else -> false
            }
            if (type !in receivingTypes || req.displayName.isBlank() || req.displayName.length > 100 ||
                details.size > 12 || details.any { it.key.length > 40 || it.value.length > 200 } || !validDetails)
                return@post call.familyFail("PAYMENT_SETTINGS_INVALID")
            familyDb.connection.use { c ->
                c.prepareStatement("""INSERT INTO payment_receiving_settings
                    (singleton_key,method_type,display_name,details,qr_data_uri,active,updated_at)
                    VALUES(true,?,?,?::jsonb,?,?,now())
                    ON CONFLICT(singleton_key) DO UPDATE SET method_type=EXCLUDED.method_type,
                    display_name=EXCLUDED.display_name,details=EXCLUDED.details,qr_data_uri=EXCLUDED.qr_data_uri,
                    active=EXCLUDED.active,updated_at=now()""").use { p ->
                    p.setString(1,type); p.setString(2,req.displayName.trim())
                    p.setString(3,receivingJson.encodeToString(details))package com.familysafety.backend

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.delete
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Serializable data class SavePaymentReceivingRequest(
    val methodType: String,
    val displayName: String,
    val details: Map<String, String> = emptyMap(),
    val qrDataUri: String? = null,
    val active: Boolean = true
)
@Serializable data class SubmitManualPaymentRequest(
    val pairingSessionId: String,
    val planId: String,
    val transactionId: String
)
@Serializable data class ManualPaymentReviewRequest(val note: String = "")

private val receivingJson = Json { ignoreUnknownKeys = true }
private val receivingTypes = setOf("UPI", "GOOGLE_PAY_UPI", "BANK_ACCOUNT", "BUSINESS_BANK_ACCOUNT", "QR_CODE")

fun Route.ownerControlledPaymentRoutes() {
    route("/v1") {
        get("/public/payment-receiving") {
            val row = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT method_type,display_name,details::text,qr_data_uri,updated_at
                    FROM payment_receiving_settings WHERE singleton_key=true AND active=true""").use { p ->
                    p.executeQuery().use { r -> if (r.next()) mapOf(
                        "methodType" to r.getString(1), "displayName" to r.getString(2),
                        "details" to receivingJson.parseToJsonElement(r.getString(3)),
                        "qrDataUri" to r.getString(4), "updatedAt" to r.getObject(5).toString(), "active" to true
                    ) else null }
                }
            }
            call.respond(row ?: mapOf("active" to false))
        }

        get("/parent/payment-receiving") {
            val parentId = call.deviceId("PARENT") ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val sessionId = call.request.queryParameters["pairingSessionId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@get call.familyFail("PAIRING_SESSION_REQUIRED")
            val valid = familyDb.connection.use { c ->
                c.prepareStatement("SELECT 1 FROM pairing_sessions WHERE id=? AND parent_device_id=? AND expires_at>now()").use { p ->
                    p.setObject(1,sessionId); p.setObject(2,parentId); p.executeQuery().use { it.next() }
                }
            }
            if (!valid) return@get call.familyFail("PAIRING_SESSION_INVALID", HttpStatusCode.Forbidden)
            val row = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT method_type,display_name,details::text,qr_data_uri,updated_at
                    FROM payment_receiving_settings WHERE singleton_key=true AND active=true""").use { p ->
                    p.executeQuery().use { r -> if (r.next()) mapOf(
                        "methodType" to r.getString(1), "displayName" to r.getString(2),
                        "details" to receivingJson.parseToJsonElement(r.getString(3)),
                        "qrDataUri" to r.getString(4), "updatedAt" to r.getObject(5).toString(), "active" to true
                    ) else null }
                }
            }
            call.respond(row ?: mapOf("active" to false))
        }

        get("/private/settings/payment-receiving") {
            if (!ownerSessionValid(call)) return@get call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val row = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT method_type,display_name,details::text,qr_data_uri,active,updated_at
                    FROM payment_receiving_settings WHERE singleton_key=true""").use { p ->
                    p.executeQuery().use { r -> if (r.next()) mapOf(
                        "methodType" to r.getString(1), "displayName" to r.getString(2),
                        "details" to receivingJson.parseToJsonElement(r.getString(3)),
                        "qrDataUri" to r.getString(4), "active" to r.getBoolean(5),
                        "updatedAt" to r.getObject(6).toString()
                    ) else mapOf("active" to false) }
                }
            }
            call.respond(row)
        }

        post("/private/settings/payment-receiving") {
            if (!ownerSessionValid(call)) return@post call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val req = runCatching { call.receive<SavePaymentReceivingRequest>() }.getOrNull()
                ?: return@post call.familyFail("PAYMENT_SETTINGS_INVALID")
            val type = req.methodType.uppercase()
            val details = req.details.mapKeys { it.key.trim() }.mapValues { it.value.trim() }
            val validDetails = when (type) {
                "UPI", "GOOGLE_PAY_UPI" -> details["upiId"].orEmpty().matches(Regex("[A-Za-z0-9._-]{2,}@[A-Za-z]{2,}"))
                "BANK_ACCOUNT", "BUSINESS_BANK_ACCOUNT" ->
                    details["accountName"].orEmpty().isNotBlank() &&
                    details["accountNumber"].orEmpty().length in 6..34 &&
                    details["ifsc"].orEmpty().matches(Regex("[A-Za-z]{4}0[A-Za-z0-9]{6}")) &&
                    details["bankName"].orEmpty().isNotBlank()
                "QR_CODE" -> req.qrDataUri.orEmpty().let {
                    it.startsWith("data:image/") && it.length <= 2_500_000 &&
                        (it.startsWith("data:image/png;base64,") || it.startsWith("data:image/jpeg;base64,") ||
                         it.startsWith("data:image/webp;base64,"))
                }
                else -> false
            }
            if (type !in receivingTypes || req.displayName.isBlank() || req.displayName.length > 100 ||
                details.size > 12 || details.any { it.key.length > 40 || it.value.length > 200 } || !validDetails)
                return@post call.familyFail("PAYMENT_SETTINGS_INVALID")
            familyDb.connection.use { c ->
                c.prepareStatement("""INSERT INTO payment_receiving_settings
                    (singleton_key,method_type,display_name,details,qr_data_uri,active,updated_at)
                    VALUES(true,?,?,?::jsonb,?,?,now())
                    ON CONFLICT(singleton_key) DO UPDATE SET method_type=EXCLUDED.method_type,
                    display_name=EXCLUDED.display_name,details=EXCLUDED.details,qr_data_uri=EXCLUDED.qr_data_uri,
                    active=EXCLUDED.active,updated_at=now()""").use { p ->
                    p.setString(1,type); p.setString(2,req.displayName.trim())
                    p.setString(3,receivingJson.encodeToString(kotlinx.serialization.json.JsonObject.serializer(),
                        kotlinx.serialization.json.buildJsonObject { details.forEach { (k,v) -> put(k, kotlinx.serialization.json.JsonPrimitive(v)) } }))
                    p.setString(4,req.qrDataUri); p.setBoolean(5,req.active); p.executeUpdate()
                }
            }
            call.respond(mapOf("status" to "SAVED", "active" to req.active))
        }

        delete("/private/settings/payment-receiving") {
            if (!ownerSessionValid(call)) return@delete call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            familyDb.connection.use { c ->
                c.prepareStatement("UPDATE payment_receiving_settings SET active=false,updated_at=now() WHERE singleton_key=true").use { it.executeUpdate() }
            }
            call.respond(mapOf("status" to "DEACTIVATED"))
        }

        post("/parent/payment-submissions") {
            val parentId = call.deviceId("PARENT") ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val req = runCatching { call.receive<SubmitManualPaymentRequest>() }.getOrNull()
                ?: return@post call.familyFail("PAYMENT_SUBMISSION_INVALID")
            val sessionId = runCatching { UUID.fromString(req.pairingSessionId) }.getOrNull()
                ?: return@post call.familyFail("PAIRING_SESSION_INVALID")
            val planId = runCatching { UUID.fromString(req.planId) }.getOrNull()
                ?: return@post call.familyFail("PLAN_UNAVAILABLE")
            val tx = req.transactionId.trim()
            if (tx.length !in 4..160 || !tx.matches(Regex("[A-Za-z0-9._/-]+")))
                return@post call.familyFail("TRANSACTION_ID_INVALID")
            val submissionId = UUID.randomUUID()
            val inserted = familyDb.connection.use { c ->
                c.prepareStatement("""INSERT INTO payment_submissions
                    (id,parent_device_id,kids_device_id,pairing_session_id,plan_id,amount_paise,currency,
                     payment_method_snapshot,transaction_id)
                    SELECT ?,s.parent_device_id,s.kids_device_id,s.id,p.id,p.amount_paise,p.currency,
                      jsonb_build_object('methodType',m.method_type,'displayName',m.display_name,'details',m.details),
                      ? FROM pairing_sessions s JOIN subscription_plans p ON p.id=?
                      JOIN payment_receiving_settings m ON m.singleton_key=true AND m.active=true
                    WHERE s.id=? AND s.parent_device_id=? AND s.expires_at>now()
                      AND p.active=true AND p.is_public=true AND p.is_lifetime_plan=false
                    ON CONFLICT(parent_device_id,transaction_id) DO NOTHING""").use { p ->
                    p.setObject(1,submissionId); p.setString(2,tx); p.setObject(3,planId)
                    p.setObject(4,sessionId); p.setObject(5,parentId); p.executeUpdate()
                }
            }
            if (inserted == 0) return@post call.familyFail("PAYMENT_METHOD_UNAVAILABLE_OR_DUPLICATE_TRANSACTION", HttpStatusCode.Conflict)
            call.respond(HttpStatusCode.Created, mapOf("submissionId" to submissionId.toString(), "status" to "PENDING",
                "message" to "Transaction submitted. Permit activates after Owner verification."))
        }

        get("/private/payment-submissions") {
            if (!ownerSessionValid(call)) return@get call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val rows = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT id,parent_device_id,kids_device_id,plan_id,amount_paise,currency,
                    payment_method_snapshot::text,transaction_id,status,submitted_at
                    FROM payment_submissions WHERE status='PENDING' ORDER BY submitted_at""").use { p ->
                    p.executeQuery().use { r -> buildList {
                        while (r.next()) add(mapOf("submissionId" to r.getObject(1).toString(),
                            "parentDeviceId" to r.getObject(2).toString(),"kidsDeviceId" to r.getObject(3).toString(),
                            "planId" to r.getObject(4).toString(),"amountPaise" to r.getLong(5),
                            "currency" to r.getString(6),"paymentMethod" to receivingJson.parseToJsonElement(r.getString(7)),
                            "transactionId" to r.getString(8),"status" to r.getString(9),"submittedAt" to r.getObject(10).toString()))
                    } }
                }
            }
            call.respond(rows)
        }

        post("/private/payment-submissions/{submissionId}/approve") {
            if (!ownerSessionValid(call)) return@post call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val id = call.parameters["submissionId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@post call.familyFail("SUBMISSION_ID_INVALID")
            val result = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val row = c.prepareStatement("""SELECT parent_device_id,kids_device_id,plan_id
                        FROM payment_submissions WHERE id=? AND status='PENDING' FOR UPDATE""").use { p ->
                        p.setObject(1,id); p.executeQuery().use { r ->
                            if (r.next()) Triple(r.getObject(1,UUID::class.java),r.getObject(2,UUID::class.java),
                                r.getObject(3,UUID::class.java)) else null
                        }
                    } ?: run { c.rollback(); return@use null }
                    val plan = c.prepareStatement("""SELECT name,duration_value,duration_unit FROM subscription_plans
                        WHERE id=? AND active=true AND is_public=true AND is_lifetime_plan=false""").use { p ->
                        p.setObject(1,row.third); p.executeQuery().use { r ->
                            if (r.next()) Triple(r.getString(1),r.getInt(2),r.getString(3)) else null
                        }
                    } ?: throw IllegalStateException("PLAN_UNAVAILABLE")
                    val fingerprint = c.prepareStatement("SELECT install_fingerprint FROM app_devices WHERE id=? AND role='KIDS'").use { p ->
                        p.setObject(1,row.second); p.executeQuery().use { r -> if (r.next()) r.getString(1) else null }
                    } ?: throw IllegalStateException("KIDS_DEVICE_NOT_FOUND")
                    val previous = c.prepareStatement("""SELECT p.id,p.expires_at,p.is_lifetime FROM device_bindings b
                        JOIN permits p ON p.id=b.permit_id WHERE b.kids_device_id=? AND b.parent_device_id=?
                        AND b.revoked_at IS NULL FOR UPDATE""").use { p ->
                        p.setObject(1,row.second); p.setObject(2,row.first)
                        p.executeQuery().use { r -> if (r.next()) Triple(r.getObject(1,UUID::class.java),
                            r.getObject(2,OffsetDateTime::class.java)?.toInstant(),r.getBoolean(3)) else null }
                    }
                    if (previous?.third == true) throw IllegalStateException("LIFETIME_PERMIT_NO_RENEWAL")
                    val now = Instant.now()
                    val base = previous?.second?.takeIf { it.isAfter(now) } ?: now
                    val expiry = when (plan.third) {
                        "MINUTES" -> base.plusSeconds(plan.second*60L)
                        "HOURS" -> base.plusSeconds(plan.second*3600L)
                        "DAYS" -> base.plusSeconds(plan.second*86400L)
                        "MONTHS" -> base.atZone(ZoneOffset.UTC).plusMonths(plan.second.toLong()).toInstant()
                        "YEARS" -> base.atZone(ZoneOffset.UTC).plusYears(plan.second.toLong()).toInstant()
                        else -> throw IllegalStateException("INVALID_PLAN_DURATION")
                    }
                    val permitId = UUID.randomUUID()
                    val code = "FS-MAN-" + UUID.randomUUID().toString().replace("-","").take(20).uppercase()
                    c.prepareStatement("""INSERT INTO permits
                        (id,public_code,kids_device_id,parent_device_id,plan_id,payment_order_id,starts_at,expires_at,
                         is_lifetime,issued_by_owner,device_fingerprint_snapshot)
                        VALUES(?,?,?,?,?,NULL,?,?,false,true,?)""").use { p ->
                        p.setObject(1,permitId); p.setString(2,code); p.setObject(3,row.second); p.setObject(4,row.first)
                        p.setObject(5,row.third); p.setObject(6,OffsetDateTime.ofInstant(now,ZoneOffset.UTC))
                        p.setObject(7,OffsetDateTime.ofInstant(expiry,ZoneOffset.UTC)); p.setString(8,fingerprint); p.executeUpdate()
                    }
                    c.prepareStatement("""INSERT INTO device_bindings(kids_device_id,parent_device_id,permit_id)
                        VALUES(?,?,?) ON CONFLICT(kids_device_id,parent_device_id) DO UPDATE
                        SET permit_id=EXCLUDED.permit_id,bound_at=now(),revoked_at=NULL""").use { p ->
                        p.setObject(1,row.second); p.setObject(2,row.first); p.setObject(3,permitId); p.executeUpdate()
                    }
                    c.prepareStatement("""UPDATE payment_submissions SET status='APPROVED',reviewed_at=now(),
                        reviewed_by='OWNER',permit_id=? WHERE id=? AND status='PENDING'""").use { p ->
                        p.setObject(1,permitId); p.setObject(2,id)
                        if (p.executeUpdate()!=1) throw IllegalStateException("SUBMISSION_ALREADY_REVIEWED")
                    }
                    c.commit()
                    mapOf("status" to "APPROVED","permitId" to permitId.toString(),"permitCode" to code,
                        "kidsDeviceId" to row.second.toString(),"expiresAt" to expiry.toString(),"plan" to plan.first)
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            } ?: return@post call.familyFail("SUBMISSION_NOT_PENDING", HttpStatusCode.Conflict)
            call.respond(result)
        }

        post("/private/payment-submissions/{submissionId}/reject") {
            if (!ownerSessionValid(call)) return@post call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val id = call.parameters["submissionId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@post call.familyFail("SUBMISSION_ID_INVALID")
            val changed = familyDb.connection.use { c ->
                c.prepareStatement("""UPDATE payment_submissions SET status='REJECTED',reviewed_at=now(),
                    reviewed_by='OWNER' WHERE id=? AND status='PENDING'""").use { p -> p.setObject(1,id); p.executeUpdate() }
            }
            if (changed==0) return@post call.familyFail("SUBMISSION_NOT_PENDING", HttpStatusCode.Conflict)
            call.respond(mapOf("status" to "REJECTED"))
        }
    }
}
