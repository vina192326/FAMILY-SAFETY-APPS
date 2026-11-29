package com.familysafety.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager

/**
 * Screen capture requires the Android system MediaProjection consent dialog on the Kids device.
 * This helper never starts capture from a background/remote command.
 */
internal class ScreenSharingManager(private val context: Context) {
    fun consentIntent(): Intent =
        (context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager)
            .createScreenCaptureIntent()

    fun startAfterLocalConsent(resultCode: Int, data: Intent): MediaProjection {
        require(resultCode == Activity.RESULT_OK) { "Screen sharing was not approved on this device" }
        check(TouchSessionManager.active(context) != null) { "No active, locally approved session" }
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        return manager.getMediaProjection(resultCode, data)
            ?: error("Android did not grant a screen-capture session")
    }
}
