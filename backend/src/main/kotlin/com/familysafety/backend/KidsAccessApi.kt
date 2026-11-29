package com.familysafety.backend

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@Serializable
data class KidsAccessChangeRequest(
    val durationCode: String,
    val action: String
)

@Serializable
data class KidsAccessGrantView(
    val capability: String,
    val durationCode: String,
    val state: String,
    val guardianRequired: Boolean,
    val guardianApproved: Boolean,
    val grantedAt: String?,
    val expiresAt: String?,
    val stoppedAt: String?,
    val version: Long
)

private val accessDurations = setOf(
    "1H", "2H", "6H", "12H", "1D", "2D", "7D",
    "1M", "2M", "3M", "6M", "1Y", "2Y", "LIFETIME"
)
private val accessCapabilities = setOf(
    "LOCATION", "APP_USAGE", "DEVICE_STATUS", "LOCATION_HISTORY"
)
private val guardianApprovalCapabilities = setOf("APP_USAGE", "LOCATION_HISTORY")

internal fun accessExpiry(code: String, now: Instant): Instant? {
    val utc = now.atZone(ZoneOffset.UTC)
    return when (code) {
        "1H" -> now.plusSeconds(3600)
        "2H" -> now.plusSeconds(7200)
        "6H" -> now.plusSeconds(21600)
        "12H" -> now.plusSeconds(43200)
        "1D" -> now.plusSeconds(86400)
        "2D" -> now.plusSeconds(172800)
        "7D" -> now.plusSeconds(604800)
        "1M" -> utc.plusMonths(1).toInstant()
        "2M" -> utc.plusMonths(2).toInstant()
        "3M" -> utc.plusMonths(3).toInstant()
        "6M" -> utc.plusMonths(6).toInstant()
        "1Y" -> utc.plusYears(1).toInstant()
        "2Y" -> utc.plusYears(2).toInstant()
        "LIFETIME" -> null
        else -> throw IllegalArgumentException("DURATION_INVALID")
    }
}

fun Route.kidsAccessRoutes() {
    route("/v1") {
        get("/kids/access-grants") {
            val kidsId = call.deviceId("KIDS")
                ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val grants = familyDb.connection.use { c ->
                c.prepareStatement("""
                    SELECT capability,duration_code,
                    CASE WHEN grant_state='ACTIVE' AND expires_at IS NOT NULL AND expires_at<=now() THEN 'EXPIRED' ELSE grant_state END,
                    guardian_required,guardian_approved_at,granted_at,expires_at,stopped_at,version
                    FROM kids_access_grants WHERE kids_device_id=? ORDER BY capability
                """.trimIndent()).use { p ->
                    p.setObject(1, kidsId)
                    p.executeQuery().use { r ->
                        buildList {
                            while (r.next()) add(
                                KidsAccessGrantView(
                                    r.getString(1), r.getString(2), r.getString(3),
                                    r.getBoolean(4), r.getObject(5) != null,
                                    r.getObject(6)?.toString(), r.getObject(7)?.toString(),
                                    r.getObject(8)?.toString(), r.getLong(9)
                                )
                            )
                        }
                    }
                }
            }
            call.respond(grants)
        }

        post("/kids/access-grants/{capability}") {
            val kidsId = call.deviceId("KIDS")
                ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentKidsDeviceAllowed(parentId, kidsId, "DEVICE_STATUS"))
                return@post call.familyFail("DEVICE_ACCESS_DISABLED", HttpStatusCode.Forbidden)
            val capability = call.parameters["capability"]?.uppercase()
                ?: return@post call.familyFail("CAPABILITY_REQUIRED")
            if (capability !in accessCapabilities) return@post call.familyFail("CAPABILITY_NOT_SUPPORTED")
            val req = runCatching { call.receive<KidsAccessChangeRequest>() }.getOrNull()
                ?: return@post call.familyFail("ACCESS_CHANGE_INVALID")
            if (req.durationCode !in accessDurations || req.action !in setOf("START", "STOP", "CHANGE_DURATION"))
                return@post call.familyFail("ACCESS_CHANGE_INVALID")
            val now = Instant.now()
            val guardianRequired = capability in guardianApprovalCapabilities
            val previouslyApproved = if (guardianRequired) familyDb.connection.use { c ->
                c.prepareStatement("""SELECT guardian_approved_at IS NOT NULL AND grant_state='ACTIVE'
                    AND (expires_at IS NULL OR expires_at>now())
                    FROM kids_access_grants WHERE kids_device_id=? AND capability=?""").use { p ->
                    p.setObject(1,kidsId); p.setString(2,capability)
                    p.executeQuery().use { r -> r.next() && r.getBoolean(1) }
                }
            } else true
            val expiry = runCatching { accessExpiry(req.durationCode, now) }.getOrElse {
                return@post call.familyFail("DURATION_INVALID")
            }
            val state = when (req.action) {
                "STOP" -> "STOPPED"
                "START" -> if (guardianRequired && !previouslyApproved) "PENDING_GUARDIAN" else "ACTIVE"
                else -> "STOPPED" // CHANGE_DURATION preserves an existing state in the upsert below.
            }
            val saved = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    c.prepareStatement("""
                        INSERT INTO kids_access_grants(kids_device_id,capability,duration_code,grant_state,guardian_required,
                          guardian_approved_at,granted_at,expires_at,stopped_at,updated_at,version)
                        VALUES(?,?,?,?,?,NULL,?,?,?,now(),1)
                        ON CONFLICT(kids_device_id,capability) DO UPDATE SET
                          duration_code=EXCLUDED.duration_code,
                          grant_state=CASE
                            WHEN ?='CHANGE_DURATION' THEN
                              CASE WHEN kids_access_grants.grant_state='ACTIVE'
                                AND EXCLUDED.expires_at IS NOT NULL AND EXCLUDED.expires_at<=now() THEN 'EXPIRED'
                                ELSE kids_access_grants.grant_state END
                            WHEN EXCLUDED.grant_state='ACTIVE' AND kids_access_grants.guardian_required
                              AND kids_access_grants.guardian_approved_at IS NULL THEN 'PENDING_GUARDIAN'
                            ELSE EXCLUDED.grant_state END,
                          granted_at=CASE WHEN EXCLUDED.grant_state='ACTIVE' THEN now() ELSE kids_access_grants.granted_at END,
                          expires_at=EXCLUDED.expires_at,
                          guardian_approved_at=CASE WHEN ?='STOP' THEN NULL ELSE kids_access_grants.guardian_approved_at END,
                          stopped_at=CASE WHEN ?='STOP' THEN now()
                            WHEN ?='CHANGE_DURATION' THEN kids_access_grants.stopped_at ELSE NULL END,
                          updated_at=now(),version=kids_access_grants.version+1
                    """.trimIndent()).use { p ->
                        p.setObject(1,kidsId); p.setString(2,capability); p.setString(3,req.durationCode)
                        p.setString(4,state); p.setBoolean(5,guardianRequired)
                        p.setObject(6,if (state == "ACTIVE") java.time.OffsetDateTime.ofInstant(now,ZoneOffset.UTC) else null)
                        p.setObject(7,expiry?.let { java.time.OffsetDateTime.ofInstant(it,ZoneOffset.UTC) })
                        p.setObject(8,if (state == "STOPPED" && req.action == "STOP") java.time.OffsetDateTime.ofInstant(now,ZoneOffset.UTC) else null)
                        p.setString(9,req.action); p.setString(10,req.action); p.setString(11,req.action)
                        p.setString(12,req.action)
                        p.executeUpdate()
                    }
                    val actual = c.prepareStatement("SELECT grant_state,expires_at,version FROM kids_access_grants WHERE kids_device_id=? AND capability=?").use { p ->
                        p.setObject(1,kidsId); p.setString(2,capability)
                        p.executeQuery().use { r -> check(r.next()); Triple(r.getString(1),r.getObject(2)?.toString(),r.getLong(3)) }
                    }
                    c.prepareStatement("""INSERT INTO kids_access_grant_audit
                        (kids_device_id,capability,actor_device_id,actor_role,action,duration_code,resulting_state)
                        VALUES(?,?,?,'KIDS',?,?,?)""").use { p ->
                        p.setObject(1,kidsId); p.setString(2,capability); p.setObject(3,kidsId)
                        p.setString(4,req.action); p.setString(5,req.durationCode); p.setString(6,actual.first); p.executeUpdate()
                    }
                    c.commit()
                    actual
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            }
            call.respond(mapOf("status" to saved.first, "capability" to capability, "durationCode" to req.durationCode,
                "expiresAt" to saved.second, "version" to saved.third, "pairingChanged" to false))
        }

        get("/parent/access-grants") {
            val parentId = call.deviceId("PARENT")
                ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "DEVICE_MANAGEMENT"))
                return@get call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val kidsId = call.request.queryParameters["kidsDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@get call.familyFail("KIDS_DEVICE_ID_REQUIRED")
            val allowed = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT 1 FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                    WHERE b.kids_device_id=? AND b.parent_device_id=? AND b.revoked_at IS NULL
                    AND p.revoked_at IS NULL AND (p.is_lifetime OR p.expires_at>now())""").use { p ->
                    p.setObject(1,kidsId); p.setObject(2,parentId); p.executeQuery().use { it.next() }
                }
            }
            if (!allowed || !parentKidsDeviceAllowed(parentId, kidsId, "DEVICE_STATUS"))
                return@get call.familyFail("DEVICE_NOT_LINKED_OR_DISABLED", HttpStatusCode.Forbidden)
            val grants = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT capability,duration_code,
                    CASE WHEN grant_state='ACTIVE' AND expires_at IS NOT NULL AND expires_at<=now() THEN 'EXPIRED' ELSE grant_state END,
                    guardian_required,guardian_approved_at,granted_at,expires_at,stopped_at,version
                    FROM kids_access_grants WHERE kids_device_id=? ORDER BY capability""").use { p ->
                    p.setObject(1,kidsId)
                    p.executeQuery().use { r -> buildList {
                        while(r.next()) add(KidsAccessGrantView(
                            r.getString(1),r.getString(2),r.getString(3),r.getBoolean(4),r.getObject(5)!=null,
                            r.getObject(6)?.toString(),r.getObject(7)?.toString(),r.getObject(8)?.toString(),r.getLong(9)
                        ))
                    } }
                }
            }
            call.respond(grants)
        }

        post("/parent/access-grants/{kidsDeviceId}/{capability}/approve") {
            val parentId = call.deviceId("PARENT")
                ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "DEVICE_MANAGEMENT"))
                return@post call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val kidsId = call.parameters["kidsDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@post call.familyFail("KIDS_DEVICE_ID_INVALID")
            val capability = call.parameters["capability"]?.uppercase()
                ?: return@post call.familyFail("CAPABILITY_REQUIRED")
            if (capability !in guardianApprovalCapabilities) return@post call.familyFail("GUARDIAN_APPROVAL_NOT_REQUIRED")
            val updated = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val count = c.prepareStatement("""
                        UPDATE kids_access_grants g SET guardian_approved_at=now(),grant_state='ACTIVE',
                          granted_at=COALESCE(g.granted_at,now()),updated_at=now(),version=g.version+1
                        FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                        WHERE g.kids_device_id=? AND g.capability=? AND g.grant_state='PENDING_GUARDIAN'
                          AND (g.expires_at IS NULL OR g.expires_at>now())
                          AND b.kids_device_id=g.kids_device_id AND b.parent_device_id=?
                          AND b.revoked_at IS NULL AND p.revoked_at IS NULL AND (p.is_lifetime OR p.expires_at>now())
                    """.trimIndent()).use { p ->
                        p.setObject(1,kidsId); p.setString(2,capability); p.setObject(3,parentId); p.executeUpdate()
                    }
                    if (count > 0) {
                        val duration = c.prepareStatement("SELECT duration_code,grant_state FROM kids_access_grants WHERE kids_device_id=? AND capability=?").use { p ->
                            p.setObject(1,kidsId); p.setString(2,capability)
                            p.executeQuery().use { r -> check(r.next()); r.getString(1) to r.getString(2) }
                        }
                        c.prepareStatement("""INSERT INTO kids_access_grant_audit
                            (kids_device_id,capability,actor_device_id,actor_role,action,duration_code,resulting_state)
                            VALUES(?,?,?,'PARENT','APPROVE',?,?)""").use { p ->
                            p.setObject(1,kidsId); p.setString(2,capability); p.setObject(3,parentId)
                            p.setString(4,duration.first); p.setString(5,duration.second); p.executeUpdate()
                        }
                    }
                    c.commit()
                    count
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            }
            if (updated == 0) return@post call.familyFail("APPROVAL_NOT_AVAILABLE", HttpStatusCode.Conflict)
            call.respond(mapOf("status" to "APPROVED", "capability" to capability))
        }
    }
}
