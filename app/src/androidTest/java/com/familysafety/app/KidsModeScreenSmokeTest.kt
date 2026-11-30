package com.familysafety.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import org.junit.Rule
import org.junit.Test

class KidsModeScreenSmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<KidsModeActivity>()

    @Test
    fun kidsConsentSafetyAndPermissionSectionsRender() {
        composeRule.onNodeWithText("Your device. Your permissions.").assertIsDisplayed()
        composeRule.onNodeWithText("Safety Check-In").performScrollTo().assertIsDisplayed()

        // LazyColumn composes only visible rows. Scroll the list before querying
        // the permission section so the test does not look for an off-screen node.
        repeat(3) {
            composeRule.onRoot().performTouchInput { swipeUp() }
        }
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("20-step permission setup")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("20-step permission setup").assertIsDisplayed()
        composeRule.onNodeWithText("Start Setup — 20 steps").assertIsDisplayed()
    }
}
