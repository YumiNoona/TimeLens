package `in`.venusapp.timelens.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import `in`.venusapp.timelens.MainActivity
import org.junit.Rule
import org.junit.Test

class PermissionSettingsTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun websiteTrackingRequiresConsentAndOnlineBackupStartsOff() {
        compose.onNodeWithContentDescription("Block", useUnmergedTree = true).performClick()
        compose.onNodeWithContentDescription("Block settings").performClick()
        compose.onNodeWithTag("switch-Website tracking").performScrollTo().performClick()
        compose.onNodeWithText("Track website visits?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("switch-Website tracking").assertIsOff()
        compose.onNodeWithContentDescription("Settings", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Online backup").performScrollTo().performClick()
        compose.onNodeWithText("Set up online backup").assertExists()
        compose.onNodeWithText("Set up online backup").performScrollTo().performClick()
        compose.onNodeWithText("Connect private GitHub storage").assertExists()
        compose.onNodeWithText("Agree & enable backup").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
    }
}
