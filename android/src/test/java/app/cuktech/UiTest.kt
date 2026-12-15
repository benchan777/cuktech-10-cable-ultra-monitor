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
        ui.onNodeWithText("Power").performScrollTo().performClick()
        ui.onNodeWithText("Accumulated energy").performClick()
        ui.onNodeWithText("Reset session").performScrollTo().performClick()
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
