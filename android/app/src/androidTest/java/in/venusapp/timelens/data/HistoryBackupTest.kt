package `in`.venusapp.timelens.data

import androidx.test.platform.app.InstrumentationRegistry
import `in`.venusapp.timelens.domain.*
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class HistoryBackupTest {
    @Test fun restoreTwiceAndRejectCorruption() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = Preferences(context)
        val backup = HistoryBackup(context)
        val now = System.currentTimeMillis() - 2000
        val row = Session("fixture.app", now - 60000, now)
        val budget = SharedBudget(phone = false, packages = setOf(row.app), strength = Strength.Medium)
        prefs.budgets = listOf(budget)
        assertEquals(listOf(budget), Preferences(context).budgets)
        prefs.budgets = emptyList()
        val output = ByteArrayOutputStream()
        ActivityStore(context).use { store ->
            store.clear()
            store.restore(listOf(row))
            store.signal(Signal(now - 2000, now - 1000, row.app, 5))
            store.signal(Signal(now - 1000, now, row.app, 5))
            store.recordTap(now - 500, row.app)
            store.recordBlock(row.app, now, "limit")
            store.recordFocus(now - 1000, now, true)
            SiteStore(context).use { it.clear(); it.observe("example.org", now - 1000, now) }
            backup.write(output, prefs)
            store.clear()
            SiteStore(context).use { it.clear() }
            val bytes = output.toByteArray()
            assertTrue(runCatching { backup.restoreStream(bytes.copyOf(bytes.size - 6).inputStream(), prefs) }.isFailure)
            assertTrue(store.read(row.start, now).isEmpty())
            repeat(2) { backup.restoreStream(bytes.inputStream(), prefs) }
            UsageRepository(context, prefs).use { it.forceArchive() }
            assertEquals(listOf(row), store.read(row.start, now))
            assertEquals(listOf(Signal(now - 2000, now, row.app, 5)),store.signals(row.start,now))
            assertEquals(1, store.taps(row.start, now).size)
            assertEquals(1 to 1, store.dailyCounts(row.start, now + 1))
            assertEquals(1, SiteStore(context).use { it.read(row.start, now).size })
            store.clear()
            SiteStore(context).use { it.clear() }
        }
    }
}
