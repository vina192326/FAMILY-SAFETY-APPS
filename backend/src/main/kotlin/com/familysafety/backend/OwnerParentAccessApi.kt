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
import java.time.OffsetDateTime
import java.time.ZoneOffset

internal val ownerManagedParentFeatures = setOf(
    "PAIRING", "PLANS_PAYMENTS", "LIVE_LOCATION", "LOCATION_HISTORY",
    "APP_USAGE", "DEVICE_STATUS", "SAFETY_ALERTS", "DEVICE_MANAGEMENT", "SUPPORT",
    "MULTI_DEVICE_LINKING", "MULTIPLE_KIDS_MANAGEMENT", "BACKGROUND_SYNC", "DEVICE_REPORTS", "DEVICE_ACTIVITY_HISTORY",
    "PERMISSION_CENTER", "FAMILY_DATA_DASHBOARD", "SAFE_PLACES_GEOFENCE",
    "ROUTINES_SCREEN_TIME", "DATA_EXPORT", "GUARDIAN_MANAGEMENT"
)

internal val ownerParentAccountStatuses = setOf("ACTIVE", "SUSPENDED", "BLOCKED", "BLACKLISTED", "DELETED")
internal fun ownerParentStatusRequiresConfirmation(status: String): Boolean =
    status in setOf("BLOCKED", "BLACKLISTED", "DELETED")

@Serializable
data class OwnerKidsDeviceAccessRequest(
    val deviceStatus: String,
    val enabledFeatures: List<String> = listOf("LIVE_LOCATION","LOCATION_HISTORY","APP_USAGE","DEVICE_STATUS","SAFETY_ALERTS","BACKGROUND_SYNC"),
    val note: String = ""
)

@Serializable
data class OwnerParentAccessRequest(
    val accountStatus: String,
    val enabledFeatures: List<String>,
    val note: String = "",
    val confirmed: Boolean = false,
    val displayName: String? = null,
    val temporaryDisableMinutes: Int? = null
)

internal fun parentFeatureAllowed(parentId: UUID, feature: String): Boolean =
    familyDb.connection.use { c ->
        c.prepareStatement("""SELECT COALESCE((jsonb_exists(enabled_features, ?)),true)
            FROM parent_access_controls WHERE parent_device_id=? AND (account_status='ACTIVE' OR
                    (account_status='SUSPENDED' AND suspended_until IS NOT NULL AND suspended_until<=now()))
            UNION ALL
            SELECT true WHERE NOT EXISTS
              (SELECT 1 FROM parent_access_controls WHERE parent_device_id=?)
            LIMIT 1""").use { p ->
            p.setString(1, feature); p.setObject(2, parentId); p.setObject(3, parentId)
            p.executeQuery().use { r -> r.next() && r.getBoolean(1) }
        }
    }

internal fun parentKidsDeviceAllowed(parentId: UUID, kidsId: UUID, feature: String? = null): Boolean =
    familyDb.connection.use { c ->
        val sql = if (feature == null)
            """SELECT COALESCE((SELECT device_status='ACTIVE' FROM parent_kids_device_controls
                WHERE parent_device_id=? AND kids_device_id=?),true)"""
        else
            """SELECT COALESCE((SELECT device_status='ACTIVE' AND (jsonb_exists(enabled_features, ?))
                FROM parent_kids_device_controls WHERE parent_device_id=? AND kids_device_id=?),true)"""
        c.prepareStatement(sql).use { p ->
            if (feature == null) { p.setObject(1,parentId); p.setObject(2,kidsId) }
            else { p.setString(1,feature); p.setObject(2,parentId); p.setObject(3,kidsId) }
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
                    """SELECT id,actor,action,target_type,parent_device_id,kids_device_id,details::text,created_at
                       FROM owner_access_audit ORDER BY created_at DESC LIMIT 500"""
                else
                    """SELECT id,actor,action,target_type,parent_device_id,kids_device_id,details::text,created_at
                       FROM owner_access_audit WHERE parent_device_id=? ORDER BY created_at DESC LIMIT 500"""
                db.prepareStatement(sql).use { p ->
                    if (parentId != null) p.setObject(1, parentId)
                    p.executeQuery().use { r -> buildList {
                        while (r.next()) add(mapOf(
                            "id" to r.getLong(1), "actor" to r.getString(2), "action" to r.getString(3), "targetType" to r.getString(4),
                            "parentDeviceId" to r.getObject(5)?.toString(), "kidsDeviceId" to r.getObject(6)?.toString(),
                            "details" to Json.parseToJsonElement(r.getString(7)), "createdAt" to r.getObject(8).toString()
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
                    CASE WHEN a.account_status='SUSPENDED' AND a.suspended_until IS NOT NULL AND a.suspended_until<=now()
                         THEN 'ACTIVE' ELSE COALESCE(a.account_status,'ACTIVE') END,
                    COALESCE(a.enabled_features,
                      '["PAIRING","PLANS_PAYMENTS","LIVE_LOCATION","LOCATION_HISTORY","APP_USAGE","DEVICE_STATUS","SAFETY_ALERTS","DEVICE_MANAGEMENT","SUPPORT","MULTI_DEVICE_LINKING","MULTIPLE_KIDS_MANAGEMENT","BACKGROUND_SYNC","DEVICE_REPORTS","DEVICE_ACTIVITY_HISTORY","PERMISSION_CENTER","FAMILY_DATA_DASHBOARD","SAFE_PLACES_GEOFENCE","ROUTINES_SCREEN_TIME","DATA_EXPORT","GUARDIAN_MANAGEMENT"]'::jsonb)::text,
                    a.note,
                    COALESCE((SELECT jsonb_agg(jsonb_build_object(
                        'kidsDeviceId',b.kids_device_id,'deviceStatus',COALESCE(x.device_status,'ACTIVE'),'permitStatus',
                        CASE WHEN b.revoked_at IS NOT NULL OR p.revoked_at IS NOT NULL THEN 'REVOKED'
                             WHEN NOT p.is_lifetime AND p.expires_at<=now() THEN 'EXPIRED' ELSE 'ACTIVE' END,
                        'planName',sp.name,'expiresAt',CASE WHEN p.is_lifetime THEN 'NEVER' ELSE p.expires_at::text END
                    ) ORDER BY b.bound_at DESC)
                    FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                    JOIN subscription_plans sp ON sp.id=p.plan_id
                    LEFT JOIN parent_kids_device_controls x ON x.parent_device_id=b.parent_device_id AND x.kids_device_id=b.kids_device_id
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
                        FROM permits p WHERE p.parent_device_id=d.id ORDER BY p.created_at DESC LIMIT 1),
                    COALESCE(a.display_name,''),a.suspended_until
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
                            "expiryDate" to r.getString(10),
                            "displayName" to r.getString(11),
                            "suspendedUntil" to r.getObject(12)?.toString()
                        ))
                    } }
                }
            }
            call.respond(rows)
        }

        get("/{parentDeviceId}/kids") {
            if (!ownerSessionValid(call)) return@get call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val parentId = call.parameters["parentDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@get call.familyFail("PARENT_DEVICE_ID_INVALID")
            val rows = familyDb.connection.use { db ->
                db.prepareStatement("""SELECT b.kids_device_id,
                    COALESCE(x.device_status,'ACTIVE'),
                    COALESCE(x.enabled_features,'["LIVE_LOCATION","LOCATION_HISTORY","APP_USAGE","DEVICE_STATUS","SAFETY_ALERTS","BACKGROUND_SYNC","DEVICE_REPORTS","DEVICE_ACTIVITY_HISTORY"]'::jsonb)::text,
                    x.note,p.public_code,sp.name,
                    CASE WHEN p.is_lifetime THEN 'NEVER' ELSE p.expires_at::text END,
                    CASE WHEN b.revoked_at IS NOT NULL OR p.revoked_at IS NOT NULL THEN 'REVOKED'
                         WHEN NOT p.is_lifetime AND p.expires_at<=now() THEN 'EXPIRED' ELSE 'ACTIVE' END
                    FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                    JOIN subscription_plans sp ON sp.id=p.plan_id
                    LEFT JOIN parent_kids_device_controls x ON x.parent_device_id=b.parent_device_id AND x.kids_device_id=b.kids_device_id
                    WHERE b.parent_device_id=? ORDER BY b.bound_at DESC""").use { p ->
                    p.setObject(1,parentId)
                    p.executeQuery().use { r -> buildList {
                        while (r.next()) add(mapOf(
                            "kidsDeviceId" to r.getObject(1).toString(), "deviceStatus" to r.getString(2),
                            "enabledFeatures" to Json.decodeFromString<List<String>>(r.getString(3)),
                            "note" to (r.getString(4) ?: ""), "permitCode" to r.getString(5),
                            "planName" to r.getString(6), "expiresAt" to r.getString(7), "permitStatus" to r.getString(8)
                        ))
                    } }
                }
            }
            call.respond(rows)
        }

        put("/{parentDeviceId}/kids/{kidsDeviceId}") {
            if (!ownerSessionValid(call)) return@put call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val parentId = call.parameters["parentDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@put call.familyFail("PARENT_DEVICE_ID_INVALID")
            val kidsId = call.parameters["kidsDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@put call.familyFail("KIDS_DEVICE_ID_INVALID")
            val req = runCatching { call.receive<OwnerKidsDeviceAccessRequest>() }.getOrNull()
                ?: return@put call.familyFail("DEVICE_ACCESS_REQUEST_INVALID")
            val status = req.deviceStatus.uppercase()
            val allowedFeatures = setOf("LIVE_LOCATION","LOCATION_HISTORY","APP_USAGE","DEVICE_STATUS","SAFETY_ALERTS","BACKGROUND_SYNC","DEVICE_REPORTS","DEVICE_ACTIVITY_HISTORY")
            val features = req.enabledFeatures.distinct()
            if (status !in setOf("ACTIVE","SUSPENDED","BLOCKED","REMOVED") ||
                features.any { it !in allowedFeatures } || req.note.length > 240)
                return@put call.familyFail("DEVICE_ACCESS_REQUEST_INVALID")
            val changed = familyDb.connection.use { db ->
                db.autoCommit = false
                try {
                    val linked = db.prepareStatement("""SELECT 1 FROM device_bindings b
                        JOIN permits p ON p.id=b.permit_id
                        WHERE b.parent_device_id=? AND b.kids_device_id=?
                          AND (?='REMOVED' OR (b.revoked_at IS NULL AND p.revoked_at IS NULL))""").use { p ->
                        p.setObject(1,parentId); p.setObject(2,kidsId); p.setString(3,status)
                        p.executeQuery().use { it.next() }
                    }
                    if (!linked) { db.rollback(); return@use false }
                    db.prepareStatement("""INSERT INTO parent_kids_device_controls
                        (parent_device_id,kids_device_id,device_status,enabled_features,note,updated_at,updated_by)
                        VALUES(?,?,?,?::jsonb,?,now(),'OWNER')
                        ON CONFLICT(parent_device_id,kids_device_id) DO UPDATE SET
                        device_status=EXCLUDED.device_status,enabled_features=EXCLUDED.enabled_features,
                        note=EXCLUDED.note,updated_at=now(),updated_by='OWNER'""").use { p ->
                        p.setObject(1,parentId); p.setObject(2,kidsId); p.setString(3,status)
                        p.setString(4,Json.encodeToString(features)); p.setString(5,req.note.trim()); p.executeUpdate()
                    }
                    if (status == "REMOVED") {
                        db.prepareStatement("""UPDATE device_bindings SET revoked_at=COALESCE(revoked_at,now())
                            WHERE parent_device_id=? AND kids_device_id=?""").use { p ->
                            p.setObject(1,parentId); p.setObject(2,kidsId); p.executeUpdate()
                        }
                        db.prepareStatement("""UPDATE permits SET revoked_at=COALESCE(revoked_at,now())
                            WHERE parent_device_id=? AND kids_device_id=?""").use { p ->
                            p.setObject(1,parentId); p.setObject(2,kidsId); p.executeUpdate()
                        }
                    }
                    db.prepareStatement("""INSERT INTO owner_access_audit(action,target_type,parent_device_id,kids_device_id,details)
                        VALUES('KIDS_DEVICE_ACCESS_UPDATED','KIDS_DEVICE',?,?,?::jsonb)""").use { p ->
                        p.setObject(1,parentId); p.setObject(2,kidsId)
                        p.setString(3,Json.encodeToString(mapOf("deviceStatus" to status,"enabledFeatures" to features,"note" to req.note.trim())))
                        p.executeUpdate()
                    }
                    db.commit(); true
                } catch (e: Exception) { db.rollback(); throw e } finally { db.autoCommit = true }
            }
            if (!changed) return@put call.familyFail("DEVICE_NOT_LINKED", HttpStatusCode.NotFound)
            call.respond(mapOf("status" to "UPDATED","parentDeviceId" to parentId.toString(),
                "kidsDeviceId" to kidsId.toString(),"deviceStatus" to status,"enabledFeatures" to features))
        }

        put("/{parentDeviceId}") {
            if (!ownerSessionValid(call)) return@put call.familyFail("OWNER_SESSION_REQUIRED", HttpStatusCode.Unauthorized)
            val parentId = call.parameters["parentDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@put call.familyFail("PARENT_DEVICE_ID_INVALID")
            val req = runCatching { call.receive<OwnerParentAccessRequest>() }.getOrNull()
                ?: return@put call.familyFail("PARENT_ACCESS_REQUEST_INVALID")
            val status = req.accountStatus.uppercase()
            val features = req.enabledFeatures.distinct()
            if (status !in ownerParentAccountStatuses ||
                features.any { it !in ownerManagedParentFeatures } || req.note.length > 240 ||
                (req.displayName?.length ?: 0) > 100 ||
                (req.temporaryDisableMinutes != null && req.temporaryDisableMinutes !in 1..525600) ||
                (ownerParentStatusRequiresConfirmation(status) && !req.confirmed))
                return@put call.familyFail("PARENT_ACCESS_REQUEST_INVALID")
            val updated = familyDb.connection.use { c ->
                c.autoCommit = false
                try {
                    val exists = c.prepareStatement("SELECT 1 FROM app_devices WHERE id=? AND role='PARENT'").use { p ->
                        p.setObject(1,parentId); p.executeQuery().use { it.next() }
                    }
                    if (!exists) { c.rollback(); return@use false }
                    val suspendedUntil = if (status == "SUSPENDED" && req.temporaryDisableMinutes != null)
                        OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(req.temporaryDisableMinutes.toLong()) else null
                    c.prepareStatement("""INSERT INTO parent_access_controls
                        (parent_device_id,account_status,enabled_features,note,display_name,suspended_until,updated_at,updated_by)
                        VALUES(?,?,?::jsonb,?,?,?,now(),'OWNER')
                        ON CONFLICT(parent_device_id) DO UPDATE SET account_status=EXCLUDED.account_status,
                        enabled_features=EXCLUDED.enabled_features,note=EXCLUDED.note,display_name=COALESCE(EXCLUDED.display_name,parent_access_controls.display_name),
                        suspended_until=EXCLUDED.suspended_until,updated_at=now(),updated_by='OWNER'""").use { p ->
                        p.setObject(1,parentId); p.setString(2,status)
                        p.setString(3,Json.encodeToString(features)); p.setString(4,req.note.trim())
                        p.setString(5,req.displayName?.trim()); p.setObject(6,suspendedUntil); p.executeUpdate()
                    }
                    c.prepareStatement("""INSERT INTO owner_access_audit(action,target_type,parent_device_id,details)
                        VALUES('PARENT_ACCESS_UPDATED','PARENT',?,?::jsonb)""").use { p ->
                        p.setObject(1, parentId)
                        p.setString(2, Json.encodeToString(mapOf(
                            "accountStatus" to status, "enabledFeatures" to features, "note" to req.note.trim(),
                            "displayName" to req.displayName?.trim(), "suspendedUntil" to suspendedUntil?.toString()
                        )))
                        p.executeUpdate()
                    }
                    if (status == "DELETED") {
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
                c.prepareStatement("SELECT 1 FROM app_devices WHERE id=? AND role='PARENT'").use { p ->
                    p.setObject(1,parentId); p.executeQuery().use { it.next() }
                }
            }
            if (!exists) return@delete call.familyFail("PARENT_DEVICE_NOT_FOUND", HttpStatusCode.NotFound)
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
