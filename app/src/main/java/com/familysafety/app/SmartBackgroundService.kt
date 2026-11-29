package com.familysafety.app

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Short-lived bootstrap only. Durable work is delegated to WorkManager rather than keeping
 * an invisible permanent process alive; Android controls scheduling and may defer background work.
 */
internal class SmartBackgroundService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        BackgroundMonitoringWorker.schedule(applicationContext)
        BackgroundMonitoringWorker.runWhenConnected(applicationContext)
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
