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
import java.security.MessageDigest

@Serializable data class OwnerPlanRequest(
    val name: String,
    val amountPaise: Long,
    val currency: String = "INR",
    val durationValue: Int,
    val durationUnit: String,
    val historyDays: Int = 7,
    val capabilities: List<String> = emptyList(),
    val isPublic: Boolean = true,
    val active: Boolean = true
)
@Serializable data class OwnerPlanUpdateRequest(val name: String, val amountPaise: Long, val durationValue: Int, val durationUnit: String, val active: Boolean = true)
@Serializable data class OwnerFreeAccessRequest(val parentDeviceId: String, val otp: String, val planId: String)
@Serializable data class OwnerFreeAccessDurationRequest(val durationValue: Int, val durationUnit: String)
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
                    VALUES(?,?,?,'INR',?,?,?,?::jsonb,?,?)""").use { p ->
                    p.setObject(1,id); p.setString(2,req.name.trim()); p.setLong(3,req.amountPaise)
                    p.setInt(4,req.durationValue); p.setString(5,unit); p.setInt(6,req.historyDays)
                    p.setString(7,Json.encodeToString(req.capabilities.distinct()))
                    p.setBoolean(8,req.isPublic); p.setBoolean(9,req.active); p.executeUpdate()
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
                !validPlanDuration(req.durationValue, unit))
                return@put call.familyFail("PLAN_INVALID")
            val changed = familyDb.connection.use { c ->
                c.prepareStatement("""UPDATE subscription_plans SET name=?,amount_paise=?,
                    duration_value=?,duration_unit=?,active=?
                    WHERE id=? AND is_lifetime_plan=false""").use { p ->
                    p.setString(1,req.name.trim()); p.setLong(2,req.amountPaise)
                    p.setInt(3,req.durationValue); p.setString(4,unit)
                    p.setBoolean(5,req.active); p.setObject(6,planId)
                    p.executeUpdate()
                }
            }
            if (changed != 1) return@put call.familyFail("PLAN_NOT_FOUND", HttpStatusCode.NotFound)
            call.respond(mapOf("id" to planId.toString(), "status" to "UPDATED", "active" to req.active))
        }
        post("/parent/lifetime-requests") {
            return@post call.familyFail("PAID_PLAN_REQUIRED", HttpStatusCode.Forbidden)
            val parentId = call.deviceId("PARENT") ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "PAIRING") || !parentFeatureAllowed(parentId, "PLANS_PAYMENTS"))
                return@post call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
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
            return@post call.familyFail("LIFETIME_PARENT_PERMITS_DISABLED", HttpStatusCode.Forbidden)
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

        get("/private/free-access-grants") {
            if (!ownerSessionValid(call)) return@get call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val rows = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT p.id,p.parent_device_id,p.kids_device_id,s.duration_value,s.duration_unit,
                    p.starts_at,p.expires_at,p.revoked_at,
                    EXISTS(SELECT 1 FROM device_bindings b WHERE b.permit_id=p.id AND b.revoked_at IS NULL)
                    FROM permits p JOIN subscription_plans s ON s.id=p.plan_id
                    WHERE p.issued_by_owner=true AND p.is_lifetime=false ORDER BY p.created_at DESC LIMIT 200""").use { p ->
                    p.executeQuery().use { r -> buildList {
                        while (r.next()) {
                            val expiry = r.getObject(7, java.time.OffsetDateTime::class.java)
                            val revoked = r.getObject(8) != null
                            val linked = r.getBoolean(9)
                            add(mapOf("permitId" to r.getObject(1).toString(),"parentDeviceId" to r.getObject(2).toString(),
                                "kidsDeviceId" to r.getObject(3).toString(),"durationValue" to r.getInt(4),
                                "durationUnit" to r.getString(5),"startsAt" to r.getObject(6).toString(),
                                "expiresAt" to expiry?.toString(),"revoked" to revoked,
                                "active" to (!revoked && linked && expiry != null && expiry.isAfter(OffsetDateTime.now(ZoneOffset.UTC)))))
                        }
                    } }
                }
            }
            call.respond(rows)
        }

        post("/private/free-access-grants") {
            if (!ownerSessionValid(call)) return@post call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val req = runCatching { call.receive<OwnerFreeAccessRequest>() }.getOrNull()
                ?: return@post call.familyFail("FREE_ACCESS_REQUEST_INVALID")
            val parentId = runCatching { UUID.fromString(req.parentDeviceId) }.getOrNull()
                ?: return@post call.familyFail("PARENT_DEVICE_ID_INVALID")
            val planId = runCatching { UUID.fromString(req.planId) }.getOrNull()
                ?: return@post call.familyFail("PLAN_ID_INVALID")
            if (!req.otp.matches(Regex("[0-9]{6}"))) return@post call.familyFail("OTP_INVALID_OR_EXPIRED", HttpStatusCode.Forbidden)
            val attempts = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT count(*) FROM owner_free_otp_attempts
                    WHERE parent_device_id=? AND attempted_at>now()-interval '15 minutes'""").use { p ->
                    p.setObject(1, parentId)
                    p.executeQuery().use { r -> r.next(); r.getInt(1) }
                }
            }
            if (attempts >= 8) return@post call.familyFail("OTP_RATE_LIMITED", HttpStatusCode.TooManyRequests)
            familyDb.connection.use { c ->
                c.prepareStatement("INSERT INTO owner_free_otp_attempts(parent_device_id) VALUES(?)").use { p ->
                    p.setObject(1, parentId); p.executeUpdate()
                }
            }
            val pepper = System.getenv("TOKEN_PEPPER").orEmpty()
            if (pepper.isBlank()) return@post call.familyFail("SERVER_SECURITY_CONFIGURATION_MISSING", HttpStatusCode.ServiceUnavailable)
            val otpHash = MessageDigest.getInstance("SHA-256")
                .digest((req.otp + pepper).toByteArray()).joinToString("") { "%02x".format(it) }
            val result = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val otpRow = c.prepareStatement("""SELECT id,kids_device_id FROM pairing_otps
                        WHERE otp_hash=? AND consumed_at IS NULL AND (expires_at IS NULL OR expires_at>now())
                        ORDER BY created_at DESC LIMIT 1 FOR UPDATE""").use { p ->
                        p.setString(1, otpHash)
                        p.executeQuery().use { r ->
                            if (r.next()) r.getObject(1, UUID::class.java) to r.getObject(2, UUID::class.java) else null
                        }
                    } ?: run { c.rollback(); return@use null }
                    val kidsId = otpRow.second
                    val fingerprint = c.prepareStatement("""SELECT k.install_fingerprint
                        FROM app_devices p JOIN app_devices k ON k.id=? AND k.role='KIDS'
                        LEFT JOIN parent_access_controls a ON a.parent_device_id=p.id
                        WHERE p.id=? AND p.role='PARENT' AND COALESCE(a.account_status,'ACTIVE')='ACTIVE'""").use { p ->
                        p.setObject(1, kidsId); p.setObject(2, parentId)
                        p.executeQuery().use { r -> if (r.next()) r.getString(1) else null }
                    } ?: run { c.rollback(); return@use null }
                    val plan = c.prepareStatement("""SELECT name,duration_value,duration_unit
                        FROM subscription_plans WHERE id=? AND active=true AND is_lifetime_plan=false""").use { p ->
                        p.setObject(1, planId)
                        p.executeQuery().use { r ->
                            if (r.next()) Triple(r.getString(1), r.getInt(2), r.getString(3).uppercase()) else null
                        }
                    } ?: run { c.rollback(); return@use null }
                    if (!validPlanDuration(plan.second, plan.third)) { c.rollback(); return@use null }
                    val now = OffsetDateTime.now(ZoneOffset.UTC)
                    val expiry = when (plan.third) {
                        "MINUTES" -> now.plusMinutes(plan.second.toLong())
                        "HOURS" -> now.plusHours(plan.second.toLong())
                        "DAYS" -> now.plusDays(plan.second.toLong())
                        "MONTHS" -> now.plusMonths(plan.second.toLong())
                        "YEARS" -> now.plusYears(plan.second.toLong())
                        else -> { c.rollback(); return@use null }
                    }
                    c.prepareStatement("""UPDATE permits SET revoked_at=now()
                        WHERE parent_device_id=? AND kids_device_id=? AND revoked_at IS NULL""").use { p ->
                        p.setObject(1, parentId); p.setObject(2, kidsId); p.executeUpdate()
                    }
                    c.prepareStatement("""UPDATE device_bindings SET revoked_at=now()
                        WHERE parent_device_id=? AND kids_device_id=? AND revoked_at IS NULL""").use { p ->
                        p.setObject(1, parentId); p.setObject(2, kidsId); p.executeUpdate()
                    }
                    val permitId = UUID.randomUUID()
                    val code = "FS-FR-" + UUID.randomUUID().toString().replace("-", "").take(20).uppercase()
                    c.prepareStatement("""INSERT INTO permits
                        (id,public_code,kids_device_id,parent_device_id,plan_id,payment_order_id,starts_at,expires_at,
                         is_lifetime,issued_by_owner,device_fingerprint_snapshot)
                        VALUES(?,?,?,?,?,NULL,?,?,false,true,?)""").use { p ->
                        p.setObject(1, permitId); p.setString(2, code); p.setObject(3, kidsId); p.setObject(4, parentId)
                        p.setObject(5, planId); p.setObject(6, now); p.setObject(7, expiry); p.setString(8, fingerprint); p.executeUpdate()
                    }
                    c.prepareStatement("""INSERT INTO device_bindings(kids_device_id,parent_device_id,permit_id)
                        VALUES(?,?,?) ON CONFLICT(kids_device_id,parent_device_id) DO UPDATE
                        SET permit_id=EXCLUDED.permit_id,bound_at=now(),revoked_at=NULL""").use { p ->
                        p.setObject(1, kidsId); p.setObject(2, parentId); p.setObject(3, permitId); p.executeUpdate()
                    }
                    c.prepareStatement("UPDATE pairing_otps SET consumed_at=now() WHERE id=? AND consumed_at IS NULL").use { p ->
                        p.setObject(1, otpRow.first)
                        if (p.executeUpdate() != 1) throw IllegalStateException("OTP_ALREADY_USED")
                    }
                    c.prepareStatement("""INSERT INTO owner_access_audit(action,target_type,parent_device_id,kids_device_id,details)
                        VALUES('FREE_ACCESS_GRANTED','PERMIT',?,?,?::jsonb)""").use { p ->
                        p.setObject(1, parentId); p.setObject(2, kidsId)
                        p.setString(3, Json.encodeToString(mapOf("permitId" to permitId.toString(),
                            "permitCode" to code, "planId" to planId.toString(), "planName" to plan.first,
                            "durationValue" to plan.second, "durationUnit" to plan.third,
                            "expiresAt" to expiry.toString(), "otpVerified" to true)))
                        p.executeUpdate()
                    }
                    c.commit()
                    mapOf("status" to "APPROVED", "permitId" to permitId.toString(), "permitCode" to code,
                        "parentDeviceId" to parentId.toString(), "kidsDeviceId" to kidsId.toString(),
                        "planName" to plan.first, "startsAt" to now.toString(), "expiresAt" to expiry.toString())
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            } ?: return@post call.familyFail("OTP_INVALID_OR_EXPIRED_OR_PLAN_UNAVAILABLE", HttpStatusCode.Forbidden)
            call.respond(HttpStatusCode.Created, result)
        }

        post("/private/free-access-grants/{permitId}/revoke") {
            if (!ownerSessionValid(call)) return@post call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val permitId = call.parameters["permitId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@post call.familyFail("PERMIT_ID_INVALID")
            val changed = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val count = c.prepareStatement("""UPDATE permits SET revoked_at=now()
                        WHERE id=? AND issued_by_owner=true AND is_lifetime=false AND revoked_at IS NULL""").use { p ->
                        p.setObject(1,permitId); p.executeUpdate()
                    }
                    if (count > 0) {
                        c.prepareStatement("UPDATE device_bindings SET revoked_at=now() WHERE permit_id=? AND revoked_at IS NULL").use { p ->
                            p.setObject(1,permitId); p.executeUpdate()
                        }
                        c.prepareStatement("""INSERT INTO owner_access_audit(action,target_type,parent_device_id,kids_device_id,details)
                            SELECT 'FREE_ACCESS_REVOKED','PERMIT',parent_device_id,kids_device_id,
                                jsonb_build_object('permitId',id) FROM permits WHERE id=?""").use { p ->
                            p.setObject(1,permitId); p.executeUpdate()
                        }
                    }
                    c.commit(); count
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            }
            if (changed == 0) return@post call.familyFail("FREE_ACCESS_NOT_ACTIVE", HttpStatusCode.Conflict)
            call.respond(mapOf("status" to "REVOKED","permitId" to permitId.toString()))
        }

        post("/private/free-access-grants/{permitId}/activate") {
            if (!ownerSessionValid(call)) return@post call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val permitId = call.parameters["permitId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@post call.familyFail("PERMIT_ID_INVALID")
            val changed = familyDb.connection.use { db ->
                db.autoCommit = false
                try {
                    val active = db.prepareStatement("""UPDATE permits SET revoked_at=NULL
                        WHERE id=? AND issued_by_owner=true AND is_lifetime=false AND expires_at>now()
                          AND EXISTS(SELECT 1 FROM device_bindings b WHERE b.permit_id=permits.id)""").use { p ->
                        p.setObject(1,permitId); p.executeUpdate()
                    }
                    if (active > 0) {
                        db.prepareStatement("""UPDATE device_bindings SET revoked_at=NULL
                            WHERE permit_id=?""").use { p -> p.setObject(1,permitId); p.executeUpdate() }
                        db.prepareStatement("""INSERT INTO owner_access_audit(action,target_type,parent_device_id,kids_device_id,details)
                            SELECT 'FREE_ACCESS_ACTIVATED','PERMIT',parent_device_id,kids_device_id,
                                jsonb_build_object('permitId',id) FROM permits WHERE id=?""").use { p ->
                            p.setObject(1,permitId); p.executeUpdate()
                        }
                    }
                    db.commit(); active
                } catch(e: Exception) { db.rollback(); throw e } finally { db.autoCommit = true }
            }
            if (changed == 0) return@post call.familyFail("FREE_ACCESS_NOT_REACTIVATABLE", HttpStatusCode.Conflict)
            call.respond(mapOf("status" to "ACTIVE","permitId" to permitId.toString()))
        }

        post("/private/free-access-grants/{permitId}/extend") {
            if (!ownerSessionValid(call)) return@post call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val permitId = call.parameters["permitId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@post call.familyFail("PERMIT_ID_INVALID")
            val req = runCatching { call.receive<OwnerFreeAccessDurationRequest>() }.getOrNull()
                ?: return@post call.familyFail("DURATION_INVALID")
            val unit = req.durationUnit.uppercase()
            if (!validPlanDuration(req.durationValue,unit)) return@post call.familyFail("DURATION_INVALID")
            val result = familyDb.connection.use { db ->
                db.autoCommit = false
                try {
                    val row = db.prepareStatement("""SELECT p.parent_device_id,p.kids_device_id,p.plan_id,p.expires_at
                        FROM permits p WHERE p.id=? AND p.issued_by_owner=true AND p.is_lifetime=false
                          AND EXISTS(SELECT 1 FROM device_bindings b WHERE b.permit_id=p.id) FOR UPDATE""").use { p ->
                        p.setObject(1,permitId)
                        p.executeQuery().use { r ->
                            if (r.next()) arrayOf(r.getObject(1,UUID::class.java),r.getObject(2,UUID::class.java),
                                r.getObject(3,UUID::class.java),r.getObject(4,OffsetDateTime::class.java)) else null
                        }
                    } ?: run { db.rollback(); return@use null }
                    val now = OffsetDateTime.now(ZoneOffset.UTC)
                    val base = (row[3] as OffsetDateTime?)?.takeIf { it.isAfter(now) } ?: now
                    val expiry = when(unit) {
                        "MINUTES" -> base.plusMinutes(req.durationValue.toLong())
                        "HOURS" -> base.plusHours(req.durationValue.toLong())
                        "DAYS" -> base.plusDays(req.durationValue.toLong())
                        "MONTHS" -> base.plusMonths(req.durationValue.toLong())
                        "YEARS" -> base.plusYears(req.durationValue.toLong())
                        else -> throw IllegalArgumentException("DURATION_INVALID")
                    }
                    db.prepareStatement("UPDATE permits SET expires_at=?,revoked_at=NULL WHERE id=?").use { p ->
                        p.setObject(1,expiry); p.setObject(2,permitId); p.executeUpdate()
                    }
                    db.prepareStatement("UPDATE subscription_plans SET duration_value=?,duration_unit=? WHERE id=?").use { p ->
                        p.setInt(1,req.durationValue); p.setString(2,unit); p.setObject(3,row[2]); p.executeUpdate()
                    }
                    db.prepareStatement("UPDATE device_bindings SET revoked_at=NULL WHERE permit_id=?").use { p ->
                        p.setObject(1,permitId); p.executeUpdate()
                    }
                    db.prepareStatement("""INSERT INTO owner_access_audit(action,target_type,parent_device_id,kids_device_id,details)
                        VALUES('FREE_ACCESS_EXTENDED','PERMIT',?,?,?::jsonb)""").use { p ->
                        p.setObject(1,row[0]); p.setObject(2,row[1])
                        p.setString(3,Json.encodeToString(mapOf("permitId" to permitId.toString(),
                            "durationValue" to req.durationValue,"durationUnit" to unit,"expiresAt" to expiry.toString())))
                        p.executeUpdate()
                    }
                    db.commit()
                    mapOf("status" to "EXTENDED","permitId" to permitId.toString(),"expiresAt" to expiry.toString())
                } catch(e: Exception) { db.rollback(); throw e } finally { db.autoCommit = true }
            } ?: return@post call.familyFail("FREE_ACCESS_NOT_FOUND",HttpStatusCode.NotFound)
            call.respond(result)
        }

        get("/parent/permit-renewals") {
            val parentId = call.deviceId("PARENT") ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "PLANS_PAYMENTS")) return@get call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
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
            if (!parentFeatureAllowed(parentId, "PLANS_PAYMENTS")) return@get call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val kidsId = call.request.queryParameters["kidsDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@get call.familyFail("KIDS_DEVICE_ID_REQUIRED")
            if (!parentKidsDeviceAllowed(parentId, kidsId))
                return@get call.familyFail("DEVICE_ACCESS_DISABLED", HttpStatusCode.Forbidden)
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
