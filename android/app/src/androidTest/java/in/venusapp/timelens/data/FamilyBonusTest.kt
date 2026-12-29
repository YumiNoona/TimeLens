package `in`.venusapp.timelens.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import `in`.venusapp.timelens.domain.SharedBudget
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class FamilyBonusTest {
    @Test fun remoteBonusChangesOnlyTodaysTarget() {
        val context = object: ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("family_test_$name", mode)
        }
        val store = context.getSharedPreferences("family", 0)
        try {
            val settings = Preferences(context)
            val music = SharedBudget(name="Music", phone=false, packages=setOf("music"), minutes=180)
            settings.budgets = listOf(SharedBudget(), music)
            val today = LocalDate.now()
            val id = "$today/${music.id}"
            store.edit().putInt("${today.minusDays(1)}/${music.id}", 15).commit()
            assertEquals(180, settings.effectiveBudgets.last().minutes)
            store.edit().putInt(id, 30).commit()
            assertEquals(listOf(120,210), settings.effectiveBudgets.map { it.minutes })
            assertEquals(180, settings.budgets.last().minutes)
            store.edit().putInt(id, -1).commit()
            assertFalse(settings.effectiveBudgets.last().enabled)
            assertTrue(settings.budgets.last().enabled)
            store.edit().putInt(id, 0).commit()
            assertEquals(settings.budgets, settings.effectiveBudgets)
        } finally {
            store.edit().clear().commit()
            context.getSharedPreferences("timelens", 0).edit().clear().commit()
        }
    }
}
