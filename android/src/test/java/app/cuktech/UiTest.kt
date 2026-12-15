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
        ui.onNodeWithText("Settings").performClick()
        ui.onNodeWithText("Dark").performClick()
        ui.onNodeWithText("Use wallpaper colors").assertExists()
    }
}
