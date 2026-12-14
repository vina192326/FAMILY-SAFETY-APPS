package com.familysafety.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

class KidsModeScreenSmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<KidsModeActivity>()

    @Test
    fun kidsConsentSafetyAndPermissionSectionsRender() {
        composeRule.onNodeWithText("Your device. Your permissions.").assertIsDisplayed()
        composeRule.onNodeWithText("Connected Parent devices").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Safety Check-In", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("20-step permission setup", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
    }
}
