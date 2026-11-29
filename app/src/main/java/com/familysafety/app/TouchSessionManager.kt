package com.familysafety.app

import android.content.Context
import java.util.UUID

/** Visible, expiring session metadata. No hidden session is created or kept alive. */
internal object TouchSessionManager {
    private const val PREFS = "kids_live_session"
    private const val SESSION_ID = "session_id"
    private const val EXPIRES_AT = "expires_at"
    private const val APPROVED = "locally_approved"

    data class Session(val id: String, val expiresAt: Long)

    fun approveOnKidsDevice(context: Context, durationMinutes: Int = 10): Session {
        require(durationMinutes in 1..30)
        val session = Session(UUID.randomUUID().toString(), System.currentTimeMillis() + durationMinutes * 60_000L)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SESSION_ID, session.id).putLong(EXPIRES_AT, session.expiresAt)
            .putBoolean(APPROVED, true).apply()
        return session
    }

    fun active(context: Context): Session? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = prefs.getString(SESSION_ID, null) ?: return null
        val expiry = prefs.getLong(EXPIRES_AT, 0L)
        if (!prefs.getBoolean(APPROVED, false) || System.currentTimeMillis() >= expiry) {
            stop(context)
            return null
        }
        return Session(id, expiry)
    }

    fun stop(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(SESSION_ID).remove(EXPIRES_AT).putBoolean(APPROVED, false).apply()
    }
}
