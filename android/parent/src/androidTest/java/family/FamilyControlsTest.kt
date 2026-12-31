package family

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class FamilyControlsTest {
    @get:Rule val ui = createComposeRule()

    @Test fun codeProofExpiryAndRenewal() {
        val step = mutableStateOf(0)
        ui.setContent {
            PairingPanel("Phone", if (step.value == 1) "123456" else "AB123",
                if (step.value == 2) 0 else 150, step.value == 1) { step.value = 0 }
        }
        ui.onNodeWithText("Connect Phone").assertIsDisplayed()
        step.value = 1
        ui.onNodeWithText("Compare the numbers").assertIsDisplayed()
        step.value = 2
        ui.onNodeWithText("Pairing code expired").assertIsDisplayed()
        ui.onNodeWithText("New code").performClick()
        ui.onNodeWithText("Connect Phone").assertIsDisplayed()
    }

    @Test fun siblingDisconnectAndReturn() {
        val selected = mutableStateOf("Phone")
        val now = mutableStateOf(100000L)
        val reports = mutableStateOf(mapOf("Phone" to JSONObject().put("at",100000)))
        ui.setContent {
            ProfileStrip(listOf("Phone","Tablet"),selected.value,reports.value,now.value,{it}) {selected.value=it}
        }
        ui.onNodeWithText("Waiting for phone").assertExists()
        ui.onNodeWithText("Connected").assertExists()
        ui.onNodeWithText("Tablet").performClick()
        ui.runOnIdle { assertEquals("Tablet",selected.value) }
        now.value += 61000
        ui.onNodeWithText("Last seen",substring=true).assertExists()
        reports.value = listOf("Phone","Tablet").associateWith { JSONObject().put("at",now.value) }
        ui.onAllNodesWithText("Connected").assertCountEquals(2)
        ui.onNodeWithText("Last seen",substring=true).assertDoesNotExist()
    }

    @Test fun sharedMapKeepsOfflinePinAndHonorsStoppedSharing() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val ids = listOf("fixture-A","fixture-B")
        val now = 200000L
        fun report(at:Long,lat:Double) = JSONObject().put("at",at).put("location",true)
            .put("fix",JSONObject().put("lat",lat).put("lon",10.0).put("at",at).put("accuracy",5))
        val phone = report(now,10.0)
        val tablet = report(now,10.01)
        val second = mutableStateOf(tablet)
        val prefs = context.pair(ids.last())
        prefs.edit().putString("lastFix",tablet.getJSONObject("fix").toString()).commit()
        try {
            ui.setContent {
                androidx.compose.foundation.layout.Column {
                    FamilyOverview(ids,ids.first(),mapOf(ids.first() to phone, ids.last() to second.value),now,{it},{})
                }
            }
            ui.onNodeWithText("2 live").assertExists()
            second.value = report(now-120000,10.01)
            ui.onNodeWithText("1 live").assertExists()
            ui.onNodeWithText("Last known",substring=true).assertExists()
            second.value = tablet
            ui.onNodeWithText("2 live").assertExists()
            second.value = JSONObject().put("location",false)
            ui.onNodeWithText("Location sharing off").assertExists()
            ui.onNodeWithText("Last known",substring=true).assertDoesNotExist()
        } finally {
            prefs.edit().remove("lastFix").commit()
        }
    }

    @Test fun bothPinsFitEvenAcrossDateLine() {
        val pins = listOf(Position(1, 10.0, 179.99, 5), Position(2, 10.01, -179.99, 5))
        val frame = Frame.fit(pins)
        check(frame.zoom > 8)
        for (pin in pins) {
            val dx = Frame.near(Frame.x(pin), frame.x) - frame.x
            val dy = Frame.y(pin) - frame.y
            check(maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) * (1 shl frame.zoom) <= .37)
        }
    }

    @Test fun schoolStayExcludesOfflineGapAndClipsToSelectedDay() {
        val school = Position(0, 10.0, 10.0, 5)
        val route = listOf(0L, 600000L, 2400000L, 3000000L).map { school.copy(at=it) }
        val visits = Journey.visits(route, listOf(Landmark("School", school, 100)), 60000, 2900000)
        assertEquals(listOf("School","School"), visits.map { it.label })
        assertEquals(listOf(540000L,500000L), visits.map { it.end - it.start })
    }

    @Test fun bottomNavigation() = tabs(false)
    @Test fun tabletNavigation() = tabs(true)
    private fun tabs(rail:Boolean) {
        val current = mutableStateOf(0)
        ui.setContent { JudgeTabs(current.value,rail) { current.value=it } }
        listOf("Map","Limits","Usage","Manage").forEachIndexed { i,label ->
            ui.onNodeWithText(label).performClick()
            ui.runOnIdle { assertEquals(i,current.value) }
        }
    }
}
