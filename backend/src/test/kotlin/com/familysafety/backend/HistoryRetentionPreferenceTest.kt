package com.familysafety.backend

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryRetentionPreferenceTest {
    @Test fun acceptsOneTwoThreeAndSevenDayRetention() {
        listOf(24, 48, 72, 168).forEach { assertTrue(isSupportedHistoryRetentionHours(it)) }
    }

    @Test fun rejectsUnsupportedRetentionPeriods() {
        listOf(0, 12, 36, 96, 169, 720).forEach { assertFalse(isSupportedHistoryRetentionHours(it)) }
    }
}
