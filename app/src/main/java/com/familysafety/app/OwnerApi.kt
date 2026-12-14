package com.familysafety.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class OwnerApi(context: Context) {
    private val baseUrl = BuildConfig.API_BASE_URL.trimEnd('/')
    private var bearer: String? = null

    private suspend fun request(path: String, method: String = "GET", body: JSONObject? = null, auth: Boolean = true): String =
        withContext(Dispatchers.IO) {
            val connection = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 12000
                readTimeout = 15000
                setRequestProperty("Accept", "application/json")
                if (auth) bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    outputStream.use { it.write(body.toString().toByteArray()) }
                }
            }
            try {
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) throw IllegalStateException("HTTP $code: $response")
                response
            } finally { connection.disconnect() }
        }

    suspend fun login(password: String, userId: String = ""): JSONObject {
        val loginBody = JSONObject().put("password", password)
        if (userId.isNotBlank()) loginBody.put("userId", userId)
        val response = JSONObject(request("/v1/private/session", "POST", loginBody, false))
        bearer = response.getString("accessToken")
        return response
    }

    suspend fun ownerPasswords(): JSONObject = JSONObject(request("/v1/private/passwords"))
    suspend fun addOwnerPassword(currentPassword: String, newPassword: String): JSONObject =
        JSONObject(request("/v1/private/passwords", "POST",
            JSONObject().put("currentPassword", currentPassword).put("newPassword", newPassword)))
    suspend fun removeOwnerPassword(id: Long, currentPassword: String): JSONObject =
        JSONObject(request("/v1/private/passwords/$id/remove", "POST", JSONObject().put("currentPassword", currentPassword)))

    suspend fun replaceOwnerPassword(id: Long, currentPassword: String, newPassword: String): JSONObject =
        JSONObject(request("/v1/private/passwords/$id/replace", "POST",
            JSONObject().put("currentPassword", currentPassword).put("newPassword", newPassword)))

    suspend fun plans(): JSONArray = JSONArray(request("/v1/private/subscription/plans"))
    suspend fun createPlan(name: String, amountPaise: Long, value: Int, unit: String, active: Boolean = true): JSONObject =
        JSONObject(request("/v1/private/subscription/plans", "POST",
            JSONObject().put("name", name).put("amountPaise", amountPaise)
                .put("currency", "INR").put("durationValue", value).put("durationUnit", unit)
                .put("historyDays", 7).put("capabilities", JSONArray()).put("isPublic", true).put("active", active)))
    suspend fun updatePlan(id: String, name: String, amountPaise: Long, value: Int, unit: String, active: Boolean): JSONObject =
        JSONObject(request("/v1/private/subscription/plans/$id", "PUT",
            JSONObject().put("name", name).put("amountPaise", amountPaise)
                .put("durationValue", value).put("durationUnit", unit).put("active", active)))
    suspend fun lifetimeRequests(): JSONArray = JSONArray(request("/v1/private/lifetime-requests"))
    suspend fun freeAccessGrants(): JSONArray = JSONArray(request("/v1/private/free-access-grants"))
    suspend fun parentAccessAccounts(): JSONArray = JSONArray(request("/v1/private/parent-access"))
    suspend fun parentKidsDevices(parentDeviceId: String): JSONArray =
        JSONArray(request("/v1/private/parent-access/$parentDeviceId/kids"))
    suspend fun updateKidsDeviceAccess(parentDeviceId: String, kidsDeviceId: String, deviceStatus: String,
                                       enabledFeatures: JSONArray, note: String = ""): JSONObject =
        JSONObject(request("/v1/private/parent-access/$parentDeviceId/kids/$kidsDeviceId", "PUT",
            JSONObject().put("deviceStatus", deviceStatus).put("enabledFeatures", enabledFeatures).put("note", note)))
    suspend fun updateParentAccess(parentDeviceId: String, accountStatus: String, enabledFeatures: JSONArray,
                                   note: String = "", confirmed: Boolean = false, displayName: String? = null,
                                   temporaryDisableMinutes: Int? = null): JSONObject {
        val body = JSONObject().put("accountStatus", accountStatus).put("enabledFeatures", enabledFeatures)
            .put("note", note).put("confirmed", confirmed)
        if (displayName != null) body.put("displayName", displayName)
        if (temporaryDisableMinutes != null) body.put("temporaryDisableMinutes", temporaryDisableMinutes)
        return JSONObject(request("/v1/private/parent-access/$parentDeviceId", "PUT", body))
    }
    suspend fun deleteParentAccess(parentDeviceId: String): JSONObject =
        JSONObject(request("/v1/private/parent-access/$parentDeviceId?confirm=true", "DELETE"))
    suspend fun parentAccessAudit(parentDeviceId: String? = null): JSONArray {
        val suffix = parentDeviceId?.let { "?parentDeviceId=$it" }.orEmpty()
        return JSONArray(request("/v1/private/parent-access/audit$suffix"))
    }
    suspend fun grantFreeAccess(parentDeviceId: String, otp: String, planId: String): JSONObject =
        JSONObject(request("/v1/private/free-access-grants", "POST",
            JSONObject().put("parentDeviceId", parentDeviceId).put("otp", otp).put("planId", planId)))
    suspend fun kidsOtpExpirySettings(): JSONObject =
        JSONObject(request("/v1/private/settings/kids-otp-expiry"))
    suspend fun saveKidsOtpExpirySettings(enabled: Boolean, value: Int, unit: String): JSONObject =
        JSONObject(request("/v1/private/settings/kids-otp-expiry", "POST",
            JSONObject().put("expiryEnabled", enabled).put("durationValue", value).put("durationUnit", unit)))
    suspend fun revokeFreeAccess(permitId: String): JSONObject =
        JSONObject(request("/v1/private/free-access-grants/$permitId/revoke", "POST", JSONObject()))
    suspend fun activateFreeAccess(permitId: String): JSONObject =
        JSONObject(request("/v1/private/free-access-grants/$permitId/activate", "POST", JSONObject()))
    suspend fun extendFreeAccess(permitId: String, durationValue: Int, durationUnit: String): JSONObject =
        JSONObject(request("/v1/private/free-access-grants/$permitId/extend", "POST",
            JSONObject().put("durationValue",durationValue).put("durationUnit",durationUnit)))
    suspend fun approveLifetime(id: String): JSONObject =
        JSONObject(request("/v1/private/lifetime-requests/$id/approve", "POST", JSONObject()))
    suspend fun rejectLifetime(id: String): JSONObject =
        JSONObject(request("/v1/private/lifetime-requests/$id/reject", "POST", JSONObject()))
    suspend fun supportNumber(): String =
        JSONObject(request("/v1/private/settings/support")).optString("whatsappNumber")
    suspend fun saveSupportNumber(number: String): JSONObject =
        JSONObject(request("/v1/private/settings/support", "POST", JSONObject().put("whatsappNumber", number)))

    suspend fun paymentReceiving(): JSONObject =
        JSONObject(request("/v1/private/settings/payment-receiving"))

    suspend fun savePaymentReceiving(methodType: String, displayName: String, details: JSONObject,
                                     qrDataUri: String?, active: Boolean): JSONObject {
        val body = JSONObject().put("methodType", methodType).put("displayName", displayName)
            .put("details", details).put("active", active)
        if (qrDataUri != null) body.put("qrDataUri", qrDataUri)
        return JSONObject(request("/v1/private/settings/payment-receiving", "POST", body))
    }

    suspend fun deletePaymentReceiving(): JSONObject =
        JSONObject(request("/v1/private/settings/payment-receiving", "DELETE"))

    suspend fun paymentSubmissions(): JSONArray = JSONArray(request("/v1/private/payment-submissions"))
    suspend fun approvePaymentSubmission(id: String): JSONObject =
        JSONObject(request("/v1/private/payment-submissions/$id/approve", "POST", JSONObject()))
    suspend fun rejectPaymentSubmission(id: String): JSONObject =
        JSONObject(request("/v1/private/payment-submissions/$id/reject", "POST", JSONObject()))
}
