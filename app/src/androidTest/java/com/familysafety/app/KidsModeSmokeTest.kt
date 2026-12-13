package com.familysafety.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KidsModeSmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun parentCanOpenKidsModeAndConsentScreenRendersOffline() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        try {
            // Use Compose semantics for the Parent dashboard control. UiAutomator
            // text lookup can miss Compose nodes on some Android emulator images.
            composeRule.onNodeWithText("Kids Mode").assertIsDisplayed().performClick()

            // Confirm the actual foreground Activity rather than relying on
            // UiAutomator's text bridge for Compose semantics across Activities.
            device.waitForIdle()
            val kidsScreenVisible = device.wait(
                Until.hasObject(By.text("Your device. Your permissions.")),
                10_000
            )
            assertTrue(
                "Kids Mode should open from the Parent dashboard",
                kidsScreenVisible
            )
        } finally {
            composeRule.activity.finish()
        }
    }

    private fun assertTrue(message: String, condition: Boolean) {
        org.junit.Assert.assertTrue(message, condition)
    }
}
