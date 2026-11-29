package com.familysafety.backend

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionDurationTest {
    @Test fun acceptsAllRequestedDurations() {
        assertTrue(validPlanDuration(1, "HOURS"))
        assertTrue(validPlanDuration(2, "HOURS"))
        assertTrue(validPlanDuration(6, "HOURS"))
        assertTrue(validPlanDuration(12, "HOURS"))
        assertTrue(validPlanDuration(24, "HOURS"))
        assertTrue(validPlanDuration(2, "DAYS"))
        assertTrue(validPlanDuration(7, "DAYS"))
        assertTrue(validPlanDuration(15, "DAYS"))
        assertTrue(validPlanDuration(30, "DAYS"))
        assertTrue(validPlanDuration(3, "MONTHS"))
        assertTrue(validPlanDuration(6, "MONTHS"))
        assertTrue(validPlanDuration(9, "MONTHS"))
        assertTrue(validPlanDuration(18, "MONTHS"))
        assertTrue(validPlanDuration(1, "YEARS"))
        assertTrue(validPlanDuration(2, "YEARS"))
        assertTrue(validPlanDuration(60, "MINUTES"))
    }

    @Test fun rejectsDurationsOutsideOneHourToTwoYears() {
        assertFalse(validPlanDuration(59, "MINUTES"))
        assertFalse(validPlanDuration(0, "HOURS"))
        assertFalse(validPlanDuration(3, "YEARS"))
        assertFalse(validPlanDuration(731, "DAYS"))
        assertFalse(validPlanDuration(25, "MONTHS"))
        assertFalse(validPlanDuration(1, "WEEKS"))
    }
}
