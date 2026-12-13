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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.doubleOrNull
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable data class KidsTelemetryRequest(val capturedAt: String, val payloadJson: String)
private val telemetryRandom = SecureRandom()
private val allowedTelemetryFields = setOf("latitude", "longitude", "accuracyMeters", "batteryPercent", "charging", "networkType", "foregroundAppLabel", "screenState", "networkValidated", "availableStorageBytes", "batteryTemperatureC", "locationPermission", "usageAccessPermission")
private fun telemetryEncrypt(id: UUID, raw: ByteArray): Pair<ByteArray, ByteArray> {
    val key = Base64.getDecoder().decode(familyEnv("HISTORY_ENCRYPTION_KEY_BASE64"))
    require(key.size == 32)
    val iv = ByteArray(12).also(telemetryRandom::nextBytes)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
    cipher.updateAAD(id.toString().toByteArray())
    return iv to cipher.doFinal(raw)
}
private fun telemetryDecrypt(id: UUID, iv: ByteArray, raw: ByteArray): String {
    val key = Base64.getDecoder().decode(familyEnv("HISTORY_ENCRYPTION_KEY_BASE64"))
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
    cipher.updateAAD(id.toString().toByteArray())
    return cipher.doFinal(raw).toString(Charsets.UTF_8)
}
fun Route.liveTelemetryRoutes() {
    route("/v1") {
        post("/kids/telemetry") {
            val kidsId = call.deviceId("KIDS") ?: return@post call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            val req = runCatching { call.receive<KidsTelemetryRequest>() }.getOrNull()
                ?: return@post call.familyFail("TELEMETRY_INVALID")
            if (req.payloadJson.toByteArray().size !in 1..65536) return@post call.familyFail("TELEMETRY_SIZE_INVALID", HttpStatusCode.PayloadTooLarge)
            val payload = runCatching { Json.parseToJsonElement(req.payloadJson).jsonObject }.getOrNull()
                ?: return@post call.familyFail("TELEMETRY_JSON_INVALID")
            if (payload.keys.any { it !in allowedTelemetryFields }) return@post call.familyFail("TELEMETRY_FIELD_NOT_ALLOWED")
            val battery = runCatching { payload["batteryPercent"]?.jsonPrimitive?.intOrNull }.getOrNull()
            if (battery != null && battery !in 0..100) return@post call.familyFail("BATTERY_VALUE_INVALID")
            val latitude = runCatching { payload["latitude"]?.jsonPrimitive?.doubleOrNull }.getOrNull()
            val longitude = runCatching { payload["longitude"]?.jsonPrimitive?.doubleOrNull }.getOrNull()
            if (latitude != null && latitude !in -90.0..90.0) return@post call.familyFail("LATITUDE_INVALID")
            if (longitude != null && longitude !in -180.0..180.0) return@post call.familyFail("LONGITUDE_INVALID")
            val captured = runCatching { java.time.Instant.parse(req.capturedAt) }.getOrNull()
                ?: return@post call.familyFail("TELEMETRY_TIMESTAMP_INVALID")
            val activeGrants = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT capability FROM kids_access_grants
                    WHERE kids_device_id=? AND grant_state='ACTIVE'
                      AND (expires_at IS NULL OR expires_at>now())
                      AND (guardian_required=false OR guardian_approved_at IS NOT NULL)""").use { p ->
                    p.setObject(1,kidsId)
                    p.executeQuery().use { r -> buildSet { while(r.next()) add(r.getString(1)) } }
                }
            }
            val needsLocation = payload.containsKey("latitude") || payload.containsKey("longitude")
            val needsUsage = payload.containsKey("foregroundAppLabel")
            val needsDeviceStatus = payload.containsKey("batteryPercent") || payload.containsKey("charging") || payload.containsKey("networkType") || payload.containsKey("screenState") || payload.containsKey("networkValidated") || payload.containsKey("availableStorageBytes") || payload.containsKey("batteryTemperatureC")
            if (needsLocation && "LOCATION" !in activeGrants)
                return@post call.familyFail("LOCATION_SHARING_STOPPED_OR_EXPIRED", HttpStatusCode.Forbidden)
            if (needsLocation && !kidsPermissionIsFreshAndGranted(kidsId, "LOCATION_FOREGROUND"))
                return@post call.familyFail("ANDROID_LOCATION_PERMISSION_NOT_CONFIRMED", HttpStatusCode.Forbidden)
            if (needsUsage && "APP_USAGE" !in activeGrants)
                return@post call.familyFail("APP_USAGE_SHARING_STOPPED_OR_EXPIRED", HttpStatusCode.Forbidden)
            if (needsUsage && !kidsPermissionIsFreshAndGranted(kidsId, "USAGE_ACCESS"))
                return@post call.familyFail("ANDROID_USAGE_ACCESS_NOT_CONFIRMED", HttpStatusCode.Forbidden)
            if (needsDeviceStatus && "DEVICE_STATUS" !in activeGrants)
                return@post call.familyFail("DEVICE_STATUS_SHARING_STOPPED_OR_EXPIRED", HttpStatusCode.Forbidden)
            val parentIds = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT b.parent_device_id FROM device_bindings b JOIN permits p ON p.id=b.permit_id
                    WHERE b.kids_device_id=? AND b.revoked_at IS NULL AND p.revoked_at IS NULL AND (p.is_lifetime OR p.expires_at>now())""").use { p ->
                    p.setObject(1,kidsId)
                    p.executeQuery().use { r -> buildList { while(r.next()) add(r.getObject(1,UUID::class.java)) } }
                }
            }
            if (parentIds.isEmpty()) return@post call.familyFail("NO_VALID_BINDING", HttpStatusCode.Forbidden)
            val storedParentCount = runCatching {
                familyDb.connection.use { c ->
                    c.autoCommit = false
                    try {
                        var count = 0
                        parentIds.forEach { parentId ->
                            val filtered = payload.filter { (field, _) ->
                                val features = when (field) {
                                    "latitude", "longitude", "accuracyMeters", "locationPermission" -> listOf("LIVE_LOCATION")
                                    "foregroundAppLabel", "usageAccessPermission" -> listOf("APP_USAGE","DEVICE_ACTIVITY_HISTORY")
                                    else -> listOf("DEVICE_STATUS","DEVICE_REPORTS")
                                }
                                parentFeatureAllowed(parentId, "BACKGROUND_SYNC") &&
                                    parentKidsDeviceAllowed(parentId, kidsId, "BACKGROUND_SYNC") &&
                                    features.all { parentFeatureAllowed(parentId, it) &&
                                        parentKidsDeviceAllowed(parentId, kidsId, it) }
                            }
                            if (filtered.isNotEmpty()) {
                                val parentPayload = JsonObject(filtered).toString()
                                val encrypted = telemetryEncrypt(kidsId, parentPayload.toByteArray())
                                c.prepareStatement("""INSERT INTO kids_live_telemetry(kids_device_id,parent_device_id,captured_at,payload_iv,payload_ciphertext)
                                    VALUES(?,?,?,?,?) ON CONFLICT(kids_device_id,parent_device_id) DO UPDATE SET
                                    captured_at=EXCLUDED.captured_at,payload_iv=EXCLUDED.payload_iv,
                                    payload_ciphertext=EXCLUDED.payload_ciphertext,updated_at=now()
                                    WHERE kids_live_telemetry.captured_at<=EXCLUDED.captured_at""").use { p ->
                                    p.setObject(1,kidsId); p.setObject(2,parentId); p.setObject(3,OffsetDateTime.ofInstant(captured, ZoneOffset.UTC))
                                    p.setBytes(4,encrypted.first); p.setBytes(5,encrypted.second); p.executeUpdate()
                                }
                                count++
                            }
                        }
                        c.commit()
                        count
                    } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
                }
            }.getOrElse {
                return@post call.familyFail("TELEMETRY_STORAGE_FAILED", HttpStatusCode.InternalServerError)
            }
            if (storedParentCount == 0) return@post call.familyFail("FEATURE_DISABLED_OR_DEVICE_ACCESS_REVOKED", HttpStatusCode.Forbidden)
            call.respond(mapOf("status" to "RECORDED", "linkedParentCount" to storedParentCount))
        }
        get("/parent/telemetry") {
            val parentId = call.deviceId("PARENT") ?: return@get call.familyFail("DEVICE_AUTH_REQUIRED", HttpStatusCode.Unauthorized)
            if (!parentFeatureAllowed(parentId, "LIVE_LOCATION") ||
                !parentFeatureAllowed(parentId, "FAMILY_DATA_DASHBOARD"))
                return@get call.familyFail("FEATURE_DISABLED", HttpStatusCode.Forbidden)
            val kidsId = call.request.queryParameters["kidsDeviceId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: return@get call.familyFail("KIDS_DEVICE_ID_REQUIRED")
            if (!parentKidsDeviceAllowed(parentId, kidsId, "LIVE_LOCATION"))
                return@get call.familyFail("DEVICE_ACCESS_DISABLED", HttpStatusCode.Forbidden)
            val row = familyDb.connection.use { c ->
                c.prepareStatement("""SELECT t.captured_at,t.payload_iv,t.payload_ciphertext FROM kids_live_telemetry t
                    JOIN device_bindings b ON b.kids_device_id=t.kids_device_id AND b.parent_device_id=t.parent_device_id
                    JOIN permits p ON p.id=b.permit_id
                    WHERE t.kids_device_id=? AND t.parent_device_id=? AND b.revoked_at IS NULL AND p.revoked_at IS NULL AND (p.is_lifetime OR p.expires_at>now())""").use { p ->
                    p.setObject(1,kidsId); p.setObject(2,parentId); p.executeQuery().use { r ->
                        if(r.next()) Triple(r.getObject(1).toString(),r.getBytes(2),r.getBytes(3)) else null
                    }
                }
            } ?: return@get call.familyFail("TELEMETRY_NOT_AVAILABLE", HttpStatusCode.NotFound)
            val payload = runCatching { telemetryDecrypt(kidsId,row.second,row.third) }.getOrElse {
                return@get call.familyFail("TELEMETRY_DECRYPT_FAILED", HttpStatusCode.InternalServerError)
            }
            val source = runCatching { Json.parseToJsonElement(payload).jsonObject }.getOrNull()
                ?: return@get call.familyFail("TELEMETRY_DECRYPT_FAILED", HttpStatusCode.InternalServerError)
            val filtered = source.filter { (field, _) ->
                val features = when (field) {
                    "latitude", "longitude", "accuracyMeters", "locationPermission" -> listOf("LIVE_LOCATION")
                    "foregroundAppLabel", "usageAccessPermission" -> listOf("APP_USAGE","DEVICE_ACTIVITY_HISTORY")
                    else -> listOf("DEVICE_STATUS","DEVICE_REPORTS")
                }
                features.all { parentFeatureAllowed(parentId, it) && parentKidsDeviceAllowed(parentId, kidsId, it) }
            }
            call.respond(mapOf("kidsDeviceId" to kidsId.toString(),"capturedAt" to row.first,"payloadJson" to JsonObject(filtered).toString()))
        }
    }
}
