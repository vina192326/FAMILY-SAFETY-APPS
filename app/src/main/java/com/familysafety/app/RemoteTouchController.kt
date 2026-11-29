package com.familysafety.app

import android.content.Context

/**
 * Deliberately does not inject taps, swipes, keystrokes or accessibility gestures.
 * Only narrowly-scoped session lifecycle requests are accepted.
 */
internal class RemoteTouchController(private val context: Context) {
    enum class Command { END_VISIBLE_SESSION, REQUEST_CHILD_CHECK_IN }

    fun handle(command: Command): Boolean {
        if (TouchSessionManager.active(context) == null) return false
        return when (command) {
            Command.END_VISIBLE_SESSION -> { TouchSessionManager.stop(context); true }
            // A check-in is never sent automatically; the child must press the in-app Check-In button.
            Command.REQUEST_CHILD_CHECK_IN -> false
        }
    }
}
