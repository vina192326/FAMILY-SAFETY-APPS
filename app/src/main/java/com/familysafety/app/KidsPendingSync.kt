package com.familysafety.app

import android.content.Context
import android.content.Intent
import android.util.Base64
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Small encrypted outbox for temporary network loss; server grants remain authoritative. */
internal object KidsPendingSyncStore {
    private const val PREFS = "kids_pending_sync_v1"
    private const val KEY_ALIAS = "family_kids_sync_key"
    private const val MAX_ITEMS = 500
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    private fun key(): SecretKey {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(android.security.keystore.KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    @Synchronized
    private fun read(context: Context): JSONArray {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val iv = p.getString("iv", null) ?: return JSONArray()
        val blob = p.getString("blob", null) ?: return JSONArray()
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            JSONArray(cipher.doFinal(Base64.decode(blob, Base64.NO_WRAP)).toString(Charsets.UTF_8))
        }.getOrElse { JSONArray() }
    }

    @Synchronized
    private fun write(context: Context, rows: JSONArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(rows.toString().toByteArray())
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("blob", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
    }

    @Synchronized
    fun enqueue(context: Context, path: String, body: JSONObject, requiredCapabilities: List<String>) {
        val now = System.currentTimeMillis()
        val old = read(context)
        val rows = JSONArray()
        for (i in 0 until old.length()) {
            val item = old.optJSONObject(i) ?: continue
            if (now - item.optLong("createdAt", now) <= MAX_AGE_MS) rows.put(item)
        }
        rows.put(JSONObject().put("id", UUID.randomUUID().toString()).put("path", path)
            .put("body", body.toString()).put("requiredCapabilities", JSONArray(requiredCapabilities))
            .put("createdAt", now))
        val bounded = JSONArray()
        val start = (rows.length() - MAX_ITEMS).coerceAtLeast(0)
        for (i in start until rows.length()) bounded.put(rows.getJSONObject(i))
        write(context, bounded)
        KidsSyncScheduler.enqueue(context)
    }

    @Synchronized
    fun pending(context: Context): JSONArray {
        val all = read(context)
        val now = System.currentTimeMillis()
        val fresh = JSONArray()
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            if (now - item.optLong("createdAt", now) <= MAX_AGE_MS) fresh.put(item)
        }
        if (fresh.length() != all.length()) write(context, fresh)
        return fresh
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        val all = read(context)
        val keep = JSONArray()
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            if (item.optString("id") != id) keep.put(item)
        }
        write(context, keep)
    }

    @Synchronized
    fun hasQueuedSafetyEvent(context: Context, eventType: String): Boolean {
        val all = pending(context)
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            if (item.optString("path") != "/v1/kids/safety-events") continue
            val body = runCatching { JSONObject(item.optString("body")) }.getOrElse { JSONObject() }
            if (body.optString("eventType") == eventType) return true
        }
        return false
    }

    @Synchronized
    fun discardQueuedSafetyEvent(context: Context, eventType: String) {
        val all = read(context)
        val keep = JSONArray()
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            val path = item.optString("path")
            val body = runCatching { JSONObject(item.optString("body")) }.getOrElse { JSONObject() }
            if (path != "/v1/kids/safety-events" || body.optString("eventType") != eventType) keep.put(item)
        }
        write(context, keep)
    }

    @Synchronized
    fun discardForCapability(context: Context, capability: String) {
        val all = read(context)
        val keep = JSONArray()
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            val required = item.optJSONArray("requiredCapabilities") ?: JSONArray()
            var matches = false
            val remaining = JSONArray()
            for (j in 0 until required.length()) {
                val requiredCapability = required.optString(j)
                if (requiredCapability == capability) matches = true else remaining.put(requiredCapability)
            }
            if (!matches) {
                keep.put(item)
            } else if (item.optString("path") == "/v1/kids/safety-events") {
                // Preserve the SOS/Check-In itself; remove only coordinates whose consent was revoked.
                val body = runCatching { JSONObject(item.optString("body")) }.getOrElse { JSONObject() }
                body.remove("latitude")
                body.remove("longitude")
                item.put("body", body.toString()).put("requiredCapabilities", remaining)
                keep.put(item)
            }
        }
        write(context, keep)
    }
}

internal object KidsSyncScheduler {
    private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun enqueue(context: Context) {
        val request = OneTimeWorkRequestBuilder<KidsPendingSyncWorker>()
            .setConstraints(constraints()).build()
        WorkManager.getInstance(context).enqueueUniqueWork("kids-pending-sync-once", ExistingWorkPolicy.KEEP, request)
    }

    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<KidsPendingSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints()).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "kids-pending-sync-periodic", ExistingPeriodicWorkPolicy.KEEP, request
        )
    }
}

internal class KidsPendingSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val context = applicationContext
        val api = KidsApi(context)
        runCatching { api.reconnect() }
        runCatching { KidsAccessGrantStore.applyServerSnapshot(context, api.accessGrants()) }
        if ((!KidsAccessGrantStore.active(context, "LOCATION") &&
                !KidsAccessGrantStore.active(context, "LOCATION_HISTORY")) ||
            !permissionGranted(context, "LOCATION_FOREGROUND")) {
            context.stopService(Intent(context, KidsLocationShareService::class.java))
        }
        // Refresh OS permission evidence before replaying any queued location/usage data.
        val snapshot = permissionSnapshot(context)
        runCatching { api.uploadPermissions(snapshot) }
        api.flushPendingSync()
        // A queued Start/Stop may have changed server authority; refresh it before any new collection.
        runCatching { KidsAccessGrantStore.applyServerSnapshot(context, api.accessGrants()) }
        val telemetry = collectKidsTelemetry(context, backgroundWorker = true)
        if (telemetry.length() > 0) {
            val capturedAt = Instant.now().toString()
            runCatching { api.uploadTelemetry(capturedAt, telemetry) }
            if (KidsAccessGrantStore.active(context, "APP_USAGE") && telemetry.has("foregroundAppLabel")) {
                runCatching {
                    api.uploadHistory("APP_USAGE", capturedAt,
                        JSONObject().put("foregroundAppLabel", telemetry.optString("foregroundAppLabel")))
                }
            }
        }
        Result.success()
    } catch (_: Exception) {
        Result.retry()
    }
}
