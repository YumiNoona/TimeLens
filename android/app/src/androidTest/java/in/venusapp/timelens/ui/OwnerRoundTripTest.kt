package `in`.venusapp.timelens.ui

import android.os.Build
import android.content.Intent
import `in`.venusapp.timelens.domain.SharedBudget
import `in`.venusapp.timelens.platform.DashboardService
import `in`.venusapp.timelens.platform.ManagedApps
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import `in`.venusapp.timelens.data.Preferences
import `in`.venusapp.timelens.domain.PinSecurity
import `in`.venusapp.timelens.platform.RemovalProtection
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Explicitly gated. Run only on an isolated, unowned emulator with a temporary data image. */
class OwnerRoundTripTest {
    @get:Rule val compose = createComposeRule()

    @Test fun setupAndRelease() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ownerTest") == "temporary-emulator")
        assumeTrue(Build.HARDWARE.startsWith("ranchu") || Build.HARDWARE.startsWith("goldfish"))
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = Preferences(c)
        val controller = RemovalProtection(c)
        check(!controller.status().managed && prefs.pinHash.isEmpty())
        val marker = java.io.File(c.filesDir, "owner-test-marker")
        val sample = java.util.UUID.randomUUID().toString()
        marker.writeText(sample)
        val pin = java.security.SecureRandom().nextInt(900000).plus(100000).toString()
        val hash = PinSecurity.hash(pin)
        prefs.pinHash = hash
        var status by mutableStateOf(controller.status())
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OwnerPanel(prefs, status) { status = controller.status() }
                }
            }
        }
        fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
        fun submit(value: String) {
            compose.onNode(hasSetTextAction()).performTextReplacement(value)
            compose.onNodeWithText("Unlock").performClick()
        }
        fun seen(text: String) = compose.waitUntil(15000) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        tap("Set up with a PC")
        submit("000000")
        seen("Incorrect PIN")
        submit(pin)
        seen("Ready for")
        // Only the PC helper invokes Android's provisioning command.
        compose.waitUntil(120000) { controller.status().deviceOwner }
        assertEquals(sample, marker.readText())
        assertEquals(hash, prefs.pinHash)
        val before = prefs.budgets
        val rule = SharedBudget(name = "Test allowance", minutes = 1)
        val sampleApp = "com.android.chrome"
        prefs.budgets = listOf(rule)
        c.startForegroundService(Intent(c, DashboardService::class.java))
        compose.waitUntil(10000) { DashboardService.running }
        ManagedApps.select(c, setOf(sampleApp, c.packageName, "com.android.settings"))
        compose.waitUntil(15000) { c.packageManager.isPackageSuspended(sampleApp) }
        assertFalse(c.packageManager.isPackageSuspended(c.packageName))
        assertFalse(c.packageManager.isPackageSuspended("com.android.settings"))
        controller.setManagedBlock(true)
        controller.restrictInstalls(true)
        check(controller.status().uninstallBlocked && controller.status().installsBlocked)
        tap("Refresh owner status")
        seen("Remove Device Owner")
        tap("Remove Device Owner")
        compose.onNodeWithText("Continue to PIN").performClick()
        submit("000000")
        seen("Incorrect PIN")
        assertTrue(controller.status().deviceOwner)
        submit(pin)
        seen("Device Owner removed")
        assertFalse(controller.status().deviceOwner)
        assertFalse(c.packageManager.isPackageSuspended(sampleApp))
        assertTrue(ManagedApps.selected(c).isEmpty())
        assertEquals(rule.id, prefs.budgets.single().id)
        prefs.budgets = before
        assertEquals(sample, marker.readText())
        assertEquals(hash, prefs.pinHash)
        prefs.pinHash = ""
        marker.delete()
    }
}
