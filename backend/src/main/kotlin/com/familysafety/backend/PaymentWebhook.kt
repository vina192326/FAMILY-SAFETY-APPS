package com.familysafety.backend

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private val webhookRandom = SecureRandom()
private val webhookJson = Json { ignoreUnknownKeys = true }

internal fun razorpayWebhookSignature(secret: String, rawBody: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    return mac.doFinal(rawBody.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}

internal fun isValidRazorpayWebhookSignature(secret: String, rawBody: String, supplied: String): Boolean {
    if (secret.isBlank() || supplied.length != 64 || !supplied.matches(Regex("[0-9a-fA-F]{64}"))) return false
    val expected = razorpayWebhookSignature(secret, rawBody)
    return MessageDigest.isEqual(expected.toByteArray(Charsets.US_ASCII), supplied.lowercase().toByteArray(Charsets.US_ASCII))
}

private data class CapturedPayment(
    val id: String,
    val orderId: String,
    val amount: Long,
    val currency: String,
    val status: String
)

private fun parseCapturedPayment(rawBody: String): Pair<String, CapturedPayment>? = runCatching {
    val root = webhookJson.parseToJsonElement(rawBody).jsonObject
    val event = root["event"]?.jsonPrimitive?.content ?: return null
    val entity = root["payload"]!!.jsonObject["payment"]!!.jsonObject["entity"]!!.jsonObject
    event to CapturedPayment(
        entity["id"]!!.jsonPrimitive.content,
        entity["order_id"]!!.jsonPrimitive.content,
        entity["amount"]!!.jsonPrimitive.longOrNull ?: return null,
        entity["currency"]!!.jsonPrimitive.content,
        entity["status"]!!.jsonPrimitive.content
    )
}.getOrNull()

/**
 * Razorpay webhook is a second, server-authenticated payment confirmation path.
 * The unique event ID makes retries safe; the payment-order row lock prevents
 * webhook and client verification from issuing two Permits for one order.
 */
fun Route.razorpayWebhookRoutes() {
    route("/v1/webhooks") {
        post("/razorpay") {
            val secret = familyEnv("RAZORPAY_WEBHOOK_SECRET")
            if (secret.isBlank()) return@post call.familyFail("PAYMENT_WEBHOOK_NOT_CONFIGURED", HttpStatusCode.ServiceUnavailable)

            val contentLength = call.request.headers["Content-Length"]?.toLongOrNull()
            if (contentLength != null && contentLength > 1_048_576L)
                return@post call.familyFail("WEBHOOK_PAYLOAD_TOO_LARGE", HttpStatusCode.PayloadTooLarge)

            val rawBody = runCatching { call.receiveText() }.getOrNull()
                ?: return@post call.familyFail("WEBHOOK_PAYLOAD_INVALID")
            if (rawBody.toByteArray(Charsets.UTF_8).size !in 1..1_048_576)
                return@post call.familyFail("WEBHOOK_PAYLOAD_INVALID", HttpStatusCode.PayloadTooLarge)

            val signature = call.request.headers["X-Razorpay-Signature"].orEmpty()
            if (!isValidRazorpayWebhookSignature(secret, rawBody, signature))
                return@post call.familyFail("WEBHOOK_SIGNATURE_INVALID", HttpStatusCode.Unauthorized)

            val eventId = call.request.headers["X-Razorpay-Event-Id"]?.trim().orEmpty()
            if (eventId.isBlank() || eventId.length > 200)
                return@post call.familyFail("WEBHOOK_EVENT_ID_REQUIRED")

            val parsed = parseCapturedPayment(rawBody)
                ?: return@post call.respond(HttpStatusCode.Accepted, mapOf("status" to "IGNORED"))
            val (eventType, payment) = parsed
            if (eventType != "payment.captured")
                return@post call.respond(HttpStatusCode.Accepted, mapOf("status" to "IGNORED"))
            if (payment.status != "captured" || payment.id.isBlank() || payment.orderId.isBlank() ||
                payment.amount <= 0 || payment.currency.length != 3)
                return@post call.familyFail("WEBHOOK_PAYMENT_INVALID")

            val outcome = runCatching {
                familyDb.connection.use { c ->
                    c.autoCommit = false
                    try {
                        val claimedEvent = c.prepareStatement(
                            """INSERT INTO razorpay_webhook_events(event_id,event_type,gateway_payment_id)
                               VALUES(?,?,?) ON CONFLICT(event_id) DO NOTHING"""
                        ).use { p ->
                            p.setString(1, eventId); p.setString(2, eventType); p.setString(3, payment.id)
                            p.executeUpdate()
                        }
                        if (claimedEvent == 0) {
                            c.commit()
                            return@use "DUPLICATE"
                        }

                        val order = c.prepareStatement(
                            """SELECT id,parent_device_id,kids_device_id,plan_id,amount_paise,currency,status,gateway_payment_id
                               FROM payment_orders WHERE gateway_order_id=? FOR UPDATE"""
                        ).use { p ->
                            p.setString(1, payment.orderId)
                            p.executeQuery().use { r ->
                                if (!r.next()) null else arrayOf(
                                    r.getObject(1, UUID::class.java), r.getObject(2, UUID::class.java),
                                    r.getObject(3, UUID::class.java), r.getObject(4, UUID::class.java),
                                    r.getLong(5), r.getString(6), r.getString(7), r.getString(8)
                                )
                            }
                        } ?: throw IllegalStateException("ORDER_NOT_FOUND")

                        if (payment.amount != order[4] || payment.currency != order[5])
                            throw IllegalStateException("PAYMENT_MISMATCH")

                        if (order[6] == "CAPTURED") {
                            if (order[7] != payment.id) throw IllegalStateException("ORDER_ALREADY_CAPTURED")
                            c.commit()
                            return@use "ALREADY_VERIFIED"
                        }
                        if (order[6] != "CREATED") throw IllegalStateException("ORDER_NOT_PAYABLE")

                        val duration = c.prepareStatement(
                            "SELECT duration_value,duration_unit FROM subscription_plans WHERE id=? AND active=true"
                        ).use { p ->
                            p.setObject(1, order[3])
                            p.executeQuery().use { r -> if (r.next()) r.getInt(1) to r.getString(2) else null }
                        } ?: throw IllegalStateException("PLAN_UNAVAILABLE")

                        val previousPermit = c.prepareStatement("""SELECT p.id,p.expires_at,p.is_lifetime
                            FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                            WHERE b.kids_device_id=? AND b.parent_device_id=? AND b.revoked_at IS NULL FOR UPDATE""").use { p ->
                            p.setObject(1, order[2]); p.setObject(2, order[1])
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
                        val permitCode = "FS-" + ByteArray(18).also(webhookRandom::nextBytes)
                            .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
                        val permitId = UUID.randomUUID()

                        c.prepareStatement(
                            "UPDATE payment_orders SET status='CAPTURED',gateway_payment_id=?,verified_at=now() WHERE id=? AND status='CREATED'"
                        ).use { p ->
                            p.setString(1, payment.id); p.setObject(2, order[0])
                            if (p.executeUpdate() != 1) throw IllegalStateException("ORDER_ALREADY_PROCESSED")
                        }
                        c.prepareStatement(
                            """INSERT INTO permits(id,public_code,kids_device_id,parent_device_id,plan_id,payment_order_id,starts_at,expires_at)
                               VALUES(?,?,?,?,?,?,?,?)"""
                        ).use { p ->
                            p.setObject(1, permitId); p.setString(2, permitCode); p.setObject(3, order[2])
                            p.setObject(4, order[1]); p.setObject(5, order[3]); p.setObject(6, order[0])
                            p.setObject(7, OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                            p.setObject(8, OffsetDateTime.ofInstant(expiry, ZoneOffset.UTC)); p.executeUpdate()
                        }
                        if (previousPermitId != null) {
                            c.prepareStatement("""INSERT INTO permit_renewal_history(previous_permit_id,replacement_permit_id,payment_order_id)
                                VALUES(?,?,?)""").use { p ->
                                p.setObject(1, previousPermitId); p.setObject(2, permitId); p.setObject(3, order[0]); p.executeUpdate()
                            }
                        }
                        c.prepareStatement(
                            """INSERT INTO device_bindings(kids_device_id,parent_device_id,permit_id) VALUES(?,?,?)
                        ON CONFLICT(kids_device_id,parent_device_id) DO UPDATE
                        SET permit_id=EXCLUDED.permit_id,bound_at=now(),revoked_at=NULL"""
                        ).use { p ->
                            p.setObject(1, order[2]); p.setObject(2, order[1]); p.setObject(3, permitId); p.executeUpdate()
                        }
                        c.commit()
                        "PERMIT_ISSUED"
                    } catch (e: Exception) {
                        c.rollback()
                        throw e
                    } finally { c.autoCommit = true }
                }
            }.getOrElse { error ->
                val code = error.message.orEmpty()
                when (code) {
                    "ORDER_NOT_FOUND" -> return@post call.familyFail(code, HttpStatusCode.NotFound)
                    "PAYMENT_MISMATCH", "ORDER_ALREADY_CAPTURED" -> return@post call.familyFail(code, HttpStatusCode.Conflict)
                    "PARENT_ALREADY_LINKED_TO_KIDS", "ORDER_NOT_PAYABLE", "PLAN_UNAVAILABLE" ->
                        return@post call.familyFail(code, HttpStatusCode.Conflict)
                    else -> return@post call.familyFail("WEBHOOK_PROCESSING_FAILED", HttpStatusCode.InternalServerError)
                }
            }
            call.respond(HttpStatusCode.Accepted, mapOf("status" to outcome))
        }
    }
}
