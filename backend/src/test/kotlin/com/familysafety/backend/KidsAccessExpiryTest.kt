package com.familysafety.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant

class KidsAccessExpiryTest {
    private val start = Instant.parse("2026-01-31T12:30:00Z")

    @Test fun hourAndDayDurationsUseExactElapsedSeconds() {
        assertEquals(start.plusSeconds(3600), accessExpiry("1H", start))
        assertEquals(start.plusSeconds(7200), accessExpiry("2H", start))
        assertEquals(start.plusSeconds(86400), accessExpiry("1D", start))
        assertEquals(start.plusSeconds(604800), accessExpiry("7D", start))
    }

    @Test fun monthDurationsUseUtcCalendarArithmeticAndClampMonthEnd() {
        assertEquals(Instant.parse("2026-02-28T12:30:00Z"), accessExpiry("1M", start))
        assertEquals(Instant.parse("2026-03-31T12:30:00Z"), accessExpiry("2M", start))
        assertEquals(Instant.parse("2026-07-31T12:30:00Z"), accessExpiry("6M", start))
    }

    @Test fun yearDurationsUseUtcCalendarArithmetic() {
        assertEquals(Instant.parse("2027-01-31T12:30:00Z"), accessExpiry("1Y", start))
        assertEquals(Instant.parse("2028-01-31T12:30:00Z"), accessExpiry("2Y", start))
        val leapDay = Instant.parse("2024-02-29T08:00:00Z")
        assertEquals(Instant.parse("2025-02-28T08:00:00Z"), accessExpiry("1Y", leapDay))
    }

    @Test fun everySupportedFiniteDurationProducesAnExpiry() {
        listOf("1H", "2H", "6H", "12H", "1D", "2D", "7D",
            "1M", "2M", "3M", "6M", "1Y", "2Y").forEach { code ->
            assertNotNull("Expected expiry for $code", accessExpiry(code, start))
        }
    }

    @Test fun lifetimeHasNoScheduledExpiry() {
        assertNull(accessExpiry("LIFETIME", start))
    }

    @Test fun unsupportedDurationIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { accessExpiry("FOREVER", start) }
    }
}
