package `in`.venusapp.timelens.data

import android.content.Context
import android.content.ContextWrapper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.platform.app.InstrumentationRegistry
import `in`.venusapp.timelens.domain.SharedBudget
import family.Approval
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class FamilyBonusTest {
    @Test fun androidKeystoreGrantChangesOnlyTodaysTarget() {
        val context = object: ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("family_test_$name", mode)
        }
        val store = context.getSharedPreferences("family", 0)
        val alias = "test-family-key"
        try {
            val key = KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256).build())
            }.generateKeyPair()
            val now = System.currentTimeMillis()
            val token = Approval.issue(key.private, Approval.Bonus(now, "Music", 30))
            val grant = Approval.verify(Approval.pairing(key.public), token, now, 0)
            val settings = Preferences(context)
            val music = SharedBudget(name="Music", phone=false, packages=setOf("music"), minutes=180)
            settings.budgets = listOf(SharedBudget(), music)
            val today = LocalDate.now()
            val id = "$today/${music.id}"
            store.edit().putInt("${today.minusDays(1)}/${music.id}", 15).commit()
            assertEquals(180, settings.effectiveBudgets.last().minutes)
            store.edit().putInt(id, grant.minutes).commit()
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
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        }
    }
}
