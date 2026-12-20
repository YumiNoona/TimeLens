package `in`.venusapp.timelens.data

import androidx.test.platform.app.InstrumentationRegistry
import `in`.venusapp.timelens.domain.Session
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DailyReportTest {
    @Test fun separateWebsiteActivityAndEscapeHtml() {
        val date = LocalDate.of(2026, 1, 4)
        val zone = ZoneId.of("Asia/Kolkata")
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val rows = listOf(Session("test.app", start, start + 60000))
        val day = DayUsage(date, rows, listOf(AppUsage("test.app", "<script>&", 60000, 1, "Test", 0)), true)
        val report = DailyReport(day, listOf(Session("example.com", start, start + 30000)), 3, 2, zone)
        val json = report.render(ReportFormat.JSON)
        val info = JSONObject(json)
        assertEquals(60000L, info.getLong("appMilliseconds"))
        assertEquals(30000L, info.getLong("websiteMilliseconds"))
        assertEquals(60000L, info.getJSONArray("appHourlyMilliseconds").getLong(0))
        assertEquals("example.com", info.getJSONArray("websiteSessions").getJSONObject(0).getString("domain"))
        assertEquals(3, info.getInt("blocks"))
        assertEquals(2, info.getInt("completedFocusSessions"))
        assertEquals(rows, Import.parse(json, start + 120000))
        val html = report.render(ReportFormat.HTML)
        assertTrue(html.contains("example.com"))
        assertTrue(html.contains("&lt;script&gt;&amp;"))
        assertFalse(html.contains("<script>"))
    }

    @Test fun missedDaysAreBoundedAndTodayIsNeverExported() {
        val today = LocalDate.of(2026, 1, 1)
        assertTrue(DailyReports.dueDates(null, today, 365).isEmpty())
        assertTrue(DailyReports.dueDates(today, today, 365).isEmpty())
        val dates = DailyReports.dueDates(today.minusDays(9), today, 7)
        assertEquals(6, dates.size)
        assertEquals(today.minusDays(1), dates.last())
        assertEquals(today.minusDays(6), dates.first())
    }

    @Test fun appLockFailuresSurviveNewInstancesAndBlockingPinIsIndependent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = Preferences(context)
        val blocking = prefs.pinHash
        val lock = AppLock(context)
        assertFalse(lock.enabled)
        try {
            lock.set("1357")
            repeat(5) { assertFalse(AppLock(context).verify("2222")) }
            assertTrue(lock.retryAt > System.currentTimeMillis())
            assertFalse(lock.verify("1357"))
            assertEquals(blocking, prefs.pinHash)
        } finally { lock.set(null) }
    }
}
