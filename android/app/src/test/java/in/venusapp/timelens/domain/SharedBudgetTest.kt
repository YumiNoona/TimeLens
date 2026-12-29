package `in`.venusapp.timelens.domain

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class SharedBudgetTest {
    @Test fun combinedAndPhoneLimits() {
        val noon = ZonedDateTime.parse("2026-12-28T12:00:00+05:30")
        val now = noon.toInstant().toEpochMilli()
        val phone = SharedBudget(packages = setOf("maps"), start = 600, end = 780, days = setOf(1))
        val group = phone.copy(phone = false, packages = setOf("video", "chat"))
        val window = phone.window(noon)!!
        val visits = listOf(Session("video", now - 9_000_000, now - 3_600_000),
            Session("maps", now - 3_600_000, now - 600_000), Session("chat", now - 600_000, now),
            Session("other", now, now + 9_000_000))
        assertEquals(7_800_000L, phone.used(visits, window))
        assertEquals(4_200_000L, group.used(visits, window))
        assertNull(phone.window(noon.plusHours(1)))
        assertNull(phone.window(noon.plusDays(1)))
        assertNull(phone.copy(enabled = false).window(noon))
    }

    @Test fun thresholdAndBreaks() {
        for (level in Strength.entries) {
            val b = SharedBudget(strength = level, breakUntil = 5000)
            assertFalse(b.decision(7_199_999, 5000).blocked)
            assertTrue(b.decision(7_200_000, 5000).blocked)
            assertTrue(b.decision(null, 5000).blocked)
            assertEquals(level == Strength.Strict, b.decision(7_200_000, 4000).blocked)
        }
    }

    @Test fun localMidnightReset() {
        val day = ZonedDateTime.parse("2026-03-08T12:00:00-04:00[America/New_York]")
        val b = SharedBudget()
        val window = b.window(day)!!
        assertEquals(23 * 3600000L, window.last - window.first + 1)
        assertEquals(window.last + 1, b.window(day.plusDays(1))!!.first)
    }
}
