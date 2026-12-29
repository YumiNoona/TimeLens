package `in`.venusapp.timelens.domain

import org.junit.Assert.*
import org.junit.Test

class PlaybackTest {
    private val group = SharedBudget(phone = false, packages = setOf("music", "video"),
        countPlayback = true, minutes = 180)
    private val hour = 3600000L
    private val window = 0L until 24 * hour
    private val visible = listOf(Session("video", 0, hour), Session("music", hour, 2 * hour))
    private val media = listOf(Session("video", 0, hour + 10), Session("music", hour, 3 * hour),
        Session("other", 0, 6 * hour))

    @Test fun threeHoursOfPlaybackWithTwoHoursVisible() {
        val total = group.total(visible, media, window)
        assertEquals(3 * hour, total)
        assertTrue(group.decision(total, 3 * hour).blocked)
        assertFalse(group.decision(total - 1, 3 * hour - 1).blocked)
        assertEquals(2 * hour, SharedBudget().total(visible, media, window))
        assertEquals(2 * hour, group.copy(countPlayback = false).total(visible, media, window))
    }

    @Test fun scheduledPlaybackExcludesPausesAndOtherApps() {
        val rows = listOf(Session("music", 90, 180), Session("music", 210, 300),
            Session("other", 0, 300), Session("video", 80, 120))
        assertEquals(120L, group.total(emptyList(), rows, 100L until 250L))
        assertEquals(0L, SharedBudget().total(emptyList(), rows, window))
    }
}
