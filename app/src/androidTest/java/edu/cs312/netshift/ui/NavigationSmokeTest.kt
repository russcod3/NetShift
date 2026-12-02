package edu.cs312.netshift.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun enterMain() {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Get started").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText("Connection overview").fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodesWithText("Get started").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("Get started").performClick()
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Connection overview").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun navigationShowsHonestEmptyStatesWithoutStartingTrafficOrTracking() {
        enterMain()
        compose.onNodeWithText("Connection overview").assertIsDisplayed()
        compose.onNodeWithText("Test").performClick()
        compose.onNodeWithText("Start test").assertIsNotEnabled()
        compose.onNodeWithText("History").performClick()
        compose.onNodeWithText("No saved tests").assertIsDisplayed()
        compose.onNodeWithText("Compare networks").performClick()
        compose.onNodeWithText("Compare your connections").assertIsDisplayed()
        compose.onNodeWithText("Open comparisons").performClick()
        compose.onNodeWithText("No comparison yet").assertIsDisplayed()
        compose.onNodeWithText("History").performClick()
        compose.onNodeWithText("Test history").assertIsDisplayed()
        compose.onNodeWithText("No comparison yet").assertDoesNotExist()
        compose.onNodeWithText("History").performClick()
        compose.onNodeWithText("Test history").assertIsDisplayed()
        compose.onNodeWithText("Test").performClick()
        compose.onNodeWithText("Location name").performTextInput("Navigation draft")
        compose.onNodeWithText("Test").performClick()
        compose.onNodeWithText("Location name").assertTextContains("Navigation draft")
        compose.onNodeWithText("Live").performClick()
        compose.onNodeWithText("Your test history stays on this device.").performScrollTo()
        compose.onNodeWithText("Live").performClick()
        compose.onNodeWithText("Connection overview").assertIsDisplayed()
        compose.onNodeWithText("Handoffs").performClick()
        // Never click Start here: that would start the foreground service on the test device.
        compose.onNodeWithText("Start tracking").assertIsEnabled()
        compose.onNodeWithText("Stop tracking").assertIsNotEnabled()
        compose.onNodeWithText("Tracking off").assertIsDisplayed()
        compose.onNodeWithText("Handoffs").performClick()
        compose.onNodeWithText("Handoff log").assertIsDisplayed()
        compose.onNodeWithText("Start tracking").assertIsEnabled()
        compose.onNodeWithText("Stop tracking").assertIsNotEnabled()
        compose.onNodeWithText("Tracking off").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Handoff log").assertIsDisplayed()
    }

    @Test fun resumingKeepsTheCurrentTabWithoutShowingWelcomeAgain() {
        enterMain()
        compose.onNodeWithText("History").performClick()
        compose.onNodeWithText("Test history").assertIsDisplayed()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithText("Welcome to\nNetShift").assertDoesNotExist()
        compose.onNodeWithText("Get started").assertDoesNotExist()
        compose.onNodeWithText("Test history").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Welcome to\nNetShift").assertDoesNotExist()
        compose.onNodeWithText("Test history").assertIsDisplayed()
    }
}
