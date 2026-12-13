package com.familysafety.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnerParentAccessPolicyTest {
    @Test fun ownerControlsExactlyTwentyIndependentParentFeatures() {
        assertEquals(20, ownerManagedParentFeatures.size)
        assertTrue(ownerManagedParentFeatures.containsAll(listOf(
            "PAIRING", "PLANS_PAYMENTS", "LIVE_LOCATION", "LOCATION_HISTORY", "APP_USAGE",
            "DEVICE_STATUS", "SAFETY_ALERTS", "DEVICE_MANAGEMENT", "SUPPORT",
            "MULTI_DEVICE_LINKING", "MULTIPLE_KIDS_MANAGEMENT", "BACKGROUND_SYNC",
            "DEVICE_REPORTS", "DEVICE_ACTIVITY_HISTORY", "PERMISSION_CENTER",
            "FAMILY_DATA_DASHBOARD", "SAFE_PLACES_GEOFENCE", "ROUTINES_SCREEN_TIME",
            "DATA_EXPORT", "GUARDIAN_MANAGEMENT"
        )))
    }

    @Test fun accountStatesIncludeActiveSuspendBlacklistAndDelete() {
        assertEquals(setOf("ACTIVE", "SUSPENDED", "BLOCKED", "BLACKLISTED", "DELETED"), ownerParentAccountStatuses)
    }

    @Test fun blacklistBlockAndDeleteRequireExplicitConfirmation() {
        assertTrue(ownerParentStatusRequiresConfirmation("BLACKLISTED"))
        assertTrue(ownerParentStatusRequiresConfirmation("BLOCKED"))
        assertTrue(ownerParentStatusRequiresConfirmation("DELETED"))
        assertFalse(ownerParentStatusRequiresConfirmation("SUSPENDED"))
        assertFalse(ownerParentStatusRequiresConfirmation("ACTIVE"))
    }
}
