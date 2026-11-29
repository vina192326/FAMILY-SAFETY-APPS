package com.familysafety.backend

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class LinkedDeviceSummary(
    val deviceId: String,
    val role: String,
    val linkStatus: String,
    val online: Boolean,
    val lastSeenAt: String,
    val linkedAt: String,
    val permitExpiresAt: String
)

fun Route.multiDeviceRoutes() {
    route("/v1") {
        get("/parent/device-links") {
            val parentId = call.deviceId("PARENT")
                ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "MULTI_DEVICE_LINKING"))
                return@get call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val links = familyDb.connection.use { c ->
                c.prepareStatement(
                    """SELECT k.id,
                       CASE WHEN b.revoked_at IS NOT NULL OR p.revoked_at IS NOT NULL OR (NOT p.is_lifetime AND p.expires_at<=now()) THEN 'INACTIVE' ELSE 'ACTIVE' END,
                       (k.last_seen_at > now()-interval '20 minutes'), k.last_seen_at, b.bound_at, p.expires_at
                       FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                       JOIN app_devices k ON k.id=b.kids_device_id
                       LEFT JOIN parent_kids_device_controls x ON x.parent_device_id=b.parent_device_id AND x.kids_device_id=b.kids_device_id
                       WHERE b.parent_device_id=? AND b.revoked_at IS NULL
                         AND COALESCE(x.device_status,'ACTIVE')='ACTIVE' ORDER BY b.bound_at DESC"""
                ).use { ps ->
                    ps.setObject(1, parentId)
                    ps.executeQuery().use { rs ->
                        buildList {
                            while (rs.next()) add(LinkedDeviceSummary(
                                rs.getObject(1).toString(), "KIDS", rs.getString(2), rs.getBoolean(3),
                                rs.getObject(4).toString(), rs.getObject(5).toString(), rs.getObject(6).toString()
                            ))
                        }
                    }
                }
            }
            call.respond(links)
        }

        get("/kids/device-links") {
            val kidsId = call.deviceId("KIDS")
                ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val links = familyDb.connection.use { c ->
                c.prepareStatement(
                    """SELECT pdev.id,
                       CASE WHEN b.revoked_at IS NOT NULL OR p.revoked_at IS NOT NULL OR (NOT p.is_lifetime AND p.expires_at<=now()) THEN 'INACTIVE' ELSE 'ACTIVE' END,
                       (pdev.last_seen_at > now()-interval '20 minutes'), pdev.last_seen_at, b.bound_at, p.expires_at
                       FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                       JOIN app_devices pdev ON pdev.id=b.parent_device_id
                       WHERE b.kids_device_id=? ORDER BY b.bound_at DESC"""
                ).use { ps ->
                    ps.setObject(1, kidsId)
                    ps.executeQuery().use { rs ->
                        buildList {
                            while (rs.next()) add(LinkedDeviceSummary(
                                rs.getObject(1).toString(), "PARENT", rs.getString(2), rs.getBoolean(3),
                                rs.getObject(4).toString(), rs.getObject(5).toString(), rs.getObject(6).toString()
                            ))
                        }
                    }
                }
            }
            call.respond(links)
        }

        delete("/parent/device-links/{kidsDeviceId}") {
            val parentId = call.deviceId("PARENT")
                ?: return@delete call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "MULTI_DEVICE_LINKING"))
                return@delete call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val kidsId = call.parameters["kidsDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@delete call.familyFail("KIDS_DEVICE_ID_INVALID")
            val changed = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val count = c.prepareStatement(
                        """UPDATE device_bindings SET revoked_at=now()
                           WHERE kids_device_id=? AND parent_device_id=? AND revoked_at IS NULL"""
                    ).use { ps -> ps.setObject(1, kidsId); ps.setObject(2, parentId); ps.executeUpdate() }
                    c.prepareStatement(
                        """UPDATE permits SET revoked_at=now()
                           WHERE kids_device_id=? AND parent_device_id=? AND revoked_at IS NULL"""
                    ).use { ps -> ps.setObject(1, kidsId); ps.setObject(2, parentId); ps.executeUpdate() }
                    c.commit()
                    count
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            }
            if (changed == 0) return@delete call.familyFail("DEVICE_LINK_NOT_FOUND", HttpStatusCode.NotFound)
            call.respond(mapOf("status" to "DISCONNECTED", "kidsDeviceId" to kidsId.toString()))
        }

        delete("/kids/device-links/{parentDeviceId}") {
            val kidsId = call.deviceId("KIDS")
                ?: return@delete call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val parentId = call.parameters["parentDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@delete call.familyFail("PARENT_DEVICE_ID_INVALID")
            val changed = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val count = c.prepareStatement(
                        """UPDATE device_bindings SET revoked_at=now()
                           WHERE kids_device_id=? AND parent_device_id=? AND revoked_at IS NULL"""
                    ).use { ps -> ps.setObject(1, kidsId); ps.setObject(2, parentId); ps.executeUpdate() }
                    c.prepareStatement(
                        """UPDATE permits SET revoked_at=now()
                           WHERE kids_device_id=? AND parent_device_id=? AND revoked_at IS NULL"""
                    ).use { ps -> ps.setObject(1, kidsId); ps.setObject(2, parentId); ps.executeUpdate() }
                    c.commit()
                    count
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            }
            if (changed == 0) return@delete call.familyFail("DEVICE_LINK_NOT_FOUND", HttpStatusCode.NotFound)
            call.respond(mapOf("status" to "DISCONNECTED", "parentDeviceId" to parentId.toString()))
        }

        post("/parent/heartbeat") {
            val id = call.deviceId("PARENT")
                ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            familyDb.connection.use { c ->
                c.prepareStatement("UPDATE app_devices SET last_seen_at=now() WHERE id=? AND role='PARENT'").use {
                    it.setObject(1, id); it.executeUpdate()
                }
            }
            call.respond(mapOf("status" to "ONLINE", "deviceId" to id.toString()))
        }

        post("/kids/heartbeat") {
            val id = call.deviceId("KIDS")
                ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            familyDb.connection.use { c ->
                c.prepareStatement("UPDATE app_devices SET last_seen_at=now() WHERE id=? AND role='KIDS'").use {
                    it.setObject(1, id); it.executeUpdate()
                }
            }
            call.respond(mapOf("status" to "ONLINE", "deviceId" to id.toString()))
        }
    }
}
