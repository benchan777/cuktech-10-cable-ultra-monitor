package app.cuktech

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp")
class UiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test
    fun recordingSettings() {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Background recording").assertIsDisplayed()
        ui.onNodeWithText("Stopped").assertExists()
        ui.onNodeWithText("Stop recording").assertIsNotEnabled()
        val background = ui.onNodeWithContentDescription("Keep recording in background")
        val removal = ui.onNodeWithContentDescription("Stop when removed from Recents")
        removal.assertIsOff().performClick()
        background.assertIsOn().performClick()
        removal.assertIsNotEnabled()
        background.performClick()
        removal.assertIsEnabled().assertIsOn()
        ui.runOnIdle {
            ui.activity.m.radio.running = true
            ui.activity.m.changed()
        }
        ui.onNodeWithText("Stop recording").performScrollTo().assertIsEnabled().performClick()
        ui.onNodeWithText("Stopped").assertExists()
        ui.onNodeWithText("Stop recording").assertIsNotEnabled()
    }

    @Test
    fun demoFlow() {
        ui.onNodeWithText("Explore demo").performClick()
        ui.onNodeWithText("65%").assertExists()
        ui.onNodeWithText("Voltage / Current").assertIsDisplayed()
        ui.onNodeWithText("Efficiency · 5 s").assertDoesNotExist()
        ui.onNodeWithText("Cable settings").assertIsDisplayed()
        ui.onAllNodesWithText("Session energy").onLast().performScrollTo().performClick()
        ui.onNodeWithText("Efficiency · 5 s").assertExists()
        ui.onNodeWithText("Power loss · 5 s").assertExists()
        ui.onAllNodesWithText("Session energy").onLast().performClick()
        ui.onNodeWithText("5m").performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithText("Power").performScrollTo().performClick()
        ui.onNodeWithText("Accumulated energy").performClick()
        ui.onNodeWithContentDescription("Graph actions").performClick()
        ui.onNodeWithText("Export CSV").assertExists()
        ui.onNodeWithText("Reset session").performClick()
        ui.onNodeWithText("Save and reset").performClick()
        ui.onNodeWithText("Sessions").performClick()
        ui.onNodeWithText("Select all").performClick()
        ui.onNodeWithText("Delete selected (1)").performClick()
        ui.onNodeWithText("Delete").performClick()
        ui.onNodeWithText("Sessions · 0").assertExists()
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Dark").performClick()
        ui.onNodeWithText("Use wallpaper colors").assertExists()
    }

    @Test
    fun gesturesAndBack() {
        ui.onNodeWithText("Explore demo").performClick()
        ui.onNode(hasContentDescription("Power ·", substring = true)).performTouchInput {
            swipeLeft()
        }
        ui.onNodeWithText("Latest").assertExists().performClick()
        ui.onRoot().performTouchInput {
            swipe(
                androidx.compose.ui.geometry.Offset(width * 0.90f, height * 0.20f),
                androidx.compose.ui.geometry.Offset(width * 0.1f, height * 0.20f),
            )
        }
        ui.onNodeWithText("Sessions · 0").assertIsDisplayed()
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Sessions · 0").assertIsDisplayed()
        ui.onNodeWithText("Monitor").performClick()
        ui.onNodeWithText("Cable settings").performClick()
        ui.onNode(
                hasProgressBarRangeInfo(
                    androidx.compose.ui.semantics.ProgressBarRangeInfo(100f, 10f..100f)
                )
            )
            .performScrollTo()
            .performTouchInput {
                swipe(
                    androidx.compose.ui.geometry.Offset(width * 0.8f, center.y),
                    androidx.compose.ui.geometry.Offset(width * 0.2f, center.y),
                )
            }

        ui.onNodeWithText("Apply").assertIsEnabled()
        ui.onNode(
                SemanticsMatcher.keyIsDefined(
                    androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo
                )
            )
            .performTouchInput { swipeLeft() }
        ui.onNodeWithText("Apply").assertIsEnabled()
        ui.onNodeWithText("Sessions").performClick()
        ui.onNodeWithText("Monitor").performClick()
        ui.onNodeWithText("Apply").assertIsDisplayed()
    }
}
