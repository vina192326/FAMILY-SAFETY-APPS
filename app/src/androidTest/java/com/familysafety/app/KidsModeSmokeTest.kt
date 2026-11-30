package com.familysafety.app

import android.app.Activity
import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class KidsModeSmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun parentCanOpenKidsModeFromDashboard() {
        val openedKidsMode = CountDownLatch(1)
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: android.os.Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) {
                if (activity is KidsModeActivity) openedKidsMode.countDown()
            }
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }

        val application = composeRule.activity.application
        application.registerActivityLifecycleCallbacks(callbacks)
        try {
            composeRule.onNodeWithText("Kids Mode").assertIsDisplayed().performClick()
            assertTrue(
                "Tapping Kids Mode from Parent dashboard should launch KidsModeActivity",
                openedKidsMode.await(10, TimeUnit.SECONDS)
            )
        } finally {
            application.unregisterActivityLifecycleCallbacks(callbacks)
            composeRule.activity.finish()
        }
    }
}
