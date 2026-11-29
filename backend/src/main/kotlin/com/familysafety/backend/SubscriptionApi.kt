package com.familysafety.backend

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Serializable data class OwnerPlanRequest(
    val name: String,
    val amountPaise: Long,
    val currency: String = "INR",
    val durationValue: Int,
    val durationUnit: String,
    val historyDays: Int = 7,
    val capabilities: List<String> = emptyList(),
    val isPublic: Boolean = true
)
@Serializable data class OwnerPlanUpdateRequest(val name: String, val amountPaise: Long, val currency: String = "INR", val durationValue: Int, val durationUnit: String, val historyDays: Int = 7, val capabilities: List<String> = emptyList(), val isPublic: Boolean = true, val active: Boolean = true)
@Serializable data class ParentLifetimeRequest(val pairingSessionId: String)
@Serializable data class PermitRenewalSummary(val previousPermitCode: String, val replacementPermitCode: String, val planName: String, val amountPaise: Long, val currency: String, val renewedAt: String)
@Serializable data class OwnerPlanSummary(val id: String, val name: String, val amountPaise: Long, val currency: String, val durationValue: Int, val durationUnit: String, val historyDays: Int, val capabilities: List<String>, val isPublic: Boolean, val active: Boolean)
@Serializable data class PermitStatusResponse(
    val permitId: String, val permitCode: String, val plan: String,
    val status: String, val activatedAt: String, val expiresAt: String?,
    val remainingSeconds: Long?, val isLifetime: Boolean,
    val renewalRequired: Boolean, val expiryLabel: String,
    val renewalLabel: String, val permitStatus: String
)

internal fun validPlanDuration(value: Int, unit: String): Boolean = when (unit.uppercase()) {
    "MINUTES" -> value in 60..1_051_200
    "HOURS" -> value in 1..17_520
    "DAYS" -> value in 1..730
    "MONTHS" -> value in 1..24
    "YEARS" -> value in 1..2
    else -> false
}

fun Route.subscriptionAndLifetimeRoutes() {
    route("/v1") {
        get("/private/subscription/plans") {
            if (!ownerSessionValid(call)) return@get call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val rows = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT id,name,amount_paise,currency,duration_value,duration_unit,
                    history_days,capabilities::text,is_public,active FROM subscription_plans
                    WHERE is_lifetime_plan=false ORDER BY created_at DESC""").use { p ->
                    p.executeQuery().use { r -> buildList {
                        while (r.next()) add(OwnerPlanSummary(
                            r.getObject(1).toString(), r.getString(2), r.getLong(3), r.getString(4),
                            r.getInt(5), r.getString(6), r.getInt(7),
                            Json.decodeFromString(r.getString(8)), r.getBoolean(9), r.getBoolean(10)
                        ))
                    } }
                }
            }
            call.respond(rows)
        }

        post("/private/subscription/plans") {
            if (!ownerSessionValid(call)) return@post call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val req = runCatching { call.receive<OwnerPlanRequest>() }.getOrNull()
                ?: return@post call.familyFail("PLAN_INVALID")
            val unit = req.durationUnit.uppercase()
            if (req.name.isBlank() || req.name.length > 100 || req.amountPaise !in 1..100_000_000_00L ||
                req.currency.uppercase() != "INR" || !validPlanDuration(req.durationValue, unit) ||
                req.historyDays !in 0..365 || req.capabilities.size > 30 ||
                req.capabilities.any { it.length !in 1..64 }) return@post call.familyFail("PLAN_INVALID")
            val id = UUID.randomUUID()
            familyDb.connection.use { c ->
                c.prepareStatement("""INSERT INTO subscription_plans
                    (id,name,amount_paise,currency,duration_value,duration_unit,history_days,capabilities,is_public,active)
                    VALUES(?,?,?,'INR',?,?,?,?::jsonb,?,true)""").use { p ->
                    p.setObject(1,id); p.setString(2,req.name.trim()); p.setLong(3,req.amountPaise)
                    p.setInt(4,req.durationValue); p.setString(5,unit); p.setInt(6,req.historyDays)
                    p.setString(7,Json.encodeToString(req.capabilities.distinct()))
                    p.setBoolean(8,req.isPublic); p.executeUpdate()
                }
            }
            call.respond(HttpStatusCode.Created, mapOf("id" to id.toString(), "status" to "CREATED"))
        }

        put("/private/subscription/plans/{planId}") {
            if (!ownerSessionValid(call)) return@put call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val planId = call.parameters["planId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@put call.familyFail("PLAN_ID_INVALID")
            val req = runCatching { call.receive<OwnerPlanUpdateRequest>() }.getOrNull()
                ?: return@put call.familyFail("PLAN_INVALID")
            val unit = req.durationUnit.uppercase()
            if (req.name.isBlank() || req.name.length > 100 || req.amountPaise !in 1..100_000_000_00L ||
                req.currency.uppercase() != "INR" || !validPlanDuration(req.durationValue, unit) ||
                req.historyDays !in 0..365 || req.capabilities.size > 30 || req.capabilities.any { it.length !in 1..64 })
                return@put call.familyFail("PLAN_INVALID")
            val changed = familyDb.connection.use { c ->
                c.prepareStatement("""UPDATE subscription_plans SET name=?,amount_paise=?,currency='INR',
                    duration_value=?,duration_unit=?,history_days=?,capabilities=?::jsonb,is_public=?,active=?
                    WHERE id=? AND is_lifetime_plan=false""").use { p ->
                    p.setString(1,req.name.trim()); p.setLong(2,req.amountPaise)
                    p.setInt(3,req.durationValue); p.setString(4,unit); p.setInt(5,req.historyDays)
                    p.setString(6,Json.encodeToString(req.capabilities.distinct()))
                    p.setBoolean(7,req.isPublic); p.setBoolean(8,req.active); p.setObject(9,planId)
                    p.executeUpdate()
                }
            }
            if (changed != 1) return@put call.familyFail("PLAN_NOT_FOUND", HttpStatusCode.NotFound)
            call.respond(mapOf("id" to planId.toString(), "status" to "UPDATED", "active" to req.active))
        }
        post("/parent/lifetime-requests") {
            val parentId = call.deviceId("PARENT") ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val req = runCatching { call.receive<ParentLifetimeRequest>() }.getOrNull()
                ?: return@post call.familyFail("PAIRING_SESSION_REQUIRED")
            val sessionId = runCatching { UUID.fromString(req.pairingSessionId) }.getOrNull()
                ?: return@post call.familyFail("PAIRING_SESSION_INVALID")
            val kidsId = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT kids_device_id FROM pairing_sessions
                    WHERE id=? AND parent_device_id=? AND expires_at>now()""").use { p ->
                    p.setObject(1,sessionId); p.setObject(2,parentId)
                    p.executeQuery().use { r -> if (r.next()) r.getObject(1,UUID::class.java) else null }
                }
            } ?: return@post call.familyFail("PAIRING_SESSION_INVALID", HttpStatusCode.Forbidden)
            val existingLifetime = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT 1 FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                    WHERE b.parent_device_id=? AND b.kids_device_id=? AND b.revoked_at IS NULL
                      AND p.revoked_at IS NULL AND p.is_lifetime=true""").use { p ->
                    p.setObject(1,parentId); p.setObject(2,kidsId); p.executeQuery().use { it.next() }
                }
            }
            if (existingLifetime) return@post call.familyFail("LIFETIME_ALREADY_ACTIVE", HttpStatusCode.Conflict)
            val requestId = UUID.randomUUID()
            val status = familyDb.connection.use { c ->
                c.prepareStatement("""INSERT INTO lifetime_access_requests(id,parent_device_id,kids_device_id,pairing_session_id)
                    VALUES(?,?,?,?) ON CONFLICT DO NOTHING""").use { p ->
                    p.setObject(1,requestId); p.setObject(2,parentId); p.setObject(3,kidsId); p.setObject(4,sessionId)
                    p.executeUpdate()
                }
            }
            if (status == 0) return@post call.familyFail("LIFETIME_REQUEST_ALREADY_EXISTS", HttpStatusCode.Conflict)
            call.respond(HttpStatusCode.Created, mapOf("requestId" to requestId.toString(), "status" to "PENDING",
                "message" to "Contact Owner on WhatsApp. Lifetime access requires Owner approval and has no public price."))
        }

        get("/private/lifetime-requests") {
            if (!ownerSessionValid(call)) return@get call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val rows = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT id,parent_device_id,kids_device_id,status,requested_at
                    FROM lifetime_access_requests WHERE status='PENDING' ORDER BY requested_at""").use { p ->
                    p.executeQuery().use { r -> buildList {
                        while (r.next()) add(mapOf("requestId" to r.getObject(1).toString(),
                            "parentDeviceId" to r.getObject(2).toString(), "kidsDeviceId" to r.getObject(3).toString(),
                            "status" to r.getString(4), "requestedAt" to r.getObject(5).toString()))
                    } }
                }
            }
            call.respond(rows)
        }

        post("/private/lifetime-requests/{requestId}/approve") {
            if (!ownerSessionValid(call)) return@post call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val requestId = call.parameters["requestId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@post call.familyFail("REQUEST_ID_INVALID")
            val result = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val request = c.prepareStatement("""SELECT parent_device_id,kids_device_id FROM lifetime_access_requests
                        WHERE id=? AND status='PENDING' FOR UPDATE""").use { p ->
                        p.setObject(1,requestId); p.executeQuery().use { r ->
                            if (r.next()) r.getObject(1,UUID::class.java) to r.getObject(2,UUID::class.java) else null
                        }
                    } ?: run { c.rollback(); return@use null }
                    val fingerprint = c.prepareStatement("SELECT install_fingerprint FROM app_devices WHERE id=? AND role='KIDS'").use { p ->
                        p.setObject(1,request.second); p.executeQuery().use { r -> if (r.next()) r.getString(1) else null }
                    } ?: throw IllegalStateException("KIDS_DEVICE_NOT_FOUND")
                    val planId = c.prepareStatement("""INSERT INTO subscription_plans
                        (name,amount_paise,currency,duration_value,duration_unit,history_days,capabilities,is_public,is_lifetime_plan,active)
                        VALUES('LIFETIME ACCESS',1,'INR',1,'DAYS',365,'[]'::jsonb,false,true,false)
                        RETURNING id""").use { p -> p.executeQuery().use { r -> r.next(); r.getObject(1,UUID::class.java) } }
                    val permitId = UUID.randomUUID()
                    val code = "FS-LT-" + UUID.randomUUID().toString().replace("-","").take(20).uppercase()
                    c.prepareStatement("""INSERT INTO permits
                        (id,public_code,kids_device_id,parent_device_id,plan_id,payment_order_id,starts_at,expires_at,
                         is_lifetime,issued_by_owner,device_fingerprint_snapshot)
                        VALUES(?,?,?,?,?,NULL,now(),NULL,true,true,?)""").use { p ->
                        p.setObject(1,permitId); p.setString(2,code); p.setObject(3,request.second)
                        p.setObject(4,request.first); p.setObject(5,planId); p.setString(6,fingerprint); p.executeUpdate()
                    }
                    c.prepareStatement("""INSERT INTO device_bindings(kids_device_id,parent_device_id,permit_id)
                        VALUES(?,?,?) ON CONFLICT(kids_device_id,parent_device_id) DO UPDATE
                        SET permit_id=EXCLUDED.permit_id,bound_at=now(),revoked_at=NULL""").use { p ->
                        p.setObject(1,request.second); p.setObject(2,request.first); p.setObject(3,permitId); p.executeUpdate()
                    }
                    c.prepareStatement("""UPDATE lifetime_access_requests SET status='APPROVED',reviewed_at=now(),
                        reviewed_by='OWNER',permit_id=? WHERE id=?""").use { p ->
                        p.setObject(1,permitId); p.setObject(2,requestId); p.executeUpdate()
                    }
                    c.commit()
                    mapOf("status" to "APPROVED", "permitId" to permitId.toString(), "permitCode" to code,
                        "kidsDeviceId" to request.second.toString(), "expiresAt" to "NEVER")
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            } ?: return@post call.familyFail("LIFETIME_REQUEST_NOT_PENDING", HttpStatusCode.Conflict)
            call.respond(result)
        }

        post("/private/lifetime-requests/{requestId}/reject") {
            if (!ownerSessionValid(call)) return@post call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val requestId = call.parameters["requestId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@post call.familyFail("REQUEST_ID_INVALID")
            val changed = familyDb.connection.use { c ->
                c.prepareStatement("""UPDATE lifetime_access_requests SET status='REJECTED',reviewed_at=now(),
                    reviewed_by='OWNER' WHERE id=? AND status='PENDING'""").use { p -> p.setObject(1,requestId); p.executeUpdate() }
            }
            if (changed == 0) return@post call.familyFail("LIFETIME_REQUEST_NOT_PENDING", HttpStatusCode.Conflict)
            call.respond(mapOf("status" to "REJECTED"))
        }

        get("/parent/permit-renewals") {
            val parentId = call.deviceId("PARENT") ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val rows = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT old.public_code,new.public_code,s.name,o.amount_paise,o.currency,h.renewed_at
                    FROM permit_renewal_history h
                    JOIN permits old ON old.id=h.previous_permit_id
                    JOIN permits new ON new.id=h.replacement_permit_id
                    JOIN payment_orders o ON o.id=h.payment_order_id
                    JOIN subscription_plans s ON s.id=new.plan_id
                    WHERE o.parent_device_id=? ORDER BY h.renewed_at DESC""").use { p ->
                    p.setObject(1,parentId)
                    p.executeQuery().use { r -> buildList {
                        while (r.next()) add(PermitRenewalSummary(r.getString(1),r.getString(2),r.getString(3),
                            r.getLong(4),r.getString(5),r.getObject(6).toString()))
                    } }
                }
            }
            call.respond(rows)
        }

        get("/parent/permit-status") {
            val parentId = call.deviceId("PARENT") ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val kidsId = call.request.queryParameters["kidsDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@get call.familyFail("KIDS_DEVICE_ID_REQUIRED")
            val rows = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT p.id,p.public_code,s.name,p.starts_at,p.expires_at,p.is_lifetime,
                    p.revoked_at FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                    JOIN subscription_plans s ON s.id=p.plan_id
                    WHERE b.kids_device_id=? AND b.parent_device_id=? AND b.revoked_at IS NULL
                    ORDER BY p.starts_at DESC""").use { p ->
                    p.setObject(1,kidsId); p.setObject(2,parentId)
                    p.executeQuery().use { r -> buildList {
                        while (r.next()) {
                            val lifetime = r.getBoolean(6)
                            val expiry = r.getObject(5)?.toString()
                            val expired = !lifetime && expiry != null &&
                                OffsetDateTime.parse(expiry).isBefore(OffsetDateTime.now(ZoneOffset.UTC))
                            val revoked = r.getObject(7) != null
                            val remaining = if (lifetime || expiry == null) null else
                                (OffsetDateTime.parse(expiry).toEpochSecond() - OffsetDateTime.now(ZoneOffset.UTC).toEpochSecond()).coerceAtLeast(0)
                            add(PermitStatusResponse(r.getObject(1).toString(),r.getString(2),r.getString(3),
                                when { revoked -> "REVOKED"; expired -> "EXPIRED"; else -> "ACTIVE" },
                                r.getObject(4).toString(),expiry,remaining,lifetime,!lifetime && (expired || remaining == 0L),
                                if (lifetime) "NEVER" else expiry.orEmpty(),
                                if (lifetime) "NOT REQUIRED" else if (expired || remaining == 0L) "RENEWAL REQUIRED" else "AVAILABLE",
                                if (lifetime && !revoked) "VERIFIED" else when { revoked -> "REVOKED"; expired -> "EXPIRED"; else -> "ACTIVE" }))
                        }
                    } }
                }
            }
            call.respond(rows)
        }
    }
}
