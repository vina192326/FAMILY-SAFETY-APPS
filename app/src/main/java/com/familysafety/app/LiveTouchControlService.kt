package com.familysafety.app

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Session lifecycle endpoint only. Android screen sharing is initiated via the visible
 * MediaProjection consent flow; arbitrary remote touch injection is intentionally unsupported.
 */
internal class LiveTouchControlService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> TouchSessionManager.stop(this)
            ACTION_START -> {
                // A session must already have been approved in the Kids UI.
                if (TouchSessionManager.active(this) == null) stopSelf(startId)
            }
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.familysafety.app.LIVE_SESSION_START"
        const val ACTION_STOP = "com.familysafety.app.LIVE_SESSION_STOP"
    }
}
