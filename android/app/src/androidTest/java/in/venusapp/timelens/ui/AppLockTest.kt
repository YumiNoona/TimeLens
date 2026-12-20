package `in`.venusapp.timelens.ui

import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import `in`.venusapp.timelens.MainActivity
import `in`.venusapp.timelens.data.AppLock
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AppLockTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun awaitText(text: String) {
        compose.waitUntil(20_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun submit(pin: String) {
        compose.onNode(hasSetTextAction()).performTextInput(pin)
        compose.onNodeWithText("Unlock").performClick()
    }

    @Test fun pinGuardsStartupAndBackgroundAndReturnsToPreviousScreen() {
        val lock = AppLock(compose.activity)
        assertFalse(lock.enabled)
        try {
            compose.onNodeWithContentDescription("Settings").performClick()
            compose.onNodeWithText("App lock").performClick()
            compose.onNodeWithText("Set app PIN").performClick()
            compose.onAllNodes(hasSetTextAction())[0].performTextInput("6381")
            compose.onAllNodes(hasSetTextAction())[1].performTextInput("6381")
            compose.onNodeWithText("Save & lock").performScrollTo().performClick()
            awaitText("Unlock TimeLens")
            compose.onNodeWithTag("page-4").assertDoesNotExist()
            compose.runOnUiThread {
                assertTrue(compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            }
            submit("1111")
            awaitText("Incorrect app PIN. Try again.")
            submit("6381")
            awaitText("Change app PIN")
            compose.onNodeWithContentDescription("Back to settings").performClick()
            compose.onNodeWithText("Daily reports").performClick()
            compose.onNodeWithText("Save a daily summary").assertExists()
            val scenario = compose.activityRule.scenario
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            awaitText("Unlock TimeLens")
            compose.onNodeWithText("Save a daily summary").assertDoesNotExist()
            submit("6381")
            awaitText("Save a daily summary")
            scenario.recreate()
            awaitText("Unlock TimeLens")
            compose.onNodeWithText("Save a daily summary").assertDoesNotExist()
        } finally { lock.set(null) }
    }
}
