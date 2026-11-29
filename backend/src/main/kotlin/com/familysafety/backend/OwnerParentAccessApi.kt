package com.familysafety.backend

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.delete
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import java.util.UUID

private val ownerManagedParentFeatures = setOf(
    "PAIRING", "PLANS_PAYMENTS", "LIVE_LOCATION", "LOCATION_HISTORY",
    "APP_USAGE", "DEVICE_STATUS", "SAFETY_ALERTS", "DEVICE_MANAGEMENT", "SUPPORT"
)

@Serializable
data class OwnerParentAccessRequest(
    val accountStatus: String,
    val enabledFeatures: List<String>,
    val note: String = "",
    val confirmed: Boolean = false
)

internal fun parentFeatureAllowed(parentId: UUID, feature: String): Boolean =
    familyDb.connection.use { c ->
        c.prepareStatement("""SELECT COALESCE((enabled_features ? ?),true)
            FROM parent_access_controls WHERE parent_device_id=? AND account_status='ACTIVE'
            UNION ALL
            SELECT true WHERE NOT EXISTS
              (SELECT 1 FROM parent_access_controls WHERE parent_device_id=?)
            LIMIT 1""").use { p ->
            p.setString(1, feature); p.setObject(2, parentId); p.setObject(3, parentId)
            p.executeQuery().use { r -> r.next() && r.getBoolean(1) }
        }
    }

fun Route.ownerParentAccessRoutes() {
    route("/v1/private/parent-access") {
        get("/audit") {
            if (!ownerSessionValid(call)) return@get call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val parentId = call.request.queryParameters["parentDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            val rows = familyDb.connection.use { db ->
                val sql = if (parentId == null)
                    """SELECT id,action,target_type,parent_device_id,kids_device_id,details::text,created_at
                       FROM owner_access_audit ORDER BY created_at DESC LIMIT 500"""
                else
                    """SELECT id,action,target_type,parent_device_id,kids_device_id,details::text,created_at
                       FROM owner_access_audit WHERE parent_device_id=? ORDER BY created_at DESC LIMIT 500"""
                db.prepareStatement(sql).use { p ->
                    if (parentId != null) p.setObject(1, parentId)
                    p.executeQuery().use { r -> buildList {
                        while (r.next()) add(mapOf(
                            "id" to r.getLong(1), "action" to r.getString(2), "targetType" to r.getString(3),
                            "parentDeviceId" to r.getObject(4)?.toString(), "kidsDeviceId" to r.getObject(5)?.toString(),
                            "details" to Json.parseToJsonElement(r.getString(6)), "createdAt" to r.getObject(7).toString()
                        ))
                    } }
                }
            }
            call.respond(rows)
        }
        get {
            if (!ownerSessionValid(call)) return@get call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val rows = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT d.id,d.last_seen_at,
                    COALESCE(a.account_status,'ACTIVE'),
                    COALESCE(a.enabled_features,
                      '["PAIRING","PLANS_PAYMENTS","LIVE_LOCATION","LOCATION_HISTORY","APP_USAGE","DEVICE_STATUS","SAFETY_ALERTS","DEVICE_MANAGEMENT","SUPPORT"]'::jsonb)::text,
                    a.note,
                    COALESCE((SELECT jsonb_agg(jsonb_build_object(
                        'kidsDeviceId',b.kids_device_id,'permitStatus',
                        CASE WHEN b.revoked_at IS NOT NULL OR p.revoked_at IS NOT NULL THEN 'REVOKED'
                             WHEN NOT p.is_lifetime AND p.expires_at<=now() THEN 'EXPIRED' ELSE 'ACTIVE' END,
                        'planName',sp.name,'expiresAt',CASE WHEN p.is_lifetime THEN 'NEVER' ELSE p.expires_at::text END
                    ) ORDER BY b.bound_at DESC)
                    FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                    JOIN subscription_plans sp ON sp.id=p.plan_id
                    WHERE b.parent_device_id=d.id),'[]'::jsonb)::text,
                    COALESCE((SELECT sp.name FROM permits p JOIN subscription_plans sp ON sp.id=p.plan_id
                        WHERE p.parent_device_id=d.id ORDER BY p.created_at DESC LIMIT 1),'NONE'),
                    COALESCE((SELECT CASE WHEN p.issued_by_owner THEN 'FREE' ELSE po.status END
                        FROM permits p LEFT JOIN payment_orders po ON po.id=p.payment_order_id
                        WHERE p.parent_device_id=d.id ORDER BY p.created_at DESC LIMIT 1),'UNPAID'),
                    COALESCE((SELECT CASE WHEN p.revoked_at IS NOT NULL THEN 'REVOKED'
                        WHEN p.is_lifetime THEN 'LIFETIME'
                        WHEN p.expires_at<=now() THEN 'EXPIRED' ELSE 'ACTIVE' END
                        FROM permits p WHERE p.parent_device_id=d.id ORDER BY p.created_at DESC LIMIT 1),'NONE'),
                    (SELECT CASE WHEN p.is_lifetime THEN NULL ELSE p.expires_at::text END
                        FROM permits p WHERE p.parent_device_id=d.id ORDER BY p.created_at DESC LIMIT 1)
                    FROM app_devices d LEFT JOIN parent_access_controls a ON a.parent_device_id=d.id
                    WHERE d.role='PARENT' ORDER BY d.last_seen_at DESC NULLS LAST LIMIT 500""").use { p ->
                    p.executeQuery().use { r -> buildList {
                        while (r.next()) add(mapOf(
                            "parentDeviceId" to r.getObject(1).toString(),
                            "lastSeenAt" to r.getObject(2)?.toString(),
                            "accountStatus" to r.getString(3),
                            "enabledFeatures" to Json.decodeFromString<List<String>>(r.getString(4)),
                            "note" to (r.getString(5) ?: ""),
                            "connectedKidsDevices" to Json.parseToJsonElement(r.getString(6)),
                            "subscriptionPlan" to r.getString(7),
                            "paymentStatus" to r.getString(8),
                            "permitStatus" to r.getString(9),
                            "expiryDate" to r.getString(10)
                        ))
                    } }
                }
            }
            call.respond(rows)
        }

        put("/{parentDeviceId}") {
            if (!ownerSessionValid(call)) return@put call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val parentId = call.parameters["parentDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@put call.familyFail("PARENT_DEVICE_ID_INVALID")
            val req = runCatching { call.receive<OwnerParentAccessRequest>() }.getOrNull()
                ?: return@put call.familyFail("PARENT_ACCESS_REQUEST_INVALID")
            val status = req.accountStatus.uppercase()
            val features = req.enabledFeatures.distinct()
            if (status !in setOf("ACTIVE","SUSPENDED","BLOCKED","DELETED") ||
                features.any { it !in ownerManagedParentFeatures } || req.note.length > 240 ||
                (status in setOf("BLOCKED", "DELETED") && !req.confirmed))
                return@put call.familyFail("PARENT_ACCESS_REQUEST_INVALID")
            val updated = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val exists = c.prepareStatement("SELECT 1 FROM app_devices WHERE id=? AND role='PARENT'").use { p ->
                        p.setObject(1,parentId); p.executeQuery().use { it.next() }
                    }
                    if (!exists) { c.rollback(); return@use false }
                    c.prepareStatement("""INSERT INTO parent_access_controls
                        (parent_device_id,account_status,enabled_features,note,updated_at,updated_by)
                        VALUES(?,?,?::jsonb,?,now(),'OWNER')
                        ON CONFLICT(parent_device_id) DO UPDATE SET account_status=EXCLUDED.account_status,
                        enabled_features=EXCLUDED.enabled_features,note=EXCLUDED.note,updated_at=now(),updated_by='OWNER'""").use { p ->
                        p.setObject(1,parentId); p.setString(2,status)
                        p.setString(3,Json.encodeToString(features)); p.setString(4,req.note.trim()); p.executeUpdate()
                    }
                    c.prepareStatement("""INSERT INTO owner_access_audit(action,target_type,parent_device_id,details)
                        VALUES('PARENT_ACCESS_UPDATED','PARENT',?,?::jsonb)""").use { p ->
                        p.setObject(1, parentId)
                        p.setString(2, Json.encodeToString(mapOf(
                            "accountStatus" to status, "enabledFeatures" to features, "note" to req.note.trim()
                        )))
                        p.executeUpdate()
                    }
                    if (status == "DELETED") {
                        c.prepareStatement("UPDATE app_devices SET token_hash=encode(gen_random_bytes(32),'hex') WHERE id=? AND role='PARENT'").use { p ->
                            p.setObject(1,parentId); p.executeUpdate()
                        }
                        c.prepareStatement("UPDATE device_bindings SET revoked_at=COALESCE(revoked_at,now()) WHERE parent_device_id=?").use { p ->
                            p.setObject(1,parentId); p.executeUpdate()
                        }
                        c.prepareStatement("UPDATE permits SET revoked_at=COALESCE(revoked_at,now()) WHERE parent_device_id=?").use { p ->
                            p.setObject(1,parentId); p.executeUpdate()
                        }
                    }
                    c.commit(); true
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            }
            if (!updated) return@put call.familyFail("PARENT_DEVICE_NOT_FOUND", HttpStatusCode.NotFound)
            call.respond(mapOf("status" to "UPDATED","parentDeviceId" to parentId.toString(),"accountStatus" to status,"enabledFeatures" to features))
        }

        delete("/{parentDeviceId}") {
            if (!ownerSessionValid(call)) return@delete call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val parentId = call.parameters["parentDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@delete call.familyFail("PARENT_DEVICE_ID_INVALID")
            if (call.request.queryParameters["confirm"] != "true")
                return@delete call.familyFail("CONFIRMATION_REQUIRED", HttpStatusCode.Conflict)
            val exists = familyDb.connection.use { c ->
                c.prepareStatement("""UPDATE app_devices SET token_hash=encode(gen_random_bytes(32),'hex')
                    WHERE id=? AND role='PARENT'""").use { p -> p.setObject(1,parentId); p.executeUpdate() }
            }
            if (exists == 0) return@delete call.familyFail("PARENT_DEVICE_NOT_FOUND", HttpStatusCode.NotFound)
            familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    c.prepareStatement("""INSERT INTO parent_access_controls(parent_device_id,account_status,enabled_features,note)
                        VALUES(?,'DELETED','[]'::jsonb,'Deleted by Owner')
                        ON CONFLICT(parent_device_id) DO UPDATE SET account_status='DELETED',
                        enabled_features='[]'::jsonb,note='Deleted by Owner',updated_at=now(),updated_by='OWNER'""").use { p ->
                        p.setObject(1,parentId); p.executeUpdate()
                    }
                    c.prepareStatement("UPDATE device_bindings SET revoked_at=COALESCE(revoked_at,now()) WHERE parent_device_id=?").use { p ->
                        p.setObject(1,parentId); p.executeUpdate()
                    }
                    c.prepareStatement("UPDATE permits SET revoked_at=COALESCE(revoked_at,now()) WHERE parent_device_id=?").use { p ->
                        p.setObject(1,parentId); p.executeUpdate()
                    }
                    c.prepareStatement("""INSERT INTO owner_access_audit(action,target_type,parent_device_id,details)
                        VALUES('PARENT_DELETED','PARENT',?,'{"confirmationRequired":true}'::jsonb)""").use { p ->
                        p.setObject(1,parentId); p.executeUpdate()
                    }
                    c.commit()
                } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
            }
            call.respond(mapOf("status" to "DELETED","parentDeviceId" to parentId.toString()))
        }
    }
}
