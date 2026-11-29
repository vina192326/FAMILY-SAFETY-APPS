package com.familysafety.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KidsModeSmokeTest {
    @Test
    fun parentCanOpenKidsModeAndConsentScreenRendersOffline() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            assertTrue(
                "Parent dashboard should render its Kids Mode entry",
                device.wait(Until.hasObject(By.text("Kids Mode")), 10_000)
            )
            device.findObject(By.text("Kids Mode")).click()
            assertTrue(
                "Kids Mode should render its child-controlled privacy introduction",
                device.wait(Until.hasObject(By.text("Your device. Your permissions.")), 10_000)
            )
            assertTrue(
                "Kids Mode should render the safety check-in section",
                device.hasObject(By.text("Safety Check-In"))
            )
            device.swipe(
                device.displayWidth / 2,
                device.displayHeight * 3 / 4,
                device.displayWidth / 2,
                device.displayHeight / 4,
                8
            )
            assertTrue(
                "Kids Mode should render the 20-step permission setup after scrolling",
                device.wait(Until.hasObject(By.text("20-step permission setup")), 5_000)
            )
        } finally {
            scenario.close()
        }
    }
}
