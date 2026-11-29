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
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Serializable
data class KidsSafetyEventRequest(
    val eventType: String,
    val message: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null
)

@Serializable
data class KidsSafetyEventView(
    val id: String,
    val kidsDeviceId: String,
    val eventType: String,
    val message: String,
    val latitude: Double?,
    val longitude: Double?,
    val state: String,
    val createdAt: String,
    val acknowledgedAt: String?
)

fun Route.kidsSafetyEventRoutes() {
    route("/v1") {
        post("/kids/safety-events") {
            val kidsId = call.deviceId("KIDS")
                ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val req = runCatching { call.receive<KidsSafetyEventRequest>() }.getOrNull()
                ?: return@post call.familyFail("SAFETY_EVENT_INVALID")
            if (req.eventType !in setOf("SOS", "CHECK_IN") || req.message.length > 240)
                return@post call.familyFail("SAFETY_EVENT_INVALID")
            val latitude = req.latitude
            val longitude = req.longitude
            if ((latitude == null) != (longitude == null))
                return@post call.familyFail("SAFETY_LOCATION_INVALID")
            if (latitude != null && longitude != null &&
                (latitude !in -90.0..90.0 || longitude !in -180.0..180.0))
                return@post call.familyFail("SAFETY_LOCATION_INVALID")

            val binding = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT b.parent_device_id FROM device_bindings b
                    JOIN permits p ON p.id=b.permit_id
                    LEFT JOIN parent_access_controls a ON a.parent_device_id=b.parent_device_id
                    LEFT JOIN parent_kids_device_controls x ON x.parent_device_id=b.parent_device_id AND x.kids_device_id=b.kids_device_id
                    WHERE b.kids_device_id=? AND b.revoked_at IS NULL
                      AND p.revoked_at IS NULL AND (p.is_lifetime OR p.expires_at>now())
                      AND (COALESCE(a.account_status,'ACTIVE')='ACTIVE' OR
                           (a.account_status='SUSPENDED' AND a.suspended_until IS NOT NULL AND a.suspended_until<=now()))
                      AND COALESCE(jsonb_exists(a.enabled_features,'SAFETY_ALERTS'),true)
                      AND COALESCE(x.device_status='ACTIVE' AND jsonb_exists(x.enabled_features,'SAFETY_ALERTS'),true)
                    ORDER BY b.bound_at DESC LIMIT 1""").use { p ->
                    p.setObject(1, kidsId)
                    p.executeQuery().use { r -> if (r.next()) r.getObject(1, UUID::class.java) else null }
                }
            } ?: return@post call.familyFail("NO_ACTIVE_PARENT_WITH_SAFETY_ACCESS", HttpStatusCode.Forbidden)

            if (latitude != null && longitude != null) {
                val locationAllowed = familyDb.connection.use { c ->
                    c.prepareStatement("""SELECT 1 FROM kids_access_grants
                        WHERE kids_device_id=? AND capability='LOCATION' AND grant_state='ACTIVE'
                          AND (expires_at IS NULL OR expires_at>now())
                          AND (guardian_required=false OR guardian_approved_at IS NOT NULL)""").use { p ->
                        p.setObject(1, kidsId); p.executeQuery().use { it.next() }
                    }
                }
                if (!locationAllowed) return@post call.familyFail("LOCATION_SHARING_STOPPED_OR_EXPIRED", HttpStatusCode.Forbidden)
                if (!kidsPermissionIsFreshAndGranted(kidsId, "LOCATION_FOREGROUND"))
                    return@post call.familyFail("ANDROID_LOCATION_PERMISSION_NOT_CONFIRMED", HttpStatusCode.Forbidden)
            }

            val recentEvents = familyDb.connection.use { c ->
                c.prepareStatement("SELECT count(*) FROM kids_safety_events WHERE kids_device_id=? AND created_at>now()-interval '1 minute'").use { p ->
                    p.setObject(1, kidsId)
                    p.executeQuery().use { r -> r.next(); r.getInt(1) }
                }
            }
            if (recentEvents >= 10) return@post call.familyFail("SAFETY_EVENT_RATE_LIMIT", HttpStatusCode.TooManyRequests)

            val id = UUID.randomUUID()
            val createdAt = Instant.now()
            familyDb.connection.use { c ->
                c.prepareStatement("""INSERT INTO kids_safety_events
                    (id,kids_device_id,parent_device_id,event_type,message,latitude,longitude,created_at)
                    VALUES(?,?,?,?,?,?,?,?)""").use { p ->
                    p.setObject(1, id); p.setObject(2, kidsId); p.setObject(3, binding)
                    p.setString(4, req.eventType); p.setString(5, req.message)
                    p.setObject(6, latitude); p.setObject(7, longitude)
                    p.setObject(8, OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC)); p.executeUpdate()
                }
            }
            call.respond(HttpStatusCode.Accepted, KidsSafetyEventView(
                id.toString(), kidsId.toString(), req.eventType, req.message, req.latitude, req.longitude,
                "OPEN", createdAt.toString(), null
            ))
        }

        get("/kids/safety-events") {
            val kidsId = call.deviceId("KIDS")
                ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val events = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT id,event_type,message,latitude,longitude,event_state,created_at,acknowledged_at
                    FROM kids_safety_events WHERE kids_device_id=?
                    ORDER BY created_at DESC LIMIT 20""").use { p ->
                    p.setObject(1, kidsId)
                    p.executeQuery().use { r -> buildList {
                        while (r.next()) add(KidsSafetyEventView(
                            r.getObject(1).toString(), kidsId.toString(), r.getString(2), r.getString(3),
                            r.getObject(4)?.toString()?.toDoubleOrNull(), r.getObject(5)?.toString()?.toDoubleOrNull(),
                            r.getString(6), r.getObject(7).toString(), r.getObject(8)?.toString()
                        ))
                    } }
                }
            }
            call.respond(events)
        }

        get("/parent/safety-events") {
            val parentId = call.deviceId("PARENT")
                ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val kidsId = call.request.queryParameters["kidsDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@get call.familyFail("KIDS_DEVICE_ID_REQUIRED")
            if (!parentFeatureAllowed(parentId, "SAFETY_ALERTS") ||
                !parentKidsDeviceAllowed(parentId, kidsId, "SAFETY_ALERTS"))
                return@get call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val allowed = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT 1 FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                    WHERE b.kids_device_id=? AND b.parent_device_id=? AND b.revoked_at IS NULL
                      AND p.revoked_at IS NULL AND (p.is_lifetime OR p.expires_at>now())""").use { p ->
                    p.setObject(1, kidsId); p.setObject(2, parentId); p.executeQuery().use { it.next() }
                }
            }
            if (!allowed) return@get call.familyFail("DEVICE_NOT_LINKED", HttpStatusCode.Forbidden)
            val events = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT id,event_type,message,latitude,longitude,event_state,created_at,acknowledged_at
                    FROM kids_safety_events WHERE kids_device_id=? AND parent_device_id=?
                    ORDER BY created_at DESC LIMIT 100""").use { p ->
                    p.setObject(1, kidsId); p.setObject(2, parentId)
                    p.executeQuery().use { r -> buildList {
                        while (r.next()) add(KidsSafetyEventView(
                            r.getObject(1).toString(), kidsId.toString(), r.getString(2), r.getString(3),
                            r.getObject(4)?.toString()?.toDoubleOrNull(), r.getObject(5)?.toString()?.toDoubleOrNull(),
                            r.getString(6), r.getObject(7).toString(), r.getObject(8)?.toString()
                        ))
                    } }
                }
            }
            call.respond(events)
        }

        post("/parent/safety-events/{eventId}/acknowledge") {
            val parentId = call.deviceId("PARENT")
                ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "SAFETY_ALERTS"))
                return@post call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val eventId = call.parameters["eventId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@post call.familyFail("SAFETY_EVENT_ID_INVALID")
            val updated = familyDb.connection.use { c ->
                c.prepareStatement("""UPDATE kids_safety_events e SET event_state='ACKNOWLEDGED',
                    acknowledged_at=now(),acknowledged_by=?
                    FROM device_bindings b
                    WHERE e.id=? AND e.parent_device_id=? AND e.event_state='OPEN'
                      AND b.kids_device_id=e.kids_device_id AND b.parent_device_id=?
                      AND b.revoked_at IS NULL
                      AND COALESCE((SELECT x.device_status='ACTIVE' AND jsonb_exists(x.enabled_features,'SAFETY_ALERTS')
                          FROM parent_kids_device_controls x
                          WHERE x.parent_device_id=e.parent_device_id AND x.kids_device_id=e.kids_device_id),true)""").use { p ->
                    p.setObject(1, parentId); p.setObject(2, eventId); p.setObject(3, parentId)
                    p.setObject(4, parentId); p.executeUpdate()
                }
            }
            if (updated == 0) return@post call.familyFail("SAFETY_EVENT_NOT_OPEN_OR_NOT_OWNED", HttpStatusCode.Conflict)
            call.respond(mapOf("status" to "ACKNOWLEDGED", "eventId" to eventId.toString()))
        }

        post("/kids/safety-events/{eventId}/cancel") {
            val kidsId = call.deviceId("KIDS")
                ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val eventId = call.parameters["eventId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@post call.familyFail("SAFETY_EVENT_ID_INVALID")
            val updated = familyDb.connection.use { c ->
                c.prepareStatement("""UPDATE kids_safety_events SET event_state='CANCELLED'
                    WHERE id=? AND kids_device_id=? AND event_type='SOS' AND event_state='OPEN'""").use { p ->
                    p.setObject(1, eventId); p.setObject(2, kidsId); p.executeUpdate()
                }
            }
            if (updated == 0) return@post call.familyFail("SOS_NOT_OPEN_OR_NOT_OWNED", HttpStatusCode.Conflict)
            call.respond(mapOf("status" to "CANCELLED", "eventId" to eventId.toString()))
        }
    }
}
