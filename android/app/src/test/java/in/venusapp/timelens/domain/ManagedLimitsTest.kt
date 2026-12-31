package `in`.venusapp.timelens.domain

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class ManagedLimitsTest {
    private val now = ZonedDateTime.parse("2026-10-26T10:00:00+05:30[Asia/Kolkata]")
    private val phone = SharedBudget(id = "phone", minutes = 120, packages = setOf("allowed"))
    private val music = SharedBudget(id = "music", phone = false, packages = setOf("player"),
        minutes = 180, continueAfterPhone = true)
    private fun targets(rules: List<SharedBudget>, usage: Map<String, Long>) =
        ManagedLimits.targets(setOf("player", "game", "bank", "allowed"), setOf("bank"), rules, usage, now)

    @Test fun phoneProtectsExceptionsAndBanks() {
        assertEquals(setOf("game", "player"), targets(listOf(phone), mapOf("phone" to 7200000L)))
        assertTrue(targets(listOf(phone), mapOf("phone" to 7199999L)).isEmpty())
    }
    @Test fun groupCanContinueAndExpireIndependently() {
        val rules = listOf(phone, music)
        assertEquals(setOf("game"), targets(rules, mapOf("phone" to 7200000L, "music" to 7200000L)))
        assertEquals(setOf("game", "player"), targets(rules, mapOf("phone" to 7200000L, "music" to 10800000L)))
        assertEquals(setOf("player"), targets(listOf(music), mapOf("music" to 10800000L)))
    }
    @Test fun missingUsageDisabledExpiredAndBreakRelease() {
        assertTrue(targets(listOf(phone), emptyMap()).isEmpty())
        val spent = mapOf("phone" to 7200000L)
        for (rule in listOf(phone.copy(enabled = false), phone.copy(end = 600),
            phone.copy(strength = Strength.Normal, breakUntil = now.toInstant().toEpochMilli() + 5000))) {
            assertTrue(targets(listOf(rule), spent).isEmpty())
        }
    }
}
