package `in`.venusapp.timelens.domain

import `in`.venusapp.timelens.domain.Observation.Kind.*
import org.junit.Assert.*
import org.junit.Test

class PhoneLedgerTest {
    @Test fun phoneCountsUnlockedGapsButSkipsExceptionsAndLocks() {
        val events = listOf(
            Observation(0, UNLOCK), Observation(1, RESUME, "Home"),
            Observation(10, RESUME, "Settings"), Observation(20, RESUME, "TimeLens"),
            Observation(30, PAUSE, "TimeLens"), Observation(40, RESUME, "Map"),
            Observation(50, SCREEN_OFF), Observation(51, LOCK),
            Observation(60, SCREEN_ON), Observation(61, RESUME, "Home"),
            Observation(70, UNLOCK), Observation(80, LOCK),
            Observation(90, UNLOCK), Observation(95, SCREEN_OFF)
        )
        val rows = PhoneLedger.build(events, 5, 100)
        val phone = SharedBudget(packages = setOf("Map"))
        assertEquals(50L, phone.used(rows, 5L until 100L))
        assertEquals(20L, phone.used(rows, 25L until 75L))
        assertEquals(60L, rows.sumOf { it.milliseconds })
    }

    @Test fun rebootDoesNotChargePoweredOffTime() {
        val events = listOf(Observation(0, RESUME, "Home"), Observation(10, SHUTDOWN),
            Observation(40, STARTUP), Observation(41, LOCK), Observation(45, SCREEN_ON),
            Observation(50, UNLOCK))
        assertEquals(20L, PhoneLedger.build(events, 0, 60).sumOf { it.milliseconds })
    }

    @Test fun onlyMatchingExtendedGroupsCanOutlastPhone() {
        val phone = SharedBudget()
        val music = SharedBudget(phone = false, packages = setOf("Music"), minutes = 180, continueAfterPhone = true)
        val shorter = music.copy(id = "short", minutes = 120, continueAfterPhone = false)
        fun blocked(vararg rules: SharedBudget, minutes: Long = 120) : SharedBudget? {
            val usage = rules.associate { it.id to minutes * 60000 }
            return SharedBudget.blockingRule(rules.associateWith { it.decision(usage[it.id], 0) }, usage)
        }
        assertNull(blocked(phone, music))
        assertEquals(music, blocked(phone, music, minutes = 180))
        assertEquals(shorter, blocked(phone, music, shorter))
        assertEquals(phone, blocked(phone, music.copy(continueAfterPhone = false)))
        assertEquals(phone, blocked(phone))
        assertEquals(phone, SharedBudget.blockingRule(mapOf(phone to phone.decision(null, 0),
            music to music.decision(0, 0)), mapOf(music.id to 0L)))
    }

    @Test fun alertOnlyAtCrossing() {
        val rule = SharedBudget(alertMinutes = setOf(60, 15, 7))
        assertEquals(60, rule.nextAlert(3600001, 3600000))
        assertNull(rule.nextAlert(3600000, 3599999))
        assertEquals(15, rule.nextAlert(3600001, 899999))
        assertEquals(7, rule.nextAlert(420001, 420000))
        assertNull(rule.nextAlert(420001, 0))
    }
}
