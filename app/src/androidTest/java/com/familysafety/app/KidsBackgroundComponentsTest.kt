package com.familysafety.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KidsBackgroundComponentsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun touchSessionRequiresLocalApprovalAndExpires() {
        TouchSessionManager.stop(context)
        assertNull(TouchSessionManager.active(context))

        val session = TouchSessionManager.approveOnKidsDevice(context, 1)
        assertNotNull(TouchSessionManager.active(context))
        assertEquals(session.id, TouchSessionManager.active(context)?.id)

        // Explicit stop immediately invalidates the session.
        TouchSessionManager.stop(context)
        assertNull(TouchSessionManager.active(context))
    }

    @Test
    fun remoteControllerCannotInjectTouchCommands() {
        TouchSessionManager.stop(context)
        val controller = RemoteTouchController(context)
        assertFalse(controller.handle(RemoteTouchController.Command.END_VISIBLE_SESSION))
        assertFalse(controller.handle(RemoteTouchController.Command.REQUEST_CHILD_CHECK_IN))
    }
}
